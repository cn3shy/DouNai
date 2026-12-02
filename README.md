# Dounai · 人肉大模型网关

对外是一个 **OpenAI / Anthropic 双协议兼容** 的大模型 API；实际上每个请求都会实时推送到网页操作台，由你（人类）撰写回复，再按协议格式（含流式 SSE）原样返回给调用方。操作台本身也是个聊天窗口，不经过 API 就能直接收发消息。

同一个 Java 进程还托管着**豆奶**——一个独立的访客聊天页，服务端已固定接入本网关，访客无需填写 API Key。

- 接口参考（全部 HTTP 端点、SSE 事件、错误格式）：`docs/protocol.md`

## 运行形态：单进程全栈

一个 Spring Boot 进程、一个 jar、一个容器，没有 nginx：

| 路径 | 内容 |
| --- | --- |
| `/` | 豆奶聊天页（`index.html`） |
| `/admin` | 操作台（`admin.html`） |
| `/v1/**` | OpenAI / Anthropic 协议网关 |
| `/admin/api/**` | 操作台接口 |
| `/api/chat`、`/api/config` | 豆奶页同源接口（服务端注入 Key 转发到网关） |
| `/healthz` | 健康检查 |

- 后端：Spring Boot 3.5 / JDK 21，代码在 `server-java/`
- 前端：`dounai/` 是唯一的 Vite + Vue 3 + TypeScript 工程，一次构建产出**豆奶页**与**操作台**两个页面，依赖 pnpm 管理
- 前端产物 `dounai/dist` 在 `mvn package` 时一并打进 jar（`classpath:dounai/dist`）；工作目录下若存在 `dounai/dist` 则优先使用，前端单独更新不必重打包
- TLS 由 Spring Boot 原生提供（PKCS12 keystore），不需要任何反向代理
- PostgreSQL 存储，启动时自动建表

```
Containerfile          全栈镜像：node 构建前端 → maven 编译 jar → JRE 21 运行层
podman-compose.yml     dounai + postgres，数据落 ./data
.env.example           环境变量说明
dounai/                前端工程（豆奶页 src/ + 操作台 admin/）
server-java/           Spring Boot 后端
docs/                  设计文档与协议参考
```

## 功能

- **双协议兼容**：`POST /v1/chat/completions`（OpenAI）与 `POST /v1/messages`（Anthropic），流式/非流式均可；Cherry Studio、ChatBox、LobeChat、官方 SDK、Claude Code 等直接接入
- **操作台**：SSE 实时推送新请求（≤1 秒）、桌面通知 + 提示音、倒计时、重复请求提示、Markdown 输入与代码高亮渲染、手机浏览器可用
- **唯一全局 Key + 来源标记**：所有调用方共用一个 Key，用请求来源区分"谁在说话"；来源优先取调用方自报的身份头 `X-Dounai-Caller`（旧名 `X-ChatShy-Caller` 仍兼容），没带则回落到 IP + User-Agent 识别出的客户端名
- **请求监控**：操作台独立页面，分页查看所有请求的参数记录，支持按状态/协议/关键词过滤，5 秒自动刷新
- **删除会话**：悬停任意会话即可单条删除；进入「批量管理」可多选批量删除，消息与请求记录一并清除
- **敏感词屏蔽**：豆奶公开入口的最新一条用户消息命中词库时直接不回复——不请求上游、不建会话、不消耗 token；词库和开关可在操作台设置页维护
- **流式打字机**：流式模式下人工回复按字素切片、逐帧下发；AI 转发的回复不走打字机，直接实时透传上游增量
- **请求挂起 + 可配置超时**：默认 180 秒；超时返回各协议标准错误体
- **第三方 AI 转发**：可配置多个 OpenAI 兼容厂商。对每个待回复请求可手动选择厂商「AI 回复」；「AI 自动转发」开关开启后服务端自动回复所有新请求——操作台关掉也继续生效
- **会话归并**：多轮请求自动归并成一条会话线，按来源隔离；超时后补的回复只存档并标注"未送达"
- **豆奶页面**：独立访客聊天页，Markdown 渲染、流式输出、历史会话存本地、思考过程折叠
- **豆奶图片消息**：聊天页支持上传 / 粘贴 / 拖入图片（PNG / JPG / WebP，每条最多 3 张，本地自动压缩到长边 1568px）；图片 Blob 存浏览器 IndexedDB；**只有最近 2 轮用户消息里的图片会发给模型**，更早的替换成 `[图片]` 占位，防止会话越长 token 越爆。要求自动转发配置的厂商是视觉模型；AI 转发失败时豆奶页立刻收到失败原因，不会挂到超时

## 本地开发

后端测试使用 embedded PostgreSQL（Zonky），无需本机安装 PostgreSQL 或 Docker；首次运行会下载 PostgreSQL 二进制。

```bash
# 前端（需要 Node 22 + pnpm 12）
pnpm -C dounai install
pnpm -C dounai build      # 产物 dounai/dist/
pnpm -C dounai dev        # http://localhost:5174，/api 与 /admin/api 自动代理到 8088

# 后端（需要 JDK 21）
cd server-java
mvn test                  # 单元 + 集成测试（自动启动 embedded PostgreSQL）
mvn -DskipTests package   # 产物 target/dounai-server.jar，已包含上一步构建的前端
```

运行（在仓库根目录，可读到 `.env` 与 `dounai/dist`）：

```bash
java -jar server-java/target/dounai-server.jar
# 豆奶 http://localhost:8088 ；操作台 http://localhost:8088/admin
```

## 使用

### 操作台

打开 `http://localhost:8088/admin`，用管理员密码登录：

- 左侧：会话列表。未回复的置顶、红点、剩余秒数倒计时；每条显示请求来源（名字/客户端 + IP），悬停行首可删除
- 右侧：对话视图 + 底部输入框（Enter 发送，Shift+Enter 换行，支持 Markdown）
- ⚙ 设置页：查看/复制/重新生成全局调用方 Key、一键复制接入配置、管理 AI 厂商、改默认超时、模型名、管理员密码、通知开关
- 侧边栏：「AI 自动转发」开关 + 厂商下拉
- 待回复条：选择厂商后点「AI 回复」，由该厂商直接回答调用方；AI 生成的回复在消息上标注 `AI · 厂商名`

> 删除会话时，若那条会话还有挂起中的请求，调用方会立刻收到超时错误。

> 不同调用方的会话按来源指纹隔离。给每个调用方配 `X-Dounai-Caller` 身份头可彻底固定来源，见 `docs/protocol.md`。

### 调用方接入

Key 从操作台 ⚙ 设置 →「调用方 Key」复制，所有调用方共用。

OpenAI 协议（Python SDK 示例）：

```python
from openai import OpenAI
client = OpenAI(base_url="https://你的域名/v1", api_key="sk-dounai-...")
resp = client.chat.completions.create(
    model="dounai",  # 任意名称都会原样回显
    messages=[{"role": "user", "content": "在吗"}],
)
```

Anthropic 协议（Claude Code 等）：

```bash
export ANTHROPIC_BASE_URL="https://你的域名"   # 不要以 /v1 结尾
export ANTHROPIC_API_KEY="sk-dounai-..."      # 或 ANTHROPIC_AUTH_TOKEN
```

- 鉴权同时接受 `x-api-key` 与 `Authorization: Bearer`
- `POST /v1/messages/count_tokens`、`/api/hello` 探测、遥测路径均已实现（遥测一律 200，避免客户端重试风暴）
- 等待真人回复不会断流：网关建流后每 15 秒发 ping，Claude Code 默认 5 分钟空闲看门狗不会触发

完整端点列表、SSE 事件序列与错误格式见 `docs/protocol.md`。

### AI 厂商转发（可选）

在 ⚙ 设置 →「AI 厂商转发」里添加配置：名称、Base URL、模型名、API Key。只支持 OpenAI 兼容的 `/chat/completions` 接口：

| 厂商 | Base URL | 模型名示例 |
|---|---|---|
| DeepSeek | `https://api.deepseek.com/v1` | `deepseek-chat` |
| 通义千问 | `https://dashscope.aliyuncs.com/compatible-mode/v1` | `qwen-plus` |
| GLM | `https://open.bigmodel.cn/api/paas/v4` | `glm-4-flash` |
| 其他 | 任意 OpenAI 兼容端点（如本地 Ollama / vLLM） | 按厂商文档 |

- **手动**：待回复条选择厂商 → 点「AI 回复」
- **自动**：侧边栏打开「AI 自动转发」并选好厂商，之后所有新请求自动由该厂商回答
- 上游使用配置里填的模型名，调用方请求里的 `model` 只用于回显；不自动重试、不自动切换厂商
- 调用方要流式时，转发也走上游流式接口并实时透传增量
- 自动转发失败（Key 错、限流、超时等）时请求留在待回复列表，显示失败原因，可随时人工接管
- 上游 Key 明文存在 PostgreSQL，管理端接口只回显末四位；编辑时留空表示沿用旧 Key
- ⚠️ 开启转发后，调用方的对话内容（含 system 提示词）会被发送到所配置的第三方厂商
- Base URL 填到 `/chat/completions` 之前的那一段。不要把 Base URL 指回 Dounai 自己（会造成递归转发）

## 部署（Podman Compose，唯一支持的部署方式）

两个容器：`dounai`（全栈镜像）+ `postgres`。镜像推到 Docker Hub（`docker.io/cn3shy/dounai`），服务器只做拉取，不需要 Maven / Node。

仓库有两个 workflow，职责分开：

- **ci**：`push main` / PR 自动跑测试（前端构建 + JUnit），不产镜像
- **image**：只能手动触发。Actions 页面左侧选 `image` → `Run workflow` → 选 `main` 分支运行，构建并推送镜像

CI 需要仓库 Secrets：`DOCKERHUB_USERNAME`（Docker Hub 用户名）和 `DOCKERHUB_TOKEN`（Access Token，权限 Read & Write）。用户名不是 `cn3shy` 时，除了改这两处 Secrets，还要在服务器 `.env` 里设 `DOUNAI_IMAGE=docker.io/<你的用户名>/dounai`。

### 1. 准备

```bash
git clone https://github.com/cn3shy/DouNai.git && cd DouNai
cp .env.example .env        # 至少改 DB_PASSWORD；TLS 密码见下一步
mkdir -p data/certs
```

镜像仓库设为 public 时，服务器拉取无需登录。设为 private 时需要先登录一次（密码填 Docker Hub **Access Token**，不是账号密码）：

```bash
echo "<Docker Hub Access Token，Read & Write 权限>" | podman login docker.io -u <Docker Hub 用户名> --password-stdin
```

注意两点：Docker Hub 免费账号只允许 1 个 private 仓库；未登录拉私有镜像会返回 404 而不是 401，看起来像“镜像不存在”。即使 public 也建议登录一次——匿名拉取限 100 次/6 小时，认证后 200 次/6 小时。

### 2. TLS 证书（Let's Encrypt + certbot）

Spring Boot 读的是 PKCS12，certbot 签发后打包一份：

```bash
sudo certbot certonly --webroot -w ./data/acme -d dounai.chat   # 首次签发；验证文件走容器的 80 明文口
# 或用 standalone 模式（先 podman compose down 释放 80）
openssl pkcs12 -export \
  -in /etc/letsencrypt/live/dounai.chat/fullchain.pem \
  -inkey /etc/letsencrypt/live/dounai.chat/privkey.pem \
  -name dounai -out data/certs/keystore.p12
chmod 644 data/certs/keystore.p12   # 容器内以非 root 运行时需要可读
```

把打包时输入的密码写进 `.env`：`SSL_KEY_STORE_PASSWORD=...`。

续期自动化：在 `/etc/letsencrypt/renewal-hooks/deploy/` 放一个脚本，每次续期成功后重新打包并重启容器（Spring Boot 不会热加载 keystore）：

```bash
#!/usr/bin/env bash
# /etc/letsencrypt/renewal-hooks/deploy/dounai-p12.sh
cd /path/to/DouNai
openssl pkcs12 -export -in /etc/letsencrypt/live/dounai.chat/fullchain.pem \
  -inkey /etc/letsencrypt/live/dounai.chat/privkey.pem \
  -name dounai -passout "pass:$(grep ^SSL_KEY_STORE_PASSWORD= .env | cut -d= -f2-)" \
  -out data/certs/keystore.p12
chmod 644 data/certs/keystore.p12
podman restart dounai
```

ACME HTTP-01 验证走容器的 80 明文口（`/.well-known/acme-challenge/` 已放行）。用 webroot 模式时把 `./data/acme` 挂进容器 `/app/acme` 并在 compose 里加一行 `push` 配置，或直接用 `certbot renew` + 上面的 deploy hook。

### 3. 启动 / 更新 / 回滚

首次部署前，先在 GitHub Actions 里手动运行一次 `image` workflow，Docker Hub 上才会有 `latest`。

```bash
podman compose up -d                      # 首次：拉镜像并启动
podman logs -f dounai                     # 首次启动会打印随机生成的管理员密码 / 调用方 Key
```

更新流程：

1. 代码 push 到 `main`，等 `ci` 跑绿
2. 去 Actions → `image` → `Run workflow`（分支选 `main`），等构建完成
3. 服务器执行：

```bash
podman compose pull && podman compose up -d
```

回滚：在 `.env` 里设 `DOUNAI_TAG=sha-<commit>`（每次手动构建都带这个标签），再 `podman compose up -d`。

- 对外 80 → 容器 8088（明文：健康检查 / ACME / 308 跳转 HTTPS），443 → 容器 8443（HTTPS）
- 数据落在仓库同目录 `./data/postgres`；升级镜像后 `podman compose up -d` 重建容器，数据不丢
- 证书挂载：`./data/certs` → 容器 `/app/certs`（只读）
- 本地构建镜像调试：`podman build -t docker.io/cn3shy/dounai:latest .`

### 只跑 HTTP（内网 / 临时演示）

`.env` 里设 `SSL_ENABLED=false`，并把 `podman-compose.yml` 的 `ports` 改成只留 `"80:8088"`、`environment.PORT` 改成 `8088`。TLS 关闭时明文连接器不挂，主端口直接服务。

## 备份

```bash
podman exec dounai-postgres pg_dump -U dounai -Fc dounai > dounai-$(date +%F).dump
podman exec -i dounai-postgres pg_restore -U dounai -d dounai --clean --if-exists < dounai-2026-12-02.dump
```

## 隐私说明

所有调用方内容（含 system 提示词）都会**完整呈现给操作台管理员**——这正是本项目的设计。把它提供给别人使用时，请确保对方知晓这一点。

如果启用了 AI 厂商转发，这些内容还会被发送到你配置的第三方厂商；是否使用、发往哪家，由管理员决定。
