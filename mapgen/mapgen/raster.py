"""Raster helpers shared by the tile styles: polygon/line rasterisation, seeded noise, colour ramps.

Images are float32 arrays in [0, 1], shape (rows, cols[, 3]); map units are scaled by `k` pixels per unit.
"""
from __future__ import annotations

import numpy as np
from PIL import Image, ImageDraw
from scipy import ndimage

from mapgen.geometry import polys


def level_size(width: int, height: int, scale: float) -> tuple[int, int]:
    """Pixel size (w, h) of the pyramid level with the given scale."""
    return int(round(width * scale)), int(round(height * scale))


def _rings_px(poly, k: float):
    ext = [(x * k, y * k) for x, y in poly.exterior.coords]
    holes = [[(x * k, y * k) for x, y in r.coords] for r in poly.interiors]
    return ext, holes


def rasterize(geom, size: tuple[int, int], k: float, ss: int = 2) -> np.ndarray:
    """Anti-aliased coverage mask of a (multi)polygon: `ss`×`ss` supersampling, box-filtered down.

    Polygons are drawn largest first, each with its holes, so an island inside a lake inside a larger
    polygon survives (nesting always goes from larger to smaller areas)."""
    w, h = size
    im = Image.new("L", (w * ss, h * ss), 0)
    dr = ImageDraw.Draw(im)
    for p in sorted(polys(geom), key=lambda p: (-p.area, p.bounds)):
        ext, holes = _rings_px(p, k * ss)
        dr.polygon(ext, fill=255)
        for hole in holes:
            dr.polygon(hole, fill=0)
    a = np.asarray(im, dtype=np.float32) / 255.0
    if ss > 1:
        a = a.reshape(h, ss, w, ss).mean(axis=(1, 3))
    return a


def draw_lines(lines: list[list[tuple[float, float]]], size: tuple[int, int], k: float, width_px: float, ss: int = 4) -> np.ndarray:
    """Anti-aliased coverage of polylines (map units) drawn `width_px` wide at the output resolution."""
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


def boundary_lines(geom) -> list[list[tuple[float, float]]]:
    out = []
    for p in polys(geom):
        for r in (p.exterior, *p.interiors):
            out.append(list(r.coords))
    return out


def fbm(shape: tuple[int, int], seed: int, cell: float, octaves: int = 5, gain: float = 0.5) -> np.ndarray:
    """Seeded fractal value noise with zero mean and unit-ish amplitude; `cell` = largest feature in px."""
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


def lerp3(a, b, t):
    t = np.asarray(t, dtype=np.float32)[..., None]
    return np.asarray(a, dtype=np.float32) * (1 - t) + np.asarray(b, dtype=np.float32) * t


def blend(base: np.ndarray, colour, alpha: np.ndarray) -> np.ndarray:
    """Alpha-composite a flat colour over `base` with per-pixel alpha."""
    a = np.clip(alpha, 0, 1)[..., None]
    return base * (1 - a) + np.asarray(colour, dtype=np.float32) * a


def coast_distance(land: np.ndarray, inside: bool = False) -> np.ndarray:
    """Pixel distance to the coast: from sea pixels to land (default) or from land pixels to sea."""
    mask = land >= 0.5
    return ndimage.distance_transform_edt(mask if inside else ~mask).astype(np.float32)


def to_image(rgb: np.ndarray) -> Image.Image:
    return Image.fromarray(np.clip(np.rint(rgb * 255.0), 0, 255).astype(np.uint8), "RGB")
