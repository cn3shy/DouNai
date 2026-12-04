package io.github.cn3shy.dounai.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;

import io.github.cn3shy.dounai.core.ProviderClient.ErrorCode;
import io.github.cn3shy.dounai.core.ProviderClient.ProviderError;
import io.github.cn3shy.dounai.core.ProviderClient.ProviderResult;
import io.github.cn3shy.dounai.core.ProviderStore.Provider;

class AnthropicUpstreamTest {

    private static Provider provider() {
        return new Provider("id", "alias", "https://api.example.com", "sk-key", "model-x",
                true, 0L, 0L, "显示名");
    }

    private static Provider providerWithBase(String baseUrl) {
        return new Provider("id", "alias", baseUrl, "sk-key", "model-x", true, 0L, 0L, "显示名");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> messages(Map<String, Object> body) {
        return (List<Map<String, Object>>) body.get("messages");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> contentOf(Map<String, Object> message) {
        return (List<Map<String, Object>>) message.get("content");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> toolsOf(Map<String, Object> body) {
        return (List<Map<String, Object>>) body.get("tools");
    }

    @Test
    void convertsMessagesImagesAndTools() {
        var body = AnthropicUpstream.body(provider(), "你是助手",
                List.of(Map.of("role", "user", "content", List.of(
                        Map.of("type", "text", "text", "看图"),
                        Map.of("type", "image_url", "image_url",
                                Map.of("url", "data:image/png;base64,AAAA"))))),
                List.of(Map.of("type", "function", "function", Map.of(
                        "name", "web_search", "description", "搜索",
                        "parameters", Map.of("type", "object")))),
                8192, true);

        assertThat(body.get("system")).isEqualTo("你是助手");
        assertThat(body.get("max_tokens")).isEqualTo(8192);
        assertThat(body.get("stream")).isEqualTo(true);

        assertThat(messages(body)).hasSize(1);
        List<Map<String, Object>> content = contentOf(messages(body).get(0));
        assertThat(content).containsExactly(
                Map.of("type", "text", "text", "看图"),
                Map.of("type", "image",
                        "source", Map.of("type", "base64", "media_type", "image/png", "data", "AAAA")));

        assertThat(toolsOf(body)).containsExactly(Map.of(
                "name", "web_search",
                "description", "搜索",
                "input_schema", Map.of("type", "object")));
    }

    @Test
    void keepsPlainTextContentAsString() {
        var body = AnthropicUpstream.body(provider(), null,
                List.of(Map.of("role", "user", "content", "纯文本")),
                null, 1024, false);

        assertThat(body).doesNotContainKey("system");
        assertThat(body).doesNotContainKey("tools");
        assertThat(body.get("stream")).isEqualTo(false);
        assertThat(messages(body).get(0)).isEqualTo(Map.of("role", "user", "content", "纯文本"));
    }

    @Test
    void mergesSystemAndDeveloperMessagesIntoTopLevelSystem() {
        var body = AnthropicUpstream.body(provider(), "顶层",
                List.of(
                        Map.of("role", "system", "content", "系统消息"),
                        Map.of("role", "developer", "content",
                                List.of(Map.of("type", "text", "text", "开发者"))),
                        Map.of("role", "user", "content", "你好")),
                null, 1024, true);

        assertThat(body.get("system")).isEqualTo("顶层\n\n系统消息\n\n开发者");
        assertThat(messages(body)).containsExactly(Map.of("role", "user", "content", "你好"));
    }

    @Test
    void convertsAssistantToolCallsAndToolResults() {
        Map<String, Object> assistant = new LinkedHashMap<>();
        assistant.put("role", "assistant");
        assistant.put("content", "我来搜索");
        assistant.put("tool_calls", List.of(Map.of(
                "id", "call_1",
                "type", "function",
                "function", Map.of("name", "web_search", "arguments", "{\"query\":\"天气\"}"))));

        var body = AnthropicUpstream.body(provider(), null,
                List.of(assistant,
                        Map.of("role", "tool", "tool_call_id", "call_1", "content", "搜索结果")),
                null, 8192, true);

        List<Map<String, Object>> converted = messages(body);
        assertThat(converted).hasSize(2);
        assertThat(converted.get(0).get("role")).isEqualTo("assistant");
        assertThat(contentOf(converted.get(0))).containsExactly(
                Map.of("type", "text", "text", "我来搜索"),
                Map.of("type", "tool_use", "id", "call_1", "name", "web_search",
                        "input", Map.of("query", "天气")));

        assertThat(converted.get(1).get("role")).isEqualTo("user");
        assertThat(contentOf(converted.get(1))).containsExactly(
                Map.of("type", "tool_result", "tool_use_id", "call_1", "content", "搜索结果"));
    }

    @Test
    void insertsDounaiBlocksBeforeTextAndToolUse() {
        Map<String, Object> thinking = Map.of(
                "type", "thinking", "thinking", "想一想", "signature", "sig");
        Map<String, Object> assistant = new LinkedHashMap<>();
        assistant.put("role", "assistant");
        assistant.put("content", "好的");
        assistant.put("_dounai_blocks", List.of(thinking));
        assistant.put("tool_calls", List.of(Map.of(
                "id", "call_2",
                "type", "function",
                "function", Map.of("name", "web_search", "arguments", "{\"query\":\"新闻\"}"))));

        var body = AnthropicUpstream.body(provider(), null, List.of(assistant), null, 8192, true);

        List<Map<String, Object>> content = contentOf(messages(body).get(0));
        assertThat(content).hasSize(3);
        assertThat(content.get(0)).isEqualTo(thinking);
        assertThat(content.get(1)).isEqualTo(Map.of("type", "text", "text", "好的"));
        assertThat(content.get(2).get("type")).isEqualTo("tool_use");
        assertThat(content.get(2).get("id")).isEqualTo("call_2");
    }

    @Test
    void skipsRawToolUseBlocksBecauseToolCallsSynthesizeThem() {
        Map<String, Object> thinking = Map.of(
                "type", "thinking", "thinking", "想", "signature", "sig");
        Map<String, Object> rawToolUse = Map.of(
                "type", "tool_use", "id", "call_3", "name", "web_search",
                "input", Map.of("query", "旧参数"));
        Map<String, Object> assistant = new LinkedHashMap<>();
        assistant.put("role", "assistant");
        assistant.put("content", "查一下");
        assistant.put("_dounai_blocks", List.of(thinking, rawToolUse));
        assistant.put("tool_calls", List.of(Map.of(
                "id", "call_3",
                "type", "function",
                "function", Map.of("name", "web_search", "arguments", "{\"query\":\"新参数\"}"))));

        var body = AnthropicUpstream.body(provider(), null, List.of(assistant), null, 8192, true);

        List<Map<String, Object>> content = contentOf(messages(body).get(0));
        assertThat(content).hasSize(3);
        assertThat(content.get(0)).isEqualTo(thinking);
        assertThat(content.stream().filter(block -> "tool_use".equals(block.get("type"))).count())
                .isEqualTo(1);
        assertThat(content.get(2)).isEqualTo(Map.of(
                "type", "tool_use", "id", "call_3", "name", "web_search",
                "input", Map.of("query", "新参数")));
    }

    /** Task 4 的 AssistantBlock 是 record(type, raw)；转换器应取出 raw 原样回传。 */
    private record RawBlock(String type, Map<String, Object> raw) {
    }

    @Test
    void unwrapsAssistantBlockRecordsInDounaiBlocks() {
        Map<String, Object> thinking = Map.of(
                "type", "thinking", "thinking", "想", "signature", "sig");
        Map<String, Object> assistant = new LinkedHashMap<>();
        assistant.put("role", "assistant");
        assistant.put("content", "答");
        assistant.put("_dounai_blocks", List.of(new RawBlock("thinking", thinking)));

        var body = AnthropicUpstream.body(provider(), null, List.of(assistant), null, 8192, true);

        assertThat(contentOf(messages(body).get(0))).containsExactly(
                thinking, Map.of("type", "text", "text", "答"));
    }

    @Test
    void skipsInvalidImageDataUris() {
        var body = AnthropicUpstream.body(provider(), null,
                List.of(Map.of("role", "user", "content", List.of(
                        Map.of("type", "text", "text", "看看"),
                        Map.of("type", "image_url", "image_url",
                                Map.of("url", "https://example.com/a.png")),
                        Map.of("type", "image_url", "image_url",
                                Map.of("url", "data:image/png,AAAA")),
                        Map.of("type", "image_url", "image_url",
                                Map.of("url", "data:image/gif;base64,AAAA"))))),
                null, 1024, true);

        assertThat(contentOf(messages(body).get(0)))
                .containsExactly(Map.of("type", "text", "text", "看看"));
    }

    @Test
    void parsesNonStreamTextAndUsageIgnoringThinking() throws Exception {
        JsonNode data = Json.parse("""
                {"content":[
                   {"type":"thinking","thinking":"内心"},
                   {"type":"text","text":"你好"},
                   {"type":"tool_use","id":"call_1","name":"web_search","input":{}},
                   {"type":"text","text":"，世界"}
                 ],
                 "usage":{"input_tokens":7,"output_tokens":3,"cache_read_input_tokens":5}}
                """);

        ProviderResult result = AnthropicUpstream.parseNonStream(data);

        assertThat(result.content()).isEqualTo("你好，世界");
        assertThat(result.usage().inputTokens()).isEqualTo(7);
        assertThat(result.usage().outputTokens()).isEqualTo(3);
        assertThat(result.usage().cacheReadTokens()).isEqualTo(5);
    }

    @Test
    void emptyNonStreamContentThrowsUpstreamEmpty() throws Exception {
        JsonNode data = Json.parse("""
                {"content":[{"type":"thinking","thinking":"只有思考"}],"usage":{}}
                """);

        assertThatThrownBy(() -> AnthropicUpstream.parseNonStream(data))
                .isInstanceOf(ProviderError.class)
                .satisfies(error -> assertThat(((ProviderError) error).code())
                        .isEqualTo(ErrorCode.UPSTREAM_EMPTY));
    }

    @Test
    void endpointAppendsMessagesWithV1Rule() {
        assertThat(AnthropicUpstream.endpoint(providerWithBase("https://api.example.com")))
                .isEqualTo("https://api.example.com/v1/messages");
        assertThat(AnthropicUpstream.endpoint(providerWithBase("https://api.example.com/v1")))
                .isEqualTo("https://api.example.com/v1/messages");
        assertThat(AnthropicUpstream.endpoint(providerWithBase("https://api.example.com/v1/")))
                .isEqualTo("https://api.example.com/v1/messages");
    }
}
