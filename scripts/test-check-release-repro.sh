#!/usr/bin/env bash
# Tests the comparison step of scripts/check-release-repro.sh on crafted APKs (no Gradle build):
# two APKs that differ in classes.dex and in one asset must fail with exit 1 and name both
# entries; an entry present in only one APK must fail too; two identical APKs must pass with exit 0.
# Usage: scripts/test-check-release-repro.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd -P)"
CHECK="$ROOT/scripts/check-release-repro.sh"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/gp-repro-test.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT

# make_apk <path> <name=content>...
make_apk() {
  python3 - "$@" << 'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], "w") as z:
    for spec in sys.argv[2:]:
        name, _, data = spec.partition("=")
        info = zipfile.ZipInfo(name, date_time=(1981, 1, 1, 1, 1, 2))
        z.writestr(info, data)
PY
}

fail=0
expect() { # expect <name> <wanted exit> <out dir> <apk1> <apk2> [entry that must be named]...
  local name="$1" want="$2" out="$3" a="$4" b="$5"
  shift 5
  local got=0
  bash "$CHECK" --compare "$a" "$b" "$out" > "$out.log" 2>&1 || got=$?
  if [ "$got" != "$want" ]; then
    echo "FAIL $name: exit $got, want $want"; sed 's/^/  | /' "$out.log"; fail=1; return
  fi
  local e
  for e in "$@"; do
    if ! grep -qxF "$e" "$out/differing-entries.txt" 2> /dev/null; then
      echo "FAIL $name: differing-entries.txt does not name $e"; sed 's/^/  | /' "$out.log"; fail=1; return
    fi
  done
  echo "ok   $name (exit $got)"
}

make_apk "$WORK/a.apk" classes.dex=dex-one lib/arm64-v8a/libgojni.so=so-one assets/map.json=map-one res/x.xml=same
make_apk "$WORK/b.apk" classes.dex=dex-two lib/arm64-v8a/libgojni.so=so-one assets/map.json=map-two res/x.xml=same
make_apk "$WORK/c.apk" classes.dex=dex-one lib/arm64-v8a/libgojni.so=so-one assets/map.json=map-one res/x.xml=same
make_apk "$WORK/d.apk" classes.dex=dex-one lib/arm64-v8a/libgojni.so=so-one assets/map.json=map-one res/x.xml=same extra.txt=new

expect "differing entries" 1 "$WORK/out-diff" "$WORK/a.apk" "$WORK/b.apk" classes.dex assets/map.json
if grep -qxF res/x.xml "$WORK/out-diff/differing-entries.txt" 2> /dev/null; then
  echo "FAIL differing entries: identical res/x.xml is listed"; fail=1
fi
expect "entry only in one APK" 1 "$WORK/out-extra" "$WORK/a.apk" "$WORK/d.apk" extra.txt
expect "identical APKs" 0 "$WORK/out-same" "$WORK/a.apk" "$WORK/c.apk"

if [ "$fail" != 0 ]; then
  echo "test-check-release-repro: FAILED" >&2
  exit 1
fi
echo "test-check-release-repro: OK"
