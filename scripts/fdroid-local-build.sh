#!/usr/bin/env bash
# Local check of the F-Droid recipe in the fdroidserver build-server image (linux/amd64; under
# emulation on Apple Silicon). Runs readmeta, lint, rewritemeta --list, build and scanner, with the
# local repository as the source instead of the public Repo URL. Docker must be running.
# fdroid build checks out the recipe's `commit:` (the release tag, e.g. v0.1.0) from the local
# repository, so create that tag first. Run it from a plain clone: a git worktree's .git file points
# to a path outside the container.
# Usage: scripts/fdroid-local-build.sh [work-dir]   (default /tmp/gp-fdroid; the APK lands in <work-dir>/out)
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd -P)"
APPID=com.waltzofempires
IMAGE=registry.gitlab.com/fdroid/fdroidserver:buildserver

COMMIT="$(sed -n 's/^ *commit: *//p' "$ROOT/fdroid/$APPID.yml")"
if ! git -C "$ROOT" rev-parse -q --verify "$COMMIT^{commit}" >/dev/null; then
  echo "fdroid-local-build: commit '$COMMIT' from fdroid/$APPID.yml is not in this repository." >&2
  echo "Create it on the release commit first: git tag $COMMIT" >&2
  exit 1
fi
if [ ! -d "$ROOT/.git" ]; then
  echo "fdroid-local-build: $ROOT is a git worktree; run the script from a plain clone." >&2
  exit 1
fi
D="${1:-/tmp/gp-fdroid}"
mkdir -p "$D"
D="$(cd "$D" && pwd -P)"
# Docker Desktop's credential helper lives here on macOS.
export PATH="/Applications/Docker.app/Contents/Resources/bin:$PATH"

[ -d "$D/fdroidserver/.git" ] || git clone --depth 1 https://gitlab.com/fdroid/fdroidserver.git "$D/fdroidserver"
if [ ! -f "$D/categories.yml" ]; then
  curl -fsSL -o "$D/categories.yml" https://gitlab.com/fdroid/fdroiddata/-/raw/master/config/categories.yml
  # lint only needs the category names; the icons are not part of the download.
  sed -i.bak '/^  icon:/d' "$D/categories.yml" && rm -f "$D/categories.yml.bak"
fi

rm -rf "$D/data" "$D/out"
mkdir -p "$D/data/metadata" "$D/data/config" "$D/out"
cp "$ROOT/fdroid/$APPID.yml" "$D/data/metadata/"
cp "$D/categories.yml" "$D/data/config/"

start=$(date +%s)
docker run --rm --platform linux/amd64 -u vagrant --entrypoint /bin/bash \
  -v "$D/fdroidserver:/home/vagrant/fdroidserver:ro" -v "$D/data:/data:ro" \
  -v "$ROOT:/repo:ro" -v "$D/out:/out" \
  "$IMAGE" -c '
set -u
APPID='"$APPID"'
export PATH=/home/vagrant/fdroidserver:$PATH ANDROID_HOME=/opt/android-sdk
git config --global --add safe.directory "*"
cp -r /data /home/vagrant/fdroiddata && cd /home/vagrant/fdroiddata
rc=0
fdroid readmeta || rc=1
fdroid lint $APPID || rc=1
if [ -n "$(fdroid rewritemeta --list $APPID 2>/dev/null)" ]; then echo "rewritemeta: rewrite needed"; rc=1; fi
[ $rc -eq 0 ] || exit $rc
sed -i "s|^Repo: .*|Repo: /repo|" metadata/$APPID.yml
fdroid build -v -l --on-server $APPID || rc=1
fdroid scanner -v $APPID || rc=1
cp -r unsigned /out/ 2>/dev/null || true
exit $rc
'
echo "fdroid-local-build: OK in $(( $(date +%s) - start )) s; APK: $D/out/unsigned/${APPID}_*.apk"
