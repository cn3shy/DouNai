package io.github.cn3shy.dounai.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;

import io.github.cn3shy.dounai.core.ProviderClient.ErrorCode;
import io.github.cn3shy.dounai.core.ProviderClient.ProviderError;
import io.github.cn3shy.dounai.core.ProviderClient.ProviderResult;
import io.github.cn3shy.dounai.core.ProviderClient.TokenUsage;
import io.github.cn3shy.dounai.core.ProviderStore.Provider;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.ImagePart;

/**
 * Anthropic Messages 上游适配：把内部 OpenAI 风格的消息与工具转成 Anthropic 请求体，
 * 并解析非流式响应。流式累积器由 Task 3 在同一文件追加。
 */
public final class AnthropicUpstream {
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private AnthropicUpstream() {
    }

    /** baseUrl 已以 /v1 结尾时直接拼 /messages，否则补 /v1/messages。 */
    public static String endpoint(Provider provider) {
        String base = provider.baseUrl() == null ? "" : provider.baseUrl().trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        return base.endsWith("/v1") ? base + "/messages" : base + "/v1/messages";
    }

    /**
     * 组装 Anthropic Messages 请求体。system/developer 消息会并入顶层 {@code system}，
     * 内部消息里的 {@code _dounai_blocks}（thinking 等原始块）插到 assistant content 前面；
     * 其中的 tool_use 会被忽略，tool_use 一律由 tool_calls 合成。
     */
    public static Map<String, Object> body(Provider provider, String system,
                                           List<Map<String, Object>> messages,
                                           List<Map<String, Object>> tools,
                                           int maxTokens, boolean stream) {
        List<String> systemParts = new ArrayList<>();
        if (system != null && !system.isBlank()) systemParts.add(system);
        List<Map<String, Object>> converted = convertMessages(messages, systemParts);

        Map<String, Object> body = Json.obj();
        body.put("model", provider.model());
        if (!systemParts.isEmpty()) body.put("system", String.join("\n\n", systemParts));
        body.put("messages", converted);
        if (tools != null && !tools.isEmpty()) body.put("tools", tools(tools));
        body.put("max_tokens", maxTokens);
        body.put("stream", stream);
        return body;
    }

    /** OpenAI 工具定义 {type:function, function:{...}} → Anthropic {name, description, input_schema}。 */
    public static List<Map<String, Object>> tools(List<Map<String, Object>> openAiTools) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (openAiTools == null) return out;
        for (Map<String, Object> tool : openAiTools) {
            if (tool == null) continue;
            Map<?, ?> function = asMap(tool.get("function"));
            if (function == null) continue;
            String name = string(function.get("name"));
            if (name.isBlank()) continue;

            Map<String, Object> converted = Json.obj();
            converted.put("name", name);
            Object description = function.get("description");
            if (description instanceof String text && !text.isEmpty()) {
                converted.put("description", text);
            }
            Map<?, ?> parameters = asMap(function.get("parameters"));
            converted.put("input_schema", parameters == null ? Map.of("type", "object") : parameters);
            out.add(converted);
        }
        return out;
    }

    /**
     * 非流式响应：累积 text 块作为正文；thinking 块对 ProviderResult 不可见，但必须容忍。
     * usage 字段为 input_tokens / output_tokens / cache_read_input_tokens；正文为空抛 UPSTREAM_EMPTY。
     */
    public static ProviderResult parseNonStream(JsonNode data) {
        StringBuilder text = new StringBuilder();
        if (data != null && data.isObject()) {
            JsonNode content = data.get("content");
            if (content != null && content.isArray()) {
                for (JsonNode block : content) {
                    if (block == null || !block.isObject()) continue;
                    if ("text".equals(block.path("type").asText(""))) {
                        String piece = block.path("text").asText("");
                        if (!piece.isEmpty()) text.append(piece);
                    }
                }
            }
        }
        if (text.toString().trim().isEmpty()) {
            throw new ProviderError(ErrorCode.UPSTREAM_EMPTY, "上游返回了空内容");
        }

        TokenUsage usage = TokenUsage.UNKNOWN;
        if (data != null && data.has("usage")) {
            JsonNode raw = data.get("usage");
            usage = new TokenUsage(raw.path("input_tokens").asLong(-1),
                    raw.path("output_tokens").asLong(-1),
                    raw.path("cache_read_input_tokens").asLong(-1));
        }
        return new ProviderResult(text.toString(), usage);
    }

    private static List<Map<String, Object>> convertMessages(List<Map<String, Object>> messages,
                                                             List<String> systemParts) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (messages == null) return out;
        for (Map<String, Object> message : messages) {
            if (message == null) continue;
            String role = string(message.get("role"));
            if ("system".equals(role) || "developer".equals(role)) {
                String text = contentText(message.get("content"));
                if (!text.isBlank()) systemParts.add(text);
                continue;
            }
            if ("tool".equals(role)) {
                Map<String, Object> converted = convertToolResult(message);
                if (converted != null) out.add(converted);
                continue;
            }
            if (!"user".equals(role) && !"assistant".equals(role)) continue;
            Map<String, Object> converted = "assistant".equals(role)
                    ? convertAssistant(message) : convertUser(message);
            if (converted != null) out.add(converted);
        }
        return out;
    }

    private static Map<String, Object> convertUser(Map<String, Object> message) {
        Object content = convertContent(message.get("content"));
        if (isEmptyContent(content)) return null;
        Map<String, Object> out = Json.obj();
        out.put("role", "user");
        out.put("content", content);
        return out;
    }

    private static Map<String, Object> convertAssistant(Map<String, Object> message) {
        List<Map<String, Object>> content = new ArrayList<>();
        // thinking 等原始块必须排在正文与 tool_use 前面，Anthropic 才接受回传
        addRawBlocks(message.get("_dounai_blocks"), content);

        Object raw = message.get("content");
        if (raw instanceof String text) {
            if (!text.isEmpty()) content.add(textBlock(text));
        } else if (raw instanceof List<?> list) {
            content.addAll(convertParts(list));
        }
        addToolUses(message.get("tool_calls"), content);

        if (content.isEmpty()) return null;
        Map<String, Object> out = Json.obj();
        out.put("role", "assistant");
        out.put("content", content);
        return out;
    }

    private static Map<String, Object> convertToolResult(Map<String, Object> message) {
        String id = string(message.get("tool_call_id"));
        if (id.isBlank()) return null;
        Map<String, Object> block = Json.obj();
        block.put("type", "tool_result");
        block.put("tool_use_id", id);
        block.put("content", contentText(message.get("content")));

        Map<String, Object> out = Json.obj();
        out.put("role", "user");
        out.put("content", List.of(block));
        return out;
    }

    /** 字符串内容原样保留；数组内容把 OpenAI text/image_url 部件转成 Anthropic 块。 */
    private static Object convertContent(Object raw) {
        if (raw instanceof List<?> list) return convertParts(list);
        return contentText(raw);
    }

    private static List<Map<String, Object>> convertParts(List<?> parts) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object raw : parts) {
            Map<?, ?> part = asMap(raw);
            if (part == null) continue;
            String type = string(part.get("type"));
            if ("text".equals(type)) {
                String text = string(part.get("text"));
                if (!text.isEmpty()) out.add(textBlock(text));
            } else if ("image_url".equals(type)) {
                Map<String, Object> image = imageBlock(part.get("image_url"));
                if (image != null) out.add(image);
            }
        }
        return out;
    }

    /** data:&lt;mime&gt;;base64,&lt;data&gt; → Anthropic image 块；非 data URI / 非白名单类型跳过。 */
    private static Map<String, Object> imageBlock(Object rawImageUrl) {
        String url;
        Map<?, ?> holder = asMap(rawImageUrl);
        url = holder != null ? string(holder.get("url")) : string(rawImageUrl);
        if (!url.startsWith("data:")) return null;

        int comma = url.indexOf(',');
        if (comma < 0) return null;
        String meta = url.substring("data:".length(), comma);
        int semicolon = meta.indexOf(';');
        if (semicolon <= 0) return null;
        String mime = meta.substring(0, semicolon);
        String encoding = meta.substring(semicolon + 1);
        String data = url.substring(comma + 1);
        if (!"base64".equalsIgnoreCase(encoding) || data.isEmpty()
                || !ImagePart.allowedType(mime)) {
            return null;
        }

        Map<String, Object> source = Json.obj();
        source.put("type", "base64");
        source.put("media_type", mime.toLowerCase(Locale.ROOT));
        source.put("data", data);

        Map<String, Object> block = Json.obj();
        block.put("type", "image");
        block.put("source", source);
        return block;
    }

    private static void addToolUses(Object rawCalls, List<Map<String, Object>> content) {
        if (!(rawCalls instanceof List<?> calls)) return;
        for (Object raw : calls) {
            Map<?, ?> call = asMap(raw);
            if (call == null) continue;
            Map<?, ?> function = asMap(call.get("function"));
            if (function == null) continue;
            String name = string(function.get("name"));
            if (name.isBlank()) continue;
            Map<String, Object> block = Json.obj();
            block.put("type", "tool_use");
            block.put("id", string(call.get("id")));
            block.put("name", name);
            block.put("input", parseArguments(function.get("arguments")));
            content.add(block);
        }
    }

    private static Map<String, Object> parseArguments(Object raw) {
        JsonNode node = Json.tryParse(string(raw));
        if (node == null || !node.isObject()) return Json.obj();
        return Json.MAPPER.convertValue(node, MAP_TYPE);
    }

    /**
     * _dounai_blocks 的原始块：直接给 Map，或 Task 4 的 AssistantBlock(type, raw) record。
     * 只回传 thinking 等块；tool_use 由 tool_calls 统一合成，避免同一个调用被发两次。
     */
    private static void addRawBlocks(Object raw, List<Map<String, Object>> content) {
        if (!(raw instanceof List<?> blocks)) return;
        for (Object item : blocks) {
            Map<String, Object> block = rawBlock(item);
            if (block == null || block.isEmpty()) continue;
            if ("tool_use".equals(string(block.get("type")))) continue;
            content.add(block);
        }
    }

    private static Map<String, Object> rawBlock(Object item) {
        if (item == null) return null;
        Map<?, ?> map = asMap(item);
        if (map != null) {
            Map<String, Object> copy = Json.obj();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() != null) copy.put(String.valueOf(entry.getKey()), entry.getValue());
            }
            return copy;
        }
        try {
            JsonNode node = Json.MAPPER.valueToTree(item);
            if (node != null && node.isObject() && node.get("raw") != null && node.get("raw").isObject()) {
                node = node.get("raw");
            }
            if (node == null || !node.isObject()) return null;
            return Json.MAPPER.convertValue(node, MAP_TYPE);
        } catch (IllegalArgumentException e) {
            // 无法识别的内部块类型：跳过，不让单个坏块拖垮整个请求
            return null;
        }
    }

    private static Map<String, Object> textBlock(String text) {
        Map<String, Object> block = Json.obj();
        block.put("type", "text");
        block.put("text", text);
        return block;
    }

    private static String contentText(Object content) {
        if (content instanceof List<?> parts) {
            StringBuilder text = new StringBuilder();
            for (Object raw : parts) {
                Map<?, ?> part = asMap(raw);
                if (part != null && "text".equals(string(part.get("type")))) {
                    text.append(string(part.get("text")));
                }
            }
            return text.toString();
        }
        return string(content);
    }

    private static boolean isEmptyContent(Object content) {
        if (content instanceof String text) return text.isEmpty();
        if (content instanceof List<?> list) return list.isEmpty();
        return true;
    }

    private static Map<?, ?> asMap(Object value) {
        return value instanceof Map<?, ?> map ? map : null;
    }

    private static String string(Object value) {
        if (value == null) return "";
        return value instanceof String text ? text : String.valueOf(value);
    }
}
