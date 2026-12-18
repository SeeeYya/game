#!/usr/bin/env bash
# 本机开发启动：构建 fat jar 和镜像，叠加 compose.dev.yaml 启动（端口 18300，开启机器人），
# 等待健康检查通过后打印局域网与 Tailscale 访问地址。
#   tools/dev-up.sh
# MJ_SKIP_JAR=1 跳过 Gradle；MJ_SKIP_BUILD=1 跳过 jar 和镜像构建，直接用已有的 latest 镜像。
set -euo pipefail
TOOLS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=tools/env.sh
source "$TOOLS_DIR/env.sh"
# shellcheck source=tools/lib.sh
source "$TOOLS_DIR/lib.sh"

require_docker

# 端口被别的程序占用时直接退出，不去动别人的服务
if port_in_use "$MJ_DEV_PORT"; then
    cid="$(container_id)"
    if [[ -z "$cid" ]] || ! grep -q ":$MJ_DEV_PORT\$" <<<"$(docker port "$cid" 2>/dev/null || true)"; then
        die "宿主机端口 $MJ_DEV_PORT 已被其他程序占用，可在 deploy/.env 中设置 MJ_DEV_PORT 换一个端口"
    fi
fi

if [[ "${MJ_SKIP_BUILD:-0}" == "1" ]]; then
    MJ_TAG="latest"
    log "跳过构建，使用 $MJ_IMAGE_REPO:latest"
else
    MJ_TAG="$("$TOOLS_DIR/build-image.sh" | tail -n 1)"
fi
# 让本次启动使用刚构建的镜像，即使 .env 中固定了其他 MJ_TAG
export MJ_TAG

ensure_data_dir

log "启动开发环境（项目 $MJ_PROJECT，镜像 $MJ_IMAGE_REPO:$MJ_TAG）"
compose_dev up -d --remove-orphans game-server

cid="$(container_id)"
[[ -n "$cid" ]] || die "容器未创建"
wait_healthy "$cid" || die "服务未能启动，可用 tools/logs.sh 查看完整日志"

health="$(curl -fsS --max-time 5 "http://127.0.0.1:$MJ_DEV_PORT/api/health" || true)"
[[ "$health" == *ok* ]] || die "宿主机访问 http://127.0.0.1:$MJ_DEV_PORT/api/health 失败（返回：${health:-无}）"

lan_ip="$(detect_lan_ip)"
ts_ip="$(detect_tailscale_ip)"

cat <<EOF

开发服务已启动（容器 ${cid:0:12}，机器人已开启）
  本机:       http://127.0.0.1:$MJ_DEV_PORT
EOF
if [[ -n "$lan_ip" ]]; then
    echo "  局域网:     http://$lan_ip:$MJ_DEV_PORT"
else
    echo "  局域网:     未探测到局域网地址"
fi
if [[ -n "$ts_ip" ]]; then
    echo "  Tailscale:  http://$ts_ip:$MJ_DEV_PORT"
else
    echo "  Tailscale:  未探测到 Tailscale 地址（tailscale 未运行？）"
fi
cat <<EOF

  健康检查:   curl http://127.0.0.1:$MJ_DEV_PORT/api/health
  生成邀请码: tools/invite.sh 4
  查看日志:   tools/logs.sh
  停止:       tools/dev-down.sh
  APK:        tools/build-apk.sh http://${lan_ip:-<地址>}:$MJ_DEV_PORT
EOF
