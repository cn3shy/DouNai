package io.github.cn3shy.dounai.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.github.cn3shy.dounai.MockUpstream;
import io.github.cn3shy.dounai.core.ProviderStore.Provider;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.ChatMessage;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.Prompt;

class AnthropicProviderClientTest {
    private static Provider provider(String base) {
        return new Provider("id", "alias", base, "sk-key", "model-x", true, 0, 0, "");
    }

    @Test
    void streamsAnthropicMessagesAndSendsHeaders() throws Exception {
        try (MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((req, out) -> {
                assertThat(req.path()).isEqualTo("/anthropic/v1/messages");
                assertThat(req.headers().get("x-api-key")).isEqualTo("sk-key");
                assertThat(req.headers().get("anthropic-version")).isEqualTo("2023-06-01");
                MockUpstream.writeSseHead(out);
                out.write(("event: message_start\n"
                        + "data: {\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":3}}}\n\n"
                        + "event: content_block_start\n"
                        + "data: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"text\",\"text\":\"\"}}\n\n"
                        + "event: content_block_delta\n"
                        + "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"ok\"}}\n\n"
                        + "event: message_delta\n"
                        + "data: {\"type\":\"message_delta\",\"usage\":{\"output_tokens\":2}}\n\n"
                        + "event: message_stop\n"
                        + "data: {\"type\":\"message_stop\"}\n\n").getBytes(StandardCharsets.UTF_8));
            });
            var result = new ProviderClient("anthropic").callProviderStream(
                    provider(upstream.base() + "/anthropic"),
                    new Prompt("model-x", "sys", List.of(new ChatMessage("user", "hi")), 123),
                    5_000, new ProviderClient.AbortHandle(), (content, reasoning) -> {
                    });
            assertThat(result.content()).isEqualTo("ok");
            assertThat(result.usage().inputTokens()).isEqualTo(3);
            assertThat(result.usage().outputTokens()).isEqualTo(2);

            var body = Json.parse(upstream.requests().get(0).body());
            assertThat(body.path("system").asText()).isEqualTo("sys");
            assertThat(body.path("max_tokens").asInt()).isEqualTo(123);
            assertThat(body.path("stream").asBoolean()).isTrue();
            assertThat(body.path("messages").size()).isEqualTo(1);
            assertThat(body.path("messages").get(0).path("role").asText()).isEqualTo("user");
        }
    }

    @Test
    void nonStreamUsesMessagesEndpointAndParsesText() throws Exception {
        try (MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((req, out) -> {
                assertThat(req.path()).isEqualTo("/v1/messages");
                MockUpstream.writeJson(out, 200, "{\"type\":\"message\","
                        + "\"content\":[{\"type\":\"text\",\"text\":\"hello\"}],"
                        + "\"usage\":{\"input_tokens\":4,\"output_tokens\":5}}");
            });
            var result = new ProviderClient("anthropic").callProvider(
                    provider(upstream.base() + "/v1"),
                    new Prompt("model-x", null, List.of(new ChatMessage("user", "hi"))),
                    5_000, new ProviderClient.AbortHandle());
            assertThat(result.content()).isEqualTo("hello");
            assertThat(result.usage().inputTokens()).isEqualTo(4);
            assertThat(result.usage().outputTokens()).isEqualTo(5);

            var body = Json.parse(upstream.requests().get(0).body());
            assertThat(body.path("max_tokens").asInt()).isEqualTo(8192);
            assertThat(body.path("stream").asBoolean()).isFalse();
        }
    }

    @Test
    void explicitMaxTokensWinsOverPromptAndDefault() throws Exception {
        try (MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((req, out) -> MockUpstream.writeJson(out, 200,
                    "{\"content\":[{\"type\":\"text\",\"text\":\"ok\"}]}"));
            new ProviderClient("anthropic").callProvider(
                    provider(upstream.base() + "/anthropic"),
                    new Prompt("model-x", null, List.of(new ChatMessage("user", "hi")), 123),
                    5_000, new ProviderClient.AbortHandle(), 400);
            var body = Json.parse(upstream.requests().get(0).body());
            assertThat(body.path("max_tokens").asInt()).isEqualTo(400);
        }
    }

    @Test
    void streamWithToolsReturnsToolCalls() throws Exception {
        try (MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((req, out) -> {
                var body = Json.parse(req.body());
                assertThat(body.path("tools").get(0).path("name").asText()).isEqualTo("web_search");
                MockUpstream.writeSseHead(out);
                out.write(("event: message_start\n"
                        + "data: {\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":3}}}\n\n"
                        + "event: content_block_start\n"
                        + "data: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"tool_use\",\"id\":\"toolu_1\",\"name\":\"web_search\",\"input\":{}}}\n\n"
                        + "event: content_block_delta\n"
                        + "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"query\\\":\\\"x\\\"}\"}}\n\n"
                        + "event: message_delta\n"
                        + "data: {\"type\":\"message_delta\",\"usage\":{\"output_tokens\":1}}\n\n"
                        + "event: message_stop\n"
                        + "data: {\"type\":\"message_stop\"}\n\n").getBytes(StandardCharsets.UTF_8));
            });
            List<Map<String, Object>> tools = List.of(Map.of(
                    "type", "function",
                    "function", Map.of("name", "web_search", "description", "搜索",
                            "parameters", Map.of("type", "object"))));
            var result = new ProviderClient("anthropic").callProviderStreamWithTools(
                    provider(upstream.base() + "/anthropic"),
                    List.of(Map.of("role", "user", "content", "hi")),
                    tools, 5_000, new ProviderClient.AbortHandle(), (content, reasoning) -> {
                    });
            assertThat(result.toolCalls()).extracting(ProviderClient.ToolCall::name)
                    .containsExactly("web_search");
            assertThat(result.toolCalls().get(0).arguments()).isEqualTo("{\"query\":\"x\"}");
        }
    }

    @Test
    void openAiStreamForwardsPromptMaxTokens() throws Exception {
        try (MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((req, out) -> {
                assertThat(req.path()).isEqualTo("/v1/chat/completions");
                assertThat(Json.parse(req.body()).path("max_tokens").asInt()).isEqualTo(123);
                MockUpstream.writeSseHead(out);
                MockUpstream.writeSseData(out, MockUpstream.contentChunk("ok"));
                out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
            });
            var result = new ProviderClient("openai").callProviderStream(
                    provider(upstream.base() + "/v1"),
                    new Prompt("model-x", null, List.of(new ChatMessage("user", "hi")), 123),
                    5_000, new ProviderClient.AbortHandle(), (content, reasoning) -> {
                    });
            assertThat(result.content()).isEqualTo("ok");
        }
    }

    @Test
    void openAiNonStreamForwardsPromptMaxTokens() throws Exception {
        try (MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((req, out) -> {
                assertThat(Json.parse(req.body()).path("max_tokens").asInt()).isEqualTo(456);
                MockUpstream.writeJson(out, 200,
                        "{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}");
            });
            var result = new ProviderClient("openai").callProvider(
                    provider(upstream.base() + "/v1"),
                    new Prompt("model-x", null, List.of(new ChatMessage("user", "hi")), 456),
                    5_000, new ProviderClient.AbortHandle());
            assertThat(result.content()).isEqualTo("ok");
        }
    }

    @Test
    void streamRequestFallsBackToJsonResponse() throws Exception {
        try (MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((req, out) -> MockUpstream.writeJson(out, 200,
                    "{\"type\":\"message\",\"content\":[{\"type\":\"text\",\"text\":\"json-ok\"}],"
                            + "\"usage\":{\"input_tokens\":2,\"output_tokens\":1}}"));
            var result = new ProviderClient("anthropic").callProviderStream(
                    provider(upstream.base() + "/anthropic"),
                    new Prompt("model-x", null, List.of(new ChatMessage("user", "hi"))),
                    5_000, new ProviderClient.AbortHandle(), (content, reasoning) -> {
                    });
            assertThat(result.content()).isEqualTo("json-ok");
            assertThat(result.usage().outputTokens()).isEqualTo(1);
        }
    }
}
