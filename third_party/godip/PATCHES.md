# Changes to vendored godip

Source: `github.com/zond/godip` at commit `cd244421928227a806808b51848ad290f88017fc` (2025-11-14),
licence GPL-3.0 (`LICENSE` and `README.md` are kept unchanged).

The whole tree is produced by `scripts/vendor-godip.sh` from a local clone of upstream
(default `<repo>/godip`, or the clone given as the first argument). Do not edit files here by
hand: change the script, re-run it, and update this file. Re-running it on a clean tree gives
no `git diff`.

Rules, graphs, start positions, parsers and phase code are byte-identical to upstream. The only
changes remove embedded art and one oversized test archive.

## 1. Embedded SVG art removed

| Change | Paths |
|---|---|
| Deleted: generated go-bindata files (gzip-compressed SVG blobs, `func Asset`) | `variants/**/bindata.go` (19 files, list below) |
| Added: stub `Asset(name)` that returns `errors.New("art removed")` | `variants/**/art_removed.go` (one per deleted `bindata.go`, same package) |
| Deleted: SVG source directories | `variants/**/svg/` (19 directories, list below) |
| Deleted: original flag SVGs (the directory disappears with them) | `variants/classical/originalFlags/`, `variants/classical/originalFlags/*.svg` |
| Deleted: map generator input SVGs | `variants/generator/archive/*_input.svg` |

Packages with `bindata.go` → `art_removed.go` and a deleted `svg/` directory:
`variants/ancientmediterranean`, `variants/beta/gatewaywest`, `variants/beta/threekingdoms`,
`variants/canton`, `variants/classical`, `variants/classicalcrowded`, `variants/coldwar`,
`variants/empiresandcoalitions`, `variants/europe1939`, `variants/hundred`,
`variants/northseawars`, `variants/pure`, `variants/sengoku`, `variants/twentytwenty`,
`variants/unconstitutional`, `variants/vietnamwar`, `variants/westernworld901`,
`variants/year1908`, `variants/youngstownredux`.

Effect: every variant's `SVGMap`, `SVGUnits` and `SVGFlags` funcs still exist and keep their
upstream code, but they call `Asset`, which now returns `(nil, errors.New("art removed"))`.
This includes packages that borrow another package's art (`chaos`, `fleetrome`,
`franceaustria`, `italygermany` use `classical.Asset`; `northseawars` uses `hundred.SVGUnits`).
Upstream had no Go embed directives and none are added.

Generator inputs (`variants/generator/archive/*.yml`, `generate.py`, the template) are kept;
regenerating a variant from them would need the deleted `*_input.svg` files from upstream.

## 2. Droidippy game archive removed

| Change | Path |
|---|---|
| Deleted: 10.7 MB archive (exceeds the repository's 5 MB per-file limit) | `variants/classical/droidippy/games/games.tar.bz2` |
| Added: note on how to unpack the archive from upstream | `variants/classical/droidippy/games/README.md` |

`TestDroidippyGames` reads only unpacked `games/game_<n>.txt` files and never opens the
archive, so it ran zero games upstream and still passes. The README keeps the `games/`
directory that the test opens.

## 3. This file

| Change | Path |
|---|---|
| Added: this list of changes (kept by the script across re-runs) | `PATCHES.md` |

## Checks

- No SVG file, no `bindata.go`, no SVG markup and no Go embed directive remains (the script
  fails if its own `find`/`grep` checks find any). This file avoids spelling those markers
  literally, so the same greps over the whole directory print nothing.
- Tests: `go test ./state/... ./orders/... ./variants/classical/...` passes (the
  `services.yaml` `test_godip` command). `go test ./...` also passes, but the `variants`
  package test writes `variants/test_output_maps/` into the tree; delete it afterwards.
- `go vet` reports upstream style findings (unkeyed `godip.Unit{...}` literals); they are not patched.
- Binary size, a program that imports only `variants/classical` and calls `SVGMap()`
  (`go build -trimpath -ldflags="-s -w -buildid="`, go1.27.3 darwin/arm64, 2026-10-30):

  | godip | Size | SVG start-tag hits |
  |---|---|---|
  | upstream cd24442 | 3 740 130 B | 0 (the SVGs are gzip-compressed, so this grep proves nothing) |
  | vendored | 2 151 602 B (−42 %) | 0 |
