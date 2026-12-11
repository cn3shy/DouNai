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
        Page page,
        String cookieSameSite) {

    /**
     * 豆奶聊天页站点：前端页面 + 同源 /api/chat。单进程单端口，不再有独立监听。
     * searchBaseUrl 指向自托管 SearXNG；留空 = 关闭联网搜索。
     * upstreamBaseUrl / timeoutMs 是人工回复时代的遗留配置，保留以兼容旧 .env。
     */
    public record Page(
            String caller,
            String systemPrompt,
            String upstreamBaseUrl,
            long timeoutMs,
            String searchBaseUrl) {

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

    /** Cookie SameSite：合法值 Lax / Strict / None；None 用于前端跨站部署（要求 HTTPS）。 */
    public String cookieSameSiteOrLax() {
        String value = cookieSameSite == null ? "" : cookieSameSite.trim();
        if (value.equalsIgnoreCase("None") || value.equalsIgnoreCase("Strict")) {
            return value.substring(0, 1).toUpperCase() + value.substring(1).toLowerCase();
        }
        return "Lax";
    }
}
