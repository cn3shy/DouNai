package io.github.cn3shy.dounai.db;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import javax.sql.DataSource;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * PostgreSQL 基线迁移。SQLite 版本的历史迁移不再回放：
 * 旧的 SQLite 数据由 {@link SqliteImporter} 一次性导入到本 schema。
 */
@Component
public class Migrations {
    public static final int SCHEMA_VERSION = 8;

    private final DataSource dataSource;
    private final JdbcTemplate jdbc;

    public Migrations(DataSource dataSource, JdbcTemplate jdbc) {
        this.dataSource = dataSource;
        this.jdbc = jdbc;
    }

    public void migrate() {
        try (Connection conn = dataSource.getConnection()) {
            try (Statement st = conn.createStatement()) {
                st.execute("CREATE TABLE IF NOT EXISTS schema_version (version INTEGER NOT NULL)");
            }

            int current = 0;
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT version FROM schema_version LIMIT 1")) {
                if (rs.next()) current = rs.getInt(1);
            }

            if (current < MIGRATIONS.length) {
                conn.setAutoCommit(false);
                try (Statement st = conn.createStatement()) {
                    for (int i = current; i < MIGRATIONS.length; i++) {
                        for (String sql : statements(MIGRATIONS[i])) {
                            st.execute(sql);
                        }
                    }
                    st.execute("DELETE FROM schema_version");
                    st.execute("INSERT INTO schema_version (version) VALUES (" + MIGRATIONS.length + ")");
                    conn.commit();
                } catch (Exception e) {
                    conn.rollback();
                    throw e;
                } finally {
                    conn.setAutoCommit(true);
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("数据库迁移失败", e);
        }

        // 重启语义：在途请求随进程消失，遗留 pending 一律标记 dropped，避免监控里永远挂着"进行中"
        jdbc.update("UPDATE jobs SET status = 'dropped' WHERE status = 'pending'");
    }

    static List<String> statements(String sql) {
        StringBuilder cleaned = new StringBuilder();
        for (String line : sql.split("\n")) {
            if (line.stripLeading().startsWith("--")) continue;
            cleaned.append(line).append('\n');
        }
        List<String> out = new ArrayList<>();
        for (String part : cleaned.toString().split(";")) {
            if (!part.isBlank()) out.add(part.trim());
        }
        return out;
    }

    static final String[] MIGRATIONS = {
            """
            CREATE TABLE IF NOT EXISTS threads (
              seq                BIGSERIAL UNIQUE,
              id                 TEXT PRIMARY KEY,
              title              TEXT NOT NULL DEFAULT '',
              protocol           TEXT NOT NULL,
              model              TEXT NOT NULL DEFAULT '',
              fingerprint        TEXT NOT NULL DEFAULT '',
              source_ip          TEXT NOT NULL DEFAULT '',
              source_ua          TEXT NOT NULL DEFAULT '',
              source_client      TEXT NOT NULL DEFAULT '',
              source_fingerprint TEXT NOT NULL DEFAULT '',
              blacklisted        INTEGER NOT NULL DEFAULT 0,
              created_at         BIGINT NOT NULL,
              updated_at         BIGINT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS messages (
              seq        BIGSERIAL UNIQUE,
              id         TEXT PRIMARY KEY,
              thread_id  TEXT NOT NULL REFERENCES threads(id) ON DELETE CASCADE,
              role       TEXT NOT NULL,
              content    TEXT NOT NULL,
              source     TEXT NOT NULL,
              job_id     TEXT,
              created_at BIGINT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS jobs (
              id              TEXT PRIMARY KEY,
              thread_id       TEXT NOT NULL REFERENCES threads(id) ON DELETE CASCADE,
              protocol        TEXT NOT NULL,
              mode            TEXT NOT NULL,
              status          TEXT NOT NULL,
              request_json    TEXT NOT NULL,
              reply_content   TEXT,
              deadline_at     BIGINT NOT NULL,
              created_at      BIGINT NOT NULL,
              replied_at      BIGINT,
              via             TEXT,
              provider_id     TEXT,
              forward_error   TEXT,
              forward_error_at BIGINT
            );

            CREATE TABLE IF NOT EXISTS settings (
              key   TEXT PRIMARY KEY,
              value TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS providers (
              seq        BIGSERIAL UNIQUE,
              id         TEXT PRIMARY KEY,
              name       TEXT NOT NULL UNIQUE,
              base_url   TEXT NOT NULL,
              api_key    TEXT NOT NULL,
              model      TEXT NOT NULL,
              created_at BIGINT NOT NULL,
              updated_at BIGINT NOT NULL
            );

            CREATE INDEX IF NOT EXISTS idx_threads_source      ON threads(source_fingerprint, updated_at);
            CREATE INDEX IF NOT EXISTS idx_threads_blacklisted ON threads(blacklisted);
            CREATE INDEX IF NOT EXISTS idx_messages_thread     ON messages(thread_id);
            CREATE INDEX IF NOT EXISTS idx_jobs_thread         ON jobs(thread_id);
            CREATE INDEX IF NOT EXISTS idx_jobs_status         ON jobs(status);
            """,

            """
            CREATE INDEX IF NOT EXISTS idx_jobs_created         ON jobs(created_at DESC);
            CREATE INDEX IF NOT EXISTS idx_jobs_protocol_status ON jobs(protocol, status);
            """,

            // v3：用量采集 —— jobs 记录 token 消耗与计费模型；model_prices 为可配置模型单价表。
            // 旧数据的 token 字段保持 NULL，用量统计自动不计入。
            """
            ALTER TABLE jobs ADD COLUMN model TEXT;
            ALTER TABLE jobs ADD COLUMN input_tokens BIGINT;
            ALTER TABLE jobs ADD COLUMN output_tokens BIGINT;
            ALTER TABLE jobs ADD COLUMN cache_read_tokens BIGINT;
            ALTER TABLE jobs ADD COLUMN token_source TEXT;

            CREATE TABLE IF NOT EXISTS model_prices (
              seq              BIGSERIAL UNIQUE,
              id               TEXT PRIMARY KEY,
              model            TEXT NOT NULL UNIQUE,
              input_per_m      NUMERIC NOT NULL,
              output_per_m     NUMERIC NOT NULL,
              cache_read_per_m NUMERIC NOT NULL,
              currency         TEXT NOT NULL DEFAULT 'CNY',
              created_at       BIGINT NOT NULL,
              updated_at       BIGINT NOT NULL
            );
            """,

            // v4：人工回复下线，豆奶页直连厂商。
            // providers.page_visible：该厂商是否对豆奶页开放（公开别名）。默认 1 让存量部署升级后
            // 行为不中断；紧接着把"当前自动转发厂商"之外的厂商置 0，避免升级后一次性公开所有历史厂商。
            // settings.auto_forward_provider_id 原地改义为"默认厂商"（键名不变，存量配置直接沿用）；
            // auto_forward_enabled / model_name 随人工转发一起废弃。
            """
            ALTER TABLE providers ADD COLUMN page_visible INTEGER NOT NULL DEFAULT 1;

            UPDATE providers SET page_visible = 0
            WHERE NOT EXISTS (
              SELECT 1 FROM settings
              WHERE settings.key = 'auto_forward_provider_id' AND settings.value = providers.id
            );

            DELETE FROM settings WHERE key IN ('auto_forward_enabled', 'model_name');
            """,

            // v5：豆奶页会话上服务端（匿名设备标识隔离，不做账号体系）。
            // images 存 data URI 的 JSON 数组；reasoning 存思考过程，刷新后仍可折叠展示。
            """
            CREATE TABLE IF NOT EXISTS conversations (
              id         TEXT PRIMARY KEY,
              device_id  TEXT NOT NULL,
              title      TEXT NOT NULL DEFAULT '',
              model      TEXT NOT NULL DEFAULT '',
              created_at BIGINT NOT NULL,
              updated_at BIGINT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS conversation_messages (
              seq             BIGSERIAL UNIQUE,
              id              TEXT PRIMARY KEY,
              conversation_id TEXT NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
              role            TEXT NOT NULL,
              content         TEXT NOT NULL,
              reasoning       TEXT NOT NULL DEFAULT '',
              images          TEXT NOT NULL DEFAULT '[]',
              created_at      BIGINT NOT NULL
            );

            CREATE INDEX IF NOT EXISTS idx_conversations_device
              ON conversations(device_id, updated_at DESC);
            CREATE INDEX IF NOT EXISTS idx_conversation_messages_conv
              ON conversation_messages(conversation_id, created_at, seq);
            """,

            // v6：长期记忆（按匿名设备标识隔离，跨会话注入 system prompt）
            """
            CREATE TABLE IF NOT EXISTS device_memory (
              device_id  TEXT PRIMARY KEY,
              profile    TEXT NOT NULL DEFAULT '',
              updated_at BIGINT NOT NULL
            );
            """,

            // v7：厂商前端展示名。留空时回落到公开别名；不参与路由。
            """
            ALTER TABLE providers ADD COLUMN display_name TEXT NOT NULL DEFAULT '';
            """,

            // v8：会话来源（豆奶页 / 网关），供操作台单页工作区筛选。
            // 存量豆奶会话按默认来源名回填；之后由 DounaiController 写入 page。
            """
            ALTER TABLE threads ADD COLUMN origin TEXT NOT NULL DEFAULT 'gateway';
            UPDATE threads SET origin = 'page' WHERE source_client = '豆奶';
            """,
    };
}
