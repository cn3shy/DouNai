package io.github.cn3shy.dounai.core;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import io.github.cn3shy.dounai.core.ProviderClient.AbortHandle;
import io.github.cn3shy.dounai.core.ProviderClient.ProviderResult;
import io.github.cn3shy.dounai.core.ProviderStore.Provider;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.ChatMessage;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.Prompt;
import jakarta.annotation.PreDestroy;

/**
 * 长期记忆提取：每轮回复成功后异步跑一次小模型调用，把「现有记忆 + 最近对话」
 * 压缩成更新后的用户画像。同一设备同时只跑一个，失败静默（不影响聊天）。
 */
@Service
public class MemoryUpdater {
    private static final Logger log = LoggerFactory.getLogger(MemoryUpdater.class);
    /** 送进提取器的对话条数（从末尾往前取）。 */
    static final int RECENT_MESSAGES = 8;
    /** 单条消息截断长度。 */
    static final int MESSAGE_LIMIT = 400;
    /** 记忆提取的输出上限（token）。 */
    static final int MAX_TOKENS = 400;

    static final String SYSTEM_PROMPT = """
            你是豆奶的记忆整理器。根据「现有记忆」和「最近对话」，输出更新后的用户画像。
            只保留稳定的信息：用户身份、偏好、长期目标与正在做的事；一次性闲聊不要保留。
            不超过 300 字，只输出画像文本，不要任何解释或格式标记。
            若没有值得更新的内容，原样输出现有记忆（没有就输出空字符串）。
            """;

    private final ProviderClient client;
    private final MemoryStore store;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();

    public MemoryUpdater(ProviderClient client, MemoryStore store) {
        this.client = client;
        this.store = store;
    }

    /** 异步更新；同一设备已有更新在跑时跳过本轮。 */
    public void schedule(Provider provider, String deviceId, List<ChatMessage> messages) {
        if (deviceId == null || deviceId.isEmpty() || provider == null) return;
        if (!inFlight.add(deviceId)) return;
        executor.submit(() -> {
            try {
                update(provider, deviceId, store.profile(deviceId), messages);
            } catch (RuntimeException e) {
                log.warn("更新长期记忆失败（设备 {}）：{}", deviceId, e.toString());
            } finally {
                inFlight.remove(deviceId);
            }
        });
    }

    /**
     * 同步执行一次记忆更新（异步入口与测试共用）。
     *
     * @return 更新后的画像；没有变化时返回原画像
     */
    public String update(Provider provider, String deviceId, String existing, List<ChatMessage> messages) {
        String transcript = transcript(messages);
        if (transcript.isBlank()) return existing == null ? "" : existing;

        String user = "【现有记忆】\n" + (existing == null || existing.isBlank() ? "（无）" : existing)
                + "\n\n【最近对话】\n" + transcript;
        ProviderResult result = client.callProvider(provider,
                new Prompt("", SYSTEM_PROMPT, List.of(new ChatMessage("user", user))),
                60_000, new AbortHandle(), MAX_TOKENS);
        String profile = result.content() == null ? "" : result.content().trim();
        if (profile.equals("（无）") || profile.equalsIgnoreCase("empty")) profile = "";
        store.save(deviceId, profile);
        return profile;
    }

    private static String transcript(List<ChatMessage> messages) {
        if (messages == null || messages.isEmpty()) return "";
        int from = Math.max(0, messages.size() - RECENT_MESSAGES);
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < messages.size(); i++) {
            ChatMessage message = messages.get(i);
            String text = message.content() == null ? "" : message.content().trim();
            if (text.isEmpty()) continue;
            if (text.length() > MESSAGE_LIMIT) text = text.substring(0, MESSAGE_LIMIT) + "…";
            sb.append("user".equals(message.role()) ? "用户：" : "豆奶：").append(text).append('\n');
        }
        return sb.toString().trim();
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }
}
