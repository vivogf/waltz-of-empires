"""Tile pyramids: bake each style once at its largest level, downsample, cut 512 px WebP tiles.

Layout: tiles/<style>/<z>/<x>_<y>.webp, z = index into map.json tiles.<style>.levels. Level z is
round(width * scale) x round(height * scale) px; the last column/row of tiles is cropped to the image.
"""
from __future__ import annotations

import io
import math
from pathlib import Path

from PIL import Image

from mapgen import raster, styles

BAKERS = {"A": styles.bake_a, "B": styles.bake_b}


def level_images(style: str, inp, width: int, height: int, scales: list[float], bakers=None) -> list[Image.Image]:
    top = max(scales)
    base = raster.to_image((bakers or BAKERS)[style](inp, raster.level_size(width, height, top)))
    out = []
    for s in scales:
        size = raster.level_size(width, height, s)
        out.append(base if size == base.size else base.resize(size, Image.Resampling.LANCZOS))
    return out


def encode_webp(im: Image.Image, quality: int) -> bytes:
    buf = io.BytesIO()
    im.save(buf, format="WEBP", quality=quality, method=6, exact=False)
    return buf.getvalue()


def cut(im: Image.Image, ts: int, quality: int) -> dict[str, bytes]:
    """'<x>_<y>.webp' -> WebP bytes for one level image."""
    w, h = im.size
    out = {}
    for y in range(math.ceil(h / ts)):
        for x in range(math.ceil(w / ts)):
            box = (x * ts, y * ts, min(w, (x + 1) * ts), min(h, (y + 1) * ts))
            out[f"{x}_{y}.webp"] = encode_webp(im.crop(box), quality)
    return out


def pyramid(style: str, inp, width: int, height: int, cfg: dict, bakers=None) -> dict[str, bytes]:
    """'<style>/<z>/<x>_<y>.webp' -> bytes for one style."""
    ts, q = int(cfg["tileSize"]), int(cfg.get("quality", 80))
    files = {}
    for z, im in enumerate(level_images(style, inp, width, height, list(cfg["scales"]), bakers)):
        for name, data in cut(im, ts, q).items():
            files[f"{style}/{z}/{name}"] = data
    return files


def write(files: dict[str, bytes], tiles_dir: Path, styles_: list[str]) -> None:
    """Replace tiles/<style>/ for each style with exactly `files` (stale tiles are removed)."""
    for st in styles_:
        d = tiles_dir / st
        if d.exists():
            for p in sorted(d.rglob("*.webp")):
                p.unlink()
            for p in sorted((q for q in d.rglob("*") if q.is_dir()), reverse=True):
                if not any(p.iterdir()):
                    p.rmdir()
    for rel in sorted(files):
        p = tiles_dir / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_bytes(files[rel])


def assemble(tiles_dir: Path, style: str, z: int, size: tuple[int, int], ts: int = 512) -> Image.Image:
    """Rebuild a level image from its WebP tiles (previews are made from what ships, to show seams)."""
    im = Image.new("RGB", size)
    for p in sorted((tiles_dir / style / str(z)).glob("*.webp")):
        x, y = (int(v) for v in p.stem.split("_"))
        with Image.open(p) as t:
            im.paste(t.convert("RGB"), (x * ts, y * ts))
    return im


def sizes(files: dict[str, bytes]) -> dict[str, int]:
    tot: dict[str, int] = {}
    for rel, data in files.items():
        st = rel.split("/")[0]
        tot[st] = tot.get(st, 0) + len(data)
    return tot


def write_previews(tiles_dir: Path, out: Path, doc: dict, frame, crops: dict[str, tuple[float, float]]) -> list[Path]:
    """Whole-map A, B and 50 % blend at the smallest level, and 720 px crops at the largest levels."""
    w, h = doc["width"], doc["height"]
    written = []
    lv = {st: doc["tiles"][st]["levels"] for st in ("A", "B")}
    a0 = assemble(tiles_dir, "A", 0, raster.level_size(w, h, lv["A"][0]["scale"]))
    b0 = assemble(tiles_dir, "B", 0, raster.level_size(w, h, lv["B"][0]["scale"]))
    for name, im in (("A_full.png", a0), ("B_full.png", b0), ("blend50.png", Image.blend(a0, b0, 0.5))):
        im.save(out / name)
        written.append(out / name)
    for st in ("A", "B"):
        zt = len(lv[st]) - 1
        s = lv[st][zt]["scale"]
        big = assemble(tiles_dir, st, zt, raster.level_size(w, h, s))
        for cname, (lon, lat) in sorted(crops.items()):
            p = frame.point(lon, lat)
            cx, cy = int(p.x * s), int(p.y * s)
            box = (cx - 360, cy - 360, cx + 360, cy + 360)
            name = f"{st}_crop_{cname}_z{zt}.png"
            big.crop(box).save(out / name)
            written.append(out / name)
    return written

