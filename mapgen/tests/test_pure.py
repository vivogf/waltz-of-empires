"""The `pure` schematic map: seven territories, 21 roads (one per graph edge), procedural tiles."""
import inspect
import json

import pytest

from conftest import build_map
from mapgen import paths, schematic


@pytest.fixture(scope="module")
def pure():
    return build_map("pure")


def test_every_edge_is_one_road_and_no_road_crosses_a_territory(pure):
    sc = schematic.load(paths.spec_path("pure"))
    rd = schematic.roads(sc, pure.graph)
    assert len(rd) == 21 == len(pure.graph.edges)
    assert {(a, b) for a, b, _ in rd} == pure.graph.province_pairs()
    for a, b, line in rd:
        for c, g in pure.geoms.items():
            if c not in (a, b):
                assert line.distance(g) > 0.15 * sc.radius, (a, b, c)
    doc = json.loads((paths.export_dir("pure") / "map.json").read_text())
    assert sorted(map(tuple, doc["connections"])) == sorted(pure.graph.province_pairs())


def test_territories_are_apart(pure):
    ids = sorted(pure.geoms)
    for i, a in enumerate(ids):
        for b in ids[i + 1:]:
            assert pure.geoms[a].distance(pure.geoms[b]) > 100, (a, b)


def test_planted_missing_territory_fails(pure):
    geoms = {k: v for k, v in pure.geoms.items() if k != "vie"}
    res = schematic.verify(schematic.load(paths.spec_path("pure")), pure.graph, geoms)
    assert not res.ok and res.missing_geometry == ["vie"]
    assert "  MISSING geometry for node vie" in res.lines()


def test_committed_tiles_equal_fresh_bake(pure):
    sc = schematic.load(paths.spec_path("pure"))
    inp = schematic.bake_input(sc, pure.graph)
    d = paths.export_dir("pure") / "tiles"
    committed = {p.relative_to(d).as_posix(): p.read_bytes() for p in sorted(d.rglob("*.webp"))}
    fresh = {}
    for st in sorted(sc.tiles):
        fresh.update(schematic.pyramid(st, inp, sc.tiles[st]))
    assert sorted(committed) == sorted(fresh)
    assert [k for k in fresh if committed[k] != fresh[k]] == []


def test_bake_is_deterministic(pure):
    sc = schematic.load(paths.spec_path("pure"))
    inp = schematic.bake_input(sc, pure.graph)
    cfg = {"tileSize": 512, "scales": [0.1], "quality": 80}
    for st in ("A", "B"):
        assert schematic.pyramid(st, inp, cfg) == schematic.pyramid(st, inp, cfg), st


def test_no_text_and_no_geodata_in_the_schematic_bake():
    src = inspect.getsource(schematic)
    assert "ImageFont" not in src and ".text(" not in src
    for mod in ("fetch", "relief", "land", "geometry"):  # nothing geographic is read
        assert not hasattr(schematic, mod), mod
