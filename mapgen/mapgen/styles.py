"""Tile styles: A "terrain" (relief, Natural Earth II colours, sea depth, coast glow) and B "paper"
(parchment, ink coast, waterlines, hachures, watercolour wash). Nothing political and no text is baked:
power colours, borders, markers and labels are drawn by the app at runtime.

Both bakes are pure functions of (frame, land shapes, input rasters, seed, size).
"""
from __future__ import annotations

from dataclasses import dataclass, field

import numpy as np
import shapely
import shapely.ops
from PIL import Image, ImageDraw
from scipy import ndimage

from mapgen import raster, relief
from mapgen.frame import Frame
from mapgen.land import TileLand

INK = np.array([62, 42, 26], dtype=np.float32) / 255.0


@dataclass
class BakeInput:
    frame: Frame
    land: TileLand
    etopo: str  # fetch.SOURCES name of the elevation grid
    seed: int
    graticule_deg: int = 5  # spacing of the style B graticule
    rivers: list = field(default_factory=list)  # spec rivers drawn by the tiles (map-unit lines)


@dataclass
class Layers:
    """Everything both styles need at one raster size."""

    size: tuple[int, int]
    k: float  # pixels per map unit
    ll: relief.Lonlat
    z: np.ndarray
    land: np.ndarray  # coverage 0..1 (lakes removed)
    lakes: np.ndarray


def _lines(geoms) -> list[list[tuple[float, float]]]:
    """Coordinate lists of all LineString parts of the given line geometries."""
    out = []
    for g in geoms:
        for p in shapely.get_parts(g):
            if p.geom_type == "LineString":
                out.append(list(p.coords))
            elif p.geom_type == "MultiLineString":
                out.extend(list(q.coords) for q in p.geoms)
    return out


def layers(inp: BakeInput, size: tuple[int, int], ss: int = 2) -> Layers:
    k = size[0] / inp.frame.width
    ll = relief.pixel_lonlat(inp.frame, size)
    z = relief.elevation(inp.etopo, ll)
    lakes = raster.rasterize(inp.land.lakes, size, k, ss)
    land = np.clip(raster.rasterize(inp.land.land, size, k, ss) - lakes, 0, 1)
    return Layers(size, k, ll, z, land, lakes)


def hillshade(z: np.ndarray, mpp: float, az: float, alt: float, exag: float, sigma: float) -> np.ndarray:
    zs = ndimage.gaussian_filter(z, sigma) if sigma > 0 else z
    gy, gx = np.gradient(zs * exag, mpp)  # gy grows southwards (image rows)
    a, e = np.radians(az), np.radians(alt)
    lx, ly, lz = np.cos(e) * np.sin(a), np.cos(e) * np.cos(a), np.sin(e)
    nx, ny = -gx, gy  # surface normal (east, north, up) before normalising
    return np.clip((nx * lx + ny * ly + lz) / np.sqrt(nx * nx + ny * ny + 1.0), 0, 1).astype(np.float32)


def _norm_shade(hs: np.ndarray, land: np.ndarray) -> np.ndarray:
    sel = hs[land > 0.5]
    p60 = float(np.percentile(sel, 60)) if sel.size else 1.0
    return hs / max(p60, 1e-3)


def _scaled(px: float, k: float, ref_k: float) -> float:
    """A length tuned in pixels at `ref_k` pixels/unit, expressed at `k` (keeps small test bakes similar)."""
    return px * k / ref_k


# ---------------------------------------------------------------- style A
A_REF_K = 1.0  # A parameters are tuned at scale 1.0 (4096 px wide, ~1.15 km/px)
SEA_SHALLOW, SEA_MID, SEA_DEEP = [0.47, 0.66, 0.66], [0.27, 0.45, 0.55], [0.16, 0.27, 0.38]
FOAM = [0.86, 0.92, 0.90]
ROCK, SNOW = [0.55, 0.51, 0.46], [0.95, 0.95, 0.97]
LAKE_A = [0.38, 0.56, 0.60]
SAND = [0.84, 0.77, 0.58]  # spec extra_land (hand-drawn islands) in style A
COAST_A = [0.17, 0.19, 0.18]


def bake_a(inp: BakeInput, size: tuple[int, int]) -> np.ndarray:
    L = layers(inp, size)
    k = L.k
    s = lambda px: _scaled(px, k, A_REF_K)  # noqa: E731
    mpp = L.ll.metres_per_px
    zl = np.maximum(L.z, 0.0)
    hs = 0.65 * hillshade(zl, mpp, 315, 40, 3.0, s(1.0)) + 0.35 * hillshade(zl, mpp, 270, 50, 4.0, s(4.0))
    hsn = _norm_shade(hs, L.land)

    ne2 = relief.ne2_colour(L.ll)
    tint = np.stack([ndimage.gaussian_filter(ne2[..., c], s(5.0)) for c in range(3)], axis=-1)
    lum = (0.299 * tint[..., 0] + 0.587 * tint[..., 1] + 0.114 * tint[..., 2])[..., None]
    col = (tint - lum) * 0.85 + 0.60 + 0.12 * (lum - 0.45)
    col = col * np.array([1.02, 0.98, 0.90], dtype=np.float32)
    col = raster.blend(col, ROCK, np.clip((L.z - 900) / 1400, 0, 1) * 0.35)
    col = raster.blend(col, SNOW, np.clip((L.z - 2300) / 500, 0, 1) * 0.6)
    land_rgb = col * np.clip(0.15 + 0.85 * hsn, 0.2, 1.4)[..., None]
    if not inp.land.shoals.is_empty:
        # Hand-drawn islands lie where Natural Earth II has sea colour: paint them as dune sand.
        shoal = raster.rasterize(inp.land.shoals, size, k)
        dune = 1 + 0.06 * raster.fbm(L.land.shape, inp.seed + 13, s(14.0))
        sand = np.asarray(SAND, dtype=np.float32) * dune[..., None]
        land_rgb = land_rgb * (1 - shoal[..., None]) + sand * shoal[..., None]
    d_in = raster.coast_distance(L.land, inside=True)
    land_rgb = land_rgb * (1 - 0.28 * np.exp(-d_in / s(1.2)))[..., None]

    depth = np.clip(-L.z, 0, None)
    t = np.sqrt(np.clip(depth / 4500.0, 0, 1))
    sea = np.where((t < 0.35)[..., None], raster.lerp3(SEA_SHALLOW, SEA_MID, t / 0.35), raster.lerp3(SEA_MID, SEA_DEEP, (t - 0.35) / 0.65))
    sea = sea + (0.025 * raster.fbm(L.land.shape, inp.seed + 11, s(220.0)))[..., None]
    d = raster.coast_distance(L.land + L.lakes)
    d = d / max(k / A_REF_K, 1e-6)
    foam = 0.55 * np.exp(-d / 1.6) + 0.12 * np.exp(-(((d - 6) / 2) ** 2))
    sea = raster.blend(sea, FOAM, foam)

    rgb = sea * (1 - L.land)[..., None] + land_rgb * L.land[..., None]
    rgb = raster.blend(rgb, LAKE_A, L.lakes)
    if inp.rivers:
        rgb = raster.blend(rgb, LAKE_A, raster.draw_lines(_lines(inp.rivers), size, k, max(s(1.6), 0.7)) * L.land * 0.9)
    coast = raster.draw_lines(raster.boundary_lines(inp.land.land), size, k, max(s(1.1), 0.6))
    rgb = raster.blend(rgb, COAST_A, coast * 0.55)
    return np.clip(rgb, 0, 1)


# ---------------------------------------------------------------- style B
B_REF_K = 0.5  # B parameters are tuned at scale 0.5 (2048 px wide, ~2.3 km/px)
PAPER = [0.91, 0.86, 0.73]
SEA_TINT = [0.86, 0.92, 0.95]
WATERLINES = [(4, 0.55), (9, 0.40), (15, 0.28), (23, 0.18), (33, 0.10)]
WATER_INK = [0.30, 0.36, 0.42]
WASH = [0.80, 0.66, 0.46]
# Hachures: slope (m/m) is measured at ~2.3 km/px, flatter than the sketch's 1 km/px, so the threshold and
# gains are lower/higher than the sketch recipe (0.06, x12, x60).
HACH_MIN, HACH_GAIN, HACH_LEN = 0.03, 14.0, 90.0


def _paper(shape, seed: int, s) -> np.ndarray:
    n = raster.fbm(shape, seed + 1, s(160.0))
    rng = np.random.default_rng(seed + 2)
    grain = ndimage.gaussian_filter(rng.standard_normal(shape).astype(np.float32), 0.6)
    grain /= max(float(grain.std()), 1e-6)
    stains = np.clip((raster.fbm(shape, seed + 3, s(90.0), octaves=3) - 1.3) / 1.0, 0, 1)
    tone = 1 + 0.025 * n + 0.018 * grain - 0.08 * stains
    return np.asarray(PAPER, dtype=np.float32) * tone[..., None]


def _hachures(L: Layers, seed: int, s, mpp: float) -> np.ndarray:
    zs = ndimage.gaussian_filter(np.maximum(L.z, 0), s(1.0))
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
        roll = rng.uniform(0, 1, size=len(xs))
        for x0, (jx, jy), r in zip(xs, jit, roll):
            x, y = x0 + jx, y0 + jy
            xi, yi = int(x), int(y)
            if not (0 <= xi < w and 0 <= yi < h) or L.land[yi, xi] < 0.99:
                continue
            mm = float(m[yi, xi])
            if mm <= HACH_MIN or r > (mm - HACH_MIN * 0.6) * HACH_GAIN:
                continue
            ln = s(min(2.5 + mm * HACH_LEN, 7.0))
            ux, uy = gx[yi, xi] / mm, gy[yi, xi] / mm
            dx, dy = ux * ln / 2, uy * ln / 2
            dr.line([((x - dx) * ss, (y - dy) * ss), ((x + dx) * ss, (y + dy) * ss)], fill=255, width=lw)
    a = np.asarray(im, dtype=np.float32) / 255.0
    return a.reshape(h, ss, w, ss).mean(axis=(1, 3)) * L.land


def _graticule(frame: Frame, size, k: float, s, step: int = 5) -> np.ndarray:
    lon0, lat0, lon1, lat1 = frame.lonlat_bbox(0)
    lines = []
    for lon in range(int(np.floor(lon0 / step) * step), int(lon1) + step, step):
        lines.append([(lon, la) for la in np.linspace(max(lat0, -85), min(lat1, 85), 400)])
    for lat in range(int(np.floor(lat0 / step) * step), int(lat1) + step, step):
        lines.append([(lo, lat) for lo in np.linspace(lon0, lon1, 800)])
    dashed = []
    dash, gap = s(7.0) / k, s(5.0) / k  # map units
    for ln in lines:
        # a world map's seam cuts a parallel into two pieces (one per map edge)
        for g in shapely.get_parts(frame.project(shapely.LineString(ln))):
            if g.geom_type != "LineString":
                continue
            L = g.length
            pos = 0.0
            while pos < L:
                seg = shapely.ops.substring(g, pos, min(pos + dash, L))
                if seg.geom_type == "LineString" and len(seg.coords) >= 2:
                    dashed.append(list(seg.coords))
                pos += dash + gap
    return raster.draw_lines(dashed, size, k, s(0.8))


def _frame_lines(size, s) -> np.ndarray:
    w, h = size
    im = Image.new("L", (w, h), 0)
    dr = ImageDraw.Draw(im)
    o, i = int(round(s(3))), int(round(s(9)))
    dr.rectangle([o, o, w - 1 - o, h - 1 - o], outline=255, width=max(1, int(round(s(2.5)))))
    dr.rectangle([i, i, w - 1 - i, h - 1 - i], outline=255, width=1)
    return np.asarray(im, dtype=np.float32) / 255.0


def bake_b(inp: BakeInput, size: tuple[int, int]) -> np.ndarray:
    L = layers(inp, size)
    k = L.k
    s = lambda px: _scaled(px, k, B_REF_K)  # noqa: E731
    mpp = L.ll.metres_per_px
    paper = _paper(L.land.shape, inp.seed, s)
    hsn = _norm_shade(hillshade(np.maximum(L.z, 0), mpp, 315, 45, 3.0, s(1.0)), L.land)
    land_rgb = paper * np.clip(0.88 + 0.12 * hsn, 0.75, 1.05)[..., None]

    # Watercolour wash (neutral; power colours are washed at runtime) with a darker wet edge at the coast.
    d_in = raster.coast_distance(L.land, inside=True) / max(k / B_REF_K, 1e-6)
    wn = 0.75 + 0.25 * raster.fbm(L.land.shape, inp.seed + 7, s(60.0))
    a = (0.10 + 0.20 * np.exp(-d_in / 9.0)) * wn + 0.18 * np.exp(-d_in / 1.5)
    land_rgb = land_rgb * (1 - np.clip(a, 0, 1)[..., None] * (1 - np.asarray(WASH, dtype=np.float32)))

    sea = paper * np.asarray(SEA_TINT, dtype=np.float32)
    # Waterlines: distance to the coast measured on a 2x mask so the thin lines stay smooth.
    w, h = size
    water_all = np.clip(raster.rasterize(inp.land.land, (w * 2, h * 2), k * 2, 1), 0, 1)
    d2 = raster.coast_distance(water_all) / 2.0 / max(k / B_REF_K, 1e-6)
    sigma = 0.65
    wl = np.zeros_like(d2)
    for di, wt in WATERLINES:
        wl += wt * np.exp(-0.5 * ((d2 - di) / sigma) ** 2)
    wl = wl.reshape(h, 2, w, 2).mean(axis=(1, 3))
    sea = raster.blend(sea, WATER_INK, wl * 0.9)

    rgb = sea * (1 - L.land)[..., None] + land_rgb * L.land[..., None]
    rgb = raster.blend(rgb, INK * 0.9, _hachures(L, inp.seed, s, mpp) * 0.6)
    rgb = raster.blend(rgb, INK, _graticule(inp.frame, size, k, s, inp.graticule_deg) * 0.30)
    if inp.rivers:
        rgb = raster.blend(rgb, WATER_INK, raster.draw_lines(_lines(inp.rivers), size, k, s(1.1)) * L.land * 0.8)
    coast = raster.draw_lines(raster.boundary_lines(inp.land.land) + raster.boundary_lines(inp.land.lakes), size, k, s(1.3))
    rgb = raster.blend(rgb, INK, coast * (235 / 255))
    rgb = raster.blend(rgb, INK, _frame_lines(size, s) * 0.85)
    return np.clip(rgb, 0, 1)
