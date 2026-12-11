"""Opt-in fixed labels (spec `labels_fixed`): labels.spread leaves the spec's labels where the spec puts them;
without it nothing changes."""
import copy

from shapely.geometry import box

from mapgen import labels, spec


def base_spec(**extra):
    d = {"variant": "labels-test", "projection": "EPSG:3857",
         "extent": {"xmin": 0, "ymin": 0, "xmax": 1, "ymax": 1}, "width": 10, "simplify_km": 0,
         "min_island_km2": 0, "island_attach_km": 0, "verify": {"min_shared_border": 1}, "seeds": {},
         "tiles": {}, "powers": {}, "attribution": []}
    d.update(extra)
    return spec.from_dict(d)


def test_spec_labels_fixed_defaults_to_false():
    assert base_spec().labels_fixed is False
    assert base_spec(labels_fixed=True).labels_fixed is True


def label_under_token():
    """Province a's label stands under b's unit token, with free room inside a to move to."""
    shapes = {"a": box(0, 0, 300, 300), "b": box(300, 0, 600, 300)}
    doc = {"width": 4096, "height": 2048, "powers": {},
           "provinces": [{"id": "a", "kind": "land", "name": "a", "label": {"x": 290.0, "y": 150.0, "angle": 0}},
                         {"id": "b", "kind": "land", "name": "b", "label": {"x": 450.0, "y": 250.0, "angle": 0}}],
           "anchors": {"unit": {"a": [60.0, 60.0], "b": [310.0, 150.0]}, "sc": {}, "dislodged": {}}}
    return doc, shapes


def test_spread_moves_a_label_under_a_token_by_default():
    doc, shapes = label_under_token()
    assert labels.under_tokens(doc)
    assert labels.spread(doc, shapes)["a"] != {"x": 290.0, "y": 150.0, "angle": 0}


def test_spread_keeps_a_fixed_label():
    doc, shapes = label_under_token()
    assert labels.spread(doc, shapes, keep=frozenset({"a"}))["a"] == {"x": 290.0, "y": 150.0, "angle": 0}


def test_spread_with_no_fixed_labels_matches_the_default_call():
    doc, shapes = label_under_token()
    assert labels.spread(copy.deepcopy(doc), shapes) == labels.spread(copy.deepcopy(doc), shapes, keep=frozenset())
