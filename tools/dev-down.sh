#!/usr/bin/env bash
# 停止并删除开发环境的容器和网络。数据目录 deploy/data 与镜像保留。
#   tools/dev-down.sh
set -euo pipefail
TOOLS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=tools/env.sh
source "$TOOLS_DIR/env.sh"
# shellcheck source=tools/lib.sh
source "$TOOLS_DIR/lib.sh"

require_docker

log "停止开发环境（项目 $MJ_PROJECT）"
compose_dev down --remove-orphans
log "已停止。数据保留在 $DATA_DIR"
