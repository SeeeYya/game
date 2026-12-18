#!/usr/bin/env bash
# 在远端运行中的 game-server 内在线备份，通过 SSH 拉回本机，保留最近 30 份。
#   tools/backup-remote.sh user@host <本地目录>
set -euo pipefail
TOOLS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=tools/env.sh
source "$TOOLS_DIR/env.sh"
# shellcheck source=tools/lib.sh
source "$TOOLS_DIR/lib.sh"

usage() { echo "用法：$0 <ssh目标> <本地目录>" >&2; exit 2; }
(( $# == 2 )) || usage
target="$1"
[[ -n "$target" && "$target" != -* && "$target" != *[[:space:]]* && -n "$2" ]] || usage
umask 077
mkdir -p -- "$2"
dest="$(cd -- "$2" && pwd)"
name="mj-remote-$(date +%Y%m%d-%H%M%S).db"
part="$(mktemp "$dest/.$name.XXXXXXXX")"
trap 'rm -f -- "$part"' EXIT

log "从 $target 拉取在线备份"
ssh -T -- "$target" 'bash -s' > "$part" <<'REMOTE'
set -euo pipefail
cid="$(docker ps -q --filter label=com.docker.compose.project=linshui-mj \
    --filter label=com.docker.compose.service=game-server --filter label=com.docker.compose.oneoff=False)"
[[ "$cid" =~ ^[0-9a-f]+$ ]] || { echo "找不到唯一运行中的 linshui-mj/game-server 容器" >&2; exit 1; }
docker exec "$cid" sh -ec '
    tmp=$(mktemp -d /data/remote-backup.XXXXXXXX)
    trap "rm -f $tmp/mj.db; rmdir $tmp" EXIT
    mj backup "$tmp/mj.db" >&2
    cat "$tmp/mj.db"
'
REMOTE

# 传输中断或文件损坏时不发布、不轮转。校验后在同一目录内改名，避免覆盖同秒的备份。
python3 - "$part" <<'PY'
import pathlib
import sqlite3
import sys

path = pathlib.Path(sys.argv[1])
with path.open("rb") as stream:
    if stream.read(16) != b"SQLite format 3\0":
        raise SystemExit("备份文件缺少 SQLite 文件头")
with sqlite3.connect(path.as_uri() + "?immutable=1", uri=True) as db:
    if db.execute("PRAGMA integrity_check").fetchall() != [("ok",)]:
        raise SystemExit("备份未通过 SQLite 完整性检查")
PY
mv -nT -- "$part" "$dest/$name"
[[ ! -e "$part" ]] || die "同名备份已存在：$dest/$name"

export LC_ALL=C
shopt -s nullglob
backups=("$dest"/mj-remote-[0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9]-[0-9][0-9][0-9][0-9][0-9][0-9].db)
for ((i=0; i < ${#backups[@]} - 30; i++)); do
    rm -f -- "${backups[i]}"
done
log "备份完成：$dest/$name"
printf '%s\n' "$dest/$name"
