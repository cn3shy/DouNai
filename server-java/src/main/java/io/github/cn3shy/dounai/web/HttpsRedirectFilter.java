package io.github.cn3shy.dounai.web;

import java.io.IOException;

import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import io.github.cn3shy.dounai.config.DounaiServerPorts;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * TLS 开启时，明文连接器上的请求一律 308 跳转到 HTTPS。
 * 例外：/healthz、ACME HTTP-01 验证路径、来自本机回环的请求（豆奶页对网关的自调用走明文口）。
 */
@Component
public class HttpsRedirectFilter extends OncePerRequestFilter {
    private final DounaiServerPorts ports;

    public HttpsRedirectFilter(DounaiServerPorts ports) {
        this.ports = ports;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!ports.tlsEnabled() || request.isSecure()) return true;
        String path = request.getRequestURI();
        if (path.equals("/healthz") || path.startsWith("/.well-known/acme-challenge/")) return true;
        return isLoopback(request.getRemoteAddr());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String host = request.getHeader("Host");
        if (host == null || host.isBlank()) host = "localhost";
        // Host 可能带着明文端口（http://域名:8088），跳转时去掉
        int port = request.getLocalPort() > 0 ? request.getLocalPort() : request.getServerPort();
        String suffix = ":" + port;
        if (host.endsWith(suffix)) host = host.substring(0, host.length() - suffix.length());
        String query = request.getQueryString();
        String location = "https://" + host + request.getRequestURI() + (query == null ? "" : "?" + query);
        response.setStatus(308); // Permanent Redirect：浏览器重发时保留方法和请求体
        response.setHeader("Location", location);
        response.setHeader("Cache-Control", "no-store");
    }

    static boolean isLoopback(String ip) {
        if (ip == null) return false;
        String value = ip.trim();
        return value.equals("127.0.0.1") || value.equals("::1") || value.equals("0:0:0:0:0:0:0:1")
                || value.startsWith("127.");
    }
}
