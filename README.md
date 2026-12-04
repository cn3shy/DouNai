# Dounai · 单一入口的个人 Agent

对外是一个 **OpenAI / Anthropic 双协议兼容** 的大模型 API：请求按模型别名路由到你在操作台配置的厂商（DeepSeek、通义千问、GLM 等），流式直连透传。没有队列、没有人工等待——你配好厂商，它就一直在线。

同一个 Java 进程还托管着**豆奶**——一个公开的访客聊天页，服务端已注入人设并持有厂商 Key，访客无需填写 API Key。

安全边界：**厂商 Key 永不下发给浏览器**。模型对外只以「公开别名」出现，真实上游模型名、接口地址与 Key 不出服务端。

## 运行形态：单进程全栈

一个 Spring Boot 进程、一个 jar、一个容器，没有 nginx：

| 路径 | 内容 |
| --- | --- |
| `/` | 豆奶聊天页（`index.html`） |
| `/admin` | 操作台（`admin.html`） |
| `/v1/**` | OpenAI / Anthropic 协议网关 |
| `/admin/api/**` | 操作台接口 |
| `/api/chat`、`/api/config` | 豆奶页同源接口（服务端直连厂商，浏览器看不到 Key） |
| `/api/conversations` | 豆奶页服务端会话（匿名设备 Cookie 隔离） |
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
```

## 功能

- **双协议兼容**：`POST /v1/chat/completions`（OpenAI）与 `POST /v1/messages`（Anthropic），流式/非流式均可；Cherry Studio、ChatBox、LobeChat、官方 SDK、Claude Code 等直接接入
- **按模型别名路由**：每个厂商有一个对外公开的别名（如 `豆奶-Pro`），调用方请求里的 `model` 命中别名就路由到对应厂商；未命中或为空时静默回落默认厂商
- **直连流式转发**：请求进来即上游流式调用、实时透传；思考过程（`reasoning_content` / Anthropic thinking 块）原样透传，长回复不会断流（15 秒心跳）
- **唯一全局 Key + 来源标记**：所有调用方共用一个 Key，用请求来源区分「谁在说话」；来源优先取调用方自报的身份头 `X-Dounai-Caller`（旧名 `X-ChatShy-Caller` 仍兼容），没带则回落到 IP + User-Agent 识别出的客户端名
- **操作台**：厂商管理（公开别名、真实模型名、API Key 打码、对豆奶页开放开关）、请求监控（分页 + 状态/协议/关键词/时间过滤，5 秒自动刷新）、用量统计（token / 缓存命中 / 按单价估算花费）、会话记录浏览与拉黑、模型单价表、设置页
- **会话归并**：多轮请求自动归并成一条会话线，按来源隔离；被拉黑的会话在网关与豆奶页入口直接拒绝
- **敏感词屏蔽**：豆奶公开入口的最新一条用户消息命中词库时直接不回复——不请求上游、不建会话、不消耗 token；词库和开关可在操作台设置页维护
- **豆奶页频率限制**：按 IP 每分钟消息条数上限（默认 10，可在操作台调整，0 = 不限），挡脚本刷 token；超限返回 429
- **豆奶页面**：访客聊天页，Markdown 渲染、流式输出、思考过程折叠；**会话存服务端**，按匿名设备 Cookie 隔离（清除浏览器 Cookie 相当于换新身份），旧版本地会话首次打开时自动导入；模型选择器只列出「对豆奶页开放」的厂商（只有一个时自动隐藏）
- **长期记忆**：每轮回复后异步让模型把「现有画像 + 最近对话」压缩成用户画像，跨会话注入 system prompt（按匿名设备隔离）；可在操作台开关，关闭后不再注入也不再更新
- **联网搜索**：豆奶页输入框旁的开关；开启后模型可调用服务端 `web_search` 工具（自托管 SearXNG），搜索结果回填后继续生成。未配置 SearXNG 时开关自动隐藏
- **豆奶图片消息**：聊天页支持上传 / 粘贴 / 拖入图片（PNG / JPG / WebP，每条最多 3 张，本地自动压缩到长边 1568px）；**只有最近 2 轮用户消息里的图片会发给模型**，更早的替换成 `[图片]` 占位，防止会话越长 token 越爆。对豆奶页开放的厂商需要是视觉模型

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

可选：本地联调联网搜索（SearXNG）：

```bash
podman run -d --name searxng -p 8080:8080 -v ./searxng:/etc/searxng:rw docker.io/searxng/searxng:latest
# 然后在 .env 里设 SEARXNG_BASE_URL=http://127.0.0.1:8080，重启服务后豆奶页出现联网搜索开关
```

## 使用

### 操作台

打开 `http://localhost:8088/admin`，用管理员密码登录：

- **会话记录**：左侧会话列表（来源 + IP + 最后一条消息），右侧只读对话视图；可拉黑 / 解除拉黑、单条或批量删除
- **请求监控**：所有请求的参数快照、状态（进行中 / 已完成 / 失败）、上游厂商、token 用量
- **用量统计**：按天/模型/厂商/来源聚合 token、缓存命中率与按单价估算的花费
- **设置**：
  - 调用方 Key：查看 / 复制 / 重新生成（旧 Key 立即失效）
  - AI 厂商：添加 OpenAI 兼容厂商（公开别名、上游模型名、Base URL、API Key、「对豆奶页开放」）
  - 模型单价：按每百万 token 配置输入/输出/缓存读单价，用于花费估算
  - 服务默认值：默认厂商（别名路由的回落目标）、豆奶页频率限制
  - 长期记忆：每轮回复后异步提取用户画像的开关（开启会多一次小模型调用）
  - 敏感词、管理员密码

### 调用方接入

Key 从操作台 ⚙ 设置 →「调用方 Key」复制，所有调用方共用。

OpenAI 协议（Python SDK 示例）：

```python
from openai import OpenAI
client = OpenAI(base_url="https://你的域名/v1", api_key="sk-dounai-...")
resp = client.chat.completions.create(
    model="豆奶-Pro",  # 厂商的公开别名；未命中时使用默认厂商
    messages=[{"role": "user", "content": "在吗"}],
)
```

Anthropic 协议（Claude Code 等）：

```bash
export ANTHROPIC_BASE_URL="https://你的域名"   # 不要以 /v1 结尾
export ANTHROPIC_API_KEY="sk-dounai-..."      # 或 ANTHROPIC_AUTH_TOKEN
```

- 鉴权同时接受 `x-api-key` 与 `Authorization: Bearer`
- `GET /v1/models` 列出全部厂商的公开别名，`POST /v1/messages/count_tokens`、`/api/hello` 探测、遥测路径均已实现（遥测一律 200，避免客户端重试风暴）
- 流式响应每 15 秒发心跳，Claude Code 默认 5 分钟空闲看门狗不会触发
- 上游失败时流内返回错误帧（OpenAI `data: {"error":...}` / Anthropic `event: error`）；非流式请求返回 502 / 504

### AI 厂商配置

在 ⚙ 设置 →「AI 厂商」里添加：公开别名、前端显示名、上游模型名、Base URL、API Key。上游协议由设置页统一选择，**默认 Anthropic Messages**，也可切回 OpenAI 兼容：

| 厂商 | Base URL（Anthropic Messages，默认） | 上游模型名示例 |
|---|---|---|
| DeepSeek | `https://api.deepseek.com/anthropic` | `deepseek-chat` |
| 其他 | 厂商文档里的 Anthropic Messages 兼容地址（通常以 `/anthropic` 结尾） | 按厂商文档 |

切回 OpenAI 兼容协议时，Base URL 用厂商的 `/v1` 地址（如 DeepSeek `https://api.deepseek.com/v1`、通义千问 `https://dashscope.aliyuncs.com/compatible-mode/v1`、GLM `https://open.bigmodel.cn/api/paas/v4`）。

- **公开别名**是模型对外的唯一标识：访客与调用方都只看到它；上游真实模型名、接口地址与 Key 不出服务端
- 别名路由：命中别名 → 该厂商；未命中/为空 → 默认厂商（在设置页指定）
- **对豆奶页开放**：只有开启的厂商会出现在访客的模型选择器里；未开启的厂商仍可通过 `/v1` 按要求调用（适合只给自己用的旗舰模型）
- 「深度思考」不需要单独开关：再添加一个厂商条目指向推理模型（如 `deepseek-reasoner`）并设个别名即可，思考过程会在豆奶页折叠显示
- 上游 Key 明文存在 PostgreSQL，管理端接口只回显末四位；编辑时留空表示沿用旧 Key
- ⚠️ 对话内容（含 system 提示词）会被发送到所配置的第三方厂商
- Base URL 填到 `/v1/messages`（Anthropic）或 `/chat/completions`（OpenAI）之前的那一段。不要把 Base URL 指回 Dounai 自己（会造成递归转发）

## 部署（Podman Compose，唯一支持的部署方式）

三个容器：`dounai`（全栈镜像）+ `postgres` + `searxng`（联网搜索；不需要可删）。镜像推到 Docker Hub（`docker.io/cn3shy/dounai`），服务器只做拉取，不需要 Maven / Node。

仓库有两个 workflow，职责分开：

- **ci**：`push main` / PR 自动跑测试（前端构建 + JUnit），不产镜像
- **image**：只能手动触发。Actions 页面左侧选 `image` → `Run workflow` → 选 `main` 分支运行，构建并推送镜像

CI 需要仓库 Secrets：`DOCKERHUB_USERNAME`（Docker Hub 用户名）和 `DOCKERHUB_TOKEN`（Access Token，权限 Read & Write）。用户名不是 `cn3shy` 时，除了改这两处 Secrets，还要在服务器 `.env` 里设 `DOUNAI_IMAGE=docker.io/<你的用户名>/dounai`。

### 1. 准备

```bash
git clone https://github.com/cn3shy/DouNai.git && cd DouNai
cp .env.example .env        # 至少改 DB_PASSWORD；TLS 密码见下一步
mkdir -p data/certs
# 联网搜索：按需修改 searxng/settings.yml 里的 secret_key（不必对外暴露端口）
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

> 从人工回复版本升级：迁移会自动把原「AI 自动转发厂商」设为默认厂商，并把其它历史厂商的「对豆奶页开放」关闭；升级后到操作台确认默认厂商与开放列表即可。豆奶页旧版本地会话会在首次打开时自动导入服务端。
>
> 从 OpenAI 兼容上游升级：新版本默认 `provider_protocol=anthropic`。升级后请到操作台确认每个厂商的 Base URL 是厂商的 Anthropic Messages 地址（如 DeepSeek `https://api.deepseek.com/anthropic`），并用「测试」按钮验证。如果厂商暂不支持 Anthropic，可在「设置 → 服务默认值 → 上游协议」切回 `openai`，继续使用原 `/v1` 地址。注意：Base URL 改成 Anthropic 地址后再切回 `openai` 不能自动恢复旧地址，迁移前请记录原 Base URL 与模型名。
>
> 联网搜索通过 compose 内置的 `searxng` 容器提供（无 published 端口，仅容器网络可达）。SearXNG 的上游搜索引擎在部分网络环境可能不可达（如服务器在国内）——搜索失败时模型会收到「搜索没有返回结果」并正常回答，不影响聊天。不需要联网搜索时，删掉 compose 里的 `searxng` 服务与 `SEARXNG_BASE_URL` 环境变量即可，前端开关会自动隐藏。

### 只跑 HTTP（内网 / 临时演示）

`.env` 里设 `SSL_ENABLED=false`，并把 `podman-compose.yml` 的 `ports` 改成只留 `"80:8088"`、`environment.PORT` 改成 `8088`。TLS 关闭时明文连接器不挂，主端口直接服务。

## 备份

```bash
podman exec dounai-postgres pg_dump -U dounai -Fc dounai > dounai-$(date +%F).dump
podman exec -i dounai-postgres pg_restore -U dounai -d dounai --clean --if-exists < dounai-2026-12-02.dump
```

## 隐私说明

所有调用方内容（含 system 提示词）都会**完整落库并呈现给操作台管理员**。把它提供给别人使用时，请确保对方知晓这一点。

这些内容还会被发送到你配置的第三方厂商；是否使用、发往哪家，由管理员决定。
