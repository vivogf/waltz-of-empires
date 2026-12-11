#!/bin/bash
# VAL-CROSS-016 driver: s6/wwii_kill_prepare.yaml (Britain, A lon -> bir, Ready, Fall 1938), then
# `am force-stop`, then s6/wwii_kill_verify.yaml (Continue, same phase on the wwii map, Saved games
# row names World War II). Both flows need the app locale en: the driver sets en-US and restores
# the original app locale on exit. Debug build installed, device lock held by the caller.
# Usage: [SERIAL=emulator-5582] [OUT=/tmp/greatpowers-maestro-drivers] android/maestro/s8/run_wwii_kill.sh
set -euo pipefail
SERIAL=${SERIAL:-emulator-5582}
PKG=com.waltzofempires
OUT=${OUT:-/tmp/greatpowers-maestro-drivers}/wwii_kill
ROOT=$(cd "$(dirname "$0")/../../.." && pwd)
A=(adb -s "$SERIAL")
rm -rf "$OUT"; mkdir -p "$OUT"
export MAESTRO_CLI_NO_ANALYTICS=1
cd "$ROOT"

run() { # name flow [maestro args]
  local n=$1 flow=$2; shift 2
  local c=0
  maestro --device "$SERIAL" test "$@" --format junit --output "$OUT/$n.xml" --test-output-dir "$OUT/$n" \
    "android/maestro/$flow" > "$OUT/$n.log" 2>&1 || c=$?
  echo "$n exit=$c" | tee -a "$OUT/summary.txt"
  return $c
}

ORIG=$("${A[@]}" shell cmd locale get-app-locales "$PKG" | sed -n 's/.*\[\(.*\)\].*/\1/p' | tr -d '\r')
echo "original app locale: '${ORIG}'" | tee -a "$OUT/summary.txt"
# adb joins its arguments into one device shell line, so an empty value must be quoted there;
# an empty locale list resets the app to the system language.
restore() { "${A[@]}" shell cmd locale set-app-locales "$PKG" --locales "${ORIG:-\"\"}" > /dev/null 2>&1 || true; echo "app locale restored to '${ORIG}'"; }
trap restore EXIT
"${A[@]}" shell cmd locale set-app-locales "$PKG" --locales en-US

"${A[@]}" logcat -c
run prepare s6/wwii_kill_prepare.yaml
"${A[@]}" shell am force-stop "$PKG"
sleep 1
echo "pid after force-stop: '$("${A[@]}" shell pidof "$PKG" || true)'" | tee -a "$OUT/summary.txt"
run verify s6/wwii_kill_verify.yaml
"${A[@]}" logcat -d -b crash,main,system > "$OUT/logcat.txt"
echo "FATAL for PKG: $({ grep -A3 "FATAL EXCEPTION" "$OUT/logcat.txt" || true; } | grep -c "$PKG" || true)"
echo "ANR: $(grep -c "ANR in $PKG" "$OUT/logcat.txt" || true)"
echo "done; output in $OUT"
