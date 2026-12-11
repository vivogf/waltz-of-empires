#!/usr/bin/env bash
# Reproducibility check of the unsigned release APK (docs/reproducibility.md).
# Builds :androidApp:assembleRelease twice from the same commit, each in a fresh git worktree at a
# different path (so no keystore.properties, no core.aar, no build outputs), with a fresh GOCACHE
# and --no-build-cache --rerun-tasks, then compares the two unsigned APKs.
# Usage: scripts/check-release-repro.sh [commit] [out-dir]
#        scripts/check-release-repro.sh --compare <apk1> <apk2> [out-dir]   (comparison step only)
#   commit  default HEAD; out-dir default /tmp/gp-repro-out (hash tables, logs, both APKs).
# Exit 0 only when the sha256 of the two whole unsigned APKs is identical. Otherwise exit 1;
# out-dir/differing-entries.txt then lists, by entry name, every entry whose sha256 differs or
# that exists in only one APK (out-dir/diff.txt has the full hash lines).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd -P)"

# entries <apk>: one line per file entry, "sha256 size name", sorted by name.
entries() {
  python3 - "$1" << 'PY'
import hashlib, sys, zipfile
z = zipfile.ZipFile(sys.argv[1])
for i in sorted(z.infolist(), key=lambda i: i.filename):
    if not i.is_dir():
        print(hashlib.sha256(z.read(i)).hexdigest(), i.file_size, i.filename)
PY
}

# compare <apk1> <apk2> <out-dir>: exit status 0 when the whole APKs are byte-identical.
compare() {
  local a="$1" b="$2" out="$3"
  mkdir -p "$out"
  entries "$a" > "$out/entries-1.txt"
  entries "$b" > "$out/entries-2.txt"
  local sa sb
  sa="$(shasum -a 256 < "$a" | cut -d' ' -f1)"
  sb="$(shasum -a 256 < "$b" | cut -d' ' -f1)"
  echo "apk 1: $sa  $a"
  echo "apk 2: $sb  $b"
  echo "entries: $(wc -l < "$out/entries-1.txt" | tr -d ' ') and $(wc -l < "$out/entries-2.txt" | tr -d ' ')"
  diff "$out/entries-1.txt" "$out/entries-2.txt" > "$out/diff.txt" || true
  # Key by entry name (everything after the second space, names may contain spaces).
  python3 - "$out/entries-1.txt" "$out/entries-2.txt" "$out/differing-entries.txt" << 'PY'
import sys
def load(path):
    d = {}
    with open(path) as f:
        for line in f:
            h, _, rest = line.rstrip("\n").partition(" ")
            _, _, name = rest.partition(" ")
            d[name] = h
    return d
a, b = load(sys.argv[1]), load(sys.argv[2])
names = [n for n in sorted(set(a) | set(b)) if a.get(n) != b.get(n)]
with open(sys.argv[3], "w") as f:
    f.writelines(n + "\n" for n in names)
print("differing entries:", len(names))
for n in names:
    print(f"  {n}: {(a.get(n) or 'missing')[:16]} / {(b.get(n) or 'missing')[:16]}")
PY
  if [ "$sa" != "$sb" ]; then
    echo "check-release-repro: FAILED, the unsigned APKs differ (entries listed in $out/differing-entries.txt)" >&2
    return 1
  fi
  if [ -s "$out/differing-entries.txt" ]; then
    echo "check-release-repro: FAILED, entries differ" >&2
    return 1
  fi
  echo "check-release-repro: OK, the two unsigned APKs are byte-identical"
}

if [ "${1:-}" = "--compare" ]; then
  [ $# -ge 3 ] || { echo "usage: $0 --compare <apk1> <apk2> [out-dir]" >&2; exit 2; }
  compare "$2" "$3" "${4:-/tmp/gp-repro-out}"
  exit
fi

COMMIT="$(git -C "$ROOT" rev-parse --verify "${1:-HEAD}^{commit}")"
OUT="${2:-/tmp/gp-repro-out}"
WT1=/tmp/gp-repro-1
WT2=/tmp/gp-repro-2/second-checkout
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/28.2.13676358}"
export GOFLAGS=-buildvcs=false GOTOOLCHAIN=local
export PATH="$JAVA_HOME/bin:$PATH"

# The worktree and GOCACHE paths are fixed and force-removed, so two runs must not overlap.
LOCK=/tmp/gp-repro.lock
waited=0
until mkdir "$LOCK" 2> /dev/null; do
  holder="$(cat "$LOCK/pid" 2> /dev/null || true)"
  if [ -n "$holder" ] && ! kill -0 "$holder" 2> /dev/null; then
    rm -rf "$LOCK"
    continue
  fi
  if [ "$waited" -ge 900 ]; then
    echo "check-release-repro: $LOCK held by pid ${holder:-?} for 900 s" >&2
    exit 1
  fi
  sleep 2
  waited=$((waited + 2))
done

remove_worktrees() {
  for wt in "$WT1" "$WT2"; do
    git -C "$ROOT" worktree remove --force "$wt" > /dev/null 2>&1 || true
  done
  git -C "$ROOT" worktree prune
  rm -rf /tmp/gp-repro-1 /tmp/gp-repro-2 /tmp/gp-repro-gocache-1 /tmp/gp-repro-gocache-2
}
cleanup() { remove_worktrees; rm -rf "$LOCK"; }
trap cleanup EXIT
echo $$ > "$LOCK/pid"
remove_worktrees
rm -rf "$OUT"
mkdir -p "$OUT"

n=0
for wt in "$WT1" "$WT2"; do
  n=$((n + 1))
  git -C "$ROOT" worktree add --detach "$wt" "$COMMIT" > /dev/null
  printf 'sdk.dir=%s\n' "$ANDROID_HOME" > "$wt/android/local.properties"
  [ ! -e "$wt/android/keystore.properties" ] && [ ! -e "$wt/android/androidApp/libs/core.aar" ]
  start=$(date +%s)
  (
    cd "$wt/android"
    GOCACHE="/tmp/gp-repro-gocache-$n" ./gradlew --no-daemon --console=plain --max-workers=4 \
      --no-build-cache --rerun-tasks :androidApp:assembleRelease
  ) > "$OUT/build-$n.log" 2>&1 || { tail -40 "$OUT/build-$n.log" >&2; exit 1; }
  echo "build $n: $wt, $(( $(date +%s) - start )) s"
  apk="$wt/android/androidApp/build/outputs/apk/release/androidApp-release-unsigned.apk"
  [ -f "$apk" ] || { echo "missing $apk" >&2; exit 1; }
  cp "$apk" "$OUT/build-$n.apk"
done

echo "commit $COMMIT"
compare "$OUT/build-1.apk" "$OUT/build-2.apk" "$OUT"
