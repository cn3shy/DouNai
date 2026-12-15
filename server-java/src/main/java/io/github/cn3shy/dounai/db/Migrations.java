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
 * MySQL 8+ 基线迁移：启动时自动建表（幂等，按 schema_version 记录进度）。
 * 前后端分离 / 换库起点，SQLite / PostgreSQL 历史数据不再迁移。
 */
@Component
public class Migrations {
    public static final int SCHEMA_VERSION = 3;

    private final DataSource dataSource;
    private final JdbcTemplate jdbc;

    public Migrations(DataSource dataSource, JdbcTemplate jdbc) {
        this.dataSource = dataSource;
        this.jdbc = jdbc;
    }

    public void migrate() {
        try (Connection conn = dataSource.getConnection()) {
            try (Statement st = conn.createStatement()) {
                st.execute("CREATE TABLE IF NOT EXISTS schema_version (version INT NOT NULL)");
            }

            int current = 0;
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT version FROM schema_version LIMIT 1")) {
                if (rs.next()) current = rs.getInt(1);
            }

            if (current < MIGRATIONS.length) {
                // MySQL 的 DDL 会隐式提交，事务只保证版本号写入的原子性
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
            // v1：MySQL 基线。时间戳一律用 epoch 毫秒（BIGINT），不依赖数据库时区。
            // 长文本（消息正文 / 请求快照 / 图片 data URI）用 LONGTEXT；seq 为自增稳定排序键。
            """
            CREATE TABLE IF NOT EXISTS threads (
              seq                BIGINT AUTO_INCREMENT,
              id                 VARCHAR(64) NOT NULL,
              title              VARCHAR(255) NOT NULL DEFAULT '',
              protocol           VARCHAR(16) NOT NULL,
              model              VARCHAR(255) NOT NULL DEFAULT '',
              fingerprint        VARCHAR(64) NOT NULL DEFAULT '',
              source_ip          VARCHAR(64) NOT NULL DEFAULT '',
              source_ua          VARCHAR(512) NOT NULL DEFAULT '',
              source_client      VARCHAR(128) NOT NULL DEFAULT '',
              source_fingerprint VARCHAR(64) NOT NULL DEFAULT '',
              blacklisted        TINYINT NOT NULL DEFAULT 0,
              origin             VARCHAR(16) NOT NULL DEFAULT 'gateway',
              created_at         BIGINT NOT NULL,
              updated_at         BIGINT NOT NULL,
              PRIMARY KEY (id),
              UNIQUE KEY uk_threads_seq (seq),
              KEY idx_threads_source (source_fingerprint, updated_at),
              KEY idx_threads_blacklisted (blacklisted)
            ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

            CREATE TABLE IF NOT EXISTS messages (
              seq        BIGINT AUTO_INCREMENT,
              id         VARCHAR(64) NOT NULL,
              thread_id  VARCHAR(64) NOT NULL,
              role       VARCHAR(16) NOT NULL,
              content    LONGTEXT NOT NULL,
              source     VARCHAR(32) NOT NULL,
              job_id     VARCHAR(64) NULL,
              created_at BIGINT NOT NULL,
              PRIMARY KEY (id),
              UNIQUE KEY uk_messages_seq (seq),
              KEY idx_messages_thread (thread_id),
              CONSTRAINT fk_messages_thread FOREIGN KEY (thread_id) REFERENCES threads (id) ON DELETE CASCADE
            ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

            CREATE TABLE IF NOT EXISTS jobs (
              id                VARCHAR(64) NOT NULL,
              thread_id         VARCHAR(64) NOT NULL,
              protocol          VARCHAR(16) NOT NULL,
              mode              VARCHAR(16) NOT NULL,
              status            VARCHAR(16) NOT NULL,
              request_json      LONGTEXT NOT NULL,
              reply_content     LONGTEXT NULL,
              deadline_at       BIGINT NOT NULL,
              created_at        BIGINT NOT NULL,
              replied_at        BIGINT NULL,
              via               VARCHAR(128) NULL,
              provider_id       VARCHAR(64) NULL,
              forward_error     TEXT NULL,
              forward_error_at  BIGINT NULL,
              model             VARCHAR(255) NULL,
              input_tokens      BIGINT NULL,
              output_tokens     BIGINT NULL,
              cache_read_tokens BIGINT NULL,
              token_source      VARCHAR(32) NULL,
              PRIMARY KEY (id),
              KEY idx_jobs_thread (thread_id),
              KEY idx_jobs_status (status),
              KEY idx_jobs_created (created_at DESC),
              KEY idx_jobs_protocol_status (protocol, status),
              CONSTRAINT fk_jobs_thread FOREIGN KEY (thread_id) REFERENCES threads (id) ON DELETE CASCADE
            ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

            CREATE TABLE IF NOT EXISTS settings (
              `key`   VARCHAR(64) NOT NULL,
              `value` MEDIUMTEXT NOT NULL,
              PRIMARY KEY (`key`)
            ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

            CREATE TABLE IF NOT EXISTS providers (
              seq          BIGINT AUTO_INCREMENT,
              id           VARCHAR(64) NOT NULL,
              name         VARCHAR(255) NOT NULL,
              base_url     VARCHAR(512) NOT NULL,
              api_key      VARCHAR(512) NOT NULL,
              model        VARCHAR(255) NOT NULL,
              page_visible TINYINT NOT NULL DEFAULT 1,
              display_name VARCHAR(255) NOT NULL DEFAULT '',
              created_at   BIGINT NOT NULL,
              updated_at   BIGINT NOT NULL,
              PRIMARY KEY (id),
              UNIQUE KEY uk_providers_seq (seq),
              UNIQUE KEY uk_providers_name (name)
            ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

            CREATE TABLE IF NOT EXISTS model_prices (
              seq              BIGINT AUTO_INCREMENT,
              id               VARCHAR(64) NOT NULL,
              model            VARCHAR(255) NOT NULL,
              input_per_m      DECIMAL(20, 6) NOT NULL,
              output_per_m     DECIMAL(20, 6) NOT NULL,
              cache_read_per_m DECIMAL(20, 6) NOT NULL,
              currency         VARCHAR(8) NOT NULL DEFAULT 'CNY',
              created_at       BIGINT NOT NULL,
              updated_at       BIGINT NOT NULL,
              PRIMARY KEY (id),
              UNIQUE KEY uk_model_prices_seq (seq),
              UNIQUE KEY uk_model_prices_model (model)
            ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

            CREATE TABLE IF NOT EXISTS conversations (
              id         VARCHAR(64) NOT NULL,
              device_id  VARCHAR(64) NOT NULL,
              title      VARCHAR(512) NOT NULL DEFAULT '',
              model      VARCHAR(255) NOT NULL DEFAULT '',
              created_at BIGINT NOT NULL,
              updated_at BIGINT NOT NULL,
              PRIMARY KEY (id),
              KEY idx_conversations_device (device_id, updated_at DESC)
            ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

            CREATE TABLE IF NOT EXISTS conversation_messages (
              seq             BIGINT AUTO_INCREMENT,
              id              VARCHAR(64) NOT NULL,
              conversation_id VARCHAR(64) NOT NULL,
              role            VARCHAR(16) NOT NULL,
              content         LONGTEXT NOT NULL,
              reasoning       LONGTEXT NOT NULL,
              images          LONGTEXT NOT NULL,
              created_at      BIGINT NOT NULL,
              PRIMARY KEY (id),
              UNIQUE KEY uk_conversation_messages_seq (seq),
              KEY idx_conversation_messages_conv (conversation_id, created_at, seq),
              CONSTRAINT fk_conversation_messages_conv
                FOREIGN KEY (conversation_id) REFERENCES conversations (id) ON DELETE CASCADE
            ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

            CREATE TABLE IF NOT EXISTS device_memory (
              device_id  VARCHAR(64) NOT NULL,
              profile    LONGTEXT NOT NULL,
              updated_at BIGINT NOT NULL,
              PRIMARY KEY (device_id)
            ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
            """,

            // v2：ShyID 登录接入。chat_users 以 ShyID sub（guid）为主键，
            // 会话 / 记忆的 device_id 列在登录后统一改写为 sub 做归属。
            """
            CREATE TABLE IF NOT EXISTS chat_users (
              sub        VARCHAR(64) NOT NULL,
              username   VARCHAR(64) NOT NULL DEFAULT '',
              nickname   VARCHAR(64) NOT NULL DEFAULT '',
              avatar_url VARCHAR(512) NOT NULL DEFAULT '',
              email      VARCHAR(255) NOT NULL DEFAULT '',
              created_at BIGINT NOT NULL,
              updated_at BIGINT NOT NULL,
              PRIMARY KEY (sub)
            ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

            CREATE TABLE IF NOT EXISTS chat_device_bindings (
              device_id VARCHAR(64) NOT NULL,
              sub       VARCHAR(64) NOT NULL,
              bound_at  BIGINT NOT NULL,
              PRIMARY KEY (device_id)
            ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
            """,

            // v3：保存 ShyID 应用内身份，用于 DouNai 后场免密码访问。
            """
            ALTER TABLE chat_users
              ADD COLUMN shyid_roles VARCHAR(255) NOT NULL DEFAULT 'USER';
            """,
    };
}
