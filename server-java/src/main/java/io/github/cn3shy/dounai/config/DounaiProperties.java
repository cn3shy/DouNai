package io.github.cn3shy.dounai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 与 .env 对齐的配置。空字符串表示"未设置"，由启动引导逻辑决定是否随机生成。
 */
@ConfigurationProperties(prefix = "dounai")
public record DounaiProperties(
        String adminPassword,
        String callerKey,
        long defaultTimeoutMs,
        String modelName,
        long ssePingMs,
        long hubPingMs,
        long typewriterTickMs,
        Page page) {

    /**
     * 豆奶聊天页站点：前端页面 + 同源 /api/chat。单进程单端口，不再有独立监听。
     * timeoutMs 是豆奶请求的挂起上限：访客不该等 3 分钟，取它与全局默认值的较小者。
     */
    public record Page(
            String caller,
            String systemPrompt,
            String upstreamBaseUrl,
            long timeoutMs) {

        public static final long DEFAULT_TIMEOUT_MS = 90_000;

        public long effectiveTimeoutMs(long globalDefaultMs) {
            long own = timeoutMs > 0 ? timeoutMs : DEFAULT_TIMEOUT_MS;
            return globalDefaultMs > 0 ? Math.min(own, globalDefaultMs) : own;
        }
    }

    public String adminPasswordOrNull() {
        return adminPassword == null || adminPassword.isEmpty() ? null : adminPassword;
    }

    public String callerKeyOrNull() {
        return callerKey == null || callerKey.isEmpty() ? null : callerKey;
    }

    public String modelNameOr(String fallback) {
        return modelName == null || modelName.isBlank() ? fallback : modelName;
    }
}
