"""Mapgen-faithful Style A (relief terrain) and Style B (paper atlas) baking for Sengoku 8.

Uses real Natural Earth 1:10M coastlines, lakes (Lake Biwa), rivers, Natural Earth II
terrain colors, and ETOPO 2022 45-arcsecond elevation & bathymetry — matching Classical
and Hundred directly.
"""
from __future__ import annotations

import io
from pathlib import Path
import zipfile

import numpy as np
from PIL import Image, ImageDraw
from scipy import ndimage
import shapely
import shapely.ops

from layout import DEFAULT_CACHE, Frame, JapanData, polys

INK = np.array([62, 42, 26], dtype=np.float32) / 255.0

# Style A constants (exact mapgen/styles.py values, tuned at ref_k=1.0 -> 4096 px wide)
A_REF_K = 1.0
SEA_SHALLOW = [0.47, 0.66, 0.66]
SEA_MID = [0.27, 0.45, 0.55]
SEA_DEEP = [0.16, 0.27, 0.38]
FOAM = [0.86, 0.92, 0.90]
ROCK = [0.55, 0.51, 0.46]
SNOW = [0.95, 0.95, 0.97]
LAKE_A = [0.38, 0.56, 0.60]
COAST_A = [0.17, 0.19, 0.18]

# Style B constants (exact mapgen/styles.py values, tuned at ref_k=0.5 -> 2048 px wide)
B_REF_K = 0.5
PAPER = [0.91, 0.86, 0.73]
SEA_TINT = [0.86, 0.92, 0.95]
WATERLINES = [(4, 0.55), (9, 0.40), (15, 0.28), (23, 0.18), (33, 0.10)]
WATER_INK = [0.30, 0.36, 0.42]
WASH = [0.80, 0.66, 0.46]
HACH_MIN, HACH_GAIN, HACH_LEN = 0.06, 10.0, 65.0

NE2_PX_PER_DEG = 30
ETOPO_45S = ("etopo2022_45s_n28-44_e125-147.npy", 28.0 + 1 / 480, 125.0 + 1 / 480, 3 / 240)
ETOPO_4M = ("etopo2022_4m_s38.5-n80.5_world.npy", -38.5 + 1 / 480, -180.0 + 1 / 480, 16 / 240)


def _scaled(px: float, k: float, ref_k: float) -> float:
    return px * k / ref_k


def _pixel_lonlat(frame: Frame, size: tuple[int, int]):
    w, h = size
    k = w / frame.width
    mpp = 1.0 / (k * frame.scale)
    xs = frame.xmin + (np.arange(w, dtype=np.float64) + 0.5) * mpp
    ys = frame.ymax - (np.arange(h, dtype=np.float64) + 0.5) * mpp
    X, Y = np.meshgrid(xs, ys)
    lon, lat = frame._inv.transform(X.ravel(), Y.ravel())
    return np.asarray(lon).reshape(h, w), np.asarray(lat).reshape(h, w), mpp


def _elevation(lon: np.ndarray, lat: np.ndarray, cache: Path) -> np.ndarray:
    name, lat0, lon0, step = ETOPO_45S if (cache / ETOPO_45S[0]).exists() else ETOPO_4M
    z = np.load(cache / name, allow_pickle=False)
    ri = (lat - lat0) / step
    ci = (lon - lon0) / step
    return ndimage.map_coordinates(z, [ri, ci], order=1, mode="nearest").astype(np.float32)


def _ne2_colour(lon: np.ndarray, lat: np.ndarray, cache: Path) -> np.ndarray:
    path = cache / "NE2_50M_SR_W.zip"
    with zipfile.ZipFile(path) as zf:
        raw = zf.read("NE2_50M_SR_W/NE2_50M_SR_W.tif")
    Image.MAX_IMAGE_PIXELS = None
    im = Image.open(io.BytesIO(raw))
    c0 = max(0, int(np.floor((lon.min() + 180) * NE2_PX_PER_DEG)) - 4)
    c1 = min(im.width, int(np.ceil((lon.max() + 180) * NE2_PX_PER_DEG)) + 4)
    r0 = max(0, int(np.floor((90 - lat.max()) * NE2_PX_PER_DEG)) - 4)
    r1 = min(im.height, int(np.ceil((90 - lat.min()) * NE2_PX_PER_DEG)) + 4)
    win = np.asarray(im.convert("RGB").crop((c0, r0, c1, r1)), dtype=np.float32) / 255.0
    ci = (lon + 180) * NE2_PX_PER_DEG - 0.5 - c0
    ri = (90 - lat) * NE2_PX_PER_DEG - 0.5 - r0
    out = np.empty(lon.shape + (3,), dtype=np.float32)
    for c in range(3):
        out[..., c] = ndimage.map_coordinates(win[..., c], [ri, ci], order=1, mode="nearest")
    return out


def _rasterize(geom, size: tuple[int, int], k: float, ss: int = 2) -> np.ndarray:
    w, h = size
    im = Image.new("L", (w * ss, h * ss), 0)
    dr = ImageDraw.Draw(im)
    for p in sorted(polys(geom), key=lambda p: (-p.area, p.bounds)):
        ext = [(x * k * ss, y * k * ss) for x, y in p.exterior.coords]
        dr.polygon(ext, fill=255)
        for hole in p.interiors:
            dr.polygon([(x * k * ss, y * k * ss) for x, y in hole.coords], fill=0)
    a = np.asarray(im, dtype=np.float32) / 255.0
    return a.reshape(h, ss, w, ss).mean(axis=(1, 3)) if ss > 1 else a


def _draw_lines(lines: list[list[tuple[float, float]]], size: tuple[int, int], k: float, width_px: float, ss: int = 4) -> np.ndarray:
    w, h = size
    im = Image.new("L", (w * ss, h * ss), 0)
    dr = ImageDraw.Draw(im)
    lw = max(1, int(round(width_px * ss)))
    for line in lines:
        pts = [(x * k * ss, y * k * ss) for x, y in line]
        if len(pts) >= 2:
            dr.line(pts, fill=255, width=lw, joint="curve")
    a = np.asarray(im, dtype=np.float32) / 255.0
    return a.reshape(h, ss, w, ss).mean(axis=(1, 3)) if ss > 1 else a


def _boundary_lines(geom) -> list[list[tuple[float, float]]]:
    out = []
    for p in polys(geom):
        for r in (p.exterior, *p.interiors):
            out.append(list(r.coords))
    return out


def _geom_lines(geoms) -> list[list[tuple[float, float]]]:
    out = []
    for g in geoms:
        for p in shapely.get_parts(g):
            if p.geom_type == "LineString":
                out.append(list(p.coords))
            elif p.geom_type == "MultiLineString":
                out.extend(list(q.coords) for q in p.geoms)
    return out


def _fbm(shape: tuple[int, int], seed: int, cell: float, octaves: int = 5, gain: float = 0.5) -> np.ndarray:
    rng = np.random.default_rng(seed)
    h, w = shape
    out = np.zeros(shape, dtype=np.float32)
    amp, total = 1.0, 0.0
    for _ in range(octaves):
        gh, gw = int(np.ceil(h / cell)) + 4, int(np.ceil(w / cell)) + 4
        g = rng.standard_normal((gh, gw)).astype(np.float32)
        yy = (np.arange(h, dtype=np.float32) / cell) + 1.5
        xx = (np.arange(w, dtype=np.float32) / cell) + 1.5
        layer = ndimage.map_coordinates(g, np.meshgrid(yy, xx, indexing="ij"), order=3, mode="nearest")
        out += amp * layer
        total += amp * amp
        amp *= gain
        cell = max(cell / 2.0, 1.0)
    return out / np.sqrt(total)


def _lerp3(a, b, t):
    t = np.asarray(t, dtype=np.float32)[..., None]
    return np.asarray(a, dtype=np.float32) * (1 - t) + np.asarray(b, dtype=np.float32) * t


def _blend(base: np.ndarray, colour, alpha: np.ndarray) -> np.ndarray:
    a = np.clip(alpha, 0, 1)[..., None]
    return base * (1 - a) + np.asarray(colour, dtype=np.float32) * a


def _coast_distance(land: np.ndarray, inside: bool = False) -> np.ndarray:
    mask = land >= 0.5
    return ndimage.distance_transform_edt(mask if inside else ~mask).astype(np.float32)


def _hillshade(z: np.ndarray, mpp: float, az: float, alt: float, exag: float, sigma: float) -> np.ndarray:
    zs = ndimage.gaussian_filter(z, sigma) if sigma > 0 else z
    gy, gx = np.gradient(zs * exag, mpp)
    a, e = np.radians(az), np.radians(alt)
    lx, ly, lz = np.cos(e) * np.sin(a), np.cos(e) * np.cos(a), np.sin(e)
    nx, ny = -gx, gy
    return np.clip((nx * lx + ny * ly + lz) / np.sqrt(nx * nx + ny * ny + 1.0), 0, 1).astype(np.float32)


def _norm_shade(hs: np.ndarray, land: np.ndarray) -> np.ndarray:
    sel = hs[land > 0.5]
    p60 = float(np.percentile(sel, 60)) if sel.size else 1.0
    return hs / max(p60, 1e-3)


def _dashed_bridges(routes: dict, dash_u: float, gap_u: float) -> list[list[tuple[float, float]]]:
    segs = []
    for line in routes.values():
        length = line.length
        if length <= 0:
            continue
        pos = 0.0
        while pos < length:
            sub = shapely.ops.substring(line, pos, min(pos + dash_u, length))
            if sub.geom_type == "LineString" and len(sub.coords) >= 2:
                segs.append(list(sub.coords))
            pos += dash_u + gap_u
    return segs


def _paper(shape, seed: int, s) -> np.ndarray:
    n = _fbm(shape, seed + 1, s(160.0))
    rng = np.random.default_rng(seed + 2)
    grain = ndimage.gaussian_filter(rng.standard_normal(shape).astype(np.float32), 0.6)
    grain /= max(float(grain.std()), 1e-6)
    stains = np.clip((_fbm(shape, seed + 3, s(90.0), octaves=3) - 1.3) / 1.0, 0, 1)
    tone = 1 + 0.025 * n + 0.018 * grain - 0.08 * stains
    return np.asarray(PAPER, dtype=np.float32) * tone[..., None]


def _hachures(z: np.ndarray, land: np.ndarray, seed: int, s, mpp: float) -> np.ndarray:
    zs = ndimage.gaussian_filter(np.maximum(z, 0), s(1.4))
    gy, gx = np.gradient(zs, mpp)
    m = np.hypot(gx, gy)
    h, w = m.shape
    step = s(6.0)
    rng = np.random.default_rng(seed + 5)
    ss = 4
    im = Image.new("L", (w * ss, h * ss), 0)
    dr = ImageDraw.Draw(im)
    lw = max(1, int(round(0.8 * ss)))
    ys = np.arange(step / 2, h, step)
    xs = np.arange(step / 2, w, step)
    for y0 in ys:
        jit = rng.uniform(-0.35, 0.35, size=(len(xs), 2)) * step
        roll = rng.uniform(0, 1, size=(len(xs),))
        for x0, (jx, jy), r in zip(xs, jit, roll):
            x, y = x0 + jx, y0 + jy
            xi, yi = int(x), int(y)
            if not (0 <= xi < w and 0 <= yi < h) or land[yi, xi] < 0.99:
                continue
            mm = float(m[yi, xi])
            if mm <= HACH_MIN or r > (mm - HACH_MIN * 0.6) * HACH_GAIN:
                continue
            ln = s(min(2.5 + mm * HACH_LEN, 7.0))
            ux, uy = gx[yi, xi] / max(mm, 1e-6), gy[yi, xi] / max(mm, 1e-6)
            dx, dy = ux * ln / 2, uy * ln / 2
            dr.line([((x - dx) * ss, (y - dy) * ss), ((x + dx) * ss, (y + dy) * ss)], fill=255, width=lw)
    a = np.asarray(im, dtype=np.float32) / 255.0
    return a.reshape(h, ss, w, ss).mean(axis=(1, 3)) * land


def _graticule(frame: Frame, size: tuple[int, int], k: float, s, step: int = 2) -> np.ndarray:
    lon0, lat0, lon1, lat1 = frame.lonlat_bbox(0)
    lines = []
    for lon in range(int(np.floor(lon0 / step) * step), int(lon1) + step, step):
        lines.append([(lon, la) for la in np.linspace(max(lat0, -85), min(lat1, 85), 300)])
    for lat in range(int(np.floor(lat0 / step) * step), int(lat1) + step, step):
        lines.append([(lo, lat) for lo in np.linspace(lon0, lon1, 400)])
    dashed = []
    dash, gap = s(7.0) / k, s(5.0) / k
    for ln in lines:
        for g in shapely.get_parts(frame.project(shapely.LineString(ln))):
            if g.geom_type != "LineString":
                continue
            length = g.length
            pos = 0.0
            while pos < length:
                seg = shapely.ops.substring(g, pos, min(pos + dash, length))
                if seg.geom_type == "LineString" and len(seg.coords) >= 2:
                    dashed.append(list(seg.coords))
                pos += dash + gap
    return _draw_lines(dashed, size, k, s(0.8))


def _frame_lines(size: tuple[int, int], s) -> np.ndarray:
    w, h = size
    im = Image.new("L", (w, h), 0)
    dr = ImageDraw.Draw(im)
    o, i = int(round(s(3))), int(round(s(9)))
    dr.rectangle([o, o, w - 1 - o, h - 1 - o], outline=255, width=max(1, int(round(s(2.5)))))
    dr.rectangle([i, i, w - 1 - i, h - 1 - i], outline=255, width=1)
    return np.asarray(im, dtype=np.float32) / 255.0


def _bake_a(data: JapanData, routes: dict, size: tuple[int, int], cache: Path, seed: int) -> np.ndarray:
    frame = data.frame
    k = size[0] / frame.width
    s = lambda px: _scaled(px, k, A_REF_K)  # noqa: E731
    lon, lat, mpp = _pixel_lonlat(frame, size)
    z = _elevation(lon, lat, cache)
    lakes = _rasterize(data.lakes, size, k, ss=2)
    land = np.clip(_rasterize(data.all_land, size, k, ss=2) - lakes, 0, 1)

    zl = np.maximum(z, 0.0)
    hs = 0.65 * _hillshade(zl, mpp, 315, 40, 3.0, s(1.0)) + 0.35 * _hillshade(zl, mpp, 270, 50, 4.0, s(4.0))
    hsn = _norm_shade(hs, land)

    ne2 = _ne2_colour(lon, lat, cache)
    tint = np.stack([ndimage.gaussian_filter(ne2[..., c], s(5.0)) for c in range(3)], axis=-1)
    lum = (0.299 * tint[..., 0] + 0.587 * tint[..., 1] + 0.114 * tint[..., 2])[..., None]
    col = (tint - lum) * 0.85 + 0.60 + 0.12 * (lum - 0.45)
    col = col * np.array([1.02, 0.98, 0.90], dtype=np.float32)
    col = _blend(col, ROCK, np.clip((z - 900) / 1400, 0, 1) * 0.35)
    col = _blend(col, SNOW, np.clip((z - 2300) / 500, 0, 1) * 0.6)
    land_rgb = col * np.clip(0.15 + 0.85 * hsn, 0.2, 1.4)[..., None]

    d_in = _coast_distance(land, inside=True)
    land_rgb = land_rgb * (1 - 0.28 * np.exp(-d_in / s(1.2)))[..., None]

    depth = np.clip(-z, 0, None)
    t = np.sqrt(np.clip(depth / 4500.0, 0, 1))
    sea = np.where(
        (t < 0.35)[..., None],
        _lerp3(SEA_SHALLOW, SEA_MID, t / 0.35),
        _lerp3(SEA_MID, SEA_DEEP, (t - 0.35) / 0.65),
    )
    sea = sea + (0.025 * _fbm(land.shape, seed + 11, s(220.0)))[..., None]
    d = _coast_distance(land + lakes) / max(k / A_REF_K, 1e-6)
    foam = 0.55 * np.exp(-d / 1.6) + 0.12 * np.exp(-(((d - 6) / 2) ** 2))
    sea = _blend(sea, FOAM, foam)

    # Subtle strait-crossing dashes over water.
    br_segs = _dashed_bridges(routes, s(6.5) / k, s(5.0) / k)
    if br_segs:
        sea = _blend(sea, FOAM, _draw_lines(br_segs, size, k, max(s(2.0), 1.0)) * 0.72)

    rgb = sea * (1 - land)[..., None] + land_rgb * land[..., None]
    rgb = _blend(rgb, LAKE_A, lakes)
    if data.rivers:
        rgb = _blend(rgb, LAKE_A, _draw_lines(_geom_lines(data.rivers), size, k, max(s(1.6), 0.7)) * land * 0.9)
    coast = _draw_lines(_boundary_lines(data.all_land) + _boundary_lines(data.lakes), size, k, max(s(1.1), 0.6))
    rgb = _blend(rgb, COAST_A, coast * 0.55)
    return np.clip(rgb, 0, 1)


def _bake_b(data: JapanData, routes: dict, size: tuple[int, int], cache: Path, seed: int) -> np.ndarray:
    frame = data.frame
    k = size[0] / frame.width
    s = lambda px: _scaled(px, k, B_REF_K)  # noqa: E731
    lon, lat, mpp = _pixel_lonlat(frame, size)
    z = _elevation(lon, lat, cache)
    lakes = _rasterize(data.lakes, size, k, ss=2)
    land = np.clip(_rasterize(data.all_land, size, k, ss=2) - lakes, 0, 1)

    paper = _paper(land.shape, seed, s)
    hsn = _norm_shade(_hillshade(np.maximum(z, 0), mpp, 315, 45, 3.0, s(1.0)), land)
    land_rgb = paper * np.clip(0.88 + 0.12 * hsn, 0.75, 1.05)[..., None]

    d_in = _coast_distance(land, inside=True) / max(k / B_REF_K, 1e-6)
    wn = 0.75 + 0.25 * _fbm(land.shape, seed + 7, s(60.0))
    a = (0.10 + 0.20 * np.exp(-d_in / 9.0)) * wn + 0.18 * np.exp(-d_in / 1.5)
    land_rgb = land_rgb * (1 - np.clip(a, 0, 1)[..., None] * (1 - np.asarray(WASH, dtype=np.float32)))

    sea = paper * np.asarray(SEA_TINT, dtype=np.float32)
    w, h = size
    water_all = np.clip(_rasterize(data.all_land, (w * 2, h * 2), k * 2, ss=1), 0, 1)
    d2 = _coast_distance(water_all) / 2.0 / max(k / B_REF_K, 1e-6)
    sigma = 0.65
    wl = np.zeros_like(d2)
    for di, wt in WATERLINES:
        wl += wt * np.exp(-0.5 * ((d2 - di) / sigma) ** 2)
    wl = wl.reshape(h, 2, w, 2).mean(axis=(1, 3))
    sea = _blend(sea, WATER_INK, wl * 0.9)

    # Subtle dashed maritime crossing ticks over water for the 6 straits.
    br_segs = _dashed_bridges(routes, s(4.5) / k, s(3.5) / k)
    if br_segs:
        sea = _blend(sea, INK, _draw_lines(br_segs, size, k, max(s(1.3), 0.7)) * 0.55)

    rgb = sea * (1 - land)[..., None] + land_rgb * land[..., None]
    rgb = _blend(rgb, INK * 0.9, _hachures(z, land, seed, s, mpp) * 0.6)
    rgb = _blend(rgb, INK, _graticule(frame, size, k, s, step=2) * 0.30)
    if data.rivers:
        rgb = _blend(rgb, WATER_INK, _draw_lines(_geom_lines(data.rivers), size, k, s(1.1)) * land * 0.8)
    coast = _draw_lines(_boundary_lines(data.all_land) + _boundary_lines(data.lakes), size, k, s(1.3))
    rgb = _blend(rgb, INK, coast * (235 / 255))
    rgb = _blend(rgb, INK, _frame_lines(size, s) * 0.85)
    return np.clip(rgb, 0, 1)


def art(data: JapanData, routes: dict, style: str, width_px: int, cache: Path = DEFAULT_CACHE, seed: int = 1570) -> Image.Image:
    height_px = int(round(width_px * data.frame.height / data.frame.width))
    size = (width_px, height_px)
    rgb = _bake_a(data, routes, size, cache, seed) if style == "A" else _bake_b(data, routes, size, cache, seed)
    return Image.fromarray(np.clip(np.rint(rgb * 255.0), 0, 255).astype(np.uint8), "RGB")
