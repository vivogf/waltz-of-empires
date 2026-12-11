"""Tile pyramids A/B: shape vs map.json, valid WebP, size budget, determinism, islands drawn as land."""
import io
import math

import numpy as np
import pytest
from PIL import Image

from mapgen import build, paths, raster, styles, tiles

BUDGET = 2_750_000  # bytes, tiles A + B (approved ~2.5 MB + 10 %)
# Non-province islands (spec drop_land): Iceland, Corsica, Sardinia, Crete, Cyprus.
ISLANDS = {"iceland": (-18.5, 64.9), "corsica": (9.1, 42.1), "sardinia": (9.0, 40.0), "crete": (24.9, 35.25), "cyprus": (33.2, 35.1)}
OPEN_SEA = {"tys": (11.0, 39.5), "nat": (-20.0, 58.0)}


@pytest.fixture(scope="session")
def bake_inp(built):
    return build.bake_input(built.spec, built.frame, built.graph, built.geoms)


@pytest.fixture(scope="session")
def fresh_tiles(built, bake_inp):
    files = {}
    for st in sorted(built.spec.tiles):
        files.update(tiles.pyramid(st, bake_inp, built.frame.width, built.frame.height, built.spec.tiles[st]))
    return files


@pytest.fixture(scope="session")
def committed():
    d = paths.export_dir("classical") / "tiles"
    return {p.relative_to(d).as_posix(): p.read_bytes() for p in sorted(d.rglob("*")) if p.is_file()}


def _expected_names(doc):
    out = set()
    for st in ("A", "B"):
        for z, lv in enumerate(doc["tiles"][st]["levels"]):
            out |= {f"{st}/{z}/{x}_{y}.webp" for x in range(lv["cols"]) for y in range(lv["rows"])}
    return out


def test_levels_match_spec_and_limits(doc):
    w, h = doc["width"], doc["height"]
    for st, ratio in (("A", 4), ("B", 2)):
        t = doc["tiles"][st]
        assert t["tileSize"] == 512
        lv = t["levels"]
        for x in lv:
            assert x["cols"] == math.ceil(w * x["scale"] / 512) and x["rows"] == math.ceil(h * x["scale"] / 512)
        widths = [w * x["scale"] for x in lv]
        assert 960 <= min(widths) <= 1200
        assert max(widths) >= ratio * min(widths)


def test_committed_pyramid_complete_and_valid(doc, committed):
    assert set(committed) == _expected_names(doc)
    w, h = doc["width"], doc["height"]
    for rel, data in committed.items():
        st, z, name = rel.split("/")
        lv = doc["tiles"][st]["levels"][int(z)]
        lw, lh = raster.level_size(w, h, lv["scale"])
        x, y = (int(v) for v in name[:-5].split("_"))
        with Image.open(io.BytesIO(data)) as im:
            assert im.format == "WEBP", rel
            assert im.size == (min(512, lw - 512 * x), min(512, lh - 512 * y)), rel


def test_size_budget(committed):
    a = sum(len(v) for k, v in committed.items() if k.startswith("A/"))
    b = sum(len(v) for k, v in committed.items() if k.startswith("B/"))
    assert a + b <= BUDGET, (a, b)


def test_committed_tiles_equal_fresh_bake(committed, fresh_tiles):
    assert sorted(committed) == sorted(fresh_tiles)
    diff = [k for k in sorted(fresh_tiles) if committed[k] != fresh_tiles[k]]
    assert not diff, diff[:10]


def test_bake_is_deterministic(bake_inp, built):
    cfg = {"tileSize": 512, "scales": [0.1], "quality": 80}
    for st in ("A", "B"):
        one = tiles.pyramid(st, bake_inp, built.frame.width, built.frame.height, cfg)
        two = tiles.pyramid(st, bake_inp, built.frame.width, built.frame.height, cfg)
        assert one == two, st


def test_non_province_islands_are_land_but_not_provinces(built, bake_inp, shapes):
    fr = built.frame
    for name, ll in ISLANDS.items():
        pt = fr.point(*ll)
        assert bake_inp.land.land.contains(pt), name
        assert bake_inp.land.islands.contains(pt), name
        hit = [p for p, g in shapes.items() if g.contains(pt)]
        assert len(hit) == 1 and built.graph.is_sea(hit[0]), (name, hit)


def _pixel(fresh_tiles, doc, st, z, x, y):
    tx, ty = int(x) // 512, int(y) // 512
    with Image.open(io.BytesIO(fresh_tiles[f"{st}/{z}/{tx}_{ty}.webp"])) as im:
        return np.asarray(im.convert("RGB"), dtype=float)[int(y) % 512, int(x) % 512]


def test_islands_drawn_as_land_in_both_styles(built, doc, fresh_tiles):
    """At the largest level of each style, an island pixel differs clearly from nearby open sea."""
    fr = built.frame
    for st in ("A", "B"):
        z = len(doc["tiles"][st]["levels"]) - 1
        s = doc["tiles"][st]["levels"][z]["scale"]
        sea = [_pixel(fresh_tiles, doc, st, z, fr.point(*ll).x * s, fr.point(*ll).y * s) for ll in OPEN_SEA.values()]
        for name, ll in ISLANDS.items():
            p = fr.point(*ll)
            land = _pixel(fresh_tiles, doc, st, z, p.x * s, p.y * s)
            # land is warmer than sea: red minus blue is higher on every island than on any open-sea sample
            assert land[0] - land[2] > max(c[0] - c[2] for c in sea) + 20, (st, name, land, sea)


def test_bake_takes_no_politics_and_draws_no_text():
    """Political fill, borders, SC markers and labels are runtime-only: the bake input holds none of them,
    and the raster code never draws text."""
    import dataclasses
    import inspect

    from mapgen import land

    assert [f.name for f in dataclasses.fields(styles.BakeInput)] == ["frame", "land", "etopo", "seed", "graticule_deg", "rivers"]
    assert [f.name for f in dataclasses.fields(land.TileLand)] == ["land", "islands", "lakes", "shoals"]
    for mod in (styles, raster, tiles, land):
        src = inspect.getsource(mod)
        assert "ImageFont" not in src and ".text(" not in src, mod.__name__
