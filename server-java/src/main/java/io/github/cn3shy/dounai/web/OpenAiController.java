package io.github.cn3shy.dounai.web;

import java.io.IOException;
import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.JsonNode;

import io.github.cn3shy.dounai.core.GatewayStream;
import io.github.cn3shy.dounai.core.GatewayStream.ProtocolRenderer;
import io.github.cn3shy.dounai.core.GatewayStream.StreamOutcome;
import io.github.cn3shy.dounai.core.HttpUtil;
import io.github.cn3shy.dounai.core.Json;
import io.github.cn3shy.dounai.core.ModelRouter;
import io.github.cn3shy.dounai.core.ProviderClient;
import io.github.cn3shy.dounai.core.ProviderStore;
import io.github.cn3shy.dounai.core.SettingsService;
import io.github.cn3shy.dounai.core.SourceService;
import io.github.cn3shy.dounai.core.SourceService.RequestSource;
import io.github.cn3shy.dounai.core.ThreadStore;
import io.github.cn3shy.dounai.protocol.OpenAiProtocol;
import io.github.cn3shy.dounai.protocol.ProtocolTypes;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.ParseResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * OpenAI 协议网关：按请求里的 model 别名路由到厂商，流式直连转发。
 * 无挂起、无人工等待；上游真实模型名与 Key 都不出服务端。
 */
@RestController
public class OpenAiController {
    private final SettingsService settings;
    private final ThreadStore threads;
    private final ModelRouter router;
    private final ProviderStore providers;
    private final ProviderClient client;
    private final GatewayStream streams;

    public OpenAiController(SettingsService settings, ThreadStore threads, ModelRouter router,
                            ProviderStore providers, ProviderClient client, GatewayStream streams) {
        this.settings = settings;
        this.threads = threads;
        this.router = router;
        this.providers = providers;
        this.client = client;
        this.streams = streams;
    }

    @PostMapping({"/v1/chat/completions", "/v1/v1/chat/completions"})
    public void chatCompletion(@RequestBody(required = false) byte[] rawBody,
                               HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (!CallerAuth.requireCallerKey(settings, request)) {
            HttpUtil.writeJson(response, 401, OpenAiProtocol.invalidKey());
            return;
        }

        JsonNode body = Json.tryParse(Json.utf8(rawBody));
        ParseResult<OpenAiProtocol.ParsedRequest> parsed = OpenAiProtocol.parse(body);
        if (!parsed.ok()) {
            HttpUtil.writeJson(response, 400, OpenAiProtocol.badRequest(parsed.message()));
            return;
        }

        OpenAiProtocol.ParsedRequest value = parsed.value();
        ModelRouter.Route route = router.forGateway(value.prompt().model());
        if (route.provider() == null) {
            HttpUtil.writeJson(response, 503, OpenAiProtocol.error(
                    "尚未配置模型厂商，请在操作台添加", "server_error", "no_provider"));
            return;
        }
        String alias = route.exact() ? value.prompt().model() : route.provider().name();

        RequestSource source = SourceService.requestSource(request);
        ThreadStore.ResolveResult resolved = threads.resolve(new ThreadStore.ResolveParams(
                source, ProtocolTypes.OPENAI, alias, value.prompt().system(), value.prompt().messages()));
        // IP 限流只针对新建会话：老会话正常聊天不受影响；超限则回滚刚建的会话再拒绝
        if (resolved.created() && threads.newThreadLimitReached(source.ip())) {
            threads.deleteThread(resolved.thread().id());
            HttpUtil.writeJson(response, 429, OpenAiProtocol.rateLimited());
            return;
        }
        if (resolved.thread().blacklisted()) {
            HttpUtil.writeJson(response, 403, OpenAiProtocol.blacklisted());
            return;
        }

        String id = OpenAiProtocol.newCompletionId();
        long created = System.currentTimeMillis() / 1000;
        String model = alias;

        // 请求快照落库（请求监控用）；直接复用 jobs 表，完成后写 status/reply/usage
        String requestJson = body == null || body.isNull() ? "{}" : body.toString();
        String jobId = threads.recordRequest(resolved.thread().id(), ProtocolTypes.OPENAI,
                value.stream() ? "stream" : "non_stream", requestJson);
        threads.linkLatestUserMessageToJob(resolved.thread().id(), jobId);

        if (!value.stream()) {
            serveNonStream(route.provider(), value, model, resolved.thread().id(), jobId,
                    id, created, response);
            return;
        }

        ProtocolRenderer renderer = new ProtocolRenderer() {
            @Override
            public String initial() {
                return OpenAiProtocol.completionRoleFrame(id, created, model);
            }

            @Override
            public String ping() {
                return OpenAiProtocol.SSE_PING_COMMENT;
            }

            @Override
            public String reasoning(String text) {
                return OpenAiProtocol.completionDeltaFrame(id, created, model, text, null);
            }

            @Override
            public String content(String text) {
                return OpenAiProtocol.completionDeltaFrame(id, created, model, null, text);
            }

            @Override
            public List<String> finish(String fullContent, String fullReasoning,
                                       ProviderClient.TokenUsage usage, int promptTokens) {
                return OpenAiProtocol.completionFinishFrames(new OpenAiProtocol.CompletionParams(
                        id, created, model, fullContent, promptTokens,
                        ProtocolTypes.estimateTokens(fullContent), value.includeUsage()));
            }

            @Override
            public String failure(String message) {
                return OpenAiProtocol.sseFrame(OpenAiProtocol.upstreamFailure(message));
            }
        };

        StreamOutcome outcome = streams.serve(response, client, route.provider(), value.prompt(),
                alias, renderer);

        threads.completeRequest(jobId, outcome.ok() ? "completed" : "failed",
                outcome.ok() ? outcome.content() : null, route.provider().id(),
                route.provider().name(), route.provider().model(),
                outcome.usage(), null, outcome.errorMessage());
        if (outcome.ok()) {
            try {
                threads.appendMessage(resolved.thread().id(), "assistant", outcome.content(), "api", jobId);
            } catch (RuntimeException ignored) {
                // 会话可能已被操作台删除
            }
        }
    }

    /** 非流式：同步调用上游，按 OpenAI chat.completion 形状返回。 */
    private void serveNonStream(ProviderStore.Provider provider, OpenAiProtocol.ParsedRequest value,
                                String model, String threadId, String jobId, String id, long created,
                                HttpServletResponse response) throws IOException {
        int promptTokens = estimatePrompt(value.prompt());
        try {
            ProviderClient.ProviderResult result = client.callProvider(provider, value.prompt(),
                    ProviderClient.PROVIDER_TIMEOUT_MS, new ProviderClient.AbortHandle());
            threads.completeRequest(jobId, "completed", result.content(), provider.id(),
                    provider.name(), provider.model(), result.usage(), null);
            try {
                threads.appendMessage(threadId, "assistant", result.content(), "api", jobId);
            } catch (RuntimeException ignored) {
                // 会话可能已被操作台删除
            }
            HttpUtil.writeJson(response, 200, OpenAiProtocol.renderCompletion(
                    new OpenAiProtocol.CompletionParams(id, created, model, result.content(),
                            promptTokens, ProtocolTypes.estimateTokens(result.content()), value.includeUsage())));
        } catch (ProviderClient.ProviderError e) {
            String message = e.getMessage() == null || e.getMessage().isBlank() ? "上游调用失败" : e.getMessage();
            threads.completeRequest(jobId, "failed", null, provider.id(), provider.name(),
                    provider.model(), ProviderClient.TokenUsage.UNKNOWN, null, message);
            int status = e.code() == ProviderClient.ErrorCode.UPSTREAM_TIMEOUT ? 504 : 502;
            HttpUtil.writeJson(response, status, OpenAiProtocol.upstreamFailure(message));
        }
    }

    private static int estimatePrompt(ProtocolTypes.Prompt prompt) {
        int tokens = ProtocolTypes.estimateTokens(prompt.system() == null ? "" : prompt.system());
        for (ProtocolTypes.ChatMessage message : prompt.messages()) {
            tokens += ProtocolTypes.estimateTokens(message.content());
        }
        return tokens;
    }

    @GetMapping("/v1/models")
    public ResponseEntity<?> models(HttpServletRequest request) {
        if (!CallerAuth.requireCallerKey(settings, request)) {
            return ResponseEntity.status(401).body(OpenAiProtocol.invalidKey());
        }
        return ResponseEntity.ok(OpenAiProtocol.renderModelsDetailed(
                allModelRefs(), System.currentTimeMillis() / 1000));
    }

    @GetMapping("/v1/models/{id}")
    public ResponseEntity<?> model(@PathVariable String id, HttpServletRequest request) {
        if (!CallerAuth.requireCallerKey(settings, request)) {
            return ResponseEntity.status(401).body(OpenAiProtocol.invalidKey());
        }
        String displayName = null;
        for (ProviderStore.Provider provider : providers.listProviders()) {
            if (provider.name().equals(id)) {
                displayName = provider.label();
                break;
            }
        }
        return ResponseEntity.ok(OpenAiProtocol.renderModel(
                id, displayName, System.currentTimeMillis() / 1000));
    }

    private List<OpenAiProtocol.ModelRef> allModelRefs() {
        List<OpenAiProtocol.ModelRef> out = new java.util.ArrayList<>();
        for (ProviderStore.Provider provider : providers.listProviders()) {
            out.add(new OpenAiProtocol.ModelRef(provider.name(), provider.label()));
        }
        return out;
    }
}
