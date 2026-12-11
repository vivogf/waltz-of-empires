"""Opt-in fixed unit anchors (spec `units`) stay where the spec puts them; without them nothing changes."""
import pytest
import shapely
from shapely.geometry import Point, box

from mapgen import anchors, labels, spec
from mapgen.graph import Graph


def two_squares():
    geoms = {"a": box(0, 0, 100, 100), "b": box(100, 0, 200, 100)}
    graph = Graph("units-test", {p: {"province": p, "kind": "land", "sc": False, "name": p} for p in geoms}, {}, [], {})
    city = {p: g.centroid for p, g in geoms.items()}
    return geoms, graph, city


def base_spec(**extra):
    d = {"variant": "units-test", "projection": "EPSG:3857",
         "extent": {"xmin": 0, "ymin": 0, "xmax": 1, "ymax": 1}, "width": 10, "simplify_km": 0,
         "min_island_km2": 0, "island_attach_km": 0, "verify": {"min_shared_border": 1}, "seeds": {},
         "tiles": {}, "powers": {}, "attribution": []}
    d.update(extra)
    return spec.from_dict(d)


def test_spec_units_default_to_empty_and_parse_map_units():
    assert base_spec().units == {}
    sp = base_spec(units={"nyc": {"x": 3066, "y": 1547.5}})
    assert sp.units == {"nyc": {"x": 3066.0, "y": 1547.5}}


def test_fixed_unit_is_placed_and_kept_by_separate():
    geoms, graph, city = two_squares()
    free = anchors.compute(geoms, graph, {}, city, {}, 80.0)
    fixed = anchors.compute(geoms, graph, {}, city, {}, 80.0, {"a": {"x": 90.0, "y": 50.0}})
    assert fixed["unit"]["a"] == [90.0, 50.0]
    assert Point(fixed["unit"]["b"]).distance(Point(90, 50)) >= 80.0
    assert free["unit"]["a"] != [90.0, 50.0]


def test_no_fixed_units_matches_the_default_call():
    geoms, graph, city = two_squares()
    assert anchors.compute(geoms, graph, {}, city, {}, 80.0) == anchors.compute(geoms, graph, {}, city, {}, 80.0, {})


def test_unknown_fixed_unit_fails():
    geoms, graph, city = two_squares()
    with pytest.raises(ValueError, match="zzz"):
        anchors.compute(geoms, graph, {}, city, {}, 80.0, {"zzz": {"x": 1.0, "y": 1.0}})


def label_under_token_doc():
    geoms, graph, city = two_squares()
    doc = {"width": 4096, "height": 2048,
           "provinces": [{"id": p, "kind": "land", "name": p, "label": {"x": 95.0, "y": 50.0, "angle": 0} if p == "a" else {"x": 150.0, "y": 80.0, "angle": 0}} for p in ("a", "b")],
           "anchors": {"unit": {"a": [20.0, 20.0], "b": [110.0, 50.0]}, "sc": {}, "dislodged": {"a": [20.0, 20.0], "b": [110.0, 50.0]}}}
    token = labels.token_units(doc)
    radius = {"a": 50.0, "b": 50.0}
    return doc, geoms, graph, city, token, radius


def test_clear_labels_does_not_move_fixed_units():
    doc, geoms, graph, city, token, radius = label_under_token_doc()
    assert labels.under_tokens(doc)
    assert anchors.clear_labels(doc, geoms, graph, {}, radius, city, token, fixed=frozenset({"a", "b"})) == []
    assert doc["anchors"]["unit"] == {"a": [20.0, 20.0], "b": [110.0, 50.0]}


def test_clear_labels_without_fixed_units_still_moves():
    doc, geoms, graph, city, token, radius = label_under_token_doc()
    assert anchors.clear_labels(doc, geoms, graph, {}, radius, city, token)
