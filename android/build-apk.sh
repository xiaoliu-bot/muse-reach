#!/usr/bin/env bash
# 手工构建 debug APK（不依赖 Gradle 下载）：aapt2 + kotlinc + d8 + apksigner
# 需要环境变量：JAVA_HOME、ANDROID_HOME、KOTLINC_HOME
set -euo pipefail
cd "$(dirname "$0")"
export PATH="$JAVA_HOME/bin:$PATH"
BT="$ANDROID_HOME/build-tools/34.0.0"
AJAR="$ANDROID_HOME/platforms/android-34/android.jar"
OUT=app/build/manual
rm -rf "$OUT"; mkdir -p "$OUT/gen" "$OUT/classes"

"$BT/aapt2" compile --dir app/src/main/res -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/app-unsigned.apk" -I "$AJAR" \
  --manifest app/src/main/AndroidManifest.xml \
  --rename-manifest-package com.musereach.app \
  --min-sdk-version 30 --target-sdk-version 34 \
  --version-code 1 --version-name 0.1.0 \
  --java "$OUT/gen" "$OUT/res.zip"

# shellcheck disable=SC2046
"$KOTLINC_HOME/bin/kotlinc" \
  $(find app/src/main/java "$OUT/gen" -name '*.kt' -o -name '*.java') \
  -cp "$AJAR" -jvm-target 17 -include-runtime -d "$OUT/classes.jar"

"$BT/d8" --lib "$AJAR" --min-api 30 --output "$OUT" "$OUT/classes.jar"
cd "$OUT" && zip -q app-unsigned.apk classes.dex && cd - >/dev/null

if [ ! -f "$OUT/debug.keystore" ]; then
  keytool -genkeypair -keystore "$OUT/debug.keystore" -storepass android \
    -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 \
    -validity 10000 -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi
"$BT/zipalign" -f 4 "$OUT/app-unsigned.apk" "$OUT/app-aligned.apk"
"$BT/apksigner" sign --ks "$OUT/debug.keystore" --ks-pass pass:android \
  --out "$OUT/muse-reach-debug.apk" "$OUT/app-aligned.apk"
"$BT/apksigner" verify "$OUT/muse-reach-debug.apk"
echo "APK: $OUT/muse-reach-debug.apk"
