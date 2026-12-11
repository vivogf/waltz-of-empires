#!/bin/bash
# VAL-CROSS-005 driver: language_change_prepare.yaml, then the app locale switched to ru-RU and
# language_change_verify.yaml with LANGUAGE=ru, then en-US and the verify flow with LANGUAGE=en
# (android/maestro/README.md, "Languages"). The unit set of the open game is compared after each step.
# The original app locale is restored on exit. Debug build installed, device lock held by the caller.
# Usage: [SERIAL=emulator-5582] [OUT=/tmp/greatpowers-maestro-drivers] android/maestro/s8/run_language_change.sh
set -euo pipefail
SERIAL=${SERIAL:-emulator-5582}
PKG=com.waltzofempires
OUT=${OUT:-/tmp/greatpowers-maestro-drivers}/language_change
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
units() { # step
  "${A[@]}" shell uiautomator dump /sdcard/gp-lang-dump.xml > /dev/null
  "${A[@]}" pull /sdcard/gp-lang-dump.xml "$OUT/dump-$1.xml" > /dev/null
  { grep -o 'resource-id="unit:[^"]*"' "$OUT/dump-$1.xml" || true; } | sed 's/resource-id="unit://; s/"//' | sort > "$OUT/units-$1.txt"
  echo "units $1: $(tr '\n' ' ' < "$OUT/units-$1.txt")"
}
same_units() { # a b
  if diff "$OUT/units-$1.txt" "$OUT/units-$2.txt" > /dev/null; then echo "unit set $1 == $2"
  else echo "UNIT SET DIFFERS: $1 vs $2"; diff "$OUT/units-$1.txt" "$OUT/units-$2.txt" || true; return 1; fi
}
set_locale() { # language tag
  "${A[@]}" shell cmd locale set-app-locales "$PKG" --locales "$1"
  sleep 3 # the activity is recreated with the new configuration
}

ORIG=$("${A[@]}" shell cmd locale get-app-locales "$PKG" | sed -n 's/.*\[\(.*\)\].*/\1/p' | tr -d '\r')
echo "original app locale: '${ORIG}'" | tee -a "$OUT/summary.txt"
# adb joins its arguments into one device shell line, so an empty value must be quoted there;
# an empty locale list resets the app to the system language.
restore() { "${A[@]}" shell cmd locale set-app-locales "$PKG" --locales "${ORIG:-\"\"}" > /dev/null 2>&1 || true; echo "app locale restored to '${ORIG}'"; }
trap restore EXIT

"${A[@]}" logcat -c
run prepare language_change_prepare.yaml
units prepare
set_locale ru-RU
run verify_ru language_change_verify.yaml -e LANGUAGE=ru
units ru
same_units prepare ru
set_locale en-US
units en
same_units prepare en
run verify_en language_change_verify.yaml -e LANGUAGE=en
"${A[@]}" logcat -d -b crash,main,system > "$OUT/logcat.txt"
echo "FATAL for PKG: $({ grep -A3 "FATAL EXCEPTION" "$OUT/logcat.txt" || true; } | grep -c "$PKG" || true)"
echo "ANR: $(grep -c "ANR in $PKG" "$OUT/logcat.txt" || true)"
echo "done; output in $OUT"
