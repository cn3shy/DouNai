package io.github.cn3shy.dounai.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;

import io.github.cn3shy.dounai.core.ProviderStore.Provider;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.ChatMessage;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.ContentPart;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.ImagePart;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.Prompt;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.TextPart;

/** 调用 OpenAI 兼容上游；流式/非流式、空闲超时与错误提炼与 Node 版对齐。 */
@Service
public class ProviderClient {
    public static final long PROVIDER_TIMEOUT_MS = 60_000;

    public enum ErrorCode {
        UPSTREAM_TIMEOUT, UPSTREAM_ABORTED, UPSTREAM_UNREACHABLE,
        UPSTREAM_HTTP_ERROR, UPSTREAM_BAD_RESPONSE, UPSTREAM_EMPTY
    }

    public static class ProviderError extends RuntimeException {
        private final ErrorCode code;
        private final Integer status;

        public ProviderError(ErrorCode code, String message) {
            this(code, message, null);
        }

        public ProviderError(ErrorCode code, String message, Integer status) {
            super(message);
            this.code = code;
            this.status = status;
        }

        public ErrorCode code() {
            return code;
        }

        public Integer status() {
            return status;
        }
    }

    /** 转发层用它中止在途上游请求（Job 结束/调用方断开时）。 */
    public static final class AbortHandle {
        private final AtomicBoolean aborted = new AtomicBoolean(false);
        private volatile InputStream body;
        private volatile CompletableFuture<?> pending;

        public boolean isAborted() {
            return aborted.get();
        }

        public void abort() {
            aborted.set(true);
            closeBody();
            CompletableFuture<?> future = pending;
            if (future != null) future.cancel(true);
        }

        void setPending(CompletableFuture<?> future) {
            this.pending = future;
        }

        void setBody(InputStream stream) {
            this.body = stream;
            if (aborted.get()) closeBody();
        }

        void closeBody() {
            InputStream stream = body;
            if (stream != null) {
                try {
                    stream.close();
                } catch (IOException ignored) {
                    // 连接已断开
                }
            }
        }
    }

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            // 不让带 Authorization 的请求跟随跳转，避免被重定向到意外主机
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    private final ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "dounai-upstream-idle");
        t.setDaemon(true);
        return t;
    });

    private final SettingsService settings;
    private final String forcedProtocol;

    /** 测试/兼容：无设置来源时按 OpenAI 兼容协议，保持旧测试行为。 */
    public ProviderClient() {
        this(null, null);
    }

    @Autowired
    public ProviderClient(SettingsService settings) {
        this(settings, null);
    }

    /** 测试专用：强制指定协议，绕过数据库设置。 */
    ProviderClient(String forcedProtocol) {
        this(null, forcedProtocol);
    }

    private ProviderClient(SettingsService settings, String forcedProtocol) {
        this.settings = settings;
        this.forcedProtocol = forcedProtocol;
    }

    private boolean anthropic() {
        if (forcedProtocol != null) return "anthropic".equalsIgnoreCase(forcedProtocol);
        return settings != null && "anthropic".equals(settings.getProviderProtocol());
    }

    private int providerMaxTokens() {
        return settings == null
                ? SettingsService.DEFAULT_PROVIDER_MAX_TOKENS : settings.getProviderMaxTokens();
    }

    /** 显式参数 > 请求体里的 max_tokens > 全局默认。 */
    private static int resolveMaxTokens(Prompt prompt, int explicit, int fallback) {
        if (explicit > 0) return explicit;
        if (prompt != null && prompt.maxTokens() != null && prompt.maxTokens() > 0) return prompt.maxTokens();
        return fallback;
    }

    /** 上游回报的 token 用量；-1 表示该字段未知（上游没报）。 */
    public record TokenUsage(long inputTokens, long outputTokens, long cacheReadTokens) {
        public static final TokenUsage UNKNOWN = new TokenUsage(-1, -1, -1);

        public boolean known() {
            return inputTokens >= 0 || outputTokens >= 0 || cacheReadTokens >= 0;
        }
    }

    /** 转发结果：内容 + 上游 usage（可能未知）。 */
    public record ProviderResult(String content, TokenUsage usage) {
        public static ProviderResult of(String content) {
            return new ProviderResult(content, TokenUsage.UNKNOWN);
        }
    }

    /** 上游每吐一段增量就回调一次；至少一个参数非空。 */
    @FunctionalInterface
    public interface StreamListener {
        /**
         * @param contentDelta 正文增量（没有则为空串）
         * @param reasoningDelta 思考过程增量（没有则为空串）
         */
        void onDelta(String contentDelta, String reasoningDelta);
    }

    /** 上游要求的工具调用（流式分片累积后的完整结果）。 */
    public record ToolCall(String id, String name, String arguments) {
    }

    /** Anthropic assistant 内容块的原始形态（thinking 等），下一轮请求原样回传。 */
    public record AssistantBlock(String type, Map<String, Object> raw) {
    }

    /** 流式调用的完整结果：正文、思考过程、usage、工具调用与需要回传的原始块。 */
    public record StreamResult(String content, String reasoning, TokenUsage usage,
                               List<ToolCall> toolCalls, List<AssistantBlock> assistantBlocks) {
        public StreamResult(String content, String reasoning, TokenUsage usage, List<ToolCall> toolCalls) {
            this(content, reasoning, usage, toolCalls, List.of());
        }

        public StreamResult(String content, String reasoning, TokenUsage usage) {
            this(content, reasoning, usage, List.of(), List.of());
        }
    }

    /** 流内 tool_calls 分片累积器。 */
    private static final class ToolCallBuilder {
        String id;
        String name;
        final StringBuilder arguments = new StringBuilder();

        ToolCall build(int index) {
            if (name == null || name.isBlank()) return null;
            String callId = id == null || id.isBlank() ? "call_" + index : id;
            return new ToolCall(callId, name, arguments.toString());
        }
    }

    public ProviderResult callProvider(Provider provider, Prompt prompt, long timeoutMs, AbortHandle abort) {
        return callProvider(provider, prompt, timeoutMs, abort, -1);
    }

    /** maxTokens > 0 时在请求体里带 max_tokens（记忆提取等内部调用用）。 */
    public ProviderResult callProvider(Provider provider, Prompt prompt, long timeoutMs, AbortHandle abort,
                                       int maxTokens) {
        long budget = timeoutMs > 0 ? timeoutMs : PROVIDER_TIMEOUT_MS;
        if (anthropic()) {
            return callProviderAnthropic(provider, prompt, budget, abort, maxTokens);
        }
        int openAiMax = maxTokens > 0 ? maxTokens : promptMaxTokens(prompt);
        HttpRequest request = request(provider, prompt, false, openAiMax)
                .timeout(Duration.ofMillis(budget))
                .build();
        HttpResponse<String> response = sendString(request, budget, abort);
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new ProviderError(ErrorCode.UPSTREAM_HTTP_ERROR,
                    upstreamErrorMessage(response.statusCode(), response.body()), response.statusCode());
        }
        JsonNode data = parseOrBadResponse(response.body());
        return new ProviderResult(completionFromParsed(data), usageFromJson(data));
    }

    private ProviderResult callProviderAnthropic(Provider provider, Prompt prompt, long budget,
                                                 AbortHandle abort, int maxTokens) {
        int resolved = resolveMaxTokens(prompt, maxTokens, providerMaxTokens());
        Map<String, Object> body = AnthropicUpstream.body(provider, null,
                providerMessages(prompt), null, resolved, false);
        HttpRequest request = anthropicRequest(provider, body, false)
                .timeout(Duration.ofMillis(budget))
                .build();
        HttpResponse<String> response = sendString(request, budget, abort);
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new ProviderError(ErrorCode.UPSTREAM_HTTP_ERROR,
                    upstreamErrorMessage(response.statusCode(), response.body()), response.statusCode());
        }
        return AnthropicUpstream.parseNonStream(parseOrBadResponse(response.body()));
    }

    private HttpResponse<String> sendString(HttpRequest request, long budget, AbortHandle abort) {
        CompletableFuture<HttpResponse<String>> future =
                http.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        abort.setPending(future);
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ProviderError(ErrorCode.UPSTREAM_ABORTED, "上游调用已中止");
        } catch (CancellationException e) {
            throw new ProviderError(ErrorCode.UPSTREAM_ABORTED, "上游调用已中止");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof HttpTimeoutException) {
                throw new ProviderError(ErrorCode.UPSTREAM_TIMEOUT,
                        "上游 " + Math.round(budget / 1000.0) + " 秒内没有响应");
            }
            if (abort.isAborted()) {
                throw new ProviderError(ErrorCode.UPSTREAM_ABORTED, "上游调用已中止");
            }
            String detail = cause instanceof ConnectException
                    ? sanitize(cause.getMessage(), 200)
                    : sanitize(cause == null ? "未知错误" : cause.getMessage(), 200);
            throw new ProviderError(ErrorCode.UPSTREAM_UNREACHABLE, "无法连接上游：" + detail);
        }
    }

    public StreamResult callProviderStream(Provider provider, Prompt prompt, long timeoutMs,
                                           AbortHandle abort, StreamListener listener) {
        if (anthropic()) {
            return streamAnthropic(provider, providerMessages(prompt), null,
                    resolveMaxTokens(prompt, -1, providerMaxTokens()), timeoutMs, abort, listener);
        }
        return stream(provider, providerMessages(prompt), null, promptMaxTokens(prompt),
                timeoutMs, abort, listener);
    }

    /** 带工具定义的流式调用：messages 为已组装好的 OpenAI 消息列表（含 tool 轮）。 */
    public StreamResult callProviderStreamWithTools(Provider provider, List<Map<String, Object>> messages,
                                                    List<Map<String, Object>> tools, long timeoutMs,
                                                    AbortHandle abort, StreamListener listener) {
        if (anthropic()) {
            return streamAnthropic(provider, messages, tools,
                    resolveMaxTokens(null, -1, providerMaxTokens()), timeoutMs, abort, listener);
        }
        return stream(provider, messages, tools, 0, timeoutMs, abort, listener);
    }

    /** 客户端显式给的 max_tokens；OpenAI 路径只转发它，不补全局默认值。 */
    private static int promptMaxTokens(Prompt prompt) {
        return prompt != null && prompt.maxTokens() != null && prompt.maxTokens() > 0
                ? prompt.maxTokens() : 0;
    }

    private StreamResult streamAnthropic(Provider provider, List<Map<String, Object>> messages,
                                         List<Map<String, Object>> tools, int maxTokens, long timeoutMs,
                                         AbortHandle abort, StreamListener listener) {
        long budget = timeoutMs > 0 ? timeoutMs : PROVIDER_TIMEOUT_MS;
        AtomicBoolean idleTimedOut = new AtomicBoolean(false);
        ScheduledFuture<?>[] idleTask = new ScheduledFuture<?>[1];
        Runnable armIdle = () -> {
            if (idleTask[0] != null) idleTask[0].cancel(false);
            idleTask[0] = watchdog.schedule(() -> {
                idleTimedOut.set(true);
                abort.abort();
            }, budget, TimeUnit.MILLISECONDS);
        };

        Map<String, Object> body = AnthropicUpstream.body(provider, null, messages, tools, maxTokens, true);
        HttpRequest request = anthropicRequest(provider, body, true).build();
        try {
            HttpResponse<InputStream> response = openStream(request, budget, abort, idleTimedOut, armIdle);
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                String text = readAll(response.body());
                throw new ProviderError(ErrorCode.UPSTREAM_HTTP_ERROR, upstreamErrorMessage(status, text), status);
            }

            String contentType = response.headers().firstValue("content-type").orElse("").toLowerCase();
            InputStream input = response.body();
            abort.setBody(input);

            // 忽略 stream=true 直接回 JSON 的端点：按非流式解析，再一次性下发
            if (contentType.contains("application/json")) {
                StreamResult result = AnthropicUpstream.parseNonStreamResult(parseOrBadResponse(readAll(input)));
                if (!result.reasoning().isEmpty()) listener.onDelta("", result.reasoning());
                if (!result.content().isEmpty()) listener.onDelta(result.content(), "");
                return result;
            }

            AnthropicUpstream.StreamAccumulator acc = new AnthropicUpstream.StreamAccumulator(listener);
            String event = "";
            StringBuilder data = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    armIdle.run();
                    if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
                    if (line.isEmpty()) {
                        dispatchAnthropicEvent(acc, event, data);
                        event = "";
                        data.setLength(0);
                    } else if (line.startsWith("event:")) {
                        event = line.substring(6).trim();
                    } else if (line.startsWith("data:")) {
                        if (data.length() > 0) data.append('\n');
                        data.append(line.substring(5).trim());
                    }
                }
                dispatchAnthropicEvent(acc, event, data);
            } catch (ProviderError e) {
                throw e;
            } catch (IOException e) {
                if (idleTimedOut.get() || abort.isAborted()) throw abortError(idleTimedOut, budget);
                throw new ProviderError(ErrorCode.UPSTREAM_UNREACHABLE,
                        "读取上游流式响应失败：" + sanitize(e.getMessage(), 200));
            }

            StreamResult result = acc.result();
            if (result.content().trim().isEmpty() && result.reasoning().trim().isEmpty()
                    && result.toolCalls().isEmpty()) {
                throw new ProviderError(ErrorCode.UPSTREAM_EMPTY, "上游返回了空内容");
            }
            return result;
        } finally {
            if (idleTask[0] != null) idleTask[0].cancel(false);
            abort.closeBody();
        }
    }

    private static void dispatchAnthropicEvent(AnthropicUpstream.StreamAccumulator acc,
                                               String event, CharSequence data) {
        if (data == null || data.length() == 0) return;
        JsonNode node;
        try {
            node = Json.parse(data.toString());
        } catch (Exception e) {
            throw new ProviderError(ErrorCode.UPSTREAM_BAD_RESPONSE, "上游流式响应的数据不是合法 JSON");
        }
        acc.accept(event, node);
    }

    private HttpResponse<InputStream> openStream(HttpRequest request, long budget, AbortHandle abort,
                                                 AtomicBoolean idleTimedOut, Runnable armIdle) {
        CompletableFuture<HttpResponse<InputStream>> future =
                http.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream());
        abort.setPending(future);
        armIdle.run();
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ProviderError(ErrorCode.UPSTREAM_ABORTED, "上游调用已中止");
        } catch (CancellationException e) {
            throw abortError(idleTimedOut, budget);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof HttpTimeoutException) {
                throw new ProviderError(ErrorCode.UPSTREAM_TIMEOUT,
                        "上游 " + Math.round(budget / 1000.0) + " 秒内没有响应");
            }
            if (abort.isAborted() || idleTimedOut.get()) throw abortError(idleTimedOut, budget);
            String detail = sanitize(cause == null ? "未知错误" : cause.getMessage(), 200);
            throw new ProviderError(ErrorCode.UPSTREAM_UNREACHABLE, "无法连接上游：" + detail);
        }
    }

    private StreamResult stream(Provider provider, List<Map<String, Object>> messages,
                                List<Map<String, Object>> tools, int maxTokens, long timeoutMs,
                                AbortHandle abort, StreamListener listener) {
        long budget = timeoutMs > 0 ? timeoutMs : PROVIDER_TIMEOUT_MS;
        AtomicBoolean idleTimedOut = new AtomicBoolean(false);
        ScheduledFuture<?>[] idleTask = new ScheduledFuture<?>[1];
        Runnable armIdle = () -> {
            if (idleTask[0] != null) idleTask[0].cancel(false);
            idleTask[0] = watchdog.schedule(() -> {
                idleTimedOut.set(true);
                abort.abort();
            }, budget, TimeUnit.MILLISECONDS);
        };

        HttpRequest request = request(provider, messages, tools, true, maxTokens).build();

        try {
            HttpResponse<InputStream> response = openStream(request, budget, abort, idleTimedOut, armIdle);

            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                String body = readAll(response.body());
                throw new ProviderError(ErrorCode.UPSTREAM_HTTP_ERROR, upstreamErrorMessage(status, body), status);
            }

            String contentType = response.headers().firstValue("content-type").orElse("").toLowerCase();
            InputStream body = response.body();
            abort.setBody(body);

            // 有的"兼容"端点会忽略 stream=true 直接回 JSON：按非流式解析，再一次性下发
            if (contentType.contains("application/json")) {
                String text = readAll(body);
                JsonNode data = parseOrBadResponse(text);
                JsonNode message = data.path("choices").path(0).path("message");
                String content = contentToString(message.get("content"));
                String reasoning = contentToString(message.get("reasoning_content"));
                if (reasoning.isEmpty()) reasoning = contentToString(message.get("reasoning"));
                List<ToolCall> toolCalls = parseToolCalls(message.get("tool_calls"));
                if (content.trim().isEmpty() && reasoning.isEmpty() && toolCalls.isEmpty()) {
                    throw new ProviderError(ErrorCode.UPSTREAM_EMPTY, "上游返回了空内容");
                }
                if (!reasoning.isEmpty()) listener.onDelta("", reasoning);
                if (!content.isEmpty()) listener.onDelta(content, "");
                return new StreamResult(content, reasoning, usageFromJson(data), toolCalls);
            }

            StringBuilder content = new StringBuilder();
            StringBuilder reasoning = new StringBuilder();
            Map<Integer, ToolCallBuilder> toolCalls = new java.util.TreeMap<>();
            TokenUsage usage = TokenUsage.UNKNOWN;
            boolean streamDone = false;
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
                String line;
                while (!streamDone && (line = reader.readLine()) != null) {
                    armIdle.run();
                    if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
                    if (!line.startsWith("data:")) continue;
                    String payload = line.substring(5).trim();
                    if (payload.isEmpty()) continue;
                    if (payload.equals("[DONE]")) {
                        streamDone = true;
                        break;
                    }
                    JsonNode data;
                    try {
                        data = Json.parse(payload);
                    } catch (Exception e) {
                        throw new ProviderError(ErrorCode.UPSTREAM_BAD_RESPONSE, "上游流式响应的数据不是合法 JSON");
                    }
                    String errorMessage = upstreamStreamError(data);
                    if (errorMessage != null) {
                        throw new ProviderError(ErrorCode.UPSTREAM_HTTP_ERROR, errorMessage);
                    }
                    // usage 帧通常出现在流末尾（含 include_usage 时）；持续取最后一个
                    TokenUsage chunkUsage = usageFromJson(data);
                    if (chunkUsage.known()) usage = chunkUsage;
                    JsonNode choices = data.get("choices");
                    if (choices != null && choices.isArray() && !choices.isEmpty()) {
                        JsonNode delta = choices.get(0).path("delta");
                        String reason = contentToString(delta.get("reasoning_content"));
                        if (reason.isEmpty()) reason = contentToString(delta.get("reasoning"));
                        if (!reason.isEmpty()) {
                            reasoning.append(reason);
                            listener.onDelta("", reason);
                        }
                        String text = contentToString(delta.get("content"));
                        if (!text.isEmpty()) {
                            content.append(text);
                            listener.onDelta(text, "");
                        }
                        accumulateToolCallDeltas(delta.get("tool_calls"), toolCalls);
                    }
                }
            } catch (ProviderError e) {
                throw e;
            } catch (IOException e) {
                if (idleTimedOut.get() || abort.isAborted()) throw abortError(idleTimedOut, budget);
                throw new ProviderError(ErrorCode.UPSTREAM_UNREACHABLE,
                        "读取上游流式响应失败：" + sanitize(e.getMessage(), 200));
            }

            List<ToolCall> calls = new java.util.ArrayList<>();
            for (Map.Entry<Integer, ToolCallBuilder> entry : toolCalls.entrySet()) {
                ToolCall call = entry.getValue().build(entry.getKey());
                if (call != null) calls.add(call);
            }
            if (content.toString().trim().isEmpty() && reasoning.toString().trim().isEmpty()
                    && calls.isEmpty()) {
                throw new ProviderError(ErrorCode.UPSTREAM_EMPTY, "上游返回了空内容");
            }
            return new StreamResult(content.toString(), reasoning.toString(), usage, calls);
        } finally {
            if (idleTask[0] != null) idleTask[0].cancel(false);
            abort.closeBody();
        }
    }

    private static ProviderError abortError(AtomicBoolean idleTimedOut, long budget) {
        if (idleTimedOut.get()) {
            return new ProviderError(ErrorCode.UPSTREAM_TIMEOUT,
                    "上游 " + Math.round(budget / 1000.0) + " 秒内没有新数据");
        }
        return new ProviderError(ErrorCode.UPSTREAM_ABORTED, "上游调用已中止");
    }

    /** 非流式响应 message.tool_calls（完整数组）。 */
    private static List<ToolCall> parseToolCalls(JsonNode node) {
        if (node == null || !node.isArray()) return List.of();
        List<ToolCall> out = new java.util.ArrayList<>();
        for (JsonNode item : node) {
            if (item == null || !item.isObject()) continue;
            JsonNode function = item.path("function");
            String name = function.path("name").asText("");
            if (name.isBlank()) continue;
            String id = item.path("id").asText("");
            String arguments = function.path("arguments").isTextual()
                    ? function.path("arguments").asText() : "";
            out.add(new ToolCall(id.isBlank() ? "call_" + out.size() : id, name, arguments));
        }
        return List.copyOf(out);
    }

    /** 流式 delta.tool_calls 分片：按 index 累积 id / name / arguments。 */
    private static void accumulateToolCallDeltas(JsonNode node, Map<Integer, ToolCallBuilder> builders) {
        if (node == null || !node.isArray()) return;
        for (JsonNode item : node) {
            if (item == null || !item.isObject()) continue;
            int index = item.path("index").isInt() ? item.path("index").asInt() : builders.size();
            ToolCallBuilder builder = builders.computeIfAbsent(index, key -> new ToolCallBuilder());
            String id = item.path("id").asText("");
            if (!id.isBlank()) builder.id = id;
            JsonNode function = item.path("function");
            String name = function.path("name").asText("");
            if (!name.isBlank()) builder.name = name;
            String arguments = function.path("arguments").asText("");
            if (!arguments.isEmpty()) builder.arguments.append(arguments);
        }
    }

    private HttpRequest.Builder anthropicRequest(Provider provider, Map<String, Object> body, boolean stream) {
        return HttpRequest.newBuilder(URI.create(AnthropicUpstream.endpoint(provider)))
                .header("content-type", "application/json")
                .header("accept", stream ? "text/event-stream" : "application/json")
                .header("x-api-key", provider.apiKey())
                .header("anthropic-version", "2023-06-01")
                .POST(HttpRequest.BodyPublishers.ofString(Json.stringify(body), StandardCharsets.UTF_8));
    }

    private HttpRequest.Builder request(Provider provider, Prompt prompt, boolean stream) {
        return request(provider, prompt, stream, -1);
    }

    private HttpRequest.Builder request(Provider provider, Prompt prompt, boolean stream, int maxTokens) {
        Map<String, Object> body = Json.obj();
        body.put("model", provider.model());
        body.put("messages", providerMessages(prompt));
        body.put("stream", stream);
        if (stream) {
            // OpenAI 标准字段：让流末尾多一帧 usage。不认识的端点会忽略，不影响内容。
            body.put("stream_options", Map.of("include_usage", true));
        }
        if (maxTokens > 0) {
            body.put("max_tokens", maxTokens);
        }

        return HttpRequest.newBuilder(URI.create(provider.baseUrl() + "/chat/completions"))
                .header("content-type", "application/json")
                .header("accept", stream ? "text/event-stream" : "application/json")
                .header("authorization", "Bearer " + provider.apiKey())
                .POST(HttpRequest.BodyPublishers.ofString(Json.stringify(body), StandardCharsets.UTF_8));
    }

    private HttpRequest.Builder request(Provider provider, List<Map<String, Object>> messages,
                                        List<Map<String, Object>> tools, boolean stream, int maxTokens) {
        Map<String, Object> body = Json.obj();
        body.put("model", provider.model());
        body.put("messages", openAiMessages(messages));
        body.put("stream", stream);
        if (stream) {
            body.put("stream_options", Map.of("include_usage", true));
        }
        if (maxTokens > 0) {
            body.put("max_tokens", maxTokens);
        }
        if (tools != null && !tools.isEmpty()) {
            body.put("tools", tools);
        }
        return HttpRequest.newBuilder(URI.create(provider.baseUrl() + "/chat/completions"))
                .header("content-type", "application/json")
                .header("accept", stream ? "text/event-stream" : "application/json")
                .header("authorization", "Bearer " + provider.apiKey())
                .POST(HttpRequest.BodyPublishers.ofString(Json.stringify(body), StandardCharsets.UTF_8));
    }

    /** OpenAI 线格式不接受内部 `_dounai_blocks` 键：复制并剥掉，避免泄漏给上游。 */
    private static List<Map<String, Object>> openAiMessages(List<Map<String, Object>> messages) {
        List<Map<String, Object>> out = new ArrayList<>(messages.size());
        for (Map<String, Object> message : messages) {
            if (message == null) continue;
            if (!message.containsKey("_dounai_blocks")) {
                out.add(message);
                continue;
            }
            Map<String, Object> copy = Json.obj();
            copy.putAll(message);
            copy.remove("_dounai_blocks");
            out.add(copy);
        }
        return out;
    }

    public static List<Map<String, Object>> providerMessages(Prompt prompt) {
        List<Map<String, Object>> messages = new ArrayList<>();
        if (prompt.system() != null && !prompt.system().isEmpty()) {
            Map<String, Object> system = Json.obj();
            system.put("role", "system");
            system.put("content", prompt.system());
            messages.add(system);
        }
        for (ChatMessage message : prompt.messages()) {
            Map<String, Object> item = Json.obj();
            item.put("role", message.role());
            // 纯文本消息保持字符串形式（与旧版完全一致）；带图片时按 OpenAI vision 的数组形式发
            if (message.hasImages()) {
                List<Map<String, Object>> parts = new ArrayList<>();
                for (ContentPart part : message.parts()) {
                    if (part instanceof TextPart text) {
                        if (text.text().isEmpty()) continue;
                        Map<String, Object> textPart = Json.obj();
                        textPart.put("type", "text");
                        textPart.put("text", text.text());
                        parts.add(textPart);
                    } else if (part instanceof ImagePart image) {
                        Map<String, Object> imageUrl = Json.obj();
                        imageUrl.put("url", image.dataUri());
                        Map<String, Object> imagePart = Json.obj();
                        imagePart.put("type", "image_url");
                        imagePart.put("image_url", imageUrl);
                        parts.add(imagePart);
                    }
                }
                item.put("content", parts);
            } else {
                item.put("content", message.content());
            }
            messages.add(item);
        }
        return messages;
    }

    private static JsonNode parseOrBadResponse(String text) {
        try {
            return Json.parse(text);
        } catch (Exception e) {
            throw new ProviderError(ErrorCode.UPSTREAM_BAD_RESPONSE,
                    "上游返回的不是 JSON（检查接口地址是否指向 OpenAI 兼容服务）");
        }
    }

    private static String completionFromParsed(JsonNode data) {
        JsonNode choices = data.get("choices");
        if (choices != null && choices.isArray() && !choices.isEmpty()) {
            JsonNode message = choices.get(0).get("message");
            if (message != null) {
                String content = contentToString(message.get("content"));
                if (!content.trim().isEmpty()) return content;
            }
        }
        throw new ProviderError(ErrorCode.UPSTREAM_EMPTY, "上游返回了空内容");
    }

    /**
     * 从 OpenAI 兼容响应里解析 usage；缺失字段记 -1。
     * 缓存命中兼容两种风格：OpenAI 的 prompt_tokens_details.cached_tokens 与 DeepSeek 的
     * prompt_cache_hit_tokens。
     */
    static TokenUsage usageFromJson(JsonNode data) {
        if (data == null || !data.isObject()) return TokenUsage.UNKNOWN;
        JsonNode usage = data.get("usage");
        if (usage == null || !usage.isObject()) return TokenUsage.UNKNOWN;

        long input = usage.path("prompt_tokens").asLong(-1);
        if (input < 0) input = usage.path("input_tokens").asLong(-1);
        long output = usage.path("completion_tokens").asLong(-1);
        if (output < 0) output = usage.path("output_tokens").asLong(-1);

        long cacheRead = usage.path("prompt_tokens_details").path("cached_tokens").asLong(-1);
        if (cacheRead < 0) cacheRead = usage.path("prompt_cache_hit_tokens").asLong(-1);
        if (cacheRead < 0) cacheRead = usage.path("cache_read_input_tokens").asLong(-1);

        return new TokenUsage(input, output, cacheRead);
    }

    /** 上游响应里的 content 可能是字符串，也可能是 text parts 数组；非 text 部件忽略。 */
    private static String contentToString(JsonNode content) {
        if (content == null || content.isNull() || content.isMissingNode()) return "";
        if (content.isTextual()) return content.asText();
        if (content.isArray()) {
            StringBuilder sb = new StringBuilder();
            for (JsonNode part : content) {
                if (part != null && part.isObject() && "text".equals(part.path("type").asText())
                        && part.path("text").isTextual()) {
                    sb.append(part.path("text").asText());
                }
            }
            return sb.toString();
        }
        return "";
    }

    private static String upstreamStreamError(JsonNode data) {
        if (data == null || !data.isObject()) return null;
        JsonNode raw = data.get("error");
        if (raw == null || raw.isNull()) return null;
        String message;
        if (raw.isTextual()) {
            message = raw.asText();
        } else if (raw.isObject() && raw.path("message").isTextual()) {
            message = raw.path("message").asText();
        } else {
            message = "上游在流式响应中返回错误";
        }
        return sanitize(message, 300);
    }

    private static String upstreamErrorMessage(int status, String body) {
        String text = sanitize(body, 4000);
        if (!text.isEmpty()) {
            try {
                JsonNode data = Json.parse(text);
                JsonNode raw = data == null ? null : data.get("error");
                if (raw != null && raw.isObject() && raw.path("message").isTextual()) {
                    return sanitize(raw.path("message").asText(), 300);
                }
                if (raw != null && raw.isTextual()) {
                    return sanitize(raw.asText(), 300);
                }
                if (data != null && data.path("message").isTextual()) {
                    return sanitize(data.path("message").asText(), 300);
                }
            } catch (Exception ignored) {
                // 不是 JSON，直接把截断后的响应体当错误信息
            }
        }
        return text.isEmpty() ? "HTTP " + status : "HTTP " + status + "：" + sanitize(text, 300);
    }

    private static String sanitize(String text, int max) {
        if (text == null) return "";
        String cleaned = text.replaceAll("[\\p{Cc}\\p{Cf}]", " ")
                .replaceAll("(?U)\\s+", " ")
                .trim();
        return cleaned.length() <= max ? cleaned : cleaned.substring(0, max) + "…";
    }

    private static String readAll(InputStream stream) {
        try (InputStream in = stream) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new ProviderError(ErrorCode.UPSTREAM_UNREACHABLE,
                    "读取上游响应失败：" + sanitize(e.getMessage(), 200));
        }
    }
}
