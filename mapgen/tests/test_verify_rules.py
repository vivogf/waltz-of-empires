"""Verify rules added for the S6 maps: owned water and rivers as coast, sea-like provinces, junction links,
coast-to-coast fleet moves between two bicoastal provinces, river cuts, world-map seam, hand-drawn land.
Planted faults on the real maps must fail with the exact edge."""
import dataclasses

import pytest

import shapely
from shapely.geometry import LineString, Point, box

from conftest import build_map
from mapgen import build, geometry, graph as graph_mod, land
from mapgen.frame import Frame
from mapgen.verify import SPECK, Link, verify


def _graph(nodes: dict, edges: list) -> graph_mod.Graph:
    """nodes: id -> kind; edges: (a, b, flags)."""
    ns = {n: {"kind": k, "province": n.split("/")[0], "sc": False, "name": n} for n, k in nodes.items()}
    es = {}
    for a, b, fl in edges:
        es.setdefault(tuple(sorted((a, b))), set()).update(fl)
    return graph_mod.Graph("t", ns, {k: frozenset(v) for k, v in es.items()}, [], {})


# Two land squares side by side under a sea strip: a | b, sea s above both.
A, B, S = box(0, 10, 50, 60), box(50, 10, 100, 60), box(0, 0, 100, 10)


def test_land_border_reaching_the_sea_is_coastal():
    g = _graph({"a": "coastal", "b": "coastal", "s": "sea"}, [("a", "b", {"Land", "Sea"}), ("a", "s", {"Sea"}), ("b", "s", {"Sea"})])
    res, _ = verify({"a": A, "b": B, "s": S}, g, {}, 6)
    assert res.ok, res.lines()


def test_owned_water_makes_an_inland_border_coastal():
    g = _graph({"a": "coastal", "b": "land"}, [("a", "b", {"Land", "Sea"})])
    strait = box(45, 20, 55, 40)  # water given to a land province, lying across the a|b border
    without, _ = verify({"a": A, "b": B}, g, {}, 6)
    assert ("a", "b", "Sea") in without.missing
    res, _ = verify({"a": A, "b": B}, g, {}, 6, owned_water=strait)
    assert res.ok, res.lines()


def test_sea_like_province_has_fleet_only_borders():
    g = _graph({"a": "coastal", "b": "coastal"}, [("a", "b", {"Sea"})])
    plain, _ = verify({"a": A, "b": B}, g, {}, 6)
    assert ("a", "b", "Land") in plain.extra
    res, _ = verify({"a": A, "b": B}, g, {}, 6, sea_like=["b"])
    assert res.ok, res.lines()


def test_link_needs_the_two_provinces_to_meet_at_the_junction():
    far = box(53, 10, 100, 60)  # 3 units from a
    g = _graph({"a": "sea", "b": "sea"}, [("a", "b", {"Sea"})])
    ok, _ = verify({"a": A, "b": far}, g, {}, 6, links=[Link("a", "b", frozenset({"Sea"}), 4.0, "test")])
    assert ok.ok and any("link a-b" in ln for ln in ok.lines())
    bad, _ = verify({"a": A, "b": far}, g, {}, 6, links=[Link("a", "b", frozenset({"Sea"}), 2.0, "test")])
    assert not bad.ok and ("a", "b", "Sea") in bad.missing
    assert any("NOT applied" in ln for ln in bad.lines())


def test_link_between_provinces_that_already_share_a_border_fails():
    g = _graph({"a": "sea", "b": "sea"}, [("a", "b", {"Sea"})])
    res, _ = verify({"a": A, "b": B}, g, {}, 6, links=[Link("a", "b", frozenset({"Sea"}), 4.0, "test")])
    assert not res.ok and res.redundant_links == [("a", "b", 50.0)]
    assert any("REDUNDANT link a-b" in ln for ln in res.lines())


def test_province_in_several_substantial_parts_fails_unless_allowed():
    g = _graph({"a": "land", "b": "land"}, [("a", "b", {"Land"})])
    a_split = shapely.union_all([box(0, 10, 50, 60), box(200, 10, 205, 20)])  # second part 50 = 2 % of 2500
    res, _ = verify({"a": a_split, "b": B}, g, {}, 6, multipart=[])
    assert not res.ok and [p for p, _ in res.split_provinces] == ["a"]
    assert any(ln.startswith("  SPLIT province a: 2 parts") for ln in res.lines())
    allowed, _ = verify({"a": a_split, "b": B}, g, {}, 6, multipart=["a"])
    assert allowed.ok, allowed.lines()
    tiny = shapely.union_all([box(0, 10, 50, 60), box(200, 10, 202, 15)])  # 10 = 0.4 %: a speck, not a part
    ok, _ = verify({"a": tiny, "b": B}, g, {}, 6, multipart=[])
    assert ok.ok, ok.lines()


def test_border_between_two_bicoastal_provinces_links_matching_coasts():
    """a and b each have a north and a south coast; their border runs from sea n to sea s."""
    a, b = box(0, 10, 50, 60), box(50, 10, 100, 60)
    n, s = box(0, 60, 100, 70), box(0, 0, 100, 10)
    g = _graph({"a": "coastal", "a/nc": "coast", "a/sc": "coast", "b": "coastal", "b/nc": "coast", "b/sc": "coast", "n": "sea", "s": "sea"},
               [("a", "b", {"Land"}), ("a/nc", "b/nc", {"Sea"}), ("a/sc", "b/sc", {"Sea"}), ("a/nc", "n", {"Sea"}), ("a/sc", "s", {"Sea"}),
                ("b/nc", "n", {"Sea"}), ("b/sc", "s", {"Sea"}), ("a", "n", {"Sea"}), ("a", "s", {"Sea"}), ("b", "n", {"Sea"}), ("b", "s", {"Sea"})])
    coasts = {"a": {"a/nc": [Point(25, 60)], "a/sc": [Point(25, 10)]}, "b": {"b/nc": [Point(75, 60)], "b/sc": [Point(75, 10)]}}
    res, adj = verify({"a": a, "b": b, "n": n, "s": s}, g, coasts, 6)
    assert ("a/nc", "b/sc") not in adj.edges and ("a/sc", "b/nc") not in adj.edges
    assert res.ok, res.lines()


def test_river_cuts_an_admin_atom_into_its_banks():
    atom = geometry.Atom("x", "x", "t", box(0, 0, 100, 100))
    river = LineString([(50, -10), (50, 110)])
    out = geometry.split_by_rivers([atom], [river], {})
    assert len(out) == 2 and sorted(round(a.geom.area) for a in out) == [5000, 5000]
    assert geometry.split_by_rivers([atom], [river], {"x": "p"}) == [atom]  # forced atoms stay whole


def test_world_seam_puts_each_side_on_its_own_edge():
    fr = Frame("+proj=mill +lon_0=11 +datum=WGS84 +units=m", -20015109, -4464676, 20015109, 11674141, 4096, -169.0)
    island = box(-170.5, 63.0, -168.0, 64.0)  # crosses the seam meridian
    parts = list(shapely.get_parts(fr.project(island)))
    assert len(parts) == 2
    xs = sorted((p.bounds[0], p.bounds[2]) for p in parts)
    assert xs[0][0] < 1 and xs[0][1] < 20  # the part east of 169 W is at the left edge
    assert xs[1][1] > 4095 and xs[1][0] > 4070  # the part west of it is at the right edge


def test_graticule_is_cut_at_the_world_seam():
    """Style B draws parallels; on the world map each one is two pieces, one per map edge (no crash, no
    line across the whole map)."""
    from mapgen import styles

    fr = Frame("+proj=mill +lon_0=11 +datum=WGS84 +units=m", -20015109, -4464676, 20015109, 11674141, 4096, -169.0)
    k = 0.1
    size = (410, round(fr.height * k))
    lines = styles._graticule(fr, size, k, lambda px: px)
    assert lines.shape == (size[1], size[0]) and lines.max() > 0
    assert lines[:, :3].max() > 0 and lines[:, -3:].max() > 0


def test_trade_islands_are_land_in_geometry_and_tiles():
    b = build_map("northseawars")
    extra = geometry.extra_land_shape(b.spec, b.frame)
    assert not extra.is_empty
    for p in ("gra", "iro", "woo"):
        assert b.geoms[p].intersection(extra).area > 0.9 * b.geoms[p].area, p
    tl = land.tile_land(b.frame, b.graph, b.geoms, extra)
    assert tl.land.covers(extra) and tl.shoals.equals(extra)


def test_nile_is_cut_from_natural_earth_and_drawn_by_the_tiles():
    b = build_map("ancientmediterranean")
    cut = geometry.river_lines(b.spec, b.frame, "cut")
    drawn = geometry.river_lines(b.spec, b.frame, "draw")
    assert len(cut) == 1 and len(drawn) == 2  # the Nile cuts; the Nile and its two delta branches are drawn
    assert cut[0].length > 500  # map units, Cairo to the bottom edge
    # from Cairo to Aswan the river is the Memphis | Thebes border (simplification moves it by <= ~3 units)
    cairo, aswan = b.frame.point(31.25, 30.0), b.frame.point(32.9, 24.5)
    stretch = cut[0].intersection(box(0, cairo.y, b.frame.width, aswan.y))
    away = stretch.difference(b.geoms["mem"].boundary.intersection(b.geoms["the"].boundary).buffer(3.5))
    assert stretch.length > 400 and away.length < 0.1 * stretch.length, (stretch.length, away.length)
    assert len(build.bake_input(b.spec, b.frame, b.graph, b.geoms).rivers) == 2


def test_fetch_falls_back_to_a_mirror(tmp_path, monkeypatch):
    from mapgen import fetch

    src = fetch.SOURCES["ne_10m_land.zip"]
    tried = []

    def fake(url, dest):
        tried.append(url)
        if "naciscdn" in url:
            raise OSError("403")
        dest.write_bytes(b"x")

    monkeypatch.setattr(fetch, "_download", fake)
    fetch._download_any((src.url, *src.mirrors), tmp_path / "f")
    assert tried == [src.url, "https://naturalearth.s3.amazonaws.com/10m_physical/ne_10m_land.zip"]

    def refuse(url, dest):
        raise OSError("403")

    monkeypatch.setattr(fetch, "_download", refuse)
    with pytest.raises(OSError):
        fetch._download_any(("a", "b"), tmp_path / "g")


def test_hundred_planted_missing_strait_fails():
    """Without the Strait of Dover water London and Calais no longer touch."""
    b = build_map("hundred")
    sp = dataclasses.replace(b.spec, water={k: v for k, v in b.spec.water.items() if k != "lon"})
    geoms, rep = build.make_geometry(sp, b.frame, b.graph)
    res, _ = build.verify_map(sp, b.frame, b.graph, geoms, rep["owned_water"])
    assert not res.ok
    assert ("cal", "lon", "Land") in res.missing and ("cal", "lon", "Sea") in res.missing


def test_ancientmediterranean_planted_missing_link_fails():
    b = build_map("ancientmediterranean")
    sp = dataclasses.replace(b.spec, links=[d for d in b.spec.links if {d["a"], d["b"]} != {"aus", "tys"}])
    res, _ = build.verify_map(sp, b.frame, b.graph, b.geoms, b.owned_water)
    assert not res.ok and res.missing == [("aus", "tys", "Sea")]


def test_ancientmediterranean_sahara_is_one_band():
    """The Sahara reaches from Mauretania to Bayuda in one piece along the bottom edge, south of Phazania."""
    b = build_map("ancientmediterranean")
    assert len(geometry.polys(b.geoms["sah"])) == 1
    for xy in ((1700, 2490), (2390, 2490)):
        assert b.geoms["sah"].contains(Point(xy)), xy
    for n in ("mau", "cir", "pha", "bay"):
        assert ("bay" if n == "bay" else n, "sah") in b.graph.province_pairs() or (("sah", n) in b.graph.province_pairs())
        assert b.geoms["sah"].intersection(b.geoms[n]).length >= b.spec.min_shared, n
    # the Nile delta apex belongs to Thebes on the east bank
    for xy in ((3175, 1875), (3185, 1874)):
        assert b.geoms["the"].contains(Point(xy)), xy


def test_ancientmediterranean_old_sahara_seeds_fail_the_split_rule():
    """The seeds of the first build cut the Sahara into three pieces (Phazania reached the bottom edge twice);
    the connectedness rule rejects that geometry although every graph edge was present."""
    b = build_map("ancientmediterranean")
    seeds = dict(b.spec.seeds)
    seeds["pha"] = [(14.43, 27.04), (13.92, 25.92), (10.17, 24.96), (9.50, 30.13), (16.15, 29.16), (21.13, 25.67), (24.00, 25.30), (27.20, 25.00),
                    (8.48, 26.48), (18.5, 26.5), (12.5, 28.8), (11.0, 27.5)]
    seeds["sah"] = [(5.52, 24.2), (2.46, 27.20), (-0.29, 27.87), (-2.22, 31.62), (-8.15, 27.67), (12.0, 24.6), (16.0, 24.7), (20.0, 24.6), (24.0, 24.4),
                    (27.0, 24.0), (29.0, 23.75), (-5.0, 25.0), (1.0, 23.9), (8.5, 24.4)]
    sp = dataclasses.replace(b.spec, seeds=seeds)
    geoms, rep = build.make_geometry(sp, b.frame, b.graph)
    res, _ = build.verify_map(sp, b.frame, b.graph, geoms, rep["owned_water"])
    assert not res.ok and "sah" in [p for p, _ in res.split_provinces]


def test_coldwar_chukotka_is_not_cut_at_180():
    b = build_map("coldwar")
    areas = sorted((p.area for p in geometry.polys(b.geoms["kam"])), reverse=True)
    assert [a for a in areas if a > 0.01 * areas[0]] == areas[:1]  # one piece (plus specks of a few units²)
    assert b.geoms["kam"].contains(b.frame.point(180.0, 67.0))


def test_coldwar_planted_swapped_coasts_fail():
    """Swap the coast points of Central America: the Caribbean and Pacific coast moves trade places."""
    b = build_map("coldwar")
    coasts = {k: dict(v) for k, v in b.spec.coasts.items()}
    coasts["cen"] = {"cen/ec": coasts["cen"]["cen/wc"], "cen/wc": coasts["cen"]["cen/ec"]}
    sp = dataclasses.replace(b.spec, coasts=coasts)
    res, _ = build.verify_map(sp, b.frame, b.graph, b.geoms, b.owned_water)
    assert not res.ok
    assert ("car", "cen/ec", "Sea") in res.missing and ("car", "cen/wc", "Sea") in res.extra
    assert ("cen/ec", "mex/ec", "Sea") in res.missing


def test_land_locked_part_is_an_enclave_unless_allowed():
    """A part of a land province that touches no water and not the map edge is an enclave (West Berlin): verify
    fails whatever its size, even for a province allowed several parts, unless verify.enclaves pins it."""
    g = _graph({"a": "coastal", "b": "coastal", "s": "sea"}, [("a", "b", {"Land", "Sea"}), ("a", "s", {"Sea"}), ("b", "s", {"Sea"})])
    hole = box(70, 30, 72, 32)  # 4 units² inside b
    geoms = {"a": shapely.union_all([A, hole]), "b": B.difference(hole), "s": S}
    res, _ = verify(geoms, g, {}, 6, multipart=["a"])
    assert not res.ok and [(p, area, around) for p, area, around in res.enclaves] == [("a", 4.0, ["b"])]
    assert any(ln.startswith("  ENCLAVE of a: a part of area 4.0 touches no water, only b") for ln in res.lines())
    allowed, _ = verify(geoms, g, {}, 6, multipart=["a"], enclaves=[("a", Point(71, 31))])
    assert allowed.ok, allowed.lines()
    with pytest.raises(ValueError, match="pin each allowed enclave"):
        verify(geoms, g, {}, 6, multipart=["a"], enclaves=["a"])  # a bare id would excuse every enclave of a
    island = box(70, 2, 72, 4)  # a part in the sea is an island, not an enclave
    ok, _ = verify({"a": shapely.union_all([A, island]), "b": B, "s": S.difference(island)}, g, {}, 6, multipart=["a"])
    assert ok.ok and ok.enclaves == [], ok.lines()


def test_allowed_multipart_still_fails_with_a_piece_on_its_own_land_mass():
    """verify.multipart excuses islands, not a piece of the same land mass cut off by a neighbour (the old Clyde
    strip on Scotland's north coast): a | b | a' in one row stays a SPLIT."""
    g = _graph({"a": "coastal", "b": "coastal", "s": "sea"}, [("a", "b", {"Land", "Sea"}), ("a", "s", {"Sea"}), ("b", "s", {"Sea"})])
    piece = box(100, 10, 110, 60)  # 500 = 20 % of a, right of b, on the coast
    sea = box(0, 0, 110, 10)
    res, _ = verify({"a": shapely.union_all([A, piece]), "b": B, "s": sea}, g, {}, 6, multipart=["a"])
    assert not res.ok and [p for p, _ in res.split_provinces] == ["a"] and res.enclaves == []
    island = box(103, 30, 110, 60)  # a piece across a channel from b is an island
    water = shapely.union_all([sea, box(100, 10, 110, 60).difference(island)])
    ok, _ = verify({"a": shapely.union_all([A, island]), "b": B, "s": water}, g, {}, 6, multipart=["a"])
    assert ok.ok, ok.lines()


def test_specks_locked_inside_a_neighbour_join_it():
    """A land-locked speck up to SPECK (simplification leftovers, Baarle-style micro-enclaves) goes to the neighbour
    around it; a larger enclave stays for verify to report."""
    g = _graph({"a": "coastal", "b": "coastal", "s": "sea"}, [("a", "b", {"Land", "Sea"}), ("a", "s", {"Sea"}), ("b", "s", {"Sea"})])
    speck, big = box(70, 30, 72, 32), box(80, 40, 85, 45)
    geoms = {"a": shapely.union_all([A, speck, big]), "b": B.difference(speck).difference(big), "s": S}
    out = build.absorb_specks(geoms, g, None)
    assert out["b"].contains(Point(71, 31)) and not out["a"].contains(Point(71, 31))
    assert out["a"].contains(Point(82, 42))
    assert out["a"].area + out["b"].area == pytest.approx(A.area + B.area)


def test_classical_old_clyde_seed_fails_the_split_rule():
    """The seed (-4.74, 58.57) gave Clyde a strip of Scotland's north coast cut off by Edinburgh, hidden by the
    multipart allow-list (meant for the Hebrides). Without it the strip is Edinburgh's and Clyde's other parts
    are islands."""
    b = build_map("classical")
    assert b.verify.ok, b.verify.lines()
    assert b.geoms["edi"].contains(b.frame.point(-4.5, 58.52))
    seeds = dict(b.spec.seeds)
    seeds["cly"] = [(-4.25, 55.86), (-5.10, 56.82), (-5.16, 57.90), (-4.74, 58.57), (-5.47, 56.41), (-4.63, 55.46), (-6.20, 57.40)]
    sp = dataclasses.replace(b.spec, seeds=seeds)
    geoms, rep = build.make_geometry(sp, b.frame, b.graph)
    res, _ = build.verify_map(sp, b.frame, b.graph, geoms, rep["owned_water"])
    assert [p for p, _ in res.split_provinces] == ["cly"]


def test_ancientmediterranean_old_damascus_and_kherson_seeds_leave_enclaves():
    """With the first seeds, Damascus (dam's city) was a 66 unit² piece locked inside Sidon and a 48 unit² piece of
    Sarmatia (Arabat Spit) sat inside Chersonesus; the enclave rule reported both. Since the Sea of Azov is `_lake`
    water (round 5) the spit is an island in it (Chersonesus' with the current seeds), not an enclave, so only
    Damascus is still reported."""
    b = build_map("ancientmediterranean")
    assert b.verify.ok, b.verify.lines()
    assert b.geoms["dam"].contains(b.frame.point(36.30, 33.51))
    def islands(p):  # pieces other than the largest that only touch the Azov `_lake` (and no land)
        big = sorted((q for q in geometry.polys(b.geoms[p]) if q.area > SPECK), key=lambda q: -q.area)
        return [round(q.area) for q in big[1:] if [k for k, g in b.geoms.items() if k != p and q.buffer(1.5).intersects(g)] == ["_lake"]]

    for p in ("dam", "sid", "sam", "che"):
        # sam also keeps two specks (2.5 and 1.5 units²) on the lake shore
        assert len([q for q in geometry.polys(b.geoms[p]) if q.area > SPECK]) == 1 + len(islands(p)), p
    assert islands("che") == [48]  # the Arabat Spit, an island once the Azov is water
    seeds = dict(b.spec.seeds)
    seeds["dam"] = [s for s in seeds["dam"] if tuple(s) not in {(36.42, 33.57), (36.65, 33.62), (36.85, 33.95)}]
    seeds["sid"] = [(35.37, 33.56), (35.50, 33.89), (35.84, 34.44), (35.65, 34.12), (36.20, 34.00), (36.55, 33.90), (36.70, 33.75), (36.57, 32.70), (36.4, 33.1)]
    seeds["che"] = [s for s in seeds["che"] if tuple(s) != (35.09, 46.13)]
    sp = dataclasses.replace(b.spec, seeds=seeds, assign={})
    geoms, rep = build.make_geometry(sp, b.frame, b.graph)
    res, _ = build.verify_map(sp, b.frame, b.graph, geoms, rep["owned_water"])
    locked = {(p, tuple(around)) for p, area, around in res.enclaves if area > 40}
    assert locked == {("dam", ("sid",))}, res.lines()


def test_ancientmediterranean_sahara_band_is_at_least_60_units_tall():
    """The Sahara band keeps >= 60 map units from the bottom edge up wherever it runs (it narrowed to ~20 at
    x 1466 under Phazania); only its last few units where it ends against Bayuda taper."""
    b = build_map("ancientmediterranean")
    sah = b.geoms["sah"]
    x0, _, x1, _ = sah.bounds
    low = []
    for x in range(int(x0) + 1, int(x1) - 30, 5):
        h = sah.intersection(LineString([(x, 0), (x, b.frame.height)])).length
        if h < 60:
            low.append((x, round(h)))
    assert low == []


def test_coldwar_corsica_is_french_and_west_berlin_the_only_enclave():
    b = build_map("coldwar")
    assert b.geoms["par"].contains(b.frame.point(9.1, 42.2)) and not b.geoms["ita"].contains(b.frame.point(9.1, 42.2))
    assert b.geoms["ita"].contains(b.frame.point(9.1, 40.0))  # Sardinia stays Italian
    sp = dataclasses.replace(b.spec, enclaves=[])
    res, _ = build.verify_map(sp, b.frame, b.graph, b.geoms, b.owned_water)
    assert [(p, around) for p, _, around in res.enclaves] == [("wge", ["ege"])]
    assert b.geoms["wge"].contains(b.frame.point(13.4, 52.5))  # Berlin


def test_enclave_pin_allows_only_the_enclave_it_points_at():
    """verify.enclaves pins one exclave by a point inside it; another enclave of the same province still fails."""
    g = _graph({"a": "coastal", "b": "coastal", "s": "sea"}, [("a", "b", {"Land", "Sea"}), ("a", "s", {"Sea"}), ("b", "s", {"Sea"})])
    e1, e2 = box(60, 40, 63, 43), box(75, 20, 90, 35)
    geoms = {"a": shapely.union_all([A, e1, e2]), "b": B.difference(e1).difference(e2), "s": S}
    res, _ = verify(geoms, g, {}, 6, multipart=[], enclaves=[("a", Point(80, 30))])
    assert not res.ok and [(p, area) for p, area, _ in res.enclaves] == [("a", 9.0)], res.lines()
    both, _ = verify(geoms, g, {}, 6, multipart=[], enclaves=[("a", Point(80, 30)), ("a", Point(61.5, 41.5))])
    assert both.ok, both.lines()


def test_mainland_piece_above_a_speck_is_split_whatever_its_share():
    """A piece on the same land mass as the largest part fails from SPECK up, not from 1 % of the largest part:
    0.25 % of a large province (2500 units², cut off by b) is a SPLIT with or without verify.multipart. The 1 %
    share only decides whether an island makes a province multipart."""
    g = _graph({"a": "coastal", "b": "coastal", "c": "coastal", "s": "sea"},
               [("a", "b", {"Land", "Sea"}), ("a", "c", {"Land"}), ("b", "c", {"Land"}), ("a", "s", {"Sea"}), ("b", "s", {"Sea"})])
    a, b, c, s = box(0, 10, 1000, 1000), box(1000, 10, 1100, 1000), box(1100, 60, 1150, 1000), box(0, 0, 1150, 10)
    piece = box(1100, 10, 1150, 60)  # on the coast, so not an enclave
    for allowed in ([], ["a"]):
        res, _ = verify({"a": shapely.union_all([a, piece]), "b": b, "c": c, "s": s}, g, {}, 6, multipart=allowed)
        assert not res.ok and res.split_provinces == [("a", [a.area, 2500.0])] and res.enclaves == [], (allowed, res.lines())
    speck = box(1100, 10, 1102, 12)  # 4 units²: a speck, not a part
    rest = shapely.union_all([c, piece.difference(speck)])
    ok, _ = verify({"a": shapely.union_all([a, speck]), "b": b, "c": rest, "s": s}, g, {}, 6, multipart=[])
    assert ok.split_provinces == [] and ok.enclaves == [], ok.lines()


def test_enclave_touching_impassable_land_is_still_an_enclave():
    """`_imp` decor is impassable land, not water: a piece of a locked between b and `_imp` is an enclave, while
    the same piece on a `_lake` shore is coastal; a speck there joins its neighbour."""
    a, b, s, imp = box(0, 10, 1000, 1000), box(1000, 10, 2000, 1000), box(0, 0, 2000, 10), box(0, 1000, 2000, 1100)
    piece = box(1500, 960, 1560, 1000)
    g = _graph({"a": "coastal", "b": "coastal", "s": "sea"}, [("a", "b", {"Land", "Sea"}), ("a", "s", {"Sea"}), ("b", "s", {"Sea"})])
    geoms = {"a": shapely.union_all([a, piece]), "b": b.difference(piece), "s": s, "_imp": imp}
    res, _ = verify(geoms, g, {}, 6, multipart=[])
    assert not res.ok and [(p, area, around) for p, area, around in res.enclaves] == [("a", 2400.0, ["_imp", "b"])], res.lines()
    lake = {"a": geoms["a"], "b": geoms["b"], "s": s, "_lake": imp}
    ok, _ = verify(lake, g, {}, 6, multipart=[])
    assert ok.enclaves == [], ok.lines()
    speck = box(1500, 998, 1501, 1000)  # 2 units² between b and `_imp`
    out = build.absorb_specks({"a": shapely.union_all([a, speck]), "b": b.difference(speck), "s": s, "_imp": imp}, g, None)
    assert not out["a"].intersects(Point(1500.5, 999)) and out["a"].area == pytest.approx(a.area)


def test_own_owned_water_cut_off_inside_a_neighbour_is_an_enclave():
    """Owned water counts as water for a part of its own province only where it reaches the province's largest
    part: a piece of a's strait locked inside b (the inner Flensburg Fjord once given to Sealand, inside Jutland)
    is an enclave, while a strait running from a's main part to the piece keeps the piece coastal."""
    g = _graph({"a": "coastal", "b": "coastal", "s": "sea"}, [("a", "b", {"Land", "Sea"}), ("a", "s", {"Sea"}), ("b", "s", {"Sea"})])
    fjord = box(70, 30, 85, 45)  # water given to a, enclosed by b
    geoms = {"a": shapely.union_all([A, fjord]), "b": B.difference(fjord), "s": S}
    res, _ = verify(geoms, g, {}, 6, owned_water=fjord, multipart=["a"])
    assert not res.ok and [(p, area, around) for p, area, around in res.enclaves] == [("a", 225.0, ["b"])], res.lines()
    strait = box(50, 35, 70, 40)  # water from a's main part to the piece, across b
    ok, _ = verify(geoms, g, {}, 6, owned_water=shapely.union_all([fjord, strait]), multipart=["a"])
    assert ok.enclaves == [], ok.lines()


def test_island_across_owned_water_is_not_on_the_mainland():
    """Owned straits are water for the land-mass test although they belong to a land province's polygon: an island
    of a reached only across b's owned water is an island, not a mainland piece (Rügen across Sealand's bays)."""
    g = _graph({"a": "coastal", "b": "coastal", "s": "sea"}, [("a", "b", {"Land", "Sea"}), ("a", "s", {"Sea"}), ("b", "s", {"Sea"})])
    bay = box(50, 30, 100, 60)  # water given to b
    island = box(70, 40, 80, 50)
    geoms = {"a": shapely.union_all([A, island]), "b": shapely.union_all([box(50, 10, 100, 30), bay.difference(island)]), "s": S}
    water = bay.difference(island)
    res, _ = verify(geoms, g, {}, 6, owned_water=water, multipart=["a"])
    assert res.split_provinces == [] and res.enclaves == [], res.lines()
    bridged, _ = verify(geoms, g, {}, 6, owned_water=water, multipart=["a"], straits=shapely.Polygon())
    assert bridged.split_provinces == [("a", [2500.0, 100.0])], bridged.lines()


def test_northseawars_flensburg_fjord_is_jutland_and_rugen_sealand():
    """Sealand's owned water once began at 9.55 E, so the inner Flensburg Fjord (cut off by the closed Holnis
    narrows) was a 200 unit² piece of Sealand inside Jutland that counted as wet. With the polygon starting at
    9.9 E the fjord is Jutland's; with the old polygon the enclave rule reports it."""
    b = build_map("northseawars")
    assert b.verify.ok, b.verify.lines()
    for p in ("sea", "jut", "mag"):
        assert len(geometry.polys(b.geoms[p])) == 1, p
    assert b.geoms["sea"].contains(b.frame.point(13.43, 54.42))  # Rügen
    old = [[(9.55, 54.82)] + [tuple(q) for q in b.spec.water["sea"][0][1:]]]
    sp = dataclasses.replace(b.spec, water=dict(b.spec.water, sea=old))
    geoms, rep = build.make_geometry(sp, b.frame, b.graph)
    res, _ = build.verify_map(sp, b.frame, b.graph, geoms, rep["owned_water"])
    assert [(p, around) for p, area, around in res.enclaves if area > 100] == [("sea", ["jut"])], res.lines()


def test_ancientmediterranean_sea_of_azov_is_water():
    """close_km closes the Kerch Strait, so the Azov had no sea seed and filled in as Chersonesus land; it is
    `_lake` decor now (Sarmatia, its north shore, is inland in this game, so it cannot be part of bla)."""
    b = build_map("ancientmediterranean")
    q = b.frame.point(36.5, 46.0)
    assert b.geoms["_lake"].contains(q) and not b.geoms["che"].contains(q)


def test_coldwar_riviera_is_french():
    """Alpes-Maritimes and Hautes-Alpes went to ita (the Turin seed was the nearest); assign gives them to par."""
    b = build_map("coldwar")
    for lon, lat in ((7.0, 43.6), (7.3, 43.85)):
        assert b.geoms["par"].contains(b.frame.point(lon, lat)), (lon, lat)
