"""Anchors: inside their polygons, unit anchors are poles of inaccessibility, coast anchors on their coast."""
import shapely
from shapely.geometry import Point

from mapgen.geometry import polys


def _inscribed_radius(g):
    return max(shapely.maximum_inscribed_circle(p, 1.0).length for p in polys(g))


def test_unit_anchor_inside_own_polygon_only(doc, shapes, graph):
    unit = doc["anchors"]["unit"]
    bad = []
    for p in graph.provinces:
        pt = Point(unit[p])
        hits = [q for q, g in shapes.items() if g.contains(pt)]
        if hits != [p]:
            bad.append((p, hits))
    assert not bad


def test_unit_anchor_is_pole_of_inaccessibility(doc, shapes, graph):
    unit = doc["anchors"]["unit"]
    worst = []
    for p in graph.provinces:
        g = shapes[p]
        d = g.boundary.distance(Point(unit[p]))
        worst.append((d / _inscribed_radius(g), p))
    worst.sort()
    assert worst[0][0] >= 0.9, worst[:5]


def test_centroid_traps_are_avoided(doc, shapes):
    # Centroids of these provinces fall outside them; the anchors must not.
    for p in ("aeg", "nap", "rum"):
        assert shapes[p].contains(Point(doc["anchors"]["unit"][p]))


def test_coast_anchors_inside_parent(doc, shapes, graph):
    for n in graph.coast_nodes:
        parent = graph.nodes[n]["province"]
        assert shapes[parent].contains(Point(doc["anchors"]["unit"][n])), n


def test_coast_anchors_sit_on_their_own_coast(doc, shapes, graph):
    unit = doc["anchors"]["unit"]
    for a, b in [("stp/nc", "stp/sc"), ("spa/nc", "spa/sc"), ("bul/ec", "bul/sc")]:
        for x, sib in ((a, b), (b, a)):
            excl = sorted({graph.nodes[n]["province"] for n in graph.neighbours(x)} - {graph.nodes[n]["province"] for n in graph.neighbours(sib)})
            assert excl, x
            target = shapely.union_all([shapes[e] for e in excl])
            assert target.distance(Point(unit[x])) < target.distance(Point(unit[sib])), (x, excl)


def test_sc_anchors_inside(doc, shapes, graph):
    sc = doc["anchors"]["sc"]
    assert sorted(sc) == graph.scs
    for p, xy in sc.items():
        pt = Point(xy)
        assert shapes[p].contains(pt), p
        assert [q for q, g in shapes.items() if g.contains(pt)] == [p]


def test_dislodged_and_labels_inside(doc, shapes, graph):
    for n, xy in doc["anchors"]["dislodged"].items():
        assert shapes[graph.nodes[n]["province"]].contains(Point(xy)), n
    for p in doc["provinces"]:
        lb = p["label"]
        assert shapes[p["id"]].contains(Point(lb["x"], lb["y"])), p["id"]
        assert -90 < lb["angle"] <= 90
