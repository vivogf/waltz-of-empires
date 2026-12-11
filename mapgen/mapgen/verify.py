"""VERIFY gate: adjacency computed from the province polygons must equal the engine graph.

Rules (map units, final simplified integer geometry):
- Two provinces touch when their boundaries share a line of length >= min_shared (shorter = corner contact).
- A pair with a sea province gives a fleet edge ("Sea").
- Two land provinces give an army edge ("Land"); also a fleet edge when their shared border reaches the sea.
- Bicoastal provinces (spec.coasts): the parent keeps its army edges and its sea edges; each coastline
  piece goes to the nearest coast point of the spec, and fleet edges to seas and to coastal land
  neighbours move from the parent to the coast node whose coastline they touch.
"""
from __future__ import annotations

import math
from dataclasses import dataclass, field

import shapely
from shapely import STRtree
from shapely.geometry import Point

from mapgen.graph import Graph

TOUCH_TOL = 1.5  # map units; a border "reaches the sea" when it is this close to a sea polygon
OWNED_TOL = 3.0  # map units; a land border lies along owned water when it is this close to it (raw vs simplified)
FLAG_NAME = {"Land": "army", "Sea": "fleet"}


def _lines(g):
    out = []
    for p in shapely.get_parts(g):
        if p.geom_type == "LineString" and p.length > 0:
            out.append(p)
        elif p.geom_type in ("MultiLineString", "GeometryCollection"):
            out.extend(_lines(p))
    return out


def shared_border(a, b):
    """The common boundary of two coverage polygons as a (Multi)LineString."""
    ls = _lines(shapely.intersection(a.boundary, b.boundary))
    if not ls:
        return shapely.LineString()
    return shapely.line_merge(shapely.MultiLineString(ls))


@dataclass
class Adjacency:
    edges: dict  # sorted pair -> set of flags
    borders: dict  # sorted province pair -> shared border geometry
    lengths: dict  # sorted province pair -> shared border length (all touching pairs)
    coastlines: dict  # coast node -> MultiLineString


def compute(geoms: dict, graph: Graph, coasts: dict[str, dict[str, list[Point]]], min_shared: float, owned_water=None, sea_like=()) -> Adjacency:
    ids = sorted(i for i in geoms if not i.startswith("_") and not geoms[i].is_empty)
    sea = {i for i in ids if i in graph.nodes and graph.is_sea(i)}
    # spec verify.sea_like: land provinces whose borders behave like a sea (fleet moves only), e.g. Baleares
    sea_pair = sea | set(sea_like)
    seamask = shapely.union_all([geoms[i] for i in sorted(sea)])
    # Navigable water outside the sea provinces (spec.water given to a land province, spec rivers) is coast too:
    # a land border running along or across it is a coastal border, and it is coastline for the coast nodes.
    owned = owned_water if owned_water is not None and not owned_water.is_empty else None
    if owned is not None:
        seamask = shapely.union_all([seamask, owned])
        owned_near = owned.buffer(OWNED_TOL)
    tree = STRtree([geoms[i] for i in ids])
    edges: dict[tuple[str, str], set[str]] = {}
    borders, lengths = {}, {}
    for ia, a in enumerate(ids):
        for ib in sorted(int(j) for j in tree.query(geoms[a])):
            b = ids[ib]
            if b <= a:
                continue
            line = shared_border(geoms[a], geoms[b])
            if line.is_empty:
                continue
            lengths[(a, b)] = line.length
            if line.length < min_shared:
                continue
            borders[(a, b)] = line
            if a in sea_pair or b in sea_pair:
                edges[(a, b)] = {"Sea"}
            else:
                fl = {"Land"}
                if not seamask.is_empty and line.distance(seamask) <= TOUCH_TOL:
                    fl.add("Sea")
                edges[(a, b)] = fl
    coastlines = {}
    for parent in sorted(coasts):
        nodes = coasts[parent]
        per_coast = {c: [] for c in sorted(nodes)}
        for (a, b), line in sorted(borders.items()):
            if parent not in (a, b):
                continue
            other = b if a == parent else a
            if other in sea:
                for comp in _lines(line):
                    c = min(sorted(nodes), key=lambda c: min(comp.distance(q) for q in nodes[c]))
                    per_coast[c].append((other, comp))
        owned_coast = {c: [] for c in sorted(nodes)}
        if owned is not None:
            for (a, b), line in sorted(borders.items()):
                if parent not in (a, b) or (b if a == parent else a) in sea:
                    continue
                for comp in _lines(line.intersection(owned_near)):
                    if comp.length > 0:
                        c = min(sorted(nodes), key=lambda c: min(comp.distance(q) for q in nodes[c]))
                        owned_coast[c].append(comp)
        for c in sorted(per_coast):
            parts = [comp for _, comp in per_coast[c]] + owned_coast[c]
            coastlines[c] = shapely.MultiLineString(parts) if parts else shapely.MultiLineString()
            by_sea = {}
            for other, comp in per_coast[c]:
                by_sea[other] = by_sea.get(other, 0.0) + comp.length
            for other, ln in sorted(by_sea.items()):
                if ln >= min_shared:
                    edges.setdefault(tuple(sorted((c, other))), set()).add("Sea")

    # A coastal land border of a bicoastal province carries its fleet move from the coast node whose coastline
    # it touches; when both sides are bicoastal, the move links the two coast nodes.
    def ends(p, line):
        if p not in coasts:
            return [p]
        return [c for c in sorted(coasts[p]) if not coastlines[c].is_empty and line.distance(coastlines[c]) <= TOUCH_TOL]

    for (a, b), line in sorted(borders.items()):
        if (a not in coasts and b not in coasts) or a in sea_pair or b in sea_pair or "Sea" not in edges[(a, b)]:
            continue
        edges[(a, b)].discard("Sea")
        for x in ends(a, line):
            # where the border meets this coast; the other side's coast must touch the border there too
            near = line.intersection(coastlines[x].buffer(TOUCH_TOL)) if x in coastlines else line
            for y in ends(b, line):
                if y in coastlines and (near.is_empty or near.distance(coastlines[y]) > TOUCH_TOL):
                    continue
                edges.setdefault(tuple(sorted((x, y))), set()).add("Sea")
    return Adjacency(edges=edges, borders=borders, lengths=lengths, coastlines=coastlines)


@dataclass
class VerifyResult:
    nodes: int
    expected: dict  # flag -> count of expected edges
    matched: dict  # flag -> count of expected edges also computed
    missing: list  # (a, b, flag)
    extra: list
    missing_geometry: list
    extra_geometry: list
    missing_coasts: list
    extra_coasts: list
    short_contacts: list = field(default_factory=list)  # (a, b, length): touching below min_shared
    links: list = field(default_factory=list)  # report lines of spec links (junction crossings)
    redundant_links: list = field(default_factory=list)  # (a, b, length): a link between provinces that share a border
    split_provinces: list = field(default_factory=list)  # (id, [part areas]): several substantial parts, not allowed
    enclaves: list = field(default_factory=list)  # (id, area, [neighbours]): a land piece cut off from the water, not allowed

    @property
    def ok(self) -> bool:
        return not (self.missing or self.extra or self.missing_geometry or self.extra_geometry or self.missing_coasts or self.extra_coasts
                    or self.redundant_links or self.split_provinces or self.enclaves)

    def lines(self) -> list[str]:
        out = [
            f"verify: {self.nodes} graph nodes; "
            f"army edges {self.matched['Land']}/{self.expected['Land']} matched, "
            f"fleet edges {self.matched['Sea']}/{self.expected['Sea']} matched; "
            f"missing {len(self.missing)}, extra {len(self.extra)}"
        ]
        for a, b, f in self.missing:
            out.append(f"  MISSING {FLAG_NAME[f]} edge {a}-{b} (in graph, not on the map)")
        for a, b, f in self.extra:
            out.append(f"  EXTRA {FLAG_NAME[f]} edge {a}-{b} (on the map, not in graph)")
        for n in self.missing_geometry:
            out.append(f"  MISSING geometry for node {n}")
        for n in self.extra_geometry:
            out.append(f"  EXTRA geometry {n} (not a graph node)")
        for n in self.missing_coasts:
            out.append(f"  MISSING coast spec for node {n}")
        for n in self.extra_coasts:
            out.append(f"  EXTRA coast spec {n} (not a graph node)")
        out.extend(self.links)
        for a, b, ln in self.redundant_links:
            out.append(f"  REDUNDANT link {a}-{b}: they already share a border of {ln:.1f} (>= min shared border)")
        for p, areas in self.split_provinces:
            out.append(f"  SPLIT province {p}: {len(areas)} parts of area {', '.join(f'{a:.0f}' for a in areas)} (allow islands in verify.multipart;"
                       " a piece on the same land mass as the largest part is never allowed)")
        for p, area, around in self.enclaves:
            out.append(f"  ENCLAVE of {p}: a part of area {area:.1f} touches no water, only {' '.join(around)} (pin it in verify.enclaves: {{id: {p}, at: [lon, lat]}} if intended)")
        for a, b, ln in self.short_contacts:
            out.append(f"  note: corner contact {a}-{b} length {ln:.2f} (< min shared border, ignored)")
        out.append("verify: OK" if self.ok else "verify: FAILED")
        return out


@dataclass(frozen=True)
class Link:
    """A graph edge the map draws as a crossing at a 4-way junction (spec verify.links): two straits that cross
    at one point cannot both be shared borders on a flat map, so one pair only meets at the junction."""

    a: str
    b: str
    flags: frozenset
    max_gap: float  # map units: the two provinces must come this close at the junction
    note: str = ""


def apply_links(geoms: dict, graph: Graph, adj: Adjacency, links, min_shared: float = math.inf) -> tuple[list[str], list]:
    """Add each link's edge when its provinces really meet at the junction; return one report line per link and
    the links whose provinces already share a real border (such a link hides nothing and must be removed)."""
    out, redundant = [], []
    for ln in links:
        pa, pb = graph.nodes[ln.a]["province"], graph.nodes[ln.b]["province"]
        gap = geoms[pa].distance(geoms[pb])
        key = tuple(sorted((ln.a, ln.b)))
        shared = adj.lengths.get(tuple(sorted((pa, pb))), 0.0)
        if shared >= min_shared:
            redundant.append((*key, shared))
        if gap <= ln.max_gap:
            adj.edges.setdefault(key, set()).update(ln.flags)
            out.append(f"  link {key[0]}-{key[1]} {'+'.join(sorted(FLAG_NAME[f] for f in ln.flags))} at a junction, gap {gap:.1f} <= {ln.max_gap:g} ({ln.note})")
        else:
            out.append(f"  link {key[0]}-{key[1]} NOT applied: gap {gap:.1f} > {ln.max_gap:g} ({ln.note})")
    return out, redundant


SPECK = 4.0  # map units^2 (about 2 x 2): a part this small is a simplification speck, invisible even at 4x
SPLIT_SHARE = 0.01  # an island larger than this share of its province's largest part makes the province multipart
WATER_DECOR = "_lake"  # decor that is water; `_imp` decor is impassable land


def _parts(g) -> list:
    return sorted((q for q in shapely.get_parts(g) if q.area > 0), key=lambda q: (-q.area, q.bounds))


def _land_ids(geoms: dict, graph: Graph) -> list:
    return [i for i in sorted(geoms) if i in graph.nodes and not graph.is_sea(i) and not geoms[i].is_empty]


def split_provinces(geoms: dict, graph: Graph, allowed, skip=(), straits=None) -> list:
    """Provinces made of several parts that verify must not let through, as (id, [areas]): the largest part
    first, then the offending ones.
    - A part on the same land mass as the province's largest part (a mainland piece cut off by a neighbour, like
      Clyde's old strip of Scotland's north coast cut off by Edinburgh) fails when it is larger than SPECK, even
      for a province in verify.multipart: the allow-list excuses islands, never such a piece.
    - Any other part (an island, or a piece of a sea province) fails when it is larger than SPLIT_SHARE of the
      largest part and verify.multipart does not list the province.
    `skip`: (id, part bounds) of parts the enclave rule handles instead (land-locked pieces). `straits`: water
    given to land provinces (spec.water); it separates land masses (Rügen from Pomerania across Sealand's
    owned bays) although it is part of a land province's polygon."""
    out = []
    land = _land_ids(geoms, graph)
    union = shapely.union_all([geoms[i] for i in land]) if land else shapely.Polygon()  # land provinces tile exactly
    if straits is not None and not straits.is_empty:
        union = union.difference(straits)
    masses = [m for m in shapely.get_parts(union) if m.area > 0]
    tree = STRtree(list(masses))

    def mass(q):
        return {int(j) for j in tree.query(q.representative_point(), predicate="intersects")}

    for p in graph.provinces:
        if p not in geoms:
            continue
        parts = _parts(geoms[p])
        if len(parts) < 2:
            continue
        sea = graph.is_sea(p)
        main = mass(parts[0]) if not sea else set()
        bad = []
        for q in parts[1:]:
            if (p, q.bounds) in skip:
                continue
            if not sea and main & mass(q):
                if q.area > SPECK:
                    bad.append(q)
            elif q.area > SPLIT_SHARE * parts[0].area and p not in allowed:
                bad.append(q)
        if bad:
            out.append((p, [parts[0].area] + [q.area for q in bad]))
    return out


def enclave_parts(geoms: dict, graph: Graph, water=None) -> list:
    """Every part of a land province other than its largest that touches no water and not the edge of the map: a
    piece of land locked inside its neighbours, like West Berlin. Water here is the sea provinces, `_lake` decor
    (not `_imp`, which is impassable land), rivers and owned straits, except that a province's own owned water
    counts for a part only where it is connected to the province's largest part: a piece of a province's strait
    locked inside a neighbour (the inner Flensburg Fjord once given to Sealand inside Jutland) is itself an
    enclave. Islands touch water and pieces cut by the map edge go on beyond it, so neither counts, whatever their
    size. Returns (id, part, [land provinces and `_imp` decor it touches]) in a stable order."""
    ids = sorted(i for i in geoms if not geoms[i].is_empty)
    wet = [geoms[i] for i in ids if i.startswith(WATER_DECOR) or (i in graph.nodes and graph.is_sea(i))]
    wetmask = shapely.union_all(wet) if wet else shapely.Polygon()
    water = water if water is not None and not water.is_empty else None
    edge = shapely.union_all([geoms[i] for i in ids]).envelope.boundary
    land = _land_ids(geoms, graph)
    solid = land + [i for i in ids if i.startswith("_") and not i.startswith(WATER_DECOR)]  # neighbours: land and `_imp`
    tree = STRtree([geoms[i] for i in solid])
    out = []
    for p in land:
        parts = _parts(geoms[p])
        if len(parts) < 2:
            continue
        mine = shapely.Polygon()
        others = water
        if water is not None:
            zone = geoms[p].buffer(OWNED_TOL)
            others = water.difference(zone)
            own = [w for w in shapely.get_parts(water.intersection(zone)) if w.area > 0]
            mine = shapely.union_all([w for w in own if w.distance(parts[0]) <= TOUCH_TOL] or [shapely.Polygon()])
        for q in parts[1:]:
            near = q.buffer(TOUCH_TOL)
            if near.intersects(wetmask) or near.intersects(edge) or (not mine.is_empty and near.intersects(mine)):
                continue
            if others is not None and not others.is_empty and q.buffer(TOUCH_TOL + OWNED_TOL).intersects(others):
                continue
            around = sorted(solid[int(j)] for j in tree.query(near) if solid[int(j)] != p and near.intersects(geoms[solid[int(j)]]))
            out.append((p, q, around))
    return out


def _pinned(p, q, enclaves) -> bool:
    return any(i == p and q.buffer(TOUCH_TOL).contains(at) for i, at in enclaves)


def verify(geoms: dict, graph: Graph, coasts: dict[str, dict[str, list[Point]]], min_shared: float, owned_water=None, sea_like=(), links=(),
           multipart=None, enclaves=(), straits=None) -> tuple[VerifyResult, Adjacency]:
    """multipart: province ids allowed islands (several substantial parts); None skips the connectedness and
    enclave checks. enclaves: (province id, map Point) pins, each allowing the one land-locked exclave of that
    province that contains the point (spec verify.enclaves, e.g. West Berlin). straits: the owned water alone
    (no rivers), which separates land masses for the split rule; defaults to owned_water."""
    for e in enclaves:
        if isinstance(e, str) or len(e) != 2:
            raise ValueError(f"verify.enclaves: pin each allowed enclave by a point inside it ({{id: {e}, at: [lon, lat]}}), not a bare id")
    adj = compute(geoms, graph, coasts, min_shared, owned_water, sea_like)
    link_lines, redundant = apply_links(geoms, graph, adj, links, min_shared)
    have = {i for i in geoms if not i.startswith("_") and not geoms[i].is_empty}
    prov = set(graph.provinces)
    spec_coasts = {c for cs in coasts.values() for c in cs}
    expected = {k: set(v) for k, v in graph.edges.items()}
    missing, extra = [], []
    for pair in sorted(set(expected) | set(adj.edges)):
        ex, co = expected.get(pair, set()), adj.edges.get(pair, set())
        for f in sorted(ex - co):
            missing.append((*pair, f))
        for f in sorted(co - ex):
            extra.append((*pair, f))
    counts = {f: sum(1 for v in expected.values() if f in v) for f in ("Land", "Sea")}
    matched = {f: sum(1 for k, v in expected.items() if f in v and f in adj.edges.get(k, set())) for f in ("Land", "Sea")}
    graph_pairs = graph.province_pairs()
    short = sorted((a, b, ln) for (a, b), ln in adj.lengths.items() if 0 < ln < min_shared and (a, b) not in graph_pairs)
    split, locked = [], []
    if multipart is not None:
        found = enclave_parts(geoms, graph, owned_water)
        locked = [(p, q.area, around) for p, q, around in found if not _pinned(p, q, enclaves)]
        split = split_provinces(geoms, graph, set(multipart), skip={(p, q.bounds) for p, q, _ in found},
                                straits=owned_water if straits is None else straits)
    res = VerifyResult(
        nodes=len(graph.nodes),
        expected=counts,
        matched=matched,
        missing=missing,
        extra=extra,
        missing_geometry=sorted(prov - have),
        extra_geometry=sorted(have - prov),
        missing_coasts=sorted(set(graph.coast_nodes) - spec_coasts),
        extra_coasts=sorted(spec_coasts - set(graph.coast_nodes)),
        short_contacts=short,
        links=link_lines,
        redundant_links=redundant,
        split_provinces=split,
        enclaves=locked,
    )
    return res, adj
