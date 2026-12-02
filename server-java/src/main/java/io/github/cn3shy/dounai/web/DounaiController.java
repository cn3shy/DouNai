package io.github.cn3shy.dounai.web;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.JsonNode;

import io.github.cn3shy.dounai.config.DounaiProperties;
import io.github.cn3shy.dounai.config.DounaiServerPorts;
import io.github.cn3shy.dounai.config.PersonaPrompt;
import io.github.cn3shy.dounai.core.HttpUtil;
import io.github.cn3shy.dounai.core.Json;
import io.github.cn3shy.dounai.core.ProviderClient;
import io.github.cn3shy.dounai.core.SensitiveWordFilter;
import io.github.cn3shy.dounai.core.SettingsService;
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
 * 豆奶页面的同源后端：把浏览器请求转发到固定的 Dounai 网关（默认本机 8088），
 * 由服务端注入调用方 Key 与身份头。浏览器永远看不到 Key。
 */
@RestController
public class DounaiController {
    private static final Logger log = LoggerFactory.getLogger(DounaiController.class);
    /** 请求体上限：图片以 data URI 内嵌，3 张压缩后的图通常在 1–2 MB，留足余量。 */
    private static final int BODY_LIMIT = 10 * 1024 * 1024;
    /** 每条用户消息最多携带的图片数。 */
    static final int MAX_IMAGES_PER_MESSAGE = 3;
    /** 只有最近这么多轮用户消息会把图片发给模型，更早的图片替换为占位文本。 */
    static final int MAX_IMAGE_TURNS = 2;
    /** 打给网关的标记头：这是豆奶页来的请求，自动转发失败时立刻回错，不留给人工。 */
    public static final String PAGE_HEADER = "X-Dounai-Page";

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
                        .digest(Json.stringify(rawContent).getBytes(StandardCharsets.UTF_8));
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
    private final int gatewayPort;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public DounaiController(SettingsService settings, DounaiProperties properties,
                            PersonaPrompt persona, SensitiveWordFilter sensitiveWords,
                            DounaiServerPorts ports) {
        this.settings = settings;
        this.properties = properties;
        this.persona = persona;
        this.sensitiveWords = sensitiveWords;
        // 自调用走明文口：TLS 开启时主端口是 HTTPS，本机回环没有可用证书
        this.gatewayPort = ports.plainHttp();
    }

    @GetMapping("/api/config")
    public ResponseEntity<?> config(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return ResponseEntity.ok(Map.of("model", settings.getModelName()));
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
        // 纯文本比文本；带图片的比整条 content 的摘要（同文字配不同图是合法的）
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

        String callerKey = settings.getCallerKey();
        if (callerKey == null || callerKey.isEmpty()) {
            HttpUtil.writeJson(response, 503, error("服务端尚未配置调用方 Key"));
            return;
        }

        String baseUrl = properties.page().upstreamBaseUrl();
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = "http://127.0.0.1:" + gatewayPort + "/v1";
        }
        String endpoint = buildEndpoint(baseUrl, "/chat/completions");

        List<Object> payloadMessages = new ArrayList<>();
        // 人设只由服务端维护：客户端传来的 system/developer 一律丢弃，防止网络层覆盖人设
        String systemPrompt = persona.text();
        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            Map<String, Object> system = Json.obj();
            system.put("role", "system");
            system.put("content", systemPrompt);
            payloadMessages.add(system);
        }
        // 图片只保留最近 MAX_IMAGE_TURNS 轮用户消息里的，更早的换成占位文本，防止会话越长 token 越爆
        int userTurnsFromEnd = 0;
        List<ChatMessage> chatMessages = new ArrayList<>(parsedMessages.size());
        for (int i = parsedMessages.size() - 1; i >= 0; i--) {
            ParsedMessage message = parsedMessages.get(i);
            if ("user".equals(message.role())) userTurnsFromEnd++;
            boolean keepImages = "user".equals(message.role()) && userTurnsFromEnd <= MAX_IMAGE_TURNS;
            chatMessages.add(message.toChatMessage(keepImages, MAX_IMAGES_PER_MESSAGE));
        }
        java.util.Collections.reverse(chatMessages);
        for (Map<String, Object> item : ProviderClient.providerMessages(
                new Prompt("", null, chatMessages))) {
            payloadMessages.add(item);
        }

        Map<String, Object> payload = Json.obj();
        payload.put("model", settings.getModelName());
        payload.put("messages", payloadMessages);
        payload.put("stream", true);
        JsonNode temperature = body.get("temperature");
        if (temperature != null && temperature.isNumber()) {
            payload.put("temperature", temperature.asDouble());
        }

        HttpRequest upstreamRequest = HttpRequest.newBuilder(URI.create(endpoint))
                .timeout(Duration.ofSeconds(300))
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .header(PAGE_HEADER, "1")
                .header("Authorization", "Bearer " + callerKey)
                // 把访客真实 IP 与浏览器 UA 透传给网关，工作台才能看到访客来源
                .header("X-Forwarded-For", HttpUtil.clientIp(request))
                .header("User-Agent", request.getHeader("User-Agent") == null
                        ? "unknown" : request.getHeader("User-Agent"))
                .header("X-Dounai-Caller", HttpUtil.encodeCallerHeader(
                        properties.page().caller() == null ? "豆奶" : properties.page().caller()))
                .POST(HttpRequest.BodyPublishers.ofString(Json.stringify(payload), StandardCharsets.UTF_8))
                .build();

        HttpResponse<InputStream> upstream;
        try {
            upstream = http.sendAsync(upstreamRequest, HttpResponse.BodyHandlers.ofInputStream()).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            HttpUtil.writeJson(response, 502, error("连接上游失败：请求被中断"));
            return;
        } catch (ExecutionException e) {
            String detail = e.getCause() == null ? "未知错误" : e.getCause().getMessage();
            HttpUtil.writeJson(response, 502, error("连接上游失败：" + detail + "（地址：" + endpoint + "）"));
            return;
        }

        int status = upstream.statusCode();
        if (status < 200 || status >= 300) {
            String text;
            try (InputStream in = upstream.body()) {
                text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            String message = text;
            try {
                JsonNode errorNode = Json.parse(text).path("error");
                if (errorNode.isObject() && errorNode.path("message").isTextual()) {
                    message = errorNode.path("message").asText();
                }
            } catch (Exception ignored) {
                // 保留原文
            }
            if (message.length() > 800) message = message.substring(0, 800);
            HttpUtil.writeJson(response, status, error("上游返回 " + status + "：" + (message == null ? "" : message)));
            return;
        }

        String upstreamType = upstream.headers().firstValue("content-type").orElse("").toLowerCase();
        if (!upstreamType.contains("text/event-stream")) {
            String text;
            try (InputStream in = upstream.body()) {
                text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            response.setStatus(200);
            response.setCharacterEncoding("UTF-8");
            response.setContentType("text/event-stream; charset=utf-8");
            response.setHeader("Cache-Control", "no-cache, no-transform");
            response.setHeader("X-Accel-Buffering", "no");
            OutputStream out = response.getOutputStream();
            out.write(("data: " + text.trim() + "\n\n").getBytes(StandardCharsets.UTF_8));
            out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
            out.flush();
            return;
        }

        response.setStatus(200);
        response.setCharacterEncoding("UTF-8");
        response.setContentType("text/event-stream; charset=utf-8");
        response.setHeader("Cache-Control", "no-cache, no-transform");
        response.setHeader("X-Accel-Buffering", "no");

        try (InputStream in = upstream.body()) {
            OutputStream out = response.getOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) >= 0) {
                if (read == 0) continue;
                out.write(buffer, 0, read);
                out.flush();
            }
        } catch (IOException ignored) {
            // 浏览器断开：关闭上游连接即可，Dounai 侧会检测到并收尾
        }
    }

    /** 命中敏感词时返回静默 SSE：前端识别响应头后移除占位消息，不展示任何回复。 */
    private static void writeBlocked(HttpServletResponse response) throws IOException {
        response.setStatus(200);
        response.setCharacterEncoding("UTF-8");
        response.setContentType("text/event-stream; charset=utf-8");
        response.setHeader("Cache-Control", "no-cache, no-transform");
        response.setHeader("X-Accel-Buffering", "no");
        response.setHeader("X-Dounai-Blocked", "1");
        OutputStream out = response.getOutputStream();
        out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static Map<String, Object> error(String message) {
        Map<String, Object> error = Json.obj();
        error.put("message", message);
        Map<String, Object> body = Json.obj();
        body.put("error", error);
        return body;
    }

    /** 与 Node 版 buildEndpoint 归一：已含版本段直接拼，否则补 /v1。 */
    static String buildEndpoint(String raw, String suffix) {
        String base = raw.trim().replaceAll("/+$", "")
                .replaceAll("(?i)/chat/completions$", "")
                .replaceAll("(?i)/models$", "")
                .replaceAll("/+$", "");
        if (base.matches("(?i).*/v\\d+$")) return base + suffix;
        return base + "/v1" + suffix;
    }
}
