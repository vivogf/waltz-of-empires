"""Opt-in navigable lakes affect logical geometry, not existing map defaults."""
import pytest
import shapefile
import shapely

from mapgen import geometry, spec
from mapgen.frame import Frame
from mapgen.graph import Graph


def lake_partition(tmp_path, monkeypatch, lakes):
    source = tmp_path / "lakes"
    with shapefile.Writer(str(source)) as writer:
        writer.field("name", "C")
        writer.field("featurecla", "C")
        writer.poly([[(-.1, -.1), (-.1, .1), (.1, .1), (.1, -.1), (-.1, -.1)]])
        writer.record("Test Lake", "Lake")
    from mapgen import fetch
    monkeypatch.setattr(fetch, "ensure", lambda name: source.with_suffix(".shp"))
    sp = spec.from_dict({
        "variant": "lake-test", "projection": "EPSG:3857",
        "extent": {"xmin": -20000, "ymin": -20000, "xmax": 20000, "ymax": 20000},
        "width": 400, "simplify_km": 0, "min_island_km2": 0, "island_attach_km": 0,
        "verify": {"min_shared_border": 1}, "seeds": {"bank": [[-.15, 0]], "lake": [[0, 0]]},
        "tiles": {}, "powers": {}, "attribution": [], "lakes": lakes,
    })
    frame = Frame.from_spec(sp)
    graph = Graph("lake-test", {
        p: {"province": p, "kind": kind, "sc": False, "name": p}
        for p, kind in (("bank", "land"), ("lake", "sea"))
    }, {}, [], {})
    return geometry.partition(sp, frame, graph, [
        geometry.Atom("test-land", "Test land", "Test", frame.rect())
    ]), frame


def test_opt_in_lake_is_removed_from_admin_land(tmp_path, monkeypatch):
    part, frame = lake_partition(tmp_path, monkeypatch, ["Test Lake"])
    expected = frame.polygon([(-.1, -.1), (-.1, .1), (.1, .1), (.1, -.1)])
    assert "lake" in part.raw
    assert part.raw["lake"].symmetric_difference(expected).area < .01
    assert part.raw["bank"].intersection(expected).area < .01
    assert shapely.union_all(list(part.raw.values())).equals(frame.rect())


def test_no_lakes_keeps_existing_land_unchanged(tmp_path, monkeypatch):
    part, frame = lake_partition(tmp_path, monkeypatch, [])
    assert set(part.raw) == {"bank"}
    assert part.raw["bank"].equals(frame.rect())


def test_unknown_lake_name_fails_instead_of_silently_omitting_it(tmp_path, monkeypatch):
    with pytest.raises(ValueError, match="Missing Lake"):
        lake_partition(tmp_path, monkeypatch, ["Missing Lake"])
