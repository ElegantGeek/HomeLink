#!/usr/bin/env bash
# HomeLink 构建脚本：legacy Xposed 入口 + R8 压缩 + targetSdk 29 + v1 签名，追求最小可安装体积
set -euo pipefail
export TZ=UTC

ROOT=$(cd "$(dirname "$0")" && pwd)
SDK=${ANDROID_HOME:-/home/user/Android/Sdk}
BT=${BUILD_TOOLS:-$SDK/build-tools/34.0.0}
ANDROID_JAR=${ANDROID_JAR:-$SDK/platforms/android-34/android.jar}
OUT=$ROOT/dist
SOURCE_DATE_EPOCH=${SOURCE_DATE_EPOCH:-1704067200}

fail() { echo "FAIL: $*" >&2; exit 1; }

pick_jdk17() {
  local c v
  for c in "${JAVA_HOME:-}" "/home/user/jdk-17.0.13+11"; do
    [[ -n "$c" && -x "$c/bin/javac" && -x "$c/bin/java" ]] || continue
    v=$("$c/bin/java" -version 2>&1 | awk -F'"' '/version/ {print $2}' | cut -d. -f1 || true)
    if [[ "$v" =~ ^[0-9]+$ ]] && (( v >= 17 )); then
      printf '%s\n' "$c"
      return 0
    fi
  done
  return 1
}
JDK=$(pick_jdk17) || fail "R8 需要 Java 17；请设置 JAVA_HOME 或安装 JDK 17"

ver() { sed -n "s/^$1=//p" "$ROOT/version.properties" | tr -d '\r'; }
VERSION_CODE=$(ver versionCode)
VERSION_NAME=$(ver versionName)
APK=$OUT/homelink-$VERSION_NAME.apk

rm -rf "$ROOT/build"
rm -f "$APK"
mkdir -p "$ROOT/build/classes" "$ROOT/build/r8" "$ROOT/build/stage" "$OUT"

find "$ROOT/src" "$ROOT/stubs" -name '*.java' | sort > "$ROOT/build/sources.txt"

"$JDK/bin/javac" -encoding UTF-8 --release 8 \
  -classpath "$ANDROID_JAR" \
  -d "$ROOT/build/classes" \
  @"$ROOT/build/sources.txt"

# R8：程序类只放模块，stubs 作 library；入口类和 Xposed 回调方法由 r8-rules.pro 保留
( cd "$ROOT/build/classes" && "$JDK/bin/jar" cf "$ROOT/build/program.jar" io )
( cd "$ROOT/build/classes" && "$JDK/bin/jar" cf "$ROOT/build/stubs.jar" de )
"$JDK/bin/java" -cp "$BT/lib/d8.jar" com.android.tools.r8.R8 \
  --release --min-api 26 \
  --lib "$ANDROID_JAR" \
  --lib "$ROOT/build/stubs.jar" \
  --pg-conf "$ROOT/r8-rules.pro" \
  --output "$ROOT/build/r8" \
  "$ROOT/build/program.jar"

DEX=$ROOT/build/r8/classes.dex
[[ -f $DEX ]] || fail "R8 没有产出 classes.dex"

# 推荐作用域是 res/values/arrays.xml 里的 string-array，经 Manifest meta-data xposedscope 引用；
# 先编译资源再 link，否则 @array/xposed_scope 解析不到。
"$BT/aapt2" compile --dir "$ROOT/res" -o "$ROOT/build/res.zip"

"$BT/aapt2" link -o "$ROOT/build/base.apk" \
  --manifest "$ROOT/AndroidManifest.xml" \
  -I "$ANDROID_JAR" \
  --min-sdk-version 26 \
  --target-sdk-version 29 \
  --version-code "$VERSION_CODE" \
  --version-name "$VERSION_NAME" \
  "$ROOT/build/res.zip"

cp "$ROOT/build/base.apk" "$ROOT/build/unsigned.apk"
cp "$DEX" "$ROOT/build/stage/classes.dex"
cp -R "$ROOT/assets" "$ROOT/build/stage/"

find "$ROOT/build/stage" -exec touch -d "@$SOURCE_DATE_EPOCH" {} +

( cd "$ROOT/build/stage" && zip -q -9 -D -X -r "$ROOT/build/unsigned.apk" classes.dex assets )

"$BT/zipalign" -f -p 4 "$ROOT/build/unsigned.apk" "$ROOT/build/aligned.apk"

KS=$ROOT/keystore/homelink.jks
if [[ -f $ROOT/keystore.properties ]]; then
  # shellcheck disable=SC1091
  source "$ROOT/keystore.properties"
else
  : "${KEY_STORE_PASSWORD:?需要 keystore.properties 或 KEY_STORE_PASSWORD}"
  : "${KEY_ALIAS:=homelink}"
  : "${KEY_KEY_PASSWORD:=$KEY_STORE_PASSWORD}"
fi

# v1-only：targetSdk 29 不受 Android 11 “target 30+ 必须 v2” 的限制；v2 会多 4 KB 签名块
"$BT/apksigner" sign \
  --ks "$KS" \
  --ks-key-alias "${KEY_ALIAS:-homelink}" \
  --ks-pass "pass:${KEY_STORE_PASSWORD:-}" \
  --key-pass "pass:${KEY_KEY_PASSWORD:-}" \
  --v1-signing-enabled true \
  --v2-signing-enabled false \
  --v3-signing-enabled false \
  --v4-signing-enabled false \
  --out "$APK" \
  "$ROOT/build/aligned.apk"

"$ROOT/verify.sh" "$APK"

echo "built: $APK"
