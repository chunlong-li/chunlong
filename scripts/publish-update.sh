#!/bin/bash
# 把当前 APK 发布到更新网关（App 里「设置 → 检查 App 更新」读的就是这个清单）
#
#   bash scripts/publish-update.sh "更新说明，可用；分号分隔"
#
# 做的事：
#   1) 找最新的 chunlong-v*.apk（先跑 scripts/build.sh）
#   2) 拷到网关目录 $CHUNLONG_GW_DIR
#   3) 写 latest.json（versionCode / versionName / url / size / sha256 / notes）
#   4) 公网校验清单与包
set -euo pipefail

SRC="$(cd "$(dirname "$0")/.." && pwd)"
[ -f "$(dirname "$0")/local.env" ] && . "$(dirname "$0")/local.env"
GW_DIR="${CHUNLONG_GW_DIR:-}"
BASE_URL="${CHUNLONG_UPDATE_BASE:-https://zupu-update.lijiacore.com:4440/chunlong}"
NOTES="${1:-春龙开源新版本}"

APK=$(ls -t "$SRC"/chunlong-v*-release.apk 2>/dev/null | head -1 || true)
if [ -z "$APK" ] || [ ! -f "$APK" ]; then
  echo "❌ 没找到 chunlong-v*-release.apk，先跑：bash $SRC/scripts/build.sh" >&2
  exit 1
fi

VN=$(basename "$APK" | sed -E 's/^chunlong-v(.*)-release\.apk$/\1/')
VC=$(awk -F'= *' '/versionCode = /{print $2; exit}' "$SRC/app/build.gradle.kts" | tr -d ' ')
SIZE=$(stat -c%s "$APK")
SHA=$(sha256sum "$APK" | awk '{print $1}')

if [ -z "$VC" ]; then
  echo "❌ 读不到 versionCode（$SRC/app/build.gradle.kts）" >&2
  exit 1
fi

echo "APK    : $APK"
echo "版本   : $VN (versionCode $VC)"
echo "大小   : $SIZE 字节"
echo "sha256 : $SHA"

[ -z "$GW_DIR" ] && { echo "❌ 没设网关目录：export CHUNLONG_GW_DIR=... 或写进 scripts/local.env" >&2; exit 1; }
mkdir -p "$GW_DIR"
DEST="$GW_DIR/chunlong-v$VN.apk"
cp -f "$APK" "$DEST"
chmod 644 "$DEST"

# 清单：字段与 AppUpdate.kt 的读取保持一致
cat > "$GW_DIR/latest.json" <<JSON
{
  "versionCode": $VC,
  "versionName": "$VN",
  "url": "$BASE_URL/chunlong-v$VN.apk",
  "size": $SIZE,
  "sha256": "$SHA",
  "minSdk": 24,
  "releaseAt": "$(date +%F)",
  "notes": "$NOTES"
}
JSON
chmod 644 "$GW_DIR/latest.json"

# 旧包只留最近 3 个，别把网关占满
ls -t "$GW_DIR"/chunlong-v*.apk 2>/dev/null | tail -n +4 | xargs -r rm -f

echo
echo "已发布到：$GW_DIR"
echo "校验："
code=$(curl -sk -o /dev/null -w '%{http_code}' --max-time 15 "$BASE_URL/latest.json" || echo 000)
echo "  $BASE_URL/latest.json -> HTTP $code"
code=$(curl -sk -o /dev/null -w '%{http_code}' --max-time 20 "$BASE_URL/chunlong-v$VN.apk" || echo 000)
echo "  $BASE_URL/chunlong-v$VN.apk -> HTTP $code"
echo
echo "完成。App 里 设置 → 检查 App 更新 即可看到 $VN。"
