package io.github.cn3shy.dounai;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import io.github.cn3shy.dounai.config.DounaiServerPorts;

/**
 * TLS 开启时的真实端口行为：主端口是 HTTPS，明文辅助口只给回环 / 健康检查用。
 * 证书用 keytool 现场生成自签名 PKCS12；测试客户端信任一切。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.ssl.enabled=true",
        "server.address=127.0.0.1",
        "dounai.admin-password=test-admin-pass",
        "dounai.caller-key=sk-dounai-tls-test"
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TlsIntegrationTest {
    private static final String STORE_PASSWORD = "changeit";
    private static PgTestServer.TestDatabase testDatabase;
    private static int plainPort;

    static {
        try {
            plainPort = freePort();
            generateKeystore();
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException("准备 TLS 测试环境失败", e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        testDatabase = PgTestServer.createDatabase();
        registry.add("spring.datasource.url", testDatabase::url);
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> "");
        registry.add("server.ssl.key-store", () -> keystorePath().toUri().toString());
        registry.add("server.ssl.key-store-password", () -> STORE_PASSWORD);
        registry.add("server.ssl.key-store-type", () -> "PKCS12");
        registry.add(DounaiServerPorts.HTTP_PORT_PROPERTY, () -> String.valueOf(plainPort));
    }

    @LocalServerPort
    int tlsPort;

    @Autowired
    DounaiServerPorts ports;

    @Test
    void tlsPortServesHttps() throws Exception {
        HttpResponse<String> response = client().send(
                HttpRequest.newBuilder(URI.create("https://localhost:" + tlsPort + "/healthz")).GET().build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.sslSession().isPresent()).isTrue();
    }

    @Test
    void plainPortServesLoopbackWithoutRedirect() throws Exception {
        // 豆奶页 /api/chat → 网关的自调用走的就是这条路
        HttpResponse<String> config = client().send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + plainPort + "/api/config")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        HttpResponse<String> health = client().send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + plainPort + "/healthz")).GET().build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(config.statusCode()).isEqualTo(200);
        assertThat(config.body()).contains("\"model\"");
        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(config.headers().firstValue("Location")).isEmpty();
    }

    @Test
    void selfCallTargetsPlainPort() {
        assertThat(ports.tlsEnabled()).isTrue();
        assertThat(ports.plainHttp()).isEqualTo(plainPort);
    }

    // ---- 测试环境 ----

    private static HttpClient client() throws Exception {
        SSLContext ssl = SSLContext.getInstance("TLS");
        ssl.init(null, new TrustManager[]{new TrustAll()}, new SecureRandom());
        return HttpClient.newBuilder()
                .sslContext(ssl)
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static Path keystorePath() {
        return Path.of("target", "tls-test-keystore.p12").toAbsolutePath();
    }

    private static void generateKeystore() throws IOException, InterruptedException {
        Path keystore = keystorePath();
        Files.deleteIfExists(keystore);
        Path keytool = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name", "").toLowerCase().contains("win") ? "keytool.exe" : "keytool");
        Process process = new ProcessBuilder(
                keytool.toString(), "-genkeypair",
                "-keystore", keystore.toString(),
                "-storetype", "PKCS12",
                "-alias", "dounai",
                "-keyalg", "RSA", "-keysize", "2048",
                "-validity", "1",
                "-dname", "CN=localhost",
                "-storepass", STORE_PASSWORD,
                "-noprompt")
                .redirectErrorStream(true)
                .start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!process.waitFor(60, TimeUnit.SECONDS) || process.exitValue() != 0) {
            throw new IllegalStateException("keytool 生成测试证书失败：" + output);
        }
    }

    private static final class TrustAll implements X509TrustManager {
        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) {
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) {
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }
}
