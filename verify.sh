#!/usr/bin/env bash
# HomeLink 发版校验：legacy 元数据、推荐作用域、R8 dex、v1 签名、targetSdk 29、包内白名单与哈希
set -euo pipefail

ROOT=$(cd "$(dirname "$0")" && pwd)
APK=${1:?用法: ./verify.sh <apk>}
SDK=${ANDROID_HOME:-/home/user/Android/Sdk}
BT=${BUILD_TOOLS:-$SDK/build-tools/34.0.0}
VERSION_CODE=$(sed -n 's/^versionCode=//p' "$ROOT/version.properties" | tr -d '\r')
VERSION_NAME=$(sed -n 's/^versionName=//p' "$ROOT/version.properties" | tr -d '\r')
PKG="io.github.elegantgeek.homelink"
ENTRY="io.github.elegantgeek.homelink.HomeLink"
TARGET_SDK=29

fail() { echo "FAIL: $*" >&2; exit 1; }
pass() { echo "OK: $*"; }

[[ -f $APK ]] || fail "APK 不存在: $APK"

TMP=$(mktemp -d)
TMP_SCOPE=$TMP/xposed_scope.txt
TMP_RES=$TMP/resources.txt
trap 'rm -rf "$TMP"' EXIT

# 1. 签名：v1-only；targetSdk 29 不受 Android 11 “target 30+ 必须 v2” 的限制
SIG=$("$BT/apksigner" verify --verbose --print-certs "$APK")
grep -q "Verified using v1 scheme (JAR signing): true" <<<"$SIG" || fail "v1 未启用"
grep -q "Verified using v2 scheme (APK Signature Scheme v2): false" <<<"$SIG" || fail "v2 不应启用"
grep -q "Verified using v3 scheme (APK Signature Scheme v3): false" <<<"$SIG" || fail "v3 不应启用"
grep -q "Verified using v4 scheme (APK Signature Scheme v4): false" <<<"$SIG" || fail "v4 不应启用"
[[ ! -f "$APK.idsig" ]] || fail "不应生成 .idsig"
pass "签名 v1 有效，v2/v3/v4 关闭"

# 2. 对齐
"$BT/zipalign" -c -p 4 "$APK" >/dev/null || fail "zipalign 未通过"
pass "zipalign 4 字节对齐"

# 3. badging
BADGING=$("$BT/aapt2" dump badging "$APK")
grep -q "package: name='$PKG'" <<<"$BADGING" || fail "包名不符"
grep -q "versionCode='$VERSION_CODE'" <<<"$BADGING" || fail "versionCode 不符"
grep -q "versionName='$VERSION_NAME'" <<<"$BADGING" || fail "versionName 不符"
grep -q "sdkVersion:'26'" <<<"$BADGING" || fail "minSdk 不符"
grep -q "targetSdkVersion:'$TARGET_SDK'" <<<"$BADGING" || fail "targetSdk 不符"
grep -q "application-label:'HomeLink'" <<<"$BADGING" || fail "应用名应为 HomeLink"
! grep -qi "application-debuggable" <<<"$BADGING" || fail "APK 不应是 debuggable"
! grep -qi "testOnly" <<<"$BADGING" || fail "APK 不应是 testOnly"
! grep -q "uses-permission" <<<"$BADGING" || fail "模块不应申请权限"
# Manifest 里不应显式声明任何 uses-feature / uses-permission 节点（aapt2 的 uses-implied-feature 是系统默认补的，不算）
! grep -qE 'E: (uses-permission|uses-feature)' <<<"$("$BT/aapt2" dump xmltree --file AndroidManifest.xml "$APK")" || fail "Manifest 不应声明 uses-permission / uses-feature"
pass "badging: $PKG $VERSION_NAME (code $VERSION_CODE), SDK 26/$TARGET_SDK, 非 debuggable / 无权限"

# 4. legacy 入口
ENTRIES=$(unzip -Z1 "$APK")
grep -qx "classes.dex" <<<"$ENTRIES" || fail "缺少 classes.dex"
grep -qx "assets/xposed_init" <<<"$ENTRIES" || fail "缺少 assets/xposed_init"
! grep -q "META-INF/xposed/" <<<"$ENTRIES" || fail "legacy 包不应包含 META-INF/xposed"
INIT=$(unzip -p "$APK" assets/xposed_init | tr -d '\r')
[[ "$INIT" == "$ENTRY" ]] || fail "xposed_init 应为 $ENTRY，实际: $INIT"
pass "legacy 入口: assets/xposed_init -> $ENTRY"

# 4.1 包内白名单：v1 签名会多 3 个 META-INF 文件
BAD=$(printf '%s\n' "$ENTRIES" | grep -v -E '^(AndroidManifest.xml|resources.arsc|classes.dex|assets/xposed_init|META-INF/MANIFEST.MF|META-INF/[A-Z0-9_-]+\.(SF|RSA))$' || true)
[[ -z $BAD ]] || fail "APK 含多余条目: $(tr '\n' ' ' <<<"$BAD")"
[[ $(grep -c . <<<"$ENTRIES") -eq 7 ]] || fail "APK 条目数应为 7，实际: $(grep -c . <<<"$ENTRIES")"
pass "APK 条目: 7 个（4 个正式 + 3 个 v1 签名）"

# 4.2 推荐作用域：Manifest meta-data xposedscope -> @array/xposed_scope（LSPosed 只认这条链路，
# legacy 模块读 assets/xposed_scope 是无效的）。这里直接从 APK 的 resources.arsc 里把数组捞出来验。
"$BT/aapt2" dump resources "$APK" > "$TMP_RES" 2>/dev/null || fail "aapt2 dump resources 失败"
python3 - "$TMP_RES" > "$TMP_SCOPE" <<'PY'
import re, sys
lines = open(sys.argv[1], encoding='utf-8', errors='replace').read().splitlines()
start = next((i for i, l in enumerate(lines) if 'array/xposed_scope' in l), None)
if start is None:
    sys.exit(0)
buf = []
for line in lines[start:]:
    buf.append(line)
    if line.rstrip().endswith(']'):
        break
for pkg in re.findall(r'"([^"]+)"', "\n".join(buf)):
    print(pkg)
PY
mapfile -t SCOPE < "$TMP_SCOPE" || true
[[ ${#SCOPE[@]} -eq 1 ]] || fail "推荐作用域应恰好 1 项 android，实际: ${#SCOPE[@]} 项（$(tr '\n' ' ' < "$TMP_SCOPE")）"
[[ "${SCOPE[0]}" == "android" ]] || fail "推荐作用域唯一项应为 android，实际: ${SCOPE[0]}"
pass "推荐作用域: 恰好 1 项 android"

MANIFEST=$("$BT/aapt2" dump xmltree --file AndroidManifest.xml "$APK")
# 取某个 meta-data 节点的所有属性行（从 name 所在行到下一个 E: meta-data 之前）
meta_node() {
  awk -v pat="name(0x01010003)=\"$1\"" 'index($0, pat) { hit=1; print; next } hit && /E: meta-data/ { exit } hit { print }' <<<"$MANIFEST"
}
MODULE_NODE=$(meta_node xposedmodule)
[[ -n "$MODULE_NODE" ]] || fail "Manifest 缺少 xposedmodule"
grep -qE 'value\(0x01010024\)=true' <<<"$MODULE_NODE" || fail "xposedmodule 必须为 true"
MIN_NODE=$(meta_node xposedminversion)
[[ -n "$MIN_NODE" ]] || fail "Manifest 缺少 xposedminversion"
grep -qE 'value\(0x01010024\)=82( |$)' <<<"$MIN_NODE" || fail "xposedminversion 必须为 82，实际: $MIN_NODE"
DESC_NODE=$(meta_node xposeddescription)
[[ -n "$DESC_NODE" ]] || fail "Manifest 缺少 xposeddescription"
grep -qE 'value\(0x01010024\)="[^"]+"' <<<"$DESC_NODE" || fail "xposeddescription 必须非空，实际: $DESC_NODE"
# 只允许这 4 个 meta-data 节点
[[ $(grep -c 'E: meta-data' <<<"$MANIFEST") -eq 4 ]] || fail "Manifest meta-data 应为 4 个（xposedmodule/description/minversion/scope）"
grep -q "xposedscope" <<<"$MANIFEST" || fail "Manifest 缺少 xposedscope meta-data（推荐作用域靠它）"
# LSPosed 读的是 app.metaData.getInt("xposedscope")，只有 android:resource 会被 PackageParser 存成 int 资源 id；
# 写成 android:value="@array/..." 时 TypedValue 是 TYPE_REFERENCE，Bundle 里根本不会存这个 key（静默失效）。
SCOPE_ID=$(sed -nE 's/.*resource (0x7f[0-9a-f]+) array\/xposed_scope.*/\1/p' "$TMP_RES" | head -1)
[[ -n "$SCOPE_ID" ]] || fail "resources.arsc 里找不到 array/xposed_scope"
SCOPE_NODE=$(meta_node xposedscope)
grep -qE "android:resource\(0x01010025\)=@${SCOPE_ID}" <<<"$SCOPE_NODE" || fail "xposedscope 必须用 android:resource 指向 $SCOPE_ID（@array/xposed_scope），实际: $SCOPE_NODE"
! grep -q "android:value(0x01010024)" <<<"$SCOPE_NODE" || fail "xposedscope 不能写成 android:value（不会进 Bundle，推荐作用域静默失效）"
pass "Manifest: xposedmodule=true / xposedminversion=82 / xposeddescription 非空 / xposedscope -> android:resource=@array/xposed_scope ($SCOPE_ID)"

# 5. dex：入口类保留，Hooker 允许被 R8 重命名；回调方法名必须保留
unzip -p "$APK" classes.dex > "$TMP/classes.dex"
DEX=$("$BT/dexdump" -f "$TMP/classes.dex")
CLASSES=$(grep "Class descriptor" <<<"$DEX" | sed -E "s/.*: 'L([^']*);'.*/\1/" | tr '/' '.')
[[ $(grep -c . <<<"$CLASSES") -eq 2 ]] || fail "dex 类数应为 2，实际: $(grep -c . <<<"$CLASSES")：$(tr '\n' ' ' <<<"$CLASSES")"
grep -qx "$ENTRY" <<<"$CLASSES" || fail "缺少入口类 $ENTRY"
pass "dex: 2 个类（入口 + R8 重命名后的 Hooker）"

# 5.1 入口类必须有公开无参构造：框架用 Class.newInstance() 实例化，缺了就 InstantiationException
DEXD=$("$BT/dexdump" -d "$TMP/classes.dex")
ENTRY_DISASM=$(awk -v pat="L${ENTRY//./\/};" '
  /Class descriptor/ { hit = (index($0, pat) > 0); if (hit) print; next }
  hit { print }
' <<<"$DEXD")
grep -q "name          : '<init>'" <<<"$ENTRY_DISASM" || fail "入口类缺少 <init> 构造（R8 被裁掉会导致模块无法实例化）"
grep -q "PUBLIC CONSTRUCTOR" <<<"$ENTRY_DISASM" || fail "入口类 <init> 不是 public 构造"
pass "入口类保留 public 无参构造 <init>"

# 5.2 Hooker 必须仍继承 XC_MethodHook 且保留了 beforeHookedMethod 回调名（R8 不能被裁掉/改名）
grep -q "beforeHookedMethod" <<<"$DEXD" || fail "dex 缺少 beforeHookedMethod 回调"
pass "Hooker 回调方法 beforeHookedMethod 保留"

# 6. 方法/类引用与无硬编码包名 / 口令
STRINGS=$(strings "$TMP/classes.dex")
for s in com.android.server.pm.ShortcutService hasShortcutHostPermissionInner hasShortcutHostPermission \
         findClassIfExists findMethodExactIfExists findAndHookMethod getObjectField setResult \
         mContext createContextAsUser callStaticMethod callMethod resolveActivity addCategory setPackage \
         getApplicationInfo beforeHookedMethod android.intent.category.HOME android.intent.action.MAIN; do
  grep -q "$s" <<<"$STRINGS" || fail "缺少引用/字符串 $s"
done
grep -q "loaded in system_server" <<<"$STRINGS" || fail "缺少加载日志文案 loaded in system_server"
grep -q "grant shortcut host permission to " <<<"$STRINGS" || fail "缺少放行日志文案 grant shortcut host permission to"
grep -q "no hook installed on this ROM" <<<"$STRINGS" || fail "缺少未装 Hook 日志文案 no hook installed on this ROM"
grep -q "HomeLink: " <<<"$STRINGS" || fail "缺少日志 tag HomeLink: "
! grep -qi "bitpit" <<<"$STRINGS" || fail "dex 仍含 hardcode 包名 bitpit"
grep -q "com.android.systemui" <<<"$STRINGS" || fail "dex 缺少 systemui 排除项"
grep -q "io.github.elegantgeek.homelink" <<<"$STRINGS" || fail "dex 缺少模块自身包名排除项"
if [[ -f "$ROOT/keystore.properties" ]]; then
  # shellcheck disable=SC1091
  source "$ROOT/keystore.properties"
  ALL_TEXT="$STRINGS
$MANIFEST
$(cat "$TMP_RES")"
  for pw in "${KEY_STORE_PASSWORD:-}" "${KEY_KEY_PASSWORD:-}"; do
    [[ -n "$pw" ]] || continue
    ! grep -Fq "$pw" <<<"$STRINGS" || fail "dex 含发布口令"
    ! grep -Fq "$pw" <<<"$ALL_TEXT" || fail "APK 的 Manifest/资源里含发布口令"
  done
  pass "引用齐全，无 hardcode 包名/发布口令（dex + Manifest + resources 均已比对两项）"
else
  # 源码包不带 keystore.properties，此时无法比对：显式提示，避免“看起来扫过了”的假绿
  pass "引用齐全，无 hardcode 包名"
  echo "NOTE: 未找到 keystore.properties，跳过口令比对（源码包属正常情况，发布前请在含密钥的副本里复跑）"
fi

# 7. 哈希与体积
SIZE=$(stat -c%s "$APK")
SHA=$(sha256sum "$APK" | awk '{print $1}')
pass "大小 $SIZE B"
pass "SHA-256 $SHA"