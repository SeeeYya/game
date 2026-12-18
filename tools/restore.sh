#!/usr/bin/env bash
# 用备份文件恢复数据库：停服、替换数据库、启动并等待健康检查。执行前要求确认。
#   tools/restore.sh <备份文件> [--yes]
# 原数据库不会删除，改名为 mj.db.pre-restore-<时间戳> 留在数据目录中。
# 开发与正式环境通用：直接操作本项目已有的 game-server 容器（运行中或已停止均可）。
set -euo pipefail
TOOLS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=tools/env.sh
source "$TOOLS_DIR/env.sh"
# shellcheck source=tools/lib.sh
source "$TOOLS_DIR/lib.sh"

usage() { echo "用法：$0 <备份文件> [--yes]" >&2; exit 2; }

file=""
assume_yes="${MJ_ASSUME_YES:-0}"
for arg in "$@"; do
    case "$arg" in
        -y|--yes) assume_yes=1 ;;
        -*) usage ;;
        *) [[ -z "$file" ]] || usage; file="$arg" ;;
    esac
done
[[ -n "$file" ]] || usage
[[ -f "$file" && -r "$file" ]] || die "备份文件不存在或不可读：$file"
[[ -s "$file" ]] || die "备份文件为空：$file"
[[ "$(head -c 15 "$file")" == "SQLite format 3" ]] || die "不是 SQLite 数据库文件：$file"

require_docker
cid="$(container_id)"
[[ -n "$cid" ]] || die "没有找到 $MJ_PROJECT 的 $MJ_SERVICE 容器，先启动一次服务再恢复"
image="$(docker inspect -f '{{.Config.Image}}' "$cid")"
db_path="$(docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$cid" | sed -n 's/^MJ_DB=//p' | head -n 1)"
db_path="${db_path:-/data/mj.db}"
ts="$(date +%Y%m%d-%H%M%S)"

cat >&2 <<EOF
即将恢复数据库：
  备份文件: $file ($(du -h "$file" | cut -f1))
  目标容器: ${cid:0:12}（$image，当前状态 $(container_state "$cid")）
  数据库:   $db_path
  原库改名: $db_path.pre-restore-$ts
恢复期间服务停止，进行中的牌局会断开，备份之后的数据会丢失。
EOF
if [[ "$assume_yes" != "1" ]]; then
    [[ -t 0 ]] || die "非交互环境，确认无误后加 --yes 重新执行"
    read -r -p "输入 yes 继续：" answer
    [[ "$answer" == "yes" ]] || die "已取消"
fi

log "停止服务"
docker stop -t 30 "$cid" >/dev/null

# 用同一镜像起一次性容器（同样以 mj 用户运行），挂上原容器的数据卷后替换数据库，
# 备份文件经标准输入传入，避免宿主机文件权限和路径问题。
log "替换数据库"
docker run --rm -i --network none --volumes-from "$cid" \
    -e DB="$db_path" -e TS="$ts" --entrypoint sh "$image" -c '
        set -eu
        cat > "$DB.restore-tmp"
        if [ -f "$DB" ]; then mv "$DB" "$DB.pre-restore-$TS"; fi
        rm -f "$DB-wal" "$DB-shm" "$DB-journal"
        mv "$DB.restore-tmp" "$DB"
    ' < "$file"

log "启动服务"
docker start "$cid" >/dev/null
wait_healthy "$cid" || die "恢复后服务未通过健康检查。原库仍在 $db_path.pre-restore-$ts，可再次用 restore.sh 恢复"
log "恢复完成。原数据库保留为 $db_path.pre-restore-$ts，确认无误后可手动删除"
