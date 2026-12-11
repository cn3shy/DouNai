# Dounai 部署指南

前后端分离部署：后端 Spring Boot API 独立进程，前端静态产物独立托管，数据库 MySQL 8+。

## 前置要求

| 组件 | 版本 | 用途 |
| --- | --- | --- |
| JDK | 21+ | 构建与运行后端 |
| Node + pnpm | Node 22+ / pnpm 12+（Node 24 实测可用） | 构建前端 |
| MySQL | 8.0+ | 数据库 |

## 1. 数据库准备

```sql
CREATE DATABASE dounai DEFAULT CHARACTER SET utf8mb4;
```

后端首次启动时自动建表（迁移幂等），并随机生成管理员密码与调用方 Key，打印到启动日志。

## 2. 后端

```bash
cd server-java
mvn -DskipTests package       # 产物 target/dounai-server.jar
```

在仓库根目录（可读到 `.env`）运行：

```bash
java -jar server-java/target/dounai-server.jar
# API http://localhost:8088 ；健康检查 GET /healthz
```

数据库连接等环境变量见 `.env.example`（复制为 `.env` 放在运行目录，或直接设环境变量）：

```bash
DB_URL=jdbc:mysql://127.0.0.1:3306/dounai?useUnicode=true&characterEncoding=utf8&useSSL=false&allowPublicKeyRetrieval=true
DB_USER=<用户>
DB_PASSWORD=<密码>
```

## 3. 前端

```bash
pnpm -C dounai install
pnpm -C dounai build          # 产物 dounai/dist
```

`dist` 交给任意静态服务器托管，包含两个入口：`index.html`（豆奶聊天页）、`admin.html`（操作台）。

### 方式 A：同站反代（推荐，零跨域配置）

静态服务器同时把 API 路径反代到后端，浏览器视角同源：

```nginx
server {
    listen 80;
    root /path/to/dounai/dist;

    location /api/       { proxy_pass http://127.0.0.1:8088; }
    location /admin/api/ { proxy_pass http://127.0.0.1:8088; }
    location /v1/        { proxy_pass http://127.0.0.1:8088; }
    # SSE 流式转发（/api/chat、/v1/**）：关闭缓冲、拉长超时
    proxy_http_version 1.1;
    proxy_buffering off;
    proxy_read_timeout 600s;
}
```

### 方式 B：前后端不同域（跨站直连）

1. 前端构建时注入后端地址（环境变量）：

```bash
# POSIX
VITE_API_BASE_URL=https://api.example.com pnpm -C dounai build
# PowerShell
$env:VITE_API_BASE_URL='https://api.example.com'; pnpm -C dounai build
```

2. 把 `https://api.example.com` 补进 `dounai/index.html` CSP meta 的 `connect-src` 后再构建。
3. 后端 `.env` 配置：

```bash
DOUNAI_CORS_ALLOWED_ORIGINS=https://app.example.com   # 前端来源白名单
DOUNAI_COOKIE_SAMESITE=None                            # 跨站 Cookie（要求两端 HTTPS）
```

## 4. TLS（可选）

- 后端支持原生 TLS（`SSL_ENABLED=true` + PKCS12 keystore），适合 API 独立域名直连。
- 方式 A 部署下 TLS 由前端的静态服务器统一负责（证书/续期按其托管层配置），后端可保持明文内网。

## 5. 联网搜索（可选，SearXNG）

```bash
docker run -d --name searxng -p 8080:8080 -v ./searxng:/etc/searxng:rw searxng/searxng
# .env 设 SEARXNG_BASE_URL=http://127.0.0.1:8080，重启后端
```

不需要联网搜索时不配置即可，前端开关自动隐藏。

## 6. 备份 / 恢复

```bash
mysqldump -u <用户> -p dounai > dounai-$(date +%F).sql
mysql -u <用户> -p dounai < dounai-backup.sql
```

## 7. 升级

```bash
git pull
mvn -f server-java/pom.xml -DskipTests package
pnpm -C dounai build
# 重启后端；数据库迁移自动补齐新增表/字段
```
