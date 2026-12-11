#!/usr/bin/env bash
# Checks that core.aar does not depend on the checkout directory: builds it with
# scripts/bind-core.sh in two scratch git worktrees at different paths and compares the bytes.
# Usage: scripts/check-core-aar-paths.sh [commit]   (default HEAD; the worktrees are removed afterwards)
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd -P)"
COMMIT="$(git -C "$ROOT" rev-parse "${1:-HEAD}")"
BASE="$(mktemp -d "${TMPDIR:-/tmp}/gp-aar-paths.XXXXXX")"
A="$BASE/a"
B="$BASE/deeper/other-name"

cleanup() {
  for wt in "$A" "$B"; do
    git -C "$ROOT" worktree remove --force "$wt" > /dev/null 2>&1 || true
  done
  git -C "$ROOT" worktree prune
  rm -rf "$BASE"
}
trap cleanup EXIT

for wt in "$A" "$B"; do
  git -C "$ROOT" worktree add --detach "$wt" "$COMMIT" > /dev/null
  bash "$wt/scripts/bind-core.sh" > "$BASE/$(basename "$wt").log" 2>&1 || {
    cat "$BASE/$(basename "$wt").log" >&2
    exit 1
  }
done

sa="$(shasum -a 256 < "$A/android/androidApp/libs/core.aar" | cut -d' ' -f1)"
sb="$(shasum -a 256 < "$B/android/androidApp/libs/core.aar" | cut -d' ' -f1)"
echo "commit $COMMIT"
echo "$sa  $A/android/androidApp/libs/core.aar"
echo "$sb  $B/android/androidApp/libs/core.aar"
if [ "$sa" != "$sb" ]; then
  echo "check-core-aar-paths: FAILED, core.aar depends on the checkout path" >&2
  exit 1
fi
echo "check-core-aar-paths: OK, byte-identical"
