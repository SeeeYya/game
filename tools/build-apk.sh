#!/usr/bin/env bash
# 构建 debug APK 并打印路径。
#   tools/build-apk.sh [服务器地址]
# 地址写入 BuildConfig.DEFAULT_SERVER_URL，仅作登录页默认值，安装后仍可在登录页修改。
# 不传地址时使用 android/build.gradle.kts 中的默认值（本机局域网地址）。
# 示例：tools/build-apk.sh http://100.65.41.58:18300
#       tools/build-apk.sh https://mj.example.com
set -euo pipefail
TOOLS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=tools/env.sh
source "$TOOLS_DIR/env.sh"
# shellcheck source=tools/lib.sh
source "$TOOLS_DIR/lib.sh"

usage() { echo "用法：$0 [服务器地址，如 http://192.168.10.40:18300]" >&2; exit 2; }
(( $# <= 1 )) || usage

[[ -d "${ANDROID_HOME:-}" ]] || die "未找到 Android SDK（ANDROID_HOME=${ANDROID_HOME:-}），见 README 开发环境"

gradle_args=(:android:assembleDebug --console=plain)
if (( $# == 1 )); then
    url="${1%/}"
    [[ "$url" =~ ^https?://[^/[:space:]]+(/[^[:space:]]*)?$ ]] || die "服务器地址须以 http:// 或 https:// 开头：$1"
    gradle_args+=("-Pmj.serverUrl=$url")
    log "服务器默认地址：$url"
else
    log "未指定服务器地址，使用构建脚本中的默认值"
fi

(cd "$REPO_ROOT" && ./gradlew "${gradle_args[@]}")

apk_dir="$REPO_ROOT/android/build/outputs/apk/debug"
shopt -s nullglob
apks=("$apk_dir"/*.apk)
shopt -u nullglob
(( ${#apks[@]} > 0 )) || die "构建完成但未找到 APK（$apk_dir）"

for apk in "${apks[@]}"; do
    printf '%s\n' "$apk"
done
log "安装到已连接的手机：adb install -r ${apks[0]}"
