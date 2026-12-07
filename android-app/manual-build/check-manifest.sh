#!/usr/bin/env bash
# Manifest completeness check for the RoboRok APK.
#
# Why this exists: v0.5.2 opened fine but Shizuku always showed
# "belum aktif" and RoboRok never appeared in Shizuku's Application
# management list. The Shizuku server discovers V3 client apps by
# scanning installed packages for the application meta-data
# moe.shizuku.client.V3_SUPPORT, then calls the app's ShizukuProvider
# (authority "<package>.shizuku") to deliver the binder. Gradle merges
# that meta-data (and the API_V23 permission) from the Shizuku provider
# AAR's own manifest; our hand-written manifest did not have them, so
# the binder was never delivered. This check fails the build if the
# declarations ever go missing again.
#
# It verifies, in the FINAL APK's compiled AndroidManifest.xml:
#   1. The ShizukuProvider authority is exactly "id.ezar.roborok.shizuku".
#   2. The application meta-data moe.shizuku.client.V3_SUPPORT is "true".
#   3. The uses-permission moe.shizuku.manager.permission.API_V23 exists.
#
# Usage: bash check-manifest.sh <apk>
# Env:   BT = Android build-tools dir (default: the SDK used by build-apk.sh)
set -euo pipefail

APK="${1:?usage: check-manifest.sh <apk>}"
BT="${BT:-$HOME/workspace/android-sdk/build-tools/34.0.0}"
AAPT2="$BT/aapt2"

DUMP="$("$AAPT2" dump xmltree "$APK" --file AndroidManifest.xml)"
fail=0

echo "-- Shizuku manifest declarations --"

# 1. Provider authority must be exactly the applicationId + ".shizuku",
#    with no leftover ${applicationId} placeholder.
if printf '%s\n' "$DUMP" | grep -q 'android:authorities(0x01010018)="id.ezar.roborok.shizuku"'; then
  echo '  OK         provider authority = "id.ezar.roborok.shizuku"'
else
  echo '  MISSING    provider authority "id.ezar.roborok.shizuku" (ShizukuProvider will not be found by the server)' >&2
  fail=1
fi
if printf '%s\n' "$DUMP" | grep -q 'authorities.*\${applicationId}'; then
  echo '  BAD        provider authority still contains the literal ${applicationId} placeholder' >&2
  fail=1
fi

# 2. V3_SUPPORT meta-data with value true (0xffffffff in aapt2 output is
#    also accepted as the boolean-true rendering).
if printf '%s\n' "$DUMP" | grep -A1 'E: meta-data' \
    | grep -q 'moe.shizuku.client.V3_SUPPORT'; then
  if printf '%s\n' "$DUMP" | grep -A2 'moe.shizuku.client.V3_SUPPORT' \
      | grep -qE 'android:value\(0x01010024\)=(true|0xffffffff)'; then
    echo '  OK         meta-data moe.shizuku.client.V3_SUPPORT = true'
  else
    echo '  BAD        meta-data moe.shizuku.client.V3_SUPPORT is present but not "true"' >&2
    fail=1
  fi
else
  echo '  MISSING    meta-data moe.shizuku.client.V3_SUPPORT (server cannot discover this client, binder never delivered)' >&2
  fail=1
fi

# 3. API_V23 permission from the provider AAR manifest merge.
if printf '%s\n' "$DUMP" | grep -q '"moe.shizuku.manager.permission.API_V23"'; then
  echo '  OK         uses-permission moe.shizuku.manager.permission.API_V23'
else
  echo '  MISSING    uses-permission moe.shizuku.manager.permission.API_V23' >&2
  fail=1
fi

if [ "$fail" -ne 0 ]; then
  echo "MANIFEST CHECK FAILED" >&2
  exit 1
fi
echo "MANIFEST CHECK PASSED"
