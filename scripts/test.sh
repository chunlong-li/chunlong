#!/bin/bash
# 冒烟测试（Robolectric）+ 界面截图
#
#   bash scripts/test.sh
#
# 截图产出到 docs/screenshots/。需要 JDK 17 + Android SDK 34 + Gradle。
# Robolectric 运行时会去下载 android-all 包：这里默认走离线目录 $ROBOLECTRIC_DEPS。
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

SRC="$(cd "$(dirname "$0")/.." && pwd)"
BUILD="${TEST_BUILD_DIR:-/tmp/chunlong-test}"
rm -rf "$BUILD"; mkdir -p "$BUILD"
rsync -rlt --no-perms --no-owner --no-group \
  --exclude build --exclude .gradle --exclude local.properties --exclude '*.apk' \
  "$SRC"/ "$BUILD"/ 2>/dev/null || cp -r "$SRC"/. "$BUILD"/
chmod -R u+rwX "$BUILD"
echo "sdk.dir=$ANDROID_HOME" > "$BUILD/local.properties"

# Robolectric 的 android-all 运行包：放本地目录，避免往不可写的 $HOME 下载
RL_DEPS="${ROBOLECTRIC_DEPS:-/tmp/rl-deps}"
if ! ls "$RL_DEPS"/android-all-instrumented-*.jar >/dev/null 2>&1; then
  cat >&2 <<TIP
⚠️  缺少 Robolectric 运行包（$RL_DEPS）
   下载一个即可（版本见 app/build.gradle.kts 的 robolectric 版本）：
   mkdir -p $RL_DEPS
   curl -L -o $RL_DEPS/android-all-instrumented-14-robolectric-10818077-i6.jar \\
     https://repo1.maven.org/maven2/org/robolectric/android-all-instrumented/14-robolectric-10818077-i6/android-all-instrumented-14-robolectric-10818077-i6.jar
TIP
  exit 1
fi

SHOTS=/tmp/chunlong-shots
rm -rf "$SHOTS"
cd "$BUILD"
gradle --no-daemon testReleaseUnitTest 2>&1 | tail -20

if [ -d "$SHOTS" ]; then
  mkdir -p "$SRC/docs/screenshots"
  cp -f "$SHOTS"/*.png "$SRC/docs/screenshots/" 2>/dev/null || true
  chmod 644 "$SRC"/docs/screenshots/*.png 2>/dev/null || true
  echo "✅ 截图已更新到 $SRC/docs/screenshots"
fi
