"""Verify a shipped Veyrnel atlas against a prior manifest and the local graphdump."""
import argparse
from itertools import combinations
import json
from math import ceil
from pathlib import Path
import re

from PIL import Image
from shapely import Point, Polygon, box, coverage_is_valid, get_parts
from shapely.ops import unary_union

from layout import rules

ROOT = Path(__file__).resolve().parent


def polygons(manifest):
    cells = {}
    for province in manifest["provinces"]:
        path = province["path"]
        if not re.fullmatch(r"M-?\d+ -?\d+(?:l-?\d+ -?\d+){2,}z", path):
            raise ValueError(f"Unexpected atlas path format: {province['id']}")
        pairs = iter(map(int, re.findall(r"-?\d+", path)))
        x, y = next(pairs), next(pairs)
        points = [(x, y)]
        for dx, dy in zip(pairs, pairs):
            x, y = x + dx, y + dy
            points.append((x, y))
        cells[province["id"]] = Polygon(points)
    return cells


def verify(manifest_path, baseline_path, graph_path):
    manifest, prior, graph = (json.loads(path.read_text()) for path in (manifest_path, baseline_path, graph_path))
    source = json.loads((ROOT/"topology.json").read_text())
    for field in manifest.keys() - {"anchors", "provinces", "attribution"}:
        assert manifest[field] == prior[field], field
    kinds_and_names = lambda doc: {p["id"]: (p["kind"], p["name"]) for p in doc["provinces"]}
    expected = {n["id"]: (n["kind"], n["name"]) for n in graph["nodes"]}
    assert kinds_and_names(manifest) == kinds_and_names(prior) == expected
    assert len(expected) == 68
    assert {key: p["home"] for key, p in manifest["powers"].items()} == graph["homeSCs"]

    cells = polygons(manifest)
    frame = box(0, 0, manifest["width"], manifest["height"])
    assert coverage_is_valid(list(cells.values()))
    assert unary_union(list(cells.values())).equals(frame)
    for cell in cells.values():
        assert cell.is_valid and cell.area > 0
    _, links = rules(source, cells)
    actual = {(e["from"], e["to"]): frozenset(e["flags"]) for e in graph["edges"]}
    shared = {}
    for pair, (land, sea) in links.items():
        flags = frozenset(flag for flag, has in (("Land", land), ("Sea", sea)) if has)
        shared[pair] = shared[pair[::-1]] = flags
    assert actual == shared, (actual.keys() ^ shared.keys(), [e for e in actual.keys() & shared.keys() if actual[e] != shared[e]])

    samples = 0
    for i, j in links:
        boundary = cells[i].boundary.intersection(cells[j].boundary)
        segments = []
        for part in get_parts(boundary):
            if part.geom_type != "LineString":
                continue
            vertices = list(part.coords)
            segments.extend((a, b) for a, b in zip(vertices, vertices[1:]))
        a, b = max(segments, key=lambda pair: Point(pair[0]).distance(Point(pair[1])))
        length = Point(a).distance(Point(b))
        nx, ny = -(b[1]-a[1])/length, (b[0]-a[0])/length
        mid_x, mid_y = (a[0]+b[0])/2, (a[1]+b[1])/2
        owners = set()
        for sign in (-1, 1):
            point = Point(mid_x + sign*.5*nx, mid_y + sign*.5*ny)
            hits = [key for key, polygon in cells.items() if polygon.contains(point)]
            assert len(hits) == 1, ((i, j), hits)
            owners.add(hits[0])
            samples += 1
        assert owners == {i, j}, ((i, j), owners)

    anchors = manifest["anchors"]
    assert anchors["unit"].keys() == anchors["dislodged"].keys() == cells.keys()
    assert set(anchors["sc"]) == set(graph["scs"])
    clearance = {}
    for kind, sites in anchors.items():
        points = {key: Point(coords) for key, coords in sites.items()}
        assert all(cells[key].contains(point) for key, point in points.items())
        clearance[kind] = min(cells[key].boundary.distance(point) for key, point in points.items())
        assert clearance[kind] > 70, (kind, clearance[kind])
    labels = {p["id"]: Point(p["label"]["x"], p["label"]["y"]) for p in manifest["provinces"]}
    assert all(cells[key].contains(point) for key, point in labels.items())
    site_points = [(key, Point(coords)) for sites in anchors.values() for key, coords in sites.items()]
    separation = min(p.distance(q) for (i, p), (j, q) in combinations(site_points, 2) if i != j)
    assert separation > 140, separation

    count = 0
    root = manifest_path.parent / "tiles"
    for style, config in manifest["tiles"].items():
        side = config["tileSize"]
        for z, level in enumerate(config["levels"]):
            w = round(manifest["width"] * level["scale"])
            h = round(manifest["height"] * level["scale"])
            directory = root / style / str(z)
            assert (level["cols"], level["rows"]) == (ceil(w/side), ceil(h/side))
            names = {f"{col}_{row}.webp" for col in range(level["cols"]) for row in range(level["rows"])}
            assert names == {p.name for p in directory.glob("*.webp")}
            for name in names:
                col, row = map(int, name.removesuffix(".webp").split("_"))
                with Image.open(directory/name) as tile:
                    assert tile.format == "WEBP"
                    assert tile.size == (min(side, w-col*side), min(side, h-row*side))
                    tile.load()
            count += len(names)
    assert count == len(list(root.rglob("*.webp"))) == 87
    assert (root/"A/0/0_0.webp").read_bytes() != (root/"B/0/0_0.webp").read_bytes()
    weight = sum(p.stat().st_size for p in root.rglob("*.webp"))
    print(f"{len(cells)} provinces, {len(links)} borders, {len(anchors['sc'])} centres, {count} tiles, {weight:,} bytes")
    print(f"{samples} sampled points hit the correct province on either side of every border")
    print(f"minimum anchor clearance: {clearance}; minimum separation between province anchors: {separation:.1f}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("map", type=Path)
    parser.add_argument("baseline", type=Path)
    parser.add_argument("graph", type=Path)
    args = parser.parse_args()
    verify(args.map, args.baseline, args.graph)
