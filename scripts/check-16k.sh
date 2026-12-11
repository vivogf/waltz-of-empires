#!/usr/bin/env bash
# 16 KB page-size check of an APK or AAR.
# Usage: scripts/check-16k.sh <file.apk|file.aar>
# - APK: `zipalign -c -P 16 -v 4` must succeed (stored .so entries 16 KB aligned).
# - APK and AAR: every LOAD segment of every .so has Align >= 0x4000, and no .so contains "<svg".
set -euo pipefail

if [ $# -ne 1 ] || [ ! -f "$1" ]; then
  echo "usage: $0 <file.apk|file.aar>" >&2
  exit 2
fi
FILE="$(cd "$(dirname "$1")" && pwd -P)/$(basename "$1")"

ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/28.2.13676358}"
ZIPALIGN="${ZIPALIGN:-$ANDROID_HOME/build-tools/36.0.0/zipalign}"
NDK_HOST="$(uname -s | tr "[:upper:]" "[:lower:]")-x86_64"  # darwin-x86_64 on the Mac, linux-x86_64 on Linux
READELF="${READELF:-$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$NDK_HOST/bin/llvm-readelf}"
[ -x "$READELF" ] || { echo "check-16k: llvm-readelf not found at $READELF" >&2; exit 1; }

fail=0
case "$FILE" in
  *.apk)
    [ -x "$ZIPALIGN" ] || { echo "check-16k: zipalign not found at $ZIPALIGN" >&2; exit 1; }
    if "$ZIPALIGN" -c -P 16 -v 4 "$FILE" > /dev/null; then
      echo "zipalign -P 16: OK"
    else
      echo "zipalign -P 16: FAILED" >&2
      fail=1
    fi
    ;;
  *.aar) ;;
  *) echo "check-16k: expected .apk or .aar, got $FILE" >&2; exit 2 ;;
esac

work="$(mktemp -d "${TMPDIR:-/tmp}/check16k.XXXXXX")"
trap 'rm -rf "$work"' EXIT
unzip -q -o "$FILE" '*.so' -d "$work" 2> /dev/null || true

count=0
while IFS= read -r so; do
  count=$((count + 1))
  rel="${so#"$work"/}"
  aligns="$("$READELF" -lW "$so" | awk '$1 == "LOAD" { print $NF }')"
  if [ -z "$aligns" ]; then
    echo "$rel: no LOAD segments" >&2
    fail=1
  fi
  for a in $aligns; do
    if [ $((a)) -lt $((0x4000)) ]; then
      echo "$rel: LOAD Align $a < 0x4000" >&2
      fail=1
    fi
  done
  echo "$rel: LOAD Align $(echo $aligns | tr '\n' ' ')"
  if LC_ALL=C grep -a -q -F '<svg' "$so"; then
    echo "$rel: contains <svg bytes" >&2
    fail=1
  fi
done < <(find "$work" -type f -name '*.so' | sort)

if [ "$count" -eq 0 ]; then
  echo "check-16k: no .so files in $FILE" >&2
  fail=1
fi
if [ "$fail" -ne 0 ]; then
  echo "check-16k: FAILED ($FILE)" >&2
  exit 1
fi
echo "check-16k: OK ($count .so, $FILE)"
