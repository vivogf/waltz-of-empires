"""Real Natural Earth 1:10M geography construction for Sengoku 8."""
from __future__ import annotations

from collections import defaultdict
from dataclasses import dataclass
from pathlib import Path
import re

import numpy as np
from pyproj import Transformer
import shapefile
import shapely
from shapely import STRtree
from shapely.geometry import LineString, MultiPoint, MultiPolygon, Point, Polygon, box, shape

from seeds import CRS, EXTENT, HEIGHT, LAKE_MIN_KM2, LAND_SEEDS, MAIN_ISLANDS, OWNED_WATER, SEA_SEEDS, WIDTH

DEFAULT_CACHE = Path(__file__).resolve().parents[3] / "ne-cache"
IMP = "_imp"
ORPHAN_EPS = 0.05
SPECK = 4.0
BRIDGES = {
    ("awa", "kii"),
    ("bit", "sau"),
    ("bug", "iyo"),
    ("chi", "nag"),
    ("iyo", "suo"),
    ("mik", "shi"),
}
# Alternate lettering sites in the finished atlas, in (x, y, degrees).
# These small peninsulas and valleys have very little flat room by a garrison.
# Never replace the principal label or its centre. The client checks every site
# against the actual type, units, borders and orders before using it.
LABEL_SITES = {
    "ina": [(1714, 2116, 0), (1722, 2116, 0)],
    "izu": [(2803.5, 2380.5, 0), (2807, 2380, 0), (2815, 2378, -30)],
    "kaw": [(1991.9, 2491.6, 0), (1981, 2496, 15)],
    "kaz": [(3076, 2237, 0), (3080, 2236, 0), (3074, 2219, 30)],
    "mik": [(2482, 2371, 0), (2485, 2366, 0), (2487, 2357, -15)],
    "nag": [(988, 2435, 0), (991, 2435, 0), (868, 2454, -30)],
    "omi": [(2214, 2086, 0)],
    "saa": [(2993, 2097, 0), (2996, 2097, 0), (2943, 2147, 0)],
    "set": [(1939, 2345, 0), (1939, 2354, 0), (1939, 2365, 0)],
    "yas": [(2060.5, 2377, 0), (2045, 2369, -30), (2047, 2371, -30), (1980, 2288, -30), (1976, 2286, -45), (2049.3, 2368.5, -45)],
}


def label_sites(key: str) -> list[dict]:
    return [dict(x=x, y=y, angle=angle) for x, y, angle in LABEL_SITES.get(key, ())]


_TOKEN = re.compile(r"[Mlz]|-?\d+")


@dataclass
class Frame:
    crs: str
    xmin: float
    ymin: float
    xmax: float
    ymax: float
    width: int

    def __post_init__(self):
        self.scale = self.width / (self.xmax - self.xmin)
        self.height = int(round((self.ymax - self.ymin) * self.scale))
        self._fwd = Transformer.from_crs("EPSG:4326", self.crs, always_xy=True)
        self._inv = Transformer.from_crs(self.crs, "EPSG:4326", always_xy=True)

    def units(self, km: float) -> float:
        return km * 1000.0 * self.scale

    def area_units(self, km2: float) -> float:
        return km2 * (1000.0 * self.scale) ** 2

    def _xy(self, coords: np.ndarray) -> np.ndarray:
        x, y = self._fwd.transform(coords[:, 0], coords[:, 1])
        return np.column_stack([(np.asarray(x) - self.xmin) * self.scale, (self.ymax - np.asarray(y)) * self.scale])

    def project(self, geom):
        return shapely.transform(geom, self._xy)

    def point(self, lon: float, lat: float) -> Point:
        return Point(self._xy(np.array([[lon, lat]], dtype=float))[0])

    def polygon(self, lonlat) -> Polygon:
        return self.project(Polygon(lonlat).segmentize(0.05))

    def rect(self) -> Polygon:
        return box(0, 0, self.width, self.height)

    def lonlat_bbox(self, margin: float = 1.0) -> tuple[float, float, float, float]:
        n = 160
        xs = np.concatenate([
            np.linspace(self.xmin, self.xmax, n), np.full(n, self.xmax),
            np.linspace(self.xmax, self.xmin, n), np.full(n, self.xmin),
        ])
        ys = np.concatenate([
            np.full(n, self.ymin), np.linspace(self.ymin, self.ymax, n),
            np.full(n, self.ymax), np.linspace(self.ymax, self.ymin, n),
        ])
        lon, lat = self._inv.transform(xs, ys)
        return (
            float(np.min(lon)) - margin, float(np.min(lat)) - margin,
            float(np.max(lon)) + margin, min(89.0, float(np.max(lat)) + margin),
        )


def make_frame() -> Frame:
    f = Frame(CRS, *EXTENT, WIDTH)
    assert f.width == WIDTH and f.height == HEIGHT, (f.width, f.height)
    return f


def polys(g) -> list[Polygon]:
    if g is None or g.is_empty:
        return []
    t = g.geom_type
    if t == "Polygon":
        return [g]
    if t in ("MultiPolygon", "GeometryCollection"):
        out = []
        for p in g.geoms:
            out.extend(polys(p))
        return out
    return []


def polygonal(g):
    ps = [p for p in polys(g) if not p.is_empty and p.area > 0]
    if not ps:
        return Polygon()
    return ps[0] if len(ps) == 1 else MultiPolygon(ps)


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


def encode_path(g) -> str:
    """Encode a (Multi)Polygon with optional holes to integer M/l/z path."""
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


def decode_path(path: str):
    """Decode M/l/z path -> (Multi)Polygon (CCW shells, CW holes)."""
    shells, holes = [], []
    for r in decode_rings(path):
        ring = shapely.LinearRing(r)
        area = Polygon(ring).area
        if area <= 0:
            continue
        (shells if ring.is_ccw else holes).append(r)
    hole_polys = [Polygon(h) for h in holes]
    out = []
    for s in shells:
        sp = Polygon(s)
        inner = [h for h, hp in zip(holes, hole_polys) if sp.contains(hp.representative_point())]
        out.append(Polygon(s, inner))
    return out[0] if len(out) == 1 else MultiPolygon(out)


def _load_ne(zip_path: Path, frame: Frame, keep=lambda rec: True) -> list:
    lon0, lat0, lon1, lat1 = frame.lonlat_bbox(1.2)
    clip = box(lon0, lat0, lon1, lat1)
    rect = frame.rect()
    out = []
    with shapefile.Reader(str(zip_path)) as reader:
        for sr in reader.iterShapeRecords():
            bx0, by0, bx1, by1 = sr.shape.bbox
            if bx1 < lon0 or bx0 > lon1 or by1 < lat0 or by0 > lat1:
                continue
            if not keep(sr.record.as_dict()):
                continue
            g = shapely.make_valid(shape(sr.shape.__geo_interface__)).intersection(clip)
            if g.is_empty:
                continue
            pg = shapely.make_valid(frame.project(g.segmentize(0.05))).intersection(rect)
            if not pg.is_empty:
                out.append(pg)
    return out


@dataclass
class JapanData:
    frame: Frame
    all_land: object  # full ne_10m_land (for tile painting, incl. small islands)
    lakes: object     # ne_10m_lakes >= LAKE_MIN_KM2 (Lake Biwa)
    rivers: list      # clipped river LineStrings in map units
    playable: dict    # honshu/shikoku/kyushu polygons
    imp: object       # Hokkaido + Korea margin land (_imp decor)


def load_japan_data(frame: Frame, cache: Path = DEFAULT_CACHE) -> JapanData:
    all_land = polygonal(shapely.union_all(_load_ne(cache / "ne_10m_land.zip", frame)))
    raw_lakes = polygonal(shapely.union_all(_load_ne(
        cache / "ne_10m_lakes.zip", frame, lambda r: r["featurecla"] != "Reservoir",
    )))
    min_lake = frame.area_units(LAKE_MIN_KM2)
    kept_lakes = [p for p in polys(raw_lakes) if p.area >= min_lake]
    lakes = polygonal(shapely.union_all(kept_lakes).intersection(all_land)) if kept_lakes else Polygon()
    rivers = _load_ne(cache / "ne_10m_rivers_lake_centerlines.zip", frame)

    parts = sorted(polys(all_land), key=lambda p: -p.area)
    playable = {}
    used = set()
    for name, (lon, lat) in MAIN_ISLANDS.items():
        pt = frame.point(lon, lat)
        hit = next((p for p in parts if p.contains(pt)), None)
        if hit is None:
            raise ValueError(f"Main island {name} not found at {(lon, lat)}")
        playable[name] = hit
        used.add(id(hit))

    # Non-playable continental/margin land (Korea, Hokkaido): large polygons touching frame edge.
    rect_edge = frame.rect().boundary
    min_imp = frame.area_units(300.0)
    imp_parts = [
        p for p in parts
        if id(p) not in used and p.area >= min_imp and p.intersects(rect_edge)
    ]
    imp = polygonal(shapely.union_all(imp_parts)) if imp_parts else Polygon()
    return JapanData(frame=frame, all_land=all_land, lakes=lakes, rivers=rivers, playable=playable, imp=imp)


def _voronoi_assign(seeds: list[tuple[str, Point]], region, frame_rect) -> dict[str, object]:
    if not seeds:
        return {}
    if len(seeds) == 1:
        return {seeds[0][0]: region}
    cells = shapely.voronoi_polygons(MultiPoint([q for _, q in seeds]), extend_to=frame_rect.buffer(1e4), ordered=True)
    acc = defaultdict(list)
    for (p, _), c in zip(seeds, cells.geoms):
        acc[p].append(c)
    out = {}
    for p in sorted(acc):
        g = polygonal(shapely.union_all(acc[p]).intersection(region))
        if not g.is_empty:
            out[p] = g
    return out


def _split_orphans(provs: dict, seeds: dict[str, list[Point]]):
    keep = {p: [] for p in sorted(provs)}
    orphans = []
    for p in sorted(provs):
        for piece in polys(provs[p]):
            if any(piece.buffer(ORPHAN_EPS).covers(q) for q in seeds.get(p, [])):
                keep[p].append(piece)
            else:
                orphans.append((p, piece))
    return keep, orphans


def _attach_by_border(orphans, keep: dict, allowed: set[str]):
    pending = list(orphans)
    while pending:
        items = [(p, k) for p in sorted(keep) if p in allowed for k in keep[p]]
        if not items:
            return pending
        tree = STRtree([k for _, k in items])
        rest, moved = [], []
        for p0, piece in pending:
            grown = piece.buffer(ORPHAN_EPS)
            best, best_len = None, 0.0
            for i in sorted(tree.query(grown)):
                p, k = items[i]
                ln = grown.intersection(k.boundary).length
                if ln > best_len + 1e-9:
                    best, best_len = p, ln
            if best is None:
                rest.append((p0, piece))
            else:
                moved.append((best, piece))
        for p, piece in moved:
            keep[p].append(piece)
        if not moved:
            return rest
        pending = rest
    return []


def _union_parts(keep: dict) -> dict:
    return {p: polygonal(shapely.union_all(v)) for p, v in sorted(keep.items()) if v}


def _node_coverage(geoms: dict, grid: float = 1.0) -> dict:
    ids = sorted(geoms)
    snapped = [polygonal(shapely.make_valid(shapely.set_precision(geoms[i], grid))) for i in ids]
    lines = shapely.union_all([g.boundary for g in snapped if not g.is_empty], grid_size=grid)
    faces = list(shapely.get_parts(shapely.polygonize([lines])))
    if len(faces) == 1 and faces[0].geom_type == "GeometryCollection":
        faces = list(faces[0].geoms)
    tree = STRtree(snapped)
    acc = defaultdict(list)
    gaps = []
    for f in faces:
        hit = tree.query(f.representative_point(), predicate="within")
        if len(hit) == 1:
            acc[int(hit[0])].append(f)
            continue
        best, best_a = None, 0.0
        for j in sorted(int(j) for j in tree.query(f)):
            a = f.intersection(snapped[j]).area
            if a > best_a:
                best, best_a = j, a
        if best is None:
            gaps.append(f)
        else:
            acc[best].append(f)
    for f in gaps:
        best, best_l = None, 0.0
        for j in sorted(int(j) for j in tree.query(f.buffer(0.5))):
            ln = f.boundary.intersection(snapped[j].boundary).length
            if ln > best_l:
                best, best_l = j, ln
        if best is not None:
            acc[best].append(f)
    return {
        i: polygonal(shapely.union_all(acc[j], grid_size=grid)) if acc[j] else Polygon()
        for j, i in enumerate(ids)
    }


def _simplify_coverage(geoms: dict, tol: float) -> dict:
    ids = [i for i in sorted(geoms) if not geoms[i].is_empty]
    arr = shapely.coverage_simplify(np.array([geoms[i] for i in ids], dtype=object), tol)
    out = {}
    for i, g in zip(ids, arr):
        g = polygonal(g)
        if not g.is_valid:
            g = polygonal(shapely.make_valid(g))
        out[i] = shapely.orient_polygons(g, exterior_cw=False)
    return out


def _fill_gaps(geoms: dict, rect) -> dict:
    rest = rect.difference(shapely.union_all(list(geoms.values())))
    out = dict(geoms)
    for gap in sorted(polys(rest), key=lambda p: p.bounds):
        if gap.area < 0.5:
            continue
        best = max(sorted(out), key=lambda k: gap.boundary.intersection(out[k].boundary).length)
        merged = polygonal(shapely.union_all([out[best], gap]))
        out[best] = decode_path(encode_path(shapely.orient_polygons(merged, exterior_cw=False)))
    return out


def _absorb_specks(geoms: dict, sea_ids: set[str]) -> dict:
    out = dict(geoms)
    for _ in range(4):
        touched, moved = set(), False
        for p in sorted(out):
            if p == IMP or p in sea_ids:
                continue
            parts = sorted(polys(out[p]), key=lambda q: -q.area)
            if len(parts) < 2:
                continue
            for q in parts[1:]:
                if q.area > SPECK or p in touched:
                    continue
                around = [
                    k for k in sorted(out)
                    if k != p and k not in sea_ids and q.buffer(1.5).intersects(out[k])
                ]
                if not around:
                    continue
                best = max(around, key=lambda k: (q.boundary.intersection(out[k].boundary).length, k))
                if best in touched:
                    continue
                out[p] = decode_path(encode_path(shapely.orient_polygons(polygonal(out[p].difference(q)), exterior_cw=False)))
                out[best] = decode_path(encode_path(shapely.orient_polygons(polygonal(shapely.union_all([out[best], q])), exterior_cw=False)))
                touched |= {p, best}
                moved = True
        if not moved:
            break
    return out


def build_partition(
    nodes: dict,
    data: JapanData,
    simplify_km: float = 1.4,
    close_km: float = 0.8,
) -> tuple[dict, dict]:
    """Return (cells, decor) where cells has all 81 provinces and decor has {'_imp': geom}."""
    frame = data.frame
    rect = frame.rect()
    land_ids = {k for k, n in nodes.items() if n["kind"] != "sea"}
    sea_ids = {k for k, n in nodes.items() if n["kind"] == "sea"}
    assert set(LAND_SEEDS) == land_ids, (set(LAND_SEEDS) ^ land_ids)
    assert set(SEA_SEEDS) == sea_ids, (set(SEA_SEEDS) ^ sea_ids)

    # Widen Kanmon Strait slightly in logical geometry only (real ~1.5 km = 4.1 px -> ~9.5 px)
    # so kan-sus shares >= 6 px of navigable water while tiles keep the true coastline.
    kanmon_cut = frame.polygon([
        (130.92, 33.91), (131.02, 33.98), (130.98, 34.03), (130.88, 33.96),
    ]).buffer(frame.units(1.1))

    # Close micro-inlets per island separately so Honshu/Shikoku/Kyushu never fuse across straits.
    r_close = frame.units(close_km)
    closed_islands = {}
    for name, geom in data.playable.items():
        if r_close > 0:
            geom = polygonal(geom.buffer(r_close, quad_segs=4).buffer(-r_close, quad_segs=4).intersection(rect))
        if name in ("honshu", "kyushu"):
            geom = polygonal(geom.difference(kanmon_cut))
        closed_islands[name] = geom

    # Partition each island independently so every land province stays on its real island.
    seedpts = {
        p: [frame.point(lo, la) for lo, la in pts]
        for p, pts in {**LAND_SEEDS, **SEA_SEEDS}.items()
    }
    landp = {}
    for name, geom in closed_islands.items():
        isl_seeds = [
            (p, q) for p in sorted(land_ids) for q in seedpts[p]
            if geom.buffer(frame.units(4.0)).covers(q)
        ]
        assigned = _voronoi_assign(isl_seeds, geom, rect)
        # Ensure we didn't accidentally assign a province to two islands.
        for p, g in assigned.items():
            landp[p] = polygonal(shapely.union_all([landp[p], g])) if p in landp else g

    # Assign any orphaned land slivers strictly within land provinces.
    keep, orphans = _split_orphans(landp, seedpts)
    _attach_by_border(orphans, keep, land_ids)
    landp = _union_parts(keep)

    # Water mask excludes playable land + _imp margin land (Hokkaido/Korea).
    playable_union = polygonal(shapely.union_all(list(closed_islands.values())))
    imp_clean = polygonal(data.imp.buffer(r_close, quad_segs=4).buffer(-r_close, quad_segs=4).intersection(rect)) if r_close > 0 else data.imp
    water = polygonal(rect.difference(shapely.union_all([playable_union, imp_clean])))

    # Give explicit strait strips (Uraga Channel mouth of Tokyo Bay) to saa and kaz.
    owned = defaultdict(list)
    for p in sorted(OWNED_WATER):
        for poly in OWNED_WATER[p]:
            piece = polygonal(water.intersection(frame.polygon(poly)))
            if not piece.is_empty:
                owned[p].append(piece)
                water = polygonal(water.difference(piece))

    # Attach any enclosed bay/lake (Tokyo Bay behind Uraga Channel) to the surrounding land province.
    sea_seeds = [(p, q) for p in sorted(sea_ids) for q in seedpts[p]]
    seap = _voronoi_assign(sea_seeds, water, rect)
    skeep, sorphans = _split_orphans(seap, seedpts)
    left = _attach_by_border(sorphans, skeep, sea_ids)
    if left:
        land_keep = {p: polys(g) for p, g in landp.items()}
        # Attach enclosed Tokyo Bay directly to shs/saa/kaz (longest border), keeping mus landlocked!
        lleft = _attach_by_border(left, land_keep, land_ids - {"mus"})
        if lleft:
            _attach_by_border(lleft, skeep, sea_ids)
        landp = _union_parts(land_keep)
    seap = _union_parts(skeep)

    raw = {}
    for p, g in landp.items():
        raw[p] = g
    for p, g in seap.items():
        raw[p] = g
    for p in sorted(owned):
        raw[p] = polygonal(shapely.union_all([raw.get(p, Polygon()), *owned[p]]))
    raw[IMP] = imp_clean

    # Node, simplify, re-node, round-trip to integer M/l/z, fill gaps, absorb micro-specks.
    noded = _node_coverage(raw, 1.0)
    simp = _simplify_coverage(noded, frame.units(simplify_km))
    simp = {k: shapely.orient_polygons(g, exterior_cw=False) for k, g in _node_coverage(simp, 1.0).items() if not g.is_empty}
    final = {k: decode_path(encode_path(g)) for k, g in simp.items() if encode_path(g)}
    final = _fill_gaps(final, rect)
    final = _absorb_specks(final, sea_ids)
    # Give any sub-pixel detached land triangle (e.g. 0.5 px^2 from integer snapping) to its neighbour.
    for p in sorted(final):
        if p == IMP or p in sea_ids:
            continue
        ps = sorted(polys(final[p]), key=lambda q: -q.area)
        if len(ps) > 1 and any(q.area < 1.0 for q in ps[1:]):
            tiny = [q for q in ps[1:] if q.area < 1.0]
            kept = [q for q in ps if q.area >= 1.0]
            final[p] = decode_path(encode_path(shapely.orient_polygons(polygonal(MultiPolygon(kept)), exterior_cw=False)))
            for q in tiny:
                best = max(
                    (k for k in sorted(final) if k != p and q.boundary.intersection(final[k].boundary).length > 0),
                    key=lambda k: q.boundary.intersection(final[k].boundary).length,
                    default=None,
                )
                if best is not None:
                    final[best] = decode_path(encode_path(shapely.orient_polygons(polygonal(shapely.union_all([final[best], q])), exterior_cw=False)))
    decor = {IMP: final.pop(IMP)} if IMP in final else {}
    return final, decor


def actual_borders(cells: dict) -> dict:
    keys = sorted(cells)
    tree = STRtree([cells[k] for k in keys])
    out = {}
    for ia, a in enumerate(keys):
        for ib in sorted(int(j) for j in tree.query(cells[a])):
            b = keys[ib]
            if b <= a:
                continue
            inter = cells[a].boundary.intersection(cells[b].boundary)
            if inter.length > 0:
                out[(a, b)] = inter
    return out


def bridge_lines(cells: dict, nodes: dict) -> dict:
    """Choose the shortest clear water crossing between each bridge pair's coasts."""
    land = {k: p for k, p in cells.items() if nodes[k]["kind"] != "sea"}
    water = shapely.union_all([p for k, p in cells.items() if k not in land])
    toleranced_water = water.buffer(0.25)
    routes = {}
    for a, b in sorted(BRIDGES):
        left = land[a].boundary.intersection(water.boundary)
        right = land[b].boundary.intersection(water.boundary)
        left_samples = [left.interpolate(i / 64, normalized=True) for i in range(65)]
        right_samples = [right.interpolate(i / 64, normalized=True) for i in range(65)]
        pairs = sorted(((p.distance(q), p, q) for p in left_samples for q in right_samples), key=lambda pair: pair[0])
        for _, p, q in pairs:
            line = LineString([p, q])
            if (
                toleranced_water.covers(line)
                and not any(poly.intersection(line).length > 0.26 for poly in land.values())
                and not any(poly.intersects(line) for k, poly in land.items() if k not in (a, b))
            ):
                routes[a, b] = line
                break
        else:
            raise ValueError(f"No clear bridge route: {a}, {b}")
    return routes


def crossing_entries(routes: dict) -> list[dict]:
    """Map coordinates of both banks for the client bridge symbols."""
    entries = []
    for (a, b), line in sorted(routes.items()):
        start, end = ([round(x, 2) for x in point] for point in line.coords)
        entries.append(dict(a=a, b=b, start=start, end=end))
    return entries
