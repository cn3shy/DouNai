package io.github.cn3shy.dounai.core;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.type.TypeReference;

/** 豆奶页会话（服务端存储，按匿名设备标识隔离）。 */
@Service
public class ConversationStore {
    public record Conversation(String id, String deviceId, String title, String model,
                               long createdAt, long updatedAt) {
    }

    /** 列表项：会话 + 最后一条消息预览。 */
    public record ConversationSummary(Conversation conversation, String lastMessage) {
    }

    public record Message(String id, String role, String content, String reasoning,
                          List<String> images, long createdAt) {
    }

    /** 本地历史导入的形状。 */
    public record ImportMessage(String role, String content, List<String> images) {
    }

    public record ImportConversation(String title, String model, Long createdAt, List<ImportMessage> messages) {
    }

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };

    private static final RowMapper<Conversation> MAPPER = (rs, i) -> new Conversation(
            rs.getString("id"), rs.getString("device_id"), rs.getString("title"), rs.getString("model"),
            rs.getLong("created_at"), rs.getLong("updated_at"));

    private static final RowMapper<Message> MESSAGE_MAPPER = (rs, i) -> new Message(
            rs.getString("id"), rs.getString("role"), rs.getString("content"), rs.getString("reasoning"),
            parseImages(rs.getString("images")), rs.getLong("created_at"));

    private final JdbcTemplate jdbc;

    public ConversationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 会话列表，最近更新的在前。 */
    public List<ConversationSummary> list(String deviceId) {
        List<ConversationSummary> out = new ArrayList<>();
        jdbc.query("""
                SELECT c.*, (SELECT m.content FROM conversation_messages m
                             WHERE m.conversation_id = c.id
                             ORDER BY m.created_at DESC, m.seq DESC LIMIT 1) AS last_message
                FROM conversations c
                WHERE c.device_id = ?
                ORDER BY c.updated_at DESC
                LIMIT 200
                """, rs -> {
            Conversation conversation = MAPPER.mapRow(rs, 0);
            out.add(new ConversationSummary(conversation, rs.getString("last_message")));
        }, deviceId);
        return out;
    }

    public Conversation get(String deviceId, String id) {
        List<Conversation> rows = jdbc.query(
                "SELECT * FROM conversations WHERE id = ? AND device_id = ?", MAPPER, id, deviceId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public Conversation create(String deviceId, String title, String model) {
        String id = UUID.randomUUID().toString();
        long now = System.currentTimeMillis();
        jdbc.update("""
                INSERT INTO conversations (id, device_id, title, model, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """, id, deviceId, title == null ? "" : title, model == null ? "" : model, now, now);
        return get(deviceId, id);
    }

    public void updateModel(String id, String model) {
        jdbc.update("UPDATE conversations SET model = ?, updated_at = ? WHERE id = ?",
                model == null ? "" : model, System.currentTimeMillis(), id);
    }

    public List<Message> messages(String conversationId) {
        return jdbc.query("""
                SELECT * FROM conversation_messages WHERE conversation_id = ?
                ORDER BY created_at ASC, seq ASC
                """, MESSAGE_MAPPER, conversationId);
    }

    public Message append(String conversationId, String role, String content, String reasoning,
                          List<String> images) {
        String id = UUID.randomUUID().toString();
        long now = System.currentTimeMillis();
        String imagesJson = Json.stringify(images == null ? List.of() : images);
        jdbc.update("""
                INSERT INTO conversation_messages
                  (id, conversation_id, role, content, reasoning, images, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, id, conversationId, role, content == null ? "" : content,
                reasoning == null ? "" : reasoning, imagesJson, now);
        jdbc.update("UPDATE conversations SET updated_at = ? WHERE id = ?", now, conversationId);
        return new Message(id, role, content == null ? "" : content,
                reasoning == null ? "" : reasoning, images == null ? List.of() : images, now);
    }

    /** 删除会话（消息级联删除）；返回是否命中该设备的会话。 */
    public boolean delete(String deviceId, String id) {
        return jdbc.update("DELETE FROM conversations WHERE id = ? AND device_id = ?", id, deviceId) > 0;
    }

    /** 重新生成前清掉末尾的 assistant 消息（可能有多条，例如连续重试）。 */
    public void deleteTrailingAssistant(String conversationId) {
        // MySQL 不允许 DELETE 的目标表直接出现在子查询里，套一层派生表绕开（ERROR 1093）
        jdbc.update("""
                DELETE FROM conversation_messages
                WHERE conversation_id = ? AND role = 'assistant'
                  AND seq > (SELECT m FROM (
                             SELECT COALESCE(MAX(seq), 0) AS m FROM conversation_messages
                             WHERE conversation_id = ? AND role = 'user') t)
                """, conversationId, conversationId);
    }

    /** 本地历史一次性导入；返回导入的会话数。 */
    public int importAll(String deviceId, List<ImportConversation> conversations) {
        int imported = 0;
        for (ImportConversation item : conversations) {
            if (item == null || item.messages() == null || item.messages().isEmpty()) continue;
            String title = item.title() == null || item.title().isBlank()
                    ? titleFromFirstUser(item.messages()) : item.title().trim();
            Conversation conversation = create(deviceId, title, item.model());
            if (item.createdAt() != null && item.createdAt() > 0) {
                // 保留旧会话的创建时间；排序仍按 updated_at（导入时统一刷新）
                jdbc.update("UPDATE conversations SET created_at = ? WHERE id = ?",
                        item.createdAt(), conversation.id());
            }
            for (ImportMessage message : item.messages()) {
                if (message == null) continue;
                String role = "assistant".equals(message.role()) ? "assistant" : "user";
                append(conversation.id(), role, message.content(), "", message.images());
            }
            imported++;
        }
        return imported;
    }

    private static String titleFromFirstUser(List<ImportMessage> messages) {
        for (ImportMessage message : messages) {
            if (message != null && "user".equals(message.role())
                    && message.content() != null && !message.content().isBlank()) {
                return titleOf(message.content());
            }
        }
        return "[图片]";
    }

    /** 会话标题：压缩空白后取前 20 个字符。 */
    public static String titleOf(String content) {
        String normalized = content == null ? "" : content.replaceAll("(?U)\\s+", " ").trim();
        if (normalized.isEmpty()) return "[图片]";
        int cps = normalized.codePointCount(0, normalized.length());
        if (cps <= 20) return normalized;
        return normalized.substring(0, normalized.offsetByCodePoints(0, 20));
    }

    private static List<String> parseImages(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        try {
            List<String> values = Json.MAPPER.readValue(raw, STRING_LIST);
            return values == null ? List.of() : List.copyOf(values);
        } catch (Exception e) {
            return List.of();
        }
    }
}
