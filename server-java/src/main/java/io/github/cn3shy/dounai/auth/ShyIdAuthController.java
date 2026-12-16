package io.github.cn3shy.dounai.auth;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.github.cn3shy.dounai.core.HttpUtil;
import io.github.cn3shy.dounai.web.DeviceIdentity;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 豆奶页的 ShyID 登录端点。会话 Cookie：HttpOnly + SameSite，7 天有效。
 * 登录成功后把旧匿名设备（dounai_device Cookie）的历史一次性迁移到用户名下。
 */
@RestController
public class ShyIdAuthController {

    private final ShyIdLoginService loginService;
    private final ChatUserStore users;
    private final ShyIdProperties properties;

    public ShyIdAuthController(ShyIdLoginService loginService, ChatUserStore users, ShyIdProperties properties) {
        this.loginService = loginService;
        this.users = users;
        this.properties = properties;
    }

    /** 跳转 ShyID 授权页。redirectTarget 为登录后回跳的站内相对路径（如 /admin）。 */
    @GetMapping("/api/auth/login")
    public void login(@RequestParam(value = "redirect", required = false) String redirectTarget,
                      HttpServletResponse response) throws IOException {
        if (!loginService.enabled()) {
            HttpUtil.writeJson(response, 400, Map.of("error", "ShyID 登录未配置"));
            return;
        }
        response.setHeader("Cache-Control", "no-store");
        response.sendRedirect(loginService.beginLogin(redirectTarget));
    }

    /** ShyID 授权回调：换 token、登记用户、迁移匿名历史、种会话 Cookie。 */
    @GetMapping("/api/auth/callback")
    public void callback(@RequestParam(value = "code", required = false) String code,
                         @RequestParam(value = "state", required = false) String state,
                         @RequestParam(value = "error", required = false) String error,
                         HttpServletRequest request,
                         HttpServletResponse response) throws IOException {
        if (error != null && !error.isBlank()) {
            HttpUtil.writeJson(response, 400, Map.of("error", "授权被拒绝：" + error));
            return;
        }
        try {
            ShyIdLoginService.LoginResult result = loginService.completeLogin(code, state);
            String deviceCookie = DeviceIdentity.current(request);
            if (deviceCookie != null) {
                users.bindDevice(deviceCookie, result.user().sub());
            }
            response.addHeader(HttpHeaders.SET_COOKIE, sessionCookie(result.sessionToken()).toString());
            response.setHeader("Cache-Control", "no-store");
            String redirectTarget = result.redirectTo() == null || result.redirectTo().isBlank()
                    ? "/" : result.redirectTo();
            String redirectPath = URI.create(redirectTarget).getPath();
            boolean adminRedirect = redirectPath.equals("/admin") || redirectPath.startsWith("/admin/");
            if (adminRedirect && !result.user().isAdmin()) {
                redirectTarget = "/?admin_denied=1";
            }
            response.sendRedirect(redirectTarget);
        } catch (Exception exception) {
            String message = exception.getMessage() == null ? "登录失败" : exception.getMessage();
            response.setHeader("Cache-Control", "no-store");
            response.sendRedirect("/?auth_error=" + URLEncoder.encode(message, StandardCharsets.UTF_8));
        }
    }

    /** 当前登录用户；未登录 401。 */
    @GetMapping("/api/auth/me")
    public void me(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String sub = loginService.currentSub(request);
        if (sub == null) {
            HttpUtil.writeJson(response, 401, Map.of("error", "unauthenticated"));
            return;
        }
        ChatUserStore.ChatUser user = users.findBySub(sub);
        if (user == null) {
            HttpUtil.writeJson(response, 401, Map.of("error", "unauthenticated"));
            return;
        }
        response.setHeader("Cache-Control", "no-store");
        HttpUtil.writeJson(response, 200, Map.of(
                "sub", user.sub(),
                "username", user.username(),
                "nickname", user.nickname(),
                "avatarUrl", user.avatarUrl()));
    }

    /** 退出登录。 */
    @PostMapping("/api/auth/logout")
    public void logout(HttpServletRequest request, HttpServletResponse response) throws IOException {
        loginService.destroy(loginService.currentSub(request) == null ? null : sessionToken(request));
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(ShyIdLoginService.SESSION_COOKIE, "")
        .path("/").httpOnly(true).sameSite(properties.cookieSameSiteOrLax())
        .maxAge(Duration.ZERO).secure("None".equals(properties.cookieSameSiteOrLax())).build().toString());
        response.setHeader("Cache-Control", "no-store");
        HttpUtil.writeJson(response, 200, Map.of("ok", true));
    }

    private String sessionToken(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie cookie : cookies) {
            if (ShyIdLoginService.SESSION_COOKIE.equals(cookie.getName())) return cookie.getValue();
        }
        return null;
    }

    private ResponseCookie sessionCookie(String value) {
        boolean secure = "None".equals(properties.cookieSameSiteOrLax());
        ResponseCookie.ResponseCookieBuilder builder = ResponseCookie
                .from(ShyIdLoginService.SESSION_COOKIE, value)
                .path("/")
                .httpOnly(true)
                .sameSite(properties.cookieSameSiteOrLax())
                .maxAge(value.isEmpty() ? Duration.ZERO : Duration.ofDays(7));
        return builder.secure(secure).build();
    }
}

