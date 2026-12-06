#!/bin/bash
# 编译「春龙开源」Android 客户端（release 签名）
#
#   bash scripts/build.sh
#
# 产物：
#   <项目>/chunlong-v<版本>-release.apk
#   $APP_OUT_DIR/chunlong-v<版本>-release.apk（默认 <项目>/dist，可用 APP_OUT_DIR 指定）
#
# 需要：JDK 17、Android SDK 34、Gradle 8.x。
# 工具链：export ANDROID_TOOLCHAIN=<含 jdk17/android-sdk/gradle-8.7 的目录>，
# 或者直接 export JAVA_HOME / ANDROID_HOME / PATH 用系统 gradle。
# 本机配置可写进 scripts/local.env（已在 .gitignore 里）。
set -e

[ -f "$(dirname "$0")/local.env" ] && . "$(dirname "$0")/local.env"
TC="${ANDROID_TOOLCHAIN:-}"
if [ -d "$TC/jdk17" ]; then
  export JAVA_HOME="${JAVA_HOME:-$TC/jdk17}"
  export ANDROID_HOME="${ANDROID_HOME:-$TC/android-sdk}"
  export GRADLE_USER_HOME="${GRADLE_USER_HOME:-$TC/gh}"
  export PATH="$TC/gradle-8.7/bin:$JAVA_HOME/bin:$PATH"
fi
export LANG="${LANG:-C.UTF-8}" LC_ALL="${LC_ALL:-C.UTF-8}"
export GRADLE_OPTS="${GRADLE_OPTS:--Dorg.gradle.native=false}"

SRC="$(cd "$(dirname "$0")/.." && pwd)"
PKG_DIR="${APP_OUT_DIR:-$SRC/dist}"

# 必须在纯 ASCII 路径下编译（中文路径会让 aapt / keytool 报「文件不存在」）
BUILD="${BUILD_DIR:-/tmp/chunlong-build}"
chmod -R u+rwX "$BUILD" 2>/dev/null || true
rm -rf "$BUILD" 2>/dev/null || { chmod -R u+rwX "$BUILD"; rm -rf "$BUILD"; }
mkdir -p "$BUILD"
rsync -rlt --no-perms --no-owner --no-group \
  --exclude build --exclude .gradle --exclude local.properties --exclude '*.apk' \
  "$SRC"/ "$BUILD"/ 2>/dev/null || cp -r --no-preserve=mode,ownership "$SRC"/. "$BUILD"/
chmod -R u+rwX "$BUILD"
echo "sdk.dir=$ANDROID_HOME" > "$BUILD/local.properties"

cd "$BUILD"
gradle --no-daemon assembleRelease 2>&1 | tail -30

VN=$(awk -F'"' '/versionName = /{print $2; exit}' "$BUILD/app/build.gradle.kts")
VC=$(awk -F'= *' '/versionCode = /{print $2; exit}' "$BUILD/app/build.gradle.kts" | tr -d ' ')

APK="$BUILD/app/build/outputs/apk/release/app-release.apk"
[ -f "$APK" ] || { echo "❌ 没有产出 APK：$APK" >&2; exit 1; }

OUT="$SRC/chunlong-v${VN}-release.apk"
cp -f "$APK" "$OUT"
mkdir -p "$PKG_DIR" 2>/dev/null || true
cp -f "$APK" "$PKG_DIR/chunlong-v${VN}-release.apk" 2>/dev/null || true
chmod 644 "$OUT" 2>/dev/null || true
chmod 644 "$PKG_DIR/chunlong-v${VN}-release.apk" 2>/dev/null || true

find "$SRC" -maxdepth 1 -name 'chunlong-v*-release.apk' ! -name "chunlong-v${VN}-release.apk" -delete 2>/dev/null || true

echo
echo "✅ 编译完成"
echo "   源码产物：$OUT"
[ -f "$PKG_DIR/chunlong-v${VN}-release.apk" ] && echo "   安装包  ：$PKG_DIR/chunlong-v${VN}-release.apk"
echo "   版本    ：v${VN} (versionCode ${VC})  大小：$(stat -c%s "$OUT") 字节"
