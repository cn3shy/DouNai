package io.github.cn3shy.dounai.web;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import org.springframework.http.ResponseEntity;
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
import io.github.cn3shy.dounai.protocol.AnthropicProtocol;
import io.github.cn3shy.dounai.protocol.ProtocolTypes;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.ParseResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** Anthropic 协议网关：协议解析 → 模型路由 → 直连转发（内部统一按 OpenAI 格式调上游）。 */
@RestController
public class AnthropicController {
    private final SettingsService settings;
    private final ThreadStore threads;
    private final ModelRouter router;
    private final ProviderClient client;
    private final GatewayStream streams;

    public AnthropicController(SettingsService settings, ThreadStore threads, ModelRouter router,
                               ProviderClient client, GatewayStream streams) {
        this.settings = settings;
        this.threads = threads;
        this.router = router;
        this.client = client;
        this.streams = streams;
    }

    @PostMapping({"/v1/messages", "/v1/v1/messages"})
    public void messages(@RequestBody(required = false) byte[] rawBody,
                         HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (!CallerAuth.requireCallerKey(settings, request)) {
            HttpUtil.writeJson(response, 401, AnthropicProtocol.invalidKey());
            return;
        }

        JsonNode body = Json.tryParse(Json.utf8(rawBody));
        ParseResult<AnthropicProtocol.ParsedRequest> parsed = AnthropicProtocol.parse(body);
        if (!parsed.ok()) {
            HttpUtil.writeJson(response, 400, AnthropicProtocol.badRequest(parsed.message()));
            return;
        }

        AnthropicProtocol.ParsedRequest value = parsed.value();
        ModelRouter.Route route = router.forGateway(value.prompt().model());
        if (route.provider() == null) {
            HttpUtil.writeJson(response, 503, AnthropicProtocol.error(
                    "api_error", "尚未配置模型厂商，请在操作台添加"));
            return;
        }
        String alias = route.exact() ? value.prompt().model() : route.provider().name();

        RequestSource source = SourceService.requestSource(request);
        ThreadStore.ResolveResult resolved = threads.resolve(new ThreadStore.ResolveParams(
                source, ProtocolTypes.ANTHROPIC, alias, value.prompt().system(), value.prompt().messages()));
        if (resolved.created() && threads.newThreadLimitReached(source.ip())) {
            threads.deleteThread(resolved.thread().id());
            HttpUtil.writeJson(response, 429, AnthropicProtocol.rateLimited());
            return;
        }
        if (resolved.thread().blacklisted()) {
            HttpUtil.writeJson(response, 403, AnthropicProtocol.blacklisted());
            return;
        }

        String id = AnthropicProtocol.newMessageId();
        String requestJson = body == null || body.isNull() ? "{}" : body.toString();
        String jobId = threads.recordRequest(resolved.thread().id(), ProtocolTypes.ANTHROPIC,
                value.stream() ? "stream" : "non_stream", requestJson);
        threads.linkLatestUserMessageToJob(resolved.thread().id(), jobId);

        if (!value.stream()) {
            serveNonStream(route.provider(), value, alias, resolved.thread().id(), jobId, id, response);
            return;
        }

        // Anthropic 渲染器：thinking 块占 index 0（仅当上游真的吐了思考内容），正文块随后。
        // 块的开启是动态的（首个 thinking/text 增量到达时才开块），用小状态机记录。
        class AnthropicRenderer implements ProtocolRenderer {
            boolean thinkingOpened;
            boolean textOpened;
            int textIndex = 0;

            @Override
            public String initial() {
                return AnthropicProtocol.messageStartFrame(id, alias, 0);
            }

            @Override
            public String ping() {
                return AnthropicProtocol.pingFrame();
            }

            @Override
            public String reasoning(String text) {
                StringBuilder frames = new StringBuilder();
                if (!thinkingOpened) {
                    thinkingOpened = true;
                    textIndex = 1;
                    frames.append(AnthropicProtocol.thinkingOpenBlockFrame());
                }
                frames.append(AnthropicProtocol.thinkingDeltaFrame(text));
                return frames.toString();
            }

            @Override
            public String content(String text) {
                StringBuilder frames = new StringBuilder();
                if (thinkingOpened && !textOpened) {
                    // thinking 块收尾，开正文块
                    frames.append(AnthropicProtocol.thinkingCloseBlockFrame());
                }
                if (!textOpened) {
                    textOpened = true;
                    frames.append(AnthropicProtocol.messageOpenTextBlockAt(textIndex));
                }
                frames.append(AnthropicProtocol.messageDeltaFrameAt(textIndex, text));
                return frames.toString();
            }

            @Override
            public List<String> finish(String fullContent, String fullReasoning,
                                       ProviderClient.TokenUsage usage, int promptTokens) {
                List<String> frames = new java.util.ArrayList<>();
                if (thinkingOpened && !textOpened) frames.add(AnthropicProtocol.thinkingCloseBlockFrame());
                if (textOpened) frames.add(AnthropicProtocol.messageCloseBlockAt(textIndex));
                int outputTokens = fullContent.isEmpty() && !fullReasoning.isEmpty()
                        ? ProtocolTypes.estimateTokens(fullReasoning)
                        : ProtocolTypes.estimateTokens(fullContent);
                frames.addAll(AnthropicProtocol.messageFinishFrames(new AnthropicProtocol.MessageParams(
                        id, alias, fullContent, promptTokens, outputTokens)));
                return frames;
            }

            @Override
            public String failure(String message) {
                return AnthropicProtocol.eventFrame("error", AnthropicProtocol.upstreamFailure());
            }
        }

        StreamOutcome outcome = streams.serve(response, client, route.provider(), value.prompt(),
                alias, new AnthropicRenderer());

        threads.completeRequest(jobId, outcome.ok() ? "completed" : "failed",
                outcome.ok() ? outcome.content() : null, route.provider().id(),
                route.provider().name(), route.provider().model(), outcome.usage(), null,
                outcome.errorMessage());
        if (outcome.ok()) {
            try {
                threads.appendMessage(resolved.thread().id(), "assistant", outcome.content(), "api", jobId);
            } catch (RuntimeException ignored) {
                // 会话可能已被操作台删除
            }
        }
    }

    /** 非流式：同步调用上游，按 Anthropic message 形状返回。 */
    private void serveNonStream(ProviderStore.Provider provider, AnthropicProtocol.ParsedRequest value,
                                String alias, String threadId, String jobId, String id,
                                HttpServletResponse response) throws IOException {
        int promptTokens = ProtocolTypes.estimateTokens(joinPrompt(value.prompt()));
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
            HttpUtil.writeJson(response, 200, AnthropicProtocol.renderMessage(
                    new AnthropicProtocol.MessageParams(id, alias, result.content(), promptTokens,
                            ProtocolTypes.estimateTokens(result.content()))));
        } catch (ProviderClient.ProviderError e) {
            String message = e.getMessage() == null || e.getMessage().isBlank() ? "上游调用失败" : e.getMessage();
            threads.completeRequest(jobId, "failed", null, provider.id(), provider.name(),
                    provider.model(), ProviderClient.TokenUsage.UNKNOWN, null, message);
            if (e.code() == ProviderClient.ErrorCode.UPSTREAM_TIMEOUT) {
                HttpUtil.writeJson(response, 504, AnthropicProtocol.timeout());
            } else {
                HttpUtil.writeJson(response, 502, AnthropicProtocol.error("api_error", message));
            }
        }
    }

    @PostMapping({"/v1/messages/count_tokens", "/v1/v1/messages/count_tokens"})
    public ResponseEntity<?> countTokens(@RequestBody(required = false) byte[] rawBody,
                                         HttpServletRequest request) throws IOException {
        if (!CallerAuth.requireCallerKey(settings, request)) {
            return ResponseEntity.status(401).body(AnthropicProtocol.invalidKey());
        }
        JsonNode body = Json.tryParse(Json.utf8(rawBody));
        ParseResult<AnthropicProtocol.ParsedRequest> parsed = AnthropicProtocol.parse(body);
        if (!parsed.ok()) {
            return ResponseEntity.status(400).body(AnthropicProtocol.badRequest(parsed.message()));
        }
        int tokens = ProtocolTypes.estimateTokens(joinPrompt(parsed.value().prompt()));
        return ResponseEntity.ok(Map.of("input_tokens", tokens));
    }

    private static String joinPrompt(ProtocolTypes.Prompt prompt) {
        StringBuilder sb = new StringBuilder();
        sb.append(prompt.system() == null ? "" : prompt.system());
        for (ProtocolTypes.ChatMessage message : prompt.messages()) {
            sb.append('\n').append(message.content());
        }
        return sb.toString();
    }
}
