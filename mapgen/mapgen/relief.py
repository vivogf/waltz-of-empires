"""Input rasters resampled onto the map frame: ETOPO 2022 elevation and Natural Earth II colour."""
from __future__ import annotations

import io
import zipfile
from dataclasses import dataclass

import numpy as np
from PIL import Image
from scipy import ndimage

from mapgen import fetch
from mapgen.frame import Frame

NE2_PX_PER_DEG = 30  # NE2_50M_SR_W: 10800 x 5400 px, whole world, -180..180 / 90..-90


@dataclass
class Lonlat:
    lon: np.ndarray
    lat: np.ndarray
    metres_per_px: float


def pixel_lonlat(frame: Frame, size: tuple[int, int]) -> Lonlat:
    """lon/lat of every pixel centre of a frame raster of `size` (w, h)."""
    w, h = size
    k = w / frame.width  # pixels per map unit
    mpp = 1.0 / (k * frame.scale)
    xs = frame.xmin + (np.arange(w, dtype=np.float64) + 0.5) * mpp
    ys = frame.ymax - (np.arange(h, dtype=np.float64) + 0.5) * mpp
    X, Y = np.meshgrid(xs, ys)
    lon, lat = frame._inv.transform(X.ravel(), Y.ravel())
    return Lonlat(np.asarray(lon).reshape(h, w), np.asarray(lat).reshape(h, w), mpp)


def elevation(source: str, ll: Lonlat) -> np.ndarray:
    """ETOPO 2022 surface elevation in metres (bilinear), float32 (h, w)."""
    src = fetch.SOURCES[source]
    z = np.load(fetch.ensure(source), allow_pickle=False)
    g = src.grid
    ri = (ll.lat - g.lat0) / g.step
    ci = (ll.lon - g.lon0) / g.step
    return ndimage.map_coordinates(z, [ri, ci], order=1, mode="nearest").astype(np.float32)


def _ne2_window(ll: Lonlat) -> tuple[np.ndarray, int, int]:
    path = fetch.ensure("NE2_50M_SR_W.zip")
    with zipfile.ZipFile(path) as zf:
        data = zf.read("NE2_50M_SR_W/NE2_50M_SR_W.tif")
    Image.MAX_IMAGE_PIXELS = None
    im = Image.open(io.BytesIO(data))
    c0 = max(0, int(np.floor((ll.lon.min() + 180) * NE2_PX_PER_DEG)) - 4)
    c1 = min(im.width, int(np.ceil((ll.lon.max() + 180) * NE2_PX_PER_DEG)) + 4)
    r0 = max(0, int(np.floor((90 - ll.lat.max()) * NE2_PX_PER_DEG)) - 4)
    r1 = min(im.height, int(np.ceil((90 - ll.lat.min()) * NE2_PX_PER_DEG)) + 4)
    win = np.asarray(im.convert("RGB").crop((c0, r0, c1, r1)), dtype=np.float32) / 255.0
    return win, c0, r0


def ne2_colour(ll: Lonlat) -> np.ndarray:
    """Natural Earth II colour (bilinear), float32 (h, w, 3) in [0, 1]."""
    win, c0, r0 = _ne2_window(ll)
    ci = (ll.lon + 180) * NE2_PX_PER_DEG - 0.5 - c0
    ri = (90 - ll.lat) * NE2_PX_PER_DEG - 0.5 - r0
    out = np.empty(ll.lon.shape + (3,), dtype=np.float32)
    for c in range(3):
        out[..., c] = ndimage.map_coordinates(win[..., c], [ri, ci], order=1, mode="nearest")
    return out
