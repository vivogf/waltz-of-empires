"""Build Sengoku 8's real-geography Japan map assets from the engine graph."""
from __future__ import annotations

import argparse
from itertools import combinations
import json
from math import ceil
from pathlib import Path
from tempfile import TemporaryDirectory

from PIL import Image, ImageDraw, ImageFont
import shapely
from shapely import Point, box, coverage_is_valid, get_parts, maximum_inscribed_circle
from shapely.ops import unary_union

from layout import (
    BRIDGES,
    DEFAULT_CACHE,
    HEIGHT,
    IMP,
    WIDTH,
    actual_borders,
    bridge_lines,
    crossing_entries,
    label_sites,
    decode_path,
    build_partition,
    decode_path,
    encode_path,
    load_japan_data,
    make_frame,
    polygonal,
)
from paint import art
from seeds import CRS

TILE = 512
STYLES = {"A": (0.25, 0.5, 1.0), "B": (0.25, 0.5)}
QUALITY = {"A": 85, "B": 85}
COAST_TOLERANCE = 3.0
SIMPLIFY_TOLERANCE = 0.5
NAME_ALIASES = {"set": "Settsu", "toj": "Toyama Bay", "tus": "Tsushima Strait", "yas": "Yamashiro"}
PALETTES = {
    "Asakura": ("#7461A2", "cross"),
    "Chosokabe": ("#5D873F", "hstripe"),
    "Hojo": ("#365F9F", "diag"),
    "Mori": ("#AF6251", "dots"),
    "Oda": ("#9B721F", "grid"),
    "Shimazu": ("#27364A", "vstripe"),
    "Takeda": ("#AB3D47", "backdiag"),
    "Uesugi": ("#1D766C", "checker"),
}


def read_board(path: Path):
    graph = json.loads(path.read_text())
    assert graph["variant"] == "sengoku8"
    nodes = {node["id"]: node for node in graph["nodes"]}
    flags = {(e["from"], e["to"]): frozenset(e["flags"]) for e in graph["edges"]}
    edges = {(a, b): flag for (a, b), flag in flags.items() if a < b}
    assert len(flags) == 2 * len(edges) and all(flags[b, a] == flag for (a, b), flag in edges.items())
    assert (len(nodes), len(edges), len(graph["scs"]), len(graph["nations"])) == (81, 236, 37, 8)
    assert sum(node["kind"] == "sea" for node in nodes.values()) == 26
    assert set(graph["scs"]) == {key for key, node in nodes.items() if node["sc"]}
    assert all(edges[pair] == {"Land", "Sea"} for pair in BRIDGES)
    return graph, nodes, edges


def validate_board(edges, cells, routes):
    borders = actual_borders(cells)
    assert set(borders) | set(routes) == set(edges), (set(borders) ^ (set(edges) - BRIDGES))
    assert not set(borders) & set(routes)
    assert len(borders) == 230 and len(routes) == 6
    for (a, b), boundary in borders.items():
        assert boundary.length >= 6, ((a, b), boundary.length)
        segments = []
        for line in get_parts(boundary):
            if line.geom_type == "LineString":
                coords = list(line.coords)
                segments.extend(zip(coords, coords[1:]))
        (x, y), (u, v) = max(segments, key=lambda s: Point(s[0]).distance(Point(s[1])))
        length = Point(x, y).distance(Point(u, v))
        points = [
            Point((x + u) / 2 + offset * (y - v) / length, (y + v) / 2 + offset * (u - x) / length)
            for offset in (-0.25, 0.25)
        ]
        assert sorted(key for pt in points for key, polygon in cells.items() if polygon.contains(pt)) == [a, b]
    for l_route, r_route in combinations(routes.values(), 2):
        assert l_route.intersection(r_route).is_empty


def compute_paint_paths(cells: dict, nodes: dict, data) -> dict:
    """Clip political owner fills to real coastline minus inland lakes where needed (mapgen rule)."""
    sea = shapely.union_all([cells[p] for p in sorted(nodes) if nodes[p]["kind"] == "sea"])
    drawn_land = polygonal(data.all_land.difference(data.lakes))
    coast_band = drawn_land.buffer(COAST_TOLERANCE)
    result = {}
    for p in sorted(nodes):
        if nodes[p]["kind"] == "sea":
            continue
        g = cells[p]
        coast = g.boundary.intersection(sea.boundary)
        touches_lake = not data.lakes.is_empty and g.intersects(data.lakes)
        if not touches_lake and coast.difference(coast_band).is_empty:
            continue
        clipped = polygonal(g.intersection(drawn_land))
        # Drop tiny disconnected slivers under 1 px^2 after clipping.
        parts = [q for q in get_parts(clipped) if q.geom_type == "Polygon" and q.area >= 1.0]
        if not parts:
            continue
        clipped = polygonal(shapely.union_all(parts))
        simplified = clipped.simplify(SIMPLIFY_TOLERANCE, preserve_topology=True)
        rounded = shapely.orient_polygons(polygonal(shapely.set_precision(simplified, 1.0)), exterior_cw=False)
        enc = encode_path(rounded)
        if enc:
            result[p] = decode_path(enc)
    return result


def make_manifest(graph, nodes, cells, decor, paint_geoms):
    provinces = []
    anchors = {"unit": {}, "sc": {}, "dislodged": {}}
    for key, node in sorted(nodes.items()):
        poly = cells[key]
        p_geom = paint_geoms.get(key)
        # Use the largest inscribed circle of the visible province.
        anchor_region = polygonal(poly.intersection(p_geom)) if p_geom is not None else poly
        circle = maximum_inscribed_circle(anchor_region, tolerance=0.1)
        label_xy = tuple(round(t, 1) for t in circle.coords[0])
        x, y = label_xy
        if key == "izu":
            # Leave room for the fleet and the level Izu name on the peninsula.
            # Keep the unit and supply centre together within verify.py's 2 px tolerance.
            x, y = round(x + 3, 1), round(y - 3, 1)
            assert circle.length - anchor_region.boundary.distance(Point(x, y)) < 2, key
        unit = [x, y]
        pt_u = Point(unit)
        assert poly.contains(pt_u), (key, unit)
        if p_geom is not None:
            assert p_geom.contains(pt_u), (key, unit)

        # Pick dislodged offset inside the province (and away from lakes).
        retreat = [round(x + 13, 1), round(y - 13, 1)]
        if not poly.contains(Point(retreat)):
            for dx, dy in ((-13, -13), (13, 13), (-13, 13), (0, -13), (13, 0), (-13, 0), (0, 13)):
                cand = [round(x + dx, 1), round(y + dy, 1)]
                if poly.contains(Point(cand)):
                    retreat = cand
                    break
        assert poly.contains(Point(retreat)), key

        anchors["unit"][key] = unit
        anchors["dislodged"][key] = retreat
        if node["sc"]:
            anchors["sc"][key] = unit

        entry = dict(
            id=key,
            kind=node["kind"],
            name=NAME_ALIASES.get(key, node["name"]),
            path=encode_path(poly),
            label=dict(x=label_xy[0], y=label_xy[1], angle=0),
        )
        if p_geom is not None:
            entry["paintPath"] = encode_path(p_geom)
        if sites := label_sites(key):
            entry["labelSites"] = sites
        provinces.append(entry)

    for unit in graph["startUnits"]:
        assert unit["province"] in anchors["unit"]
    powers = {
        nation: dict(color=PALETTES[nation][0], pattern=PALETTES[nation][1], home=graph["homeSCs"][nation])
        for nation in graph["nations"]
    }
    decor_list = []
    if IMP in decor and not decor[IMP].is_empty:
        decor_list.append(dict(id=IMP, kind="impassable", path=encode_path(decor[IMP])))
    return dict(
        version=1,
        variant="sengoku8",
        width=WIDTH,
        height=HEIGHT,
        projection=CRS,
        provinces=provinces,
        anchors=anchors,
        powers=powers,
        decor=decor_list,
        attribution=[
            "Natural Earth (public domain), naturalearthdata.com",
            "Natural Earth II shaded relief (public domain), naturalearthdata.com",
            "ETOPO 2022 Global Relief Model, NOAA NCEI (public domain)",
            "Game graph: godip Sengoku.",
        ],
    )


def write_tiles(image: Image.Image, root: Path, style: str):
    levels = []
    q = QUALITY[style]
    for i, scale in enumerate(STYLES[style]):
        w, h = round(WIDTH * scale), round(HEIGHT * scale)
        plane = image.resize((w, h), Image.Resampling.LANCZOS)
        cols, rows = ceil(w / TILE), ceil(h / TILE)
        level = root / "tiles" / style / str(i)
        level.mkdir(parents=True)
        for x in range(cols):
            for y in range(rows):
                tile = plane.crop((x * TILE, y * TILE, min(w, (x + 1) * TILE), min(h, (y + 1) * TILE)))
                tile.save(level / f"{x}_{y}.webp", format="WEBP", quality=q, method=6)
        levels.append(dict(scale=scale, cols=cols, rows=rows))
    return dict(tileSize=TILE, levels=levels)


def assemble(root: Path, style: str, config: dict) -> Image.Image:
    lv = config["levels"][-1]
    scale = lv["scale"]
    image = Image.new("RGB", (round(WIDTH * scale), round(HEIGHT * scale)))
    for file in (root / "tiles" / style / str(len(config["levels"]) - 1)).glob("*.webp"):
        c, r = map(int, file.stem.split("_"))
        with Image.open(file) as tile:
            image.paste(tile, (c * TILE, r * TILE))
    return image


def write_previews(root: Path, style: str, config: dict, cells: dict, nodes: dict, manifest: dict, previews: Path):
    full = assemble(root, style, config)
    lv_scale = config["levels"][-1]["scale"]

    # 1:1 zoomed crop covering Kinki + Lake Biwa + Ise Bay + Seto Inland Sea + Fuji/Izu.
    crop_box = (
        int(1380 * lv_scale), int(1920 * lv_scale),
        int(2860 * lv_scale), int(2720 * lv_scale),
    )
    crop = full.crop(crop_box)
    if style == "B":
        crop = crop.resize((crop.width * 2, crop.height * 2), Image.Resampling.LANCZOS)
    crop.save(previews / f"sengoku8-crop-{style}.png")

    image = full.copy()
    image.thumbnail((1450, 1300), Image.Resampling.LANCZOS)
    sx, sy = image.width / WIDTH, image.height / HEIGHT
    ink = ImageDraw.Draw(image)
    for (a, b), path in actual_borders(cells).items():
        if nodes[a]["kind"] == "sea" or nodes[b]["kind"] == "sea":
            # Only draw land-land borders heavily, sea borders faintly.
            if nodes[a]["kind"] != nodes[b]["kind"]:
                continue
            col = (112, 126, 138)
        else:
            col = (86, 62, 42)
        for stroke in get_parts(path):
            if stroke.geom_type == "LineString":
                ink.line([(x * sx, y * sy) for x, y in stroke.coords], fill=col, width=1)
    font = ImageFont.load_default(size=13)
    owner = {p: pw["color"] for pw in manifest["powers"].values() for p in pw["home"]}
    for key, (x, y) in manifest["anchors"]["sc"].items():
        px, py = x * sx, y * sy
        ink.ellipse((px - 3, py - 3, px + 3, py + 3), fill=owner.get(key, (236, 216, 177)), outline=(55, 49, 43))
    occupied = [box(x * sx - 5, y * sy - 5, x * sx + 5, y * sy + 5) for x, y in manifest["anchors"]["sc"].values()]
    for province in manifest["provinces"]:
        pid = province["id"]
        poly = cells[pid]
        cx, cy = maximum_inscribed_circle(poly, tolerance=0.2).coords[0]
        # Nudge slightly off an SC dot on the same centre, keeping horizontal alignment exact.
        candidates = (
            ((0, 0), (0, 11), (0, -11), (0, 16), (0, -16), (-12, 8), (12, 8))
            if pid in manifest["anchors"]["sc"]
            else ((0, 0), (0, 9), (0, -9), (-10, 0), (10, 0))
        )
        for dx, dy in candidates:
            px, py = cx * sx + dx, cy * sy + dy
            if not poly.covers(Point(px / sx, py / sy)):
                continue
            bounds = box(*ink.textbbox((px, py), province["name"], font=font, anchor="mm")).buffer(1.5)
            if any(bounds.intersects(other) for other in occupied):
                continue
            occupied.append(bounds)
            ink.text(
                (px, py), province["name"], font=font, anchor="mm",
                fill=(45, 34, 24), stroke_width=1, stroke_fill=(243, 231, 205),
            )
            break
    image.save(previews / f"sengoku8-{style}.png")


def build(graph_path: Path, out: Path, previews: Path | None, cache: Path):
    graph, nodes, edges = read_board(graph_path)
    frame = make_frame()
    data = load_japan_data(frame, cache)
    cells, decor = build_partition(nodes, data)
    all_geoms = list(cells.values()) + list(decor.values())
    assert coverage_is_valid(all_geoms)
    assert unary_union(all_geoms).equals(box(0, 0, WIDTH, HEIGHT))
    routes = bridge_lines(cells, nodes)
    validate_board(edges, cells, routes)
    paint_geoms = compute_paint_paths(cells, nodes, data)
    manifest = make_manifest(graph, nodes, cells, decor, paint_geoms)
    # Place symbols against the exact paths the client receives after coordinate rounding.
    exported_cells = {p["id"]: decode_path(p["path"]) for p in manifest["provinces"]}
    manifest["crossings"] = crossing_entries(bridge_lines(exported_cells, nodes))

    out.parent.mkdir(parents=True, exist_ok=True)
    if previews is not None:
        previews.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(prefix=".sengoku8-", dir=out.parent) as temp:
        stage = Path(temp) / "pack"
        tiles = {}
        for style in STYLES:
            image = art(data, routes, style, WIDTH if style == "A" else WIDTH // 2, cache=cache)
            tiles[style] = write_tiles(image, stage, style)
            if previews is not None:
                write_previews(stage, style, tiles[style], cells, nodes, manifest, previews)
        manifest["tiles"] = tiles
        (stage / "map.json").write_text(json.dumps(manifest, sort_keys=True, separators=(",", ":"), ensure_ascii=False) + "\n")
        backup = Path(temp) / "previous"
        if out.exists():
            out.rename(backup)
        try:
            stage.rename(out)
        except OSError:
            if backup.exists():
                backup.rename(out)
            raise
    print(f"{len(nodes)} territories, {len(edges) - len(routes)} physical borders, {len(routes)} bridges, {len(paint_geoms)} paintPaths")
    print(f"{len(list(out.rglob('*.webp')))} tiles, {sum(p.stat().st_size for p in out.rglob('*.webp')):,} bytes")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--graph", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--previews", type=Path)
    parser.add_argument("--cache", type=Path, default=DEFAULT_CACHE)
    args = parser.parse_args()
    build(args.graph, args.out, args.previews, args.cache)
