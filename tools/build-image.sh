#!/usr/bin/env bash
# 构建服务端 fat jar 和镜像。
#   tools/build-image.sh [标签]
# 镜像同时打两个标签：<标签>（默认 git 短哈希，工作区有改动时加 -dirty）和 latest。
# 标准输出最后一行是本次的标签，供其他脚本读取；其余输出在标准错误。
# MJ_SKIP_JAR=1 时跳过 Gradle，直接用已有的 server/build/libs/game-server.jar。
set -euo pipefail
TOOLS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=tools/env.sh
source "$TOOLS_DIR/env.sh"
# shellcheck source=tools/lib.sh
source "$TOOLS_DIR/lib.sh"

require_docker

tag="${1:-}"
if [[ -z "$tag" ]]; then
    tag="$(git -C "$REPO_ROOT" rev-parse --short HEAD 2>/dev/null || echo local)"
    if [[ -n "$(git -C "$REPO_ROOT" status --porcelain 2>/dev/null)" ]]; then
        tag="${tag}-dirty"
    fi
fi
[[ "$tag" =~ ^[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}$ ]] || die "非法镜像标签：$tag"

jar="$REPO_ROOT/server/build/libs/game-server.jar"
if [[ "${MJ_SKIP_JAR:-0}" != "1" ]]; then
    log "构建 fat jar：./gradlew :server:buildFatJar"
    (cd "$REPO_ROOT" && ./gradlew :server:buildFatJar --console=plain) >&2
fi
[[ -f "$jar" ]] || die "缺少 $jar，先执行 ./gradlew :server:buildFatJar"

MJ_UID="$(id -u)"
MJ_GID="$(id -g)"
MJ_TAG="$tag"
export MJ_UID MJ_GID MJ_TAG

log "构建镜像 $MJ_IMAGE_REPO:$tag（运行用户 UID=$MJ_UID GID=$MJ_GID）"
compose_prod build game-server >&2
docker tag "$MJ_IMAGE_REPO:$tag" "$MJ_IMAGE_REPO:latest"
log "镜像就绪：$MJ_IMAGE_REPO:$tag、$MJ_IMAGE_REPO:latest"

printf '%s\n' "$tag"
