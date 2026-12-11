"""Completeness of the two large converted geographic maps."""
import json

import pytest

from mapgen import export, paths
from conftest import build_map, map_ids

EXPECTED = {
    "civilwar": (2, 161, 59, 19),
    "wwii": (5, 166, 74, 18),
}


@pytest.mark.parametrize("variant", EXPECTED)
def test_large_converted_maps_are_built(variant):
    assert paths.spec_path(variant).is_file()
    built = build_map(variant)
    assert built.verify.ok, "\n".join(built.verify.lines())
    graph = built.graph
    assert (len(graph.nations), len(graph.provinces), len(graph.scs), len(graph.coast_nodes)) == EXPECTED[variant]
    assert (paths.export_dir(variant) / "map.json").read_text() == built.text
    doc = built.doc
    assert sorted(p["id"] for p in doc["provinces"]) == graph.provinces
    assert set(doc["anchors"]["unit"]) == set(graph.nodes)
    assert set(doc["anchors"]["dislodged"]) == set(graph.nodes)
    assert set(doc["anchors"]["sc"]) == set(graph.scs)
    assert doc["attribution"]


@pytest.mark.parametrize("variant", EXPECTED)
def test_large_converted_tile_pyramids_are_complete(variant):
    dest = paths.export_dir(variant)
    doc = json.loads((dest / "map.json").read_text())
    assert set(doc["tiles"]) == {"A", "B"}
    want = {
        f"{style}/{z}/{x}_{y}.webp"
        for style in ("A", "B")
        for z, level in enumerate(doc["tiles"][style]["levels"])
        for x in range(level["cols"])
        for y in range(level["rows"])
    }
    got = {p.relative_to(dest / "tiles").as_posix(): p.stat().st_size
           for p in (dest / "tiles").rglob("*.webp")}
    assert set(got) == want
    assert sum(got.values()) <= 2_750_000


def test_civilwar_logical_and_paint_vertices_fit_the_classical_budget():
    """Classical's rule (architecture 5.1): province paths plus every non-null paintPath stay within 25 000
    vertices; decor paths are not counted."""
    doc = json.loads((paths.export_dir("civilwar") / "map.json").read_text())
    total = sum(export.vertex_count(p["path"]) + export.vertex_count(p.get("paintPath") or "") for p in doc["provinces"])
    assert total <= 25000, total

# map.json stores anchors to 0.1 map units; a point that rounding put just across its own border still counts as in
ANCHOR_ROUNDING = 0.1


def anchors_outside_own_province(doc: dict) -> dict[str, list[tuple[str, float]]]:
    """Label anchors and unit anchors (coast nodes: the parent province) that lie outside their own province's
    logical path, with the distance to it in map units. A province smaller than its own label (labels.small) may
    have the label stand within labels.outside_reach of it."""
    import shapely
    from shapely.geometry import Point
    from mapgen import labels as labels_mod

    geom = {p["id"]: shapely.make_valid(export.decode(p["path"])) for p in doc["provinces"]}

    def out(prov, x, y):
        return round(geom[prov].distance(Point(x, y)), 1)

    def label_out(p):
        d = out(p["id"], p["label"]["x"], p["label"]["y"])
        g = geom[p["id"]]
        if labels_mod.small(doc, p, g) and d <= labels_mod.outside_reach(doc, p, g):
            return 0.0
        return d

    labels = [(p["id"], label_out(p)) for p in doc["provinces"]]
    units = [(n, out(n.split("/")[0], *xy)) for n, xy in sorted(doc["anchors"]["unit"].items())]
    return {"labels": [x for x in labels if x[1] > ANCHOR_ROUNDING],
            "units": [x for x in units if x[1] > ANCHOR_ROUNDING]}


@pytest.mark.parametrize("variant", ["classical", *map_ids()])
def test_labels_and_units_stand_inside_their_own_province(variant):
    """A label or unit drawn over a neighbour or the sea reads as the wrong place (a New Jersey label out in the
    Atlantic, a Lake Erie label on the land south of the lake)."""
    doc = json.loads((paths.export_dir(variant) / "map.json").read_text())
    assert anchors_outside_own_province(doc) == {"labels": [], "units": []}
