package io.github.cn3shy.dounai.web;

import java.io.IOException;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.JsonNode;

import io.github.cn3shy.dounai.config.DounaiProperties;
import io.github.cn3shy.dounai.auth.ShyIdLoginService;
import io.github.cn3shy.dounai.core.HttpUtil;
import io.github.cn3shy.dounai.core.Json;
import io.github.cn3shy.dounai.core.ModelPriceStore;
import io.github.cn3shy.dounai.core.ProviderClient;
import io.github.cn3shy.dounai.core.ProviderStore;
import io.github.cn3shy.dounai.core.ProviderStore.Provider;
import io.github.cn3shy.dounai.core.ProviderStore.ProviderPatch;
import io.github.cn3shy.dounai.core.ProviderStore.ProviderValidationException;
import io.github.cn3shy.dounai.core.SettingsService;
import io.github.cn3shy.dounai.core.ThreadStore;
import io.github.cn3shy.dounai.protocol.OpenAiProtocol;
import io.github.cn3shy.dounai.protocol.ProtocolTypes;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** 操作台 API：会话管理、请求监控、厂商配置、设置、模型单价、用量统计。 */
@RestController
public class AdminController {
    private record RequestRow(String id, String threadId, String threadTitle, String protocol, String mode,
                              String status, String model, long createdAt, Long repliedAt, String via,
                              String providerName, String sourceIp, String sourceUa, String sourceClient,
                              String requestPreview, String replyPreview, String forwardError) {
    }

    private final JdbcTemplate jdbc;
    private final SettingsService settings;
    private final ThreadStore threads;
    private final ProviderStore providers;
    private final ProviderClient providerClient;
    private final SessionStore sessions;
    private final ShyIdLoginService loginService;
    private final ModelPriceStore modelPrices;
    private final DounaiProperties properties;

    public AdminController(JdbcTemplate jdbc, SettingsService settings, ThreadStore threads,
                           ProviderStore providers, ProviderClient providerClient,
                           SessionStore sessions, ShyIdLoginService loginService,
                           ModelPriceStore modelPrices,
                           DounaiProperties properties) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.threads = threads;
        this.providers = providers;
        this.providerClient = providerClient;
        this.sessions = sessions;
        this.loginService = loginService;
        this.modelPrices = modelPrices;
        this.properties = properties;
    }

    // ---- 登录 ----

    @PostMapping("/admin/api/login")
    public ResponseEntity<?> login(@RequestBody(required = false) byte[] rawBody,
                                   HttpServletRequest request, HttpServletResponse response) {
        String ip = HttpUtil.clientIp(request);
        if (sessions.isLocked(ip)) return ResponseEntity.status(429).body(Map.of("error", "too_many_attempts"));

        JsonNode body = Json.tryParse(Json.utf8(rawBody));
        String password = body != null && body.path("password").isTextual() ? body.path("password").asText() : "";
        if (!settings.verifyAdminPassword(password)) {
            sessions.registerFailure(ip);
            return ResponseEntity.status(401).body(Map.of("error", "invalid_password"));
        }
        sessions.resetFailures(ip);
        String token = sessions.create();
        String sameSite = properties.cookieSameSiteOrLax();
        var cookie = org.springframework.http.ResponseCookie.from(SessionStore.SESSION_COOKIE, token)
                .path("/")
                .httpOnly(true)
                .sameSite(sameSite)
                .maxAge(java.time.Duration.ofDays(7))
                .secure(HttpUtil.isHttps(request) || "None".equals(sameSite))
                .build();
        response.addHeader(org.springframework.http.HttpHeaders.SET_COOKIE, cookie.toString());
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @PostMapping("/admin/api/logout")
    public ResponseEntity<?> logout(HttpServletRequest request, HttpServletResponse response) {
        sessions.destroy(AdminAuthInterceptor.sessionToken(request));
        loginService.destroy(AdminAuthInterceptor.shyIdSessionToken(request));
        String sameSite = properties.cookieSameSiteOrLax();
        var cookie = org.springframework.http.ResponseCookie.from(SessionStore.SESSION_COOKIE, "")
                .path("/")
                .httpOnly(true)
                .sameSite(sameSite)
                .maxAge(0)
                .secure(HttpUtil.isHttps(request) || "None".equals(sameSite))
                .build();
        response.addHeader(org.springframework.http.HttpHeaders.SET_COOKIE, cookie.toString());
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @GetMapping("/admin/api/me")
    public ResponseEntity<?> me() {
        return ResponseEntity.ok(Map.of("ok", true));
    }

    // ---- 会话列表 / 详情 ----

    @GetMapping("/admin/api/threads")
    public ResponseEntity<?> listThreads() {
        record Row(String id, String title, String protocol, String model,
                   long createdAt, long updatedAt, String sourceIp, String sourceUa,
                   String sourceClient, String lastContent, boolean blacklisted, String origin) {
        }
        List<Row> rows = jdbc.query("""
                SELECT t.id, t.title, t.protocol, t.model, t.created_at, t.updated_at,
                       t.source_ip, t.source_ua, t.source_client,
                       (SELECT content FROM messages m WHERE m.thread_id = t.id
                        ORDER BY m.created_at DESC, m.seq DESC LIMIT 1) AS last_content,
                       t.blacklisted, t.origin
                FROM threads t
                ORDER BY t.updated_at DESC
                LIMIT 200
                """, (rs, i) -> new Row(
                rs.getString("id"), rs.getString("title"), rs.getString("protocol"), rs.getString("model"),
                rs.getLong("created_at"), rs.getLong("updated_at"), rs.getString("source_ip"),
                rs.getString("source_ua"), rs.getString("source_client"),
                rs.getString("last_content"), rs.getInt("blacklisted") != 0, rs.getString("origin")));

        List<Map<String, Object>> list = new ArrayList<>();
        for (Row row : rows) {
            Map<String, Object> item = Json.obj();
            item.put("id", row.id());
            item.put("title", row.title());
            item.put("protocol", row.protocol());
            item.put("model", row.model());
            item.put("sourceClient", row.sourceClient());
            item.put("sourceIp", row.sourceIp());
            item.put("sourceUa", row.sourceUa());
            item.put("createdAt", row.createdAt());
            item.put("updatedAt", row.updatedAt());
            item.put("lastMessage", row.lastContent() == null ? "" : row.lastContent());
            item.put("blacklisted", row.blacklisted());
            item.put("origin", row.origin());
            list.add(item);
        }
        return ResponseEntity.ok(Map.of("threads", list));
    }

    @GetMapping("/admin/api/threads/{id}")
    public ResponseEntity<?> threadDetail(@PathVariable String id) {
        ThreadStore.ThreadRecord thread = threads.getThread(id);
        if (thread == null) return ResponseEntity.status(404).body(Map.of("error", "not_found"));

        // 图片预览：用户消息关联的 job.request_json 里最后一条 user 消息的 data URI 图片
        Map<String, List<String>> imagesByJob = new java.util.HashMap<>();
        record Brief(String id, String requestJson) {
        }
        for (Brief job : jdbc.query("SELECT id, request_json FROM jobs WHERE thread_id = ?",
                (rs, i) -> new Brief(rs.getString("id"), rs.getString("request_json")), id)) {
            List<String> images = imagesOf(Json.tryParse(job.requestJson()));
            if (!images.isEmpty()) imagesByJob.put(job.id(), images);
        }

        List<Map<String, Object>> messages = new ArrayList<>();
        for (ThreadStore.MessageRecord message : threads.listMessages(id)) {
            Map<String, Object> item = Json.obj();
            item.put("id", message.id());
            item.put("role", message.role());
            item.put("content", message.content());
            item.put("source", message.source());
            item.put("jobId", message.jobId());
            item.put("createdAt", message.createdAt());
            item.put("delivered", true);
            item.put("via", "");
            item.put("images", "user".equals(message.role()) && message.jobId() != null
                    ? imagesByJob.getOrDefault(message.jobId(), List.of()) : List.of());
            messages.add(item);
        }

        String origin = jdbc.queryForObject("SELECT origin FROM threads WHERE id = ?", String.class, id);

        Map<String, Object> threadMap = Json.obj();
        threadMap.put("id", thread.id());
        threadMap.put("origin", origin == null ? "gateway" : origin);
        threadMap.put("title", thread.title());
        threadMap.put("protocol", thread.protocol());
        threadMap.put("model", thread.model());
        threadMap.put("sourceClient", thread.sourceClient());
        threadMap.put("sourceIp", thread.sourceIp());
        threadMap.put("sourceUa", thread.sourceUa());
        threadMap.put("createdAt", thread.createdAt());
        threadMap.put("updatedAt", thread.updatedAt());
        threadMap.put("blacklisted", thread.blacklisted());

        List<Map<String, Object>> requests = new ArrayList<>();
        jdbc.query("""
                SELECT j.id, j.status, j.model, j.via, j.created_at,
                       j.input_tokens, j.output_tokens, j.cache_read_tokens,
                       j.forward_error, j.request_json, p.name AS provider_name
                FROM jobs j LEFT JOIN providers p ON p.id = j.provider_id
                WHERE j.thread_id = ?
                ORDER BY j.created_at DESC
                LIMIT 100
                """, (rs, i) -> {
            Map<String, Object> item = Json.obj();
            item.put("id", rs.getString("id"));
            item.put("status", rs.getString("status"));
            item.put("model", rs.getString("model") == null ? "" : rs.getString("model"));
            item.put("via", rs.getString("via") == null ? "" : rs.getString("via"));
            item.put("providerName", rs.getString("provider_name") == null ? "" : rs.getString("provider_name"));
            item.put("createdAt", rs.getLong("created_at"));
            item.put("inputTokens", nullableLong(rs, "input_tokens"));
            item.put("outputTokens", nullableLong(rs, "output_tokens"));
            item.put("cacheReadTokens", nullableLong(rs, "cache_read_tokens"));
            item.put("forwardError", rs.getString("forward_error"));
            item.put("requestPreview", preview(rs.getString("request_json"), 600));
            requests.add(item);
            return item;
        }, id);

        Map<String, Object> body = Json.obj();
        body.put("thread", threadMap);
        body.put("messages", messages);
        body.put("requests", requests);
        body.put("pendingJobs", List.of());
        return ResponseEntity.ok(body);
    }

    @DeleteMapping("/admin/api/threads/{id}")
    public ResponseEntity<?> deleteThread(@PathVariable String id) {
        if (threads.getThread(id) == null) return ResponseEntity.status(404).body(Map.of("error", "not_found"));
        threads.deleteThread(id);
        return ResponseEntity.ok(Map.of("ok", true, "failedJobs", 0));
    }

    /** 批量删除会话；单次最多 500 条，不存在或重复的 id 幂等忽略。 */
    @DeleteMapping("/admin/api/threads")
    public ResponseEntity<?> deleteThreads(@RequestBody(required = false) byte[] rawBody) {
        JsonNode body = Json.tryParse(Json.utf8(rawBody));
        JsonNode idsNode = body == null ? null : body.get("ids");
        if (idsNode == null || !idsNode.isArray() || idsNode.isEmpty()) {
            return ResponseEntity.status(400).body(Map.of("error", "empty_ids"));
        }
        if (idsNode.size() > 500) {
            return ResponseEntity.status(400).body(Map.of(
                    "error", "too_many_ids", "message", "单次最多删除 500 条会话"));
        }
        Set<String> ids = new java.util.LinkedHashSet<>();
        for (JsonNode node : idsNode) {
            if (node.isTextual() && !node.asText().isBlank()) ids.add(node.asText());
        }
        if (ids.isEmpty()) {
            return ResponseEntity.status(400).body(Map.of("error", "empty_ids"));
        }

        int deleted = 0;
        for (String id : ids) {
            if (threads.deleteThread(id)) deleted++;
        }
        return ResponseEntity.ok(Map.of("ok", true, "deleted", deleted, "failedJobs", 0));
    }

    /** 拉黑 / 解除拉黑：被拉黑的会话在网关与豆奶页入口直接被拒绝。 */
    @PostMapping("/admin/api/threads/{id}/blacklist")
    public ResponseEntity<?> blacklistThread(@PathVariable String id,
                                             @RequestBody(required = false) byte[] rawBody) {
        if (threads.getThread(id) == null) return ResponseEntity.status(404).body(Map.of("error", "not_found"));
        JsonNode body = Json.tryParse(Json.utf8(rawBody));
        boolean blacklisted = body != null && body.path("blacklisted").asBoolean(false);
        threads.setBlacklisted(id, blacklisted);
        return ResponseEntity.ok(Map.of("ok", true, "blacklisted", blacklisted));
    }

    // ---- 请求监控 ----

    @GetMapping("/admin/api/requests")
    public ResponseEntity<?> listRequests(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String protocol,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Long from,
            @RequestParam(required = false) Long to,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        int safeLimit = Math.max(1, Math.min(limit, 200));
        int safeOffset = Math.max(0, offset);

        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (status != null && !status.isBlank()) {
            where.append(" AND j.status = ?");
            args.add(status.trim());
        }
        if (protocol != null && !protocol.isBlank()) {
            where.append(" AND j.protocol = ?");
            args.add(protocol.trim());
        }
        if (q != null && !q.isBlank()) {
            where.append(" AND (j.request_json LIKE ? OR t.title LIKE ?)");
            String like = "%" + q.trim() + "%";
            args.add(like);
            args.add(like);
        }
        if (from != null && from > 0) {
            where.append(" AND j.created_at >= ?");
            args.add(from);
        }
        if (to != null && to > 0) {
            where.append(" AND j.created_at <= ?");
            args.add(to);
        }

        String fromClause = " FROM jobs j LEFT JOIN threads t ON t.id = j.thread_id"
                + " LEFT JOIN providers p ON p.id = j.provider_id";
        Long total = jdbc.queryForObject("SELECT COUNT(*)" + fromClause + where, Long.class, args.toArray());

        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(safeLimit);
        pageArgs.add(safeOffset);
        List<RequestRow> rows = jdbc.query("""
                SELECT j.id, j.thread_id, j.protocol, j.mode, j.status, j.created_at, j.replied_at,
                       j.via, j.provider_id, j.request_json, j.reply_content, j.forward_error,
                       t.title, t.model, t.source_ip, t.source_ua, t.source_client,
                       p.name AS provider_name
                """ + fromClause + where + " ORDER BY j.created_at DESC LIMIT ? OFFSET ?",
                (rs, i) -> new RequestRow(
                        rs.getString("id"), rs.getString("thread_id"), rs.getString("title"),
                        rs.getString("protocol"), rs.getString("mode"), rs.getString("status"),
                        rs.getString("model"), rs.getLong("created_at"), nullableLong(rs, "replied_at"),
                        rs.getString("via"), rs.getString("provider_name"),
                        rs.getString("source_ip"), rs.getString("source_ua"), rs.getString("source_client"),
                        preview(rs.getString("request_json"), 600),
                        preview(rs.getString("reply_content"), 300),
                        rs.getString("forward_error")),
                pageArgs.toArray());

        List<Map<String, Object>> list = new ArrayList<>();
        for (RequestRow row : rows) {
            Map<String, Object> item = Json.obj();
            item.put("id", row.id());
            item.put("threadId", row.threadId());
            item.put("threadTitle", row.threadTitle() == null ? "" : row.threadTitle());
            item.put("protocol", row.protocol());
            item.put("mode", row.mode());
            item.put("status", row.status());
            item.put("model", row.model() == null ? "" : row.model());
            item.put("createdAt", row.createdAt());
            item.put("repliedAt", row.repliedAt());
            item.put("via", row.via() == null ? "" : row.via());
            item.put("providerName", row.providerName() == null ? "" : row.providerName());
            item.put("sourceIp", row.sourceIp() == null ? "" : row.sourceIp());
            item.put("sourceUa", row.sourceUa() == null ? "" : row.sourceUa());
            item.put("sourceClient", row.sourceClient() == null ? "" : row.sourceClient());
            item.put("requestPreview", row.requestPreview());
            item.put("replyPreview", row.replyPreview());
            item.put("forwardError", row.forwardError());
            list.add(item);
        }

        Map<String, Object> body = Json.obj();
        body.put("total", total == null ? 0 : total);
        body.put("limit", safeLimit);
        body.put("offset", safeOffset);
        body.put("requests", list);
        return ResponseEntity.ok(body);
    }

    @GetMapping("/admin/api/requests/{id}")
    public ResponseEntity<?> getRequest(@PathVariable String id) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT j.id, j.thread_id, j.protocol, j.mode, j.status, j.created_at, j.replied_at,
                       j.via, j.request_json, j.reply_content, j.forward_error, j.forward_error_at,
                       j.model AS billing_model, j.input_tokens, j.output_tokens,
                       j.cache_read_tokens, j.token_source,
                       t.title, t.model, t.source_ip, t.source_ua, t.source_client,
                       p.name AS provider_name
                FROM jobs j
                LEFT JOIN threads t ON t.id = j.thread_id
                LEFT JOIN providers p ON p.id = j.provider_id
                WHERE j.id = ?
                """, id);
        if (rows.isEmpty()) return ResponseEntity.status(404).body(Map.of("error", "not_found"));
        Map<String, Object> row = rows.get(0);
        Map<String, Object> body = Json.obj();
        body.put("id", row.get("id"));
        body.put("threadId", row.get("thread_id"));
        body.put("threadTitle", row.get("title") == null ? "" : row.get("title"));
        body.put("protocol", row.get("protocol"));
        body.put("mode", row.get("mode"));
        body.put("status", row.get("status"));
        body.put("model", row.get("model") == null ? "" : row.get("model"));
        body.put("billingModel", row.get("billing_model") == null ? "" : row.get("billing_model"));
        body.put("createdAt", row.get("created_at"));
        body.put("repliedAt", row.get("replied_at"));
        body.put("via", row.get("via") == null ? "" : row.get("via"));
        body.put("providerName", row.get("provider_name") == null ? "" : row.get("provider_name"));
        body.put("sourceIp", row.get("source_ip") == null ? "" : row.get("source_ip"));
        body.put("sourceUa", row.get("source_ua") == null ? "" : row.get("source_ua"));
        body.put("sourceClient", row.get("source_client") == null ? "" : row.get("source_client"));
        body.put("requestJson", row.get("request_json") == null ? "" : row.get("request_json"));
        body.put("replyContent", row.get("reply_content"));
        body.put("forwardError", row.get("forward_error"));
        body.put("forwardErrorAt", row.get("forward_error_at"));
        body.put("inputTokens", row.get("input_tokens"));
        body.put("outputTokens", row.get("output_tokens"));
        body.put("cacheReadTokens", row.get("cache_read_tokens"));
        body.put("tokenSource", row.get("token_source"));
        return ResponseEntity.ok(body);
    }

    private static String preview(String text, int max) {
        if (text == null) return "";
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    // ---- AI 厂商配置 ----

    @GetMapping("/admin/api/providers")
    public ResponseEntity<?> listProviders() {
        List<ProviderStore.PublicProvider> list = providers.listProviders().stream()
                .map(ProviderStore::toPublic).toList();
        return ResponseEntity.ok(Map.of("providers", list));
    }

    @PostMapping("/admin/api/providers")
    public ResponseEntity<?> createProvider(@RequestBody(required = false) byte[] rawBody) {
        JsonNode body = Json.tryParse(Json.utf8(rawBody));
        try {
            Provider provider = providers.createProvider(new ProviderStore.ProviderInput(
                    text(body, "name"), text(body, "baseUrl"), text(body, "apiKey"), text(body, "model"),
                    body == null || !body.has("pageVisible") ? null : body.path("pageVisible").asBoolean(true),
                    text(body, "displayName")));
            return ResponseEntity.ok(Map.of("provider", ProviderStore.toPublic(provider)));
        } catch (ProviderValidationException e) {
            return providerErrorReply(e);
        }
    }

    @PatchMapping("/admin/api/providers/{id}")
    public ResponseEntity<?> updateProvider(@PathVariable String id,
                                            @RequestBody(required = false) byte[] rawBody) {
        JsonNode body = Json.tryParse(Json.utf8(rawBody));
        if (body == null) body = Json.MAPPER.createObjectNode();
        String[] keys = {"name", "baseUrl", "apiKey", "model"};
        for (String key : keys) {
            JsonNode value = body.get(key);
            if (value != null && !value.isTextual()) {
                return ResponseEntity.status(400).body(Map.of("error", "invalid_" + key));
            }
        }
        ProviderPatch patch = new ProviderPatch(
                body.has("name") ? body.get("name").asText() : null,
                body.has("baseUrl") ? body.get("baseUrl").asText() : null,
                body.has("apiKey") ? body.get("apiKey").asText() : null,
                body.has("model") ? body.get("model").asText() : null,
                body.has("pageVisible") ? body.path("pageVisible").asBoolean() : null,
                body.has("displayName") ? body.get("displayName").asText() : null);
        try {
            Provider provider = providers.updateProvider(id, patch);
            if (provider == null) return ResponseEntity.status(404).body(Map.of("error", "not_found"));
            return ResponseEntity.ok(Map.of("provider", ProviderStore.toPublic(provider)));
        } catch (ProviderValidationException e) {
            return providerErrorReply(e);
        }
    }

    @DeleteMapping("/admin/api/providers/{id}")
    public ResponseEntity<?> deleteProvider(@PathVariable String id) {
        if (providers.getProvider(id) == null) return ResponseEntity.status(404).body(Map.of("error", "not_found"));
        // 是默认厂商时一并清掉引用，避免别名路由拿到悬空 id
        if (id.equals(settings.getDefaultProviderId())) settings.setDefaultProviderId("");
        providers.deleteProvider(id);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @PostMapping("/admin/api/providers/{id}/test")
    public ResponseEntity<?> testProvider(@PathVariable String id) {
        Provider provider = providers.getProvider(id);
        if (provider == null) return ResponseEntity.status(404).body(Map.of("error", "not_found"));
        long startedAt = System.currentTimeMillis();
        try {
            String content = providerClient.callProvider(provider,
                    new ProtocolTypes.Prompt(provider.model(), null,
                            List.of(new ProtocolTypes.ChatMessage("user", "只回复 OK"))),
                    20_000, new ProviderClient.AbortHandle()).content();
            int previewLen = Math.min(200, content.length());
            return ResponseEntity.ok(Map.of(
                    "ok", true,
                    "latencyMs", System.currentTimeMillis() - startedAt,
                    "preview", content.substring(0, previewLen)));
        } catch (ProviderClient.ProviderError e) {
            return ResponseEntity.status(502).body(Map.of(
                    "error", e.code().name().toLowerCase(),
                    "message", e.getMessage() == null ? "" : e.getMessage(),
                    "provider", provider.name()));
        }
    }

    private static ResponseEntity<?> providerErrorReply(ProviderValidationException e) {
        int status = "provider_exists".equals(e.code()) ? 409 : 400;
        return ResponseEntity.status(status).body(Map.of("error", e.code(), "message", e.getMessage()));
    }

    // ---- 全局设置 ----

    @GetMapping("/admin/api/settings")
    public ResponseEntity<?> getSettings() {
        return ResponseEntity.ok(settingsPayload());
    }

    @PostMapping("/admin/api/caller-key")
    public ResponseEntity<?> regenerateCallerKey() {
        return ResponseEntity.ok(Map.of("callerKey", settings.regenerateCallerKey()));
    }

    @PatchMapping("/admin/api/settings")
    public ResponseEntity<?> patchSettings(@RequestBody(required = false) byte[] rawBody) {
        JsonNode body = Json.tryParse(Json.utf8(rawBody));
        if (body == null) body = Json.MAPPER.createObjectNode();

        String newTimeout = null;
        if (body.has("defaultTimeoutMs")) {
            JsonNode node = body.get("defaultTimeoutMs");
            if (node == null || !node.isNumber() || !Double.isFinite(node.asDouble()) || node.asDouble() <= 0) {
                return ResponseEntity.status(400).body(Map.of("error", "invalid_timeout"));
            }
            newTimeout = String.valueOf((long) Math.floor(node.asDouble()));
        }

        String newPassword = null;
        if (body.has("adminPassword")) {
            JsonNode node = body.get("adminPassword");
            if (node == null || !node.isTextual() || node.asText().length() < 6) {
                return ResponseEntity.status(400).body(Map.of("error", "password_too_short"));
            }
            String current = body.path("currentPassword").isTextual() ? body.path("currentPassword").asText() : "";
            if (!settings.verifyAdminPassword(current)) {
                return ResponseEntity.status(403).body(Map.of("error", "wrong_current_password"));
            }
            newPassword = node.asText();
        }

        String newDefaultProvider = null;
        if (body.has("defaultProviderId")) {
            JsonNode node = body.get("defaultProviderId");
            if (node == null || !node.isTextual()) {
                return ResponseEntity.status(400).body(Map.of("error", "invalid_default_provider"));
            }
            newDefaultProvider = node.asText().trim();
            // 空串 = 清除默认厂商；非空时必须存在
            if (!newDefaultProvider.isEmpty() && providers.getProvider(newDefaultProvider) == null) {
                return ResponseEntity.status(400).body(Map.of(
                        "error", "invalid_default_provider", "message", "所选厂商不存在"));
            }
        }

        Integer newRateLimit = null;
        if (body.has("pageRateLimit")) {
            JsonNode node = body.get("pageRateLimit");
            if (node == null || !node.isNumber() || node.asInt() < 0 || node.asInt() > 1000) {
                return ResponseEntity.status(400).body(Map.of(
                        "error", "invalid_page_rate_limit", "message", "频率限制必须是 0–1000 的整数"));
            }
            newRateLimit = node.asInt();
        }

        String newSensitiveWords = null;
        if (body.has("sensitiveWords")) {
            JsonNode node = body.get("sensitiveWords");
            if (node == null || !node.isTextual()) {
                return ResponseEntity.status(400).body(Map.of(
                        "error", "invalid_sensitive_words", "message", "敏感词必须是字符串"));
            }
            newSensitiveWords = node.asText();
            if (newSensitiveWords.length() > 20_000) {
                return ResponseEntity.status(400).body(Map.of(
                        "error", "invalid_sensitive_words", "message", "敏感词列表不能超过 20000 个字符"));
            }
        }

        Boolean newSensitiveEnabled = null;
        if (body.has("sensitiveFilterEnabled")) {
            JsonNode node = body.get("sensitiveFilterEnabled");
            if (node == null || !node.isBoolean()) {
                return ResponseEntity.status(400).body(Map.of(
                        "error", "invalid_sensitive_filter", "message", "敏感词开关必须是布尔值"));
            }
            newSensitiveEnabled = node.asBoolean();
        }

        Boolean newMemoryEnabled = null;
        if (body.has("memoryEnabled")) {
            JsonNode node = body.get("memoryEnabled");
            if (node == null || !node.isBoolean()) {
                return ResponseEntity.status(400).body(Map.of(
                        "error", "invalid_memory", "message", "长期记忆开关必须是布尔值"));
            }
            newMemoryEnabled = node.asBoolean();
        }

        String newProviderProtocol = null;
        if (body.has("providerProtocol")) {
            JsonNode node = body.get("providerProtocol");
            String value = node != null && node.isTextual() ? node.asText().trim() : "";
            if (!"anthropic".equals(value) && !"openai".equals(value)) {
                return ResponseEntity.status(400).body(Map.of(
                        "error", "invalid_provider_protocol",
                        "message", "上游协议只能是 anthropic 或 openai"));
            }
            newProviderProtocol = value;
        }

        Integer newProviderMaxTokens = null;
        if (body.has("providerMaxTokens")) {
            JsonNode node = body.get("providerMaxTokens");
            if (node == null || !node.isIntegralNumber() || !node.canConvertToInt()
                    || node.asInt() < SettingsService.MIN_PROVIDER_MAX_TOKENS
                    || node.asInt() > SettingsService.MAX_PROVIDER_MAX_TOKENS) {
                return ResponseEntity.status(400).body(Map.of(
                        "error", "invalid_provider_max_tokens",
                        "message", "输出上限必须是 1–32768 的整数"));
            }
            newProviderMaxTokens = node.asInt();
        }

        if (newTimeout != null) settings.setSetting(SettingsService.DEFAULT_TIMEOUT_MS, newTimeout);
        if (newPassword != null) settings.setAdminPassword(newPassword);
        if (newDefaultProvider != null) settings.setDefaultProviderId(newDefaultProvider);
        if (newRateLimit != null) settings.setPageRateLimit(newRateLimit);
        if (newSensitiveWords != null) settings.setSensitiveWordsText(newSensitiveWords);
        if (newSensitiveEnabled != null) settings.setSensitiveFilterEnabled(newSensitiveEnabled);
        if (newMemoryEnabled != null) settings.setMemoryEnabled(newMemoryEnabled);
        if (newProviderProtocol != null) settings.setProviderProtocol(newProviderProtocol);
        if (newProviderMaxTokens != null) settings.setProviderMaxTokens(newProviderMaxTokens);

        Map<String, Object> result = settingsPayload();
        result.put("ok", true);
        return ResponseEntity.ok(result);
    }

    private Map<String, Object> settingsPayload() {
        Map<String, Object> payload = Json.obj();
        payload.put("defaultTimeoutMs", settings.getDefaultTimeoutMs());
        payload.put("defaultProviderId", settings.getDefaultProviderId());
        payload.put("pageRateLimit", settings.getPageRateLimit());
        payload.put("callerKey", settings.getCallerKey() == null ? "" : settings.getCallerKey());
        payload.put("sensitiveWords", settings.getSensitiveWordsText() == null
                ? "" : settings.getSensitiveWordsText());
        payload.put("sensitiveFilterEnabled", settings.isSensitiveFilterEnabled());
        payload.put("memoryEnabled", settings.isMemoryEnabled());
        payload.put("providerProtocol", settings.getProviderProtocol());
        payload.put("providerMaxTokens", settings.getProviderMaxTokens());
        return payload;
    }

    // ---- 模型单价 ----

    @GetMapping("/admin/api/model-prices")
    public ResponseEntity<?> listPrices() {
        return ResponseEntity.ok(Map.of("prices", modelPrices.listPrices()));
    }

    @PostMapping("/admin/api/model-prices")
    public ResponseEntity<?> createPrice(@RequestBody(required = false) byte[] rawBody) {
        JsonNode body = Json.tryParse(Json.utf8(rawBody));
        try {
            ModelPriceStore.ModelPrice price = modelPrices.createPrice(new ModelPriceStore.PriceInput(
                    text(body, "model"),
                    decimal(body, "inputPerM"),
                    decimal(body, "outputPerM"),
                    decimal(body, "cacheReadPerM"),
                    text(body, "currency")));
            return ResponseEntity.ok(Map.of("price", price));
        } catch (ModelPriceStore.PriceValidationException e) {
            return priceErrorReply(e);
        }
    }

    @PatchMapping("/admin/api/model-prices/{id}")
    public ResponseEntity<?> updatePrice(@PathVariable String id,
                                         @RequestBody(required = false) byte[] rawBody) {
        JsonNode body = Json.tryParse(Json.utf8(rawBody));
        if (body == null) body = Json.MAPPER.createObjectNode();
        ModelPriceStore.PricePatch patch = new ModelPriceStore.PricePatch(
                body.has("model") ? body.path("model").asText(null) : null,
                body.has("inputPerM") ? decimal(body, "inputPerM") : null,
                body.has("outputPerM") ? decimal(body, "outputPerM") : null,
                body.has("cacheReadPerM") ? decimal(body, "cacheReadPerM") : null,
                body.has("currency") ? body.path("currency").asText(null) : null);
        try {
            ModelPriceStore.ModelPrice price = modelPrices.updatePrice(id, patch);
            if (price == null) return ResponseEntity.status(404).body(Map.of("error", "not_found"));
            return ResponseEntity.ok(Map.of("price", price));
        } catch (ModelPriceStore.PriceValidationException e) {
            return priceErrorReply(e);
        }
    }

    @DeleteMapping("/admin/api/model-prices/{id}")
    public ResponseEntity<?> deletePrice(@PathVariable String id) {
        if (!modelPrices.deletePrice(id)) return ResponseEntity.status(404).body(Map.of("error", "not_found"));
        return ResponseEntity.ok(Map.of("ok", true));
    }

    private static ResponseEntity<?> priceErrorReply(ModelPriceStore.PriceValidationException e) {
        int status = "price_exists".equals(e.code()) ? 409 : 400;
        return ResponseEntity.status(status).body(Map.of("error", e.code(), "message", e.getMessage()));
    }

    private static BigDecimal decimal(JsonNode body, String field) {
        JsonNode node = body == null ? null : body.get(field);
        if (node == null) return null;
        if (node.isNumber()) return node.decimalValue();
        if (node.isTextual()) {
            try {
                return new BigDecimal(node.asText().trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    // ---- 用量统计 ----

    /**
     * 用量聚合：汇总卡 + 按天时序 + 按模型/厂商/来源分组。
     * 只统计 token_source 非空的行（v3 迁移前的旧行不参与）；花费按单价表匹配，
     * 没配价的模型该部分不计费（unpriced 单列返回）。
     */
    @GetMapping("/admin/api/usage")
    public ResponseEntity<?> usage(@RequestParam(required = false) Long from,
                                   @RequestParam(required = false) Long to) {
        long now = System.currentTimeMillis();
        long start = from != null && from > 0 ? from : 0;
        long end = to != null && to > 0 ? to : now + 86_400_000L;

        List<Object> args = new ArrayList<>(List.of(start, end));

        List<Map<String, Object>> totalsRows = jdbc.queryForList("""
                SELECT COUNT(*) AS requests,
                       COALESCE(SUM(j.input_tokens), 0) AS input_tokens,
                       COALESCE(SUM(j.output_tokens), 0) AS output_tokens,
                       COALESCE(SUM(j.cache_read_tokens), 0) AS cache_read_tokens
                FROM jobs j
                WHERE j.token_source IS NOT NULL AND j.created_at >= ? AND j.created_at <= ?
                """, args.toArray());
        Map<String, Object> totalsRow = totalsRows.get(0);
        long requests = ((Number) totalsRow.get("requests")).longValue();
        long inputTokens = ((Number) totalsRow.get("input_tokens")).longValue();
        long outputTokens = ((Number) totalsRow.get("output_tokens")).longValue();
        long cacheReadTokens = ((Number) totalsRow.get("cache_read_tokens")).longValue();

        List<Map<String, Object>> byModel = usageGroups("j.model", args);
        List<Map<String, Object>> byProvider = usageGroups("COALESCE(j.via, '未知厂商')", args);
        List<Map<String, Object>> bySource = usageGroups(
                "COALESCE(NULLIF(t.source_client, ''), '未知来源')", args);

        List<Map<String, Object>> daily = jdbc.queryForList("""
                SELECT DATE_FORMAT(TIMESTAMPADD(SECOND, j.created_at DIV 1000, DATE '1970-01-01'), '%Y-%m-%d') AS day,
                       COUNT(*) AS requests,
                       COALESCE(SUM(j.input_tokens), 0) AS input_tokens,
                       COALESCE(SUM(j.output_tokens), 0) AS output_tokens,
                       COALESCE(SUM(j.cache_read_tokens), 0) AS cache_read_tokens
                FROM jobs j
                WHERE j.token_source IS NOT NULL AND j.created_at >= ? AND j.created_at <= ?
                GROUP BY 1 ORDER BY 1
                """, args.toArray());

        Map<String, Object> body = Json.obj();
        Map<String, Object> totals = Json.obj();
        totals.put("requests", requests);
        totals.put("inputTokens", inputTokens);
        totals.put("outputTokens", outputTokens);
        totals.put("cacheReadTokens", cacheReadTokens);
        totals.put("cacheHitRate", inputTokens > 0
                ? (double) cacheReadTokens / inputTokens : 0.0);
        totals.put("costs", usageCosts(byModel));
        body.put("totals", totals);
        body.put("daily", daily);
        body.put("byModel", byModel);
        body.put("byProvider", byProvider);
        body.put("bySource", bySource);
        body.put("from", start);
        body.put("to", end);
        return ResponseEntity.ok(body);
    }

    /** 分组统计的公共形状：key / requests / 三类 token / 该组的估算花费（按币种分列）。 */
    private List<Map<String, Object>> usageGroups(String keyExpr, List<Object> args) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT %s AS name,
                       COUNT(*) AS requests,
                       COALESCE(SUM(j.input_tokens), 0) AS input_tokens,
                       COALESCE(SUM(j.output_tokens), 0) AS output_tokens,
                       COALESCE(SUM(j.cache_read_tokens), 0) AS cache_read_tokens
                FROM jobs j LEFT JOIN threads t ON t.id = j.thread_id
                WHERE j.token_source IS NOT NULL AND j.created_at >= ? AND j.created_at <= ?
                GROUP BY 1 ORDER BY requests DESC
                """.formatted(keyExpr), args.toArray());

        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            String name = String.valueOf(row.get("name"));
            ModelPriceStore.ModelPrice price = modelPrices.findByModel(name);
            Map<String, Object> item = Json.obj();
            item.put("name", name);
            item.put("requests", ((Number) row.get("requests")).longValue());
            item.put("inputTokens", ((Number) row.get("input_tokens")).longValue());
            item.put("outputTokens", ((Number) row.get("output_tokens")).longValue());
            item.put("cacheReadTokens", ((Number) row.get("cache_read_tokens")).longValue());
            if (price != null) {
                item.put("inputCost", ModelPriceStore.cost(price.inputPerM(),
                        ((Number) row.get("input_tokens")).longValue() - ((Number) row.get("cache_read_tokens")).longValue()));
                item.put("cacheReadCost", ModelPriceStore.cost(price.cacheReadPerM(),
                        ((Number) row.get("cache_read_tokens")).longValue()));
                item.put("outputCost", ModelPriceStore.cost(price.outputPerM(),
                        ((Number) row.get("output_tokens")).longValue()));
                item.put("currency", price.currency());
            }
            out.add(item);
        }
        return out;
    }

    /** 把 byModel 各组的花费按币种合计；未配价的请求单列计数。 */
    private Map<String, Object> usageCosts(List<Map<String, Object>> byModel) {
        Map<String, Object> costs = Json.obj();
        long unpricedRequests = 0;
        for (Map<String, Object> group : byModel) {
            if (group.get("inputCost") == null) {
                unpricedRequests += (Long) group.get("requests");
                continue;
            }
            String currency = String.valueOf(group.get("currency"));
            BigDecimal total = (BigDecimal) costs.get(currency);
            if (total == null) total = BigDecimal.ZERO;
            for (String key : new String[]{"inputCost", "cacheReadCost", "outputCost"}) {
                BigDecimal part = (BigDecimal) group.get(key);
                if (part != null) total = total.add(part);
            }
            costs.put(currency, total);
        }
        costs.put("unpricedRequests", unpricedRequests);
        return costs;
    }

    private static String text(JsonNode body, String field) {
        return body != null && body.path(field).isTextual() ? body.path(field).asText() : "";
    }

    /** 豆奶页的图片在 request_json.images[]；网关请求回落到 OpenAI messages 提取。 */
    private static List<String> imagesOf(JsonNode body) {
        if (body == null || !body.isObject()) return List.of();
        JsonNode images = body.get("images");
        if (images != null && images.isArray()) {
            List<String> out = new ArrayList<>();
            for (JsonNode item : images) {
                if (item.isTextual() && !item.asText().isBlank()) out.add(item.asText());
            }
            if (!out.isEmpty()) return out;
        }
        return OpenAiProtocol.lastUserImages(body);
    }
}
