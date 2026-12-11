"""map.json v1 schema, path format, polygon validity, coverage, vertex budget, completeness."""
import re

import shapely
from shapely import STRtree

from mapgen import export

PATH_RE = re.compile(r"^(M-?\d+ -?\d+(l-?\d+ -?\d+)*z)+$")


def test_top_level_fields(doc):
    assert doc["version"] == 1
    assert doc["variant"] == "classical"
    assert isinstance(doc["width"], int) and doc["width"] > 0
    assert isinstance(doc["height"], int) and doc["height"] > 0
    assert doc["attribution"] and all(isinstance(a, str) and a for a in doc["attribution"])


def test_province_kinds_follow_graph(doc, graph):
    for p in doc["provinces"]:
        assert set(p) >= {"id", "kind", "path", "label"}
        assert p["kind"] == graph.kind(p["id"]), p["id"]
        assert p["kind"] in ("land", "coastal", "sea")
        assert set(p["label"]) == {"x", "y", "angle"}


def test_powers(doc, graph):
    pw = doc["powers"]
    assert list(pw) == graph.nations and len(pw) == 7
    cols = [v["color"] for v in pw.values()]
    assert all(re.fullmatch(r"#[0-9A-F]{6}", c) for c in cols)
    assert len(set(cols)) == 7
    pats = [v["pattern"] for v in pw.values()]
    assert len(set(pats)) == 7  # VAL-A11Y-007: one colour-blind pattern per power


def test_tiles_section(doc):
    for style in ("A", "B"):
        t = doc["tiles"][style]
        assert t["tileSize"] == 512 and t["levels"]
        for lv in t["levels"]:
            assert lv["cols"] == -(-int(doc["width"] * lv["scale"]) // 512)
            assert lv["rows"] == -(-round(doc["height"] * lv["scale"]) // 512)
    smallest = doc["width"] * doc["tiles"]["A"]["levels"][0]["scale"]
    assert 960 <= smallest <= 1200


def test_paths_are_integer_M_l_z(doc):
    for p in doc["provinces"] + doc["decor"]:
        assert PATH_RE.match(p["path"]), p["id"]


def test_polygons_valid_and_non_overlapping(shapes):
    ids = sorted(shapes)
    for i in ids:
        assert shapes[i].is_valid and not shapes[i].is_empty and shapes[i].area > 0, i
    tree = STRtree([shapes[i] for i in ids])
    bad = []
    for a_i, a in enumerate(ids):
        for b_i in tree.query(shapes[a]):
            if b_i > a_i:
                ov = shapes[a].intersection(shapes[ids[b_i]]).area
                if ov > 1.0:
                    bad.append((a, ids[b_i], ov))
    assert not bad


def test_coverage_has_no_gaps(doc, shapes):
    every = list(shapes.values()) + [export.decode(d["path"]) for d in doc["decor"]]
    total = shapely.union_all(every)
    frame = shapely.box(0, 0, doc["width"], doc["height"])
    assert frame.difference(total).area < 1.0


def test_vertex_budget(doc):
    total = sum(export.vertex_count(p["path"]) + export.vertex_count(p.get("paintPath", "")) for p in doc["provinces"])
    assert total <= 25000, total


def test_every_node_has_geometry_and_anchors(doc, graph):
    ids = [p["id"] for p in doc["provinces"]]
    assert len(ids) == len(set(ids)) == 75
    assert set(ids) == set(graph.provinces)
    assert set(doc["anchors"]["unit"]) == set(graph.nodes) and len(doc["anchors"]["unit"]) == 81
    assert set(doc["anchors"]["sc"]) == set(graph.scs) and len(graph.scs) == 34
    dis = set(doc["anchors"]["dislodged"])
    assert set(graph.provinces) <= dis <= set(graph.nodes)


def test_contact_matches_graph_adjacency(doc, shapes, graph):
    """Independent of verify.py: shared-border length from the decoded paths vs graph adjacency."""
    min_shared = doc["verify"]["minSharedBorder"]
    ids = sorted(shapes)
    tree = STRtree([shapes[i] for i in ids])
    touching = set()
    for a_i, a in enumerate(ids):
        for b_i in tree.query(shapes[a]):
            if b_i > a_i:
                b = ids[b_i]
                ln = shapely.intersection(shapes[a].boundary, shapes[b].boundary).length
                if ln >= min_shared:
                    touching.add((a, b))
                else:
                    assert ln == 0 or ln < min_shared
    assert touching == graph.province_pairs()


def test_encode_decode_roundtrip():
    sq = shapely.Polygon([(0, 0), (10, 0), (10, 10), (0, 10)], [[(2, 2), (2, 4), (4, 4), (4, 2)]])
    sq = shapely.orient_polygons(sq, exterior_cw=False)
    path = export.encode(sq)
    assert path.startswith("M0 0") and path.count("z") == 2
    assert export.decode(path).equals(sq)
