package io.github.cn3shy.dounai.core;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** 匿名设备的长期记忆画像（跨会话注入 system prompt）。 */
@Service
public class MemoryStore {
    /** 注入原文太长会挤占上下文；超出截断。 */
    static final int MAX_PROFILE_CHARS = 2000;

    private final JdbcTemplate jdbc;

    public MemoryStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 设备画像；没有则返回空串。 */
    public String profile(String deviceId) {
        if (deviceId == null || deviceId.isEmpty()) return "";
        List<String> rows = jdbc.query(
                "SELECT profile FROM device_memory WHERE device_id = ?",
                (rs, i) -> rs.getString(1), deviceId);
        if (rows.isEmpty() || rows.get(0) == null) return "";
        return truncate(rows.get(0).trim());
    }

    /** 保存画像；空内容等于清除。 */
    public void save(String deviceId, String profile) {
        if (deviceId == null || deviceId.isEmpty()) return;
        String value = truncate(profile == null ? "" : profile.trim());
        if (value.isEmpty()) {
            jdbc.update("DELETE FROM device_memory WHERE device_id = ?", deviceId);
            return;
        }
        boolean exists = jdbc.queryForObject("SELECT COUNT(*) FROM device_memory WHERE device_id = ?",
                Integer.class, deviceId) > 0;
        long now = System.currentTimeMillis();
        if (exists) {
            jdbc.update("UPDATE device_memory SET profile = ?, updated_at = ? WHERE device_id = ?",
                    value, now, deviceId);
        } else {
            jdbc.update("INSERT INTO device_memory (device_id, profile, updated_at) VALUES (?, ?, ?)",
                    deviceId, value, now);
        }
    }

    public void clear(String deviceId) {
        if (deviceId == null || deviceId.isEmpty()) return;
        jdbc.update("DELETE FROM device_memory WHERE device_id = ?", deviceId);
    }

    private static String truncate(String value) {
        if (value.length() <= MAX_PROFILE_CHARS) return value;
        return value.substring(0, MAX_PROFILE_CHARS);
    }
}
