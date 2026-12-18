#!/usr/bin/env bash
# 在运行中的 game-server 容器里生成邀请码，每行一个，输出到标准输出。
#   tools/invite.sh <n>      n 为 1～100
set -euo pipefail
TOOLS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=tools/env.sh
source "$TOOLS_DIR/env.sh"
# shellcheck source=tools/lib.sh
source "$TOOLS_DIR/lib.sh"

usage() { echo "用法：$0 <数量 1～100>" >&2; exit 2; }

(( $# == 1 )) || usage
n="$1"
if ! [[ "$n" =~ ^[1-9][0-9]{0,2}$ ]] || (( n > 100 )); then
    usage
fi

require_docker
cid="$(require_running_server)"

log "生成 $n 个邀请码"
docker exec "$cid" mj invite "$n"
