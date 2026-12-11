# Dounai · Spring Boot 后端

JDK 21 / Spring Boot 3.5 实现。前后端分离：后端只提供 API（网关 + 操作台 + 豆奶页接口），原生 TLS；前端产物由独立静态服务托管，MySQL 8+ 存储。

## 端口

| 场景 | `PORT` | `HTTP_PORT` |
| --- | --- | --- |
| TLS 关闭（本地 / 内网） | 明文主端口，默认 `8088` | 忽略 |
| TLS 开启（线上） | HTTPS 主端口，容器内 `8443` | 明文辅助口，容器内 `8088` |

明文辅助口只做四件事：`/healthz`、`/.well-known/acme-challenge/**`、其余请求 308 跳转到 HTTPS、以及豆奶页 `/api/chat` 对网关的进程内自调用（本机回环不跳转，避免自签证书问题）。相关代码：`config/PlainHttpConfig`、`config/DounaiServerPorts`、`web/HttpsRedirectFilter`。

## 技术栈

- Java 21（虚拟线程）
- Spring Boot 3.5 / Spring MVC
- MySQL 8+（`mysql-connector-j` + HikariCP 连接池）
- `java.net.http.HttpClient` 调用 OpenAI 兼容上游
- BouncyCastle SCrypt（管理员密码哈希）
- JUnit 5 + Spring Boot Test（数据库集成测试暂不针对 MySQL 跑，仅保留无 DB 依赖的单元测试）

## 构建与测试

```bash
mvn test                      # 单元测试（不依赖数据库）
mvn -DskipTests package       # 产物 target/dounai-server.jar（纯 API，不含前端）
```

前端在 `../dounai` 独立构建与部署，与后端通过 HTTP API 交互（同源反代零配置；跨站部署配置 `DOUNAI_CORS_ALLOWED_ORIGINS`）。

## 运行

```bash
java -jar target/dounai-server.jar
# API    http://localhost:8088         （TLS 开启时 https://localhost:8443）
# 前端    dounai/dist 交给任意静态服务器（开发期 pnpm -C ../dounai dev）
# 健康检查 GET /healthz（始终走明文口）
```

`.env` 放在工作目录下会被自动加载（`spring.config.import`），环境变量优先级更高。完整变量见仓库根目录 `.env.example`。

## 配置（`dounai.*`）

| 变量 | 默认 | 说明 |
| --- | --- | --- |
| `PORT` | `8088` | 主端口（TLS 开启时为 HTTPS） |
| `HOST` | `0.0.0.0` | 监听地址 |
| `SSL_ENABLED` | `false` | 原生 TLS 开关 |
| `SSL_KEY_STORE` / `SSL_KEY_STORE_PASSWORD` / `SSL_KEY_STORE_TYPE` | — | PKCS12 keystore；TLS 开启时必填 |
| `HTTP_PORT` | `0` | TLS 开启时的明文辅助口；0 = 不挂 |
| `DB_URL` / `DB_USER` / `DB_PASSWORD` | — | MySQL 8+ |
| `DB_POOL_SIZE` / `DB_POOL_MIN_IDLE` | `10` / `2` | 连接池 |
| `ADMIN_PASSWORD` | 随机生成并打印 | 仅首次播种 |
| `CALLER_KEY` | 随机生成并打印 | 仅首次播种 |
| `DEFAULT_TIMEOUT_MS` | `180000` | 挂起超时 |
| `MODEL_NAME` | `dounai` | `/v1/models` 展示名 |
| `NEW_THREAD_LIMIT` / `NEW_THREAD_WINDOW_MS` | `5` / `60000` | 同 IP 新建会话限流；0 关闭 |
| `SSE_PING_MS` / `HUB_PING_MS` / `TYPEWRITER_TICK_MS` | `15000` / `20000` / `25` | 流式节奏 |
| `DOUNAI_PAGE_CALLER` | `豆奶` | 豆奶在操作台显示的来源名（`X-Dounai-Caller`） |
| `DOUNAI_PAGE_SYSTEM_PROMPT` | 内置人设 | 覆盖 `resources/dounai/system-prompt.txt` |
| `DOUNAI_PAGE_UPSTREAM_BASE_URL` | `http://127.0.0.1:<明文口>/v1` | 豆奶转发目标 |

## 目录

```
config/      配置绑定、启动引导（Bootstrap）、明文连接器（PlainHttpConfig）
core/        转发编排、上游客户端（ProviderClient）、会话/用量存储
db/          迁移（MySQL 基线）
protocol/    OpenAI / Anthropic 协议解析与渲染
web/         控制器、鉴权、CORS、HTTPS 跳转
```

## 豆奶人设

人设只存在后端：`resources/dounai/system-prompt.txt`（或 `DOUNAI_PAGE_SYSTEM_PROMPT`）。`DounaiController` 在 `/api/chat` 里丢弃客户端传来的任何 system/developer 消息，把人设作为 system 消息注入后再转给网关；网关落库的 `request_json` 带着它，人工回复和 AI 自动转发两条路径都会原样带给上游厂商。前端只发 user/assistant 消息。

## 数据库

- MySQL 8+；启动时自动建表（`db/Migrations` 基线迁移）；时间戳统一 `BIGINT`，`seq` 自增稳定排序
- 启动时把遗留 `pending` Job 标记为 `dropped`（重启语义一致）
- 敏感词词库与开关存放在 `settings` 表，操作台设置页可改，最多 5 秒生效
