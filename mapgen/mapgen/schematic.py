"""Hand-designed schematic maps (architecture section 5): `pure`, seven mutually adjacent provinces.

A complete graph of seven provinces cannot be drawn with shared borders on a flat map, so the schematic
draws each province as a round territory and every graph edge as a road (a connecting line) between two
territories. Verify checks node coverage only: every graph node has a territory and an anchor, there is no
extra territory, and every graph edge has exactly one road. Nothing here reads geographic data.

Both tile styles are procedural and drawn by this module, in the classical palette:
- A "terrain": seeded relief noise with hillshade, raised plateaus under the territories, pale roads;
- B "paper": parchment, ink rings with hachures, watercolour wash, double-ink roads, double frame.
"""
from __future__ import annotations

import hashlib
import math
import time
from dataclasses import dataclass
from pathlib import Path

import numpy as np
import shapely
import yaml
from PIL import Image, ImageDraw
from scipy import ndimage
from shapely.geometry import LineString, Point

from mapgen import export, raster, styles, tiles
from mapgen.verify import FLAG_NAME

RING_SEGMENTS = 96  # vertices of a territory ring (integer coordinates)


@dataclass
class Schematic:
    variant: str
    width: int
    height: int
    radius: float  # territory radius, map units
    centres: dict[str, tuple[float, float]]
    tiles: dict[str, dict]
    powers: dict[str, dict]
    attribution: list[str]
    seed: int
    path: str = ""


def is_schematic(path: Path) -> bool:
    return yaml.safe_load(path.read_text()).get("kind") == "schematic"


def load(path: Path) -> Schematic:
    d = yaml.safe_load(path.read_text())
    lay = d["layout"]
    cx, cy, rr = float(lay["centre"][0]), float(lay["centre"][1]), float(lay["ring_radius"])
    centres = {}
    for i, p in enumerate(lay["order"]):
        a = math.radians(float(lay.get("start_deg", -90.0)) + 360.0 * i / len(lay["order"]))
        centres[p] = (round(cx + rr * math.cos(a)), round(cy + rr * math.sin(a)))
    return Schematic(
        variant=d["variant"], width=int(d["width"]), height=int(d["height"]), radius=float(lay["territory_radius"]),
        centres=centres, tiles=d["tiles"], powers=d["powers"], attribution=list(d["attribution"]), seed=int(d["seed"]), path=str(path),
    )


def territory(sc: Schematic, p: str):
    """Integer ring polygon of a territory (counter-clockwise in map coordinates, as export expects)."""
    x0, y0 = sc.centres[p]
    pts = []
    for k in range(RING_SEGMENTS):
        a = 2 * math.pi * k / RING_SEGMENTS
        q = (int(round(x0 + sc.radius * math.cos(a))), int(round(y0 + sc.radius * math.sin(a))))
        if not pts or pts[-1] != q:
            pts.append(q)
    return shapely.orient_polygons(shapely.Polygon(pts), exterior_cw=False)


def roads(sc: Schematic, graph) -> list[tuple[str, str, LineString]]:
    """One straight road per graph edge, from rim to rim of the two territories."""
    out = []
    for a, b in sorted(graph.province_pairs()):
        (xa, ya), (xb, yb) = sc.centres[a], sc.centres[b]
        d = math.hypot(xb - xa, yb - ya)
        ux, uy = (xb - xa) / d, (yb - ya) / d
        r = sc.radius
        out.append((a, b, LineString([(xa + ux * r, ya + uy * r), (xb - ux * r, yb - uy * r)])))
    return out


@dataclass
class CoverageResult:
    nodes: int
    edges: int
    roads: int
    missing_geometry: list
    extra_geometry: list
    road_mismatch: list  # province pairs with a road but no edge, or an edge without a road
    crossings: list  # roads that run through a third territory

    @property
    def ok(self) -> bool:
        return not (self.missing_geometry or self.extra_geometry or self.road_mismatch or self.crossings)

    def lines(self) -> list[str]:
        out = [f"verify (schematic, node coverage): {self.nodes} graph nodes, {self.nodes - len(self.missing_geometry)} with a territory; "
               f"{self.edges} graph edges drawn as {self.roads} connecting roads; missing {len(self.missing_geometry)}, extra {len(self.extra_geometry)}"]
        out += [f"  MISSING geometry for node {n}" for n in self.missing_geometry]
        out += [f"  EXTRA geometry {n} (not a graph node)" for n in self.extra_geometry]
        out += [f"  ROAD MISMATCH {a}-{b}" for a, b in self.road_mismatch]
        out += [f"  ROAD {a}-{b} runs through territory {c}" for a, b, c in self.crossings]
        out.append("verify: OK" if self.ok else "verify: FAILED")
        return out


def verify(sc: Schematic, graph, geoms: dict) -> CoverageResult:
    have = set(geoms)
    nodes = set(graph.nodes)
    rd = roads(sc, graph)
    drawn = {(a, b) for a, b, _ in rd}
    pairs = graph.province_pairs()
    crossings = []
    for a, b, line in rd:
        for c in sorted(geoms):
            if c not in (a, b) and line.distance(geoms[c]) < sc.radius * 0.15:
                crossings.append((a, b, c))
    flags = {f for v in graph.edges.values() for f in v}
    assert flags <= set(FLAG_NAME), flags
    return CoverageResult(
        nodes=len(nodes), edges=len(graph.edges), roads=len(rd),
        missing_geometry=sorted(nodes - have), extra_geometry=sorted(have - nodes),
        road_mismatch=sorted(drawn ^ pairs), crossings=crossings,
    )


def anchors(sc: Schematic, graph, geoms: dict) -> dict:
    unit, scs, dis, labels = {}, {}, {}, {}
    r = sc.radius
    for p in graph.provinces:
        x, y = sc.centres[p]
        unit[p] = [float(x), float(y)]
        if graph.nodes[p]["sc"]:
            scs[p] = [float(x), round(y - 0.5 * r, 1)]
        dis[p] = [round(x + 0.42 * r, 1), round(y - 0.42 * r, 1)]
        labels[p] = {"x": float(x), "y": round(y + 0.55 * r, 1), "angle": 0}
    return {"unit": unit, "sc": scs, "dislodged": dis, "labels": labels}


def map_json(sc: Schematic, graph, geoms: dict, anc: dict, decor) -> dict:
    provinces = [{"id": p, "kind": graph.kind(p), "name": graph.nodes[p]["name"], "path": export.encode(geoms[p]), "label": anc["labels"][p]}
                 for p in graph.provinces]
    powers = {n: {"color": sc.powers[n]["color"], "pattern": sc.powers[n]["pattern"], "home": sorted(sc.powers[n].get("home", []))} for n in graph.nations}
    return {
        "version": 1,
        "variant": sc.variant,
        "width": sc.width,
        "height": sc.height,
        "projection": "schematic",
        "provinces": provinces,
        "decor": [{"id": "_imp", "kind": "impassable", "path": export.encode(decor)}],
        "anchors": {"unit": anc["unit"], "sc": anc["sc"], "dislodged": anc["dislodged"]},
        "tiles": export.tile_levels(sc.width, sc.height, sc.tiles),
        "powers": powers,
        "attribution": sc.attribution,
        "connections": [[a, b] for a, b in sorted(graph.province_pairs())],
    }


# ---------------------------------------------------------------- tile bake
@dataclass
class SchematicInput:
    sc: Schematic
    centres: dict
    radius: float
    roads: list  # [(a, b, LineString)]
    seed: int


def _discs(inp: SchematicInput, size, k: float, grow: float = 0.0, ss: int = 2) -> np.ndarray:
    geom = shapely.union_all([Point(c).buffer(inp.radius + grow, 64) for c in inp.centres.values()])
    return raster.rasterize(geom, size, k, ss)


def _road_lines(inp: SchematicInput, shrink: float = 0.0) -> list[list[tuple[float, float]]]:
    out = []
    for _, _, ln in inp.roads:
        (x0, y0), (x1, y1) = ln.coords[0], ln.coords[-1]
        d = math.hypot(x1 - x0, y1 - y0)
        ux, uy = (x1 - x0) / d, (y1 - y0) / d
        out.append([(x0 + ux * shrink, y0 + uy * shrink), (x1 - ux * shrink, y1 - uy * shrink)])
    return out


def _hachure_ring(inp: SchematicInput, size, k: float, s) -> np.ndarray:
    """Short radial ink strokes around every territory, like a hill drawn on an old map."""
    w, h = size
    ss = 4
    im = Image.new("L", (w * ss, h * ss), 0)
    dr = ImageDraw.Draw(im)
    lw = max(1, int(round(0.8 * ss * k / styles.B_REF_K)))
    n = 72
    for p in sorted(inp.centres):
        cx, cy = inp.centres[p]
        for i in range(n):
            a = 2 * math.pi * (i + 0.5) / n
            r0 = inp.radius + s(6.0) / k
            r1 = r0 + s(9.0 + 4.0 * (i % 2)) / k
            dr.line([((cx + r0 * math.cos(a)) * k * ss, (cy + r0 * math.sin(a)) * k * ss),
                     ((cx + r1 * math.cos(a)) * k * ss, (cy + r1 * math.sin(a)) * k * ss)], fill=255, width=lw)
    a = np.asarray(im, dtype=np.float32) / 255.0
    return a.reshape(h, ss, w, ss).mean(axis=(1, 3))


def bake_b(inp: SchematicInput, size: tuple[int, int]) -> np.ndarray:
    w, h = size
    k = w / inp.sc.width
    s = lambda px: styles._scaled(px, k, styles.B_REF_K)  # noqa: E731
    rgb = styles._paper((h, w), inp.seed, s)
    disc = _discs(inp, size, k)
    # watercolour wash inside the territories, darker towards the rim (the "wet edge")
    d_in = raster.coast_distance(disc, inside=True) / max(k / styles.B_REF_K, 1e-6)
    wn = 0.75 + 0.25 * raster.fbm((h, w), inp.seed + 7, s(60.0))
    a = ((0.12 + 0.22 * np.exp(-d_in / 12.0)) * wn) * disc
    rgb = rgb * (1 - np.clip(a, 0, 1)[..., None] * (1 - np.asarray(styles.WASH, dtype=np.float32)))
    # roads: two ink lines with paper between them, drawn under the territory rings
    outer = raster.draw_lines(_road_lines(inp, -2.0), size, k, s(7.0))
    inner = raster.draw_lines(_road_lines(inp, -2.0), size, k, s(3.6))
    road = np.clip(outer - inner, 0, 1) * (1 - disc)
    rgb = raster.blend(rgb, styles.INK, road * 0.85)
    rgb = raster.blend(rgb, styles.INK * 0.9, _hachure_ring(inp, size, k, s) * (1 - disc) * (1 - outer) * 0.55)
    rings = []
    for c in inp.centres.values():
        for rad in (inp.radius, inp.radius - s(5.0) / k):
            rings.append([(c[0] + rad * math.cos(t), c[1] + rad * math.sin(t)) for t in np.linspace(0, 2 * math.pi, 241)])
    rgb = raster.blend(rgb, styles.INK, raster.draw_lines(rings[0::2], size, k, s(1.6)) * (235 / 255))
    rgb = raster.blend(rgb, styles.INK, raster.draw_lines(rings[1::2], size, k, s(0.7)) * 0.6)
    rgb = raster.blend(rgb, styles.INK, styles._frame_lines(size, s) * 0.85)
    return np.clip(rgb, 0, 1)


LOW, HIGH = np.array([0.56, 0.62, 0.40], dtype=np.float32), np.array([0.74, 0.66, 0.47], dtype=np.float32)
ROAD_A = [0.86, 0.80, 0.64]
RIM_A = [0.20, 0.20, 0.17]


def bake_a(inp: SchematicInput, size: tuple[int, int]) -> np.ndarray:
    w, h = size
    k = w / inp.sc.width
    s = lambda px: styles._scaled(px, k, styles.A_REF_K)  # noqa: E731
    disc = _discs(inp, size, k)
    # synthetic relief (metres): rolling hills everywhere, a raised plateau under each territory
    z = 300.0 + 260.0 * raster.fbm((h, w), inp.seed + 21, s(380.0)) + 520.0 * np.abs(raster.fbm((h, w), inp.seed + 22, s(110.0))) ** 1.5
    z = z * (1 - 0.6 * ndimage.gaussian_filter(disc, s(14.0))) + 420.0 * ndimage.gaussian_filter(disc, s(8.0))
    mpp = 600.0 / k  # one map unit ~ 0.6 km of make-believe ground
    hs = 0.65 * styles.hillshade(z, mpp, 315, 40, 3.0, s(1.0)) + 0.35 * styles.hillshade(z, mpp, 270, 50, 4.0, s(4.0))
    hsn = hs / max(float(np.percentile(hs, 60)), 1e-3)
    t = np.clip((z - 150.0) / 900.0, 0, 1)
    col = raster.lerp3(LOW, HIGH, t)
    rgb = col * np.clip(0.15 + 0.85 * hsn, 0.2, 1.4)[..., None]
    road = raster.draw_lines(_road_lines(inp, -2.0), size, k, s(5.0)) * (1 - disc)
    rgb = raster.blend(rgb, ROAD_A, road * 0.85)
    rgb = raster.blend(rgb, RIM_A, raster.draw_lines(_road_lines(inp, -2.0), size, k, s(7.0)) * (1 - disc) * (1 - road) * 0.35)
    rim = [[(c[0] + inp.radius * math.cos(t), c[1] + inp.radius * math.sin(t)) for t in np.linspace(0, 2 * math.pi, 241)] for c in inp.centres.values()]
    rgb = raster.blend(rgb, RIM_A, raster.draw_lines(rim, size, k, max(s(1.4), 0.6)) * 0.6)
    return np.clip(rgb, 0, 1)


BAKERS = {"A": bake_a, "B": bake_b}


def bake_input(sc: Schematic, graph) -> SchematicInput:
    return SchematicInput(sc, dict(sc.centres), sc.radius, roads(sc, graph), sc.seed)


def pyramid(style: str, inp: SchematicInput, cfg: dict) -> dict[str, bytes]:
    return tiles.pyramid(style, inp, inp.sc.width, inp.sc.height, cfg, BAKERS)


def run(variant: str, spec_path: Path, graph, out: Path, export_dir: Path | None, log=print, with_tiles: bool = True):
    """Build a schematic map; returns (CoverageResult, doc, text, files_by_style_sizes)."""
    t0 = time.time()
    sc = load(spec_path)
    geoms = {p: territory(sc, p) for p in graph.provinces}
    res = verify(sc, graph, geoms)
    for line in res.lines():
        log(line)
    (out / "verify.txt").write_text("\n".join(res.lines()) + "\n")
    if not res.ok:
        return res, None, None, {}
    decor = shapely.box(0, 0, sc.width, sc.height).difference(shapely.union_all(list(geoms.values())))
    decor = shapely.orient_polygons(decor, exterior_cw=False)
    anc = anchors(sc, graph, geoms)
    doc = map_json(sc, graph, geoms, anc, decor)
    text = export.dumps(doc)
    log(f"map.json: {len(doc['provinces'])} territories, {len(doc['connections'])} roads, {len(text.encode())} bytes")
    (out / "map.json").write_text(text)
    if export_dir is not None:
        export_dir.mkdir(parents=True, exist_ok=True)
        (export_dir / "map.json").write_text(text)
        log(f"export: {export_dir / 'map.json'} sha256 {hashlib.sha256(text.encode()).hexdigest()}")
    sizes = {}
    if with_tiles:
        inp = bake_input(sc, graph)
        files = {}
        for st in sorted(sc.tiles):
            part = pyramid(st, inp, sc.tiles[st])
            files.update(part)
            log(f"tiles {st}: {len(part)} files, {sum(map(len, part.values()))} bytes")
        tiles.write(files, out / "tiles", sorted(sc.tiles))
        if export_dir is not None:
            tiles.write(files, export_dir / "tiles", sorted(sc.tiles))
        sizes = tiles.sizes(files)
        log("tiles: " + ", ".join(f"{st} {v / 1e6:.3f} MB" for st, v in sorted(sizes.items())) + f", total {sum(sizes.values()) / 1e6:.3f} MB")
        tiles.write_previews(out / "tiles", out, doc, None, {})
    log(f"build: {variant} done in {time.time() - t0:.1f} s")
    return res, doc, text, sizes
