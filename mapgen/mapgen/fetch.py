"""Scripted download of the public-domain input data into mapgen/.cache (sha256-pinned)."""
from __future__ import annotations

import hashlib
import sys
import urllib.request
from dataclasses import dataclass
from pathlib import Path

import numpy as np

from mapgen.paths import cache_dir


@dataclass(frozen=True)
class Grid:
    """Regular lon/lat grid of an ERDDAP subset: cell centres lat0 + i*step, lon0 + j*step."""

    lat0: float
    lon0: float
    step: float
    rows: int
    cols: int


@dataclass(frozen=True)
class Source:
    name: str
    url: str
    sha256: str | None  # None: not pinned yet (see Unpinned)
    licence: str
    grid: Grid | None = None  # set for ERDDAP NetCDF subsets, which are cached as a .npy array
    # Other official distributions of the same file, tried in order when `url` cannot be reached. The sha256
    # check applies to whatever was downloaded, so a mirror can only ever supply the pinned bytes.
    mirrors: tuple[str, ...] = ()
    # Release of the data set: the VERSION.txt inside a Natural Earth zip, else the publisher's version.
    # data-sources.md and THIRD_PARTY.md show the same string.
    version: str = ""


NE = "https://naciscdn.org/naturalearth"
NE_S3 = "https://naturalearth.s3.amazonaws.com"  # Natural Earth's own bucket (same files, other layout)
ERDDAP = "https://coastwatch.pfeg.noaa.gov/erddap/griddap"

# Keep in sync with mapgen/data-sources.md.
SOURCES: dict[str, Source] = {
    s.name: s
    for s in [
        Source(
            "ne_10m_admin_1_states_provinces.zip",
            f"{NE}/10m/cultural/ne_10m_admin_1_states_provinces.zip",
            "efc59726337323058f9446210adc96673179cd344e053666ee3d28cb58ba2b05",
            "public domain (Natural Earth)",
            version="5.1.1",
            mirrors=(f"{NE_S3}/10m_cultural/ne_10m_admin_1_states_provinces.zip",),
        ),
        Source(
            "ne_10m_land.zip",
            f"{NE}/10m/physical/ne_10m_land.zip",
            "e547d749445eaa0964aba76738090ec88f5e63c4585122170f98c67a7ea922dc",
            "public domain (Natural Earth)",
            version="5.1.1",
            mirrors=(f"{NE_S3}/10m_physical/ne_10m_land.zip",),
        ),
        Source(
            "ne_10m_coastline.zip",
            f"{NE}/10m/physical/ne_10m_coastline.zip",
            "bfa04cdbcbef07ef90dfca1dabb48062eca29900a113df0f389303e255484017",
            "public domain (Natural Earth)",
            version="5.0.0-pre9",
            mirrors=(f"{NE_S3}/10m_physical/ne_10m_coastline.zip",),
        ),
        Source(
            "ne_10m_lakes.zip",
            f"{NE}/10m/physical/ne_10m_lakes.zip",
            "0803a06f9c3cb4671d89b68c48b142aad9366ba40f665245e12a913fbc61722a",
            "public domain (Natural Earth)",
            version="5.0.0",
            mirrors=(f"{NE_S3}/10m_physical/ne_10m_lakes.zip",),
        ),
        Source(
            "ne_10m_rivers_lake_centerlines.zip",
            f"{NE}/10m/physical/ne_10m_rivers_lake_centerlines.zip",
            "ded71b01870855ccfe19b51f2ec14c9bb48fae23c0e9f3c11974d426433b5c38",
            "public domain (Natural Earth)",
            version="5.0.0",
            mirrors=(f"{NE_S3}/10m_physical/ne_10m_rivers_lake_centerlines.zip",),
        ),

        Source(
            "NE2_50M_SR_W.zip",
            f"{NE}/50m/raster/NE2_50M_SR_W.zip",
            "7e0e07089b699a3cccad98dd1b2446390d8e3f8c5006359d477a329cebcafaa9",
            "public domain (Natural Earth II)",
            version="3.2.0",
            mirrors=(f"{NE_S3}/50m_raster/NE2_50M_SR_W.zip",),
        ),
        Source(
            "etopo2022_45s_n28.5-74.25_w36-e75.npy",
            f"{ERDDAP}/ETOPO_2022_v1_15s.nc?z%5B(28.5):3:(74.25)%5D%5B(-36.0):3:(75.0)%5D",
            "f10664dc8afd046ea4ede38fabf54fd4bf5fc5357f6a119f8ee7ec61fd1276f7",
            "public domain (ETOPO 2022, NOAA NCEI)",
            version="2022 v1",
            grid=Grid(lat0=28.5 + 1 / 480, lon0=-36.0 + 1 / 480, step=3 / 240, rows=3661, cols=8881),
        ),
        Source(
            "etopo2022_45s_n20-51_w11-e48.npy",
            f"{ERDDAP}/ETOPO_2022_v1_15s.nc?z%5B(20.0):3:(51.0)%5D%5B(-11.0):3:(48.0)%5D",
            "1eb0e264f4d55923bbd3e9f2ff05c147f12e7106a843d5b949e7f71828746574",
            "public domain (ETOPO 2022, NOAA NCEI)",
            version="2022 v1",
            grid=Grid(lat0=20.0 + 1 / 480, lon0=-11.0 + 1 / 480, step=3 / 240, rows=2481, cols=4721),
        ),
        Source(
            "etopo2022_4m_s38.5-n80.5_world.npy",
            f"{ERDDAP}/ETOPO_2022_v1_15s.nc?z%5B(-38.5):16:(80.5)%5D%5B(-180.0):16:(180.0)%5D",
            "1405fe3e151fbe9df00b11c85fea344bb33957b142c47a53d3ebea5b802af46a",
            "public domain (ETOPO 2022, NOAA NCEI)",
            version="2022 v1",
            grid=Grid(lat0=-38.5 + 1 / 480, lon0=-180.0 + 1 / 480, step=16 / 240, rows=1786, cols=5400),
        ),
        Source(
            "etopo2022_2m_s62.5-n64.5_w130-e45.npy",
            f"{ERDDAP}/ETOPO_2022_v1_15s.nc?z%5B(-62.5):8:(64.5)%5D%5B(-130.0):8:(45.0)%5D",
            "e64eb02c3bc927b4d0a7cb1b4e7fd9949a46a9dd8a11c359d04697ab81644e0b",
            "public domain (ETOPO 2022, NOAA NCEI)",
            version="2022 v1",
            grid=Grid(lat0=-62.5 + 1 / 480, lon0=-130.0 + 1 / 480, step=8 / 240, rows=3811, cols=5251),
        ),
        Source(
            "etopo2022_4m_s25-n90_world.npy",
            f"{ERDDAP}/ETOPO_2022_v1_15s.nc?z%5B(-25.0):16:(89.99)%5D%5B(-180.0):16:(180.0)%5D",
            "7078ac164c9b6e7e4b3138085de6ab502e37d9de30d277f91fd7713282405ee6",
            "public domain (ETOPO 2022, NOAA NCEI)",
            version="2022 v1",
            grid=Grid(lat0=-25.0 + 1 / 480, lon0=-180.0 + 1 / 480, step=16 / 240, rows=1725, cols=5400),
        ),
    ]
}


class Unpinned(RuntimeError):
    """A source without a recorded sha256: the file was fetched, but nothing may use it until it is pinned."""


def sha256_of(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def _download_any(urls, dest: Path) -> None:
    """Download from the first URL that answers; the caller checks the sha256 of the result."""
    errors = []
    for url in urls:
        try:
            _download(url, dest)
            return
        except OSError as e:
            errors.append(f"{url}: {e}")
            print(f"fetch: {url} failed ({e})", file=sys.stderr)
    raise OSError("fetch: no source answered: " + "; ".join(errors))


def _download(url: str, dest: Path) -> None:
    tmp = dest.with_suffix(dest.suffix + ".part")
    print(f"fetch: {url}", file=sys.stderr)
    with urllib.request.urlopen(url, timeout=900) as r, tmp.open("wb") as f:
        while chunk := r.read(1 << 20):
            f.write(chunk)
    tmp.rename(dest)


def nc_to_npy(nc_path: Path, grid: Grid, dest: Path) -> None:
    """ERDDAP stamps the request time into the NetCDF header, so the file bytes differ per download.
    The cache keeps only the elevation array (little-endian float32, rows south to north), whose bytes
    are stable; that .npy is what data-sources.md pins."""
    from scipy.io import netcdf_file

    with netcdf_file(str(nc_path), "r", mmap=False) as f:
        lat = np.asarray(f.variables["latitude"].data, dtype=float)
        lon = np.asarray(f.variables["longitude"].data, dtype=float)
        z = np.asarray(f.variables["z"].data)
    if z.shape != (grid.rows, grid.cols) or len(lat) != grid.rows or len(lon) != grid.cols:
        raise RuntimeError(f"fetch: {nc_path.name}: grid {z.shape} != {(grid.rows, grid.cols)}")
    if abs(lat[0] - grid.lat0) > 1e-6 or abs(lon[0] - grid.lon0) > 1e-6 or abs((lat[-1] - lat[0]) / (grid.rows - 1) - grid.step) > 1e-9:
        raise RuntimeError(f"fetch: {nc_path.name}: axes start {lat[0]},{lon[0]} do not match the pinned grid")
    np.save(dest, np.ascontiguousarray(z.astype("<f4")), allow_pickle=False)


def ensure(name: str) -> Path:
    """Return the cached file, downloading it first if needed; fail on a sha256 mismatch."""
    src = SOURCES[name]
    path = cache_dir() / name
    if not path.exists():
        path.parent.mkdir(parents=True, exist_ok=True)
        if src.grid is None:
            _download_any((src.url, *src.mirrors), path)
        else:
            nc = path.with_suffix(".nc")
            _download_any((src.url, *src.mirrors), nc)
            nc_to_npy(nc, src.grid, path)
            nc.unlink()
    got = sha256_of(path)
    if src.sha256 is None:
        raise Unpinned(f"fetch: {name} is not pinned: got sha256 {got}; record it in fetch.py SOURCES and data-sources.md, then rebuild")
    if got != src.sha256:
        raise RuntimeError(f"fetch: sha256 mismatch for {name}: got {got}, want {src.sha256} (delete {path} and check data-sources.md)")
    return path


def fetch_all() -> None:
    """Fetch every source; unpinned ones are downloaded and reported with their sha256, then the call fails."""
    unpinned = []
    for name in sorted(SOURCES):
        try:
            p = ensure(name)
        except Unpinned as e:
            unpinned.append(str(e))
            continue
        print(f"{name}  {SOURCES[name].sha256}  {p.stat().st_size} B")
    if unpinned:
        raise Unpinned("\n".join(unpinned))
