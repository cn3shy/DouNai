package io.github.cn3shy.dounai.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.github.cn3shy.dounai.MockUpstream;
import io.github.cn3shy.dounai.TestDb;
import io.github.cn3shy.dounai.config.DounaiProperties;
import io.github.cn3shy.dounai.core.ProviderClient.AbortHandle;
import io.github.cn3shy.dounai.core.ProviderClient.StreamResult;
import io.github.cn3shy.dounai.core.ProviderStore.ProviderInput;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.ChatMessage;

class ToolAgentTest {

    private static DounaiProperties properties(String searchBaseUrl) {
        return new DounaiProperties(
                null, null, 60_000, "dounai",
                15_000, 20_000, 1,
                new DounaiProperties.Page("豆奶", "", "", 0, searchBaseUrl));
    }

    /** 第一轮回 tool_calls，第二轮（看到 tool 消息后）回正文。 */
    private static void setChatHandler(MockUpstream chat, String toolName, String arguments, String finalAnswer) {
        chat.setHandler((request, out) -> {
            boolean toolRound = request.body().contains("\"role\":\"tool\"");
            MockUpstream.writeSseHead(out);
            if (toolRound) {
                MockUpstream.writeSseData(out, MockUpstream.contentChunk(finalAnswer));
            } else {
                MockUpstream.writeSseData(out, Json.stringify(toolCallChunk(toolName, arguments)));
            }
            out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
            out.flush();
        });
    }

    private static Map<String, Object> toolCallChunk(String name, String arguments) {
        Map<String, Object> function = Json.obj();
        function.put("name", name);
        function.put("arguments", arguments);
        Map<String, Object> call = Json.obj();
        call.put("index", 0);
        call.put("id", "call_1");
        call.put("type", "function");
        call.put("function", function);
        Map<String, Object> delta = Json.obj();
        delta.put("tool_calls", List.of(call));
        Map<String, Object> choice = Json.obj();
        choice.put("index", 0);
        choice.put("delta", delta);
        Map<String, Object> chunk = Json.obj();
        chunk.put("choices", List.of(choice));
        return chunk;
    }

    @Test
    void executesSearchToolAndFeedsResultBack() throws Exception {
        try (TestDb db = new TestDb(); MockUpstream chat = new MockUpstream();
             MockUpstream search = new MockUpstream()) {
            ProviderStore providers = new ProviderStore(db.jdbc());
            var provider = providers.createProvider(new ProviderInput(
                    "测试厂商", chat.base() + "/v1", "upstream-key", "upstream-model", true));
            search.setHandler((request, out) -> MockUpstream.writeJson(out, 200, Json.stringify(Map.of(
                    "results", List.of(Map.of(
                            "title", "搜索结果标题",
                            "url", "https://example.com",
                            "content", "搜索结果摘要"))))));
            setChatHandler(chat, "web_search", "{\"query\":\"今天的新闻\"}", "最终回答");

            ToolAgent agent = new ToolAgent(new ProviderClient(), new SearchService(properties(search.base())));
            List<String> deltas = new ArrayList<>();
            StreamResult result = agent.runWithSearch(provider, "你是助手",
                    List.of(new ChatMessage("user", "今天有什么新闻")),
                    (content, reasoning) -> {
                        if (!content.isEmpty()) deltas.add(content);
                    },
                    new AbortHandle());

            assertThat(result.content()).isEqualTo("最终回答");
            assertThat(result.toolCalls()).isEmpty();
            assertThat(deltas).containsExactly("最终回答");

            // 第一轮带 tools，第二轮带 tool 结果（搜索摘要）
            assertThat(chat.requests()).hasSize(2);
            var first = Json.parse(chat.requests().get(0).body());
            assertThat(first.path("tools").isArray()).isTrue();
            var secondBody = chat.requests().get(1).body();
            assertThat(secondBody).contains("\"role\":\"tool\"").contains("搜索结果摘要");
            assertThat(search.requests()).hasSize(1);
        }
    }

    @Test
    void unknownToolReturnsFailureTextWithoutSearch() throws Exception {
        try (TestDb db = new TestDb(); MockUpstream chat = new MockUpstream();
             MockUpstream search = new MockUpstream()) {
            ProviderStore providers = new ProviderStore(db.jdbc());
            var provider = providers.createProvider(new ProviderInput(
                    "测试厂商", chat.base() + "/v1", "upstream-key", "upstream-model", true));
            setChatHandler(chat, "delete_everything", "{}", "好的");

            ToolAgent agent = new ToolAgent(new ProviderClient(), new SearchService(properties(search.base())));
            StreamResult result = agent.runWithSearch(provider, "你是助手",
                    List.of(new ChatMessage("user", "hi")),
                    (content, reasoning) -> { },
                    new AbortHandle());

            assertThat(result.content()).isEqualTo("好的");
            assertThat(search.requests()).isEmpty();
            assertThat(chat.requests().get(1).body()).contains("未知工具");
        }
    }

    @Test
    void stopsAfterMaxRounds() throws Exception {
        try (TestDb db = new TestDb(); MockUpstream chat = new MockUpstream();
             MockUpstream search = new MockUpstream()) {
            ProviderStore providers = new ProviderStore(db.jdbc());
            var provider = providers.createProvider(new ProviderInput(
                    "测试厂商", chat.base() + "/v1", "upstream-key", "upstream-model", true));
            search.setHandler((request, out) -> MockUpstream.writeJson(out, 200, Json.stringify(Map.of(
                    "results", List.of(Map.of("title", "t", "url", "https://x", "content", "c"))))));
            // 永远回 tool_calls，直到轮次上限
            chat.setHandler((request, out) -> {
                MockUpstream.writeSseHead(out);
                MockUpstream.writeSseData(out, Json.stringify(
                        toolCallChunk("web_search", "{\"query\":\"again\"}")));
                out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
            });

            ToolAgent agent = new ToolAgent(new ProviderClient(), new SearchService(properties(search.base())));
            StreamResult result = agent.runWithSearch(provider, "你是助手",
                    List.of(new ChatMessage("user", "hi")),
                    (content, reasoning) -> { },
                    new AbortHandle());

            assertThat(chat.requests()).hasSize(ToolAgent.MAX_ROUNDS);
            assertThat(result.content()).isEmpty();
        }
    }

    @Test
    void anthropicToolRoundEchoesThinkingBlockWithSignature() throws Exception {
        try (TestDb db = new TestDb(); MockUpstream chat = new MockUpstream();
             MockUpstream search = new MockUpstream()) {
            ProviderStore providers = new ProviderStore(db.jdbc());
            var provider = providers.createProvider(new ProviderInput(
                    "Anthropic 厂商", chat.base() + "/anthropic", "upstream-key", "claude-x", true));
            search.setHandler((request, out) -> MockUpstream.writeJson(out, 200, Json.stringify(Map.of(
                    "results", List.of(Map.of(
                            "title", "标题", "url", "https://example.com", "content", "摘要"))))));
            chat.setHandler((request, out) -> {
                boolean toolRound = request.body().contains("\"tool_result\"");
                MockUpstream.writeSseHead(out);
                if (toolRound) {
                    out.write(("event: message_start\n"
                            + "data: {\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":3}}}\n\n"
                            + "event: content_block_start\n"
                            + "data: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"text\",\"text\":\"\"}}\n\n"
                            + "event: content_block_delta\n"
                            + "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"最终回答\"}}\n\n"
                            + "event: message_stop\n"
                            + "data: {\"type\":\"message_stop\"}\n\n").getBytes(StandardCharsets.UTF_8));
                } else {
                    out.write(("event: message_start\n"
                            + "data: {\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":3}}}\n\n"
                            + "event: content_block_start\n"
                            + "data: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"thinking\",\"thinking\":\"\"}}\n\n"
                            + "event: content_block_delta\n"
                            + "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"想\"}}\n\n"
                            + "event: content_block_delta\n"
                            + "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"signature_delta\",\"signature\":\"sig-1\"}}\n\n"
                            + "event: content_block_start\n"
                            + "data: {\"type\":\"content_block_start\",\"index\":1,\"content_block\":{\"type\":\"tool_use\",\"id\":\"toolu_1\",\"name\":\"web_search\",\"input\":{}}}\n\n"
                            + "event: content_block_delta\n"
                            + "data: {\"type\":\"content_block_delta\",\"index\":1,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"query\\\":\\\"x\\\"}\"}}\n\n"
                            + "event: message_stop\n"
                            + "data: {\"type\":\"message_stop\"}\n\n").getBytes(StandardCharsets.UTF_8));
                }
                out.flush();
            });

            ToolAgent agent = new ToolAgent(new ProviderClient("anthropic"),
                    new SearchService(properties(search.base())));
            StreamResult result = agent.runWithSearch(provider, "你是助手",
                    List.of(new ChatMessage("user", "搜一下")),
                    (content, reasoning) -> { },
                    new AbortHandle());

            assertThat(result.content()).isEqualTo("最终回答");
            assertThat(chat.requests()).hasSize(2);
            String second = chat.requests().get(1).body();
            assertThat(second).contains("\"type\":\"thinking\"")
                    .contains("\"signature\":\"sig-1\"")
                    .contains("\"thinking\":\"想\"")
                    .contains("\"tool_result\"");
        }
    }
}
