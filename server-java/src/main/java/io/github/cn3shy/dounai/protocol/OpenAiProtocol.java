package io.github.cn3shy.dounai.protocol;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;

import io.github.cn3shy.dounai.core.Json;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.ContentPart;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.ChatMessage;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.ImagePart;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.ParseResult;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.Prompt;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.TextPart;

/** OpenAI /v1/chat/completions 协议适配。纯函数，逐字段对齐 Node 版。 */
public final class OpenAiProtocol {
    private static final SecureRandom RANDOM = new SecureRandom();

    public record ParsedRequest(Prompt prompt, boolean stream, boolean includeUsage) {
    }

    public record CompletionParams(String id, long created, String model, String content,
                                   int promptTokens, int completionTokens, boolean includeUsage) {
    }

    private OpenAiProtocol() {
    }

    private static String unsupportedPart(String type) {
        return "[不支持的部件: " + type + "]";
    }

    /** 一条消息 content 的解析结果：文本投影 + 带图片时的部件列表（无图片时 parts 为 null）。 */
    public record ParsedContent(String text, List<ContentPart> parts) {
        static ParsedContent text(String text) {
            return new ParsedContent(text, null);
        }
    }

    public static String contentToString(JsonNode content) {
        return parseContent(content).text();
    }

    /**
     * OpenAI content → 内部模型。字符串原样；数组按顺序取 text 与 image_url
     * （只认 png/jpeg/webp 的 data URI，其余部件变成占位文本）。
     */
    public static ParsedContent parseContent(JsonNode content) {
        if (content == null || content.isNull() || content.isMissingNode()) return ParsedContent.text("");
        if (content.isTextual()) return ParsedContent.text(content.asText());
        if (content.isArray()) {
            StringBuilder sb = new StringBuilder();
            List<ContentPart> parts = new java.util.ArrayList<>();
            boolean hasImage = false;
            for (JsonNode part : content) {
                if (part != null && part.isObject() && part.path("type").isTextual()) {
                    String type = part.path("type").asText();
                    if (type.equals("text") && part.path("text").isTextual()) {
                        String text = part.path("text").asText();
                        sb.append(text);
                        parts.add(new TextPart(text));
                        continue;
                    }
                    if (type.equals("image_url")) {
                        ImagePart image = imagePart(part.path("image_url").path("url").asText(null));
                        if (image != null) {
                            sb.append(ProtocolTypes.IMAGE_PLACEHOLDER);
                            parts.add(image);
                            hasImage = true;
                            continue;
                        }
                    }
                    String placeholder = unsupportedPart(type);
                    sb.append(placeholder);
                    parts.add(new TextPart(placeholder));
                } else {
                    String placeholder = unsupportedPart("unknown");
                    sb.append(placeholder);
                    parts.add(new TextPart(placeholder));
                }
            }
            return new ParsedContent(sb.toString(), hasImage ? List.copyOf(parts) : null);
        }
        if (content.isObject()) return ParsedContent.text("[object Object]");
        return ParsedContent.text(content.asText());
    }

    /** data:image/(png|jpeg|webp);base64,xxx → ImagePart；其他形式（外链、别的类型）返回 null。 */
    public static ImagePart imagePart(String url) {
        if (url == null) return null;
        java.util.regex.Matcher m = DATA_URI.matcher(url);
        if (!m.matches()) return null;
        String mime = "image/" + m.group(1).toLowerCase();
        return ImagePart.allowedType(mime) ? new ImagePart(mime, m.group(2)) : null;
    }

    private static final java.util.regex.Pattern DATA_URI = java.util.regex.Pattern
            .compile("^data:image/(png|jpe?g|webp);base64,([A-Za-z0-9+/=\\s]+)$", java.util.regex.Pattern.CASE_INSENSITIVE);

    /** 从 OpenAI 请求体里取最后一条 user 消息的图片（data URI），给操作台预览用。 */
    public static List<String> lastUserImages(JsonNode body) {
        List<String> out = new java.util.ArrayList<>();
        if (body == null) return out;
        JsonNode messages = body.get("messages");
        if (messages == null || !messages.isArray()) return out;
        for (int i = messages.size() - 1; i >= 0; i--) {
            JsonNode message = messages.get(i);
            if (message == null || !"user".equals(message.path("role").asText())) continue;
            JsonNode content = message.get("content");
            if (content != null && content.isArray()) {
                for (JsonNode part : content) {
                    if ("image_url".equals(part.path("type").asText())) {
                        ImagePart image = imagePart(part.path("image_url").path("url").asText(null));
                        if (image != null) out.add(image.dataUri());
                    }
                }
            }
            break;
        }
        return out;
    }

    public static ParseResult<ParsedRequest> parse(JsonNode body) {
        if (body == null || !body.isObject()) {
            return ParseResult.fail("Invalid request body");
        }
        JsonNode messagesNode = body.get("messages");
        if (messagesNode == null || !messagesNode.isArray() || messagesNode.isEmpty()) {
            return ParseResult.fail("'messages' must be a non-empty array");
        }

        StringBuilder system = new StringBuilder();
        boolean hasSystem = false;
        java.util.ArrayList<ChatMessage> messages = new java.util.ArrayList<>();

        for (JsonNode raw : messagesNode) {
            if (raw == null || !raw.isObject()) {
                return ParseResult.fail("Invalid message entry");
            }
            String role = raw.path("role").isTextual() ? raw.path("role").asText() : "";
            ParsedContent parsedContent = parseContent(raw.get("content"));
            String content = parsedContent.text();
            JsonNode toolCalls = raw.get("tool_calls");
            if (content.isEmpty() && toolCalls != null && toolCalls.isArray() && !toolCalls.isEmpty()) {
                content = unsupportedPart("tool_calls");
            }
            switch (role) {
                case "system", "developer" -> {
                    if (hasSystem) system.append("\n\n");
                    system.append(content);
                    hasSystem = true;
                }
                case "assistant" -> messages.add(new ChatMessage("assistant", content, parsedContent.parts()));
                case "user", "tool", "function" -> messages.add(new ChatMessage("user", content, parsedContent.parts()));
                default -> {
                    String label = role.isEmpty() ? "(missing)" : role;
                    return ParseResult.fail("Unsupported message role: " + label);
                }
            }
        }

        boolean includeUsage = false;
        JsonNode streamOptions = body.get("stream_options");
        if (streamOptions != null && streamOptions.isObject()) {
            JsonNode include = streamOptions.get("include_usage");
            includeUsage = include != null && include.isBoolean() && include.asBoolean();
        }
        boolean stream = body.path("stream").isBoolean() && body.path("stream").asBoolean();
        String model = body.path("model").isTextual() ? body.path("model").asText() : "";
        int maxTokens = body.path("max_tokens").asInt(0);
        Prompt prompt = new Prompt(model, hasSystem ? system.toString() : null, List.copyOf(messages),
                maxTokens > 0 ? maxTokens : null);
        return ParseResult.ok(new ParsedRequest(prompt, stream, includeUsage));
    }

    // ---- 渲染 ----

    public static String newCompletionId() {
        byte[] bytes = new byte[12];
        RANDOM.nextBytes(bytes);
        return "chatcmpl-" + HexFormat.of().formatHex(bytes);
    }

    public static String sseFrame(Object data) {
        return "data: " + Json.stringify(data) + "\n\n";
    }

    public static final String SSE_DONE = "data: [DONE]\n\n";
    public static final String SSE_PING_COMMENT = ": ping\n\n";

    private static Map<String, Object> usageOf(CompletionParams p) {
        Map<String, Object> usage = Json.obj();
        usage.put("prompt_tokens", p.promptTokens());
        usage.put("completion_tokens", p.completionTokens());
        usage.put("total_tokens", p.promptTokens() + p.completionTokens());
        return usage;
    }

    private static Map<String, Object> chunk(CompletionParams p, List<Object> choices) {
        Map<String, Object> chunk = Json.obj();
        chunk.put("id", p.id());
        chunk.put("object", "chat.completion.chunk");
        chunk.put("created", p.created());
        chunk.put("model", p.model());
        chunk.put("choices", choices);
        return chunk;
    }

    public static Map<String, Object> renderCompletion(CompletionParams p) {
        Map<String, Object> message = Json.obj();
        message.put("role", "assistant");
        message.put("content", p.content());

        Map<String, Object> choice = Json.obj();
        choice.put("index", 0);
        choice.put("message", message);
        choice.put("finish_reason", "stop");

        Map<String, Object> body = Json.obj();
        body.put("id", p.id());
        body.put("object", "chat.completion");
        body.put("created", p.created());
        body.put("model", p.model());
        body.put("choices", List.of(choice));
        body.put("usage", usageOf(p));
        return body;
    }

    public static String completionRoleFrame(String id, long created, String model) {
        Map<String, Object> delta = Json.obj();
        delta.put("role", "assistant");
        delta.put("content", "");

        Map<String, Object> choice = Json.obj();
        choice.put("index", 0);
        choice.put("delta", delta);
        choice.put("finish_reason", null);

        Map<String, Object> frame = Json.obj();
        frame.put("id", id);
        frame.put("object", "chat.completion.chunk");
        frame.put("created", created);
        frame.put("model", model);
        frame.put("choices", List.of(choice));
        return sseFrame(frame);
    }

    public static String completionDeltaFrame(String id, long created, String model, String text) {
        return completionDeltaFrame(id, created, model, null, text);
    }

    /** 带 reasoning_content 的 delta 帧：思考模型的上游增量原样透传（DeepSeek 风格扩展字段）。 */
    public static String completionDeltaFrame(String id, long created, String model,
                                              String reasoning, String text) {
        Map<String, Object> delta = Json.obj();
        if (reasoning != null) delta.put("reasoning_content", reasoning);
        if (text != null) delta.put("content", text);

        Map<String, Object> choice = Json.obj();
        choice.put("index", 0);
        choice.put("delta", delta);
        choice.put("finish_reason", null);

        Map<String, Object> frame = Json.obj();
        frame.put("id", id);
        frame.put("object", "chat.completion.chunk");
        frame.put("created", created);
        frame.put("model", model);
        frame.put("choices", List.of(choice));
        return sseFrame(frame);
    }

    public static List<String> completionFinishFrames(CompletionParams p) {
        Map<String, Object> choice = Json.obj();
        choice.put("index", 0);
        choice.put("delta", Json.obj());
        choice.put("finish_reason", "stop");

        java.util.ArrayList<String> frames = new java.util.ArrayList<>();
        frames.add(sseFrame(chunk(p, List.of(choice))));
        if (p.includeUsage()) {
            Map<String, Object> usageChunk = chunk(p, List.of());
            usageChunk.put("usage", usageOf(p));
            frames.add(sseFrame(usageChunk));
        }
        frames.add(SSE_DONE);
        return frames;
    }

    /** 对外模型项：id 是公开别名，displayName 只用于展示。 */
    public record ModelRef(String id, String displayName) {
    }

    public static Map<String, Object> renderModel(String modelName, long created) {
        return renderModel(modelName, null, created);
    }

    public static Map<String, Object> renderModel(String modelName, String displayName, long created) {
        Map<String, Object> model = Json.obj();
        model.put("id", modelName);
        model.put("object", "model");
        model.put("created", created);
        model.put("owned_by", "dounai");
        if (displayName != null && !displayName.isBlank()) {
            model.put("display_name", displayName);
        }
        return model;
    }

    /** 列出厂商公开别名；至少回显一个占位，避免外部客户端模型列表为空时无法选择。 */
    public static Map<String, Object> renderModels(List<String> aliases, long created) {
        if (aliases == null || aliases.isEmpty()) aliases = List.of("dounai");
        List<Map<String, Object>> data = new java.util.ArrayList<>();
        for (String alias : aliases) data.add(renderModel(alias, created));
        Map<String, Object> body = Json.obj();
        body.put("object", "list");
        body.put("data", data);
        return body;
    }

    public static Map<String, Object> renderModelsDetailed(List<ModelRef> models, long created) {
        if (models == null || models.isEmpty()) models = List.of(new ModelRef("dounai", null));
        List<Map<String, Object>> data = new java.util.ArrayList<>();
        for (ModelRef model : models) data.add(renderModel(model.id(), model.displayName(), created));
        Map<String, Object> body = Json.obj();
        body.put("object", "list");
        body.put("data", data);
        return body;
    }

    public static Map<String, Object> error(String message, String type, String code) {
        Map<String, Object> error = Json.obj();
        error.put("message", message);
        error.put("type", type);
        error.put("param", null);
        error.put("code", code);

        Map<String, Object> body = Json.obj();
        body.put("error", error);
        return body;
    }

    public static Map<String, Object> invalidKey() {
        return error("Incorrect API key provided", "invalid_request_error", "invalid_api_key");
    }

    public static Map<String, Object> badRequest(String message) {
        return error(message, "invalid_request_error", null);
    }

    public static Map<String, Object> timeout() {
        return error("The model timed out while generating a response.", "server_error", "timeout");
    }

    public static Map<String, Object> upstreamFailure() {
        return error("The upstream model failed while generating a response.", "server_error", "upstream_error");
    }

    /** 带上游原因的失败（转发失败且调用方不等人时，把原因透出去）。 */
    public static Map<String, Object> upstreamFailure(String message) {
        return error(message == null || message.isBlank()
                ? "The upstream model failed while generating a response." : message, "server_error", "upstream_error");
    }

    public static Map<String, Object> blacklisted() {
        return error("该会话已被拉黑，无法继续发送消息", "invalid_request_error", "thread_blacklisted");
    }

    public static Map<String, Object> rateLimited() {
        return error("新建会话过于频繁，请稍后再试", "rate_limit_error", "rate_limit_exceeded");
    }
}
