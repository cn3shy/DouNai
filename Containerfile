# Dounai 全栈镜像：前端 dist 打进 jar，一个 JRE 容器同时托管豆奶页、操作台和网关。
# 依赖 Podman 网络里的 postgres（见 podman-compose.yml），不需要任何反代。
#
# 构建：podman build -t docker.io/cn3shy/dounai:latest .
# 多阶段：node 构建前端 → maven 编译 jar（顺带把 dist 打进去）→ JRE 21 运行层。

# ---------- 阶段 1：前端 ----------
FROM docker.io/library/node:22-bookworm AS frontend-builder
RUN npm install -g pnpm@12
WORKDIR /build
COPY dounai/package.json dounai/pnpm-lock.yaml ./
RUN pnpm install --frozen-lockfile
COPY dounai/ ./
RUN pnpm build
# 产物 /build/dist

# ---------- 阶段 2：后端 ----------
FROM docker.io/library/maven:3.9-eclipse-temurin-21 AS backend-builder
WORKDIR /build
# 保持与仓库一致的相对布局：pom 里通过 ../dounai/dist 把前端产物打进 jar
COPY --from=frontend-builder /build/dist ./dounai/dist
COPY server-java/pom.xml ./server-java/pom.xml
RUN mvn -B -f server-java/pom.xml -e -DskipTests dependency:go-offline
COPY server-java/src ./server-java/src
RUN mvn -B -f server-java/pom.xml -e -DskipTests package
# 产物 /build/server-java/target/dounai-server.jar

# ---------- 阶段 3：运行时 ----------
FROM docker.io/library/eclipse-temurin:21-jre-jammy AS runtime

RUN apt-get update \
 && apt-get install -y --no-install-recommends curl ca-certificates \
 && rm -rf /var/lib/apt/lists/*

COPY --from=backend-builder /build/server-java/target/dounai-server.jar /app/dounai-server.jar

WORKDIR /app

# 8088 = 明文口（TLS 关闭时的主端口；TLS 开启时只做健康检查 / ACME / 308 跳转 / 进程内自调用）
# 8443 = TLS 开启时的 HTTPS 主端口
EXPOSE 8088 8443

# 健康检查固定走明文口，TLS 开关两种状态下都可用
HEALTHCHECK --interval=30s --timeout=5s --start-period=30s --retries=5 \
  CMD curl -fsS http://127.0.0.1:${HTTP_PORT:-8088}/healthz || exit 1

CMD ["bash", "-c", "exec java $JAVA_OPTS -jar dounai-server.jar"]
