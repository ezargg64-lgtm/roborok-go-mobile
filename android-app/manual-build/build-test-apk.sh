#!/usr/bin/env bash
# Manual (Gradle-free) APK build for the Shizuku diagnostic test app
# (id.ezar.shizukutest). Sibling of build-apk.sh: same Shizuku 13.1.5
# artifact set, same toolchain, same signing keystore, minus the Go
# binary and the fonts. Adds equivalents of check-dex.sh and
# check-manifest.sh adapted to the test package.
# Usage: bash build-test-apk.sh [versionCode] [versionName]
set -euo pipefail

export JAVA_HOME="$HOME/.local/jdk"
export PATH="$JAVA_HOME/bin:$HOME/.local/go/bin:$PATH"

REPO="$HOME/workspace/roborok-go"
SDK="$HOME/workspace/android-sdk"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
WORK=/tmp/shizuku-test-build
KEYSTORE="$REPO/android-app/manual-build/debug.keystore"
SRC="$REPO/android-app/shizuku-test/src/main"
OUT="$REPO/ShizukuTest.apk"

rm -rf "$WORK"
mkdir -p "$WORK"/{gen,classes,dex,libs}

echo "== 1. Shizuku 13.1.5 jars (full artifact set) =="
cd "$WORK/libs"
SHIZUKU_JARS=()
for art in api provider shared aidl; do
  curl -sL -o "$art.aar" "https://repo1.maven.org/maven2/dev/rikka/shizuku/$art/13.1.5/$art-13.1.5.aar"
  mkdir -p "x-$art"
  unzip -o -q "$art.aar" -d "x-$art"
  n=0
  while IFS= read -r jarfile; do
    n=$((n + 1))
    dest="shizuku-$art-$n.jar"
    cp "$jarfile" "$dest"
    SHIZUKU_JARS+=("$WORK/libs/$dest")
  done < <(find "x-$art" -name '*.jar' | sort)
  if [ "$n" -eq 0 ]; then
    echo "ERROR: no jars found inside $art-13.1.5.aar" >&2
    exit 1
  fi
done
SHIZUKU_CP="$(IFS=:; echo "${SHIZUKU_JARS[*]}")"
printf '%s\n' "${SHIZUKU_JARS[@]}"

echo "== 2. aidl =="
"$BT/aidl" -I"$SRC/aidl" -o"$WORK/gen" \
  "$SRC/aidl/id/ezar/shizukutest/IEchoService.aidl"
find "$WORK/gen" -name "*.java"

echo "== 3. javac =="
javac -encoding UTF-8 -source 11 -target 11 \
  -cp "$ANDROID_JAR:$SHIZUKU_CP" \
  -d "$WORK/classes" \
  "$SRC/java/id/ezar/shizukutest/MainActivity.java" \
  "$SRC/java/id/ezar/shizukutest/TestApp.java" \
  "$SRC/java/id/ezar/shizukutest/EchoService.java" \
  "$WORK/gen/id/ezar/shizukutest/IEchoService.java"

echo "== 4. d8 =="
cd "$WORK/classes" && jar cf "$WORK/app-classes.jar" . && cd "$WORK"
"$BT/d8" --lib "$ANDROID_JAR" --output "$WORK/dex" \
  "$WORK/app-classes.jar" "${SHIZUKU_JARS[@]}"
ls -la "$WORK/dex"

echo "== 5. aapt2 link =="
VERSION_CODE="${1:-2}"
VERSION_NAME="${2:-1.1}"
"$BT/aapt2" link -o "$WORK/base.apk" -I "$ANDROID_JAR" \
  --manifest "$SRC/AndroidManifest.xml" \
  --min-sdk-version 26 --target-sdk-version 34 \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME"

echo "== 6. Pack dex, align, sign =="
cd "$WORK"
cp dex/classes.dex .
zip -q -0 -X base.apk classes.dex
"$BT/zipalign" -f -p 4 base.apk aligned.apk
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out "$OUT" aligned.apk

echo "== 7. Verify signature + badging =="
"$BT/apksigner" verify --print-certs "$OUT" | head -4
"$BT/aapt2" dump badging "$OUT" | grep -E "^package|application:|launchable-activity"
"$BT/zipalign" -c -p 4 "$OUT" && echo "zipalign OK"
unzip -l "$OUT"
ls -la "$OUT"

echo "== 8. Dex completeness check (adapted to id.ezar.shizukutest) =="
DEXWORK="$(mktemp -d)"
cd "$DEXWORK"
unzip -o -q "$OUT" 'classes*.dex'
: > defined.txt
: > referenced.txt
for dex in classes*.dex; do
  "$BT/dexdump" "$dex" > "dump-$dex.txt"
  grep -oE "Class descriptor +: '[^']+'" "dump-$dex.txt" \
    | sed -E "s/.*'([^']+)'.*/\1/" >> defined.txt
  grep -oE 'L[a-zA-Z0-9_/$]+;' "dump-$dex.txt" >> referenced.txt || true
done
sort -u defined.txt -o defined.txt
sort -u referenced.txt -o referenced.txt
fail=0
echo "-- Required classes --"
REQUIRED=(
  'Lrikka/shizuku/Shizuku;'
  'Lmoe/shizuku/server/IShizukuApplication;'
  'Lmoe/shizuku/server/IShizukuApplication$Stub;'
  'Lmoe/shizuku/server/IShizukuService;'
  'Lmoe/shizuku/server/IShizukuService$Stub;'
  'Lid/ezar/shizukutest/MainActivity;'
  'Lid/ezar/shizukutest/TestApp;'
  'Lid/ezar/shizukutest/EchoService;'
  'Lid/ezar/shizukutest/IEchoService;'
  'Lid/ezar/shizukutest/IEchoService$Stub;'
)
for cls in "${REQUIRED[@]}"; do
  if grep -qxF "$cls" defined.txt; then
    echo "  DEFINED    $cls"
  else
    echo "  MISSING    $cls" >&2
    fail=1
  fi
done
echo "-- Unresolved references (Shizuku / Sui / app packages) --"
unresolved="$(grep -E '^L(moe/shizuku|rikka/shizuku|rikka/sui|id/ezar/shizukutest)/' referenced.txt \
  | grep -vxF -f defined.txt || true)"
if [ -n "$unresolved" ]; then
  echo "$unresolved" | sed 's/^/  UNRESOLVED /' >&2
  fail=1
else
  echo "  none"
fi
echo "Defined classes: $(wc -l < defined.txt), referenced types: $(wc -l < referenced.txt)"
if [ "$fail" -ne 0 ]; then
  echo "DEX CHECK FAILED" >&2
  exit 1
fi
echo "DEX CHECK PASSED"
rm -rf "$DEXWORK"

echo "== 9. Manifest completeness check (check-manifest.sh adapted) =="
sed 's/id\.ezar\.roborok/id.ezar.shizukutest/g' \
  "$REPO/android-app/manual-build/check-manifest.sh" > "$WORK/check-manifest-test.sh"
BT="$BT" bash "$WORK/check-manifest-test.sh" "$OUT"

echo "BUILD OK: $OUT"
