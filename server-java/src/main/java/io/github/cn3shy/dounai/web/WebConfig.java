package io.github.cn3shy.dounai.web;

import io.github.cn3shy.dounai.auth.ChatAuthInterceptor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** 前后端分离后的跨域与鉴权装配：后端只提供 API，页面由前端独立部署。 */
@Configuration
public class WebConfig implements WebMvcConfigurer {
    private final AdminAuthInterceptor adminAuthInterceptor;
    private final ChatAuthInterceptor chatAuthInterceptor;
    /** 逗号分隔的前端来源白名单；留空时退化为「任意来源但不带凭证」。 */
    @Value("${dounai.cors.allowed-origins:}")
    private String corsAllowedOrigins;

    public WebConfig(AdminAuthInterceptor adminAuthInterceptor, ChatAuthInterceptor chatAuthInterceptor) {
        this.adminAuthInterceptor = adminAuthInterceptor;
        this.chatAuthInterceptor = chatAuthInterceptor;
    }

    @Bean
    public CorsFilter corsFilter() {
        CorsConfiguration config = new CorsConfiguration();
        List<String> origins = parseOrigins(corsAllowedOrigins);
        if (!origins.isEmpty()) {
            // 指定前端来源：允许携带 Cookie（设备标识 / 管理员会话跨站可用）
            config.setAllowedOrigins(origins);
            config.setAllowCredentials(true);
        } else {
            // 未配置白名单：保持开放的网关语义（任意来源，不带凭证）
            config.addAllowedOrigin("*");
        }
        config.setAllowedMethods(List.of("GET", "POST", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Content-Type", "Authorization", "x-api-key",
                "anthropic-version", "x-dounai-caller"));
        // 豆奶页 fetch 需要读取的响应头
        config.setExposedHeaders(List.of("X-Dounai-Conversation", "X-Dounai-Blocked"));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/v1/**", config);
        source.registerCorsConfiguration("/admin/api/**", config);
        source.registerCorsConfiguration("/api/**", config);
        return new CorsFilter(source);
    }

    private static List<String> parseOrigins(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.isBlank()) return out;
        for (String part : Arrays.asList(raw.split(","))) {
            String origin = part.trim();
            if (!origin.isEmpty()) out.add(origin);
        }
        return out;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(adminAuthInterceptor)
                .addPathPatterns("/admin/api/**")
                .excludePathPatterns("/admin/api/login");
        registry.addInterceptor(chatAuthInterceptor)
                .addPathPatterns("/api/chat", "/api/conversations", "/api/conversations/**");
    }
}
