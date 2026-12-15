package io.github.cn3shy.dounai.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * ShyID（统一身份）接入配置，与 .env 对齐：
 * SHYID_ISSUER / SHYID_CLIENT_ID / SHYID_CLIENT_SECRET / SHYID_REDIRECT_URI。
 * 三项核心配置齐全时启用登录墙；留空则豆奶页保持旧的匿名行为（本地开发用）。
 */
@ConfigurationProperties(prefix = "shyid")
public record ShyIdProperties(
        String issuer,
        String clientId,
        String clientSecret,
        String redirectUri,
        String cookieSameSite) {

    public boolean enabled() {
        return notBlank(issuer) && notBlank(clientId) && notBlank(clientSecret);
    }

    public boolean callbackConfigured() {
        return notBlank(redirectUri);
    }

    public String issuerNormalized() {
        return issuer == null ? "" : issuer.replaceAll("/+$", "");
    }

    public String cookieSameSiteOrLax() {
        String value = cookieSameSite == null ? "" : cookieSameSite.trim();
        if (value.equalsIgnoreCase("None") || value.equalsIgnoreCase("Strict")) {
            return value.substring(0, 1).toUpperCase() + value.substring(1).toLowerCase();
        }
        return "Lax";
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
