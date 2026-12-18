#!/usr/bin/env bash
# 用独立的本机 Compose 项目压测生产配置。退出时只清除此轮创建的资源。
set -euo pipefail
TOOLS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=tools/env.sh
source "$TOOLS_DIR/env.sh"
# shellcheck source=tools/lib.sh
source "$TOOLS_DIR/lib.sh"

require_docker
node -e 'if (typeof WebSocket !== "function") process.exit(1)' || die "需要 Node.js 22.4+（内置 WebSocket）"
port=18310
port_in_use "$port" && die "本机端口 $port 已被占用"
docker image inspect eclipse-temurin:17-jre >/dev/null || die "本机缺少 eclipse-temurin:17-jre"
(cd "$REPO_ROOT" && ./gradlew --offline :server:buildFatJar --console=plain)

work="$(mktemp -d "$REPO_ROOT/server/build/loadtest.XXXXXXXX")"
project="linshui-mj-loadtest-${work##*.}"
project="${project,,}"
export MJ_IMAGE=linshui-mj/loadtest MJ_TAG="$project"
compose() {
    docker compose -p "$project" --project-directory "$work" \
        -f "$DEPLOY_DIR/compose.yaml" -f "$DEPLOY_DIR/compose.prod.yaml" -f "$work/test.yaml" "$@"
}

stats_pid=""
cleanup() {
    if [[ -n "$stats_pid" ]]; then
        kill "$stats_pid" 2>/dev/null || true
        wait "$stats_pid" 2>/dev/null || true
    fi
    compose down --timeout 10 || log "清理项目 $project 失败"
    docker image rm "$MJ_IMAGE:$MJ_TAG" >/dev/null 2>&1 || true
    rm -rf -- "$work"
}
mkdir "$work/data"
cat > "$work/test.yaml" <<EOF
services:
  game-server:
    ports: !override
      - "127.0.0.1:$port:8080"
    cpus: 2
    environment:
      JAVA_TOOL_OPTIONS: "-Xlog:gc:file=/data/gc.log:uptime"
EOF
trap cleanup EXIT
export MJ_ADMIN_TOKEN
MJ_ADMIN_TOKEN="$(openssl rand -hex 32)"
log "构建压测镜像 $MJ_IMAGE:$MJ_TAG"
docker build --pull=false --network=none --build-arg "MJ_UID=$(id -u)" --build-arg "MJ_GID=$(id -g)" \
    -f "$DEPLOY_DIR/Dockerfile" -t "$MJ_IMAGE:$MJ_TAG" "$REPO_ROOT"
compose up -d --no-build --pull never game-server
cid="$(compose ps -q game-server)"
[[ -n "$cid" ]] || die "压测容器未启动"
docker stats --format '{{.MemUsage}}' "$cid" > "$work/stats" &
stats_pid=$!
wait_healthy "$cid" || die "压测容器健康检查失败"
docker inspect -f 'Memory={{.HostConfig.Memory}} NanoCPUs={{.HostConfig.NanoCpus}} Mount={{range .Mounts}}{{.Source}}{{end}}' "$cid"
node "$TOOLS_DIR/loadtest/clients.mjs" "$port"
# 等待最后一轮 stats 采样；memory.peak 另含文件缓存及采样间隙的瞬时占用。
sleep 2
docker inspect -f 'OOMKilled={{.State.OOMKilled}} Restarts={{.RestartCount}}' "$cid"
docker exec "$cid" cat /sys/fs/cgroup/memory.peak | awk '{printf "cgroup peak: %.2f MiB\n", $1/1048576}'
awk '{
    gsub(/\033\[[0-9;]*[A-Za-z]/, "")
    if ($1 ~ /MiB$/) { samples++; if ($1+0 > peak) peak=$1+0 }
} END {
    if (!samples) exit 1
    printf "docker stats: %d samples, peak %.2f MiB (%.2f%% of 320 MiB)\n", samples, peak, peak/3.2
}' "$work/stats"
awk '/Pause/ {
    count++; total+=$NF; if ($NF+0 > longest) longest=$NF+0
    if (/Full/) { full++; print }
} END {
    printf "GC: %d pauses, %d full, total %.3f ms, max %.3f ms\n", count, full, total, longest
}' "$work/data/gc.log"
