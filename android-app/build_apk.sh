#!/bin/bash
# 手动构建「我的游戏库」APK（无需 Gradle/AGP）
set -e

SDK=${ANDROID_SDK_ROOT:-/opt/android-sdk}
BT="$SDK/build-tools/35.0.0"
PLATFORM="$SDK/platforms/android-35/android.jar"
APP_DIR="$(cd "$(dirname "$0")" && pwd)"
WORK=/tmp/gamelib_build
OUT_NAME="我的游戏库"

echo "==> 清理工作目录"
rm -rf "$WORK"; mkdir -p "$WORK/classes" "$WORK/dex"

echo "==> 1/7 准备 assets（拷贝网页资源）"
rm -rf "$APP_DIR/assets"
mkdir -p "$APP_DIR/assets"
cp "$APP_DIR/../index.html" "$APP_DIR/assets/"
cp "$APP_DIR/../games.js" "$APP_DIR/assets/"
cp -r "$APP_DIR/../assets" "$APP_DIR/assets/"
echo "    assets 大小: $(du -sh "$APP_DIR/assets" | cut -f1)"

echo "==> 2/7 aapt2 编译资源"
"$BT/aapt2" compile --dir "$APP_DIR/res" -o "$WORK/res.zip"

echo "==> 3/7 aapt2 链接（生成含资源/清单/资产的 APK）"
"$BT/aapt2" link \
  -o "$WORK/base.apk" \
  -I "$PLATFORM" \
  --manifest "$APP_DIR/AndroidManifest.xml" \
  -R "$WORK/res.zip" \
  -A "$APP_DIR/assets" \
  --auto-add-overlay \
  --no-version-vectors

echo "==> 4/7 javac 编译 Java"
javac -source 1.8 -target 1.8 -bootclasspath "$PLATFORM" \
  -d "$WORK/classes" \
  "$APP_DIR/java/com/example/gamelib/MainActivity.java" 2>"$WORK/javac.log" || {
    echo "    javac 失败，尝试 -cp 方式..."
    javac -source 1.8 -target 1.8 -cp "$PLATFORM" \
      -d "$WORK/classes" \
      "$APP_DIR/java/com/example/gamelib/MainActivity.java"
  }

echo "==> 5/7 d8 生成 classes.dex"
"$BT/d8" --release --lib "$PLATFORM" --min-api 24 \
  --output "$WORK/dex" \
  "$WORK"/classes/com/example/gamelib/*.class

echo "==> 6/7 打包并 zipalign"
cp "$WORK/base.apk" "$WORK/unsigned.apk"
(cd "$WORK/dex" && zip -q "$WORK/unsigned.apk" classes.dex)
"$BT/zipalign" -f 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"

echo "==> 7/7 签名"
KS="$APP_DIR/release.keystore"
if [ ! -f "$KS" ]; then
  keytool -genkeypair -v -keystore "$KS" -alias gamelib \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass gamelib123 -keypass gamelib123 \
    -dname "CN=My Game Library, OU=Personal, O=Personal, L=Shanghai, ST=Shanghai, C=CN" >/dev/null 2>&1
fi
OUT="$APP_DIR/../$OUT_NAME.apk"
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:gamelib123 --key-pass pass:gamelib123 \
  --out "$OUT" "$WORK/aligned.apk"

echo "==> 验证签名"
"$BT/apksigner" verify --verbose "$OUT" | head -5
echo ""
echo "构建完成：$OUT ($(du -h "$OUT" | cut -f1))"
