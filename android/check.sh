#!/bin/sh
# 纯函数断言：桌面 JDK 直接跑，不需要设备、不需要 Android SDK。
# 只需 MarketMath.java + test/MarketMathCheck.java，几秒钟出结果。
set -e
ROOT="$(cd "$(dirname "$0")" && pwd)"
JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk}"
OUT="${TMPDIR:-/tmp}/aurora-check"
rm -rf "$OUT"
mkdir -p "$OUT"
"$JAVA_HOME/bin/javac" -encoding UTF-8 -d "$OUT" \
  "$ROOT/java/com/miya/aurora/MarketMath.java" \
  "$ROOT/java/com/miya/aurora/Box.java" \
  "$ROOT/java/com/miya/aurora/Layouts.java" \
  "$ROOT/test/com/miya/aurora/MarketMathCheck.java" \
  "$ROOT/test/com/miya/aurora/LayoutCheck.java" 2>&1 | grep -v '^Note:' || true
"$JAVA_HOME/bin/java" -cp "$OUT" com.miya.aurora.MarketMathCheck
"$JAVA_HOME/bin/java" -cp "$OUT" com.miya.aurora.LayoutCheck
