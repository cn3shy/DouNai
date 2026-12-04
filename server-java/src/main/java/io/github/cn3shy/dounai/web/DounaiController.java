package io.github.cn3shy.dounai.web;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.JsonNode;

import io.github.cn3shy.dounai.config.DounaiProperties;
import io.github.cn3shy.dounai.config.PersonaPrompt;
import io.github.cn3shy.dounai.core.GatewayStream;
import io.github.cn3shy.dounai.core.GatewayStream.ProtocolRenderer;
import io.github.cn3shy.dounai.core.GatewayStream.StreamOutcome;
import io.github.cn3shy.dounai.core.HttpUtil;
import io.github.cn3shy.dounai.core.Json;
import io.github.cn3shy.dounai.core.ModelRouter;
import io.github.cn3shy.dounai.core.ProviderClient;
import io.github.cn3shy.dounai.core.ProviderStore;
import io.github.cn3shy.dounai.core.RateLimiter;
import io.github.cn3shy.dounai.core.SensitiveWordFilter;
import io.github.cn3shy.dounai.core.SettingsService;
import io.github.cn3shy.dounai.core.SourceService;
import io.github.cn3shy.dounai.core.ThreadStore;
import io.github.cn3shy.dounai.protocol.OpenAiProtocol;
import io.github.cn3shy.dounai.protocol.ProtocolTypes;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.ChatMessage;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.ContentPart;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.ImagePart;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.Prompt;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.TextPart;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 豆奶页面的同源后端：按访客选定的模型别名直连厂商并流式转发。
 * 人设与 Key 都由服务端持有，浏览器永远看不到。
 */
@RestController
public class DounaiController {
    /** 请求体上限：图片以 data URI 内嵌，3 张压缩后的图通常在 1–2 MB，留足余量。 */
    private static final int BODY_LIMIT = 10 * 1024 * 1024;
    /** 每条用户消息最多携带的图片数。 */
    static final int MAX_IMAGES_PER_MESSAGE = 3;
    /** 只有最近这么多轮用户消息会把图片发给模型，更早的图片替换为占位文本。 */
    static final int MAX_IMAGE_TURNS = 2;

    /** 一条解析后的消息：文本投影 + 去重键 + 原始 content（用于摘要）。 */
    private record ParsedMessage(String role, OpenAiProtocol.ParsedContent parsed, JsonNode rawContent) {
        String text() {
            return parsed.text();
        }

        int imageCount() {
            int n = 0;
            if (parsed.parts() != null) {
                for (ContentPart part : parsed.parts()) {
                    if (part instanceof ImagePart) n++;
                }
            }
            return n;
        }

        /** 纯文本比文本；带图片的比整条 content 的 SHA-256。 */
        String dedupeKey() {
            if (imageCount() == 0) return text();
            try {
                byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                        .digest(Json.stringify(rawContent).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                return text() + "#" + java.util.HexFormat.of().formatHex(digest);
            } catch (java.security.NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }

        /** 组装发给网关的消息：keepImages=false 或超出 maxImages 的图片换成占位文本。 */
        ChatMessage toChatMessage(boolean keepImages, int maxImages) {
            if (parsed.parts() == null || imageCount() == 0) return new ChatMessage(role, text());
            if (!keepImages) return new ChatMessage(role, text(), null);
            List<ContentPart> kept = new ArrayList<>();
            int images = 0;
            for (ContentPart part : parsed.parts()) {
                if (part instanceof ImagePart) {
                    if (++images > maxImages) {
                        kept.add(new TextPart(ProtocolTypes.IMAGE_PLACEHOLDER));
                        continue;
                    }
                }
                kept.add(part);
            }
            return new ChatMessage(role, text(), List.copyOf(kept));
        }
    }

    private static boolean hasImage(OpenAiProtocol.ParsedContent parsed) {
        if (parsed.parts() == null) return false;
        for (ContentPart part : parsed.parts()) {
            if (part instanceof ImagePart) return true;
        }
        return false;
    }

    private final SettingsService settings;
    private final DounaiProperties properties;
    private final PersonaPrompt persona;
    private final SensitiveWordFilter sensitiveWords;
    private final ModelRouter router;
    private final ProviderClient client;
    private final GatewayStream streams;
    private final ThreadStore threads;
    private final RateLimiter rateLimiter;

    public DounaiController(SettingsService settings, DounaiProperties properties,
                            PersonaPrompt persona, SensitiveWordFilter sensitiveWords,
                            ModelRouter router, ProviderClient client, GatewayStream streams,
                            ThreadStore threads, RateLimiter rateLimiter) {
        this.settings = settings;
        this.properties = properties;
        this.persona = persona;
        this.sensitiveWords = sensitiveWords;
        this.router = router;
        this.client = client;
        this.streams = streams;
        this.threads = threads;
        this.rateLimiter = rateLimiter;
    }

    @GetMapping("/api/config")
    public ResponseEntity<?> config(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        List<Map<String, Object>> models = new ArrayList<>();
        for (ProviderStore.Provider provider : router.pageModels()) {
            Map<String, Object> item = Json.obj();
            item.put("alias", provider.name());
            item.put("label", provider.name());
            models.add(item);
        }
        Map<String, Object> body = Json.obj();
        body.put("models", models);
        return ResponseEntity.ok(body);
    }

    @PostMapping("/api/chat")
    public void chat(@RequestBody(required = false) byte[] rawBody,
                     HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (rawBody != null && rawBody.length > BODY_LIMIT) {
            HttpUtil.writeJson(response, 413, error("请求体过大"));
            return;
        }
        JsonNode body = Json.tryParse(Json.utf8(rawBody));
        if (body == null || !body.isObject()) {
            HttpUtil.writeJson(response, 400, error("messages 不能为空"));
            return;
        }
        JsonNode messages = body.get("messages");
        if (messages == null || !messages.isArray() || messages.isEmpty()) {
            HttpUtil.writeJson(response, 400, error("messages 不能为空"));
            return;
        }

        // 解析每条消息：文本投影用于去重 / 敏感词 / 落库；部件按原顺序保留（图片只认 data URI）
        List<ParsedMessage> parsedMessages = new ArrayList<>();
        for (JsonNode message : messages) {
            String role = message.path("role").asText();
            if (!"user".equals(role) && !"assistant".equals(role)) continue;
            OpenAiProtocol.ParsedContent parsed = OpenAiProtocol.parseContent(message.get("content"));
            if (parsed.text().isEmpty() && !hasImage(parsed)) continue;
            parsedMessages.add(new ParsedMessage(role, parsed, message.get("content")));
        }
        if (parsedMessages.isEmpty() || parsedMessages.stream().noneMatch(m -> "user".equals(m.role()))) {
            HttpUtil.writeJson(response, 400, error("messages 不能为空"));
            return;
        }

        // 与前端双端拦截重复内容：最新一条用户消息不允许与上一条用户消息完全相同。
        String previousUserKey = null;
        String lastUserKey = null;
        String lastUserText = null;
        int lastUserImages = 0;
        for (ParsedMessage message : parsedMessages) {
            if (!"user".equals(message.role())) continue;
            previousUserKey = lastUserKey;
            lastUserKey = message.dedupeKey();
            lastUserText = message.text();
            lastUserImages = message.imageCount();
        }
        if (lastUserImages > MAX_IMAGES_PER_MESSAGE) {
            HttpUtil.writeJson(response, 400, error("每条消息最多 " + MAX_IMAGES_PER_MESSAGE + " 张图片"));
            return;
        }
        if (lastUserKey != null && lastUserKey.equals(previousUserKey)) {
            HttpUtil.writeJson(response, 400, error("不能重复发送相同的内容"));
            return;
        }

        // 垃圾话直接不回复：不请求上游、不创建会话、不消耗 token
        String hit = sensitiveWords.match(lastUserText);
        if (hit != null) {
            log.warn("拦截敏感词：ip={} word={}", HttpUtil.clientIp(request), hit);
            writeBlocked(response);
            return;
        }

        // 模型选择：访客传别名，失效/未开放时静默回落默认厂商
        String alias = body.path("model").isTextual() ? body.path("model").asText() : "";
        ModelRouter.Route route = router.forPage(alias);
        if (route.provider() == null) {
            HttpUtil.writeJson(response, 503, error("尚未配置模型厂商，请联系站长"));
            return;
        }

        // 按 IP 频率限制：挡脚本刷 token；检查在写任何响应之前，不会截断流
        if (!rateLimiter.tryAcquire(HttpUtil.clientIp(request))) {
            HttpUtil.writeJson(response, 429, error("发送太频繁，请稍后再试"));
            return;
        }

        // 会话归并 + 拉黑检查：指纹按 IP+UA 区分访客（不能带 caller，否则所有访客会合并成一个会话）
        String callerName = properties.page().caller() == null ? "豆奶" : properties.page().caller();
        String ua = request.getHeader("User-Agent") == null ? "" : request.getHeader("User-Agent");
        String ip = HttpUtil.clientIp(request);
        List<ChatMessage> chatMessages = buildPromptMessages(parsedMessages);
        SourceService.RequestSource source = new SourceService.RequestSource(
                ip, ua, "", callerName,
                SourceService.fingerprintOf(ip, ua, callerName, ""));
        ThreadStore.ResolveResult resolved = threads.resolve(new ThreadStore.ResolveParams(
                source, ProtocolTypes.OPENAI, route.provider().name(), persona.text(), chatMessages));
        if (resolved.created() && threads.newThreadLimitReached(source.ip())) {
            threads.deleteThread(resolved.thread().id());
            HttpUtil.writeJson(response, 429, error("会话创建太频繁，请稍后再试"));
            return;
        }
        if (resolved.thread().blacklisted()) {
            writeBlocked(response);
            return;
        }

        String requestJson = body.toString();
        String jobId = threads.recordRequest(resolved.thread().id(), ProtocolTypes.OPENAI, "stream", requestJson);

        String id = OpenAiProtocol.newCompletionId();
        long created = System.currentTimeMillis() / 1000;
        String model = alias.isEmpty() || !route.exact() ? route.provider().name() : alias;

        // 豆奶页渲染器：reasoning_content 原样透传（前端思考折叠块已支持）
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
                        ProtocolTypes.estimateTokens(fullContent), true));
            }

            @Override
            public String failure(String message) {
                // 公开页面不透传上游错误原文（可能带 Key 片段/内部地址），细节只进服务端日志
                log.warn("豆奶上游失败：{}", message);
                return OpenAiProtocol.sseFrame(OpenAiProtocol.upstreamFailure("模型暂时不可用，请稍后再试"));
            }
        };

        StreamOutcome outcome = streams.serve(response, client, route.provider(),
                new Prompt("", persona.text(), chatMessages), model, renderer);

        threads.completeRequest(jobId, outcome.ok() ? "completed" : "failed",
                outcome.ok() ? outcome.content() : null, route.provider().id(),
                route.provider().name(), route.provider().model(), outcome.usage(), null);
        if (outcome.ok()) {
            try {
                threads.appendMessage(resolved.thread().id(), "assistant", outcome.content(), "api", jobId);
            } catch (RuntimeException ignored) {
                // 会话可能已被操作台删除
            }
        }
    }

    /** 人设由后端统一注入；图片窗口截断后组装为内部消息模型。 */
    private List<ChatMessage> buildPromptMessages(List<ParsedMessage> parsedMessages) {
        int userTurnsFromEnd = 0;
        List<ChatMessage> chatMessages = new ArrayList<>(parsedMessages.size());
        for (int i = parsedMessages.size() - 1; i >= 0; i--) {
            ParsedMessage message = parsedMessages.get(i);
            if ("user".equals(message.role())) userTurnsFromEnd++;
            boolean keepImages = "user".equals(message.role()) && userTurnsFromEnd <= MAX_IMAGE_TURNS;
            chatMessages.add(message.toChatMessage(keepImages, MAX_IMAGES_PER_MESSAGE));
        }
        java.util.Collections.reverse(chatMessages);
        return chatMessages;
    }

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(DounaiController.class);

    /** 命中敏感词时返回静默 SSE：前端识别响应头后移除占位消息，不展示任何回复。 */
    private static void writeBlocked(HttpServletResponse response) throws IOException {
        response.setStatus(200);
        response.setCharacterEncoding("UTF-8");
        response.setContentType("text/event-stream; charset=utf-8");
        response.setHeader("Cache-Control", "no-cache, no-transform");
        response.setHeader("X-Accel-Buffering", "no");
        response.setHeader("X-Dounai-Blocked", "1");
        OutputStream out = response.getOutputStream();
        out.write("data: [DONE]\n\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        out.flush();
    }

    private static Map<String, Object> error(String message) {
        Map<String, Object> error = Json.obj();
        error.put("message", message);
        Map<String, Object> body = Json.obj();
        body.put("error", error);
        return body;
    }
}
