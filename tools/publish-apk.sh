#!/usr/bin/env bash
# 构建正式 APK 并发布到服务器，App 会自动发现新版本。新玩家可从固定链接 /app/latest.apk 安装。
#   tools/publish-apk.sh [--required] [--skip-build] <ssh目标> <更新说明>
# --required 要求所有旧版本先更新，只用于协议不兼容的改动。--skip-build 发布已构建好的 APK。
# 服务器地址可用 MJ_PUBLIC_URL 覆盖，会同时写入 APK 作为默认服务器和更新源。
set -euo pipefail
TOOLS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=tools/env.sh
source "$TOOLS_DIR/env.sh"
# shellcheck source=tools/lib.sh
source "$TOOLS_DIR/lib.sh"

required=0
build=1
while [[ "${1:-}" == --* ]]; do
    case "$1" in
        --required) required=1 ;;
        --skip-build) build=0 ;;
        *) die "未知选项：$1" ;;
    esac
    shift
done
(( $# == 2 )) || die "用法：$0 [--required] [--skip-build] <ssh目标> <更新说明>"
target="$1"
notes="$2"
[[ -n "$target" && "$target" != -* && "$target" != *[[:space:]]* ]] || die "ssh 目标无效"
url="${MJ_PUBLIC_URL:-https://8.134.134.53:18443}"
remote=/var/www/linshui-mj/app

# versionCode 取提交数，未提交的改动会让两个不同的包使用同一版本号。
[[ -z "$(git -C "$REPO_ROOT" status --porcelain)" ]] || die "工作区有未提交的改动，请先提交"
(( build )) && "$TOOLS_DIR/build-release.sh" "$url" >&2

apk="$REPO_ROOT/android/build/outputs/apk/release/android-release.apk"
[[ -s "$apk" ]] || die "未找到 $apk"
badging="$("$ANDROID_HOME/build-tools/35.0.0/aapt2" dump badging "$apk" | head -n 1)"
code="$(sed -n "s/.* versionCode='\([0-9]*\)'.*/\1/p" <<< "$badging")"
name="$(sed -n "s/.* versionName='\([^']*\)'.*/\1/p" <<< "$badging")"
[[ "$code" =~ ^[0-9]+$ && "$name" == *"+$(git -C "$REPO_ROOT" rev-parse --short HEAD)" ]] \
    || die "APK（$name）不是由当前提交构建的，请去掉 --skip-build"
unzip -p "$apk" 'classes*.dex' | LC_ALL=C grep -aF "$url" >/dev/null || die "APK 的默认服务器不是 $url"

# 只有服务器明确返回 404 才视为首次发布，其他失败一律中止，避免误发旧版本。
old="$(mktemp)"
manifest="$(mktemp)"
trap 'rm -f "$old" "$manifest"' EXIT
status="$(curl -sS -m 20 -o "$old" -w '%{http_code}' "$url/app/version.json")"
case "$status" in
    200) online="$(python3 -I -c 'import json,sys; print(json.load(open(sys.argv[1]))["versionCode"])' "$old")" ;;
    404) online=0 ;;
    *) die "读取线上版本失败：HTTP $status" ;;
esac
(( code > online )) || die "线上已是 $online，本次为 $code，版本号必须增大"

file="xinan-quesheng-$code.apk"
sum="$(sha256sum "$apk" | cut -d' ' -f1)"
python3 -I - "$old" "$code" "$name" "$required" "$file" "$(stat -c %s "$apk")" "$sum" "$notes" > "$manifest" <<'PY'
import json, sys
old, code, name, required, file, size, sha, notes = sys.argv[1:]
try:
    minimum = json.load(open(old)).get("minVersionCode", 0)
except ValueError:
    minimum = 0
json.dump({"versionCode": int(code), "versionName": name, "minVersionCode": int(code) if required == "1" else minimum,
           "file": file, "size": int(size), "sha256": sha, "notes": notes}, sys.stdout, ensure_ascii=False, indent=2)
PY

log "上传 $file"
scp -q -- "$apk" "$target:$remote/$file.part"
scp -q -- "$manifest" "$target:$remote/version.json.part"
# 先放好安装包再替换版本信息，正在下载旧包的人不受影响。只保留最近三个包。
ssh -T -- "$target" "set -eu; cd '$remote'; chmod 644 '$file.part' version.json.part
echo '$sum  $file.part' | sha256sum -c --quiet
mv '$file.part' '$file'; ln -sfn '$file' latest.apk; mv version.json.part version.json
ls -1v xinan-quesheng-*.apk | head -n -3 | xargs -r rm --"

[[ "$(curl -fsS -m 20 "$url/app/version.json" | sha256sum)" == "$(sha256sum < "$manifest")" ]] || die "线上版本信息与本次发布不一致"
[[ "$(curl -fsS -m 300 "$url/app/latest.apk" | sha256sum | cut -d' ' -f1)" == "$sum" ]] || die "线上安装包校验失败"
log "已发布 $name，安装链接：$url/app/latest.apk"
