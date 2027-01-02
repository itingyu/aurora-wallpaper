#!/bin/sh
# Build 极光壁纸 (live wallpaper) without Gradle.
# 工程根 = 本脚本所在目录（可在任意 cwd 下执行：sh /path/to/android/build.sh）
# 可选环境变量：ANDROID_SDK（默认 /opt/android-sdk）、BUILD_TOOLS、ANDROID_PLATFORM、JAVA_HOME
set -e
ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_SDK:-/opt/android-sdk}"
BT="${BUILD_TOOLS:-$SDK/build-tools/35.0.0}"
PLAT="${ANDROID_PLATFORM:-$SDK/platforms/android-34/android.jar}"
export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk}"
export PATH="$JAVA_HOME/bin:$PATH"
OUT="$ROOT/build"

# 版本号唯一来源：AndroidManifest.xml（这里不再另写一份）
VF="$(sed -n 's/.*android:versionCode="\([0-9][0-9]*\)".*/\1/p' "$ROOT/AndroidManifest.xml" | head -1)"
VN="$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' "$ROOT/AndroidManifest.xml" | head -1)"
if [ -z "$VF" ] || [ -z "$VN" ]; then
  echo "missing android:versionCode / android:versionName in $ROOT/AndroidManifest.xml" >&2
  exit 1
fi
echo "== version $VN ($VF) from AndroidManifest.xml"

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "== aapt2 compile"
"$BT/aapt2" compile --dir "$ROOT/res" -o "$OUT/res.zip"

echo "== aapt2 link"
"$BT/aapt2" link -o "$OUT/base.apk" -I "$PLAT" \
  --manifest "$ROOT/AndroidManifest.xml" \
  --java "$OUT/gen" \
  --min-sdk-version 26 --target-sdk-version 34 \
  --version-code "$VF" --version-name "$VN" \
  --auto-add-overlay "$OUT/res.zip"

echo "== javac"
find "$OUT/gen" "$ROOT/java" -name '*.java' > "$OUT/sources.txt"
# 第三方 jar 放 libs/：readability4j（正文抽取）+ jsoup + kotlin-stdlib + slf4j-api；md 转换仍用自研 ArticleReader
LIBS="$ROOT/libs"
javac -encoding UTF-8 -source 8 -target 8 -nowarn \
  -bootclasspath "$PLAT" -classpath "$PLAT:$LIBS/*" \
  -d "$OUT/classes" @"$OUT/sources.txt" > "$OUT/javac.log" 2>&1 || { cat "$OUT/javac.log"; exit 1; }

echo "== d8"
"$BT/d8" --release --lib "$PLAT" --min-api 26 --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class') "$LIBS"/*.jar

echo "== package"
cd "$OUT/dex" && zip -q -j "$OUT/base.apk" classes.dex

echo "== zipalign"
# 35.0.0 的 zipalign 在本机是裸 x86 二进制跑不起来，优先用 36.0.0（qemu 包装），没有就退回同版本
ZIPALIGN="$SDK/build-tools/36.0.0/zipalign"
[ -x "$ZIPALIGN" ] || ZIPALIGN="$BT/zipalign"
"$ZIPALIGN" -f -p 4 "$OUT/base.apk" "$OUT/aligned.apk"

echo "== sign"
# 签名口令：优先环境变量 AURORA_KS_PASS，其次本地 android/keystore.pass（不入库，可用 -n 避免换行）
KS_PASS="${AURORA_KS_PASS:-}"
if [ -z "$KS_PASS" ] && [ -f "$ROOT/keystore.pass" ]; then KS_PASS="$(tr -d '\r\n' < "$ROOT/keystore.pass")"; fi
if [ -z "$KS_PASS" ]; then echo "missing signing pass: set AURORA_KS_PASS or create android/keystore.pass" >&2; exit 1; fi

if [ ! -f "$ROOT/keystore.jks" ]; then
  keytool -genkeypair -keystore "$ROOT/keystore.jks" -alias aurora -keyalg RSA -keysize 2048 \
    -validity 10000 -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -dname "CN=Aurora Wallpaper, O=Miya, C=CN" >/dev/null 2>&1
fi
# key 口令单独可配：老 keystore 的 keypass 就是 aurora123，换口令时不用改脚本
KS_KEY_PASS="${AURORA_KEY_PASS:-$KS_PASS}"
"$BT/apksigner" sign --ks "$ROOT/keystore.jks" --ks-pass "pass:$KS_PASS" \
  --key-pass "pass:$KS_KEY_PASS" --ks-key-alias aurora \
  --out "$OUT/AuroraWallpaper.apk" "$OUT/aligned.apk"

"$BT/apksigner" verify --print-certs "$OUT/AuroraWallpaper.apk" | head -4
ls -la "$OUT/AuroraWallpaper.apk"
