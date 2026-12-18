# 邻水麻将服务端镜像。构建上下文为仓库根目录，只复制宿主机已构建好的 fat jar：
#   ./gradlew :server:buildFatJar
#   docker build -f deploy/Dockerfile -t linshui-mj/game-server .
# 日常使用 tools/build-image.sh 或 tools/dev-up.sh，不必手工执行。
# 上下文过滤规则见同目录 Dockerfile.dockerignore（BuildKit 按 Dockerfile 名自动识别）。
# 不写 "# syntax=" 指令：使用 Docker 内置前端，构建时无需访问 Docker Hub 拉取前端镜像。

FROM eclipse-temurin:17-jre

# 运行用户的 UID/GID。默认 1000，与数据目录 ./data 的宿主机属主一致才能写入，
# tools/build-image.sh 会自动传入当前用户的 id。
ARG MJ_UID=1000
ARG MJ_GID=1000

# 基础镜像自带 uid 1000 的 ubuntu 用户，先删掉占用目标 UID/GID 的用户和组，再建 mj。
RUN set -eux; \
    old_user="$(getent passwd "${MJ_UID}" | cut -d: -f1 || true)"; \
    if [ -n "${old_user}" ]; then userdel "${old_user}"; fi; \
    old_group="$(getent group "${MJ_GID}" | cut -d: -f1 || true)"; \
    if [ -n "${old_group}" ]; then groupdel "${old_group}"; fi; \
    groupadd --gid "${MJ_GID}" mj; \
    useradd --uid "${MJ_UID}" --gid mj --home-dir /data --no-create-home --shell /usr/sbin/nologin mj; \
    mkdir -p /app /data; \
    chown mj:mj /data

# JAVA_OPTS 用于常驻服务；MJ_CLI_JAVA_OPTS 用于 invite、backup 等子命令，
# 子命令与服务同在 768m 的容器内存限制中运行，所以堆给得很小。
ENV JAVA_OPTS="-Xmx512m" \
    MJ_CLI_JAVA_OPTS="-Xmx96m" \
    MJ_PORT=8080 \
    MJ_DB=/data/mj.db

COPY --chmod=755 deploy/docker/mj.sh /usr/local/bin/mj
COPY server/build/libs/game-server.jar /app/game-server.jar

USER mj
WORKDIR /data
VOLUME ["/data"]
EXPOSE 8080

HEALTHCHECK --interval=15s --timeout=3s --start-period=30s --retries=3 \
    CMD curl -fsS "http://127.0.0.1:${MJ_PORT}/api/health" | grep -q ok || exit 1

# 无参数启动服务；带参数时执行子命令，例如 docker exec <容器> mj invite 5
ENTRYPOINT ["/usr/local/bin/mj"]
