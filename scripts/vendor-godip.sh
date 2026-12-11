#!/usr/bin/env bash
# Rebuild third_party/godip from upstream godip at a pinned commit, with all embedded art removed.
#
# Usage: scripts/vendor-godip.sh [UPSTREAM_CLONE]
#   UPSTREAM_CLONE  git clone of github.com/zond/godip that contains the pinned commit
#                   (default: <repo>/godip, the git-ignored local clone).
#
# Steps (see third_party/godip/PATCHES.md):
#   1. git archive of the pinned commit into a temp dir;
#   2. delete every bindata.go, every svg/ directory and every *.svg file;
#   3. in each package that lost its bindata.go, write art_removed.go with an Asset()
#      stub that returns errors.New("art removed");
#   4. drop the 10.7 MB droidippy games archive (5 MB file limit) and leave a README in its place;
#   5. replace third_party/godip with the result, keeping the hand-written PATCHES.md.
# The output depends only on the pinned commit, so re-running it on a clean tree gives no git diff.
set -euo pipefail

COMMIT=cd244421928227a806808b51848ad290f88017fc
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
UPSTREAM="${1:-$REPO/godip}"
DEST="$REPO/third_party/godip"

if ! git -C "$UPSTREAM" cat-file -e "$COMMIT^{commit}" 2>/dev/null; then
  echo "vendor-godip: $UPSTREAM does not contain godip commit $COMMIT" >&2
  echo "clone it first: git clone https://github.com/zond/godip \"$UPSTREAM\"" >&2
  exit 1
fi

WORK="$(mktemp -d "${TMPDIR:-/tmp}/vendor-godip.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT
OUT="$WORK/godip"
mkdir -p "$OUT"

git -C "$UPSTREAM" archive --format=tar "$COMMIT" | tar -x -C "$OUT"

# Packages whose generated bindata.go (gzip-compressed SVG blobs) gets replaced by a stub.
pkgs="$(cd "$OUT" && find . -type f -name bindata.go | LC_ALL=C sort)"
[ -n "$pkgs" ] || { echo "vendor-godip: no bindata.go found; unexpected upstream tree" >&2; exit 1; }

for f in $pkgs; do
  dir="$(dirname "$f")"
  pkg="$(sed -n 's/^package \([A-Za-z0-9_]*\).*/\1/p' "$OUT/$f" | head -n 1)"
  [ -n "$pkg" ] || { echo "vendor-godip: no package clause in $f" >&2; exit 1; }
  rm -f "$OUT/$f"
  cat > "$OUT/$dir/art_removed.go" <<GO
// This file replaces godip's generated bindata.go, which embedded the variant's SVG art.
// The vendored copy ships no art (see third_party/godip/PATCHES.md), so every SVGMap,
// SVGUnits and SVGFlags func that reads an asset returns this error.

package $pkg

import "errors"

// Asset always fails: the embedded art was removed from this vendored copy.
func Asset(name string) ([]byte, error) {
	return nil, errors.New("art removed")
}
GO
done

(cd "$OUT" && find . -type d -name svg -prune -exec rm -rf {} +)
(cd "$OUT" && find . -type f -iname '*.svg' -exec rm -f {} +)

# The 10.7 MB droidippy game archive exceeds the repo's 5 MB per-file limit. TestDroidippyGames
# never unpacks it (it only reads games/game_<n>.txt), so it already ran zero games upstream;
# a placeholder keeps the games/ directory that the test opens.
GAMES="$OUT/variants/classical/droidippy/games"
rm -f "$GAMES/games.tar.bz2"
cat > "$GAMES/README.md" <<MD
# Droidippy game corpus (not vendored)

Upstream godip keeps \`games.tar.bz2\` (10.7 MB) here. The vendored copy drops it because the
repository limits committed files to 5 MB. To run \`TestDroidippyGames\` on the corpus, unpack
the archive from the upstream clone into this directory:

    tar -xjf <godip-clone>/variants/classical/droidippy/games/games.tar.bz2 -C .

Do not commit the unpacked \`game_<n>.txt\` files.
MD

# git archive never yields empty directories; drop the ones the deletions left behind.
(cd "$OUT" && find . -mindepth 1 -type d -empty -delete)

# Fail loudly if any art survived.
left="$(cd "$OUT" && { find . \( -iname '*.svg' -o -name bindata.go -o -type d -name svg \) -print; grep -rlI '<svg' . || true; grep -rln 'go:embed' . || true; })"
if [ -n "$left" ]; then
  echo "vendor-godip: art left after removal:" >&2
  echo "$left" >&2
  exit 1
fi

if [ -f "$DEST/PATCHES.md" ]; then
  cp "$DEST/PATCHES.md" "$OUT/PATCHES.md"
fi
rm -rf "$DEST"
mkdir -p "$(dirname "$DEST")"
mv "$OUT" "$DEST"
echo "vendor-godip: third_party/godip rebuilt from $COMMIT"
