package io.github.cn3shy.dounai.web;

import java.time.Duration;
import java.util.regex.Pattern;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;

import io.github.cn3shy.dounai.core.HttpUtil;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 豆奶页的匿名设备标识：HttpOnly Cookie 里存一个随机 UUID。
 * 会话与长期记忆按这个标识隔离，不做账号体系。
 */
public final class DeviceIdentity {
    public static final String COOKIE = "dounai_device";
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    /** 浏览器允许的最长 Cookie 寿命（400 天），减少"清缓存即失忆"。 */
    private static final Duration MAX_AGE = Duration.ofDays(400);

    private DeviceIdentity() {
    }

    /** 读取设备标识；没有或非法时生成一个并写回响应 Cookie。sameSite 取 Lax/Strict/None。 */
    public static String ensure(HttpServletRequest request, HttpServletResponse response, String sameSite) {
        String existing = current(request);
        if (existing != null) return existing;

        String effectiveSameSite = normalizeSameSite(sameSite);
        String id = java.util.UUID.randomUUID().toString();
        ResponseCookie cookie = ResponseCookie.from(COOKIE, id)
                .path("/")
                .httpOnly(true)
                .sameSite(effectiveSameSite)
                .maxAge(MAX_AGE)
                .secure(HttpUtil.isHttps(request) || "None".equals(effectiveSameSite))
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
        return id;
    }

    private static String normalizeSameSite(String value) {
        String normalized = value == null ? "" : value.trim();
        if (normalized.equalsIgnoreCase("None") || normalized.equalsIgnoreCase("Strict")) {
            return normalized.substring(0, 1).toUpperCase() + normalized.substring(1).toLowerCase();
        }
        return "Lax";
    }

    /** 只读当前设备标识；没有或非法返回 null（不写 Cookie）。 */
    public static String current(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie cookie : cookies) {
            if (COOKIE.equals(cookie.getName())) {
                String value = cookie.getValue();
                return value != null && UUID_PATTERN.matcher(value).matches() ? value : null;
            }
        }
        return null;
    }
}
