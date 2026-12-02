package io.github.cn3shy.dounai.web;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

import io.github.cn3shy.dounai.config.DounaiProperties;
import jakarta.servlet.http.HttpServletRequest;

/** 按端口分站点：8088 操作台首页，8099 豆奶首页；/admin 在两个端口都可打开操作台。 */
@Controller
public class PageController {
    private final DounaiProperties properties;

    public PageController(DounaiProperties properties) {
        this.properties = properties;
    }

    @GetMapping({"/", "/index.html"})
    public ResponseEntity<?> index(HttpServletRequest request) {
        DounaiProperties.Page page = properties.page();
        boolean isPage = page != null && page.enabled() && request.getLocalPort() == page.port();
        return serveIndex(isPage, isPage
                ? "豆奶前端尚未构建：请先执行 pnpm -C dounai build"
                : "操作台前端尚未构建：请先执行 pnpm -C dounai build");
    }

    /** 操作台页面：dounai.chat/admin 与 ai.3shy.cn/admin 共用同一个构建产物。 */
    @GetMapping({"/admin", "/admin/"})
    public ResponseEntity<?> admin() {
        return serveIndex(false, "操作台前端尚未构建：请先执行 pnpm -C dounai build");
    }

    private ResponseEntity<?> serveIndex(boolean isPage, String missingHint) {
        Path index = Path.of(isPage ? "dounai/dist/index.html" : "dounai/dist/admin.html");
        if (!Files.isRegularFile(index)) {
            return ResponseEntity.status(503)
                    .cacheControl(org.springframework.http.CacheControl.noStore())
                    .contentType(new MediaType("text", "plain", java.nio.charset.StandardCharsets.UTF_8))
                    .body(missingHint);
        }
        try {
            byte[] body = Files.readAllBytes(index);
            return ResponseEntity.ok()
                    .cacheControl(org.springframework.http.CacheControl.noCache())
                    .contentType(new MediaType("text", "html", java.nio.charset.StandardCharsets.UTF_8))
                    .body(body);
        } catch (IOException e) {
            return ResponseEntity.status(500)
                    .cacheControl(org.springframework.http.CacheControl.noStore())
                    .contentType(new MediaType("text", "plain", java.nio.charset.StandardCharsets.UTF_8))
                    .body("读取前端页面失败");
        }
    }
}
