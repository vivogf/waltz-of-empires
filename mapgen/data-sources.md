# mapgen data sources

`uv run mapgen fetch` downloads every file below into `mapgen/.cache/` and checks its sha256.
`uv run mapgen build` calls the same fetch step, so a fresh checkout needs only network access.
A sha256 mismatch stops the build. The raw data is never committed.

Fallback for the Natural Earth files: when `naciscdn.org` does not answer, `fetch.py` downloads the same file
from Natural Earth's own S3 bucket, `https://naturalearth.s3.amazonaws.com/<scale>_<theme>/<file>.zip`
(for example `https://naturalearth.s3.amazonaws.com/10m_cultural/ne_10m_admin_1_states_provinces.zip`).
The sha256 check is the same, so the fallback can only supply the pinned bytes; on 2026-10-31 all five
files there matched the pins below byte for byte. ETOPO 2022 has no such fallback: no other official
distribution of it was reachable from the build container (NOAA hosts `coastwatch.pfeg.noaa.gov`,
`www.ncei.noaa.gov`, `www.ngdc.noaa.gov` and the other NOAA ERDDAP servers were refused by its proxy, and
the AWS Open Data registry lists no ETOPO bucket).

| File | Version | URL | sha256 | Licence | Used for |
|---|---|---|---|---|---|
| `ne_10m_admin_1_states_provinces.zip` | 5.1.1 | https://naciscdn.org/naturalearth/10m/cultural/ne_10m_admin_1_states_provinces.zip | `efc59726337323058f9446210adc96673179cd344e053666ee3d28cb58ba2b05` | Public domain (Natural Earth) | Land atoms: provinces are unions of admin-1 regions; land/sea mask |
| `ne_10m_land.zip` | 5.1.1 | https://naciscdn.org/naturalearth/10m/physical/ne_10m_land.zip | `e547d749445eaa0964aba76738090ec88f5e63c4585122170f98c67a7ea922dc` | Public domain (Natural Earth) | Land mask for the tile styles |
| `ne_10m_coastline.zip` | 5.0.0-pre9 | https://naciscdn.org/naturalearth/10m/physical/ne_10m_coastline.zip | `bfa04cdbcbef07ef90dfca1dabb48062eca29900a113df0f389303e255484017` | Public domain (Natural Earth) | Coast lines for the tile styles |
| `ne_10m_lakes.zip` | 5.0.0 | https://naciscdn.org/naturalearth/10m/physical/ne_10m_lakes.zip | `0803a06f9c3cb4671d89b68c48b142aad9366ba40f665245e12a913fbc61722a` | Public domain (Natural Earth) | Lakes ≥ 150 km² in the tiles (reservoirs dropped: 1901 geography) |
| `ne_10m_rivers_lake_centerlines.zip` | 5.0.0 | https://naciscdn.org/naturalearth/10m/physical/ne_10m_rivers_lake_centerlines.zip (fallback https://naturalearth.s3.amazonaws.com/10m_physical/ne_10m_rivers_lake_centerlines.zip) | `ded71b01870855ccfe19b51f2ec14c9bb48fae23c0e9f3c11974d426433b5c38` | Public domain (Natural Earth) | Spec rivers taken from Natural Earth (`rivers: {ne: [...]}`): the Nile on `ancientmediterranean` cuts the admin-1 regions into its banks and is drawn by the tiles |
| `NE2_50M_SR_W.zip` | 3.2.0 | https://naciscdn.org/naturalearth/50m/raster/NE2_50M_SR_W.zip | `7e0e07089b699a3cccad98dd1b2446390d8e3f8c5006359d477a329cebcafaa9` | Public domain (Natural Earth II) | Style A land colour (blurred σ 5 px to remove its own shading) |
| `etopo2022_45s_n28.5-74.25_w36-e75.npy` | 2022 v1 | https://coastwatch.pfeg.noaa.gov/erddap/griddap/ETOPO_2022_v1_15s.nc?z%5B(28.5):3:(74.25)%5D%5B(-36.0):3:(75.0)%5D | `f10664dc8afd046ea4ede38fabf54fd4bf5fc5357f6a119f8ee7ec61fd1276f7` | Public domain (ETOPO 2022, NOAA NCEI) | Relief (hillshade, hachures, rock/snow) and sea depth for both tile styles |
| `etopo2022_45s_n20-51_w11-e48.npy` | 2022 v1 | https://coastwatch.pfeg.noaa.gov/erddap/griddap/ETOPO_2022_v1_15s.nc?z%5B(20.0):3:(51.0)%5D%5B(-11.0):3:(48.0)%5D | `1eb0e264f4d55923bbd3e9f2ff05c147f12e7106a843d5b949e7f71828746574` | Public domain (ETOPO 2022, NOAA NCEI) | Relief and sea depth of `ancientmediterranean` (reaches 20° N, south of the subset above) |
| `etopo2022_4m_s38.5-n80.5_world.npy` | 2022 v1 | https://coastwatch.pfeg.noaa.gov/erddap/griddap/ETOPO_2022_v1_15s.nc?z%5B(-38.5):16:(80.5)%5D%5B(-180.0):16:(180.0)%5D | `1405fe3e151fbe9df00b11c85fea344bb33957b142c47a53d3ebea5b802af46a` | Public domain (ETOPO 2022, NOAA NCEI) | Relief and sea depth of the world map `coldwar` (stride 16 = 4′, 1786 × 5400 cells, ≈39 MB) |
| `etopo2022_2m_s62.5-n64.5_w130-e45.npy` | 2022 v1 | https://coastwatch.pfeg.noaa.gov/erddap/griddap/ETOPO_2022_v1_15s.nc?z%5B(-62.5):8:(64.5)%5D%5B(-130.0):8:(45.0)%5D | `e64eb02c3bc927b4d0a7cb1b4e7fd9949a46a9dd8a11c359d04697ab81644e0b` | Public domain (ETOPO 2022, NOAA NCEI) | Relief and sea depth for `southamerica4` and `atlanticcolonies` (stride 8 = 2′, 3811 × 5251 cells, ≈80 MB). Spans the Atlantic from 62.5° S to 64.5° N |
| `etopo2022_4m_s25-n90_world.npy` | 2022 v1 | https://coastwatch.pfeg.noaa.gov/erddap/griddap/ETOPO_2022_v1_15s.nc?z%5B(-25.0):16:(89.99)%5D%5B(-180.0):16:(180.0)%5D | `7078ac164c9b6e7e4b3138085de6ab502e37d9de30d277f91fd7713282405ee6` | Public domain (ETOPO 2022, NOAA NCEI) | Relief and sea depth of `civilwar`, whose frame reaches 86° N, north of the world subset above (stride 16 = 4′, 1725 × 5400 cells, ≈37 MB) |

The two S6 ETOPO subsets were fetched successfully on the Mac; the earlier HTTP 403 applied only to the
build container. Their converted `.npy` hashes are pinned above. `hundred` and `northseawars` use
the pinned 45″ subset above. The 2′ subset was fetched on the Mac on 2026-11-05; a second download the same
day converted to the same `.npy` sha256. The `pure` map reads no data at all (procedural schematic, `mapgen/schematic.py`).

ETOPO 2022 subset: ERDDAP returns NetCDF (15″ grid, stride 3 = 45″, 3661 × 8881 cells, ≈130 MB, a few minutes).
ERDDAP writes the request time into the NetCDF `history` attribute, so the downloaded bytes differ on every
download. `fetch.py` therefore checks the grid axes, converts the elevation to a little-endian float32 `.npy`
(rows south → north) and deletes the `.nc`; the sha256 above pins that `.npy`, whose bytes are stable.
Dataset page: https://www.ncei.noaa.gov/products/etopo-global-relief-model (DOI 10.25921/fd45-gt74).

Natural Earth terms: https://www.naturalearthdata.com/about/terms-of-use/ (public domain, no permission needed;
map.json `attribution` and `THIRD_PARTY.md` credit it anyway). ETOPO 2022 is a work of the US government
(public domain); NOAA NCEI is credited the same way.

The list in code is `mapgen/mapgen/fetch.py` (`SOURCES`); keep both in sync (`tests/test_sources_doc.py` checks
file, version, URL and sha256 against this table and the versions against `THIRD_PARTY.md`).
Version: the `VERSION.txt` inside each Natural Earth zip; `NE2_50M_SR_W.zip` has none, so its version is the one on
its download page (https://www.naturalearthdata.com/downloads/50m-raster-data/50m-natural-earth-2/, 3.2.0);
ETOPO 2022 is release v1 (`ETOPO_2022_v1_15s`).
The adjacency reference is not downloaded: `mapgen build` runs `go -C core run ./cmd/graphdump <variant>`
and keeps the output in `mapgen/out/<variant>/graph.json`.

## Civil War and WWII geographic assets

`civilwar` and `wwii` use the pinned Natural Earth admin-1, land, coastline, lakes, rivers,
Natural Earth II and ETOPO 2022 files above. No variant artwork is used.
Civil War uses the pinned 4′ world ETOPO subset; WWII uses the pinned 45″ European subset.
Civil War's opt-in `lakes` list removes Lake Erie, Lake Ontario, Lake Superior,
Lake Michigan and Lake Huron from logical land using the pinned Natural Earth lakes data.
Its Mississippi, Missouri, Ohio, Ottawa, Hudson and Saint Lawrence waterways use public-domain
Natural Earth centre lines and geographic coordinate traces in its spec.
The WWII Baltic strait outlines derive from the same public-domain admin-1 shore geometry.
Hand-specified strait and canal coordinates describe geography, not traced variant artwork.
