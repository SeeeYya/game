#!/usr/bin/env bash
# SQLite 在线备份。容器内用 backup 子命令（VACUUM INTO）写到 /data/backups，
# 复制到目标目录后删除容器内的副本。目标目录只保留最近 MJ_BACKUP_KEEP 份（默认 14）。
#   tools/backup.sh <目标目录>
# 文件名 mj-YYYYmmdd-HHMMSS.db。本机只有一块 NVMe，目标目录应放在本机以外的设备上。
set -euo pipefail
TOOLS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=tools/env.sh
source "$TOOLS_DIR/env.sh"
# shellcheck source=tools/lib.sh
source "$TOOLS_DIR/lib.sh"

usage() { echo "用法：$0 <目标目录>" >&2; exit 2; }
(( $# == 1 )) || usage

keep="${MJ_BACKUP_KEEP:-14}"
[[ "$keep" =~ ^[1-9][0-9]*$ ]] || die "MJ_BACKUP_KEEP 须为正整数：$keep"

dest="$1"
mkdir -p "$dest"
dest="$(cd "$dest" && pwd)"
[[ -w "$dest" ]] || die "目标目录不可写：$dest"

require_docker
cid="$(require_running_server)"

name="mj-$(date +%Y%m%d-%H%M%S).db"
inner="/data/backups/$name"
[[ ! -e "$dest/$name" ]] || die "同名备份已存在：$dest/$name，稍后重试"

cleanup_inner() { docker exec "$cid" rm -f "$inner" >/dev/null 2>&1 || true; }
trap cleanup_inner EXIT

log "容器内备份到 $inner"
docker exec "$cid" mkdir -p /data/backups
docker exec "$cid" mj backup "$inner" >&2
docker exec "$cid" test -s "$inner" || die "容器内备份文件为空或不存在：$inner"

# 先写临时文件再改名，避免中断时留下不完整的备份被当成最新一份
log "复制到 $dest/$name"
docker cp "$cid:$inner" "$dest/.$name.part" >/dev/null
[[ -s "$dest/.$name.part" ]] || { rm -f "$dest/.$name.part"; die "复制失败"; }
if [[ "$(head -c 15 "$dest/.$name.part")" != "SQLite format 3" ]]; then
    rm -f "$dest/.$name.part"
    die "备份文件不是 SQLite 数据库"
fi
mv "$dest/.$name.part" "$dest/$name"

# 保留最近 keep 份。文件名中的时间戳按字典序即时间序。
shopt -s nullglob
backups=("$dest"/mj-[0-9]*-[0-9]*.db)
shopt -u nullglob
if (( ${#backups[@]} > keep )); then
    remove_count=$(( ${#backups[@]} - keep ))
    for old in "${backups[@]:0:remove_count}"; do
        log "删除旧备份 $(basename "$old")"
        rm -f -- "$old"
    done
fi

size="$(du -h "$dest/$name" | cut -f1)"
log "备份完成：$dest/$name（$size），当前保留 $(( ${#backups[@]} < keep ? ${#backups[@]} : keep )) 份"
printf '%s\n' "$dest/$name"
