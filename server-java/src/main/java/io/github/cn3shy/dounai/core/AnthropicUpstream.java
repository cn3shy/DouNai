package io.github.cn3shy.dounai.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;

import io.github.cn3shy.dounai.core.ProviderClient.AssistantBlock;
import io.github.cn3shy.dounai.core.ProviderClient.ErrorCode;
import io.github.cn3shy.dounai.core.ProviderClient.ProviderError;
import io.github.cn3shy.dounai.core.ProviderClient.ProviderResult;
import io.github.cn3shy.dounai.core.ProviderClient.StreamListener;
import io.github.cn3shy.dounai.core.ProviderClient.StreamResult;
import io.github.cn3shy.dounai.core.ProviderClient.TokenUsage;
import io.github.cn3shy.dounai.core.ProviderClient.ToolCall;
import io.github.cn3shy.dounai.core.ProviderStore.Provider;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.ImagePart;

/**
 * Anthropic Messages 上游适配：把内部 OpenAI 风格的消息与工具转成 Anthropic 请求体，
 * 解析非流式响应，并提供流式事件累积器。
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

    /** 流式端点忽略 stream=true 直接回 JSON 时的一次性结果：正文、思考、工具调用与原始块。 */
    public static StreamResult parseNonStreamResult(JsonNode data) {
        StringBuilder text = new StringBuilder();
        StringBuilder reasoning = new StringBuilder();
        List<ToolCall> toolCalls = new ArrayList<>();
        List<AssistantBlock> assistantBlocks = new ArrayList<>();
        JsonNode content = data == null ? null : data.get("content");
        if (content != null && content.isArray()) {
            for (JsonNode block : content) {
                if (block == null || !block.isObject()) continue;
                switch (block.path("type").asText("")) {
                    case "text" -> text.append(block.path("text").asText(""));
                    case "thinking" -> {
                        reasoning.append(block.path("thinking").asText(""));
                        assistantBlocks.add(new AssistantBlock("thinking", objectMap(block)));
                    }
                    case "tool_use" -> {
                        String name = block.path("name").asText("");
                        if (name.isBlank()) continue;
                        String id = block.path("id").asText("");
                        if (id.isBlank()) id = "call_" + toolCalls.size();
                        JsonNode input = block.get("input");
                        toolCalls.add(new ToolCall(id, name, input == null ? "{}" : Json.stringify(input)));
                        assistantBlocks.add(new AssistantBlock("tool_use", objectMap(block)));
                    }
                    default -> {
                        // 未知块类型：忽略
                    }
                }
            }
        }
        if (text.toString().trim().isEmpty() && reasoning.toString().trim().isEmpty()
                && toolCalls.isEmpty()) {
            throw new ProviderError(ErrorCode.UPSTREAM_EMPTY, "上游返回了空内容");
        }
        TokenUsage usage = TokenUsage.UNKNOWN;
        if (data != null && data.has("usage")) {
            JsonNode raw = data.get("usage");
            usage = new TokenUsage(raw.path("input_tokens").asLong(-1),
                    raw.path("output_tokens").asLong(-1),
                    raw.path("cache_read_input_tokens").asLong(-1));
        }
        return new StreamResult(text.toString(), reasoning.toString(), usage, toolCalls, assistantBlocks);
    }

    private static Map<String, Object> objectMap(JsonNode node) {
        return Json.MAPPER.convertValue(node, MAP_TYPE);
    }

    /**
     * Anthropic Messages SSE 累积器：按 content block index 维护 thinking / text / tool_use 状态，
     * 逐事件回调 listener，最后组装成 {@link StreamResult}。
     */
    public static final class StreamAccumulator {
        private final StreamListener listener;
        private final Map<Integer, BlockState> blocks = new TreeMap<>();
        private final StringBuilder content = new StringBuilder();
        private final StringBuilder reasoning = new StringBuilder();
        private long inputTokens = -1;
        private long outputTokens = -1;
        private long cacheReadTokens = -1;

        public StreamAccumulator(StreamListener listener) {
            this.listener = listener == null ? (contentDelta, reasoningDelta) -> {
            } : listener;
        }

        /** 消费一个 SSE 事件；eventName 缺失时回退到 data.type。error 事件抛 ProviderError。 */
        public void accept(String eventName, JsonNode data) {
            if (data == null || !data.isObject()) return;
            String dataType = data.path("type").asText("");
            String event = dataType.isEmpty() ? (eventName == null ? "" : eventName) : dataType;
            if ("error".equals(event)) {
                throw new ProviderError(ErrorCode.UPSTREAM_HTTP_ERROR, upstreamErrorMessage(data));
            }
            switch (event) {
                case "message_start" -> readMessageStart(data);
                case "content_block_start" -> startBlock(data);
                case "content_block_delta" -> applyDelta(data);
                case "message_delta" -> readMessageDelta(data);
                default -> {
                    // ping / message_stop / content_block_stop / 未知事件：忽略
                }
            }
        }

        public StreamResult result() {
            List<ToolCall> toolCalls = new ArrayList<>();
            List<AssistantBlock> assistantBlocks = new ArrayList<>();
            for (BlockState state : blocks.values()) {
                switch (state.type == null ? "" : state.type) {
                    case "thinking" -> assistantBlocks.add(
                            new AssistantBlock("thinking", thinkingBlock(state)));
                    case "tool_use" -> {
                        if (state.toolName != null && !state.toolName.isBlank()) {
                            String id = state.toolId == null || state.toolId.isBlank()
                                    ? "call_" + state.index : state.toolId;
                            toolCalls.add(new ToolCall(id, state.toolName, toolArguments(state)));
                            assistantBlocks.add(new AssistantBlock("tool_use", toolUseBlock(state, id)));
                        }
                    }
                    default -> {
                        // text 块由 content 承载，不需要回传
                    }
                }
            }
            return new StreamResult(content.toString(), reasoning.toString(),
                    new TokenUsage(inputTokens, outputTokens, cacheReadTokens), toolCalls, assistantBlocks);
        }

        private void readMessageStart(JsonNode data) {
            JsonNode usage = data.path("message").path("usage");
            inputTokens = token(usage, "input_tokens", inputTokens);
            cacheReadTokens = token(usage, "cache_read_input_tokens", cacheReadTokens);
        }

        private void readMessageDelta(JsonNode data) {
            JsonNode usage = data.path("usage");
            outputTokens = token(usage, "output_tokens", outputTokens);
            inputTokens = token(usage, "input_tokens", inputTokens);
            cacheReadTokens = token(usage, "cache_read_input_tokens", cacheReadTokens);
        }

        private void startBlock(JsonNode data) {
            BlockState state = state(data);
            JsonNode block = data.get("content_block");
            if (block == null || !block.isObject()) return;
            String type = block.path("type").asText("");
            if (!type.isEmpty()) state.type = type;
            switch (type) {
                case "thinking" -> {
                    String thinking = block.path("thinking").asText("");
                    if (!thinking.isEmpty()) {
                        state.thinking.append(thinking);
                        reasoning.append(thinking);
                        listener.onDelta("", thinking);
                    }
                    String signature = block.path("signature").asText("");
                    if (!signature.isEmpty()) state.signature.append(signature);
                }
                case "text" -> {
                    String text = block.path("text").asText("");
                    if (!text.isEmpty()) {
                        state.text.append(text);
                        content.append(text);
                        listener.onDelta(text, "");
                    }
                }
                case "tool_use" -> {
                    state.toolId = block.path("id").asText("");
                    state.toolName = block.path("name").asText("");
                    JsonNode input = block.get("input");
                    if (input != null && input.isObject() && input.size() > 0) {
                        state.startInput = Json.MAPPER.convertValue(input, MAP_TYPE);
                    }
                }
                default -> {
                    // 未知块类型：忽略，不影响其余内容
                }
            }
        }

        private void applyDelta(JsonNode data) {
            BlockState state = state(data);
            JsonNode delta = data.get("delta");
            if (delta == null || !delta.isObject()) return;
            switch (delta.path("type").asText("")) {
                case "text_delta" -> {
                    String piece = delta.path("text").asText("");
                    if (piece.isEmpty()) return;
                    if (state.type == null || state.type.isEmpty()) state.type = "text";
                    state.text.append(piece);
                    content.append(piece);
                    listener.onDelta(piece, "");
                }
                case "thinking_delta" -> {
                    String piece = delta.path("thinking").asText("");
                    if (piece.isEmpty()) return;
                    if (state.type == null || state.type.isEmpty()) state.type = "thinking";
                    state.thinking.append(piece);
                    reasoning.append(piece);
                    listener.onDelta("", piece);
                }
                case "signature_delta" -> {
                    String piece = delta.path("signature").asText("");
                    if (!piece.isEmpty()) state.signature.append(piece);
                }
                case "input_json_delta" -> {
                    String piece = delta.path("partial_json").asText("");
                    if (piece.isEmpty()) return;
                    if (state.type == null || state.type.isEmpty()) state.type = "tool_use";
                    state.toolArgs.append(piece);
                }
                default -> {
                    // 未知 delta 类型：忽略
                }
            }
        }

        private BlockState state(JsonNode data) {
            int index = data.path("index").isInt() ? data.path("index").asInt() : 0;
            return blocks.computeIfAbsent(index, key -> new BlockState(key));
        }

        private static long token(JsonNode usage, String field, long fallback) {
            if (usage == null || !usage.isObject()) return fallback;
            JsonNode node = usage.get(field);
            return node != null && node.isNumber() ? node.asLong() : fallback;
        }

        private static Map<String, Object> thinkingBlock(BlockState state) {
            Map<String, Object> block = Json.obj();
            block.put("type", "thinking");
            block.put("thinking", state.thinking.toString());
            if (state.signature.length() > 0) block.put("signature", state.signature.toString());
            return block;
        }

        private static Map<String, Object> toolUseBlock(BlockState state, String id) {
            Map<String, Object> block = Json.obj();
            block.put("type", "tool_use");
            block.put("id", id);
            block.put("name", state.toolName);
            block.put("input", toolInput(state));
            return block;
        }

        private static String toolArguments(BlockState state) {
            if (state.toolArgs.length() > 0) return state.toolArgs.toString();
            if (state.startInput != null) return Json.stringify(state.startInput);
            return "{}";
        }

        private static Map<String, Object> toolInput(BlockState state) {
            if (state.toolArgs.length() > 0) {
                JsonNode node = Json.tryParse(state.toolArgs.toString());
                if (node != null && node.isObject()) {
                    return Json.MAPPER.convertValue(node, MAP_TYPE);
                }
                return Json.obj();
            }
            return state.startInput == null ? Json.obj() : state.startInput;
        }

        /** 单个 content block 的累积状态。 */
        private static final class BlockState {
            final int index;
            String type = "";
            final StringBuilder text = new StringBuilder();
            final StringBuilder thinking = new StringBuilder();
            final StringBuilder signature = new StringBuilder();
            String toolId = "";
            String toolName = "";
            final StringBuilder toolArgs = new StringBuilder();
            Map<String, Object> startInput;

            BlockState(int index) {
                this.index = index;
            }
        }
    }

    private static String upstreamErrorMessage(JsonNode data) {
        JsonNode error = data == null ? null : data.get("error");
        String message = "";
        if (error != null) {
            if (error.isTextual()) {
                message = error.asText();
            } else if (error.isObject()) {
                message = error.path("message").asText("");
            }
        }
        if (message.isBlank()) message = data == null ? "" : data.path("message").asText("");
        return message.isBlank() ? "上游在流式响应中返回错误" : message;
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
                if (converted != null) mergeToolResult(out, converted);
                continue;
            }
            if (!"user".equals(role) && !"assistant".equals(role)) continue;
            Map<String, Object> converted = "assistant".equals(role)
                    ? convertAssistant(message) : convertUser(message);
            if (converted != null) out.add(converted);
        }
        return out;
    }

    /**
     * 并行工具调用会连续产生多条 tool 消息：Anthropic 要求同一个 assistant 消息里所有
     * tool_use 的 tool_result 都放在紧随其后的同一条 user 消息中，因此合并相邻的 tool_result。
     */
    private static void mergeToolResult(List<Map<String, Object>> out, Map<String, Object> converted) {
        if (!out.isEmpty() && "user".equals(string(out.get(out.size() - 1).get("role")))) {
            Map<String, Object> previous = out.get(out.size() - 1);
            List<Map<String, Object>> blocks = new ArrayList<>(contentBlocks(previous.get("content")));
            blocks.addAll(contentBlocks(converted.get("content")));
            previous.put("content", blocks);
            return;
        }
        out.add(converted);
    }

    /** 把已有 content（字符串或块数组）统一成可追加的块数组。 */
    private static List<Map<String, Object>> contentBlocks(Object content) {
        List<Map<String, Object>> blocks = new ArrayList<>();
        if (content instanceof List<?> list) {
            for (Object item : list) {
                Map<?, ?> map = asMap(item);
                if (map == null) continue;
                Map<String, Object> block = Json.obj();
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    if (entry.getKey() != null) block.put(String.valueOf(entry.getKey()), entry.getValue());
                }
                blocks.add(block);
            }
        } else {
            String text = string(content);
            if (!text.isEmpty()) blocks.add(textBlock(text));
        }
        return blocks;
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
