package io.github.cn3shy.dounai.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import io.github.cn3shy.dounai.core.ProviderClient.AbortHandle;
import io.github.cn3shy.dounai.core.ProviderClient.StreamListener;
import io.github.cn3shy.dounai.core.ProviderClient.StreamResult;
import io.github.cn3shy.dounai.core.ProviderClient.TokenUsage;
import io.github.cn3shy.dounai.core.ProviderClient.ToolCall;
import io.github.cn3shy.dounai.core.ProviderStore.Provider;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.ChatMessage;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.Prompt;

/**
 * 服务端工具编排：模型回 tool_calls → 服务端执行 → 结果回填再生成。
 * 当前只有联网搜索一个工具；未配置 SearXNG 时不暴露工具，按普通对话执行。
 */
@Service
public class ToolAgent {
    private static final Logger log = LoggerFactory.getLogger(ToolAgent.class);
    /** 最多几轮工具调用，防止模型反复搜。 */
    static final int MAX_ROUNDS = 3;
    static final String SEARCH_TOOL = "web_search";

    private final ProviderClient client;
    private final SearchService search;

    public ToolAgent(ProviderClient client, SearchService search) {
        this.client = client;
        this.search = search;
    }

    public boolean searchAvailable() {
        return search.available();
    }

    /**
     * 带联网搜索的对话：正文增量实时回调给调用方；工具轮由服务端内部完成。
     */
    public StreamResult runWithSearch(Provider provider, String system, List<ChatMessage> messages,
                                      StreamListener listener, AbortHandle abort) {
        List<Map<String, Object>> raw = new ArrayList<>(
                ProviderClient.providerMessages(new Prompt("", system, messages)));
        List<Map<String, Object>> tools = searchTools();

        long input = 0;
        long output = 0;
        long cache = 0;
        boolean usageKnown = false;
        StringBuilder allContent = new StringBuilder();
        StringBuilder allReasoning = new StringBuilder();

        for (int round = 0; round < MAX_ROUNDS; round++) {
            StreamResult last = client.callProviderStreamWithTools(provider, raw, tools,
                    ProviderClient.PROVIDER_TIMEOUT_MS, abort, listener);
            if (!last.content().isEmpty()) allContent.append(last.content());
            if (!last.reasoning().isEmpty()) allReasoning.append(last.reasoning());
            TokenUsage usage = last.usage();
            if (usage.known()) {
                usageKnown = true;
                input += Math.max(0, usage.inputTokens());
                output += Math.max(0, usage.outputTokens());
                cache += Math.max(0, usage.cacheReadTokens());
            }
            if (last.toolCalls().isEmpty()) {
                return new StreamResult(allContent.toString(), allReasoning.toString(),
                        aggregate(usageKnown, input, output, cache));
            }
            raw.add(assistantToolCallMessage(last));
            for (ToolCall call : last.toolCalls()) {
                raw.add(toolResultMessage(call));
            }
        }
        log.info("工具调用达到轮次上限（{}），返回已有内容", MAX_ROUNDS);
        return new StreamResult(allContent.toString(), allReasoning.toString(),
                aggregate(usageKnown, input, output, cache));
    }

    private static TokenUsage aggregate(boolean known, long input, long output, long cache) {
        return known ? new TokenUsage(input, output, cache) : TokenUsage.UNKNOWN;
    }

    private static Map<String, Object> assistantToolCallMessage(StreamResult result) {
        Map<String, Object> message = Json.obj();
        message.put("role", "assistant");
        // 有内容时保留（部分模型会在调用工具前说一句话）
        message.put("content", result.content().isEmpty() ? null : result.content());
        List<Map<String, Object>> calls = new ArrayList<>();
        for (ToolCall call : result.toolCalls()) {
            Map<String, Object> function = Json.obj();
            function.put("name", call.name());
            function.put("arguments", call.arguments());
            Map<String, Object> item = Json.obj();
            item.put("id", call.id());
            item.put("type", "function");
            item.put("function", function);
            calls.add(item);
        }
        message.put("tool_calls", calls);
        // 供 Anthropic 适配层原样回传 thinking 块（含 signature）；OpenAI 适配层会剥掉该键。
        if (!result.assistantBlocks().isEmpty()) {
            message.put("_dounai_blocks", result.assistantBlocks());
        }
        return message;
    }

    private Map<String, Object> toolResultMessage(ToolCall call) {
        Map<String, Object> message = Json.obj();
        message.put("role", "tool");
        message.put("tool_call_id", call.id());
        message.put("content", execute(call));
        return message;
    }

    private String execute(ToolCall call) {
        if (!SEARCH_TOOL.equals(call.name())) {
            return "未知工具：" + call.name();
        }
        String query = queryOf(call.arguments());
        if (query.isBlank()) {
            return "搜索失败：没有提供查询词。";
        }
        String results = search.search(query);
        if (results.isBlank()) {
            return "搜索没有返回结果，请基于已有知识回答，并说明无法联网核实。";
        }
        return "以下是与「" + query + "」相关的搜索结果：\n\n" + results;
    }

    /** 从 {"query":"..."} 里取查询词；JSON 不合法时退化为原始字符串。 */
    private static String queryOf(String arguments) {
        if (arguments == null) return "";
        var node = Json.tryParse(arguments);
        if (node != null && node.path("query").isTextual()) {
            return node.path("query").asText("").trim();
        }
        return arguments.trim();
    }

    private static List<Map<String, Object>> searchTools() {
        Map<String, Object> query = Json.obj();
        query.put("type", "string");
        query.put("description", "要搜索的关键词或问题");
        Map<String, Object> properties = Json.obj();
        properties.put("query", query);
        Map<String, Object> parameters = Json.obj();
        parameters.put("type", "object");
        parameters.put("properties", properties);
        parameters.put("required", List.of("query"));

        Map<String, Object> function = Json.obj();
        function.put("name", SEARCH_TOOL);
        function.put("description", "联网搜索获取实时信息。适用于新闻、时效性问题，以及你不确定的事实。");
        function.put("parameters", parameters);

        Map<String, Object> tool = Json.obj();
        tool.put("type", "function");
        tool.put("function", function);
        return List.of(tool);
    }
}
