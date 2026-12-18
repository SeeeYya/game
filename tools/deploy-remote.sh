#!/usr/bin/env bash
# 构建并传输生产镜像。远端只需 Docker、Compose 和 curl。
#   tools/deploy-remote.sh [--dry-run] user@host [远程目录]
set -euo pipefail
TOOLS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=tools/env.sh
source "$TOOLS_DIR/env.sh"
# shellcheck source=tools/lib.sh
source "$TOOLS_DIR/lib.sh"

usage() { echo "用法：$0 [--dry-run] <ssh目标> [远程目录，默认 linshui-mj]" >&2; exit 2; }
dry_run=0
if [[ "${1:-}" == --dry-run ]]; then
    dry_run=1
    shift
fi
(( $# == 1 || $# == 2 )) || usage
target="$1"
dir="${2:-linshui-mj}"
[[ -n "$target" && "$target" != -* && "$target" != *[[:space:]]* ]] || usage
# ssh 的远端命令经登录 shell 再解析一次；只接受普通相对目录或绝对目录。
[[ "$dir" =~ ^[a-zA-Z0-9_./-]+$ && "$dir" != -* && "$dir" != / && "/$dir/" != *"/../"* ]] || usage

tag="prod-$(git -C "$REPO_ROOT" rev-parse --short HEAD)"
if [[ -n "$(git -C "$REPO_ROOT" status --porcelain)" ]]; then
    tag="$tag-dirty"
fi
image="linshui-mj/game-server:$tag"
# 只传三个非敏感文件。按远端数据目录属主构建，避免本机与远端 UID 不同导致 SQLite 只读。
prepare="$(cat <<'REMOTE'
set -eu
mkdir -p "$dir"
cd "$dir"
tar -xf -
if [ ! -f .env ]; then
    echo "请先在远端 $PWD 执行 cp .env.example .env && chmod 600 .env，编辑 .env 后重新部署" >&2
    exit 1
fi
if [ ! -d data ]; then
    if [ "$(id -u)" = 0 ]; then
        install -d -m 750 -o 1000 -g 1000 data
    else
        mkdir -m 750 data
    fi
fi
stat -Lc '%u:%g' data
REMOTE
)"
prepare="dir='$dir'
$prepare"
activate="bash -s -- '$dir' '$tag'"

if (( dry_run )); then
    cat <<EOF
tar -C "$DEPLOY_DIR" -cf - compose.yaml compose.prod.yaml .env.example | ssh -T -- $target <远端准备命令>
$prepare

cd "$REPO_ROOT"
./gradlew :server:buildFatJar --console=plain
docker build --platform linux/amd64 --build-arg MJ_UID=<远端UID> --build-arg MJ_GID=<远端GID> -f deploy/Dockerfile -t $image .
docker save $image | gzip -1 | ssh -T -- $target docker load
ssh -T -- $target "$activate" < deploy/remote-up.sh
EOF
    cat "$DEPLOY_DIR/remote-up.sh"
    exit 0
fi

require_docker
log "同步 Compose 文件并检查远端配置"
owner="$(tar -C "$DEPLOY_DIR" -cf - compose.yaml compose.prod.yaml .env.example | ssh -T -- "$target" "$prepare")"
[[ "$owner" =~ ^[1-9][0-9]*:[1-9][0-9]*$ ]] || die "远端 data 目录需由非 root 用户和组持有"
log "构建 $image（远端 UID:GID=$owner）"
cd "$REPO_ROOT"
./gradlew :server:buildFatJar --console=plain
docker build --platform linux/amd64 --build-arg "MJ_UID=${owner%:*}" --build-arg "MJ_GID=${owner#*:}" \
    -f deploy/Dockerfile -t "$image" .
log "传输镜像并启动远端服务"
docker save "$image" | gzip -1 | ssh -T -- "$target" docker load
ssh -T -- "$target" "$activate" < "$DEPLOY_DIR/remote-up.sh"
log "部署完成：$image"
