#!/usr/bin/env bash
# Manual (Gradle-free) APK build for RoboRok.
# Pipeline: Go cross-build -> aidl -> javac -> d8 -> aapt2 link -> zipalign -> apksigner.
# Usage: bash build-apk.sh [versionCode] [versionName]
set -euo pipefail

VERSION_CODE="${1:-6}"
VERSION_NAME="${2:-0.5.1}"

export JAVA_HOME="$HOME/.local/jdk"
export PATH="$JAVA_HOME/bin:$HOME/.local/go/bin:$PATH"

REPO="$HOME/workspace/roborok-go"
SDK="$HOME/workspace/android-sdk"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
WORK=/tmp/roborok-build
KEYSTORE="$REPO/android-app/manual-build/debug.keystore"

rm -rf "$WORK"
mkdir -p "$WORK"/{gen,classes,dex,libs}

echo "== 1. Go binary (android/arm64) =="
cd "$REPO"
CGO_ENABLED=0 GOOS=android GOARCH=arm64 go build -trimpath -ldflags "-s -w" \
  -o android-app/app/src/main/jniLibs/arm64-v8a/libroborok.so .
ls -la android-app/app/src/main/jniLibs/arm64-v8a/libroborok.so

echo "== 2. Shizuku 13.1.5 jars =="
cd "$WORK/libs"
for art in api provider; do
  curl -sL -o "$art.aar" "https://repo1.maven.org/maven2/dev/rikka/shizuku/$art/13.1.5/$art-13.1.5.aar"
  unzip -o -q "$art.aar" classes.jar
  mv classes.jar "shizuku-$art.jar"
done
ls -la

echo "== 3. Manifest (substitute package) =="
sed -e 's/\${applicationId}/id.ezar.roborok/' \
    -e 's/<manifest xmlns:android="http:\/\/schemas.android.com\/apk\/res\/android">/<manifest xmlns:android="http:\/\/schemas.android.com\/apk\/res\/android" package="id.ezar.roborok">/' \
    "$REPO/android-app/app/src/main/AndroidManifest.xml" > "$WORK/AndroidManifest.xml"
grep -o 'package="[^"]*"' "$WORK/AndroidManifest.xml"

echo "== 4. aidl =="
"$BT/aidl" -I"$REPO/android-app/app/src/main/aidl" -o"$WORK/gen" \
  "$REPO/android-app/app/src/main/aidl/id/ezar/roborok/IRoborokService.aidl"
find "$WORK/gen" -name "*.java"

echo "== 5. javac =="
javac -encoding UTF-8 -source 11 -target 11 \
  -cp "$ANDROID_JAR:$WORK/libs/shizuku-api.jar:$WORK/libs/shizuku-provider.jar" \
  -d "$WORK/classes" \
  "$REPO/android-app/manual-src/id/ezar/roborok/MainActivity.java" \
  "$REPO/android-app/manual-src/id/ezar/roborok/RoborokApp.java" \
  "$REPO/android-app/manual-src/id/ezar/roborok/RoborokService.java" \
  "$REPO/android-app/manual-src/id/ezar/roborok/BotConfig.java" \
  "$REPO/android-app/manual-src/id/ezar/roborok/OverlayService.java" \
  "$WORK/gen/id/ezar/roborok/IRoborokService.java"

echo "== 6. d8 =="
cd "$WORK/classes" && jar cf "$WORK/app-classes.jar" . && cd "$WORK"
"$BT/d8" --lib "$ANDROID_JAR" --output "$WORK/dex" \
  "$WORK/app-classes.jar" "$WORK/libs/shizuku-api.jar" "$WORK/libs/shizuku-provider.jar"
ls -la "$WORK/dex"

echo "== 7. aapt2 link =="
"$BT/aapt2" link -o "$WORK/base.apk" -I "$ANDROID_JAR" \
  --manifest "$WORK/AndroidManifest.xml" \
  --min-sdk-version 26 --target-sdk-version 34 \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME"

echo "== 8. Pack dex + native lib (stored), align, sign =="
cd "$WORK"
cp dex/classes.dex .
mkdir -p lib/arm64-v8a
cp "$REPO/android-app/app/src/main/jniLibs/arm64-v8a/libroborok.so" lib/arm64-v8a/
zip -q -0 -X base.apk classes.dex lib/arm64-v8a/libroborok.so
"$BT/zipalign" -f -p 4 base.apk aligned.apk
if [ ! -f "$KEYSTORE" ]; then
  mkdir -p "$(dirname "$KEYSTORE")"
  keytool -genkeypair -keystore "$KEYSTORE" -alias androiddebugkey \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass android -keypass android \
    -dname "CN=Android Debug,O=Android,C=US"
  echo "Created NEW debug keystore at $KEYSTORE"
fi
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out "$REPO/RoboRok.apk" aligned.apk

echo "== 9. Verify =="
"$BT/apksigner" verify --print-certs "$REPO/RoboRok.apk" | head -4
"$BT/aapt2" dump badging "$REPO/RoboRok.apk" | grep -E "^package|application:|launchable-activity|native-code"
"$BT/zipalign" -c -p 4 "$REPO/RoboRok.apk" && echo "zipalign OK"
unzip -l "$REPO/RoboRok.apk"
ls -la "$REPO/RoboRok.apk"
echo "BUILD OK: $REPO/RoboRok.apk (v$VERSION_NAME, code $VERSION_CODE)"
