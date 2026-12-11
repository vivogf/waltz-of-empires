"""Every map besides classical (parametrized by map id): verify gate, completeness of geometry and anchors,
map.json schema, committed asset = fresh build, tile pyramids and their size budget.

Tile tests cover the complete geographic and schematic pyramids.
"""
import io
import json
import math
import re

import pytest
import shapely
from PIL import Image
from shapely import STRtree
from shapely.geometry import Point

from mapgen import anchors, build, export, labels, paths, raster
from mapgen import graph as graph_mod
from conftest import build_map, map_ids

MAPS = map_ids()
GEOGRAPHIC = [m for m in MAPS if m != "pure"]
TILES_PENDING = set()
BUDGET = 2_750_000  # bytes, tiles A + B (approved ~2.5 MB + 10 %)
PATH_RE = re.compile(r"^(M-?\d+ -?\d+(l-?\d+ -?\d+)*z)+$")
# Territory patterns the app draws in colour-blind mode (shared/map/TerritoryPatterns.kt).
PATTERNS = {"diag", "hstripe", "vstripe", "cross", "dots", "grid", "checker"}
# Expected numbers (validation contract, VAL-VAR area notes): powers, provinces, SCs.
EXPECTED = {
    "coldwar": (2, 90, 27), "ancientmediterranean": (5, 79, 34), "northseawars": (4, 31, 15), "hundred": (3, 41, 17), "pure": (7, 7, 7),
    "treatyofverdun": (3, 32, 15),
    "southamerica4": (4, 48, 24), "atlanticcolonies": (4, 119, 49),
    "civilwar": (2, 161, 59), "wwii": (5, 166, 74),
}


def committed_doc(m):
    return json.loads((paths.export_dir(m) / "map.json").read_text())


def committed_tiles(m):
    d = paths.export_dir(m) / "tiles"
    return {p.relative_to(d).as_posix(): p.read_bytes() for p in sorted(d.rglob("*")) if p.is_file()} if d.exists() else {}


def tiles_mark(m):
    if m in TILES_PENDING:
        return pytest.param(m, marks=pytest.mark.xfail(strict=True, reason="tiles not baked: ETOPO 2022 host blocked in the build container"))
    return m


@pytest.mark.parametrize("m", MAPS)
def test_verify_passes(m):
    b = build_map(m)
    assert b.verify.ok, "\n".join(b.verify.lines())
    if m != "pure":
        assert b.verify.matched == b.verify.expected
    assert len(b.graph.provinces) == EXPECTED[m][1]
    assert len(b.graph.scs) == EXPECTED[m][2]
    assert len(b.graph.nations) == EXPECTED[m][0]


@pytest.mark.parametrize("m", MAPS)
def test_committed_map_json_is_current(m):
    b = build_map(m)
    assert (paths.export_dir(m) / "map.json").read_text() == b.text


@pytest.mark.parametrize("m", MAPS)
def test_every_node_has_geometry_and_anchors(m):
    """VAL-VAR-026: a province path for every province and no other, a unit anchor for every node (coasts
    included) inside its province, an SC anchor for every SC; dislodged anchors and labels inside too. A province
    smaller than its own label box (coldwar Albania) may have the label stand just outside, within half a unit
    token (labels.spread), so the label is not pushed below its own token onto a neighbour."""
    doc, g = committed_doc(m), build_map(m).graph
    near = labels.token_units(doc) / 2
    shapes = {p["id"]: export.decode(p["path"]) for p in doc["provinces"]}
    assert sorted(shapes) == g.provinces
    assert set(doc["anchors"]["unit"]) == set(g.nodes)
    assert sorted(doc["anchors"]["sc"]) == g.scs
    for n, xy in doc["anchors"]["unit"].items():
        assert shapes[g.nodes[n]["province"]].contains(Point(xy)), n
    for p, xy in doc["anchors"]["sc"].items():
        assert shapes[p].contains(Point(xy)), p
    for n, xy in doc["anchors"]["dislodged"].items():
        assert shapes[g.nodes[n]["province"]].contains(Point(xy)), n
    for p in doc["provinces"]:
        at, s = Point(p["label"]["x"], p["label"]["y"]), shapes[p["id"]]
        if labels.label_box(doc, p).area > s.area:
            assert s.buffer(near).contains(at), p["id"]
        else:
            assert s.contains(at), p["id"]


@pytest.mark.parametrize("m", MAPS)
def test_map_json_schema(m):
    """VAL-VAR-027 (map.json part): version, variant, a colour for every nation, kinds, integer M/l/z paths."""
    doc, g = committed_doc(m), build_map(m).graph
    assert doc["version"] == 1 and doc["variant"] == m
    assert list(doc["powers"]) == g.nations
    cols = [v["color"] for v in doc["powers"].values()]
    assert all(re.fullmatch(r"#[0-9A-F]{6}", c) for c in cols) and len(set(cols)) == len(cols)
    pats = [v["pattern"] for v in doc["powers"].values()]
    assert set(pats) <= PATTERNS and len(set(pats)) == len(pats), pats  # VAL-A11Y-007: colour-blind patterns
    for p in doc["provinces"]:
        assert p["kind"] == g.kind(p["id"]) and set(p["label"]) - {"short"} == {"x", "y", "angle"}
        assert p["label"].get("short", True) is True  # optional, written only for a short label (architecture §5.2)
    for p in doc["provinces"] + doc["decor"]:
        assert PATH_RE.match(p["path"]), p["id"]
    assert doc["attribution"] and set(doc["tiles"]) == {"A", "B"}


@pytest.mark.parametrize("m", MAPS)
def test_polygons_valid_non_overlapping_and_cover_the_map(m):
    doc = committed_doc(m)
    shapes = {p["id"]: export.decode(p["path"]) for p in doc["provinces"]}
    ids = sorted(shapes)
    for i in ids:
        assert shapes[i].is_valid and shapes[i].area > 0, i
    tree = STRtree([shapes[i] for i in ids])
    bad = [(a, ids[j], shapes[a].intersection(shapes[ids[j]]).area) for k, a in enumerate(ids) for j in tree.query(shapes[a]) if j > k]
    assert not [x for x in bad if x[2] > 1.0]
    every = list(shapes.values()) + [export.decode(d["path"]) for d in doc["decor"]]
    assert shapely.box(0, 0, doc["width"], doc["height"]).difference(shapely.union_all(every)).area < 1.0


@pytest.mark.parametrize("m", GEOGRAPHIC)
def test_contact_matches_graph_adjacency(m):
    """Independent of verify.py: provinces whose decoded paths share a border of at least minSharedBorder are
    exactly the graph's province pairs, except the junction links the spec declares."""
    doc, b = committed_doc(m), build_map(m)
    shapes = {p["id"]: export.decode(p["path"]) for p in doc["provinces"]}
    ms = doc["verify"]["minSharedBorder"]
    ids = sorted(shapes)
    tree = STRtree([shapes[i] for i in ids])
    touching = set()
    for k, a in enumerate(ids):
        for j in tree.query(shapes[a]):
            if j > k and shapely.intersection(shapes[a].boundary, shapes[ids[j]].boundary).length >= ms:
                touching.add((a, ids[j]))
    links = {tuple(sorted((b.graph.nodes[d["a"]]["province"], b.graph.nodes[d["b"]]["province"]))) for d in b.spec.links}
    assert touching | links == b.graph.province_pairs()


@pytest.mark.parametrize("m", MAPS)
def test_tile_levels(m):
    doc = committed_doc(m)
    w, h = doc["width"], doc["height"]
    for st, ratio in (("A", 4), ("B", 2)):
        lv = doc["tiles"][st]["levels"]
        assert doc["tiles"][st]["tileSize"] == 512
        for x in lv:
            assert x["cols"] == math.ceil(w * x["scale"] / 512) and x["rows"] == math.ceil(h * x["scale"] / 512)
        assert 700 <= max(w, h) * lv[0]["scale"] <= 1200  # about one landscape screen at fit-screen
        assert lv[-1]["scale"] >= ratio * lv[0]["scale"]


@pytest.mark.parametrize("m", [tiles_mark(m) for m in MAPS])
def test_committed_pyramid_complete_and_valid(m):
    """VAL-VAR-027 (tiles part): tiles/A and tiles/B hold exactly the levels of map.json, each a WebP."""
    doc, files = committed_doc(m), committed_tiles(m)
    want = {f"{st}/{z}/{x}_{y}.webp" for st in ("A", "B") for z, lv in enumerate(doc["tiles"][st]["levels"])
            for x in range(lv["cols"]) for y in range(lv["rows"])}
    assert set(files) == want
    for rel, data in files.items():
        st, z, name = rel.split("/")
        lv = doc["tiles"][st]["levels"][int(z)]
        lw, lh = raster.level_size(doc["width"], doc["height"], lv["scale"])
        x, y = (int(v) for v in name[:-5].split("_"))
        with Image.open(io.BytesIO(data)) as im:
            assert im.format == "WEBP" and im.size == (min(512, lw - 512 * x), min(512, lh - 512 * y)), rel


@pytest.mark.parametrize("m", MAPS)
def test_vertex_budget(m):
    """The renderer keeps one Path per province; classical's 25k vertex budget holds for every map."""
    doc = committed_doc(m)
    assert sum(export.vertex_count(p["path"]) for p in doc["provinces"]) <= 25000


@pytest.mark.parametrize("m", [tiles_mark(m) for m in MAPS])
def test_tile_size_budget(m):
    files = committed_tiles(m)
    assert files and sum(map(len, files.values())) <= BUDGET


@pytest.mark.parametrize("m", ["classical"] + MAPS)
def test_coast_anchors_sit_apart_on_their_own_coast(m):
    """Each coast anchor is nearer than its sibling's to what only it borders, and siblings keep COAST_MIN_SEP."""
    doc, g = committed_doc(m), build_map(m).graph
    shapes = {p["id"]: export.decode(p["path"]) for p in doc["provinces"]}
    unit = {k: Point(v) for k, v in doc["anchors"]["unit"].items()}
    for a in g.coast_nodes:
        for b in g.coast_nodes:
            if a == b or g.nodes[a]["province"] != g.nodes[b]["province"]:
                continue
            assert unit[a].distance(unit[b]) >= anchors.COAST_MIN_SEP, (a, b)
            excl = anchors.exclusive_neighbours(g, a, b)
            if excl:
                t = shapely.union_all([shapes[e] for e in excl])
                assert t.distance(unit[a]) < t.distance(unit[b]), (a, b, excl)


@pytest.mark.parametrize("m", ["classical"] + MAPS)
def test_sc_marker_clear_of_the_unit_token(m):
    """The SC marker keeps the classical distance (23 map units) from the unit anchor wherever the province has room."""
    doc = committed_doc(m)
    shapes = {p["id"]: export.decode(p["path"]) for p in doc["provinces"]}
    for p, xy in doc["anchors"]["sc"].items():
        u = Point(doc["anchors"]["unit"][p])
        room = not shapes[p].buffer(-1.0).difference(u.buffer(anchors.SC_MIN_SEP + 2)).is_empty
        if room:
            assert Point(xy).distance(u) >= anchors.SC_MIN_SEP - 0.1, (p, Point(xy).distance(u))


@pytest.mark.parametrize("m", MAPS)
def test_labels_do_not_overlap_at_4x(m):
    """Province names as the app draws them (EB Garamond 12/11 sp, density 2.625, the 2.5 dp paper halo, descenders
    below the line box, 1 px padding for font-metric differences between fontTools and the renderer) do not
    overlap at zoom 4 on the app's real map area (labels.AREA_W x AREA_H, measured on emulator-5582), also when a
    unit token pushes a label below it (footprints: any province may be occupied). A label flagged `short` is
    checked with the box of its short form. Classical keeps its committed labels: 1 box overlap (lvp/yor), 4 with
    the token shift."""
    doc = committed_doc(m)
    assert labels.overlaps(doc, occupied=False) == []
    assert labels.overlaps(doc) == []


@pytest.mark.parametrize("m", ["classical"] + MAPS)
def test_no_label_under_another_provinces_token_at_4x(m):
    """No province name, standing or pushed below its own token, is covered by the unit token of another province
    at zoom 4 (labels.covered_labels: more than 5 % of the box or 15 % of the token, the rule the reviewer's
    checker uses). Classical's committed labels pass as they are, so its Mac rebuild exception is not needed."""
    assert labels.covered_labels(committed_doc(m)) == []


def marker_grounds(m):
    b = build_map(m)
    return build.marker_grounds(committed_doc(m), b.geoms, b.tile_land)


@pytest.mark.parametrize("m", MAPS)
def test_sc_markers_clear_of_each_other_and_of_coasts_at_1x(m):
    """At zoom 1 the SC markers keep their screen size (4 dp) while the map shrinks: no two markers cover each
    other, and a marker stands clear of its province's border, coasts and the lakes the tiles paint on it wherever
    the province has room for it (treatyofverdun Saxony's marker sat on a lake, coldwar India's and Iran's on the
    border line)."""
    doc = committed_doc(m)
    grounds = marker_grounds(m)
    assert labels.marker_overlaps(doc) == []
    covers = labels.marker_covers(doc, grounds, graph_mod.start_state(m))
    assert labels.markers_off_ground(doc, grounds, covers=covers) == []


@pytest.mark.parametrize("m", ["classical"] + MAPS)
def test_no_power_name_over_an_sc_marker_at_1x(m):
    """At zoom 1 the app lays the power names out for the game state (PowerLabelLayout) and draws the SC markers
    above them (MapView overlayLayers, architecture §5.2), so at the start of a game no name hides a marker."""
    assert labels.MARKERS_OVER_POWER_NAMES
    assert labels.power_names_over_markers(committed_doc(m), graph_mod.start_state(m)) == []


def test_confederacy_covers_north_carolina_where_markers_were_under_the_names():
    """The case the draw order fixes: with the markers under the power names, civilwar "Confederacy" covers the
    North Carolina marker at the start of a game (the app's review showed nca hidden, 58/59)."""
    hidden = labels.power_names_over_markers(committed_doc("civilwar"), graph_mod.start_state("civilwar"), markers_over=False)
    assert ("Confederacy", "nca") in [(n, s) for n, s, _ in hidden]


@pytest.mark.parametrize("m", MAPS)
def test_no_label_over_an_sc_marker_at_4x(m):
    """At zoom 4 the province names are drawn above the SC markers; no label box covers more than COVER_MARKER of
    a marker, except a marker its own pushing token may touch (the app draws those above the labels)."""
    assert labels.labels_over_markers(committed_doc(m)) == []


@pytest.mark.parametrize("m", ["classical"] + MAPS)
def test_power_names_inside_the_map_at_1x(m):
    """MapModel.powerLabelAnchors puts each power name (EB Garamond SemiBold 19 sp, 0.12 em spacing) on a home
    province label; at zoom 1 and the worst-case fit of 0.25 screen px per map unit no name crosses the map edge."""
    assert labels.power_cut(committed_doc(m)) == []


def test_old_carthage_anchor_is_cut_at_the_left_edge():
    """The round-4 Mauretania label (258.6, 1455.1) cut "Carthage" at the left edge ("arthage"); the check
    reports it."""
    doc = committed_doc("ancientmediterranean")
    for p in doc["provinces"]:
        if p["id"] == "mau":
            p["label"] = dict(p["label"], x=258.6, y=1455.1, angle=0)
    assert labels.power_cut(doc) == ["Carthage"]


@pytest.mark.parametrize("m", ["classical"] + MAPS)
def test_unit_tokens_do_not_overlap_at_4x(m):
    """No two unit anchors of different provinces (coast anchors included) are closer than the unit token at
    zoom 4 (15 dp grown by 4^0.35 on the reference map area, labels.token_units), so neighbouring units never cover each
    other."""
    doc = committed_doc(m)
    t = labels.token_units(doc)
    unit = doc["anchors"]["unit"]
    close = [(a, b, round(math.dist(unit[a], unit[b]), 1)) for i, a in enumerate(sorted(unit)) for b in sorted(unit)[i + 1:]
             if a.split("/")[0] != b.split("/")[0] and math.dist(unit[a], unit[b]) < t]
    assert close == [], f"token {t:.1f}"


def test_label_moves_below_an_overlapping_unit_token():
    """labels.label_states mirrors MapView.drawLabel: a token over the label pushes it below the token
    (d.y + (token + h) / 2 + 1 dp) and lays it level; a token clear of it leaves one state."""
    doc = {"width": 4096, "height": 2492, "anchors": {"unit": {"x": [100.0, 100.0], "y": [500.0, 500.0]}}}
    p = {"id": "x", "kind": "land", "name": "Xanadu", "label": {"x": 100.0, "y": 110.0, "angle": 20}}
    states = labels.label_states(doc, p)
    assert len(states) == 2
    w, h = labels.text_px("Xanadu", labels.LAND_SP, labels.LAND_SPACING)
    fz = labels.fit_scale(4096, 2492) * labels.ZOOM
    moved = states[1]
    pad = labels.PAD_PX / fz
    assert moved.bounds[1] == pytest.approx(110.0 + (-10.0 * fz + (labels.token_px() + h) / 2 + labels.DENSITY) / fz - h / fz / 2 - pad)
    halo = labels.HALO_DP * labels.DENSITY / 2 / fz
    assert moved.bounds[2] - moved.bounds[0] == pytest.approx(w / fz + 2 * (pad + halo))  # level, not rotated
    q = {"id": "y", "kind": "land", "name": "Y", "label": {"x": 100.0, "y": 500.0, "angle": 0}}
    assert len(labels.label_states(doc, q)) == 1


SHORT_MAPS = {"atlanticcolonies", "civilwar", "wwii"}  # the specs with labels_short


@pytest.mark.parametrize("m", ["classical"] + MAPS)
def test_short_labels_only_on_maps_that_opt_in(m):
    """Only the crowded maps flag short labels; classical and the other maps draw every full name as before."""
    short = [p["id"] for p in committed_doc(m)["provinces"] if p["label"].get("short")]
    if m in SHORT_MAPS:
        assert short
    else:
        assert short == []


@pytest.mark.parametrize("m", sorted(SHORT_MAPS))
def test_a_label_is_short_only_where_its_full_name_cannot_fit(m):
    """labels.shorten flags a label only when its full name has no clear spot in its province at 4x with the rest of
    the final map as it is (labels.clear_spot: clear of the other labels, the tokens within the covered_labels rule
    and the SC markers within COVER_MARKER), and the short form stands clear (the 4x checks above)."""
    doc = committed_doc(m)
    shapes = {p["id"]: export.decode(p["path"]) for p in doc["provinces"]}
    short = sorted(p["id"] for p in doc["provinces"] if p["label"].get("short"))
    assert [i for i in short if labels.clear_spot(doc, shapes, i) is not None] == []


def test_civilwar_us_northeast_is_drawn_short():
    """New Jersey, New York State and Philadelphia do not fit at 4x on the real layout; New Jersey and New York
    State have short names (NJ, NY), Philadelphia falls back to its id."""
    doc = committed_doc("civilwar")
    short = {p["id"] for p in doc["provinces"] if p["label"].get("short")}
    assert {"nje", "nys", "phi"} <= short
    p = {q["id"]: q for q in doc["provinces"]}
    assert labels.drawn_texts(p["nje"], "civilwar") == ["NJ"]
    assert labels.drawn_texts(p["phi"], "civilwar") == ["PHI"]
    assert labels.drawn_texts(p["ohi"], "civilwar") == ["Ohio"]


def _grid_of_provinces(name: str, n: int = 3, w: float = 150.0, h: float = 80.0):
    """n x n land provinces of w x h map units on a 4096 x 2492 map, all named `name`, each label in the middle
    and each unit anchor at the bottom left."""
    ids = [f"p{r}{c}" for r in range(n) for c in range(n)]
    at = {i: (1000.0 + int(i[2]) * w, 1000.0 + int(i[1]) * h) for i in ids}
    doc = {"variant": "t", "width": 4096, "height": 2492, "powers": {},
           "anchors": {"unit": {i: [x + 20.0, y + h - 15.0] for i, (x, y) in at.items()}, "sc": {}, "dislodged": {}},
           "provinces": [{"id": i, "kind": "land", "name": name, "path": "", "label": {"x": x + w / 2, "y": y + h / 2, "angle": 0}}
                         for i, (x, y) in at.items()]}
    shapes = {i: shapely.box(x, y, x + w, y + h) for i, (x, y) in at.items()}
    return doc, shapes


def test_short_box_is_measured_from_the_short_form():
    doc, _ = _grid_of_provinces("Massachusetts Bay Colony")
    p = doc["provinces"][0]
    full = labels.label_box(doc, p)
    p["label"]["short"] = True
    short = labels.label_box(doc, p)
    assert labels.drawn_texts(p, "t") == ["P00"]
    assert short.bounds[2] - short.bounds[0] < (full.bounds[2] - full.bounds[0]) / 4


def test_shorten_flags_names_that_cannot_fit_and_only_those():
    """Nine long names in a crowd of small provinces: shorten flags some of them short until no labels overlap and
    no token covers one, keeps the others full, and none of the flagged full names has a clear spot left. Short
    names in the same crowd stay as they are."""
    doc, shapes = _grid_of_provinces("Massachusetts Bay Colony")
    assert labels.overlaps(doc, occupied=False)
    short = labels.shorten(doc, shapes)
    assert 0 < len(short) < 9
    assert labels.overlaps(doc) == [] and labels.covered_labels(doc) == []
    assert [i for i in short if labels.clear_spot(doc, shapes, i) is not None] == []
    assert labels.shorten(doc, shapes) == short  # a solved map is a fixed point
    doc, shapes = _grid_of_provinces("Ab")
    assert labels.shorten(doc, shapes) == []


def test_shorten_brings_a_label_back_inside_its_province():
    """A label that stands outside its province is trouble too: shorten moves it (full name where it fits) back
    inside, so a short label never reads over a neighbour or the sea (labels_and_units_stand_inside)."""
    doc, shapes = _grid_of_provinces("Ab")
    p = doc["provinces"][0]
    p["label"].update(x=900.0, y=900.0)  # out to the north-west of p00
    labels.shorten(doc, shapes)
    assert labels.stands_inside(doc, p, shapes["p00"])
    assert not p["label"].get("short")
