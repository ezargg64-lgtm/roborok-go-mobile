#!/usr/bin/env bash
# Dex completeness check for the RoboRok APK.
#
# Why this exists: v0.5.1 force-closed with NoClassDefFoundError because
# moe.shizuku.server.IShizukuApplication$Stub (from dev.rikka.shizuku:aidl)
# was referenced by the app but never made it into the dex. This check
# fails the build if that class of bug ever comes back.
#
# It verifies, for every classes*.dex in the APK:
#   1. A list of required classes is DEFINED in the dex.
#   2. Every type reference under the Shizuku / Sui / app packages is
#      resolved by a class DEFINED in the dex (zero unresolved references).
#
# Usage: bash check-dex.sh <apk>
# Env:   BT = Android build-tools dir (default: the SDK used by build-apk.sh)
set -euo pipefail

APK="${1:?usage: check-dex.sh <apk>}"
BT="${BT:-$HOME/workspace/android-sdk/build-tools/34.0.0}"
DEXDUMP="$BT/dexdump"

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

cd "$WORK"
unzip -o -q "$APK" 'classes*.dex'
DEXES=(classes*.dex)
if [ "${#DEXES[@]}" -eq 0 ]; then
  echo "DEX CHECK FAILED: no classes*.dex in $APK" >&2
  exit 1
fi

: > defined.txt
: > referenced.txt
for dex in "${DEXES[@]}"; do
  "$DEXDUMP" "$dex" > "dump-$dex.txt"
  # Defined classes: the "Class descriptor" lines of each class_def.
  grep -oE "Class descriptor +: '[^']+'" "dump-$dex.txt" \
    | sed -E "s/.*'([^']+)'.*/\1/" >> defined.txt
  # Referenced types: every L...; descriptor token in the dump.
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
  'Lmoe/shizuku/server/IRemoteProcess;'
  'Lmoe/shizuku/server/IRemoteProcess$Stub;'
  'Lid/ezar/roborok/MainActivity;'
  'Lid/ezar/roborok/RoborokApp;'
  'Lid/ezar/roborok/BotConnection;'
  'Lid/ezar/roborok/OverlayService;'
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
# References under our own packages must all be defined in the dex.
# (Framework and androidx.annotation references are resolved by the
# platform at runtime and are intentionally out of scope.)
unresolved="$(grep -E '^L(moe/shizuku|rikka/shizuku|rikka/sui|id/ezar/roborok)/' referenced.txt \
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
