#!/usr/bin/env bash
# Signer check before `adb install -r`: Android refuses an update signed with another key
# (INSTALL_FAILED_UPDATE_INCOMPATIBLE), and the only way past that is an uninstall, which deletes
# the saved games. Run this first and never install when it fails.
# Usage:
#   scripts/check-apk-signer.sh <apk> <sha256>          compare with a known certificate SHA-256
#                                                       (hex, any case, colons allowed)
#   scripts/check-apk-signer.sh --device <serial> <apk> compare with the app installed on the device
#                                                       (package name read from the APK)
# Exit: 0 the signers match (or the app is not installed), 1 they differ or the APK is unsigned, 2 usage.
set -euo pipefail

usage() {
  echo "usage: $0 <apk> <sha256> | $0 --device <serial> <apk>" >&2
  exit 2
}
ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BUILD_TOOLS="${BUILD_TOOLS:-$ANDROID_HOME/build-tools/36.0.0}"
APKSIGNER="${APKSIGNER:-$BUILD_TOOLS/apksigner}"
AAPT2="${AAPT2:-$BUILD_TOOLS/aapt2}"
ADB="${ADB:-adb}"

# signer_sha <apk>: the certificate SHA-256 of the first signer, lower-case hex; empty if unsigned.
signer_sha() {
  "$APKSIGNER" verify --print-certs "$1" 2> /dev/null |
    sed -n 's/^Signer #1 certificate SHA-256 digest: \([0-9a-f]*\)$/\1/p' | head -1
}

SERIAL=""
if [ "${1:-}" = --device ]; then
  [ $# -eq 3 ] || usage
  SERIAL="$2"; APK="$3"
else
  [ $# -eq 2 ] || usage
  APK="$1"; WANT="$(printf '%s' "$2" | tr -d ':' | tr 'A-F' 'a-f')"
fi
[ -f "$APK" ] || usage

GOT="$(signer_sha "$APK")"
[ -n "$GOT" ] || { echo "check-apk-signer: $APK is not signed (apksigner verify failed)"; exit 1; }

if [ -n "$SERIAL" ]; then
  PKG="$("$AAPT2" dump packagename "$APK")"
  REMOTE="$("$ADB" -s "$SERIAL" shell pm path "$PKG" | tr -d '\r' | sed -n 's/^package://p' | grep '/base\.apk$' | head -1 || true)"
  if [ -z "$REMOTE" ]; then
    echo "check-apk-signer: $PKG is not installed on $SERIAL; APK signer $GOT"
    exit 0
  fi
  TMP="$(mktemp -d "${TMPDIR:-/tmp}/gp-signer.XXXXXX")"
  trap 'rm -rf "$TMP"' EXIT
  "$ADB" -s "$SERIAL" pull "$REMOTE" "$TMP/installed.apk" > /dev/null 2>&1 ||
    { echo "check-apk-signer: adb pull $REMOTE from $SERIAL failed"; exit 1; }
  WANT="$(signer_sha "$TMP/installed.apk")"
  [ -n "$WANT" ] || { echo "check-apk-signer: could not read the signer of $PKG on $SERIAL"; exit 1; }
fi

if [ "$GOT" = "$WANT" ]; then
  echo "check-apk-signer: OK, $APK is signed by $GOT"
  exit 0
fi
echo "check-apk-signer: MISMATCH, adb install -r would fail with INSTALL_FAILED_UPDATE_INCOMPATIBLE"
echo "  APK signer:      $GOT"
echo "  expected signer: $WANT"
echo "  Do not uninstall (it deletes the saved games). For a phone that runs the debug-key build, build"
echo "  ./gradlew :androidApp:assembleReleaseDebugSigned (see docs/release-build.md)."
exit 1
