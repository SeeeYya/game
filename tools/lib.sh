# shellcheck shell=bash
# tools/ 下运维脚本的公共函数。由各脚本在 source env.sh 之后 source，不单独执行。
# 调用方需事先设置 TOOLS_DIR。

REPO_ROOT="$(cd "$TOOLS_DIR/.." && pwd)"
DEPLOY_DIR="$REPO_ROOT/deploy"
DATA_DIR="$DEPLOY_DIR/data"

# Compose 项目名与服务名。本机多个项目共用 Docker，脚本只操作这个项目。
MJ_PROJECT="${MJ_PROJECT:-linshui-mj}"
MJ_SERVICE="game-server"
# 等待健康检查的最长秒数
MJ_HEALTH_TIMEOUT="${MJ_HEALTH_TIMEOUT:-120}"

export MJ_PROJECT

log() { printf '[%s] %s\n' "$(date +%H:%M:%S)" "$*" >&2; }
die() { log "错误：$*"; exit 1; }

require_docker() {
    command -v docker >/dev/null 2>&1 || die "未找到 docker 命令"
    docker info >/dev/null 2>&1 || die "无法连接 Docker 守护进程（当前用户需在 docker 组中）"
    docker compose version >/dev/null 2>&1 || die "未找到 docker compose 插件"
}

# 读取 deploy/.env 中的单个变量（不 source，避免执行任意内容）。
env_file_value() {
    local key="$1" file="$DEPLOY_DIR/.env"
    [[ -f "$file" ]] || return 0
    sed -n "s/^[[:space:]]*${key}=//p" "$file" | tail -n 1 | sed -e 's/^"\(.*\)"$/\1/' -e "s/^'\(.*\)'$/\1/"
}

# 与 compose 的取值顺序一致：环境变量 > deploy/.env > 默认值
MJ_IMAGE_REPO="${MJ_IMAGE:-$(env_file_value MJ_IMAGE)}"
MJ_IMAGE_REPO="${MJ_IMAGE_REPO:-linshui-mj/game-server}"
MJ_DEV_PORT="${MJ_DEV_PORT:-$(env_file_value MJ_DEV_PORT)}"
MJ_DEV_PORT="${MJ_DEV_PORT:-18300}"

# 开发环境：compose.yaml + compose.dev.yaml
compose_dev() {
    docker compose --project-directory "$DEPLOY_DIR" -p "$MJ_PROJECT" \
        -f "$DEPLOY_DIR/compose.yaml" -f "$DEPLOY_DIR/compose.dev.yaml" "$@"
}

# 正式环境：仅 compose.yaml
compose_prod() {
    docker compose --project-directory "$DEPLOY_DIR" -p "$MJ_PROJECT" \
        -f "$DEPLOY_DIR/compose.yaml" "$@"
}

# 打印本项目某服务的容器 ID（含已停止的），没有则输出空。
container_id() {
    local service="${1:-$MJ_SERVICE}"
    docker ps -aq \
        --filter "label=com.docker.compose.project=$MJ_PROJECT" \
        --filter "label=com.docker.compose.service=$service" | head -n 1
}

container_state() {
    docker inspect -f '{{.State.Status}}' "$1" 2>/dev/null || true
}

container_health() {
    docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}' "$1" 2>/dev/null || true
}

# 要求 game-server 正在运行，打印其容器 ID。
require_running_server() {
    local cid
    cid="$(container_id)"
    [[ -n "$cid" ]] || die "没有找到 $MJ_PROJECT 的 $MJ_SERVICE 容器，先执行 tools/dev-up.sh 或在 deploy/ 下 docker compose up -d"
    [[ "$(container_state "$cid")" == "running" ]] || die "$MJ_SERVICE 容器未运行（状态：$(container_state "$cid")）"
    printf '%s\n' "$cid"
}

# 等待容器健康检查通过。失败时打印最近日志并返回 1。
wait_healthy() {
    local cid="$1" timeout="${2:-$MJ_HEALTH_TIMEOUT}" waited=0 state health
    log "等待健康检查通过（最长 ${timeout} 秒）..."
    while (( waited < timeout )); do
        state="$(container_state "$cid")"
        health="$(container_health "$cid")"
        case "$health" in
            healthy)
                log "健康检查通过（${waited} 秒）"
                return 0
                ;;
            unhealthy)
                break
                ;;
        esac
        if [[ "$state" == "exited" || "$state" == "dead" ]]; then
            break
        fi
        sleep 2
        waited=$((waited + 2))
    done
    log "健康检查未通过：状态=$state 健康=$health。最近日志："
    docker logs --tail 50 "$cid" >&2 || true
    return 1
}

# 确保数据目录由当前用户创建，避免 Docker 以 root 身份自动创建导致容器内无法写入。
ensure_data_dir() {
    mkdir -p "$DATA_DIR"
    [[ -w "$DATA_DIR" ]] || die "$DATA_DIR 不可写，检查目录属主（应与镜像 MJ_UID 一致）"
}

# 本机局域网 IPv4：默认路由的源地址，取不到时取第一块物理网卡的私有地址。
detect_lan_ip() {
    local ip
    ip="$(ip -4 route get 1.1.1.1 2>/dev/null | sed -n 's/.* src \([0-9.]*\).*/\1/p' | head -n 1)"
    if [[ -n "$ip" && ! "$ip" =~ ^100\. ]]; then
        printf '%s\n' "$ip"
        return 0
    fi
    ip -4 -o addr show scope global 2>/dev/null \
        | awk '$2 !~ /^(docker|br-|veth|tailscale|wg|virbr|lxc|lxd|cni|flannel|dify)/ {split($4, a, "/"); print a[1]}' \
        | grep -E '^(10\.|192\.168\.|172\.(1[6-9]|2[0-9]|3[01])\.)' | head -n 1 || true
}

# 本机 Tailscale IPv4：优先 tailscale CLI，其次 tailscale0 网卡地址。
detect_tailscale_ip() {
    local ip=""
    if command -v tailscale >/dev/null 2>&1; then
        ip="$(tailscale ip -4 2>/dev/null | head -n 1 || true)"
    fi
    if [[ -z "$ip" ]]; then
        ip="$(ip -4 -o addr show dev tailscale0 2>/dev/null | awk '{split($4, a, "/"); print a[1]}' | head -n 1 || true)"
    fi
    printf '%s\n' "$ip"
}

# 端口是否被监听
port_in_use() {
    ss -ltnH "sport = :$1" 2>/dev/null | grep -q .
}
