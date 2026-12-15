package io.github.cn3shy.dounai.auth;

import java.io.IOException;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import io.github.cn3shy.dounai.core.HttpUtil;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 豆奶聊天登录墙：/api/chat 与 /api/conversations 必须持有有效的 ShyID 会话。
 * 未登录一律 401（前端收到后引导去 /api/auth/login）。
 */
@Component
public class ChatAuthInterceptor implements HandlerInterceptor {

    public static final String USER_ATTR = "chat.sub";

    private final ShyIdLoginService loginService;

    public ChatAuthInterceptor(ShyIdLoginService loginService) {
        this.loginService = loginService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) return true;
        String sub = loginService.currentSub(request);
        if (sub == null) {
            HttpUtil.writeJson(response, 401, Map.of("error", "unauthenticated"));
            return false;
        }
        request.setAttribute(USER_ATTR, sub);
        return true;
    }

    /** 控制器里取当前用户 sub（拦截器已保证非空）。 */
    public static String currentUser(HttpServletRequest request) {
        return (String) request.getAttribute(USER_ATTR);
    }
}
