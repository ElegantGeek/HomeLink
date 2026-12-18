#!/usr/bin/env bash
# HomeLink 纯 JVM 逻辑测试：用 fake android.* / fake Xposed API 跑 HomeLink.java 的真实分支，不需要设备。
set -euo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$HERE/../.." && pwd)
JDK=${JAVA_HOME:-/home/user/jdk-17.0.13+11}
[[ -x "$JDK/bin/javac" ]] || JDK=$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")

OUT=$ROOT/build/logic-test
rm -rf "$OUT"
mkdir -p "$OUT"

{
  find "$HERE/fake" -name '*.java'
  echo "$ROOT/src/io/github/elegantgeek/homelink/HomeLink.java"
  echo "$HERE/LogicTest.java"
} | sort > "$OUT/sources.txt"

# 注意：classpath 里不放 android.jar —— 全部走 test/logic/fake 下的假实现
"$JDK/bin/javac" -encoding UTF-8 --release 17 -d "$OUT" @"$OUT/sources.txt"
"$JDK/bin/java" -cp "$OUT" LogicTest