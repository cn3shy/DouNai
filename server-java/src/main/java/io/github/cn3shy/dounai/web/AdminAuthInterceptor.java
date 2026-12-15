package io.github.cn3shy.dounai.web;

import java.io.IOException;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import io.github.cn3shy.dounai.auth.ChatUserStore;
import io.github.cn3shy.dounai.auth.ShyIdLoginService;
import io.github.cn3shy.dounai.core.HttpUtil;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 豆奶操作台鉴权：只允许 ShyID 会话中 app_roles 含 Admin（或 Owner）的用户。
 * 旧的「管理员密码会话」已下线；User 只能使用前台聊天。
 */
@Component
public class AdminAuthInterceptor implements HandlerInterceptor {
    private final ShyIdLoginService loginService;
    private final ChatUserStore users;

    public AdminAuthInterceptor(ShyIdLoginService loginService, ChatUserStore users) {
        this.loginService = loginService;
        this.users = users;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) return true;
        String sub = loginService.currentSub(request);
        ChatUserStore.ChatUser user = sub == null ? null : users.findBySub(sub);
        if (user != null && user.isAdmin()) return true;
        HttpUtil.writeJson(response, 401, java.util.Map.of("error", "unauthorized"));
        return false;
    }

    public static String shyIdSessionToken(HttpServletRequest request) {
        jakarta.servlet.http.Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (jakarta.servlet.http.Cookie cookie : cookies) {
            if (ShyIdLoginService.SESSION_COOKIE.equals(cookie.getName())) return cookie.getValue();
        }
        return null;
    }

    public static String sessionToken(HttpServletRequest request) {
        jakarta.servlet.http.Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (jakarta.servlet.http.Cookie cookie : cookies) {
            if (SessionStore.SESSION_COOKIE.equals(cookie.getName())) return cookie.getValue();
        }
        return null;
    }
}
