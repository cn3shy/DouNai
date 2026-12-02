package io.github.cn3shy.dounai.web;

import java.io.IOException;

import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * 单端口全栈：同一个进程同时托管豆奶聊天页（/）与操作台（/admin）。
 * 静态资源由 WebConfig 的资源处理器提供，这里只负责两个 HTML 入口（no-cache，发版即生效）。
 */
@Controller
public class PageController {
    private static final MediaType HTML = new MediaType("text", "html", java.nio.charset.StandardCharsets.UTF_8);
    private static final MediaType TEXT = new MediaType("text", "plain", java.nio.charset.StandardCharsets.UTF_8);

    private final FrontendAssets assets;

    public PageController(FrontendAssets assets) {
        this.assets = assets;
    }

    /** 豆奶聊天页。 */
    @GetMapping({"/", "/index.html"})
    public ResponseEntity<?> index() {
        return serve("index.html", "豆奶前端尚未构建：请先执行 pnpm -C dounai build");
    }

    /** 操作台：/admin 与 /admin/ 都可以打开。 */
    @GetMapping({"/admin", "/admin/"})
    public ResponseEntity<?> admin() {
        return serve("admin.html", "操作台前端尚未构建：请先执行 pnpm -C dounai build");
    }

    private ResponseEntity<?> serve(String file, String missingHint) {
        Resource resource = assets.resolve(file);
        if (resource == null) {
            return ResponseEntity.status(503).cacheControl(CacheControl.noStore()).contentType(TEXT)
                    .body(missingHint);
        }
        try {
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noCache())
                    .contentType(HTML)
                    .body(resource.getContentAsByteArray());
        } catch (IOException e) {
            return ResponseEntity.status(500).cacheControl(CacheControl.noStore()).contentType(TEXT)
                    .body("读取前端页面失败");
        }
    }
}
