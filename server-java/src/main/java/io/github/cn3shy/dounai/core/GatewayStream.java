package io.github.cn3shy.dounai.core;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.springframework.stereotype.Service;

import io.github.cn3shy.dounai.config.DounaiProperties;
import io.github.cn3shy.dounai.core.ProviderClient.AbortHandle;
import io.github.cn3shy.dounai.core.ProviderClient.ProviderError;
import io.github.cn3shy.dounai.core.ProviderClient.StreamResult;
import io.github.cn3shy.dounai.protocol.ProtocolTypes;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 网关与豆奶页共用的流式直连转发。
 *
 * <p>职责：把 ProviderClient 的增量按目标协议重写成 SSE 帧下发（model 字段一律
 * 换成对外别名，上游真实模型名不出服务端）；周期性心跳防空闲断连；调用方断开时
 * 中止上游，避免白烧 token。</p>
 */
@Service
public class GatewayStream {
    private final long ssePingMs;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "dounai-sse-ping");
        t.setDaemon(true);
        return t;
    });

    public GatewayStream(DounaiProperties properties) {
        this.ssePingMs = properties.ssePingMs() > 0 ? properties.ssePingMs() : 15_000;
    }

    /** 每个协议一个渲染器：把正文/思考增量翻译成本协议的 SSE 帧。 */
    public interface ProtocolRenderer {
        /** 响应头之后立刻要写的首帧（OpenAI role 帧 / Anthropic message_start）。 */
        String initial();

        String ping();

        /** 思考过程增量；返回 null 表示本协议不表达思考过程。 */
        String reasoning(String text);

        String content(String text);

        /** 收尾帧列表（finish + usage + [DONE] 等）。 */
        java.util.List<String> finish(String fullContent, String fullReasoning,
                                      ProviderClient.TokenUsage usage, int promptTokens);

        /** 上游失败时的流内错误帧。 */
        String failure(String message);
    }

    /** 一次流式任务：把增量推给 listener，返回完整结果；由调用方决定怎么调上游。 */
    @FunctionalInterface
    public interface StreamTask {
        ProviderClient.StreamResult run(ProviderClient.StreamListener listener, AbortHandle abort);
    }

    /**
     * 直连转发一个流式请求：调用前调用方已完成全部校验（Key、人设、限流、敏感词）。
     */
    public StreamOutcome serve(HttpServletResponse response, ProviderClient client,
                               ProviderStore.Provider provider, ProtocolTypes.Prompt prompt,
                               String alias, ProtocolRenderer renderer) throws IOException {
        return serve(response, renderer, (listener, abort) ->
                client.callProviderStream(provider, prompt,
                        ProviderClient.PROVIDER_TIMEOUT_MS, abort, listener),
                estimate(prompt));
    }

    /**
     * 通用流式任务入口（工具编排等自定义多轮调用使用）。
     *
     * @param promptTokens 请求的输入 token 估算，用于收尾帧
     */
    public StreamOutcome serve(HttpServletResponse response, ProtocolRenderer renderer,
                               StreamTask task, int promptTokens) throws IOException {
        response.setStatus(200);
        response.setCharacterEncoding("UTF-8");
        response.setContentType("text/event-stream; charset=utf-8");
        response.setHeader("Cache-Control", "no-cache, no-transform");
        response.setHeader("Connection", "keep-alive");
        response.setHeader("X-Accel-Buffering", "no");

        OutputStream out = response.getOutputStream();
        AbortHandle abort = new AbortHandle();
        SseOut sse = new SseOut(out, abort);

        ScheduledFuture<?> heartbeat = scheduler.scheduleAtFixedRate(() -> {
            if (!sse.send(renderer.ping())) abort.abort();
        }, ssePingMs, ssePingMs, TimeUnit.MILLISECONDS);

        StreamOutcome outcome;
        try {
            sse.send(renderer.initial());
            StreamResult result = task.run((contentDelta, reasoningDelta) -> {
                if (!reasoningDelta.isEmpty()) sse.send(renderer.reasoning(reasoningDelta));
                if (!contentDelta.isEmpty()) sse.send(renderer.content(contentDelta));
            }, abort);
            for (String frame : renderer.finish(result.content(), result.reasoning(),
                    result.usage(), promptTokens)) {
                sse.send(frame);
            }
            outcome = new StreamOutcome(true, result.content(), result.reasoning(), result.usage(), null);
        } catch (ProviderError e) {
            // 流已开始后无法改状态码：按协议在流里报错
            String message = e.getMessage() == null || e.getMessage().isBlank()
                    ? "上游调用失败" : e.getMessage();
            sse.send(renderer.failure(message));
            outcome = new StreamOutcome(false, "", "", ProviderClient.TokenUsage.UNKNOWN, message);
        } finally {
            heartbeat.cancel(false);
            sse.close();
        }
        return outcome;
    }

    public record StreamOutcome(boolean ok, String content, String reasoning,
                                ProviderClient.TokenUsage usage, String errorMessage) {
    }

    private static int estimate(ProtocolTypes.Prompt prompt) {
        int tokens = ProtocolTypes.estimateTokens(prompt.system() == null ? "" : prompt.system());
        for (ProtocolTypes.ChatMessage message : prompt.messages()) {
            tokens += ProtocolTypes.estimateTokens(message.content());
        }
        return tokens;
    }

    /** SSE 写出口：写失败（调用方断开）时中止上游连接。 */
    private static final class SseOut {
        private final OutputStream output;
        private final AbortHandle abort;
        private boolean closed;

        SseOut(OutputStream output, AbortHandle abort) {
            this.output = output;
            this.abort = abort;
        }

        synchronized boolean send(String frame) {
            if (closed || frame == null || frame.isEmpty()) return !closed;
            try {
                output.write(frame.getBytes(StandardCharsets.UTF_8));
                output.flush();
                return true;
            } catch (IOException e) {
                close();
                return false;
            }
        }

        synchronized void close() {
            if (closed) return;
            closed = true;
            abort.abort();
            try {
                output.close();
            } catch (IOException ignored) {
                // 调用方已断开
            }
        }
    }
}
