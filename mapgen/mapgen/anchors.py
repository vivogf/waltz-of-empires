"""Anchors: unit (pole of inaccessibility), coast-node units, SC markers, dislodged units, labels."""
from __future__ import annotations

import math

import shapely
from shapely.geometry import Point
from shapely.ops import nearest_points

from mapgen.geometry import polys

MIC_TOL = 0.25  # map units
SC_MARGIN = 4.0  # SC marker keeps this distance from the border
SC_MIN_SEP = 23.0  # SC marker keeps this distance from the unit anchor (the unit token would hide it)
COAST_MIN_SEP = 40.0  # sibling coast anchors (stp/nc, stp/sc) keep at least this distance
COAST_INSET = 6.0  # a moved coast anchor sits this far inside its coast
COAST_RADIUS = 30.0  # coast anchors are searched within this distance of their coastline


def inscribed(g) -> tuple[Point, float]:
    """Centre and radius of the largest inscribed circle over all parts (pole of inaccessibility)."""
    best = None
    for p in polys(g):
        line = shapely.maximum_inscribed_circle(p, MIC_TOL)
        c, r = Point(line.coords[0]), line.length
        if best is None or r > best[1] + 1e-9:
            best = (c, r)
    return best


def _r1(p: Point) -> list[float]:
    return [round(p.x, 1) + 0.0, round(p.y, 1) + 0.0]


def _first_inside(g, centre: Point, dist: float, start_angle: float, margin: float) -> Point | None:
    """First point at `dist` from centre that lies `margin` inside g, scanning angles around start_angle."""
    inner = g.buffer(-margin)
    for k in range(24):
        step = (k + 1) // 2 * (1 if k % 2 else -1)
        a = start_angle + step * math.pi / 12
        q = Point(centre.x + dist * math.cos(a), centre.y + dist * math.sin(a))
        if inner.contains(q):
            return q
    return None

def coast_anchor(parent_geom, coastline, unit: Point) -> Point:
    """A point inside the parent near the middle of its longest coastline piece on the part that holds the parent's
    unit anchor (the mainland: Corsica's shore is longer than par/sc's Provence coast but is not where it is)."""
    main = min(polys(parent_geom), key=lambda g: (g.distance(unit), -g.area))
    comps = sorted(shapely.get_parts(shapely.line_merge(coastline)), key=lambda l: (main.distance(l) > 1.0, -l.length))
    mid = comps[0].interpolate(0.5, normalized=True)
    region = parent_geom.intersection(mid.buffer(COAST_RADIUS))
    c, _ = inscribed(region)
    return c


def exclusive_neighbours(graph, n: str, sib: str) -> list[str]:
    """Provinces a coast node borders that its sibling coast does not."""
    return sorted({graph.nodes[m]["province"] for m in graph.neighbours(n)} - {graph.nodes[m]["province"] for m in graph.neighbours(sib)})


def coasts_ok(unit: dict, sibs: list[str], graph, geoms: dict) -> bool:
    """Sibling coast anchors are COAST_MIN_SEP apart and each is nearer than its sibling to what only it borders."""
    for a in sibs:
        for b in sibs:
            if a == b:
                continue
            if unit[a].distance(unit[b]) < COAST_MIN_SEP:
                return False
            excl = exclusive_neighbours(graph, a, b)
            if excl:
                t = shapely.union_all([geoms[e] for e in excl])
                if not t.distance(unit[a]) < t.distance(unit[b]):
                    return False
    return True


def coast_anchor_far(parent_geom, coastline, other_coasts, parent_radius: float) -> Point:
    """A point just inside the parent on this coast, as far as possible from the sibling coasts."""
    inset = min(COAST_INSET, 0.5 * parent_radius)
    inner = parent_geom.buffer(-inset)
    if inner.is_empty:
        inner = parent_geom.buffer(-0.25 * inset)
    best, best_d = None, -1.0
    for comp in sorted(shapely.get_parts(shapely.line_merge(coastline)), key=lambda l: (-l.length, l.bounds)):
        for i in range(41):
            q = nearest_points(inner, comp.interpolate(i / 40, normalized=True))[0]
            d = q.distance(other_coasts) if not other_coasts.is_empty else 0.0
            if d > best_d + 1e-9:
                best, best_d = q, d
    return Point(round(best.x, 1), round(best.y, 1)) if best is not None else coastline.centroid


def _coast_candidates(parent_geom, coastline, parent_radius: float) -> list[Point]:
    inset = min(COAST_INSET, 0.5 * parent_radius)
    inner = parent_geom.buffer(-inset)
    if inner.is_empty:
        inner = parent_geom.buffer(-0.25 * inset)
    out = []
    for comp in sorted(shapely.get_parts(shapely.line_merge(coastline)), key=lambda l: (-l.length, l.bounds)):
        for i in range(41):
            q = nearest_points(inner, comp.interpolate(i / 40, normalized=True))[0]
            out.append(Point(round(q.x, 1), round(q.y, 1)))
    return out


def coast_pair(geoms: dict, parent: str, sibs: list[str], coastlines: dict, parent_radius: float, graph) -> tuple[Point, Point]:
    """Anchors for the two coasts of a narrow province: points just inside each coast, as far apart as possible
    while each stays nearer than the other to the provinces only its coast borders."""
    a, b = sibs
    ca = _coast_candidates(geoms[parent], coastlines[a], parent_radius)
    cb = _coast_candidates(geoms[parent], coastlines[b], parent_radius)
    ea, eb = exclusive_neighbours(graph, a, b), exclusive_neighbours(graph, b, a)
    ta = shapely.union_all([geoms[e] for e in ea]) if ea else None
    tb = shapely.union_all([geoms[e] for e in eb]) if eb else None
    da_a = [ta.distance(q) if ta is not None else 0.0 for q in ca]
    da_b = [ta.distance(q) if ta is not None else 1.0 for q in cb]
    db_b = [tb.distance(q) if tb is not None else 0.0 for q in cb]
    db_a = [tb.distance(q) if tb is not None else 1.0 for q in ca]
    best, fallback = None, None
    for i, qa in enumerate(ca):
        for j, qb in enumerate(cb):
            d = qa.distance(qb)
            if fallback is None or d > fallback[0] + 1e-9:
                fallback = (d, qa, qb)
            if da_a[i] < da_b[j] and db_b[j] < db_a[i] and (best is None or d > best[0] + 1e-9):
                best = (d, qa, qb)
    _, qa, qb = best or fallback
    return qa, qb


def coast_anchor_apart(parent_geom, coastline, placed: list[Point], parent_radius: float, graph, geoms, n, sib, sib_at) -> Point:
    """A point just inside the parent on this coast, as far as possible from the sibling anchors already placed,
    among the points nearer than the sibling's anchor to the provinces only this coast borders."""
    excl = exclusive_neighbours(graph, n, sib)
    target = shapely.union_all([geoms[e] for e in excl]) if excl else None
    best, best_d = None, -1.0
    for q in _coast_candidates(parent_geom, coastline, parent_radius):
        if target is not None and not target.distance(q) < target.distance(sib_at):
            continue
        d = min(q.distance(a) for a in placed)
        if d > best_d + 1e-9:
            best, best_d = q, d
    return best if best is not None else coast_anchor_far(parent_geom, coastline, shapely.union_all(placed), parent_radius)


def _inside_candidates(g, radius: float, n: int = 24) -> list[Point]:
    """Grid points (n x n over the bounds) a little inside g, in a fixed order."""
    inset = min(COAST_INSET, 0.5 * radius)
    inner = g.buffer(-inset)
    if inner.is_empty:
        inner = g.buffer(-0.25 * inset)
    x0, y0, x1, y1 = inner.bounds
    step = max(x1 - x0, y1 - y0) / n
    pts = (Point(round(x0 + i * step, 1), round(y0 + j * step, 1)) for i in range(n + 1) for j in range(n + 1))
    return [q for q in pts if inner.contains(q)]


def separate(unit: dict, geoms: dict, graph, coastlines: dict, radius: dict, token: float, rounds: int = 3,
             fixed: frozenset = frozenset()) -> list:
    """Move unit anchors until no two of different provinces are closer than `token` (the app's unit token at
    4x), so two units in neighbouring provinces never cover each other. For each pair that is too close, one of
    the two moves: to the candidate (inside its province, or just inside its coast for a coast node, keeping the
    sibling-coast rule) that is clear of every other province's anchor by `token`, nearest to where it was; if
    none is, to the clearest one. Nodes in `fixed` never move. Deterministic. Returns the moves made
    [(node, old, new)]."""
    prov = {n: graph.nodes[n]["province"] for n in unit}
    sibs = {}
    for n in graph.coast_nodes:
        sibs.setdefault(prov[n], []).append(n)

    def clearance(n, q):
        return min((q.distance(unit[m]) for m in sorted(unit) if prov[m] != prov[n]), default=math.inf)

    def candidates(n):
        # stay on the part that holds the anchor: a unit is not moved onto an island (Corsica for par/sc)
        p = prov[n]
        part = min(polys(geoms[p]), key=lambda g: (g.distance(unit[n]), -g.area))
        if n == p:
            return _inside_candidates(part, radius[p])
        return [q for q in _coast_candidates(geoms[p], coastlines[n], radius[p]) if part.distance(q) < 1e-6]

    moves = []
    for _ in range(rounds):
        names = sorted(unit)
        bad = sorted((unit[a].distance(unit[b]), a, b) for i, a in enumerate(names) for b in names[i + 1:]
                     if prov[a] != prov[b] and unit[a].distance(unit[b]) < token)
        if not bad:
            break
        for _, a, b in bad:
            if unit[a].distance(unit[b]) >= token:
                continue
            best = None
            for n in (a, b):
                if n in fixed:
                    continue
                was = unit[n]
                now = min(clearance(n, was), token)
                coast_rule = n != prov[n] and coasts_ok(unit, sibs[prov[n]], graph, geoms)
                for q in candidates(n):
                    c = min(clearance(n, q), token)
                    if c <= now + 1e-9:
                        continue
                    if coast_rule:
                        unit[n] = q
                        ok = coasts_ok(unit, sibs[prov[n]], graph, geoms)
                        unit[n] = was
                        if not ok:
                            continue
                    score = (c, -q.distance(was))
                    if best is None or score > best[0]:
                        best = (score, n, q)
            if best is not None:
                _, n, q = best
                moves.append((n, unit[n], q))
                unit[n] = q
    return moves


def clear_labels(doc: dict, geoms: dict, graph, coastlines: dict, radius: dict, city: dict, token: float, rounds: int = 3,
                 fixed: frozenset = frozenset()) -> list:
    """Move unit anchors where a label footprint (labels.footprint, after labels.spread) still lies under the
    token of another province's unit: a small province whose label overflows into a neighbour (coldwar alb under
    grc, nko under seo). For each such case the foreign anchor or one of the label's own anchors moves to the
    candidate (as in separate: inside its part, on its coast for a coast node) that most reduces the label trouble
    around it (footprints under foreign tokens plus footprint overlaps), nearest to where it was, keeping the rules
    the anchors meet: tokens of different provinces `token` apart, the sibling-coast rule and the SC marker
    SC_MIN_SEP from its unit anchor. Nodes in `fixed` never move. Updates doc["anchors"] (unit, sc, dislodged) in
    place and returns the moves [(node, old, new)]."""
    from mapgen import labels as labels_mod

    anc = doc["anchors"]
    unit = {k: Point(v) for k, v in anc["unit"].items()}
    prov = {n: graph.nodes[n]["province"] for n in unit}
    sibs = {}
    for n in graph.coast_nodes:
        sibs.setdefault(prov[n], []).append(n)
    provs = {p["id"]: p for p in doc["provinces"]}
    r_tok = token / 2

    def fp(i):
        return labels_mod.footprint(doc, provs[i])

    def trouble(ids, fps) -> float:
        """Label trouble of the provinces `ids`: their footprints under foreign tokens, and their overlaps with
        every other footprint (each pair once)."""
        total = 0.0
        for i in ids:
            f = fps[i]
            for m in sorted(unit):
                if prov[m] != i and unit[m].distance(f) < r_tok:
                    total += f.intersection(unit[m].buffer(r_tok, quad_segs=8)).area
            for j in sorted(fps):
                if j != i and (j not in ids or j > i) and fps[j].distance(f) == 0:
                    total += f.intersection(fps[j]).area
        return total

    def clearance(n, q):
        return min((q.distance(unit[m]) for m in sorted(unit) if prov[m] != prov[n]), default=math.inf)

    def part_of(n):
        return min(polys(geoms[prov[n]]), key=lambda g: (g.distance(unit[n]), -g.area))

    def candidates(n):
        p, part = prov[n], part_of(n)
        if n == p:
            return _inside_candidates(part, radius[p])
        return [q for q in _coast_candidates(geoms[p], coastlines[n], radius[p]) if part.distance(q) < 1e-6]

    def put(n, q):
        """Set the unit anchor of n, with the SC marker and the dislodged anchor that follow it."""
        p = prov[n]
        unit[n] = q
        anc["unit"][n] = _r1(q)
        if n == p and p in anc["sc"]:
            anc["sc"][p] = _r1(sc_anchor(geoms[p], q, city[p]))
        r = radius.get(n, radius[p])
        anc["dislodged"][n] = _r1(offset_anchor(geoms[p], q, min(0.6 * r, 12.0), -math.pi / 4))

    def sc_ok(n):
        p = prov[n]
        if n != p or p not in anc["sc"]:
            return True
        room = not geoms[p].buffer(-1.0).difference(unit[n].buffer(SC_MIN_SEP + 2)).is_empty
        return not room or Point(anc["sc"][p]).distance(unit[n]) >= SC_MIN_SEP - 0.1

    reach = token + max(labels_mod.label_box(doc, p).length / 2 for p in provs.values())
    moves = []
    for _ in range(rounds):
        cases = sorted((-ov, i, n) for i, n, ov in labels_mod.under_tokens(doc))
        if not cases:
            break
        moved = False
        done = set()
        for _, i, n in cases:
            if (i, n) in done:
                continue
            done.add((i, n))
            fps0 = {j: fp(j) for j in provs}
            best = None
            for m in [n] + sorted(k for k in unit if prov[k] == i):
                if m in fixed:
                    continue
                p = prov[m]
                was = unit[m]
                saved = (anc["unit"][m], anc["sc"].get(p), anc["dislodged"][m])
                zone = part_of(m).buffer(reach)
                near = sorted({p, i} | {j for j in provs if fps0[j].intersects(zone)})
                before = trouble(near, fps0)
                if before <= 0:
                    continue
                coast_rule = m != p and coasts_ok(unit, sibs[p], graph, geoms)
                for q in candidates(m):
                    if clearance(m, q) < token:
                        continue
                    put(m, q)
                    if (coast_rule and not coasts_ok(unit, sibs[p], graph, geoms)) or not sc_ok(m):
                        continue
                    fps = dict(fps0)
                    fps[p] = fp(p)
                    score = (trouble(near, fps) - before, q.distance(was))
                    if score[0] < -1e-6 and (best is None or score < best[0]):
                        best = (score, m, q)
                unit[m] = was
                anc["unit"][m] = saved[0]
                if saved[1] is not None:
                    anc["sc"][p] = saved[1]
                anc["dislodged"][m] = saved[2]
            if best is not None:
                _, m, q = best
                moves.append((m, unit[m], q))
                put(m, q)
                moved = True
        if not moved:
            break
    return moves


def place_markers(doc: dict, grounds: dict, grid: int = 32, rounds: int = 4, avoid: dict | None = None) -> list:
    """Move supply-centre markers so that at zoom 1, where the app draws them largest, no two markers cover each
    other (labels.marker_overlaps) and each stands clear of its province's border, coasts and lakes wherever the
    province has room (labels.marker_room, labels.markers_off_ground), keeping SC_MIN_SEP from its unit anchors.
    Only markers that break a rule move: to the grid point of their room (or, with no room, of their ground, as
    far inside as it gets) that is clear of the other markers, nearest to where the marker stood. `avoid`
    (sc -> geometry, e.g. the power names drawn over it) is a further area its marker must leave. Deterministic.
    Updates doc["anchors"]["sc"] in place and returns the moves [(sc, old, new)]."""
    from mapgen import labels as labels_mod

    sc = doc["anchors"]["sc"]
    r = labels_mod.marker_radius(doc, 1.0)
    sep = 2 * r
    base = {s: Point(*doc["anchors"]["unit"][s]) for s in sc}
    rooms = {s: labels_mod.marker_room(doc, s, grounds[s]) for s in sorted(sc)}
    avoid = avoid or {}
    for s, g in sorted(avoid.items()):
        rooms[s] = rooms[s].difference(g.buffer(r, quad_segs=8))

    def crowd(s, q) -> float:
        return sum(max(0.0, sep - q.distance(Point(*sc[t]))) for t in sorted(sc) if t != s)

    def off(s, q) -> float:
        return q.buffer(r, quad_segs=8).difference(grounds[s]).area

    def hidden(s, q) -> float:
        return q.buffer(r, quad_segs=8).intersection(avoid[s]).area if s in avoid else 0.0

    def bad(s) -> bool:
        q = Point(*sc[s])
        return crowd(s, q) > 0 or (not rooms[s].is_empty and off(s, q) > 1e-6) or hidden(s, q) > 1e-6

    def candidates(s):
        region = rooms[s]
        if region.is_empty:
            region = grounds[s].buffer(-1.0).difference(base[s].buffer(SC_MIN_SEP, quad_segs=8))
        if region.is_empty:
            return []
        x0, y0, x1, y1 = region.bounds
        step = max(x1 - x0, y1 - y0, 1e-6) / grid
        pts = (Point(round(x0 + i * step, 1), round(y0 + j * step, 1)) for i in range(grid + 1) for j in range(grid + 1))
        rep = region.representative_point()
        return [q for q in pts if region.contains(q)] + [Point(round(rep.x, 1), round(rep.y, 1))]

    moves = []
    for _ in range(rounds):
        todo = [s for s in sorted(sc) if bad(s)]
        if not todo:
            break
        moved = False
        for s in todo:
            if not bad(s):
                continue
            was = Point(*sc[s])
            best = ((crowd(s, was), hidden(s, was), off(s, was)), 0.0, was)
            for q in candidates(s):
                score = ((crowd(s, q), hidden(s, q), off(s, q)), q.distance(was))
                if score < best[:2]:
                    best = (*score, q)
            if best[2] is not was:
                sc[s] = _r1(best[2])
                moves.append((s, was, best[2]))
                moved = True
        if not moved:
            break
    return moves


def sc_anchor(g, unit: Point, city: Point) -> Point:
    inner = g.buffer(-SC_MARGIN)
    if inner.is_empty:
        inner = g.buffer(-1.0)
    q = city if inner.contains(city) else nearest_points(inner, city)[0]
    if q.distance(unit) >= SC_MIN_SEP and g.contains(q):
        return q
    ang = math.atan2(city.y - unit.y, city.x - unit.x) if city.distance(unit) > 1e-6 else math.pi / 4
    for dist in (SC_MIN_SEP + 2, SC_MIN_SEP, SC_MIN_SEP * 0.75, SC_MIN_SEP * 0.5):
        r = _first_inside(g, unit, dist, ang, 1.0)
        if r is not None:
            return r
    return unit


def offset_anchor(g, base: Point, dist: float, angle: float) -> Point:
    for d in (dist, dist * 0.75, dist * 0.5, dist * 0.3):
        r = _first_inside(g, base, d, angle, 1.0)
        if r is not None:
            return r
    return base


def label(g, unit: Point, radius: float, fixed: dict | None = None) -> dict:
    if fixed:
        out = {"x": float(fixed["x"]), "y": float(fixed["y"]), "angle": int(fixed.get("angle", 0))}
        if fixed.get("short"):
            out["short"] = True
        return out
    big = max(polys(g), key=lambda p: p.area)
    rr = big.minimum_rotated_rectangle
    xs = list(rr.exterior.coords)
    e1 = (xs[1][0] - xs[0][0], xs[1][1] - xs[0][1])
    e2 = (xs[2][0] - xs[1][0], xs[2][1] - xs[1][1])
    l1, l2 = math.hypot(*e1), math.hypot(*e2)
    long_e, ratio = (e1, l1 / max(l2, 1e-9)) if l1 >= l2 else (e2, l2 / max(l1, 1e-9))
    angle = 0
    if ratio >= 1.8:
        a = math.degrees(math.atan2(long_e[1], long_e[0]))
        while a > 90:
            a -= 180
        while a <= -90:
            a += 180
        angle = int(round(max(-35.0, min(35.0, a))))
    pt = offset_anchor(g, unit, min(0.55 * radius, 14.0), math.pi / 2)
    return {"x": round(pt.x, 1) + 0.0, "y": round(pt.y, 1) + 0.0, "angle": angle}


def compute(geoms: dict, graph, coastlines: dict, city: dict[str, Point], labels_fixed: dict, token: float | None = None,
            units_fixed: dict | None = None) -> dict:
    """Return anchors {unit, sc, dislodged} and labels for the graph's nodes. token: the app's unit token in map
    units at 4x (labels.token_units); unit anchors of different provinces are kept that far apart. units_fixed:
    node -> {x, y} unit anchors placed as given and never moved by separate."""
    unit, sc, dis, labels, radius = {}, {}, {}, {}, {}
    for p in graph.provinces:
        c, r = inscribed(geoms[p])
        unit[p], radius[p] = c, r
    for n in graph.coast_nodes:
        parent = graph.nodes[n]["province"]
        unit[n] = coast_anchor(geoms[parent], coastlines[n], unit[parent])
    for p in sorted({graph.nodes[n]["province"] for n in graph.coast_nodes}):
        sibs = [n for n in graph.coast_nodes if graph.nodes[n]["province"] == p]
        if not coasts_ok(unit, sibs, graph, geoms):
            # narrow two-coast provinces (Central America, Korea): the default anchors crowd the middle
            if len(sibs) == 2:
                unit[sibs[0]], unit[sibs[1]] = coast_pair(geoms, p, sibs, coastlines, radius[p], graph)
            else:
                first, rest = sibs[0], sibs[1:]
                others = shapely.union_all([coastlines[s] for s in rest])
                unit[first] = coast_anchor_far(geoms[p], coastlines[first], others, radius[p])
                for n in rest:
                    unit[n] = coast_anchor_apart(geoms[p], coastlines[n], [unit[s] for s in sibs if s != n],
                                                 radius[p], graph, geoms, n, first, unit[first])
    fixed = {n: Point(float(v["x"]), float(v["y"])) for n, v in sorted((units_fixed or {}).items())}
    unknown = sorted(set(fixed) - set(unit))
    if unknown:
        raise ValueError(f"spec.units: unknown nodes {unknown}")
    unit.update(fixed)
    if token:
        separate(unit, geoms, graph, coastlines, radius, token, fixed=frozenset(fixed))

    for p in graph.provinces:
        if graph.nodes[p]["sc"]:
            sc[p] = sc_anchor(geoms[p], unit[p], city[p])
    for n in sorted(unit):
        g = geoms[graph.nodes[n]["province"]]
        r = radius.get(n, radius[graph.nodes[n]["province"]])
        dis[n] = offset_anchor(g, unit[n], min(0.6 * r, 12.0), -math.pi / 4)
    for p in graph.provinces:
        labels[p] = label(geoms[p], unit[p], radius[p], labels_fixed.get(p))
    return {
        "unit": {k: _r1(v) for k, v in sorted(unit.items())},
        "sc": {k: _r1(v) for k, v in sorted(sc.items())},
        "dislodged": {k: _r1(v) for k, v in sorted(dis.items())},
        "labels": labels,
        "radius": radius,
    }
