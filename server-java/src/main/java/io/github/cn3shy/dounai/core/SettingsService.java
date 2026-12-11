package io.github.cn3shy.dounai.core;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** settings 表的访问层。 */
@Service
public class SettingsService {
    public static final String DEFAULT_TIMEOUT_MS = "default_timeout_ms";
    public static final String ADMIN_PASSWORD_HASH = "admin_password_hash";
    public static final String CALLER_KEY = "caller_key";
    /**
     * 默认厂商 id。键名沿用人工转发时代的 auto_forward_provider_id：v4 迁移原地改义，
     * 存量部署升级后原来自动转发用的厂商自动成为默认厂商，无需重新配置。
     */
    public static final String DEFAULT_PROVIDER_ID = "auto_forward_provider_id";
    /** 豆奶页每 IP 每分钟消息上限；0 = 不限。 */
    public static final String PAGE_RATE_LIMIT = "page_rate_limit";
    /** 长期记忆开关；缺省开启。 */
    public static final String MEMORY_ENABLED = "memory_enabled";
    public static final String SENSITIVE_WORDS = "sensitive_words";
    public static final String SENSITIVE_FILTER_ENABLED = "sensitive_filter_enabled";
    /** 上游协议：anthropic / openai。缺省 anthropic。 */
    public static final String PROVIDER_PROTOCOL = "provider_protocol";
    /** 未指定 max_tokens 时的上游输出上限。 */
    public static final String PROVIDER_MAX_TOKENS = "provider_max_tokens";

    /** 豆奶页每 IP 每分钟消息上限的默认值。 */
    public static final int DEFAULT_PAGE_RATE_LIMIT = 10;

    public static final String DEFAULT_PROVIDER_PROTOCOL = "anthropic";
    public static final int DEFAULT_PROVIDER_MAX_TOKENS = 8192;
    public static final int MIN_PROVIDER_MAX_TOKENS = 1;
    public static final int MAX_PROVIDER_MAX_TOKENS = 32768;

    private final JdbcTemplate jdbc;

    public SettingsService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public String getSetting(String key) {
        List<String> rows = jdbc.query("SELECT `value` FROM settings WHERE `key` = ?",
                (rs, i) -> rs.getString(1), key);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public void setSetting(String key, String value) {
        boolean exists = jdbc.queryForObject("SELECT COUNT(*) FROM settings WHERE `key` = ?",
                Integer.class, key) > 0;
        if (exists) {
            jdbc.update("UPDATE settings SET `value` = ? WHERE `key` = ?", value, key);
        } else {
            jdbc.update("INSERT INTO settings (`key`, `value`) VALUES (?, ?)", key, value);
        }
    }

    /** 首次启动播种默认值；已有值不覆盖。 */
    public void initSettings(long defaultTimeoutMs) {
        if (getSetting(DEFAULT_TIMEOUT_MS) == null) {
            jdbc.update("INSERT INTO settings (`key`, `value`) VALUES (?, ?)",
                    DEFAULT_TIMEOUT_MS, String.valueOf(defaultTimeoutMs));
        }
        if (getSetting(PAGE_RATE_LIMIT) == null) {
            jdbc.update("INSERT INTO settings (`key`, `value`) VALUES (?, ?)",
                    PAGE_RATE_LIMIT, String.valueOf(DEFAULT_PAGE_RATE_LIMIT));
        }
    }

    public long getDefaultTimeoutMs() {
        return defaultTimeoutMs(180_000L);
    }

    public long defaultTimeoutMs(long fallback) {
        String raw = getSetting(DEFAULT_TIMEOUT_MS);
        if (raw == null) return fallback;
        try {
            long value = Long.parseLong(raw.trim());
            return value > 0 ? value : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** 默认厂商 id；空串 = 未配置。 */
    public String getDefaultProviderId() {
        String value = getSetting(DEFAULT_PROVIDER_ID);
        return value == null ? "" : value.trim();
    }

    public void setDefaultProviderId(String providerId) {
        setSetting(DEFAULT_PROVIDER_ID, providerId == null ? "" : providerId.trim());
    }

    /** 豆奶页每 IP 每分钟消息上限；非法或负数回落默认值，0 = 不限。 */
    public int getPageRateLimit() {
        String raw = getSetting(PAGE_RATE_LIMIT);
        if (raw == null) return DEFAULT_PAGE_RATE_LIMIT;
        try {
            int value = Integer.parseInt(raw.trim());
            return value >= 0 ? value : DEFAULT_PAGE_RATE_LIMIT;
        } catch (NumberFormatException e) {
            return DEFAULT_PAGE_RATE_LIMIT;
        }
    }

    public void setPageRateLimit(int limit) {
        setSetting(PAGE_RATE_LIMIT, String.valueOf(limit));
    }

    /** 上游协议；只接受 anthropic / openai，其他值一律回落 anthropic。 */
    public String getProviderProtocol() {
        String raw = getSetting(PROVIDER_PROTOCOL);
        if (raw != null && "openai".equalsIgnoreCase(raw.trim())) return "openai";
        return DEFAULT_PROVIDER_PROTOCOL;
    }

    public void setProviderProtocol(String protocol) {
        String normalized = protocol != null && "openai".equalsIgnoreCase(protocol.trim())
                ? "openai" : DEFAULT_PROVIDER_PROTOCOL;
        setSetting(PROVIDER_PROTOCOL, normalized);
    }

    /** 上游输出上限 max_tokens；超出 1–32768 或非法值回落 8192。 */
    public int getProviderMaxTokens() {
        String raw = getSetting(PROVIDER_MAX_TOKENS);
        if (raw == null) return DEFAULT_PROVIDER_MAX_TOKENS;
        try {
            int value = Integer.parseInt(raw.trim());
            return value >= MIN_PROVIDER_MAX_TOKENS && value <= MAX_PROVIDER_MAX_TOKENS
                    ? value : DEFAULT_PROVIDER_MAX_TOKENS;
        } catch (NumberFormatException e) {
            return DEFAULT_PROVIDER_MAX_TOKENS;
        }
    }

    public void setProviderMaxTokens(int maxTokens) {
        int normalized = maxTokens >= MIN_PROVIDER_MAX_TOKENS && maxTokens <= MAX_PROVIDER_MAX_TOKENS
                ? maxTokens : DEFAULT_PROVIDER_MAX_TOKENS;
        setSetting(PROVIDER_MAX_TOKENS, String.valueOf(normalized));
    }

    public String getCallerKey() {
        return getSetting(CALLER_KEY);
    }

    /** 敏感词过滤默认开启；只有显式设为 0 才关闭。 */
    public boolean isSensitiveFilterEnabled() {
        return !"0".equals(getSetting(SENSITIVE_FILTER_ENABLED));
    }

    public void setSensitiveFilterEnabled(boolean enabled) {
        setSetting(SENSITIVE_FILTER_ENABLED, enabled ? "1" : "0");
    }

    /** 长期记忆默认开启；只有显式设为 0 才关闭。 */
    public boolean isMemoryEnabled() {
        return !"0".equals(getSetting(MEMORY_ENABLED));
    }

    public void setMemoryEnabled(boolean enabled) {
        setSetting(MEMORY_ENABLED, enabled ? "1" : "0");
    }

    /** 操作台配置的敏感词原文；null/空串表示使用内置默认词库。 */
    public String getSensitiveWordsText() {
        return getSetting(SENSITIVE_WORDS);
    }

    public void setSensitiveWordsText(String text) {
        setSetting(SENSITIVE_WORDS, text == null ? "" : text);
    }

    public String regenerateCallerKey() {
        String key = Passwords.newCallerKey();
        setSetting(CALLER_KEY, key);
        return key;
    }

    public boolean verifyAdminPassword(String password) {
        String stored = getSetting(ADMIN_PASSWORD_HASH);
        return stored != null && Passwords.verifyPassword(password, stored);
    }

    public void setAdminPassword(String password) {
        setSetting(ADMIN_PASSWORD_HASH, Passwords.hashPassword(password));
    }

    public record AdminBootstrap(String source, String password) {
    }

    public record CallerKeyBootstrap(String source, String key) {
    }

    /** source: env / generated / null（已有，不动） */
    public AdminBootstrap ensureAdminPassword(String fromEnv) {
        if (getSetting(ADMIN_PASSWORD_HASH) != null) return new AdminBootstrap(null, null);
        if (fromEnv != null && !fromEnv.isEmpty()) {
            setAdminPassword(fromEnv);
            return new AdminBootstrap("env", null);
        }
        String password = Passwords.newAdminPassword();
        setAdminPassword(password);
        return new AdminBootstrap("generated", password);
    }

    /** source: env / generated / existing */
    public CallerKeyBootstrap ensureCallerKey(String fromEnv) {
        if (getCallerKey() != null) return new CallerKeyBootstrap("existing", null);
        if (fromEnv != null && !fromEnv.isEmpty()) {
            setSetting(CALLER_KEY, fromEnv);
            return new CallerKeyBootstrap("env", null);
        }
        String key = regenerateCallerKey();
        return new CallerKeyBootstrap("generated", key);
    }

    public boolean callerKeyMatches(String expected, String provided) {
        return expected != null && provided != null && Passwords.constantTimeEquals(expected, provided);
    }
}
