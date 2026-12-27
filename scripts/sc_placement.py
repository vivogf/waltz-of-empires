#!/usr/bin/env python3
"""Supply-centre dot places of one map by the centre rule, written to its placement.json.

By default pick the centre of the largest circle inside the visible province.
The dot, the occupying unit and the endpoints of moves share this anchor.
An occupant carries the centre badge. Fleets keep their named coast positions.

The visible province is the intersection of the game outline with its paint, if specified.
For island groups with an enlarged tap target, follow the island nearest the source anchor.
Gorée's old city point is just outside its painted coast. Use the nearest connected land.
Three close pairs use local clearance-tested centre adjustments to keep their tokens apart.
Windward marks the next island south in the same province to leave room for nearby Antigua.

Needs shapely (the mapgen venv has it):
    mapgen/.venv/bin/python3 -I scripts/sc_placement.py --all
Keeps the "names" of an existing placement.json and rewrites "sc".
"""
import json
import re
import sys
from pathlib import Path

import shapely
from shapely.geometry import Point, Polygon

MAPS = Path(__file__).resolve().parent.parent / "android/shared/src/commonMain/composeResources/files/maps"
RULE = (
    "One position on visible land for the dot, occupant and moves. Fleets retain distinct coast nodes. "
    "Use the largest inscribed circle, with local adjustments for close neighbours and island groups. "
    "Made by scripts/sc_placement.py."
)
# These outlines include water so that small islands stay selectable.
ISLANDS = {
    "ancientmediterranean": {"bal"},
    "atlanticcolonies": {"ais", "bah", "ber", "cis", "cve", "fis", "gor", "jam", "lis", "mad", "wis"},
    "wwii": {"cis"},
}


# Select the next painted Windward island southwards. Antigua keeps its own anchor.
ISLAND_SEEDS = {("atlanticcolonies", "wis"): [1674.3, 1465.8]}


# Reviewed on a 0.5 map-pixel grid in the original visible component. The clearance
# floors keep each exception local. All other provinces keep the inradius rule.
SEPARATED_CENTRES = {
    "atlanticcolonies": {
        "gib": ([3152.4, 880.0], 9.0),
        "sen": ([2860.7, 1470.5], 22.0),
        "val": ([3191.0, 812.4], 8.5),
    },
    "civilwar": {
        "nje": ([3105.9, 1603.3], 7.4),
        "nyc": ([3072.4, 1535.1], 10.9),
    },
}


def outline(path):
    """The province shape of a map.json path (absolute M, relative l, z); rings combine even-odd."""
    shape = None
    for ring in re.findall(r"M[^M]*", path):
        nums = [float(n) for n in re.findall(r"-?\d+(?:\.\d+)?", ring)]
        x, y = nums[0], nums[1]
        pts = [(x, y)]
        for i in range(2, len(nums), 2):
            x, y = x + nums[i], y + nums[i + 1]
            pts.append((x, y))
        if len(pts) < 3:
            continue
        poly = Polygon(pts).buffer(0)
        shape = poly if shape is None else shape.symmetric_difference(poly)
    return shape


def parts(shape):
    """All nonempty polygon parts of [shape], including multipolygons and collections."""
    if shape is None or shape.is_empty:
        return []
    if shape.geom_type == "Polygon":
        return [shape]
    return [p for g in getattr(shape, "geoms", ()) for p in parts(g)]


def place(shape):
    """Centre of the largest circle inside [shape], over all its parts."""
    best = max((shapely.maximum_inscribed_circle(p, 0.05) for p in parts(shape) if p.area > 0),
               key=lambda line: line.length)
    x, y = best.coords[0]
    return [round(x, 1), round(y, 1)]


def painted(province, shape):
    """Visible painted fill of [province] intersected with its unchanged path."""
    raw = province.get("paintPath")
    if raw is None:
        return shape
    if raw == "":
        return Polygon()
    return shape.intersection(outline(raw))


def island(shape, seed):
    """Parts of [shape] on the island containing or nearest [seed]; touching parts stay together."""
    groups = []
    for p in parts(shape):
        group, rest = [p], []
        for g in groups:
            if any(p.distance(q) <= 1e-9 for q in g):
                group += g
            else:
                rest.append(g)
        groups = rest + [group]
    point = Point(seed[0], seed[1])
    group = next((g for g in groups if any(p.covers(point) for p in g)), None)
    if group is None:
        group = min(groups, key=lambda g: min(point.distance(p) for p in g))
    return shapely.union_all(group)


def main(map_id):
    doc = json.loads((MAPS / map_id / "map.json").read_text())
    provinces = {p["id"]: p for p in doc["provinces"]}
    out_file = MAPS / map_id / "placement.json"
    old = json.loads(out_file.read_text()) if out_file.exists() else {}
    names = old.get("names", {})
    sc = {}
    for k, raw in sorted(doc["anchors"]["sc"].items()):
        province = provinces[k]
        shape = outline(province["path"])
        if not parts(shape):
            raise ValueError(f"{map_id}/{k}: missing province area")
        fill = painted(province, shape)
        if not parts(fill):
            raise ValueError(f"{map_id}/{k}: missing painted area")
        if k in ISLANDS.get(map_id, set()):
            seed = ISLAND_SEEDS.get((map_id, k), raw)
            if seed != raw and not fill.covers(Point(*seed)):
                raise ValueError(f"{map_id}/{k}: chosen island seed outside painted land")
            fill = island(fill, seed)
        point = place(fill)
        adjustment = SEPARATED_CENTRES.get(map_id, {}).get(k)
        if adjustment is not None:
            component = island(fill, point)
            point, clearance = adjustment
            adjusted = Point(*point)
            if not component.contains(adjusted) or component.boundary.distance(adjusted) < clearance - 1e-6:
                raise ValueError(f"{map_id}/{k}: adjusted centre lacks clearance on its source land")
        if not fill.contains(Point(*point)):
            raise ValueError(f"{map_id}/{k}: rounded centre outside visible land")
        sc[k] = point
    # The layout of classical/placement.json: one dot per line.
    lines = ["{", ' "version": 1,', f' "rule": {json.dumps(RULE)},', ' "sc": {']
    lines += [f'  "{k}": [{v[0]}, {v[1]}]' + ("," if i < len(sc) - 1 else "") for i, (k, v) in enumerate(sc.items())]
    lines.append(" }," if names else " }")
    if names:
        lines.append(' "names": {')
        lines += [f'  {json.dumps(k)}: {json.dumps(v, ensure_ascii=False)}' + ("," if i < len(names) - 1 else "") for i, (k, v) in enumerate(sorted(names.items()))]
        lines.append(" }")
    lines.append("}")
    text = "\n".join(lines) + "\n"
    json.loads(text)  # the hand layout must stay valid JSON
    out_file.write_text(text)
    old_sc = old.get("sc", {}) if isinstance(old, dict) else {}
    changed = sum(1 for k, v in sc.items() if old_sc.get(k) != v)
    print(f"{map_id}: {len(sc)} dots, {changed} changed -> {out_file}")


if __name__ == "__main__":
    maps = sys.argv[1:]
    if maps == ["--all"]:
        maps = sorted(p.parent.name for p in MAPS.glob("*/map.json"))
    for arg in maps:
        main(arg)
