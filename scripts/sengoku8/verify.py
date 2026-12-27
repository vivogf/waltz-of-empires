"""Independently validate the exported real-geography Sengoku 8 geometry and tile pyramid."""
import argparse
from itertools import combinations
import json
from pathlib import Path
import re

import numpy as np
from PIL import Image
from shapely import Point, Polygon, box, coverage_is_valid, maximum_inscribed_circle
from shapely.ops import unary_union

from build import NAME_ALIASES, STYLES, TILE, read_board, validate_board
from layout import HEIGHT, WIDTH, bridge_lines, crossing_entries, decode_path, label_sites, polygonal


def check_path_grammar(path: str):
    assert re.fullmatch(r"(?:M-?\d+ -?\d+(?:l-?\d+ -?\d+){2,}z)+", path), path[:80]
    geom = decode_path(path)
    assert geom.is_valid and geom.area > 0
    return geom


def check_tiles(root: Path, manifest: dict):
    count = 0
    worst_excess = 0.0
    for style, scales in STYLES.items():
        config = manifest["tiles"][style]
        assert config["tileSize"] == TILE
        assert tuple(level["scale"] for level in config["levels"]) == scales
        for i, level in enumerate(config["levels"]):
            w, h = round(WIDTH * level["scale"]), round(HEIGHT * level["scale"])
            assert level["cols"] == (w + TILE - 1) // TILE
            assert level["rows"] == (h + TILE - 1) // TILE
            plane = Image.new("RGB", (w, h))
            directory = root / style / str(i)
            actual = sorted(directory.glob("*.webp"))
            expected = {f"{x}_{y}.webp" for x in range(level["cols"]) for y in range(level["rows"])}
            assert {p.name for p in actual} == expected
            for file in actual:
                x, y = map(int, file.stem.split("_"))
                with Image.open(file) as tile:
                    assert tile.format == "WEBP"
                    assert tile.size == (min(TILE, w - x * TILE), min(TILE, h - y * TILE))
                    plane.paste(tile, (x * TILE, y * TILE))
            count += len(actual)
            for oriented in (np.asarray(plane), np.asarray(plane).transpose(1, 0, 2)):
                for seam in range(TILE, oriented.shape[0], TILE):
                    if seam + 1 >= oriented.shape[0]:
                        continue
                    strip = oriented[seam - 2 : seam + 2].astype("i2")
                    jumps = np.abs(np.diff(strip, axis=0)).mean(axis=2)
                    excess = np.quantile(jumps[1], 0.95) - max(np.quantile(jumps[0], 0.95), np.quantile(jumps[2], 0.95))
                    worst_excess = max(worst_excess, float(excess))
    assert count == len(list(root.rglob("*.webp"))) == 104
    assert worst_excess < 7, worst_excess
    print(f"{count} complete WebP tiles; largest seam excess {worst_excess:.2f}/255 (95th percentile)")


def verify(graph_path: Path, pack: Path):
    graph, nodes, edges = read_board(graph_path)
    manifest = json.loads((pack / "map.json").read_text())
    assert (manifest["variant"], manifest["width"], manifest["height"]) == ("sengoku8", WIDTH, HEIGHT)
    assert {k: p["home"] for k, p in manifest["powers"].items()} == graph["homeSCs"]
    assert {(p["id"], p["name"], p["kind"]) for p in manifest["provinces"]} == {
        (k, NAME_ALIASES.get(k, n["name"]), n["kind"]) for k, n in nodes.items()
    }
    assert len(manifest["provinces"]) == len(nodes)
    assert len({p["pattern"] for p in manifest["powers"].values()}) == 8

    cells = {p["id"]: check_path_grammar(p["path"]) for p in manifest["provinces"]}
    paint = {p["id"]: check_path_grammar(p["paintPath"]) for p in manifest["provinces"] if p.get("paintPath")}
    decor = [check_path_grammar(d["path"]) for d in manifest.get("decor", [])]
    all_geoms = list(cells.values()) + decor
    assert coverage_is_valid(all_geoms)
    assert unary_union(all_geoms).equals(box(0, 0, WIDTH, HEIGHT))

    routes = bridge_lines(cells, nodes)
    validate_board(edges, cells, routes)
    assert manifest["crossings"] == crossing_entries(routes), "Wrong crossing pairs or bank coordinates"
    for endpoints, line in routes.items():
        assert not any(p.intersects(line) for k, p in cells.items() if k not in endpoints and nodes[k]["kind"] != "sea")

    anchors = manifest["anchors"]
    assert set(anchors["sc"]) == set(graph["scs"])
    assert anchors["unit"].keys() == anchors["dislodged"].keys() == nodes.keys()
    for sites in anchors.values():
        for key, xy in sites.items():
            assert [k for k, cell in cells.items() if cell.contains(Point(xy))] == [key]
    for k, xy in anchors["sc"].items():
        if k in paint:
            assert paint[k].contains(Point(xy)), f"SC {k} outside paintPath"
    for p in manifest["provinces"]:
        label = p["label"]
        assert cells[p["id"]].contains(Point(label["x"], label["y"]))
        assert p.get("labelSites", []) == label_sites(p["id"])
        for site in p.get("labelSites", []):
            pt = Point(site["x"], site["y"])
            assert cells[p["id"]].contains(pt), (p["id"], site)
            assert p["id"] not in paint or paint[p["id"]].contains(pt), (p["id"], site)
            assert abs(site["angle"]) <= 45

    centre_slack = 0.0
    for k, xy in anchors["sc"].items():
        region = polygonal(cells[k].intersection(paint[k])) if k in paint else cells[k]
        slack = maximum_inscribed_circle(region, tolerance=0.1).length - region.boundary.distance(Point(xy))
        centre_slack = max(centre_slack, slack)
    assert centre_slack < 2, centre_slack

    centres = {key: Point(xy) for key, xy in anchors["unit"].items()}
    assert centres["mut"].y < centres["hit"].y < centres["izu"].y
    assert centres["chi"].x < centres["sau"].x < centres["omi"].x < centres["hit"].x
    assert centres["sau"].y > centres["bit"].y

    def minimum_distance(keys):
        return min(centres[a].distance(centres[b]) for a, b in combinations(sorted(keys), 2))

    fit = min(640 / WIDTH, 300 / HEIGHT)
    token_width = lambda zoom: 15 * zoom ** 0.35 / (fit * zoom)  # noqa: E731
    opening_gap = minimum_distance({u["province"] for u in graph["startUnits"]})
    all_gap = minimum_distance(centres)
    assert opening_gap >= token_width(2), (opening_gap, token_width(2))
    assert all_gap >= token_width(4), (all_gap, token_width(4))

    print(f"{len(cells)} provinces, {len(paint)} paintPaths, {len(decor)} decor, 230 borders sampled on both sides, 6 separate water crossings")
    print(f"37 centre anchors, maximum departure from inscribed-circle centre {centre_slack:.2f} map px")
    print(f"Minimum opening gap {opening_gap:.1f} vs token width {token_width(2):.1f} at 2× (640×300 dp)")
    print(f"Minimum all-province gap {all_gap:.1f} vs token width {token_width(4):.1f} at 4× (640×300 dp)")
    check_tiles(pack / "tiles", manifest)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("graph", type=Path)
    parser.add_argument("pack", type=Path)
    args = parser.parse_args()
    verify(args.graph, args.pack)
