"""Political paint follows the baker's land, not intentionally owned strait water."""
import hashlib
import json

import shapely
from shapely.geometry import Point

from mapgen import export, land, paths


def test_owned_water_is_selectable_not_painted(built):
    mask = land.tile_land(built.frame, built.graph, built.geoms).land
    provinces = {p["id"]: p for p in built.doc["provinces"]}
    for name, point in (("den", Point(1655, 1863)), ("con", Point(2695, 3113))):
        assert built.geoms[name].covers(point)
        assert not mask.covers(point)
        assert "paintPath" in provinces[name]
        paint = export.decode(provinces[name]["paintPath"])
        assert not paint.covers(point)


def test_paint_stays_within_coast_rounding_tolerance(built):
    mask = land.tile_land(built.frame, built.graph, built.geoms).land
    for p in built.doc["provinces"]:
        if "paintPath" in p:
            paint = export.decode(p["paintPath"])
            assert paint.is_empty or paint.is_valid, p["id"]
            # Integer encoding and bounded paint simplification stay below 3px at 4x.
            assert paint.difference(mask.buffer(2)).area < 0.01, p["id"]


def test_logical_asset_unchanged(built):
    old = json.loads((paths.export_dir("classical") / "map.json").read_text())
    for p in old["provinces"]:
        p.pop("paintPath", None)
    current = json.loads(built.text)
    for p in current["provinces"]:
        p.pop("paintPath", None)
    assert current == old
    # Pin the logical document after the approved cly/tri spec corrections.
    assert hashlib.sha256(json.dumps(current, ensure_ascii=False, separators=(",", ":")).encode()).hexdigest() == \
        "053a0b134eeddcd1ba98a63f232ed503f607c71e9affa2672bc29b79acaa388d"


def test_paint_is_optional_and_explicit_empty(built):
    kwargs = dict(spec=built.spec, frame=built.frame, graph=built.graph,
                  geoms=built.geoms, anchors=built.anchors, min_shared=built.spec.min_shared)
    legacy = export.build_map_json(**kwargs)
    assert all("paintPath" not in p for p in legacy["provinces"])
    painted = export.build_map_json(**kwargs, paint_geoms={"con": shapely.Polygon()})
    assert next(p for p in painted["provinces"] if p["id"] == "con")["paintPath"] == ""
    assert next(p for p in painted["provinces"] if p["id"] == "aeg").get("paintPath") is None


def test_omitted_paint_has_no_out_of_tolerance_coast(built):
    """Avoid duplicating the already aligned coast geometry within the 25k budget."""
    mask = land.tile_land(built.frame, built.graph, built.geoms).land
    sea = shapely.union_all([built.geoms[p] for p in built.graph.provinces if built.graph.is_sea(p)])
    for p in built.doc["provinces"]:
        if p["kind"] == "sea":
            assert "paintPath" not in p
        elif "paintPath" not in p:
            coast = built.geoms[p["id"]].boundary.intersection(sea.boundary)
            assert coast.difference(mask.buffer(3)).is_empty, p["id"]


def test_no_tiles_never_loads_elevation(monkeypatch):
    from mapgen import build, fetch

    original = fetch.ensure

    def without_etopo(name):
        assert not name.startswith("etopo"), name
        return original(name)

    monkeypatch.setattr(fetch, "ensure", without_etopo)
    built = build.run("classical", do_export=False, with_tiles=False, log=lambda *a: None)
    assert built.verify.ok and built.stats["paint_vertices"] > 0
