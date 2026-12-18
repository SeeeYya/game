#!/usr/bin/env bash
# 由 tools/deploy-remote.sh 通过标准输入送给远端 bash，在已同步的目录内执行。
set -euo pipefail
cd "${1:?缺少部署目录}"
[[ -f .env ]] || { echo "缺少 $PWD/.env" >&2; exit 1; }
export MJ_IMAGE=linshui-mj/game-server
export MJ_TAG="${2:?缺少镜像标签}"
compose=(docker compose -p linshui-mj -f compose.yaml -f compose.prod.yaml)

# 同一项目不允许指向不同数据目录，否则更新时可能挂上空库。
cid="$("${compose[@]}" ps -aq game-server)"
if [[ -n "$cid" ]]; then
    source_dir="$(docker inspect -f '{{range .Mounts}}{{if eq .Destination "/data"}}{{.Source}}{{end}}{{end}}' "$cid")"
    [[ "$source_dir" -ef data ]] || { echo "已有容器使用 $source_dir，请指定对应部署目录" >&2; exit 1; }
fi

trap '"${compose[@]}" logs --tail 80 game-server >&2 || true' ERR
if [[ -s data/mj.db ]]; then
    backup="/data/backups/predeploy-$(date +%Y%m%d-%H%M%S)-$$.db"
    echo "升级前备份：$backup" >&2
    if [[ -n "$cid" && "$(docker inspect -f '{{.State.Running}}' "$cid")" == true ]]; then
        docker exec "$cid" mj backup "$backup"
    else
        "${compose[@]}" run --rm -T --no-deps --pull never game-server backup "$backup" < /dev/null
    fi
    test -s "data/${backup#/data/}"
fi

"${compose[@]}" up -d --no-build --no-deps --pull never --wait --wait-timeout 120 game-server
[[ "$(curl --noproxy '*' -fsS --max-time 5 http://127.0.0.1:18300/api/health)" == ok ]]
