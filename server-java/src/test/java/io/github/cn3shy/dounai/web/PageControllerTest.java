package io.github.cn3shy.dounai.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;

import io.github.cn3shy.dounai.config.DounaiServerPorts;

class PageControllerTest {

    private static PageController controller(String indexBody, String adminBody) {
        FrontendAssets assets = new FrontendAssets() {
            @Override
            public Resource resolve(String relativePath) {
                if ("index.html".equals(relativePath) && indexBody != null) return new ByteArrayResource(indexBody.getBytes(StandardCharsets.UTF_8));
                if ("admin.html".equals(relativePath) && adminBody != null) return new ByteArrayResource(adminBody.getBytes(StandardCharsets.UTF_8));
                return null;
            }
        };
        return new PageController(assets);
    }

    @Test
    void rootServesDounaiPageAndAdminServesConsole() {
        PageController controller = controller("<html>dounai</html>", "<html>admin</html>");

        ResponseEntity<?> index = controller.index();
        ResponseEntity<?> admin = controller.admin();

        assertThat(index.getStatusCode().value()).isEqualTo(200);
        assertThat(new String((byte[]) index.getBody(), StandardCharsets.UTF_8)).isEqualTo("<html>dounai</html>");
        assertThat(index.getHeaders().getCacheControl()).contains("no-cache");
        assertThat(index.getHeaders().getContentType().toString()).startsWith("text/html");
        assertThat(new String((byte[]) admin.getBody(), StandardCharsets.UTF_8)).isEqualTo("<html>admin</html>");
    }

    @Test
    void missingFrontendIs503WithHint() {
        PageController controller = controller(null, "<html>admin</html>");

        ResponseEntity<?> index = controller.index();

        assertThat(index.getStatusCode().value()).isEqualTo(503);
        assertThat(index.getHeaders().getCacheControl()).contains("no-store");
        assertThat(((String) index.getBody())).contains("pnpm -C dounai build");
    }

    @Test
    void dounaiControllerUsesPlainPortForGatewaySelfCall() {
        // TLS 开启：自调用应走明文口 8088 而不是 HTTPS 的 8443
        assertThat(new DounaiServerPorts(8443, 8088, true).plainHttp()).isEqualTo(8088);
        // TLS 关闭：只有主端口
        assertThat(new DounaiServerPorts(8088, 0, false).plainHttp()).isEqualTo(8088);
        // TLS 开启但没配明文口：退回主端口
        assertThat(new DounaiServerPorts(8443, 0, true).plainHttp()).isEqualTo(8443);
    }

    @Test
    void frontendAssetsRejectsPathEscape() {
        FrontendAssets assets = new FrontendAssets();
        assertThat(assets.resolve("../pom.xml")).isNull();
        assertThat(assets.resolve("/etc/passwd")).isNull();
        assertThat(assets.resolve("")).isNull();
    }
}
