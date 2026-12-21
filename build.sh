#!/usr/bin/env bash
# 用 Android SDK 工具链直接构建 WFD 探测 APK（不依赖 Gradle/AGP）。
# 用法: ANDROID_SDK=/path/to/sdk ./build.sh [输出APK路径]
set -euo pipefail

SDK="${ANDROID_SDK:-/opt/android-sdk}"
OUT="${1:-dist/WfdProbe.apk}"
BT="$SDK/build-tools/34.0.0"
PLAT="$SDK/platforms/android-34/android.jar"

[ -x "$BT/aapt2" ] || { echo "缺少 aapt2: $BT"; exit 1; }
[ -f "$PLAT" ] || { echo "缺少 android.jar: $PLAT"; exit 1; }

ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT"
WORK="$ROOT/.build"
rm -rf "$WORK"
mkdir -p "$WORK/res" "$WORK/classes" "$WORK/dex" "$WORK/gen" "$(dirname "$OUT")"

echo "[1/6] 编译资源 (aapt2 compile)"
"$BT/aapt2" compile --dir app/src/main/res -o "$WORK/compiled.flata"

echo "[2/6] 链接资源 + 生成 R.java (aapt2 link)"
"$BT/aapt2" link \
  -o "$WORK/base.apk" \
  -I "$PLAT" \
  --manifest app/src/main/AndroidManifest.xml \
  --java "$WORK/gen" \
  --min-sdk-version 23 \
  --target-sdk-version 34 \
  --version-code 1 \
  --version-name 1.0 \
  "$WORK/compiled.flata"

echo "[3/6] 编译 Java (javac)"
find "$WORK/gen" app/src/main/java -name '*.java' > "$WORK/sources.txt"
javac -source 8 -target 8 \
  -bootclasspath "$PLAT" \
  -classpath "$PLAT" \
  -d "$WORK/classes" @"$WORK/sources.txt" 2>&1 | grep -v "bootstrap class path" || true

echo "[4/6] 生成 DEX (d8)"
find "$WORK/classes" -name '*.class' > "$WORK/classlist.txt"
"$BT/d8" --lib "$PLAT" --output "$WORK/dex" @"$WORK/classlist.txt"

echo "[5/6] 打包 DEX 进 APK"
cd "$WORK" && cp classes.dex "$WORK/dex/" 2>/dev/null || true
cd "$ROOT"
# 把 classes.dex 加进 base.apk（aapt2 link 的产物已含资源和 manifest）
cp "$WORK/base.apk" "$WORK/final.apk"
(cd "$WORK/dex" && zip -q "$WORK/final.apk" classes.dex)

echo "[6/6] 对齐 + 签名"
"$BT/zipalign" -f 4 "$WORK/final.apk" "$WORK/aligned.apk"
if [ ! -f signing/debug.jks ]; then
  mkdir -p signing
  keytool -genkeypair -v -keystore signing/debug.jks \
    -alias wfdprobe -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass wfdprobe123 -keypass wfdprobe123 \
    -dname "CN=WFDProbe, OU=Probe, O=Probe, L=NA, ST=NA, C=CN" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks signing/debug.jks \
  --ks-key-alias wfdprobe --ks-pass pass:wfdprobe123 \
  --key-pass pass:wfdprobe123 --v1-signing-enabled true \
  --v2-signing-enabled true --out "$OUT" "$WORK/aligned.apk"

"$BT/apksigner" verify "$OUT" && echo "签名校验通过"
ls -lh "$OUT"
echo "DONE: $OUT"
