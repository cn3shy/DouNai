package io.github.cn3shy.dounai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.fasterxml.jackson.databind.JsonNode;

import io.github.cn3shy.dounai.core.Json;
import io.github.cn3shy.dounai.core.SettingsService;

/** 直连转发时代的端到端测试：豆奶页、OpenAI/Anthropic 网关、用量、拉黑。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DounaiIntegrationTest {
    private static final String CALLER_KEY = "sk-dounai-test-caller-key";
    private static final String ADMIN_PASSWORD = "test-admin-pass";
    private static PgTestServer.TestDatabase testDatabase;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        testDatabase = PgTestServer.createDatabase();
        registry.add("spring.datasource.url", testDatabase::url);
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> "");
        registry.add("dounai.admin-password", () -> ADMIN_PASSWORD);
        registry.add("dounai.caller-key", () -> CALLER_KEY);
        registry.add("dounai.sse-ping-ms", () -> "80");
        // 测试会连续创建大量会话，放宽 IP 限流，避免测试自己触发 429
        registry.add("dounai.new-thread-limit", () -> "1000");
    }

    @LocalServerPort
    int port;

    @Autowired
    SettingsService settings;
    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @BeforeEach
    void cleanup() {
        jdbc.update("DELETE FROM jobs");
        jdbc.update("DELETE FROM messages");
        jdbc.update("DELETE FROM threads");
        jdbc.update("DELETE FROM providers");
        jdbc.update("DELETE FROM conversation_messages");
        jdbc.update("DELETE FROM conversations");
        jdbc.update("DELETE FROM device_memory");
        settings.setDefaultProviderId("");
        // 本批任务尚未把豆奶页下游切到 Anthropic，现有集成用例的 mock 上游仍是 OpenAI 兼容；
        // Task 7 重写这些用例时改为 anthropic。
        settings.setProviderProtocol("openai");
        settings.setPageRateLimit(1000);
        settings.setSensitiveWordsText("");
        settings.setSensitiveFilterEnabled(true);
        // 长期记忆默认关闭：异步提取会额外打上游，干扰请求计数断言；记忆用例单独开启
        settings.setMemoryEnabled(false);
    }

    @AfterAll
    void cleanupDatabase() {
        if (testDatabase != null) PgTestServer.dropDatabase(testDatabase);
    }

    // ---------------------------------------------------------------- helpers

    private String url(String path) {
        return "http://127.0.0.1:" + port + path;
    }

    private HttpResponse<String> call(String method, String path, String body, String cookie,
                                      String... headers) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url(path)))
                .timeout(Duration.ofSeconds(15))
                .header("content-type", "application/json");
        if (cookie != null) builder.header("cookie", cookie);
        for (int i = 0; i + 1 < headers.length; i += 2) builder.header(headers[i], headers[i + 1]);
        builder.method(method, body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private String login() throws Exception {
        HttpResponse<String> response = call("POST", "/admin/api/login",
                Json.stringify(Map.of("password", ADMIN_PASSWORD)), null);
        assertThat(response.statusCode()).isEqualTo(200);
        return response.headers().firstValue("set-cookie").orElseThrow().split(";")[0];
    }

    private String createProvider(String cookie, String name, String baseUrl, boolean pageVisible)
            throws Exception {
        return createProvider(cookie, name, null, baseUrl, pageVisible);
    }

    private String createProvider(String cookie, String name, String displayName,
                                  String baseUrl, boolean pageVisible) throws Exception {
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("name", name);
        if (displayName != null) body.put("displayName", displayName);
        body.put("baseUrl", baseUrl);
        body.put("apiKey", "test-upstream-key");
        body.put("model", "upstream-model");
        body.put("pageVisible", pageVisible);
        HttpResponse<String> response = call("POST", "/admin/api/providers",
                Json.stringify(body), cookie);
        assertThat(response.statusCode()).isEqualTo(200);
        return Json.parse(response.body()).path("provider").path("id").asText();
    }

    private void setDefaultProvider(String cookie, String providerId) throws Exception {
        HttpResponse<String> response = call("PATCH", "/admin/api/settings",
                Json.stringify(Map.of("defaultProviderId", providerId)), cookie);
        assertThat(response.statusCode()).isEqualTo(200);
    }

    private HttpRequest.Builder callerRequest(String path, String body, String ua) {
        return HttpRequest.newBuilder(URI.create(url(path)))
                .timeout(Duration.ofSeconds(15))
                .header("content-type", "application/json")
                .header("authorization", "Bearer " + CALLER_KEY)
                .header("user-agent", ua)
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
    }

    private static String pageBody(String content) {
        return Json.stringify(Map.of("content", content));
    }

    private static String deviceCookie(HttpResponse<?> response) {
        return response.headers().firstValue("set-cookie").orElse("").split(";")[0];
    }

    private static String gatewayBody(String model, String content, boolean stream) {
        Map<String, Object> body = Json.obj();
        body.put("model", model);
        body.put("messages", List.of(Map.of("role", "user", "content", content)));
        body.put("stream", stream);
        return Json.stringify(body);
    }

    private HttpResponse<InputStream> pageStream(String body) throws Exception {
        return pageStream(body, null);
    }

    private HttpResponse<InputStream> pageStream(String body, String cookie) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url("/api/chat")))
                .timeout(Duration.ofSeconds(15))
                .header("content-type", "application/json");
        if (cookie != null) builder.header("cookie", cookie);
        return http.sendAsync(builder
                        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                        .build(),
                HttpResponse.BodyHandlers.ofInputStream()).get(10, java.util.concurrent.TimeUnit.SECONDS);
    }

    private static void waitUntil(BooleanSupplier condition, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) fail("等待条件超时");
            Thread.sleep(10);
        }
    }

    private static final class SseCollector {
        private final StringBuilder text = new StringBuilder();
        private final Thread thread;

        SseCollector(InputStream input) {
            thread = Thread.ofVirtual().start(() -> {
                try (Reader reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
                    char[] buffer = new char[4096];
                    int n;
                    while ((n = reader.read(buffer)) >= 0) {
                        synchronized (text) {
                            text.append(buffer, 0, n);
                        }
                    }
                } catch (IOException ignored) {
                    // 连接关闭
                }
            });
        }

        String text() {
            synchronized (text) {
                return text.toString();
            }
        }

        void join() throws InterruptedException {
            thread.join(5000);
            assertThat(thread.isAlive()).isFalse();
        }
    }

    // ---------------------------------------------------------------- 豆奶页

    @Test
    void pageStreamsThroughDefaultProviderWithAlias() throws Exception {
        try (MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((request, out) -> {
                MockUpstream.writeSseHead(out);
                MockUpstream.writeSseData(out, MockUpstream.contentChunk("豆奶回复"));
                out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
            });
            String cookie = login();
            String providerId = createProvider(cookie, "豆奶-Pro", upstream.base() + "/v1", true);
            setDefaultProvider(cookie, providerId);

            HttpResponse<InputStream> response = pageStream(pageBody("你好"));
            assertThat(response.statusCode()).isEqualTo(200);
            String conversationId = response.headers().firstValue("X-Dounai-Conversation").orElseThrow();
            SseCollector collector = new SseCollector(response.body());
            collector.join();

            String text = collector.text();
            assertThat(text).contains("豆奶回复");
            assertThat(text).contains("\"model\":\"豆奶-Pro\"");
            assertThat(text).contains("event: message_stop");

            assertThat(upstream.requests()).hasSize(1);
            MockUpstream.Req sent = upstream.requests().get(0);
            assertThat(sent.headers().get("authorization")).isEqualTo("Bearer test-upstream-key");
            JsonNode payload = Json.parse(sent.body());
            assertThat(payload.path("model").asText()).isEqualTo("upstream-model");
            assertThat(payload.path("messages").get(0).path("role").asText()).isEqualTo("system");

            // 请求记录落库，供监控与用量使用
            Map<String, Object> row = jdbc.queryForMap(
                    "SELECT status, via, model, token_source FROM jobs ORDER BY created_at DESC LIMIT 1");
            assertThat(row.get("status")).isEqualTo("completed");
            assertThat(row.get("via")).isEqualTo("豆奶-Pro");

            // 会话已存服务端，列表可见
            JsonNode list = Json.parse(call("GET", "/api/conversations", null, deviceCookie(response)).body());
            assertThat(list.path("conversations").size()).isEqualTo(1);
            assertThat(list.path("conversations").get(0).path("id").asText()).isEqualTo(conversationId);
            assertThat(list.path("conversations").get(0).path("title").asText()).isEqualTo("你好");
        }
    }

    @Test
    void pageConversationsAreIsolatedByDeviceAndDeletable() throws Exception {
        try (MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((request, out) -> {
                MockUpstream.writeSseHead(out);
                MockUpstream.writeSseData(out, MockUpstream.contentChunk("收到"));
                out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
            });
            String cookie = login();
            String providerId = createProvider(cookie, "豆奶-Pro", upstream.base() + "/v1", true);
            setDefaultProvider(cookie, providerId);

            HttpResponse<InputStream> first = pageStream(pageBody("第一句"));
            String deviceA = deviceCookie(first);
            String conversationId = first.headers().firstValue("X-Dounai-Conversation").orElseThrow();
            new SseCollector(first.body()).join();

            // 同设备详情能看到用户 + 助手两条消息
            JsonNode detail = Json.parse(call("GET",
                    "/api/conversations/" + conversationId, null, deviceA).body());
            assertThat(detail.path("messages").size()).isEqualTo(2);
            assertThat(detail.path("messages").get(0).path("role").asText()).isEqualTo("user");
            assertThat(detail.path("messages").get(1).path("content").asText()).isEqualTo("收到");

            // 换设备：列表为空，详情 404
            HttpResponse<String> listB = call("GET", "/api/conversations", null, null);
            assertThat(Json.parse(listB.body()).path("conversations").size()).isZero();
            String deviceB = deviceCookie(listB);
            assertThat(call("GET", "/api/conversations/" + conversationId, null, deviceB).statusCode())
                    .isEqualTo(404);

            // 本设备删除后列表清空
            assertThat(call("DELETE", "/api/conversations/" + conversationId, null, deviceA).statusCode())
                    .isEqualTo(200);
            JsonNode list = Json.parse(call("GET", "/api/conversations", null, deviceA).body());
            assertThat(list.path("conversations").size()).isZero();
        }
    }

    @Test
    void pageImportsLegacyConversations() throws Exception {
        HttpResponse<String> firstList = call("GET", "/api/conversations", null, null);
        String device = deviceCookie(firstList);
        String body = Json.stringify(Map.of("conversations", List.of(Map.of(
                "title", "旧会话",
                "messages", List.of(
                        Map.of("role", "user", "content", "旧消息", "images", List.of()),
                        Map.of("role", "assistant", "content", "旧回复", "images", List.of()))))));
        HttpResponse<String> imported = call("POST", "/api/conversations/import", body, device);
        assertThat(imported.statusCode()).isEqualTo(200);
        assertThat(Json.parse(imported.body()).path("imported").asInt()).isEqualTo(1);

        JsonNode list = Json.parse(call("GET", "/api/conversations", null, device).body());
        assertThat(list.path("conversations").size()).isEqualTo(1);
        assertThat(list.path("conversations").get(0).path("title").asText()).isEqualTo("旧会话");
    }

    /** 长期记忆：设备画像随 system prompt 注入。 */
    @Test
    void pageInjectsLongTermMemory() throws Exception {
        try (MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((request, out) -> {
                MockUpstream.writeSseHead(out);
                MockUpstream.writeSseData(out, MockUpstream.contentChunk("记住啦"));
                out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
            });
            String cookie = login();
            String providerId = createProvider(cookie, "豆奶-Pro", upstream.base() + "/v1", true);
            setDefaultProvider(cookie, providerId);

            // 先关记忆发一条拿到设备 Cookie（避免首轮触发异步提取）
            HttpResponse<InputStream> first = pageStream(pageBody("你好"));
            String device = deviceCookie(first);
            new SseCollector(first.body()).join();
            String deviceId = device.substring(device.indexOf('=') + 1);

            settings.setMemoryEnabled(true);
            jdbc.update("INSERT INTO device_memory (device_id, profile, updated_at) VALUES (?, ?, ?)"
                    + " ON CONFLICT (device_id) DO UPDATE SET profile = excluded.profile",
                    deviceId, "用户叫小明，喜欢咖啡", System.currentTimeMillis());

            HttpResponse<InputStream> second = pageStream(pageBody("我叫什么"), device);
            new SseCollector(second.body()).join();

            // 异步记忆提取可能也在请求列表里，按对话内容定位本轮请求
            JsonNode target = null;
            for (MockUpstream.Req req : upstream.requests()) {
                if (req.body().contains("我叫什么")) target = Json.parse(req.body());
            }
            assertThat(target).isNotNull();
            String system = target.path("messages").get(0).path("content").asText();
            assertThat(system).contains("【长期记忆】").contains("小明");
        }
    }

    /** 长期记忆：回复成功后异步提取画像落库。 */
    @Test
    void pageUpdatesLongTermMemoryAsynchronously() throws Exception {
        try (MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((request, out) -> {
                JsonNode body = Json.parse(request.body());
                String system = body.path("messages").get(0).path("content").asText("");
                if (system.contains("记忆整理器")) {
                    MockUpstream.writeJson(out, 200, "{\"choices\":[{\"index\":0,"
                            + "\"message\":{\"role\":\"assistant\",\"content\":\"用户喜欢咖啡\"}}]}");
                    return;
                }
                MockUpstream.writeSseHead(out);
                MockUpstream.writeSseData(out, MockUpstream.contentChunk("收到"));
                out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
            });
            String cookie = login();
            String providerId = createProvider(cookie, "豆奶-Pro", upstream.base() + "/v1", true);
            setDefaultProvider(cookie, providerId);
            settings.setMemoryEnabled(true);

            HttpResponse<InputStream> first = pageStream(pageBody("我喜欢咖啡"));
            String device = deviceCookie(first);
            new SseCollector(first.body()).join();
            String deviceId = device.substring(device.indexOf('=') + 1);

            waitUntil(() -> {
                List<Map<String, Object>> rows = jdbc.queryForList(
                        "SELECT profile FROM device_memory WHERE device_id = ?", deviceId);
                return !rows.isEmpty() && String.valueOf(rows.get(0).get("profile")).contains("咖啡");
            }, 5000);
        }
    }

    @Test
    void pagePassesReasoningContentThrough() throws Exception {
        try (MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((request, out) -> {
                MockUpstream.writeSseHead(out);
                MockUpstream.writeSseData(out, "{\"choices\":[{\"index\":0,\"delta\":{\"reasoning_content\":\"先想一想\"}}]}");
                MockUpstream.writeSseData(out, MockUpstream.contentChunk("答案"));
                out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
            });
            String cookie = login();
            String providerId = createProvider(cookie, "豆奶-Pro", upstream.base() + "/v1", true);
            setDefaultProvider(cookie, providerId);

            SseCollector collector = new SseCollector(pageStream(pageBody("难题")).body());
            collector.join();

            assertThat(collector.text()).contains("thinking_delta").contains("先想一想").contains("答案");
        }
    }

    @Test
    void pageShowsClearErrorWhenNoProvider() throws Exception {
        HttpResponse<InputStream> response = pageStream(pageBody("你好"));
        assertThat(response.statusCode()).isEqualTo(503);
        String body = new String(response.body().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(body).contains("尚未配置模型厂商");
    }

    @Test
    void pageRateLimitReturns429() throws Exception {
        try (MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((request, out) -> {
                MockUpstream.writeSseHead(out);
                MockUpstream.writeSseData(out, MockUpstream.contentChunk("ok"));
                out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
            });
            String cookie = login();
            String providerId = createProvider(cookie, "豆奶-Pro", upstream.base() + "/v1", true);
            setDefaultProvider(cookie, providerId);
            settings.setPageRateLimit(2);

            new SseCollector(pageStream(pageBody("一")).body()).join();
            new SseCollector(pageStream(pageBody("二")).body()).join();
            HttpResponse<InputStream> limited = pageStream(pageBody("三"));
            assertThat(limited.statusCode()).isEqualTo(429);
            assertThat(new String(limited.body().readAllBytes(), StandardCharsets.UTF_8))
                    .contains("发送太频繁");
        }
    }

    // ---------------------------------------------------------------- /v1 网关

    @Test
    void gatewayRoutesByAliasAndFallsBackToDefault() throws Exception {
        try (MockUpstream a = new MockUpstream(); MockUpstream b = new MockUpstream()) {
            a.setHandler((request, out) -> MockUpstream.writeJson(out, 200, Json.stringify(Map.of(
                    "choices", List.of(Map.of("index", 0,
                            "message", Map.of("role", "assistant", "content", "来自A")))))));
            b.setHandler((request, out) -> MockUpstream.writeJson(out, 200, Json.stringify(Map.of(
                    "choices", List.of(Map.of("index", 0,
                            "message", Map.of("role", "assistant", "content", "来自B")))))));
            String cookie = login();
            String aId = createProvider(cookie, "豆奶-A", a.base() + "/v1", true);
            createProvider(cookie, "豆奶-B", b.base() + "/v1", true);
            setDefaultProvider(cookie, aId);

            HttpResponse<String> byAlias = call("POST", "/v1/chat/completions",
                    gatewayBody("豆奶-B", "点名 B", false), null,
                    "authorization", "Bearer " + CALLER_KEY);
            assertThat(byAlias.statusCode()).isEqualTo(200);
            JsonNode bodyB = Json.parse(byAlias.body());
            assertThat(bodyB.path("choices").get(0).path("message").path("content").asText()).isEqualTo("来自B");
            assertThat(bodyB.path("model").asText()).isEqualTo("豆奶-B");

            HttpResponse<String> unknown = call("POST", "/v1/chat/completions",
                    gatewayBody("不存在的模型", "回落到默认", false), null,
                    "authorization", "Bearer " + CALLER_KEY);
            assertThat(unknown.statusCode()).isEqualTo(200);
            assertThat(Json.parse(unknown.body()).path("choices").get(0).path("message").path("content").asText())
                    .isEqualTo("来自A");

            assertThat(a.requests()).hasSize(1);
            assertThat(b.requests()).hasSize(1);
        }
    }

    @Test
    void gatewayRequiresCallerKey() throws Exception {
        assertThat(call("POST", "/v1/chat/completions", gatewayBody("m", "hi", false), null).statusCode())
                .isEqualTo(401);
        assertThat(call("GET", "/v1/models", null, null).statusCode()).isEqualTo(401);
    }

    @Test
    void gatewayNoProviderReturns503() throws Exception {
        HttpResponse<String> response = call("POST", "/v1/chat/completions",
                gatewayBody("m", "hi", false), null, "authorization", "Bearer " + CALLER_KEY);
        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(Json.parse(response.body()).path("error").path("code").asText()).isEqualTo("no_provider");
    }

    @Test
    void gatewayStreamIsRealtimeWithPing() throws Exception {
        try (MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((request, out) -> {
                MockUpstream.writeSseHead(out);
                MockUpstream.writeSseData(out, MockUpstream.contentChunk("第一段"));
                try {
                    Thread.sleep(250);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                MockUpstream.writeSseData(out, MockUpstream.contentChunk("，第二段"));
                out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
            });
            String cookie = login();
            String providerId = createProvider(cookie, "豆奶-Pro", upstream.base() + "/v1", true);
            setDefaultProvider(cookie, providerId);

            HttpResponse<InputStream> response = http.sendAsync(
                    callerRequest("/v1/chat/completions", gatewayBody("豆奶-Pro", "流式", true), "ChatBox/2.5.0").build(),
                    HttpResponse.BodyHandlers.ofInputStream()).get(10, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(response.statusCode()).isEqualTo(200);
            SseCollector collector = new SseCollector(response.body());
            waitUntil(() -> collector.text().contains("第一段"), 5000);
            assertThat(collector.text()).doesNotContain("第二段");
            // sse-ping-ms=80：两段之间的空档应有心跳
            waitUntil(() -> collector.text().contains(": ping"), 5000);
            collector.join();

            String text = collector.text();
            assertThat(text).contains("第二段").contains("\"finish_reason\":\"stop\"");
            assertThat(text.trim()).endsWith("data: [DONE]");
            assertThat(Json.parse(upstream.requests().get(0).body()).path("stream").asBoolean()).isTrue();
        }
    }

    // ---------------------------------------------------------------- Anthropic

    @Test
    void anthropicCountTokensAndNonStream() throws Exception {
        HttpResponse<String> count = call("POST", "/v1/messages/count_tokens",
                Json.stringify(Map.of(
                        "model", "m",
                        "system", "你是助手",
                        "messages", List.of(Map.of("role", "user", "content", "你好世界")))), null,
                "x-api-key", CALLER_KEY);
        assertThat(count.statusCode()).isEqualTo(200);
        assertThat(Json.parse(count.body()).path("input_tokens").asInt()).isGreaterThanOrEqualTo(8);

        try (MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((request, out) -> MockUpstream.writeJson(out, 200, Json.stringify(Map.of(
                    "choices", List.of(Map.of("index", 0,
                            "message", Map.of("role", "assistant", "content", "Anthropic 回复")))))));
            String cookie = login();
            String providerId = createProvider(cookie, "豆奶-Pro", upstream.base() + "/v1", true);
            setDefaultProvider(cookie, providerId);

            HttpResponse<String> response = call("POST", "/v1/messages",
                    Json.stringify(Map.of(
                            "model", "claude-test",
                            "max_tokens", 100,
                            "system", "系统提示",
                            "messages", List.of(Map.of("role", "user", "content", "hi")))), null,
                    "x-api-key", CALLER_KEY);
            assertThat(response.statusCode()).isEqualTo(200);
            JsonNode body = Json.parse(response.body());
            assertThat(body.path("type").asText()).isEqualTo("message");
            assertThat(body.path("content").get(0).path("text").asText()).isEqualTo("Anthropic 回复");
            assertThat(body.path("stop_reason").asText()).isEqualTo("end_turn");
        }
    }

    // ---------------------------------------------------------------- 管理端

    @Test
    void usageRecordsUpstreamTokensAndAggregates() throws Exception {
        try (MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((request, out) -> MockUpstream.writeJson(out, 200, Json.stringify(Map.of(
                    "choices", List.of(Map.of("index", 0,
                            "message", Map.of("role", "assistant", "content", "AI 回复内容"))),
                    "usage", Map.of(
                            "prompt_tokens", 1000,
                            "completion_tokens", 200,
                            "prompt_tokens_details", Map.of("cached_tokens", 400))))));
            String cookie = login();
            String providerId = createProvider(cookie, "豆奶-Pro", upstream.base() + "/v1", true);
            setDefaultProvider(cookie, providerId);
            assertThat(call("POST", "/admin/api/model-prices", Json.stringify(Map.of(
                    "model", "upstream-model",
                    "inputPerM", "1",
                    "outputPerM", "2",
                    "cacheReadPerM", "0.1")), cookie).statusCode()).isEqualTo(200);

            long windowStart = System.currentTimeMillis();
            HttpResponse<String> response = call("POST", "/v1/chat/completions",
                    gatewayBody("豆奶-Pro", "算用量", false), null, "authorization", "Bearer " + CALLER_KEY);
            assertThat(response.statusCode()).isEqualTo(200);

            Map<String, Object> row = jdbc.queryForMap(
                    "SELECT status, model, input_tokens, output_tokens, cache_read_tokens, token_source"
                            + " FROM jobs ORDER BY created_at DESC LIMIT 1");
            assertThat(row.get("status")).isEqualTo("completed");
            assertThat(row.get("model")).isEqualTo("upstream-model");
            assertThat(((Number) row.get("input_tokens")).longValue()).isEqualTo(1000);
            assertThat(((Number) row.get("output_tokens")).longValue()).isEqualTo(200);
            assertThat(((Number) row.get("cache_read_tokens")).longValue()).isEqualTo(400);
            assertThat(row.get("token_source")).isEqualTo("upstream");

            JsonNode usage = Json.parse(call("GET", "/admin/api/usage?from=" + windowStart, null, cookie).body());
            assertThat(usage.path("totals").path("inputTokens").asLong()).isEqualTo(1000);
            assertThat(usage.path("totals").path("outputTokens").asLong()).isEqualTo(200);
            assertThat(usage.path("totals").path("cacheHitRate").asDouble())
                    .isCloseTo(0.4, org.assertj.core.data.Offset.offset(1e-9));
            assertThat(usage.path("totals").path("costs").path("CNY").decimalValue())
                    .isEqualByComparingTo("0.001040");
        }
    }

    @Test
    void requestMonitorListsCompletedRequests() throws Exception {
        try (MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((request, out) -> MockUpstream.writeJson(out, 200, Json.stringify(Map.of(
                    "choices", List.of(Map.of("index", 0,
                            "message", Map.of("role", "assistant", "content", "监控回复")))))));
            String cookie = login();
            String providerId = createProvider(cookie, "豆奶-Pro", upstream.base() + "/v1", true);
            setDefaultProvider(cookie, providerId);

            String marker = "IT-MON-9f3a";
            assertThat(call("POST", "/v1/chat/completions",
                    gatewayBody("豆奶-Pro", "请处理 " + marker, false), null,
                    "authorization", "Bearer " + CALLER_KEY).statusCode()).isEqualTo(200);

            JsonNode page = Json.parse(call("GET",
                    "/admin/api/requests?status=completed&q=" + marker, null, cookie).body());
            assertThat(page.path("total").asInt()).isEqualTo(1);
            JsonNode item = page.path("requests").get(0);
            assertThat(item.path("requestPreview").asText()).contains(marker);
            assertThat(item.path("providerName").asText()).isEqualTo("豆奶-Pro");
            assertThat(item.path("sourceIp").asText()).isNotEmpty();
        }
    }

    @Test
    void blacklistRejectsThread() throws Exception {
        try (MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((request, out) -> MockUpstream.writeJson(out, 200, Json.stringify(Map.of(
                    "choices", List.of(Map.of("index", 0,
                            "message", Map.of("role", "assistant", "content", "ok")))))));
            String cookie = login();
            String providerId = createProvider(cookie, "豆奶-Pro", upstream.base() + "/v1", true);
            setDefaultProvider(cookie, providerId);

            String body = gatewayBody("豆奶-Pro", "会拉黑", false);
            assertThat(call("POST", "/v1/chat/completions", body, null,
                    "authorization", "Bearer " + CALLER_KEY, "user-agent", "ChatBox/1.0").statusCode())
                    .isEqualTo(200);
            String threadId = jdbc.queryForObject(
                    "SELECT thread_id FROM jobs ORDER BY created_at DESC LIMIT 1", String.class);
            assertThat(call("POST", "/admin/api/threads/" + threadId + "/blacklist",
                    Json.stringify(Map.of("blacklisted", true)), cookie).statusCode()).isEqualTo(200);

            HttpResponse<String> rejected = call("POST", "/v1/chat/completions", body, null,
                    "authorization", "Bearer " + CALLER_KEY, "user-agent", "ChatBox/1.0");
            assertThat(rejected.statusCode()).isEqualTo(403);
            assertThat(Json.parse(rejected.body()).path("error").path("code").asText())
                    .isEqualTo("thread_blacklisted");
        }
    }

    @Test
    void modelsEndpointListsProviderAliases() throws Exception {
        try (MockUpstream upstream = new MockUpstream()) {
            String cookie = login();
            createProvider(cookie, "豆奶-A", upstream.base() + "/v1", true);
            createProvider(cookie, "豆奶-B", upstream.base() + "/v1", false);

            JsonNode body = Json.parse(call("GET", "/v1/models", null, null,
                    "authorization", "Bearer " + CALLER_KEY).body());
            List<String> ids = new java.util.ArrayList<>();
            for (JsonNode item : body.path("data")) ids.add(item.path("id").asText());
            // 网关按别名路由，不区分 page_visible
            assertThat(ids).containsExactlyInAnyOrder("豆奶-A", "豆奶-B");
        }
    }

    @Test
    void providerTestEndpointCallsUpstream() throws Exception {
        try (MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((request, out) -> MockUpstream.writeJson(out, 200, Json.stringify(Map.of(
                    "choices", List.of(Map.of("index", 0,
                            "message", Map.of("role", "assistant", "content", "OK")))))));
            String cookie = login();
            String providerId = createProvider(cookie, "豆奶-Pro", upstream.base() + "/v1", true);

            HttpResponse<String> response = call("POST", "/admin/api/providers/" + providerId + "/test",
                    "{}", cookie);
            assertThat(response.statusCode()).isEqualTo(200);
            JsonNode body = Json.parse(response.body());
            assertThat(body.path("ok").asBoolean()).isTrue();
            assertThat(body.path("preview").asText()).isEqualTo("OK");
            assertThat(upstream.requests()).hasSize(1);
            assertThat(Json.parse(upstream.requests().get(0).body()).path("messages").get(0).path("content").asText())
                    .isEqualTo("只回复 OK");
        }
    }

    @Test
    void adminAuthAndSettings() throws Exception {
        assertThat(call("GET", "/admin/api/threads", null, null).statusCode()).isEqualTo(401);
        String cookie = login();
        assertThat(call("GET", "/admin/api/me", null, cookie).statusCode()).isEqualTo(200);
        JsonNode settingsBody = Json.parse(call("GET", "/admin/api/settings", null, cookie).body());
        assertThat(settingsBody.path("callerKey").asText()).isEqualTo(CALLER_KEY);
        assertThat(settingsBody.has("defaultProviderId")).isTrue();
        assertThat(settingsBody.has("pageRateLimit")).isTrue();
    }

    @Test
    void corsIsOnlyEnabledForGatewayAndAdminApis() throws Exception {
        HttpResponse<String> preflight = call("OPTIONS", "/v1/chat/completions", null, null,
                "origin", "http://example.com",
                "access-control-request-method", "POST",
                "access-control-request-headers", "authorization,content-type");
        assertThat(preflight.statusCode()).isLessThan(300);
        assertThat(preflight.headers().firstValue("access-control-allow-origin").orElse("")).isEqualTo("*");

        HttpResponse<String> dounaiPreflight = call("OPTIONS", "/api/chat", null, null,
                "origin", "http://example.com",
                "access-control-request-method", "POST");
        assertThat(dounaiPreflight.headers().firstValue("access-control-allow-origin")).isEmpty();
    }

    @Test
    void compatEndpoints() throws Exception {
        for (String path : List.of("/healthz", "/api/hello", "/v1/api/hello")) {
            assertThat(call("GET", path, null, null).statusCode()).isEqualTo(200);
        }
        assertThat(call("POST", "/api/event_logging/batch", "{}", null).statusCode()).isEqualTo(200);
        assertThat(call("PUT", "/api/event_logging", "{}", null).statusCode()).isEqualTo(200);
    }

    @Test
    void anthropicProtocolWiringWorksForPageAndGateways() throws Exception {
        try (MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((request, out) -> {
                MockUpstream.writeSseHead(out);
                out.write(("event: message_start\n"
                        + "data: {\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":1}}}\n\n"
                        + "event: content_block_start\n"
                        + "data: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"text\",\"text\":\"\"}}\n\n"
                        + "event: content_block_delta\n"
                        + "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"ok\"}}\n\n"
                        + "event: message_stop\n"
                        + "data: {\"type\":\"message_stop\"}\n\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
            });
            String cookie = login();
            String providerId = createProvider(cookie, "豆奶-Pro",
                    upstream.base() + "/anthropic", true);
            setDefaultProvider(cookie, providerId);
            settings.setProviderProtocol("anthropic");

            SseCollector page = new SseCollector(pageStream(pageBody("hi")).body());
            page.join();
            assertThat(page.text()).contains("event: message_start").contains("\"text\":\"ok\"");

            HttpResponse<String> openai = call("POST", "/v1/chat/completions",
                    gatewayBody("豆奶-Pro", "hi", true), null,
                    "authorization", "Bearer " + CALLER_KEY);
            assertThat(openai.statusCode()).isEqualTo(200);
            assertThat(openai.body()).contains("\"content\":\"ok\"");

            HttpResponse<String> anthropic = call("POST", "/v1/messages",
                    Json.stringify(Map.of("model", "豆奶-Pro", "max_tokens", 100, "stream", true,
                            "messages", List.of(Map.of("role", "user", "content", "hi")))), null,
                    "authorization", "Bearer " + CALLER_KEY);
            assertThat(anthropic.statusCode()).isEqualTo(200);
            assertThat(anthropic.body()).contains("event: message_start").contains("\"text\":\"ok\"");

            assertThat(upstream.requests()).hasSize(3);
            for (MockUpstream.Req request : upstream.requests()) {
                assertThat(request.path()).isEqualTo("/anthropic/v1/messages");
            }
        }
    }

    @Test
    void gatewayImagePreviewIsLinkedToJob() throws Exception {
        try (MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((request, out) -> MockUpstream.writeJson(out, 200,
                    "{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}"));
            String cookie = login();
            String providerId = createProvider(cookie, "豆奶-Pro", upstream.base() + "/v1", true);
            setDefaultProvider(cookie, providerId);

            Map<String, Object> message = Map.of(
                    "role", "user",
                    "content", List.of(
                            Map.of("type", "text", "text", "看图"),
                            Map.of("type", "image_url", "image_url",
                                    Map.of("url", "data:image/png;base64,iVBORw0KGgo="))));
            HttpResponse<String> response = call("POST", "/v1/chat/completions",
                    Json.stringify(Map.of("model", "豆奶-Pro", "messages", List.of(message))), null,
                    "authorization", "Bearer " + CALLER_KEY);
            assertThat(response.statusCode()).isEqualTo(200);

            String threadId = jdbc.queryForObject(
                    "SELECT id FROM threads ORDER BY created_at DESC LIMIT 1", String.class);
            HttpResponse<String> detail = call("GET", "/admin/api/threads/" + threadId, null, cookie);
            JsonNode json = Json.parse(detail.body());
            assertThat(json.path("thread").path("origin").asText()).isEqualTo("gateway");
            boolean hasImage = false;
            for (JsonNode item : json.path("messages")) {
                if ("user".equals(item.path("role").asText()) && item.path("images").size() > 0) {
                    hasImage = true;
                }
            }
            assertThat(hasImage).isTrue();
        }
    }

    @Test
    void pageConfigUsesDisplayName() throws Exception {
        String cookie = login();
        createProvider(cookie, "alias-a", "豆奶-Pro", "http://127.0.0.1:1/v1", true);

        HttpResponse<String> response = call("GET", "/api/config", null, null);
        assertThat(response.statusCode()).isEqualTo(200);
        var models = Json.parse(response.body()).path("models");
        assertThat(models.get(0).path("alias").asText()).isEqualTo("alias-a");
        assertThat(models.get(0).path("label").asText()).isEqualTo("豆奶-Pro");
    }

    @Test
    void pageThreadDetailIncludesRequestsOriginAndImages() throws Exception {
        try (MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((request, out) -> {
                MockUpstream.writeSseHead(out);
                MockUpstream.writeSseData(out, MockUpstream.contentChunk("收到"));
                out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
            });
            String cookie = login();
            String providerId = createProvider(cookie, "豆奶-Pro", upstream.base() + "/v1", true);
            setDefaultProvider(cookie, providerId);

            HttpResponse<InputStream> response = pageStream(Json.stringify(Map.of(
                    "content", "看图",
                    "images", List.of("data:image/png;base64,iVBORw0KGgo="))));
            new SseCollector(response.body()).join();

            String threadId = jdbc.queryForObject(
                    "SELECT id FROM threads ORDER BY created_at DESC LIMIT 1", String.class);
            HttpResponse<String> detail = call("GET", "/admin/api/threads/" + threadId, null, cookie);
            assertThat(detail.statusCode()).isEqualTo(200);
            JsonNode json = Json.parse(detail.body());
            assertThat(json.path("thread").path("origin").asText()).isEqualTo("page");
            assertThat(json.path("requests").size()).isEqualTo(1);
            assertThat(json.path("requests").get(0).path("status").asText()).isEqualTo("completed");
            boolean hasImage = false;
            for (JsonNode message : json.path("messages")) {
                if ("user".equals(message.path("role").asText())
                        && message.path("images").size() > 0) {
                    hasImage = true;
                }
            }
            assertThat(hasImage).isTrue();
        }
    }

    @Test
    void recordsUpstreamFailureReason() throws Exception {
        try (MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((request, out) -> MockUpstream.writeJson(out, 500,
                    "{\"error\":{\"message\":\"bad upstream\"}}"));
            String cookie = login();
            String providerId = createProvider(cookie, "豆奶-Pro", upstream.base() + "/v1", true);
            setDefaultProvider(cookie, providerId);

            HttpResponse<InputStream> response = pageStream(pageBody("hi"));
            SseCollector collector = new SseCollector(response.body());
            collector.join();
            assertThat(collector.text()).contains("event: error");

            String forwardError = jdbc.queryForObject(
                    "SELECT forward_error FROM jobs ORDER BY created_at DESC LIMIT 1", String.class);
            assertThat(forwardError).contains("bad upstream");
        }
    }
}
