# Sengoku, eight clans

The local engine graph defines 81 provinces, 230 shared borders and six crossings.
Those crossings are Awa–Kii, Bitchu–Sanuki, Bungo–Iyo, Chikuzen–Nagato, Iyo–Suo and
Mikawa–Shima. Preserve the graph when changing label spacing.

The generator projects Natural Earth coastlines, lakes and rivers onto a 4096 × 3712
frame. The points in `seeds.py` partition the land. Keep capital points fixed and
adjust secondary points only where the topology and the clearance checks still pass.
The board uses the logical province outlines for hit tests. Separate paint outlines
keep the owner colour out of water such as Lake Biwa and Tokyo Bay.

## Rebuild the board

Use an isolated Python environment with the versions in `requirements.txt`.
The generator looks for `ne-cache` beside the source checkout. Pass `--cache` to
select another local directory. Supply these inputs before building.

- Natural Earth 1:10m [land](https://naturalearth.s3.amazonaws.com/10m_physical/ne_10m_land.zip),
  [lakes](https://naturalearth.s3.amazonaws.com/10m_physical/ne_10m_lakes.zip) and
  [rivers with lake centerlines](https://naturalearth.s3.amazonaws.com/10m_physical/ne_10m_rivers_lake_centerlines.zip)
- Natural Earth II [shaded relief and water](https://naturalearth.s3.amazonaws.com/50m_raster/NE2_50M_SR_W.zip)
  (`NE2_50M_SR_W.zip`, 89 MB)
- ETOPO 2022 regional height grid `etopo2022_45s_n28-44_e125-147.npy`.
  Without that grid, the renderer uses `etopo2022_4m_s38.5-n80.5_world.npy` if available.
  The coarse grid produces different relief.

### Fetch the regional height grid

Run this from the source root with the pinned Python environment active. It fetches a
9 MB NetCDF subset of the [NOAA NCEI ETOPO 2022 Ice Surface grid](https://doi.org/10.25921/fd45-gt74)
from [NOAA ERDDAP](https://oceanwatch.pifsc.noaa.gov/erddap/griddap/ETOPO_2022_v1_15s.html).
The query takes every third 15-arcsecond cell to make the 45-arcsecond grid.
It includes both endpoints. Rows run south to north from `28 + 1/480` to
`44 + 1/480` degrees north. Columns run west to east from `125 + 1/480` to
`147 + 1/480` degrees east. The 1281 × 1761 array stores metres as little-endian
float32 in row-major order. The SHA-256 check verifies the exact reference file.

```sh
(
  set -eu
  cache=../ne-cache
  work=$(mktemp -d)
  trap 'rm -rf "$work"' EXIT
  grid=etopo2022_45s_n28-44_e125-147.npy
  curl --globoff --fail --silent --show-error --location --max-filesize 12000000 \
    'https://oceanwatch.pifsc.noaa.gov/erddap/griddap/ETOPO_2022_v1_15s.nc?z[28320:3:32160][30000:3:35280]' \
    --output "$work/japan-relief.nc"
  python - "$work/japan-relief.nc" "$work/$grid" <<'PY'
import sys

import numpy as np
from scipy.io import netcdf_file

with netcdf_file(sys.argv[1], mmap=False) as source:
    heights = np.asarray(source.variables['z'].data, dtype='<f4', order='C')
    np.save(sys.argv[2], heights, allow_pickle=False)
PY
  (cd "$work" && printf '%s  %s\n' \
    844aff712d4acb90c759d8abc430084c10006e3806325a95e65dee3aa0f237d5 "$grid" \
    | shasum -a 256 -c)
  mkdir -p "$cache"
  mv "$work/$grid" "$cache/$grid"
)
```

### Build and verify offline

From the source root, build into a fresh directory for review.

```sh
work=$(mktemp -d)
(cd core && go run ./cmd/graphdump sengoku8) > "$work/graph.json"
python -B scripts/sengoku8/build.py --graph "$work/graph.json" \
  --cache ../ne-cache --out "$work/sengoku8" --previews "$work/preview"
python -B scripts/sengoku8/verify.py "$work/graph.json" "$work/sengoku8"
```

Style A uses shaded relief. Style B uses paper. The client places the names, political
borders, markers and units. Inspect the rendered board at 4× after replacing the
reviewed map assets. The Python previews alone cannot verify text under a unit.

Japan always uses the 81 English names printed on the
[large eight-clan board](https://www.vdiplomacy.com/variants/Sengoku5/cache/sampleMapLarge.png).
This includes the Russian and Auto map settings. The order panel and accessibility
labels still follow the interface language. MapLabels.kt preserves Set, Yamash,
Tojama Bay and Tushima Strait where the board differs from the manifest.
Use one font, spacing and size for all land and sea names. Keep their natural
width. Aim for the visible centre and move around pieces within the province.

The southern Yamashiro seeds leave space below the garrison. In Izu the fleet
and supply marker move together by three map pixels east and north. The printed
name keeps its own guide. Check the inscribed radius and every border with
`verify.py` after editing the seeds or the anchor offset.

Labels grow with the map up to 5.6×. They then keep 140% of their 4× screen size.
A single placement covers a full pinch in either direction for the same board.
Orders and battle results may use short callouts with a pin inside the province.
Check the opening in both interface languages with
Sengoku8NamePlacementTest and inspect the rendered map at 4× and 8×.
Keep the Russian resources for orders, menus and accessibility. Check the production
renderer with `Sengoku8GameplayRenderTest` and run `MapLabelStringsTest`,
`ProvinceNamesSeatTest`, `NamesRealBoardsTest` and `ProvinceLabelAuditTest`.
The screenshot tests write to the shared module's build directory.
