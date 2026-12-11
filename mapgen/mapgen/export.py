"""map.json v1: integer M/l/z province paths, anchors, tiles, powers, attribution."""
from __future__ import annotations

import json
import math
import re

import shapely
from shapely.geometry import MultiPolygon, Polygon

from mapgen.geometry import polys

_TOKEN = re.compile(r"[Mlz]|-?\d+")


def _ring_ints(coords) -> list[tuple[int, int]]:
    pts = []
    for x, y in coords[:-1]:
        ix, iy = int(round(x)), int(round(y))
        if abs(ix - x) > 1e-6 or abs(iy - y) > 1e-6:
            raise ValueError(f"non-integer vertex {x},{y}")
        if not pts or pts[-1] != (ix, iy):
            pts.append((ix, iy))
    if len(pts) > 1 and pts[0] == pts[-1]:
        pts.pop()
    return pts


def encode(g) -> str:
    out = []
    for poly in polys(g):
        for ring in (poly.exterior, *poly.interiors):
            pts = _ring_ints(list(ring.coords))
            if len(pts) < 3:
                continue
            s = [f"M{pts[0][0]} {pts[0][1]}"]
            for (x0, y0), (x1, y1) in zip(pts, pts[1:]):
                s.append(f"l{x1 - x0} {y1 - y0}")
            out.append("".join(s) + "z")
    return "".join(out)


def decode_rings(path: str) -> list[list[tuple[int, int]]]:
    toks = _TOKEN.findall(path)
    rings, cur, i = [], None, 0
    while i < len(toks):
        t = toks[i]
        if t == "M":
            cur = [(int(toks[i + 1]), int(toks[i + 2]))]
            i += 3
        elif t == "l":
            x, y = cur[-1]
            cur.append((x + int(toks[i + 1]), y + int(toks[i + 2])))
            i += 3
        elif t == "z":
            rings.append(cur)
            cur = None
            i += 1
        else:
            raise ValueError(f"bad token {t!r}")
    return rings


def decode(path: str):
    """Path -> (Multi)Polygon; rings with positive signed area are shells, the others holes."""
    shells, holes = [], []
    for r in decode_rings(path):
        ring = shapely.LinearRing(r)
        (shells if Polygon(ring).area > 0 and ring.is_ccw else holes).append(r)
    polys_ = []
    hole_polys = [Polygon(h) for h in holes]
    for s in shells:
        sp = Polygon(s)
        inner = [h for h, hp in zip(holes, hole_polys) if sp.contains(hp.representative_point())]
        polys_.append(Polygon(s, inner))
    return polys_[0] if len(polys_) == 1 else MultiPolygon(polys_)


def vertex_count(path: str) -> int:
    return path.count("M") + path.count("l")


def tile_levels(width: int, height: int, cfg: dict) -> dict:
    out = {}
    for style in sorted(cfg):
        ts = int(cfg[style]["tileSize"])
        levels = []
        for s in cfg[style]["scales"]:
            levels.append({"scale": s, "cols": math.ceil(width * s / ts), "rows": math.ceil(height * s / ts)})
        out[style] = {"tileSize": ts, "levels": levels}
    return out


def build_map_json(*, spec, frame, graph, geoms, anchors, min_shared, paint_geoms=None) -> dict:
    provinces = []
    for p in graph.provinces:
        provinces.append({
            "id": p,
            "kind": graph.kind(p),
            "name": graph.nodes[p]["name"],
            "path": encode(geoms[p]),
            "label": anchors["labels"][p],
        })
        if paint_geoms is not None and p in paint_geoms:
            provinces[-1]["paintPath"] = encode(paint_geoms[p])
    decor = []
    for d, kind in (("_imp", "impassable"), ("_lake", "lake")):
        if d in geoms and not geoms[d].is_empty:
            decor.append({"id": d, "kind": kind, "path": encode(geoms[d])})
    powers = {}
    for n in graph.nations:
        cfg = spec.powers[n]
        powers[n] = {"color": cfg["color"], "pattern": cfg["pattern"], "home": sorted(cfg.get("home", []))}
    return {
        "version": 1,
        "variant": spec.variant,
        "width": frame.width,
        "height": frame.height,
        "projection": spec.crs,
        "provinces": provinces,
        "decor": decor,
        "anchors": {"unit": anchors["unit"], "sc": anchors["sc"], "dislodged": anchors["dislodged"]},
        "tiles": tile_levels(frame.width, frame.height, spec.tiles),
        "powers": powers,
        "attribution": spec.attribution,
        "verify": {"minSharedBorder": min_shared},
    }


def dumps(doc: dict) -> str:
    return json.dumps(doc, ensure_ascii=False, separators=(",", ":")) + "\n"
