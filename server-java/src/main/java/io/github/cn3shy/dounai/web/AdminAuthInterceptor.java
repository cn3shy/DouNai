package io.github.cn3shy.dounai.web;

import java.io.IOException;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import io.github.cn3shy.dounai.auth.ChatUserStore;
import io.github.cn3shy.dounai.auth.ShyIdLoginService;
import io.github.cn3shy.dounai.core.HttpUtil;
import io.github.cn3shy.dounai.core.Json;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Component
public class AdminAuthInterceptor implements HandlerInterceptor {
    private final SessionStore sessions;
    private final ShyIdLoginService loginService;
    private final ChatUserStore users;

    public AdminAuthInterceptor(SessionStore sessions,
                                ShyIdLoginService loginService,
                                ChatUserStore users) {
        this.sessions = sessions;
        this.loginService = loginService;
        this.users = users;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) return true;
        if (sessions.verify(sessionToken(request))) return true;
        String sub = loginService.currentSub(request);
        ChatUserStore.ChatUser user = sub == null ? null : users.findBySub(sub);
        if (user != null && user.isAdmin()) return true;
        HttpUtil.writeJson(response, 401, java.util.Map.of("error", "unauthorized"));
        return false;
    }

    public static String shyIdSessionToken(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie cookie : cookies) {
            if (ShyIdLoginService.SESSION_COOKIE.equals(cookie.getName())) return cookie.getValue();
        }
        return null;
    }

    public static String sessionToken(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie cookie : cookies) {
            if (SessionStore.SESSION_COOKIE.equals(cookie.getName())) return cookie.getValue();
        }
        return null;
    }
}
