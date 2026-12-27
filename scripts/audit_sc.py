#!/usr/bin/env python3
"""Offline audit of supply-centre anchors against map geometry and shipped Android tiles.

Usage (run with a Python that has shapely 2.2, Pillow, numpy and WebP support):

    python3 scripts/audit_sc.py ancientmediterranean classical pure \
        --out sc-audit-out --contact-sheet

The tool writes only below --out; it never modifies maps, assets or placements. Geometry is
computed independently from map.json (no import of mapgen or sc_placement). Paths are decoded
with the same even-odd ring rule as scripts/sc_placement.py. Visible political fill follows
MapModel.ownerFillPath: nonempty paintPath, empty paintPath = no fill, missing/null paintPath =
path fallback. Shipped Android A/B tiles bake terrain/coast/lakes, not province borders or
supply-centre marks: tile pixels are real, but RGB is advisory only, never an oracle for land,
water, province containment or fill.
"""
from __future__ import annotations

import argparse
import json
import math
import re
import sys
from dataclasses import dataclass
from pathlib import Path

import shapely
from PIL import Image, ImageDraw, ImageFont
from shapely.geometry import Point, Polygon

ROOT = Path(__file__).resolve().parent.parent
MAPS_DIR = ROOT / "android/shared/src/commonMain/composeResources/files/maps"
MAP_ID = re.compile(r"[A-Za-z0-9][A-Za-z0-9_-]*")
RING_SPLIT = re.compile(r"M[^M]*")
NUMBER = re.compile(r"-?\d+(?:\.\d+)?")
INK = (255, 255, 255)
SHIPPED_COLOUR = (255, 70, 70)      # red cross: shipped/effective SC, crop centre
RAW_COLOUR = (255, 180, 60)        # orange diamond: raw map.json SC
LAND_COLOUR = (90, 255, 110)       # green circle: land-candidate MIC
PROPOSED_COLOUR = (90, 190, 255)   # blue ring: proposed gameplay MIC
BACKGROUND = (30, 34, 40)
CROP = 96
CELL_W, LABEL_H, CELL_H = 152, 36, 132
HEADER_H = 56
COLS = 8

LIMITATIONS = [
    "Supply-centre marks are runtime overlays: A/B tiles bake terrain, coast and lakes, no province borders, markers, labels or political fill.",
    "Visible political fill follows MapModel.ownerFillPath: nonempty paintPath, empty paintPath = no fill, missing/null paintPath = path fallback. Rings use even-odd symmetric_difference with buffered(0) invalid rings as in scripts/sc_placement.py.",
    "Land geometry is the intersection of the map.json province with visible political fill; terrain/coast/lake clipping is not recreated offline. A missing land candidate means empty or unavailable intersection, not proof about terrain.",
    "Effective coordinates are map.json anchors.sc overridden by valid placement.json sc. Raw map.json coordinates are kept separately; legacy raw dots without a placement override are not required to be maximal.",
    "The app hides the empty-centre dot when a unit stands on the centre and draws a smaller centre badge at the token's bottom-left; that badge position is not the placement coordinate.",
    "Tile A pixel colour is an advisory blue-dominance heuristic only, never a province containment, land/water or political-fill oracle. Unavailable tiles yield no colour claim.",
]


def map_dir_for(map_id: str) -> Path:
    """Return only a safe direct child directory of the shipped maps tree."""
    if not MAP_ID.fullmatch(map_id):
        raise ValueError(f"invalid map id: {map_id!r}")
    directory = MAPS_DIR / map_id
    if not directory.is_dir() or directory.resolve().parent != MAPS_DIR.resolve():
        raise ValueError(f"unknown or unsafe map id: {map_id!r}")
    return directory


def parse_path(path: str):
    """Decode one map path like sc_placement.outline: M/l rings, buffer(0), even-odd XOR."""
    shape = None
    for ring in RING_SPLIT.findall(path):
        nums = [float(n) for n in NUMBER.findall(ring)]
        if len(nums) < 6:
            continue
        x, y = nums[0], nums[1]
        pts = [(x, y)]
        for i in range(2, len(nums) - 1, 2):
            x, y = x + nums[i], y + nums[i + 1]
            pts.append((x, y))
        if len(pts) < 3:
            continue
        poly = Polygon(pts).buffer(0)
        shape = poly if shape is None else shape.symmetric_difference(poly)
    return shape


def parts(g) -> list[Polygon]:
    """All nonempty polygon parts, including holes/islands and nested collections."""
    if g is None or g.is_empty:
        return []
    if g.geom_type == "Polygon":
        return [g]
    return [q for p in getattr(g, "geoms", ()) for q in parts(p)]


def polygonal(g):
    ps = parts(g)
    if not ps:
        return Polygon()
    return ps[0] if len(ps) == 1 else shapely.union_all(ps)


def max_circle(g, tolerance: float):
    best = None
    for part in parts(g):
        if part.area <= 0:
            continue
        line = shapely.maximum_inscribed_circle(part, tolerance=tolerance)
        if line is None or line.is_empty:
            continue
        c = line.coords[0]
        r = float(line.length)
        if best is None or r > best[2]:
            best = (float(c[0]), float(c[1]), r)
    return best


def inscribed(g, tolerance: float):
    best = max_circle(g, tolerance)
    if best is None:
        raise ValueError("no inscribed circle")
    return best


def source_island_parts(g, seed_xy, gap: float = 1e-9) -> list[Polygon]:
    """Painted parts containing/nearest [seed_xy]; touching parts belong to one island."""
    groups: list[list[Polygon]] = []
    for p in parts(g):
        group, rest = [p], []
        for grp in groups:
            if any(p.distance(q) <= gap for q in grp):
                group += grp
            else:
                rest.append(grp)
        groups = rest + [group]
    if not groups:
        return []
    seed = Point(float(seed_xy[0]), float(seed_xy[1]))
    group = next((grp for grp in groups if any(p.covers(seed) for p in grp)), None)
    if group is None:
        group = min(groups, key=lambda grp: min(seed.distance(p) for p in grp))
    return group


def source_component(inter, seed_xy, tolerance: float):
    """Selected painted source component and its largest inscribed circle."""
    selected = source_island_parts(inter, seed_xy)
    if not selected:
        return None
    geom = polygonal(shapely.union_all(selected))
    best = max_circle(geom, tolerance)
    return None if best is None else (geom, best)


def relation(g, xy) -> dict:
    x, y = float(xy[0]), float(xy[1])
    out = {
        "point": [round(x, 3), round(y, 3)],
        "available": False,
        "contains": None,
        "covers": None,
        "border_clearance": None,
        "signed_clearance": None,
    }
    if g is None:
        out["note"] = "geometry unavailable; no containment or clearance claim"
        return out
    out["available"] = True
    if g.is_empty:
        out.update(contains=False, covers=False, note="no visible fill geometry")
        return out
    p = Point(x, y)
    distance = float(p.distance(g.boundary))
    signed = distance if g.covers(p) else -distance
    out.update(
        contains=bool(g.contains(p)),
        covers=bool(g.covers(p)),
        border_clearance=distance,
        signed_clearance=signed,
    )
    return out


def rounded_relation(g, xy) -> dict:
    out = relation(g, xy)
    for key in ("border_clearance", "signed_clearance"):
        if out[key] is not None:
            out[key] = round(out[key], 3)
    return out


def measure(g, xy, radius: float, tolerance: float, require_maximal: bool = True) -> dict:
    rel = relation(g, xy)
    out = {
        "point": rel["point"],
        "available": rel["available"],
        "contains": rel["contains"],
        "covers": rel["covers"],
        "border_clearance": None,
        "signed_clearance": None,
        "signed_border_clearance": None,
        "inscribed_radius": round(float(radius), 3),
        "clearance_shortfall": None,
        "clearance_ratio": None,
        "maximal_within_tolerance": False,
        "nonmaximal_diagnostic": False,
        "pass": False,
    }
    if not rel["available"] or rel["signed_clearance"] is None:
        if rel.get("note"):
            out["note"] = rel["note"]
        return out
    contains = rel["contains"]
    signed = float(rel["signed_clearance"])
    shortfall = float(radius) - signed
    maximal = bool(contains and shortfall <= tolerance)
    out.update(
        border_clearance=round(float(rel["border_clearance"]), 3),
        signed_clearance=round(signed, 3),
        signed_border_clearance=round(signed, 3),
        clearance_shortfall=round(shortfall, 3),
        clearance_ratio=round(signed / radius, 4) if radius > 0 else None,
        maximal_within_tolerance=maximal,
        nonmaximal_diagnostic=bool(contains and shortfall > tolerance),
    )
    out["pass"] = bool(contains and (maximal if require_maximal else True))
    return out


def pixel_note(rgb):
    if rgb is None:
        return {"available": False, "note": "tile/pixel unavailable; no colour claim"}
    r, g, b = (float(v) / 255.0 for v in rgb)
    return {
        "available": True,
        "rgb": [int(v) for v in rgb],
        "blue_minus_red": round(b - r, 3),
        "advisory_blue_dominant": bool(b - r > 0.04),
        "note": "advisory RGB heuristic only; not evidence of land, water, province or fill",
    }


@dataclass
class TileStore:
    map_dir: Path
    width: int
    height: int
    doc: dict

    def __post_init__(self):
        self.cache: dict[tuple[str, int, int, int], Image.Image | None] = {}

    def levels(self, style: str):
        cfg = self.doc.get("tiles", {}).get(style)
        if not isinstance(cfg, dict) or not cfg.get("levels"):
            return []
        size = int(cfg.get("tileSize", 512))
        return [(i, float(level.get("scale", 1.0)), size) for i, level in enumerate(cfg["levels"])]

    def level(self, style: str):
        levels = self.levels(style)
        return max(levels, key=lambda c: c[1]) if levels else None

    def level_for(self, style: str, desired: float):
        levels = self.levels(style)
        if not levels:
            return None
        enough = [c for c in levels if c[1] >= desired]
        return min(enough, key=lambda c: c[1]) if enough else max(levels, key=lambda c: c[1])

    def tile(self, style: str, idx: int, col: int, row: int):
        key = (style, idx, col, row)
        if key not in self.cache:
            path = self.map_dir / "tiles" / style / str(idx) / f"{col}_{row}.webp"
            try:
                with Image.open(path) as im:
                    self.cache[key] = im.convert("RGB")
            except (FileNotFoundError, OSError):
                self.cache[key] = None
        return self.cache[key]

    def sample_pixel(self, style: str, x: float, y: float):
        lv = self.level(style)
        if lv is None:
            return None
        idx, scale, ts = lv
        qx, qy = int(math.floor(x * scale)), int(math.floor(y * scale))
        if qx < 0 or qy < 0 or qx >= round(self.width * scale) or qy >= round(self.height * scale):
            return None
        im = self.tile(style, idx, qx // ts, qy // ts)
        if im is None:
            return None
        px, py = qx % ts, qy % ts
        if px >= im.width or py >= im.height:
            return None
        rgb = im.getpixel((px, py))
        return [int(v) for v in rgb] if isinstance(rgb, tuple) else None

    def _region(self, style: str, lv, qx0: int, qy0: int, w: int, h: int) -> Image.Image:
        idx, scale, ts = lv
        out = Image.new("RGB", (w, h), BACKGROUND)
        for col in range(qx0 // ts, (qx0 + w - 1) // ts + 1):
            for row in range(qy0 // ts, (qy0 + h - 1) // ts + 1):
                im = self.tile(style, idx, col, row)
                if im is None:
                    continue
                gx0, gx1 = max(qx0, col * ts), min(qx0 + w, col * ts + im.width)
                gy0, gy1 = max(qy0, row * ts), min(qy0 + h, row * ts + im.height)
                if gx1 <= gx0 or gy1 <= gy0:
                    continue
                box = (gx0 - col * ts, gy0 - row * ts, gx1 - col * ts, gy1 - row * ts)
                out.paste(im.crop(box), (gx0 - qx0, gy0 - qy0))
        return out

    def view(self, style: str, cx: float, cy: float, span: float, size: int = CROP):
        """Return (image, map->pixel, pixels_per_map_unit) for a square map-coordinate span."""
        span = max(float(span), 1e-6)
        lv = self.level_for(style, size / span)
        if lv is None:
            img = Image.new("RGB", (size, size), BACKGROUND)
            return img, lambda x, y: (size / 2 + (float(x) - cx) * size / span,
                                      size / 2 + (float(y) - cy) * size / span), size / span
        idx, scale, ts = lv
        src = max(1, int(round(span * scale)))
        qx0 = int(round(cx * scale - src / 2))
        qy0 = int(round(cy * scale - src / 2))
        img = self._region(style, lv, qx0, qy0, src, src)
        if src != size:
            img = img.resize((size, size), getattr(Image, "Resampling", Image).LANCZOS)
        pixels_per_unit = size * scale / src

        def to_px(x, y):
            return ((float(x) * scale - qx0) * size / src,
                    (float(y) * scale - qy0) * size / src)

        return img, to_px, pixels_per_unit

    def crop(self, style: str, cx: float, cy: float, size: int = CROP) -> Image.Image:
        lv = self.level(style)
        if lv is None:
            return Image.new("RGB", (size, size), BACKGROUND)
        return self.view(style, cx, cy, size / lv[1], size)[0]


def political_fill(province: dict, province_geom):
    """MapModel.ownerFillPath semantics: paintPath present wins; empty means no fill."""
    if "paintPath" in province:
        raw = province.get("paintPath")
        if raw == "":
            return "empty", Polygon()
        if isinstance(raw, str):
            return "paint", parse_path(raw)
    return "fallback", province_geom


def map_report(map_id: str, tolerance: float, mic_tolerance: float, want_sheet: bool, out: Path):
    map_dir = map_dir_for(map_id)
    map_file = map_dir / "map.json"
    if not map_file.is_file():
        raise FileNotFoundError(f"missing map.json for {map_id}")
    doc = json.loads(map_file.read_text())
    placement_file = map_dir / "placement.json"
    placement = json.loads(placement_file.read_text()) if placement_file.is_file() else None
    placement_sc = placement.get("sc", {}) if isinstance(placement, dict) else {}
    if not isinstance(placement_sc, dict):
        placement_sc = {}

    raw_sc = {k: [float(v[0]), float(v[1])] for k, v in doc["anchors"]["sc"].items()}
    effective_sc = {k: list(v) for k, v in raw_sc.items()}
    placement_ids: set[str] = set()
    unknown_placement = []
    for k, v in placement_sc.items():
        if k not in effective_sc:
            unknown_placement.append(k)
        elif isinstance(v, list) and len(v) == 2:
            try:
                effective_sc[k] = [float(v[0]), float(v[1])]
            except (TypeError, ValueError):
                continue
            placement_ids.add(k)

    provinces = {p["id"]: p for p in doc["provinces"]}
    missing_province = [k for k in sorted(effective_sc) if k not in provinces]
    tiles = TileStore(map_dir, int(doc["width"]), int(doc["height"]), doc)

    centres = []
    for cid in sorted(effective_sc):
        if cid not in provinces:
            centres.append({"id": cid, "error": "not a province in map.json"})
            continue
        province = provinces[cid]
        geom = parse_path(province["path"])
        if geom is None or geom.is_empty:
            centres.append({"id": cid, "error": "empty province geometry"})
            continue
        comps = parts(geom)
        bx, by, rmax = inscribed(geom, mic_tolerance)
        best_pt = [round(bx, 1), round(by, 1)]
        raw_pt = raw_sc[cid]
        before_pt = effective_sc[cid]
        legacy = cid not in placement_ids
        m_gameplay = measure(geom, before_pt, rmax, tolerance, require_maximal=not legacy)
        m_best = measure(geom, best_pt, rmax, tolerance, require_maximal=True)

        fill_status, fill_geom = political_fill(province, geom)
        fill_available = fill_geom is not None
        visible_fill = bool(not fill_geom.is_empty) if fill_available else None
        if fill_available:
            inter = geom.intersection(fill_geom)
            if inter.is_empty:
                intersection = {"available": True, "nonempty": False, "area": 0.0, "bounds": None}
            else:
                intersection = {
                    "available": True,
                    "nonempty": True,
                    "area": round(float(inter.area), 3),
                    "bounds": [round(float(v), 3) for v in inter.bounds],
                }
            land = max_circle(polygonal(inter), mic_tolerance)
        else:
            intersection = {"available": False, "nonempty": None, "area": None, "bounds": None}
            land = None
        land_candidate = None
        if land is not None:
            land_candidate = {
                "point": [round(land[0], 3), round(land[1], 3)],
                "radius": round(land[2], 3),
            }
        paint = {
            "status": fill_status,
            "fill_available": fill_available,
            "visible": visible_fill,
            "effective": rounded_relation(fill_geom, before_pt),
            "raw": rounded_relation(fill_geom, raw_pt),
            "intersection": intersection,
            "land_candidate": land_candidate,
        }

        m_before = m_gameplay
        before_metric = "gameplay"
        source = None
        if not legacy and fill_status == "paint" and fill_available and not inter.is_empty:
            source = source_component(inter, raw_pt, mic_tolerance)
            if source is not None:
                source_geom, (sx, sy, srad) = source
                m_source = measure(source_geom, before_pt, srad, tolerance, require_maximal=True)
                source = {
                    "selection": "raw_map_json_anchor",
                    "point": [round(sx, 3), round(sy, 3)],
                    "radius": round(srad, 3),
                    "effective_in_source": rounded_relation(source_geom, before_pt),
                }
                source_dist = math.hypot(sx - before_pt[0], sy - before_pt[1])
                gameplay_dist = math.hypot(bx - before_pt[0], by - before_pt[1])
                in_source = source_geom.covers(Point(float(before_pt[0]), float(before_pt[1])))
                if not in_source or (m_source["pass"] and source_dist < gameplay_dist):
                    m_before = m_source
                    before_metric = "source_component"

        centres.append({
            "id": cid,
            "name": province.get("name"),
            "kind": province.get("kind"),
            "legacy_dot": legacy,
            "region_count": len(comps),
            "multi_region": len(comps) > 1,
            "largest_inscribed_radius": round(rmax, 3),
            "inscribed_centre_unrounded": [round(bx, 4), round(by, 4)],
            "raw_map_json_point": [round(raw_pt[0], 3), round(raw_pt[1], 3)],
            "raw_gameplay": rounded_relation(geom, raw_pt),
            "before_point": [round(before_pt[0], 3), round(before_pt[1], 3)],
            "before_source": "map.json" if legacy else "placement.json",
            "before_metric": before_metric,
            "before": m_before,
            "gameplay_before": m_gameplay,
            "source_component": source,
            "proposed_best_point": best_pt,
            "proposed": m_best,
            "move_before_to_best": round(math.hypot(best_pt[0] - before_pt[0], best_pt[1] - before_pt[1]), 3),
            "move_raw_to_best": round(math.hypot(best_pt[0] - raw_pt[0], best_pt[1] - raw_pt[1]), 3),
            "before_pixel_A": pixel_note(tiles.sample_pixel("A", *before_pt)),
            "proposed_pixel_A": pixel_note(tiles.sample_pixel("A", *best_pt)),
            "paint_status": fill_status,
            "paint": paint,
        })

    valid = [c for c in centres if "before" in c]
    misses = [c for c in valid if not c["before"]["pass"]]
    nonmaximal = [c for c in valid if c["before"]["nonmaximal_diagnostic"]]
    proposed_misses = [c for c in valid if not c["proposed"]["pass"]]
    worst_before = max(valid, key=lambda c: c["before"]["clearance_shortfall"], default=None)
    worst_prop = max(valid, key=lambda c: c["proposed"]["clearance_shortfall"], default=None)
    max_move = max(valid, key=lambda c: c["move_before_to_best"], default=None)
    blue_ids = [c["id"] for c in valid if c["before_pixel_A"].get("advisory_blue_dominant")]
    paint_counts = {s: sum(1 for c in valid if c["paint_status"] == s) for s in ("paint", "empty", "fallback")}
    land_count = sum(1 for c in valid if c["paint"]["land_candidate"] is not None)

    report = {
        "map_id": map_id,
        "map_dir": map_dir.relative_to(ROOT).as_posix(),
        "width": doc["width"],
        "height": doc["height"],
        "placement_file": bool(placement is not None),
        "placement_version": placement.get("version") if isinstance(placement, dict) else None,
        "placement_rule": placement.get("rule") if isinstance(placement, dict) else None,
        "unknown_placement_ids": unknown_placement,
        "missing_province_ids": missing_province,
        "tolerance_map_units": tolerance,
        "mic_geometry_tolerance": mic_tolerance,
        "pass_policy": (
            "Dots supplied by placement.json must be contained and within tolerance of the largest "
            "inscribed circle of their reference geometry: the province path, or the selected explicit "
            "paint component (path intersected with paintPath, touching painted pieces as one island, "
            "chosen by the raw map.json anchor) when the dot sits at that source component's centre. "
            "Legacy raw map.json dots without a placement override must only be contained; non-maximal "
            "clearance is diagnostic only."
        ),
        "source_component_policy": (
            "An explicit-paint placement dot is measured against its source painted island, not the "
            "gameplay province maximum. Existing gameplay-centre placement dots keep the province-path "
            "metric. Selection uses the raw map.json anchor; no separate seed is loaded here."
        ),
        "paint_policy": (
            "Visible political fill follows MapModel.ownerFillPath: nonempty paintPath, empty paintPath = "
            "no fill, missing/null paintPath = path fallback. Rings use even-odd symmetric_difference "
            "with buffered(0) invalid rings as in scripts/sc_placement.py."
        ),
        "counts": {
            "centres": len(centres),
            "audited": len(valid),
            "before_pass": len(valid) - len(misses),
            "before_miss": len(misses),
            "before_nonmaximal_diagnostic": len(nonmaximal),
            "proposed_pass": len(valid) - len(proposed_misses),
            "proposed_miss": len(proposed_misses),
            "multi_region_centres": sum(1 for c in valid if c["multi_region"]),
            "total_regions": sum(c["region_count"] for c in valid),
            "advisory_blue_dominant": len(blue_ids),
            "land_candidate_available": land_count,
        },
        "paint_status_counts": paint_counts,
        "miss_ids": [c["id"] for c in misses],
        "nonmaximal_diagnostic_ids": [c["id"] for c in nonmaximal],
        "worst_before": {
            "id": worst_before["id"],
            "metric": worst_before["before_metric"],
            "clearance_shortfall": worst_before["before"]["clearance_shortfall"],
            "border_clearance": worst_before["before"]["border_clearance"],
            "signed_clearance": worst_before["before"]["signed_clearance"],
            "inscribed_radius": (
                worst_before["source_component"]["radius"]
                if worst_before["before_metric"] == "source_component" and worst_before["source_component"]
                else worst_before["largest_inscribed_radius"]
            ),
            "contains": worst_before["before"]["contains"],
            "pass": worst_before["before"]["pass"],
            "nonmaximal_diagnostic": worst_before["before"]["nonmaximal_diagnostic"],
        } if worst_before else None,
        "worst_proposed": {
            "id": worst_prop["id"],
            "clearance_shortfall": worst_prop["proposed"]["clearance_shortfall"],
            "pass": worst_prop["proposed"]["pass"],
        } if worst_prop else None,
        "largest_move_before_to_best": {
            "id": max_move["id"],
            "distance": max_move["move_before_to_best"],
        } if max_move else None,
        "advisory_blue_dominant_ids": blue_ids,
        "drawing_findings": {
            "tiles_bake_sc": False,
            "sc_overlay": "decoded anchors.sc (valid placement.json overrides map.json); runtime dot or occupied badge",
            "fill_overlay": "MapModel.ownerFillPath: nonempty paintPath, empty = no fill, missing/null = path fallback",
            "occupied_badge": "dot hidden; smaller badge centred at token + (-0.43 tokenSize, +0.37 tokenSize), drawn above the token",
        },
        "limitations": LIMITATIONS,
        "centres": centres,
    }

    if want_sheet and valid:
        sheet_path = out / f"{map_id}-contact.png"
        make_contact_sheet(report, tiles, sheet_path)
        report["contact_sheet"] = sheet_path.name
        report["contact_sheet_note"] = (
            "ANNOTATED tile-A crops centred on shipped/effective SC (red +); orange diamond = raw "
            "map.json SC, green circle = full land-candidate MIC, blue ring = proposed gameplay MIC; "
            "scaled crops fit large shifts; not shipped assets"
        )
    return report


def pixel_coords(to_px, pt):
    x, y = to_px(float(pt[0]), float(pt[1]))
    return int(round(x)), int(round(y))


def make_contact_sheet(report: dict, tiles: TileStore, path: Path):
    centres = [c for c in report["centres"] if "before" in c]
    n = len(centres)
    cols = max(1, min(COLS, int(math.ceil(math.sqrt(n * 1.6)))))
    rows = int(math.ceil(n / cols)) if n else 0
    sheet = Image.new("RGB", (max(cols * CELL_W, 760), HEADER_H + rows * CELL_H), (24, 27, 32))
    draw = ImageDraw.Draw(sheet)
    font = ImageFont.load_default()
    draw.text((6, 4), f"{report['map_id']}  CONTACT SHEET (tile A, annotated)", fill=INK, font=font)
    draw.text((6, 17), "red + shipped/effective SC (crop centre) | orange diamond raw map.json SC", fill=INK, font=font)
    draw.text((6, 30), "green O land candidate MIC (full circle + centre) | blue o proposed gameplay MIC", fill=INK, font=font)
    draw.text((6, 43), "legacy dots: non-maximal diagnostic only | labels ok / MISS / legacy | tile pixels advisory only", fill=INK, font=font)
    lv = tiles.level("A")
    highest_scale = lv[1] if lv else 1.0
    native_span = CROP / highest_scale

    for i, c in enumerate(centres):
        col, row = i % cols, i // cols
        x0, y0 = col * CELL_W, HEADER_H + row * CELL_H
        cx, cy = c["before_point"]
        half = max(
            max(abs(float(px) - cx), abs(float(py) - cy))
            for px, py in (c["raw_map_json_point"], c["proposed_best_point"])
        )
        lc = c["paint"].get("land_candidate")
        if lc:
            lx, ly = lc["point"]
            lr = float(lc["radius"])
            half = max(half, abs(lx - cx) + lr, abs(ly - cy) + lr)
        margin = max(native_span * 0.05, half * 0.20)
        span = max(native_span, 2 * (half + margin) if half > 0 else 0.0)
        crop, to_px, pixels_per_unit = tiles.view("A", cx, cy, span, CROP)
        markers = ImageDraw.Draw(crop)

        if lc:
            lx, ly = lc["point"]
            px, py = pixel_coords(to_px, lc["point"])
            rr = max(2, int(round(float(lc["radius"]) * pixels_per_unit)))
            markers.ellipse((px - rr, py - rr, px + rr, py + rr), outline=LAND_COLOUR)
            markers.ellipse((px - 1, py - 1, px + 1, py + 1), fill=LAND_COLOUR)
        px, py = pixel_coords(to_px, c["proposed_best_point"])
        markers.ellipse((px - 3, py - 3, px + 3, py + 3), outline=PROPOSED_COLOUR)
        px, py = pixel_coords(to_px, c["raw_map_json_point"])
        r = 5
        markers.line([(px, py - r), (px + r, py), (px, py + r), (px - r, py), (px, py - r)], fill=RAW_COLOUR)
        px, py = pixel_coords(to_px, (cx, cy))
        r = 5
        markers.line((px - r, py, px + r, py), fill=SHIPPED_COLOUR)
        markers.line((px, py - r, px, py + r), fill=SHIPPED_COLOUR)

        crop_x, crop_y = x0 + (CELL_W - CROP) // 2, y0 + LABEL_H
        sheet.paste(crop, (crop_x, crop_y))
        if not c["before"]["pass"]:
            mark = "MISS"
        elif c.get("legacy_dot"):
            mark = "legacy"
        else:
            mark = "ok"
        sh = c["before"]["clearance_shortfall"]
        sh_txt = f"{sh:+.1f}" if sh is not None else "n/a"
        draw.text((x0 + 3, y0 + 3), f"{c['id']} {mark}"[:25], fill=INK, font=font)
        draw.text(
            (x0 + 3, y0 + 17),
            f"paint:{c['paint_status']} land:{'yes' if lc else 'no'} sh:{sh_txt}"[:25],
            fill=INK,
            font=font,
        )
        draw.rectangle((x0, y0, x0 + CELL_W - 1, y0 + CELL_H - 1), outline=(70, 76, 84))
    sheet.save(path)


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("maps", nargs="+", metavar="MAP_ID", help="Android map directory id(s), e.g. ancientmediterranean classical pure")
    ap.add_argument("--out", required=True, type=Path, help="output directory (never the asset tree)")
    ap.add_argument("--contact-sheet", action="store_true", help="write compact annotated tile-A crop PNG per map")
    ap.add_argument("--tolerance", type=float, default=0.5, help="pass tolerance in map units (default 0.5)")
    ap.add_argument("--mic-tolerance", type=float, default=0.05, help="Shapely maximum_inscribed_circle tolerance (default 0.05)")
    args = ap.parse_args(argv)

    try:
        for map_id in args.maps:
            map_dir_for(map_id)
    except ValueError as exc:
        print(str(exc), file=sys.stderr)
        return 2

    out = args.out.resolve()
    try:
        out.relative_to(MAPS_DIR.resolve())
        print("refusing to write inside the shipped maps asset tree", file=sys.stderr)
        return 2
    except ValueError:
        pass
    out.mkdir(parents=True, exist_ok=True)

    summary = {"maps": [], "tolerance": args.tolerance, "mic_tolerance": args.mic_tolerance}
    for map_id in args.maps:
        try:
            rep = map_report(map_id, args.tolerance, args.mic_tolerance, args.contact_sheet, out)
        except (ValueError, FileNotFoundError) as exc:
            print(f"{map_id}: {exc}", file=sys.stderr)
            return 2
        path = out / f"{map_id}.json"
        path.write_text(json.dumps(rep, ensure_ascii=False, indent=2) + "\n")
        summary["maps"].append({
            "map_id": map_id,
            "json": path.name,
            "contact_sheet": rep.get("contact_sheet"),
            "counts": rep["counts"],
            "miss_ids": rep["miss_ids"],
            "nonmaximal_diagnostic_ids": rep["nonmaximal_diagnostic_ids"],
            "worst_before": rep["worst_before"],
            "largest_move_before_to_best": rep["largest_move_before_to_best"],
        })
        print(
            f"{map_id}: {rep['counts']['before_pass']}/{rep['counts']['audited']} pass, "
            f"{rep['counts']['before_miss']} miss, "
            f"{rep['counts']['before_nonmaximal_diagnostic']} nonmaximal diagnostic, "
            f"{rep['counts']['total_regions']} regions -> {path.name}"
        )
    (out / "summary.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
