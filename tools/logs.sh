#!/usr/bin/env bash
# 查看服务日志，开发与正式环境通用。
#   tools/logs.sh                      跟随 game-server 最近 200 行
#   tools/logs.sh cloudflared          跟随 cloudflared
#   tools/logs.sh game-server --since 1h   其余参数原样传给 docker logs（此时不再默认 -f）
set -euo pipefail
TOOLS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=tools/env.sh
source "$TOOLS_DIR/env.sh"
# shellcheck source=tools/lib.sh
source "$TOOLS_DIR/lib.sh"

require_docker

service="${1:-$MJ_SERVICE}"
shift || true
case "$service" in
    game-server|cloudflared) ;;
    *) die "未知服务：$service（可选 game-server、cloudflared）" ;;
esac

cid="$(container_id "$service")"
[[ -n "$cid" ]] || die "没有找到 $MJ_PROJECT 的 $service 容器"

if (( $# == 0 )); then
    set -- --follow --tail 200
fi
exec docker logs "$@" "$cid"
