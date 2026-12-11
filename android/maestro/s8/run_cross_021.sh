#!/bin/bash
# VAL-CROSS-021 driver: runs s8/cross_021_part1..4 on one device with the same app data and checks
# index.json, the unit set and the background state between the parts. Debug build installed,
# device lock held by the caller. Usage: android/maestro/s8/run_cross_021.sh [serial] [out dir]
# Part 4 runs on a fresh process: the app is force-stopped after part 3 checked the background state,
# so the relaunch is a launch from the launcher, not a resume.
set -u
export JAVA_HOME=${JAVA_HOME:-/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home}
SERIAL=${1:-emulator-5582}
A="adb -s $SERIAL"
PKG=com.waltzofempires
OUT=${2:-/tmp/cross021}
rm -rf "$OUT"; mkdir -p "$OUT"
export MAESTRO_CLI_NO_ANALYTICS=1
cd "$(dirname "$0")/../../.."
run() { # name [env]
  local n=$1; shift
  maestro --device "$SERIAL" test "$@" --format junit --output "$OUT/$n.xml" --test-output-dir "$OUT/$n" "android/maestro/s8/$n.yaml" > "$OUT/$n.log" 2>&1
  local c=$?; echo "$n exit=$c" | tee -a "$OUT/summary.txt"; return $c
}
index() { $A exec-out run-as $PKG cat files/saves/index.json > "$OUT/index-$1.json"; echo "index after $1:"; cat "$OUT/index-$1.json"; echo; }
# The units of the saved game (France's save), province:nation:type, one a line.
saved() { local id; id=$(python3 -c "
import json
d=json.load(open('$OUT/index-$1.json'))
print([e['saveId'] for e in d['saves'] if e.get('human') == 'France'][0])")
  $A exec-out run-as $PKG cat "files/saves/$id.json" > "$OUT/save-$1.json"
  python3 -c "
import json
for p, u in sorted(json.load(open('$OUT/save-$1.json'))['units'].items()): print(f\"{p}:{u['nation']}:{u['type']}\")" > "$OUT/saved-$1.txt"
  echo "saved units $1: $(cut -d: -f1 "$OUT/saved-$1.txt" | tr '\n' ' ')"; }
# Every unit on the screen belongs to the saved game. Units off screen or under the HUD have no
# accessibility node, so the screen shows a subset; the sets of two different views differ.
onscreen() { local extra; extra=$(comm -23 "$OUT/units-$1.txt" <(cut -d: -f1 "$OUT/saved-$1.txt"))
  echo "not on screen at $1: $(comm -13 "$OUT/units-$1.txt" <(cut -d: -f1 "$OUT/saved-$1.txt") | tr '\n' ' ')"
  [ -z "$extra" ] || { echo "UNITS ON SCREEN NOT IN THE SAVE at $1: $extra"; return 1; }
  [ -s "$OUT/units-$1.txt" ] || { echo "NO UNIT ON SCREEN at $1"; return 1; }; }
units() { $A shell uiautomator dump /sdcard/s8tm-dump.xml > /dev/null; $A pull /sdcard/s8tm-dump.xml "$OUT/dump-$1.xml" > /dev/null
  grep -o 'resource-id="unit:[^"]*"' "$OUT/dump-$1.xml" | sed 's/resource-id="unit://; s/"//' | sort > "$OUT/units-$1.txt"; echo "units $1: $(tr '\n' ' ' < "$OUT/units-$1.txt")"; }
$A logcat -c
run cross_021_part1 || exit 1
index step3; units step3; saved step3; onscreen step3 || exit 1
run cross_021_part2 || exit 1
index step5; units step5; saved step5; onscreen step5 || exit 1
# The selection camera leaves part 1 zoomed in on Paris; Continue opens at the fit view. So the
# saved units (province, nation, type) are compared, and the screen is checked against them.
if diff "$OUT/saved-step3.txt" "$OUT/saved-step5.txt" > /dev/null; then echo "unit set step3 == step5 ($(wc -l < "$OUT/saved-step5.txt" | tr -d ' ') units)"; else echo "UNIT SET DIFFERS"; diff "$OUT/saved-step3.txt" "$OUT/saved-step5.txt"; exit 1; fi
run cross_021_part3 || exit 1
sleep 2
echo "focus after back on the Home card:"; $A shell dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity' | head -3
echo "pid after back: $($A shell pidof $PKG)"
index step7
PHASE=$(python3 -c "
import json
d=json.load(open('$OUT/index-step7.json'))
f=[e for e in d.get('saves', []) if e.get('human') == 'France']
print(f[0]['phaseLabel'] if f else '')")
echo "phase from index (France): $PHASE"
[ -n "$PHASE" ] || { echo "no France entry with a phaseLabel in index.json"; exit 1; }
$A shell am force-stop $PKG
echo "force-stopped before part 4; pid now: '$($A shell pidof $PKG | tr -d '\r')'"
run cross_021_part4 -e "PHASE=$PHASE" || exit 1
$A logcat -d -b crash,main,system > "$OUT/logcat.txt"
echo "FATAL for PKG: $(grep -c "FATAL EXCEPTION" "$OUT/logcat.txt")"; grep -A3 "FATAL EXCEPTION" "$OUT/logcat.txt" | grep -c "$PKG"
echo "ANR: $(grep -c "ANR in $PKG" "$OUT/logcat.txt")"
