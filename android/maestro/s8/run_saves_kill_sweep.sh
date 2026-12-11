#!/bin/bash
# VAL-SAVE-010 driver: for each delay, saves_kill_sweep_prepare.yaml (France, three orders, Ready;
# the flow ends while the slowed turn animation plays), then `am force-stop` after the delay, then
# saves/index.json is pulled and saves_kill_sweep_verify.yaml runs with PHASE = phaseLabel of the
# newest save. The delay counts from the end of the prepare flow (Skip shown), not from the Ready tap.
# Prints the exit code per delay and exits 1 if any delay failed. Debug build (run-as) installed,
# device lock held by the caller.
# Usage: [SERIAL=emulator-5582] [OUT=/tmp/greatpowers-maestro-drivers] android/maestro/s8/run_saves_kill_sweep.sh [delay s ...]
set -euo pipefail
SERIAL=${SERIAL:-emulator-5582}
PKG=com.waltzofempires
OUT=${OUT:-/tmp/greatpowers-maestro-drivers}/saves_kill_sweep
ROOT=$(cd "$(dirname "$0")/../../.." && pwd)
A=(adb -s "$SERIAL")
if [ $# -gt 0 ]; then DELAYS=("$@"); else DELAYS=(0.2 0.5 0.8 1 1.5 2 2.5 4); fi
rm -rf "$OUT"; mkdir -p "$OUT"
export MAESTRO_CLI_NO_ANALYTICS=1
cd "$ROOT"

run() { # name flow [maestro args]
  local n=$1 flow=$2; shift 2
  local c=0
  maestro --device "$SERIAL" test "$@" --format junit --output "$OUT/$n.xml" --test-output-dir "$OUT/$n" \
    "android/maestro/$flow" > "$OUT/$n.log" 2>&1 || c=$?
  echo "$n exit=$c" >> "$OUT/summary.txt"
  return $c
}
newest_phase() { # index file
  python3 - "$1" <<'PY'
import json, sys
d = json.load(open(sys.argv[1]))
saves = d.get("saves", []) if isinstance(d, dict) else d
print(max(saves, key=lambda e: e.get("updatedAt", ""))["phaseLabel"] if saves else "")
PY
}

"${A[@]}" logcat -c
FAILED=0
RESULTS=()
for d in "${DELAYS[@]}"; do
  tag="delay-$d"
  code=0
  if run "$tag-prepare" saves_kill_sweep_prepare.yaml; then
    sleep "$d"
    "${A[@]}" shell am force-stop "$PKG"
    PHASE=""
    if "${A[@]}" exec-out run-as "$PKG" cat files/saves/index.json > "$OUT/index-$tag.json"; then
      PHASE=$(newest_phase "$OUT/index-$tag.json" || true)
    fi
    echo "$tag: killed; newest save phase '$PHASE'" | tee -a "$OUT/summary.txt"
    if [ -n "$PHASE" ]; then
      run "$tag-verify" saves_kill_sweep_verify.yaml -e "PHASE=$PHASE" || code=$?
    else
      echo "$tag: no phase in saves/index.json" | tee -a "$OUT/summary.txt"; code=1
    fi
  else
    code=$?
    "${A[@]}" shell am force-stop "$PKG"
  fi
  RESULTS+=("$d s: exit=$code")
  [ "$code" -eq 0 ] || FAILED=1
done
"${A[@]}" logcat -d -b crash,main,system > "$OUT/logcat.txt"
echo "per-delay results:"; printf '  %s\n' "${RESULTS[@]}" | tee -a "$OUT/summary.txt"
echo "FATAL for PKG: $({ grep -A3 "FATAL EXCEPTION" "$OUT/logcat.txt" || true; } | grep -c "$PKG" || true)"
echo "ANR: $(grep -c "ANR in $PKG" "$OUT/logcat.txt" || true)"
echo "output in $OUT"
exit "$FAILED"
