package io.github.cn3shy.dounai;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 单端口全栈：同一个端口同时给豆奶页、操作台和网关。
 * 前端产物来自打进 jar 的 classpath 副本；没构建前端时整个类跳过。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "dounai.admin-password=test-admin-pass",
        "dounai.caller-key=sk-dounai-web-test"
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIf("frontendBuilt")
class FrontendServingTest {
    private static PgTestServer.TestDatabase testDatabase;

    static boolean frontendBuilt() {
        return new ClassPathResource("dounai/dist/index.html").exists();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        testDatabase = PgTestServer.createDatabase();
        registry.add("spring.datasource.url", testDatabase::url);
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> "");
    }

    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @Test
    void rootServesDounaiPageWithSecurityHeaders() throws Exception {
        HttpResponse<String> response = get("/");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("content-type").orElse("")).startsWith("text/html");
        assertThat(response.body()).contains("<div id=\"app\"");
        assertThat(response.headers().firstValue("Content-Security-Policy").orElse("")).contains("script-src 'self'");
        assertThat(response.headers().firstValue("cache-control").orElse("")).contains("no-cache");
    }

    @Test
    void adminServesConsoleWithoutCsp() throws Exception {
        HttpResponse<String> response = get("/admin/");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("admin");
        assertThat(response.headers().firstValue("Content-Security-Policy")).isEmpty();
    }

    @Test
    void assetsReferencedByPageAreServed() throws Exception {
        String html = get("/").body();
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("src=\"(/dounai-assets/[^\"]+)\"").matcher(html);
        assertThat(matcher.find()).isTrue();

        HttpResponse<String> asset = get(matcher.group(1));

        assertThat(asset.statusCode()).isEqualTo(200);
        assertThat(asset.headers().firstValue("cache-control").orElse("")).contains("immutable");
    }

    @Test
    void healthzIsPlainText() throws Exception {
        HttpResponse<String> response = get("/healthz");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Security-Policy")).isEmpty();
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
