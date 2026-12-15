# Dounai · 单一入口的个人 Agent

对外是一个 **OpenAI / Anthropic 双协议兼容**的大模型 API 网关：请求按模型别名路由到管理员配置的厂商（DeepSeek、通义千问、GLM 等），流式直连透传。没有队列、没有人工等待——配好厂商，它就一直在线。

同时内置**豆奶**——一个公开的访客聊天页（前端独立部署）：服务端已注入人设并持有厂商 Key，访客无需填写 API Key。

安全边界：**厂商 Key 永不下发给浏览器**。模型对外只以「公开别名」出现，真实上游模型名、接口地址与 Key 不出服务端。

## 架构

前后端分离 + MySQL 8+ 存储，无消息队列、无强制反向代理：

| 路径 | 内容 |
| --- | --- |
| `/v1/**` | OpenAI / Anthropic 协议网关（`/v1/chat/completions`、`/v1/messages`） |
| `/admin/api/**` | 操作台接口 |
| `/api/chat`、`/api/config` | 豆奶页接口（服务端直连厂商，浏览器看不到 Key） |
| `/api/conversations` | 豆奶页服务端会话（匿名设备 Cookie 隔离） |
| `/healthz` | 健康检查 |

- 后端：Spring Boot 3.5 / JDK 21 / MyBatis-Plus / MySQL，见 `server-java/`
- 前端：Vite + Vue 3 + TypeScript，一次构建产出豆奶页（`index.html`）与操作台（`admin.html`）两个页面，见 `dounai/`
- TLS：后端原生支持（PKCS12）；前端静态服务由其托管层负责

部署与运维见 [deploy.md](deploy.md)。

## 功能

- **双协议兼容**：OpenAI 与 Anthropic 协议均可接入，流式/非流式；Cherry Studio、ChatBox、LobeChat、官方 SDK、Claude Code 等直接对接
- **按模型别名路由**：每个厂商配一个对外公开别名，请求里的 `model` 命中别名即路由到对应厂商；未命中回落默认厂商
- **直连流式转发**：上游流式实时透传，思考过程（`reasoning_content` / Anthropic thinking 块）原样透传；15 秒 SSE 心跳防断流
- **全局 Key + 来源标记**：所有调用方共用一个 Key，凭自报身份头或 IP + User-Agent 识别调用来源
- **操作台**：厂商管理（别名、Key 打码、豆奶页开放开关）、请求监控（分页 + 多维过滤，5 秒自动刷新）、用量统计（token / 缓存命中 / 花费估算）、会话记录浏览与拉黑、模型单价表、设置页
- **会话归并**：多轮请求自动归并成一条会话线，按来源隔离；拉黑会话在入口直接拒绝
- **敏感词屏蔽**：公开入口最新一条用户消息命中词库时直接不回复，不请求上游、不消耗 token
- **公开页频率限制**：按 IP 每分钟消息条数上限，挡脚本刷 token
- **豆奶聊天页**：Markdown 渲染、流式输出、思考过程折叠、图片消息（自动压缩、仅近 2 轮发给模型）、模型选择器只列出「对豆奶页开放」的厂商
- **长期记忆**：每轮回复后异步压缩用户画像，跨会话注入 system prompt（按匿名设备隔离，可开关）
- **联网搜索**：接入自托管 SearXNG 时，模型可调用 `web_search` 工具回填搜索结果（可选功能）

## ShyID 登录（未登录禁止聊天）

豆奶聊天页已接入 ShyID 统一身份：未登录访客不能发起对话。

- 登录流程：`/api/auth/login` → ShyID 授权页（授权码 + PKCE）→ `/api/auth/callback` 建立会话
- 强制登录：`/api/chat`、`/api/conversations` 全部校验会话 Cookie，未登录返回 401
- 用户隔离：会话与长期记忆按 ShyID 用户 ID（guid）隔离；首次登录自动把旧匿名设备的历史迁移到该用户名下
- 网关 `/v1/**` 不受登录墙影响（仍按 `CALLER_KEY` 鉴权）

配置见 `.env.example` 的 `SHYID_*` 段：在 ShyID 开发者工作台为 Dounai 创建 WEB 客户端，
redirect_uri 填 `https://<豆奶域名>/api/auth/callback`，scope 勾选 `openid` + `profile`。
## 目录

```
dounai/        前端工程（豆奶页 src/ + 操作台 admin/）
server-java/   Spring Boot 后端（API 网关 + 存储）
deploy.md      部署指南
.env.example   环境变量说明
```

## 隐私说明

所有调用方内容（含 system 提示词）都会**完整落库并呈现给操作台管理员**。把它提供给别人使用时，请确保对方知晓这一点。

这些内容还会被发送到所配置的第三方厂商；是否使用、发往哪家，由管理员决定。
