"""Mapgen house-style paper & relief renderer for Veyrnel (self-contained)."""
from __future__ import annotations

from math import ceil

import numpy as np
from PIL import Image, ImageDraw
from scipy import ndimage
from scipy.interpolate import CubicSpline
from shapely import unary_union

from layout import H, SEED, W

RIDGES = (
    ([(.06,.17),(.14,.22),(.23,.25),(.31,.36),(.39,.33),(.48,.31),(.54,.24),(.62,.18),(.68,.22)], .024, 1.00),
    ([(.29,.36),(.34,.42),(.36,.49),(.41,.55),(.50,.56),(.56,.63),(.58,.70)], .018, .76),
    ([(.05,.45),(.10,.50),(.17,.57),(.20,.64),(.17,.74),(.11,.82)], .026, .75),
    ([(.56,.15),(.62,.11),(.69,.13),(.74,.18),(.78,.22)], .016, .66),
    ([(.56,.51),(.62,.49),(.67,.43),(.72,.40),(.76,.38)], .018, .54),
    ([(.27,.15),(.31,.13),(.36,.15),(.39,.18)], .020, .58),
)
WATERWAYS = (
    [( .39,.35),(.44,.40),(.48,.42),(.53,.46),(.59,.48),(.64,.48),(.69,.53),(.76,.54),(.83,.54)],
    [( .26,.31),(.28,.42),(.26,.48),(.29,.54),(.32,.58),(.33,.63),(.36,.70),(.37,.81)],
    [( .47,.53),(.48,.61),(.46,.67),(.49,.73),(.48,.80),(.47,.89)],
    [( .68,.20),(.73,.25),(.74,.33),(.80,.34),(.84,.37),(.92,.37)],
)

# Exact constants from mapgen/styles.py
INK = np.array([62, 42, 26], dtype=np.float32) / 255.0
A_REF_K = 1.0
B_REF_K = 0.5

SEA_SHALLOW = np.array([0.47, 0.66, 0.66], dtype=np.float32)
SEA_MID = np.array([0.27, 0.45, 0.55], dtype=np.float32)
SEA_DEEP = np.array([0.16, 0.27, 0.38], dtype=np.float32)
FOAM = np.array([0.86, 0.92, 0.90], dtype=np.float32)
ROCK = np.array([0.55, 0.51, 0.46], dtype=np.float32)
SNOW = np.array([0.95, 0.95, 0.97], dtype=np.float32)
LAKE_A = np.array([0.38, 0.56, 0.60], dtype=np.float32)
COAST_A = np.array([0.17, 0.19, 0.18], dtype=np.float32)
LAND_LOW_A = np.array([0.58, 0.64, 0.49], dtype=np.float32)
LAND_HIGH_A = np.array([0.72, 0.67, 0.52], dtype=np.float32)

PAPER = np.array([0.91, 0.86, 0.73], dtype=np.float32)
SEA_TINT = np.array([0.86, 0.92, 0.95], dtype=np.float32)
WATERLINES = [(4, 0.55), (9, 0.40), (15, 0.28), (23, 0.18), (33, 0.10)]
WATER_INK = np.array([0.30, 0.36, 0.42], dtype=np.float32)
WASH = np.array([0.80, 0.66, 0.46], dtype=np.float32)
HACH_MIN, HACH_GAIN, HACH_LEN = 0.03, 14.0, 90.0


def _scaled(px: float, k: float, ref_k: float) -> float:
    return px * k / ref_k


def _polys(geom):
    if geom.is_empty:
        return []
    if geom.geom_type == "Polygon":
        return [geom]
    out = []
    for g in getattr(geom, "geoms", ()):
        out.extend(_polys(g))
    return out


def _boundary_lines(geom):
    out = []
    for p in _polys(geom):
        for r in (p.exterior, *p.interiors):
            out.append(list(r.coords))
    return out


def _rasterize(geom, size: tuple[int, int], k: float, ss: int = 2) -> np.ndarray:
    w, h = size
    im = Image.new("L", (w * ss, h * ss), 0)
    dr = ImageDraw.Draw(im)
    for p in sorted(_polys(geom), key=lambda p: (-p.area, p.bounds)):
        ext = [(x * k * ss, y * k * ss) for x, y in p.exterior.coords]
        dr.polygon(ext, fill=255)
        for hole in p.interiors:
            dr.polygon([(x * k * ss, y * k * ss) for x, y in hole.coords], fill=0)
    a = np.asarray(im, dtype=np.float32) / 255.0
    if ss > 1:
        a = a.reshape(h, ss, w, ss).mean(axis=(1, 3))
    return a


def _draw_lines(lines, size: tuple[int, int], k: float, width_px: float, ss: int = 4) -> np.ndarray:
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


def _lerp3(a: np.ndarray, b: np.ndarray, t: np.ndarray) -> np.ndarray:
    tt = np.asarray(t, dtype=np.float32)[..., None]
    return a * (1.0 - tt) + b * tt


def _blend(base: np.ndarray, colour: np.ndarray, alpha: np.ndarray) -> np.ndarray:
    a = np.clip(alpha, 0.0, 1.0)[..., None]
    return base * (1.0 - a) + colour * a


def _coast_distance(land: np.ndarray, inside: bool = False) -> np.ndarray:
    mask = land >= 0.5
    return ndimage.distance_transform_edt(mask if inside else ~mask).astype(np.float32)


def _hillshade(z: np.ndarray, mpp: float, az: float, alt: float, exag: float, sigma: float) -> np.ndarray:
    zs = ndimage.gaussian_filter(z, sigma) if sigma > 0 else z
    gy, gx = np.gradient(zs * exag, mpp)
    a, e = np.radians(az), np.radians(alt)
    lx, ly, lz = np.cos(e) * np.sin(a), np.cos(e) * np.cos(a), np.sin(e)
    nx, ny = -gx, gy
    return np.clip((nx * lx + ny * ly + lz) / np.sqrt(nx * nx + ny * ny + 1.0), 0.0, 1.0).astype(np.float32)


def _norm_shade(hs: np.ndarray, land: np.ndarray) -> np.ndarray:
    sel = hs[land > 0.5]
    p60 = float(np.percentile(sel, 60)) if sel.size else 1.0
    return hs / max(p60, 1e-3)


def _paper(shape: tuple[int, int], seed: int, s) -> np.ndarray:
    n = _fbm(shape, seed + 1, s(160.0))
    rng = np.random.default_rng(seed + 2)
    grain = ndimage.gaussian_filter(rng.standard_normal(shape).astype(np.float32), 0.6)
    grain /= max(float(grain.std()), 1e-6)
    stains = np.clip((_fbm(shape, seed + 3, s(90.0), octaves=3) - 1.3) / 1.0, 0.0, 1.0)
    tone = 1.0 + 0.025 * n + 0.018 * grain - 0.08 * stains
    return PAPER * tone[..., None]


def _hachures(z: np.ndarray, land: np.ndarray, seed: int, s, mpp: float) -> np.ndarray:
    zs = ndimage.gaussian_filter(np.maximum(z, 0.0), s(1.0))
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
        roll = rng.uniform(0.0, 1.0, size=(len(xs),))
        for x0, (jx, jy), r in zip(xs, jit, roll):
            x, y = x0 + jx, y0 + jy
            xi, yi = int(x), int(y)
            if not (0 <= xi < w and 0 <= yi < h) or land[yi, xi] < 0.99:
                continue
            mm = float(m[yi, xi])
            if mm <= HACH_MIN or r > (mm - HACH_MIN * 0.6) * HACH_GAIN:
                continue
            ln = s(min(2.5 + mm * HACH_LEN, 7.0))
            ux, uy = gx[yi, xi] / mm, gy[yi, xi] / mm
            dx, dy = ux * ln / 2.0, uy * ln / 2.0
            dr.line([((x - dx) * ss, (y - dy) * ss), ((x + dx) * ss, (y + dy) * ss)], fill=255, width=lw)
    a = np.asarray(im, dtype=np.float32) / 255.0
    return a.reshape(h, ss, w, ss).mean(axis=(1, 3)) * land


def _frame_lines(size: tuple[int, int], s) -> np.ndarray:
    w, h = size
    im = Image.new("L", (w, h), 0)
    dr = ImageDraw.Draw(im)
    o, i = int(round(s(3))), int(round(s(9)))
    dr.rectangle([o, o, w - 1 - o, h - 1 - o], outline=255, width=max(1, int(round(s(2.5)))))
    dr.rectangle([i, i, w - 1 - i, h - 1 - i], outline=255, width=1)
    return np.asarray(im, dtype=np.float32) / 255.0


def _dashed_segments(lines, dash_u: float, gap_u: float):
    out = []
    for line in lines:
        pts = np.asarray(line, dtype=np.float64)
        if len(pts) < 2:
            continue
        diffs = np.diff(pts, axis=0)
        lens = np.hypot(diffs[:, 0], diffs[:, 1])
        cum = np.r_[0.0, np.cumsum(lens)]
        total = float(cum[-1])
        pos = 0.0
        while pos < total:
            end = min(pos + dash_u, total)
            if end - pos > 0.5:
                xs = [float(np.interp(pos, cum, pts[:, 0]))]
                ys = [float(np.interp(pos, cum, pts[:, 1]))]
                mid = (cum > pos) & (cum < end)
                xs.extend(pts[mid, 0].tolist())
                ys.extend(pts[mid, 1].tolist())
                xs.append(float(np.interp(end, cum, pts[:, 0])))
                ys.append(float(np.interp(end, cum, pts[:, 1])))
                out.append(list(zip(xs, ys)))
            pos += dash_u + gap_u
    return out


def _conic_graticule_lines():
    """Gently curved conic-style meridians and parallels across the Veyrnel frame."""
    lines = []
    cx = W * 0.5
    top_spread = W * 0.145
    bot_spread = W * 0.168
    for i in range(-3, 4):
        x_top = cx + i * top_spread
        x_bot = cx + i * bot_spread
        ys = np.linspace(0.0, float(H), 40)
        t = ys / float(H)
        xs = x_top + (x_bot - x_top) * t
        lines.append(list(zip(xs.tolist(), ys.tolist())))
    for frac in (0.20, 0.42, 0.64, 0.86):
        y0 = frac * H
        xs = np.linspace(0.0, float(W), 80)
        u = (xs - cx) / (W * 0.5)
        ys = y0 - (1.0 - u * u) * (H * 0.022)
        lines.append(list(zip(xs.tolist(), ys.tolist())))
    return lines


def smooth_points(raw, n):
    points = np.asarray(raw, dtype=np.float64)
    t = np.r_[0.0, np.cumsum(np.linalg.norm(np.diff(points, axis=0), axis=1))]
    return CubicSpline(t, points, axis=0, bc_type="natural")(np.linspace(0.0, t[-1], n))


def sheltered_course(path, terrain, width, height):
    """Let the spline follow nearby low ground before adding small meanders."""
    guides = smooth_points(path, 32)
    d = np.gradient(guides, axis=0)
    along = d / np.linalg.norm(d, axis=1)[:, None]
    cross = np.column_stack((-along[:, 1], along[:, 0]))
    offsets = np.linspace(-0.032, 0.032, 13)
    candidates = guides[:, None, :] + cross[:, None, :] * offsets[None, :, None]
    coord = np.clip(candidates, 0.0, 1.0)
    heights = terrain[(coord[:, :, 1] * (height - 1)).astype(int), (coord[:, :, 0] * (width - 1)).astype(int)]
    motion = 0.11 * ((offsets[:, None] - offsets[None, :]) / 0.020) ** 2
    base = heights * 0.54 + 0.12 * (offsets / 0.032) ** 2
    pick = np.zeros(heights.shape, dtype=np.int8)
    previous = np.full(len(offsets), np.inf)
    previous[len(offsets) // 2] = base[0, len(offsets) // 2]
    for i in range(1, len(candidates)):
        cost = previous[:, None] + motion + 0.46 * np.maximum(heights[i, None, :] - heights[i - 1, :, None], 0.0)
        pick[i] = np.argmin(cost, axis=0)
        previous = base[i] + np.min(cost, axis=0)
    selected = [len(offsets) // 2]
    for i in range(len(candidates) - 1, 0, -1):
        selected.append(pick[i, selected[-1]])
    guides = candidates[np.arange(len(candidates)), selected[::-1]]
    guides = ndimage.gaussian_filter(guides, sigma=(0.92, 0.0), mode="nearest")
    return smooth_points(guides, 440)


def _elevation_and_bathymetry(land: np.ndarray, size: tuple[int, int], k: float):
    """Ridged multifractal elevation (m), bathymetry (m), and routed waterways (map units)."""
    w, h = size
    shape = (h, w)
    d_in = _coast_distance(land, inside=True) / k
    d_out = _coast_distance(land, inside=False) / k

    n_macro = _fbm(shape, SEED + 21, 380.0 * k, octaves=4, gain=0.55)
    n_mid = _fbm(shape, SEED + 22, 135.0 * k, octaves=5, gain=0.52)
    n_fine = _fbm(shape, SEED + 23, 52.0 * k, octaves=4, gain=0.5)
    ridged_a = np.clip(1.0 - np.abs(_fbm(shape, SEED + 31, 145.0 * k, octaves=5, gain=0.54)), 0.0, 1.0) ** 1.8
    ridged_b = np.clip(1.0 - np.abs(_fbm(shape, SEED + 32, 62.0 * k, octaves=4, gain=0.5)), 0.0, 1.0) ** 1.6

    spine = np.zeros(shape, dtype=np.float32)
    for chain, radius_f, strength in RIDGES:
        ridge = smooth_points(chain, ceil(110 * len(chain) / 7))
        im = Image.new("1", size, 0)
        ImageDraw.Draw(im).line([(x * w, y * h) for x, y in ridge], fill=1, width=max(1, int(round(2 * k))))
        dist = ndimage.distance_transform_edt(~np.asarray(im)).astype(np.float32) / k
        rad = radius_f * W * 1.45
        warp = n_mid * 48.0
        band = strength * np.exp(-((dist + warp) / rad) ** 2)
        spine = np.maximum(spine, band)

    coastal_rise = 1.0 - np.exp(-d_in / 52.0)
    lowlands = 85.0 + 190.0 * np.clip(0.45 + 0.5 * n_macro + 0.25 * n_mid, 0.0, 1.4)
    hills = 360.0 * np.clip(0.35 + 0.7 * ridged_b, 0.0, 1.3) * np.clip(d_in / 110.0, 0.0, 1.0)
    peaks = spine * (560.0 + 1950.0 * (0.68 * ridged_a + 0.32 * ridged_b))
    z_land = np.maximum(0.0, (lowlands + hills + peaks) * coastal_rise + 70.0 * n_fine * coastal_rise)

    norm_elev = np.clip(z_land / 2600.0, 0.0, 1.0)
    rivers = []
    for index, vertices in enumerate(WATERWAYS):
        spline = sheltered_course(vertices, norm_elev, w, h)
        t = np.linspace(0.0, 1.0, len(spline))
        departure = 0.004 * np.sin(t * 16 + index) + 0.002 * np.sin(t * 49 + index)
        dy, dx = np.gradient(spline[:, 1]), np.gradient(spline[:, 0])
        ld = np.hypot(dx, dy)
        ld = np.where(ld < 1e-6, 1.0, ld)
        spline = spline + np.column_stack((-dy / ld, dx / ld)) * departure[:, None]
        pts = [(float(x * W), float(y * H)) for x, y in spline]
        rivers.append(pts)
        rim = Image.new("1", size, 0)
        ImageDraw.Draw(rim).line([(x * k, y * k) for x, y in pts], fill=1, width=1)
        rdist = ndimage.distance_transform_edt(~np.asarray(rim)).astype(np.float32) / k
        z_land = np.maximum(0.0, z_land - (90.0 + 140.0 * spine) * np.exp(-(rdist / 28.0) ** 2))

    shelf_w = 50.0 + 22.0 * np.clip(n_macro + 0.3 * n_mid, -0.6, 0.8)
    shelf_depth = -170.0 * np.clip(d_out / np.maximum(shelf_w, 20.0), 0.0, 1.0)
    slope_t = 1.0 - np.exp(-np.maximum(d_out - shelf_w * 0.45, 0.0) / np.maximum(360.0 + 80.0 * n_macro, 120.0))
    abyss = -3700.0 * slope_t
    seabed = 260.0 * n_macro + 120.0 * n_mid + 50.0 * n_fine
    z_sea = np.minimum(-2.0, shelf_depth + abyss + seabed * np.clip(d_out / 90.0, 0.0, 1.0))

    return np.where(land >= 0.5, z_land, z_sea).astype(np.float32), rivers


def paint(cells, graph, width, style, anchors=None):
    height = round(width * H / W)
    size = (width, height)
    k = width / W
    mpp = 1150.0 / k
    land_geom = unary_union([p for key, p in cells.items() if not graph["provinces"][key]["water"]])
    land = _rasterize(land_geom, size, k, ss=2)
    z, rivers = _elevation_and_bathymetry(land, size, k)

    if style == "A":
        s = lambda px: _scaled(px, k, A_REF_K)  # noqa: E731
        zl = np.maximum(z, 0.0)
        hs = 0.65 * _hillshade(zl, mpp, 315, 40, 3.0, s(1.0)) + 0.35 * _hillshade(zl, mpp, 270, 50, 4.0, s(4.0))
        hsn = _norm_shade(hs, land)

        moist = _fbm(land.shape, SEED + 41, s(210.0), octaves=4)
        elev_t = np.clip((zl - 130.0) / 760.0 + 0.14 * moist, 0.0, 1.0)
        col = _lerp3(LAND_LOW_A, LAND_HIGH_A, elev_t)
        col = _blend(col, ROCK, np.clip((z - 900.0) / 1400.0, 0.0, 1.0) * 0.35)
        col = _blend(col, SNOW, np.clip((z - 2300.0) / 500.0, 0.0, 1.0) * 0.60)
        land_rgb = col * np.clip(0.15 + 0.85 * hsn, 0.2, 1.4)[..., None]
        d_in = _coast_distance(land, inside=True)
        land_rgb = land_rgb * (1.0 - 0.28 * np.exp(-d_in / s(1.2)))[..., None]

        depth = np.clip(-z, 0.0, None)
        t = np.sqrt(np.clip(depth / 4500.0, 0.0, 1.0))
        sea = np.where((t < 0.35)[..., None], _lerp3(SEA_SHALLOW, SEA_MID, t / 0.35), _lerp3(SEA_MID, SEA_DEEP, (t - 0.35) / 0.65))
        sea = sea + (0.025 * _fbm(land.shape, SEED + 11, s(220.0)))[..., None]
        d = _coast_distance(land, inside=False) / max(k / A_REF_K, 1e-6)
        foam = 0.55 * np.exp(-d / 1.6) + 0.12 * np.exp(-(((d - 6.0) / 2.0) ** 2))
        sea = _blend(sea, FOAM, foam)

        rgb = sea * (1.0 - land)[..., None] + land_rgb * land[..., None]
        rgb = _blend(rgb, LAKE_A, _draw_lines(rivers, size, k, max(s(1.6), 0.7)) * land * 0.9)
        coast = _draw_lines(_boundary_lines(land_geom), size, k, max(s(1.1), 0.6))
        rgb = _blend(rgb, COAST_A, coast * 0.55)
    else:
        s = lambda px: _scaled(px, k, B_REF_K)  # noqa: E731
        paper = _paper(land.shape, SEED, s)
        hsn = _norm_shade(_hillshade(np.maximum(z, 0.0), mpp, 315, 45, 3.0, s(1.0)), land)
        land_rgb = paper * np.clip(0.88 + 0.12 * hsn, 0.75, 1.05)[..., None]

        d_in = _coast_distance(land, inside=True) / max(k / B_REF_K, 1e-6)
        wn = 0.75 + 0.25 * _fbm(land.shape, SEED + 7, s(60.0))
        a = (0.10 + 0.20 * np.exp(-d_in / 9.0)) * wn + 0.18 * np.exp(-d_in / 1.5)
        land_rgb = land_rgb * (1.0 - np.clip(a, 0.0, 1.0)[..., None] * (1.0 - WASH))

        sea = paper * SEA_TINT
        water_all = np.clip(_rasterize(land_geom, (width * 2, height * 2), k * 2, ss=1), 0.0, 1.0)
        d2 = _coast_distance(water_all, inside=False) / 2.0 / max(k / B_REF_K, 1e-6)
        sigma = 0.65
        wl = np.zeros_like(d2)
        for di, wt in WATERLINES:
            wl += wt * np.exp(-0.5 * ((d2 - di) / sigma) ** 2)
        wl = wl.reshape(height, 2, width, 2).mean(axis=(1, 3))
        sea = _blend(sea, WATER_INK, wl * 0.9)

        rgb = sea * (1.0 - land)[..., None] + land_rgb * land[..., None]
        rgb = _blend(rgb, INK * 0.9, _hachures(z, land, SEED, s, mpp) * 0.6)
        grat = _dashed_segments(_conic_graticule_lines(), s(7.0) / k, s(5.0) / k)
        rgb = _blend(rgb, INK, _draw_lines(grat, size, k, s(0.8)) * 0.30)
        rgb = _blend(rgb, WATER_INK, _draw_lines(rivers, size, k, s(1.1)) * land * 0.8)
        coast = _draw_lines(_boundary_lines(land_geom), size, k, s(1.3))
        rgb = _blend(rgb, INK, coast * (235.0 / 255.0))
        rgb = _blend(rgb, INK, _frame_lines(size, s) * 0.85)

    return Image.fromarray(np.clip(np.rint(rgb * 255.0), 0, 255).astype(np.uint8), "RGB")


def overview(terrain, graph, curves, width=1512):
    img = terrain.resize((width, round(width * H / W)), Image.Resampling.LANCZOS).convert("RGBA")
    ink = Image.new("RGBA", img.size)
    draw = ImageDraw.Draw(ink)
    h = img.height
    for a, b, keys in graph["edges"]:
        if len(keys) != 2:
            continue
        water = sum(graph["provinces"][k]["water"] for k in keys)
        line = [(x * width / W, y * h / H) for x, y in curves[a, b]]
        stroke, thick = ((75, 81, 67, 154), 1) if water == 0 else ((65, 91, 94, 91), 1) if water == 2 else ((79, 83, 63, 157), 1)
        draw.line(line, fill=stroke, width=thick, joint="curve")
    return Image.alpha_composite(img, ink).convert("RGB")
