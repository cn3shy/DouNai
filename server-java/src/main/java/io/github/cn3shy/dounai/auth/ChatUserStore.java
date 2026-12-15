package io.github.cn3shy.dounai.auth;

import java.time.Instant;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 豆奶聊天用户表（chat_users，主键 = ShyID sub/guid）。
 * 登录成功后把匿名设备的会话与长期记忆一次性迁移到用户名下（chat_device_bindings 防重复转移）。
 */
@Service
public class ChatUserStore {

    public record ChatUser(String sub, String username, String nickname, String avatarUrl,
                           String roles) {
        public boolean isAdmin() {
            if (roles == null || roles.isBlank()) return false;
            for (String role : roles.split(",")) {
                String value = role.trim().toUpperCase();
                if ("OWNER".equals(value) || "ADMIN".equals(value)) return true;
            }
            return false;
        }
    }

    private final JdbcTemplate jdbc;

    public ChatUserStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public ChatUser upsert(String sub, String username, String nickname, String avatarUrl,
                           String email, String roles) {
        long now = System.currentTimeMillis();
        String normalizedRoles = roles == null || roles.isBlank() ? "USER" : roles;
        jdbc.update("""
                INSERT INTO chat_users (sub, username, nickname, avatar_url, email, shyid_roles, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE
                  username = VALUES(username),
                  nickname = VALUES(nickname),
                  avatar_url = VALUES(avatar_url),
                  email = VALUES(email),
                  shyid_roles = VALUES(shyid_roles),
                  updated_at = VALUES(updated_at)
                """, sub, nullToEmpty(username), nullToEmpty(nickname), nullToEmpty(avatarUrl),
                nullToEmpty(email), normalizedRoles, now, now);
        return findBySub(sub);
    }

    public ChatUser findBySub(String sub) {
        var rows = jdbc.queryForList(
                "SELECT sub, username, nickname, avatar_url, shyid_roles FROM chat_users WHERE sub = ?", sub);
        if (rows.isEmpty()) return null;
        Map<String, Object> row = rows.get(0);
        return new ChatUser(
                String.valueOf(row.get("sub")),
                String.valueOf(row.getOrDefault("username", "")),
                String.valueOf(row.getOrDefault("nickname", "")),
                String.valueOf(row.getOrDefault("avatar_url", "")),
                String.valueOf(row.getOrDefault("shyid_roles", "USER")));
    }

    /**
     * 把匿名设备的历史会话与长期记忆迁移到当前登录用户名下。
     * 设备已绑定给其他账号时跳过，避免共享设备被反复转移。
     */
    public void bindDevice(String deviceId, String sub) {
        if (deviceId == null || deviceId.isBlank() || deviceId.equals(sub)) return;
        var bound = jdbc.queryForList("SELECT sub FROM chat_device_bindings WHERE device_id = ?", deviceId);
        if (!bound.isEmpty()) {
            String owner = String.valueOf(bound.get(0).get("sub"));
            if (!owner.equals(sub)) return;
        } else {
            jdbc.update("INSERT INTO chat_device_bindings (device_id, sub, bound_at) VALUES (?, ?, ?)",
                    deviceId, sub, Instant.now().toEpochMilli());
        }
        jdbc.update("UPDATE conversations SET device_id = ? WHERE device_id = ?", sub, deviceId);
        Integer memoryRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM device_memory WHERE device_id = ?", Integer.class, sub);
        if (memoryRows != null && memoryRows > 0) {
            jdbc.update("DELETE FROM device_memory WHERE device_id = ?", deviceId);
        } else {
            jdbc.update("UPDATE device_memory SET device_id = ? WHERE device_id = ?", sub, deviceId);
        }
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
