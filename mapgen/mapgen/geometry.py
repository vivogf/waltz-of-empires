"""Province geometry: admin-1 atoms to land provinces, Voronoi seas, shared borders, coverage simplification.

All geometry is in map units (see frame.py). Every step is a pure function of its inputs; there is no
randomness, and every iteration runs over sorted keys so two builds give identical coordinates.
"""
from __future__ import annotations

from collections import defaultdict
from dataclasses import dataclass
from pathlib import Path

import numpy as np
import shapefile
import shapely
import shapely.ops
from shapely import STRtree
from shapely.geometry import MultiPoint, Point, box, shape

from mapgen.frame import Frame
from mapgen.graph import Graph
from mapgen.spec import Spec

IMP = "_imp"  # impassable land (decor)
LAKE = "_lake"  # water that is not part of any sea province (decor)
ORPHAN_EPS = 0.05  # map units; tolerance when measuring shared borders of unsnapped pieces


@dataclass
class Atom:
    code: str
    name: str
    admin: str
    geom: object


def polys(g) -> list:
    """Polygon parts of any geometry, in GEOS order."""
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
        return shapely.Polygon()
    return ps[0] if len(ps) == 1 else shapely.MultiPolygon(ps)


def load_atoms(zip_path: Path, frame: Frame) -> list[Atom]:
    lon0, lat0, lon1, lat1 = frame.lonlat_bbox()
    clip = box(lon0, lat0, lon1, lat1)
    rect = frame.rect()
    out = []
    with shapefile.Reader(str(zip_path)) as reader:
        for sr in reader.iterShapeRecords():
            bx0, by0, bx1, by1 = sr.shape.bbox
            if bx1 < lon0 or bx0 > lon1 or by1 < lat0 or by0 > lat1:
                continue
            g = shapely.make_valid(shape(sr.shape.__geo_interface__)).intersection(clip)
            if g.is_empty:
                continue
            g = polygonal(shapely.make_valid(frame.project(g)).intersection(rect))
            if g.is_empty:
                continue
            r = sr.record.as_dict()
            out.append(Atom(r["adm1_code"], r["name"], r["admin"], g))
    out.sort(key=lambda a: a.code)
    return out


def drop_small_islands(atoms: list[Atom], min_area: float, drop_at: list | None = None) -> tuple[list[Atom], object]:
    """Remove land masses smaller than min_area or holding a drop_at point (they turn into water).

    Returns the kept atoms and the kept land.
    """
    land = shapely.union_all([a.geom for a in atoms])
    parts = polys(land)
    drop_at = drop_at or []
    small = [p for p in parts if p.area < min_area or any(p.covers(q) for q in drop_at)]
    if not small:
        return atoms, land
    tree = STRtree(small)
    kept_atoms = []
    for a in atoms:
        keep = [p for p in polys(a.geom) if len(tree.query(p.representative_point(), predicate="within")) == 0]
        if keep:
            kept_atoms.append(Atom(a.code, a.name, a.admin, polygonal(shapely.MultiPolygon(keep))))
    dropped = {id(p) for p in small}
    big = [p for p in parts if id(p) not in dropped]
    return kept_atoms, polygonal(shapely.MultiPolygon(big))


def voronoi_assign(seeds: list[tuple[str, Point]], region, frame_rect) -> dict[str, object]:
    """Union of the Voronoi cells of each id's seeds, clipped to region."""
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


def resolve_assign(spec: Spec, atoms: list[Atom]) -> dict[str, str]:
    """Atom code -> province from spec.assign; entries match an adm1_code or a unique admin-1 name."""
    by_code = {a.code: a for a in atoms}
    by_name = defaultdict(list)
    for a in atoms:
        by_name[a.name].append(a)
    out = {}
    for prov in sorted(spec.assign):
        for key in spec.assign[prov]:
            if key in by_code:
                hits = [by_code[key]]
            else:
                hits = by_name.get(key, [])
                if "@" in key:
                    nm, adm = key.split("@", 1)
                    hits = [a for a in by_name.get(nm, []) if a.admin == adm]
            if len(hits) != 1:
                raise ValueError(f"spec.assign[{prov}]: {key!r} matches {len(hits)} admin-1 units (use adm1_code or name@admin)")
            if hits[0].code in out and out[hits[0].code] != prov:
                raise ValueError(f"spec.assign: {key!r} assigned to both {out[hits[0].code]} and {prov}")
            out[hits[0].code] = prov
    return out


def split_orphans(provs: dict, seeds: dict[str, list[Point]]):
    """Split each province into parts that hold one of its seeds (kept) and parts that do not (orphans)."""
    keep = {p: [] for p in sorted(provs)}
    orphans = []
    for p in sorted(provs):
        for piece in polys(provs[p]):
            if any(piece.buffer(ORPHAN_EPS).covers(q) for q in seeds.get(p, [])):
                keep[p].append(piece)
            else:
                orphans.append((p, piece))
    return keep, orphans


def attach_by_border(orphans, keep: dict, allowed: set[str]):
    """Give each orphan to the allowed neighbour with the longest shared border; repeat until stable."""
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


def attach_nearest(orphans, keep: dict, allowed: set[str], max_dist: float, fallback: str):
    for p0, piece in orphans:
        best, best_d = fallback, max_dist
        for p in sorted(keep):
            if p not in allowed:
                continue
            for k in keep[p]:
                d = k.distance(piece)
                if d < best_d:
                    best, best_d = p, d
        keep.setdefault(best, []).append(piece)


def union_parts(keep: dict) -> dict:
    return {p: polygonal(shapely.union_all(v)) for p, v in sorted(keep.items()) if v}


@dataclass
class Partition:
    raw: dict  # id -> unsimplified geometry (map units)
    land_ids: list[str]
    sea_ids: list[str]
    report: dict
    owned_water: object = None  # water spec.water gives to land provinces (a navigable coast for verify)


def extra_land(spec: Spec, frame: Frame) -> list[Atom]:
    """Hand-drawn land from spec.extra_land (fictional islands of a map), one atom per polygon."""
    out = []
    for p in sorted(spec.extra_land):
        for i, poly in enumerate(spec.extra_land[p]):
            g = polygonal(shapely.make_valid(frame.polygon(poly)).intersection(frame.rect()))
            if not g.is_empty:
                out.append(Atom(f"extra:{p}:{i}", f"{p} {i}", "extra", g))
    return out


def natural_earth_rivers(frame: Frame, names: list[str]):
    """Natural Earth 10m river and lake centre lines with one of these names, projected (map units)."""
    from mapgen import fetch

    lon0, lat0, lon1, lat1 = frame.lonlat_bbox()
    clip = box(lon0, lat0, lon1, lat1)
    out = []
    with shapefile.Reader(str(fetch.ensure("ne_10m_rivers_lake_centerlines.zip"))) as reader:
        for sr in reader.iterShapeRecords():
            if sr.record.as_dict()["name"] not in names:
                continue
            g = shape(sr.shape.__geo_interface__).intersection(clip)
            if not g.is_empty:
                out.append(frame.project(g.segmentize(0.05)))
    return shapely.line_merge(shapely.union_all(out)) if out else shapely.LineString()


def river_lines(spec: Spec, frame: Frame, use: str) -> list:
    """Projected lines of the spec rivers that are cut into the atoms (use='cut') or drawn by the tiles ('draw')."""
    out = []
    for name in sorted(spec.rivers):
        r = spec.rivers[name]
        if not r[use]:
            continue
        g = natural_earth_rivers(frame, r["ne"]) if r["ne"] else frame.project(shapely.LineString(r["points"]).segmentize(0.1))
        if not g.is_empty:
            out.append(g)
    return out


def split_by_rivers(atoms: list[Atom], rivers: list, forced: dict) -> list[Atom]:
    """Cut every admin-1 atom a spec river crosses into its banks, so each bank can go to its own province
    and the border between them follows the river (forced atoms stay whole)."""
    if not rivers:
        return atoms
    out = []
    for a in atoms:
        pieces = [a.geom]
        if a.code not in forced:
            for line in rivers:
                nxt = []
                for g in pieces:
                    for p in polys(g):
                        nxt.extend(polys(shapely.ops.split(p, line)) if p.intersects(line) else [p])
                pieces = nxt
        if len(pieces) == 1:
            out.append(a)
        else:
            out.extend(Atom(f"{a.code}~{i}", a.name, a.admin, p) for i, p in enumerate(pieces))
    return out


def extra_land_shape(spec: Spec, frame: Frame):
    ps = [a.geom for a in extra_land(spec, frame)]
    return polygonal(shapely.union_all(ps)) if ps else shapely.Polygon()


def partition(spec: Spec, frame: Frame, graph: Graph, atoms: list[Atom]) -> Partition:
    rect = frame.rect()
    sea_ids = sorted([n for n in graph.provinces if graph.is_sea(n)] + [k for k in spec.seeds if k.startswith(LAKE)])
    land_ids = sorted([n for n in graph.provinces if not graph.is_sea(n)] + [k for k in spec.seeds if k.startswith(IMP)])
    missing = [n for n in graph.provinces if n not in spec.seeds]
    unknown = [k for k in spec.seeds if not k.startswith("_") and k not in graph.nodes]
    if missing or unknown:
        raise ValueError(f"spec seeds: missing {missing}, unknown {unknown}")
    seedpts = {p: [frame.point(*c) for c in spec.seeds[p]] for p in sorted(spec.seeds)}
    # _imp/_lake seed groups may have suffixes (e.g. _imp_ireland): fold them into the base decor id.
    def base(p):
        return IMP if p.startswith(IMP) else LAKE if p.startswith(LAKE) else p
    land_seeds = [(base(p), q) for p in sorted(seedpts) if base(p) in land_ids or p.startswith(IMP) for q in seedpts[p]]
    sea_seeds = [(base(p), q) for p in sorted(seedpts) if (p in sea_ids or p.startswith(LAKE)) for q in seedpts[p]]
    land_ids = sorted({base(p) for p in land_ids})
    sea_ids = sorted({base(p) for p in sea_ids})
    seeds_by = defaultdict(list)
    for p, q in land_seeds + sea_seeds:
        seeds_by[p].append(q)

    if spec.lakes:
        from mapgen import fetch

        wanted = set(spec.lakes)
        found, lakes = set(), []
        with shapefile.Reader(str(fetch.ensure("ne_10m_lakes.zip"))) as reader:
            for sr in reader.iterShapeRecords():
                name = sr.record.as_dict()["name"]
                if name in wanted and sr.record.as_dict()["featurecla"] != "Reservoir":
                    found.add(name)
                    lakes.append(frame.project(shapely.make_valid(shape(sr.shape.__geo_interface__))).intersection(rect))
        if wanted - found:
            raise ValueError(f"spec.lakes: unknown Natural Earth lakes: {sorted(wanted - found)}")
        lake_water = polygonal(shapely.union_all(lakes))
        atoms = [Atom(a.code, a.name, a.admin, polygonal(a.geom.difference(lake_water))) for a in atoms]
        atoms = [a for a in atoms if not a.geom.is_empty]
    atoms, land = drop_small_islands(atoms, frame.area_units(spec.min_island_km2), [frame.point(*q) for q in spec.drop_land])
    forced = resolve_assign(spec, atoms)
    extra = extra_land(spec, frame)
    if extra:
        for a in extra:
            forced[a.code] = a.code.split(":")[1]
        atoms = atoms + extra
        land = polygonal(shapely.union_all([land, *[a.geom for a in extra]]))
    atoms = split_by_rivers(atoms, river_lines(spec, frame, "cut"), forced)

    # Land: each admin-1 atom goes to the province of the seeds it contains (split by Voronoi if several),
    # else to the province of the nearest seed.
    seed_tree = STRtree([q for _, q in land_seeds])
    acc = defaultdict(list)
    splits = []
    for a in atoms:
        if a.code in forced:
            acc[forced[a.code]].append(a.geom)
            continue
        inside = sorted({land_seeds[i][0] for i in seed_tree.query(a.geom, predicate="contains")})
        if len(inside) > 1:
            splits.append(a.code)
            sub = [s for s in land_seeds if s[0] in inside and a.geom.covers(s[1])]
            for p, piece in voronoi_assign(sub, a.geom, rect).items():
                acc[p].append(piece)
        elif len(inside) == 1:
            acc[inside[0]].append(a.geom)
        else:
            rp = a.geom.representative_point()
            i = int(seed_tree.nearest(rp))
            acc[land_seeds[i][0]].append(a.geom)
    landp = {p: polygonal(shapely.union_all(v)) for p, v in sorted(acc.items())}
    keep, orphans = split_orphans(landp, seeds_by)
    land_allowed = set(land_ids)
    left = attach_by_border(orphans, keep, land_allowed)
    attach_nearest(left, keep, land_allowed - {IMP}, frame.units(spec.island_attach_km), IMP)
    # Narrow inlets (fjords, river mouths, island channels narrower than 2 * close_km) become land of the
    # province around them: a morphological closing of the land mask. Keeps the vertex budget sane.
    if spec.close_km > 0:
        r = frame.units(spec.close_km)
        closed = polygonal(land.buffer(r, quad_segs=4).buffer(-r, quad_segs=4).intersection(rect))
        fill = [p for p in polys(closed.difference(land)) if p.area > 0.01]
        left = attach_by_border([("_fill", p) for p in fill], keep, land_allowed - {IMP})
        unplaced = {id(p) for _, p in left}
        land = polygonal(shapely.union_all([land, *[p for p in fill if id(p) not in unplaced]]))
    landp = union_parts(keep)

    # Water: explicit regions first (straits merged into a province), then Voronoi of the sea seeds.
    water = polygonal(rect.difference(land))
    owned = defaultdict(list)
    for p in sorted(spec.water):
        for poly in spec.water[p]:
            piece = polygonal(water.intersection(frame.polygon(poly)))
            if not piece.is_empty:
                owned[p].append(piece)
                water = polygonal(water.difference(piece))
    seap = voronoi_assign(sea_seeds, water, rect)
    keep, orphans = split_orphans(seap, seeds_by)
    left = attach_by_border(orphans, keep, set(sea_ids))
    # Enclosed water with no sea neighbour (lakes in the land mask) joins the surrounding land province.
    land_keep = {p: polys(g) for p, g in landp.items()}
    left2 = attach_by_border(left, land_keep, land_allowed - {IMP})
    for p0, piece in left2:
        keep.setdefault(LAKE, []).append(piece)
    landp = union_parts(land_keep)
    seap = union_parts(keep)

    provs = dict(landp)
    for p, g in seap.items():
        provs[p] = g
    for p in sorted(owned):
        provs[p] = polygonal(shapely.union_all([provs.get(p, shapely.Polygon()), *owned[p]]))
    report = {"atoms": len(atoms), "split_atoms": splits, "forced": len(forced)}
    navigable = [g for p in sorted(owned) if not p.startswith("_") for g in owned[p]]
    owned_water = polygonal(shapely.union_all(navigable)) if navigable else shapely.Polygon()
    return Partition(raw=provs, land_ids=land_ids, sea_ids=sea_ids, report=report, owned_water=owned_water)


def node_coverage(geoms: dict, grid: float = 1.0) -> dict:
    """Snap to the integer grid and re-split all borders so neighbours share identical vertices."""
    ids = sorted(geoms)
    snapped = [polygonal(shapely.make_valid(shapely.set_precision(geoms[i], grid))) for i in ids]
    lines = shapely.union_all([g.boundary for g in snapped if not g.is_empty], grid_size=grid)
    faces = list(shapely.get_parts(shapely.polygonize([lines])))
    # polygonize returns a GeometryCollection of faces; get_parts above flattens it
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
        cands = sorted(int(j) for j in tree.query(f))
        best, best_a = None, 0.0
        for j in cands:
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
    out = {}
    for j, i in enumerate(ids):
        out[i] = polygonal(shapely.union_all(acc[j], grid_size=grid)) if acc[j] else shapely.Polygon()
    return out


def simplify_coverage(geoms: dict, tol: float) -> dict:
    ids = [i for i in sorted(geoms) if not geoms[i].is_empty]
    arr = shapely.coverage_simplify(np.array([geoms[i] for i in ids], dtype=object), tol)
    out = {}
    for i, g in zip(ids, arr):
        g = polygonal(g)
        if not g.is_valid:
            g = polygonal(shapely.make_valid(g))
        out[i] = shapely.orient_polygons(g, exterior_cw=False)
    return out
