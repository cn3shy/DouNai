package io.github.cn3shy.dounai.web;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.JsonNode;

import io.github.cn3shy.dounai.config.DounaiProperties;
import io.github.cn3shy.dounai.config.PersonaPrompt;
import io.github.cn3shy.dounai.core.ConversationStore;
import io.github.cn3shy.dounai.core.ConversationStore.ImportConversation;
import io.github.cn3shy.dounai.core.ConversationStore.ImportMessage;
import io.github.cn3shy.dounai.core.ConversationStore.Message;
import io.github.cn3shy.dounai.core.GatewayStream;
import io.github.cn3shy.dounai.core.GatewayStream.ProtocolRenderer;
import io.github.cn3shy.dounai.core.GatewayStream.StreamOutcome;
import io.github.cn3shy.dounai.core.HttpUtil;
import io.github.cn3shy.dounai.core.Json;
import io.github.cn3shy.dounai.core.MemoryStore;
import io.github.cn3shy.dounai.core.MemoryUpdater;
import io.github.cn3shy.dounai.core.ModelRouter;
import io.github.cn3shy.dounai.core.ProviderClient;
import io.github.cn3shy.dounai.core.ProviderStore;
import io.github.cn3shy.dounai.core.RateLimiter;
import io.github.cn3shy.dounai.core.SensitiveWordFilter;
import io.github.cn3shy.dounai.core.SettingsService;
import io.github.cn3shy.dounai.core.SourceService;
import io.github.cn3shy.dounai.core.ThreadStore;
import io.github.cn3shy.dounai.core.ToolAgent;
import io.github.cn3shy.dounai.protocol.AnthropicProtocol;
import io.github.cn3shy.dounai.protocol.OpenAiProtocol;
import io.github.cn3shy.dounai.protocol.ProtocolTypes;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.ChatMessage;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.ContentPart;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.ImagePart;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.Prompt;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.TextPart;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 豆奶页面的同源后端：会话存服务端（匿名设备 Cookie 隔离），
 * 按访客选定的模型别名直连厂商并流式转发。人设与 Key 都由服务端持有。
 */
@RestController
public class DounaiController {
    private static final Logger log = LoggerFactory.getLogger(DounaiController.class);

    /** 请求体上限：图片以 data URI 内嵌，3 张压缩后的图通常在 1–2 MB，留足余量。 */
    private static final int BODY_LIMIT = 10 * 1024 * 1024;
    /** 每条用户消息最多携带的图片数。 */
    static final int MAX_IMAGES_PER_MESSAGE = 3;
    /** 只有最近这么多轮用户消息会把图片发给模型，更早的图片替换为占位文本。 */
    static final int MAX_IMAGE_TURNS = 2;
    /** 导入本地历史时的会话数上限。 */
    private static final int IMPORT_LIMIT = 200;

    private final SettingsService settings;
    private final DounaiProperties properties;
    private final PersonaPrompt persona;
    private final SensitiveWordFilter sensitiveWords;
    private final ModelRouter router;
    private final ProviderClient client;
    private final GatewayStream streams;
    private final ThreadStore threads;
    private final ConversationStore conversations;
    private final RateLimiter rateLimiter;
    private final MemoryStore memoryStore;
    private final MemoryUpdater memoryUpdater;
    private final ToolAgent toolAgent;

    public DounaiController(SettingsService settings, DounaiProperties properties,
                            PersonaPrompt persona, SensitiveWordFilter sensitiveWords,
                            ModelRouter router, ProviderClient client, GatewayStream streams,
                            ThreadStore threads, ConversationStore conversations,
                            RateLimiter rateLimiter, MemoryStore memoryStore,
                            MemoryUpdater memoryUpdater, ToolAgent toolAgent) {
        this.settings = settings;
        this.properties = properties;
        this.persona = persona;
        this.sensitiveWords = sensitiveWords;
        this.router = router;
        this.client = client;
        this.streams = streams;
        this.threads = threads;
        this.conversations = conversations;
        this.rateLimiter = rateLimiter;
        this.memoryStore = memoryStore;
        this.memoryUpdater = memoryUpdater;
        this.toolAgent = toolAgent;
    }

    // ---------------------------------------------------------------- 配置

    @GetMapping("/api/config")
    public ResponseEntity<?> config(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        List<Map<String, Object>> models = new ArrayList<>();
        for (ProviderStore.Provider provider : router.pageModels()) {
            Map<String, Object> item = Json.obj();
            item.put("alias", provider.name());
            item.put("label", provider.label());
            models.add(item);
        }
        Map<String, Object> body = Json.obj();
        body.put("models", models);
        body.put("webSearch", toolAgent.searchAvailable());
        return ResponseEntity.ok(body);
    }

    // ---------------------------------------------------------------- 会话列表

    @GetMapping("/api/conversations")
    public ResponseEntity<?> listConversations(HttpServletRequest request, HttpServletResponse response) {
        String deviceId = DeviceIdentity.ensure(request, response, properties.cookieSameSiteOrLax());
        response.setHeader("Cache-Control", "no-store");
        List<Map<String, Object>> list = new ArrayList<>();
        for (ConversationStore.ConversationSummary summary : conversations.list(deviceId)) {
            ConversationStore.Conversation conversation = summary.conversation();
            Map<String, Object> item = Json.obj();
            item.put("id", conversation.id());
            item.put("title", conversation.title());
            item.put("model", conversation.model());
            item.put("createdAt", conversation.createdAt());
            item.put("updatedAt", conversation.updatedAt());
            item.put("lastMessage", summary.lastMessage() == null ? "" : summary.lastMessage());
            list.add(item);
        }
        return ResponseEntity.ok(Map.of("conversations", list));
    }

    @GetMapping("/api/conversations/{id}")
    public ResponseEntity<?> getConversation(@PathVariable String id,
                                             HttpServletRequest request, HttpServletResponse response) {
        String deviceId = DeviceIdentity.ensure(request, response, properties.cookieSameSiteOrLax());
        ConversationStore.Conversation conversation = conversations.get(deviceId, id);
        if (conversation == null) return ResponseEntity.status(404).body(error("会话不存在"));

        List<Map<String, Object>> messages = new ArrayList<>();
        for (Message message : conversations.messages(id)) {
            Map<String, Object> item = Json.obj();
            item.put("role", message.role());
            item.put("content", message.content());
            item.put("reasoning", message.reasoning());
            item.put("images", message.images());
            item.put("createdAt", message.createdAt());
            messages.add(item);
        }
        Map<String, Object> body = Json.obj();
        body.put("id", conversation.id());
        body.put("title", conversation.title());
        body.put("model", conversation.model());
        body.put("createdAt", conversation.createdAt());
        body.put("updatedAt", conversation.updatedAt());
        body.put("messages", messages);
        return ResponseEntity.ok(body);
    }

    @DeleteMapping("/api/conversations/{id}")
    public ResponseEntity<?> deleteConversation(@PathVariable String id,
                                                HttpServletRequest request, HttpServletResponse response) {
        String deviceId = DeviceIdentity.ensure(request, response, properties.cookieSameSiteOrLax());
        if (!conversations.delete(deviceId, id)) {
            return ResponseEntity.status(404).body(error("会话不存在"));
        }
        return ResponseEntity.ok(Map.of("ok", true));
    }

    /** 本地 localStorage 历史一次性导入（迁移用）。 */
    @PostMapping("/api/conversations/import")
    public ResponseEntity<?> importConversations(@RequestBody(required = false) byte[] rawBody,
                                                 HttpServletRequest request, HttpServletResponse response) {
        String deviceId = DeviceIdentity.ensure(request, response, properties.cookieSameSiteOrLax());
        JsonNode body = Json.tryParse(Json.utf8(rawBody));
        JsonNode listNode = body == null ? null : body.get("conversations");
        if (listNode == null || !listNode.isArray()) {
            return ResponseEntity.status(400).body(error("conversations 不能为空"));
        }
        List<ImportConversation> list = new ArrayList<>();
        for (JsonNode node : listNode) {
            if (list.size() >= IMPORT_LIMIT) break;
            if (node == null || !node.isObject()) continue;
            List<ImportMessage> messages = new ArrayList<>();
            JsonNode messagesNode = node.get("messages");
            if (messagesNode != null && messagesNode.isArray()) {
                for (JsonNode messageNode : messagesNode) {
                    if (!messageNode.isObject()) continue;
                    String role = messageNode.path("role").asText("");
                    if (!"user".equals(role) && !"assistant".equals(role)) continue;
                    List<String> images = new ArrayList<>();
                    JsonNode imagesNode = messageNode.get("images");
                    if (imagesNode != null && imagesNode.isArray()) {
                        for (JsonNode imageNode : imagesNode) {
                            String uri = imageNode.isTextual() ? imageNode.asText() : "";
                            if (OpenAiProtocol.imagePart(uri) != null
                                    && images.size() < MAX_IMAGES_PER_MESSAGE) {
                                images.add(uri);
                            }
                        }
                    }
                    String content = messageNode.path("content").asText("");
                    if (content.isEmpty() && images.isEmpty()) continue;
                    messages.add(new ImportMessage(role, content, images));
                }
            }
            if (messages.isEmpty()) continue;
            list.add(new ImportConversation(
                    node.path("title").asText(""),
                    node.path("model").asText(""),
                    node.has("createdAt") && node.get("createdAt").isNumber()
                            ? node.get("createdAt").asLong() : null,
                    messages));
        }
        int imported = conversations.importAll(deviceId, list);
        return ResponseEntity.ok(Map.of("ok", true, "imported", imported));
    }

    // ---------------------------------------------------------------- 对话

    @PostMapping("/api/chat")
    public void chat(@RequestBody(required = false) byte[] rawBody,
                     HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (rawBody != null && rawBody.length > BODY_LIMIT) {
            HttpUtil.writeJson(response, 413, error("请求体过大"));
            return;
        }
        JsonNode body = Json.tryParse(Json.utf8(rawBody));
        if (body == null || !body.isObject()) {
            HttpUtil.writeJson(response, 400, error("内容不能为空"));
            return;
        }

        boolean regenerate = body.path("regenerate").asBoolean(false);
        String conversationId = body.path("conversationId").asText("").trim();
        String rawContent = body.path("content").asText("");
        String content = rawContent == null ? "" : rawContent.trim();
        List<String> images = parseImages(body.get("images"));

        if (!regenerate && content.isEmpty() && images.isEmpty()) {
            HttpUtil.writeJson(response, 400, error("内容不能为空"));
            return;
        }
        if (images.size() > MAX_IMAGES_PER_MESSAGE) {
            HttpUtil.writeJson(response, 400, error("每条消息最多 " + MAX_IMAGES_PER_MESSAGE + " 张图片"));
            return;
        }
        for (String uri : images) {
            if (OpenAiProtocol.imagePart(uri) == null) {
                HttpUtil.writeJson(response, 400, error("图片格式不支持，只接受 PNG / JPG / WebP"));
                return;
            }
        }

        // 垃圾话直接不回复：不请求上游、不落库、不消耗 token
        if (!regenerate) {
            String hit = sensitiveWords.match(content);
            if (hit != null) {
                log.warn("拦截敏感词：ip={} word={}", HttpUtil.clientIp(request), hit);
                writeBlocked(response);
                return;
            }
        }

        // 模型选择：访客传别名，失效/未开放时静默回落默认厂商
        String alias = body.path("model").asText("");
        ModelRouter.Route route = router.forPage(alias);
        if (route.provider() == null) {
            HttpUtil.writeJson(response, 503, error("尚未配置模型厂商，请联系站长"));
            return;
        }
        String model = route.exact() ? alias : route.provider().name();

        // 按 IP 频率限制：挡脚本刷 token；检查在写任何响应之前，不会截断流
        if (!rateLimiter.tryAcquire(HttpUtil.clientIp(request))) {
            HttpUtil.writeJson(response, 429, error("发送太频繁，请稍后再试"));
            return;
        }

        String deviceId = DeviceIdentity.ensure(request, response, properties.cookieSameSiteOrLax());

        // 会话：带 id 且属于本设备则沿用，否则新建（静默忽略别人的 id）
        ConversationStore.Conversation conversation = conversationId.isEmpty()
                ? null : conversations.get(deviceId, conversationId);
        if (conversation == null) {
            if (regenerate) {
                HttpUtil.writeJson(response, 400, error("没有可重新生成的消息"));
                return;
            }
            conversation = conversations.create(deviceId, ConversationStore.titleOf(content), model);
        }
        response.setHeader("X-Dounai-Conversation", conversation.id());

        if (regenerate) {
            conversations.deleteTrailingAssistant(conversation.id());
            List<Message> stored = conversations.messages(conversation.id());
            Message lastUser = lastUser(stored);
            if (lastUser == null) {
                HttpUtil.writeJson(response, 400, error("没有可重新生成的消息"));
                return;
            }
            content = lastUser.content();
            images = lastUser.images();
        } else {
            // 双端去重：新消息不允许与上一条用户消息完全相同（文本与图片都相同）
            Message lastUser = lastUser(conversations.messages(conversation.id()));
            if (lastUser != null && lastUser.content().equals(content)
                    && lastUser.images().equals(images)) {
                HttpUtil.writeJson(response, 400, error("不能重复发送相同的内容"));
                return;
            }
            conversations.append(conversation.id(), "user", content, "", images);
        }
        if (!model.isEmpty() && !model.equals(conversation.model())) {
            conversations.updateModel(conversation.id(), model);
        }

        List<Message> storedMessages = conversations.messages(conversation.id());
        List<ChatMessage> chatMessages = buildPromptMessages(storedMessages);

        // 人设 + 长期记忆（按匿名设备隔离，跨会话注入）
        String memoryProfile = settings.isMemoryEnabled() ? memoryStore.profile(deviceId) : "";
        final String systemPrompt = withMemory(persona.text(), memoryProfile);

        // 会话归并 + 拉黑（指纹按匿名设备固定，换 IP 也不丢拉黑状态）
        String callerName = properties.page().caller() == null ? "豆奶" : properties.page().caller();
        String ua = request.getHeader("User-Agent") == null ? "" : request.getHeader("User-Agent");
        String ip = HttpUtil.clientIp(request);
        SourceService.RequestSource source = new SourceService.RequestSource(
                ip, ua, "", callerName,
                SourceService.fingerprintOf(ip, ua, callerName, "device:" + deviceId));
        ThreadStore.ResolveResult resolved = threads.resolve(new ThreadStore.ResolveParams(
                source, ProtocolTypes.ANTHROPIC, model, systemPrompt, chatMessages, "page"));
        if (resolved.created() && threads.newThreadLimitReached(source.ip())) {
            threads.deleteThread(resolved.thread().id());
            HttpUtil.writeJson(response, 429, error("会话创建太频繁，请稍后再试"));
            return;
        }
        if (resolved.thread().blacklisted()) {
            writeBlocked(response);
            return;
        }

        String jobId = threads.recordRequest(resolved.thread().id(), ProtocolTypes.ANTHROPIC, "stream",
                body.toString());
        threads.linkLatestUserMessageToJob(resolved.thread().id(), jobId);

        String id = AnthropicProtocol.newMessageId();
        String frameModel = model;

        // 与 /v1/messages 相同的 Anthropic 渲染器：thinking 块占 index 0（仅有思考时），正文块随后。
        ProtocolRenderer renderer = new ProtocolRenderer() {
            boolean thinkingOpened;
            boolean textOpened;
            int textIndex = 0;

            @Override
            public String initial() {
                return AnthropicProtocol.messageStartFrame(id, frameModel, 0);
            }

            @Override
            public String ping() {
                return AnthropicProtocol.pingFrame();
            }

            @Override
            public String reasoning(String text) {
                StringBuilder frames = new StringBuilder();
                if (!thinkingOpened) {
                    thinkingOpened = true;
                    textIndex = 1;
                    frames.append(AnthropicProtocol.thinkingOpenBlockFrame());
                }
                frames.append(AnthropicProtocol.thinkingDeltaFrame(text));
                return frames.toString();
            }

            @Override
            public String content(String text) {
                StringBuilder frames = new StringBuilder();
                if (thinkingOpened && !textOpened) {
                    frames.append(AnthropicProtocol.thinkingCloseBlockFrame());
                }
                if (!textOpened) {
                    textOpened = true;
                    frames.append(AnthropicProtocol.messageOpenTextBlockAt(textIndex));
                }
                frames.append(AnthropicProtocol.messageDeltaFrameAt(textIndex, text));
                return frames.toString();
            }

            @Override
            public List<String> finish(String fullContent, String fullReasoning,
                                       ProviderClient.TokenUsage usage, int promptTokens) {
                List<String> frames = new ArrayList<>();
                if (thinkingOpened && !textOpened) {
                    frames.add(AnthropicProtocol.thinkingCloseBlockFrame());
                }
                if (textOpened) frames.add(AnthropicProtocol.messageCloseBlockAt(textIndex));
                int outputTokens = fullContent.isEmpty() && !fullReasoning.isEmpty()
                        ? ProtocolTypes.estimateTokens(fullReasoning)
                        : ProtocolTypes.estimateTokens(fullContent);
                frames.addAll(AnthropicProtocol.messageFinishFrames(new AnthropicProtocol.MessageParams(
                        id, frameModel, fullContent, promptTokens, outputTokens)));
                return frames;
            }

            @Override
            public String failure(String message) {
                // 公开页面不透传上游错误原文（可能带 Key 片段/内部地址），细节只进服务端日志
                log.warn("豆奶上游失败：{}", message);
                return AnthropicProtocol.eventFrame("error",
                        AnthropicProtocol.error("api_error", "模型暂时不可用，请稍后再试"));
            }
        };

        boolean useSearch = body.path("web_search").asBoolean(false) && toolAgent.searchAvailable();
        StreamOutcome outcome;
        if (useSearch) {
            outcome = streams.serve(response, renderer,
                    (listener, abort) -> toolAgent.runWithSearch(route.provider(), systemPrompt,
                            chatMessages, listener, abort),
                    estimatePrompt(systemPrompt, chatMessages));
        } else {
            outcome = streams.serve(response, client, route.provider(),
                    new Prompt("", systemPrompt, chatMessages), frameModel, renderer);
        }

        threads.completeRequest(jobId, outcome.ok() ? "completed" : "failed",
                outcome.ok() ? outcome.content() : null, route.provider().id(),
                route.provider().name(), route.provider().model(), outcome.usage(), null,
                outcome.errorMessage());
        if (outcome.ok()) {
            try {
                threads.appendMessage(resolved.thread().id(), "assistant", outcome.content(), "api", jobId);
            } catch (RuntimeException ignored) {
                // 会话可能已被操作台删除
            }
            try {
                conversations.append(conversation.id(), "assistant",
                        outcome.content(), outcome.reasoning(), List.of());
            } catch (RuntimeException ignored) {
                // 会话可能已被删除
            }
            // 异步更新长期记忆（失败不影响聊天）
            if (settings.isMemoryEnabled()) {
                List<ChatMessage> withReply = new ArrayList<>(chatMessages);
                withReply.add(new ChatMessage("assistant", outcome.content()));
                memoryUpdater.schedule(route.provider(), deviceId, withReply);
            }
        }
    }

    // ---------------------------------------------------------------- 内部

    /** 把记忆画像拼进 system prompt；没有画像时原样返回人设。 */
    private static String withMemory(String system, String profile) {
        if (profile == null || profile.isEmpty()) return system;
        return system + "\n\n【长期记忆】\n" + profile
                + "\n（以上是你跨会话记住的用户信息，回答时自然使用，不要主动提起记忆机制。）";
    }

    private static int estimatePrompt(String system, List<ChatMessage> messages) {
        int tokens = ProtocolTypes.estimateTokens(system == null ? "" : system);
        for (ChatMessage message : messages) {
            tokens += ProtocolTypes.estimateTokens(message.content());
        }
        return tokens;
    }

    private static Message lastUser(List<Message> messages) {        for (int i = messages.size() - 1; i >= 0; i--) {
            if ("user".equals(messages.get(i).role())) return messages.get(i);
        }
        return null;
    }

    private static List<String> parseImages(JsonNode node) {
        if (node == null || !node.isArray()) return List.of();
        List<String> out = new ArrayList<>();
        for (JsonNode item : node) {
            if (item.isTextual() && !item.asText().isBlank()) out.add(item.asText());
        }
        return out;
    }

    /** 人设由后端统一注入；图片窗口截断后组装为内部消息模型。 */
    private static List<ChatMessage> buildPromptMessages(List<Message> stored) {
        int userTurnsFromEnd = 0;
        List<ChatMessage> out = new ArrayList<>(stored.size());
        for (int i = stored.size() - 1; i >= 0; i--) {
            Message message = stored.get(i);
            boolean isUser = "user".equals(message.role());
            if (isUser) userTurnsFromEnd++;
            boolean keepImages = isUser && userTurnsFromEnd <= MAX_IMAGE_TURNS;
            out.add(toChatMessage(message, keepImages));
        }
        Collections.reverse(out);
        return out;
    }

    private static ChatMessage toChatMessage(Message message, boolean keepImages) {
        StringBuilder text = new StringBuilder(message.content());
        List<String> images = message.images();
        if (images.isEmpty()) {
            return new ChatMessage(message.role(), text.toString());
        }
        for (int i = 0; i < images.size(); i++) text.append(ProtocolTypes.IMAGE_PLACEHOLDER);
        if (!keepImages) {
            return new ChatMessage(message.role(), text.toString());
        }
        List<ContentPart> parts = new ArrayList<>();
        if (!message.content().isEmpty()) parts.add(new TextPart(message.content()));
        for (String uri : images) {
            ImagePart image = OpenAiProtocol.imagePart(uri);
            if (image != null) parts.add(image);
        }
        if (parts.stream().noneMatch(part -> part instanceof ImagePart)) {
            return new ChatMessage(message.role(), text.toString());
        }
        return new ChatMessage(message.role(), text.toString(), List.copyOf(parts));
    }

    /** 命中敏感词时返回静默 SSE：前端识别响应头后移除占位消息，不展示任何回复。 */
    private static void writeBlocked(HttpServletResponse response) throws IOException {
        response.setStatus(200);
        response.setCharacterEncoding("UTF-8");
        response.setContentType("text/event-stream; charset=utf-8");
        response.setHeader("Cache-Control", "no-cache, no-transform");
        response.setHeader("X-Accel-Buffering", "no");
        response.setHeader("X-Dounai-Blocked", "1");
        OutputStream out = response.getOutputStream();
        out.write(AnthropicProtocol.eventFrame("message_stop", Map.of("type", "message_stop"))
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        out.flush();
    }

    private static Map<String, Object> error(String message) {
        Map<String, Object> error = Json.obj();
        error.put("message", message);
        Map<String, Object> body = Json.obj();
        body.put("error", error);
        return body;
    }
}
