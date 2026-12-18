#!/usr/bin/env bash
# 构建签名、压缩的正式 APK。首次使用后请离线备份密钥和 keystore.properties。
#   tools/build-release.sh [服务器地址]
# 仅在隔离环境试打包时设 MJ_OFFLINE_TEST=1，离线构建且跳过需另行下载的 lint。
set -euo pipefail
TOOLS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=tools/env.sh
source "$TOOLS_DIR/env.sh"
# shellcheck source=tools/lib.sh
source "$TOOLS_DIR/lib.sh"

(( $# <= 1 )) || die "用法：$0 [服务器地址，如 https://mj.example.com]"
[[ -d "${ANDROID_HOME:-}" ]] || die "未找到 Android SDK，见 README 开发环境"

gradle_args=(:android:assembleRelease --console=plain --max-workers=2)
if [[ "${MJ_OFFLINE_TEST:-0}" == 1 ]]; then
    log "离线试打包，跳过 lintVitalRelease。正式交付请使用默认构建。"
    gradle_args+=(--offline -x :android:lintVitalRelease)
fi
if (( $# == 1 )); then
    url="${1%/}"
    [[ "$url" =~ ^https?://[^/[:space:]]+(/[^[:space:]]*)?$ && "$url" != *[\"\\?#@]* ]] \
        || die "服务器地址须为 http 或 https 基址"
    gradle_args+=("-Pmj.serverUrl=$url")
    log "服务器默认地址：$url"
fi

properties="$REPO_ROOT/keystore.properties"
key_dir="$HOME/.config/linshui-mj"
key="$key_dir/release.jks"

generate_key() (
    umask 077
    mkdir -p "$key_dir"
    # 多个工作树首次构建可能同时到达这里，禁止覆盖已有的签名身份。
    exec 9<"$key_dir"
    flock -x 9
    [[ ! -f "$properties" ]] || return 0
    [[ ! -e "$key" && ! -L "$key" ]] || die "已有 $key，请从备份恢复 $properties"
    [[ ! -L "$properties" ]] || die "请检查 $properties 的链接目标"
    tmp="$(mktemp -d "$key_dir/.signing.XXXXXXXX")"
    trap 'rm -rf -- "$tmp"' EXIT
    MJ_KEY_PASS="$(openssl rand -hex 32)"
    export MJ_KEY_PASS
    keytool -genkeypair -keystore "$tmp/release.jks" -storetype JKS -alias linshui \
        -storepass:env MJ_KEY_PASS -keypass:env MJ_KEY_PASS -keyalg RSA -keysize 3072 \
        -validity 10950 -dname "CN=Linshui Mahjong" -noprompt
    {
        printf 'storeFile=%s\n' "$key"
        printf 'storePassword=%s\n' "$MJ_KEY_PASS"
        printf 'keyAlias=linshui\n'
        printf 'keyPassword=%s\n' "$MJ_KEY_PASS"
    } > "$tmp/keystore.properties"
    # 写入配置失败时仍可找回对应口令。硬链接只在目标不存在时创建。
    trap 'log "签名写入中断，密钥和配置保存在 $tmp，请检查后恢复。"' EXIT
    ln "$tmp/release.jks" "$key"
    install -T -m 600 "$tmp/keystore.properties" "$properties"
    trap - EXIT
    rm -rf -- "$tmp"
    log "已生成签名。请加密离线备份 $key 和 $properties，后续覆盖升级需使用同一密钥。"
)

if [[ ! -f "$properties" ]]; then
    generate_key
fi
(cd "$REPO_ROOT" && ./gradlew "${gradle_args[@]}")

apk="$REPO_ROOT/android/build/outputs/apk/release/android-release.apk"
[[ -s "$apk" ]] || die "未找到签名 APK：$apk"
"$ANDROID_HOME/build-tools/35.0.0/apksigner" verify "$apk"

# 在实际压缩的 DEX 中核对登录、牌局、战绩序列化器。真机验证时用此 APK
# 兑换邀请码，重开恢复登录，入座出牌并查看战绩，覆盖 HTTP 及双向 WS 编解码。
for type in 'shared/AuthResponse' 'shared/ServerMsg$RoomUpdate' 'shared/ClientMsg$Play' \
            'shared/MatchDetail' 'rules/api/RoundView' 'rules/api/Action$Discard'; do
    unzip -p "$apk" 'classes*.dex' | LC_ALL=C grep -aF "Lmj/$type\$\$serializer;" >/dev/null \
        || die "压缩后缺少协议序列化器：$type"
done
log "签名与协议序列化器检查通过"
printf '%s\n' "$apk"
