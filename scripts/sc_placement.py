#!/usr/bin/env python3
"""Supply-centre dot places of one map by the centre rule, written to its placement.json.

Rule (owner decision 2026-12-14, replaces sc_hybrid of 2026-12-13): every dot stands at the centre
of the largest circle that fits in its province (the part with the largest such circle when the
province has islands), as far from the border as the shape allows. The dot never moves when a
unit enters: a unit on a centre carries the centre's badge instead.

Needs shapely (the mapgen venv has it):
    mapgen/.venv/bin/python3 -I scripts/sc_placement.py classical ancientmediterranean
Keeps the "names" of an existing placement.json and rewrites "sc".
"""
import json
import re
import sys
from pathlib import Path

import shapely
from shapely.geometry import Polygon

MAPS = Path(__file__).resolve().parent.parent / "android/shared/src/commonMain/composeResources/files/maps"
RULE = (
    "centre: the supply-centre dot stands at the centre of the largest circle that fits in its province "
    "(the part with the largest such circle). It never moves when a unit enters. Unit anchors are unchanged. "
    "Made by scripts/sc_placement.py."
)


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


def place(shape):
    """Centre of the largest circle inside [shape], over all its parts."""
    parts = getattr(shape, "geoms", [shape])
    best = max((shapely.maximum_inscribed_circle(p, 0.05) for p in parts), key=lambda line: line.length)
    x, y = best.coords[0]
    return [round(x, 1), round(y, 1)]


def main(map_id):
    doc = json.loads((MAPS / map_id / "map.json").read_text())
    shapes = {p["id"]: outline(p["path"]) for p in doc["provinces"]}
    sc = {k: place(shapes[k]) for k in sorted(doc["anchors"]["sc"])}
    out_file = MAPS / map_id / "placement.json"
    names = json.loads(out_file.read_text()).get("names", {}) if out_file.exists() else {}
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
    moved = [k for k in sc if sc[k] != doc["anchors"]["sc"][k]]
    print(f"{map_id}: {len(sc)} dots, {len(moved)} moved -> {out_file}")


if __name__ == "__main__":
    for arg in sys.argv[1:]:
        main(arg)
