"""Province label boxes as the app draws them, and label placement without overlaps.

The app (android shared map/MapView.kt) draws each province name at its label anchor at a constant screen size:
EB Garamond Regular, 12 sp on land and 11 sp on sea, letter spacing 0.02 em / 0.06 em, centred, rotated by the
label angle. At zoom z the map is drawn `fit * z` screen px per map unit, so a label covers `px / (fit * z)` map
units. The reference layout: a 2400 x 1080 px landscape screen at density 2.625 whose map area is 60 % of the
width (the order panel takes the rest) and ~950 px high, checked at zoom 4.

In an occupied province the app moves the label below the unit token when the token would cover it, and draws
it unrotated there (MapView.drawLabel). A label is therefore checked by its footprint: the box where it stands
plus, for every unit anchor of its province whose token would cover it, the box below that token. Any province
can be occupied in a game, so footprints, not just boxes, must not overlap, and no footprint may lie under the
token of another province's unit anchor (the app moves a label away from its own province's token only).
Boxes get PAD_PX on every side: text measurers differ by about a pixel (line height 41.1 px here, 42 in PIL).

Below the province-label zoom the app draws one name per power instead (19 sp SemiBold, 0.12 em) at
MapModel.powerLabelAnchors: the label anchor of the home province without a supply centre nearest to the mean
of the home unit anchors. That box must stay inside the map at zoom 1 even on a map area smaller than the
reference (a fit of at most POWER_FIT, 0.25), or the app cuts the name at the edge ("arthage").
"""
from __future__ import annotations

import math
from functools import lru_cache

import shapely
import shapely.affinity
from shapely.geometry import Point, box

from mapgen import paths

DENSITY = 2.625
# The map area the app measures on the reference screen (emulator-5582, 2400 x 1080 px at density 2.625, landscape;
# MapZoomScreenshotTest review geometry): the top bar, the camera cutout and the order panel take the rest.
AREA_W, AREA_H = 1409.0, 859.0
ZOOM = 4.0
LAND_SP, SEA_SP = 12.0, 11.0
LAND_SPACING, SEA_SPACING = 0.02, 0.06
TOKEN_DP = 15.0  # MapView.kt TOKEN_SIZE
SC_DP = 4.0  # MapView.kt SC_RADIUS: the supply-centre marker's radius at zoom 1 (grown by zoom^0.35 like the token)
HALO_DP = 2.5  # MapView.kt label halo stroke: half of it lies outside the glyph outlines
PAD_PX = 1.0  # screen px added on every side of a label box
ANGLE_COST = 5.0  # map units: spread prefers a move this much shorter to laying a rotated label level
FONT = "android/shared/src/commonMain/composeResources/font/ebgaramond_regular.ttf"
POWER_FONT = "android/shared/src/commonMain/composeResources/font/ebgaramond_semibold.ttf"
POWER_SP, POWER_SPACING = 19.0, 0.12  # MapView.kt power names
POWER_FIT = 0.25  # screen px per map unit: power names are checked at this fit when the reference fit is larger


@lru_cache(maxsize=2)
def _font(font: str = FONT):
    from fontTools.ttLib import TTFont

    f = TTFont(str(paths.repo_root() / font))
    cmap = f.getBestCmap()
    hmtx = f["hmtx"].metrics
    upm = f["head"].unitsPerEm
    hhea = f["hhea"]
    return cmap, hmtx, upm, hhea.ascent - hhea.descent


def text_px(text: str, sp: float, spacing_em: float, font: str = FONT) -> tuple[float, float]:
    """Width and line height in screen px of `text` at `sp`."""
    cmap, hmtx, upm, line = _font(font)
    size = sp * DENSITY
    adv = sum(hmtx.get(cmap.get(ord(c), ".notdef"), (upm // 2, 0))[0] for c in text)
    return adv * size / upm + spacing_em * size * len(text), line * size / upm


@lru_cache(maxsize=2)
def _descents(font: str = FONT):
    from fontTools.ttLib import TTFont

    f = TTFont(str(paths.repo_root() / font))
    glyf = f["glyf"]
    return f.getBestCmap(), {n: getattr(glyf[n], "yMin", 0) for n in f.getGlyphOrder()}, f["hhea"].descent, f["head"].unitsPerEm


def ink_below_px(text: str, sp: float, font: str = FONT) -> float:
    """How far the lowest glyph outline of `text` reaches below the bottom of its line box, in screen px (negative
    when every glyph ends above it): Compose lays the line out from the hhea ascent to the hhea descent."""
    cmap, ymin, descent, upm = _descents(font)
    low = min((ymin.get(cmap.get(ord(c), ".notdef"), 0) for c in text), default=0)
    return (descent - low) * sp * DENSITY / upm


def _drawn_box(cx: float, cy: float, w: float, h: float, below: float, k: float):
    """The box a label covers on screen around its centre (cx, cy) in map units (`k` map units per screen px): the
    line box w x h widened by the halo on both sides, lowered where halo-ed descenders reach below it, plus PAD_PX."""
    halo = HALO_DP * DENSITY / 2
    hw = w / 2 + halo + PAD_PX
    top = h / 2 + PAD_PX
    bottom = max(h / 2, h / 2 + below + halo) + PAD_PX
    return box(cx - hw * k, cy - top * k, cx + hw * k, cy + bottom * k)


STRINGS = ("android/shared/src/commonMain/composeResources/values/strings.xml",
           "android/shared/src/commonMain/composeResources/values-ru/strings.xml")


def short_key(variant: str, pid: str) -> str:
    """MapLabels.provinceShortKey: the string resource of a province's short label (`prov_short_civilwar_nje`)."""
    return f"prov_short_{variant}_{pid}"


@lru_cache(maxsize=4)
def _strings(locale_file: str) -> dict:
    import xml.etree.ElementTree as ET

    root = ET.parse(paths.repo_root() / locale_file).getroot()
    return {e.get("name"): (e.text or "") for e in root.iter("string")}


def short_forms(variant: str | None, pid: str) -> list[str]:
    """Every text the app may draw for the short label of `pid` (architecture §5.2): the short name of each locale
    (values/ is the default the other locales fall back to), else the base province id in capitals."""
    base = pid.split("/")[0].upper()
    key = short_key(variant or "", pid)
    default = _strings(STRINGS[0]).get(key) or base
    return sorted({default} | {_strings(f).get(key) or default for f in STRINGS[1:]})


def drawn_texts(p: dict, variant: str | None = None) -> list[str]:
    """The texts the app draws for the label of province `p`: its name, or its short forms when the label is
    flagged `short`."""
    if p["label"].get("short"):
        return short_forms(variant, p["id"])
    return [p.get("name") or p["id"]]


def _label_text(p: dict, variant: str | None = None) -> tuple[float, float, float]:
    """Width, line height and ink below the line box (screen px) of province `p`'s label; for a short label the
    widest of its forms and the deepest ink."""
    sea = p["kind"] == "sea"
    sp = SEA_SP if sea else LAND_SP
    out = [(*text_px(t, sp, SEA_SPACING if sea else LAND_SPACING), ink_below_px(t, sp)) for t in drawn_texts(p, variant)]
    return max(o[0] for o in out), max(o[1] for o in out), max(o[2] for o in out)


def fit_scale(width: int, height: int) -> float:
    return min(AREA_W / width, AREA_H / height)


# Classical keeps the layout approved and closed in S1, checked on the reference it was built for (2400 x 1080 px,
# 60 % of the width, ~950 px high); its build (unit token spacing) depends on it.
S1_AREAS = {"classical": (0.6 * 2400, 950.0)}


def doc_fit(doc: dict) -> float:
    """Screen px per map unit at zoom 1 for the map `doc` on the reference map area (S1_AREAS for classical)."""
    w, h = S1_AREAS.get(doc.get("variant"), (AREA_W, AREA_H))
    return min(w / doc["width"], h / doc["height"])


def token_px(zoom: float = ZOOM) -> float:
    """Screen width of a unit token: TOKEN_SIZE (15 dp) grown by zoom^0.35 (MapView.drawOverlay)."""
    return TOKEN_DP * DENSITY * zoom ** 0.35


def token_units(doc: dict, zoom: float = ZOOM) -> float:
    """Width of a unit token in map units at `zoom` (45.5 on a 4096-wide map at 4x)."""
    return token_px(zoom) / (doc_fit(doc) * zoom)


def label_box(doc: dict, p: dict, x: float | None = None, y: float | None = None, zoom: float = ZOOM):
    """The label of province `p` (a map.json province) as drawn, a polygon in map units at `zoom`: the line box,
    the paper halo around the glyphs and PAD_PX (_drawn_box), rotated by the label angle about the anchor."""
    w, h, below = _label_text(p, doc.get("variant"))
    k = 1.0 / (doc_fit(doc) * zoom)
    cx = p["label"]["x"] if x is None else x
    cy = p["label"]["y"] if y is None else y
    r = _drawn_box(cx, cy, w, h, below, k)
    return shapely.affinity.rotate(r, p["label"]["angle"], origin=(cx, cy)) if p["label"]["angle"] else r


def label_states(doc: dict, p: dict, x: float | None = None, y: float | None = None, zoom: float = ZOOM) -> list:
    """Every box the label of province `p` can take in the app at `zoom`: where it stands, and below the token of
    each unit anchor of `p` (coast nodes too) that would cover it. Mirrors MapView.drawLabel: the token test is
    on the unrotated text box in screen px, the shift is d.y + (token + h) / 2 + 1 dp, and the moved label is
    drawn at angle 0."""
    return [b for _, b in _states(doc, p, x, y, zoom)]


def _states(doc: dict, p: dict, x: float | None = None, y: float | None = None, zoom: float = ZOOM) -> list:
    """label_states as (node, box): None for the standing box, else the unit node whose token pushes it there."""
    out = [(None, label_box(doc, p, x, y, zoom))]
    w, h, below = _label_text(p, doc.get("variant"))
    fz = doc_fit(doc) * zoom
    tok = token_px(zoom)
    cx = p["label"]["x"] if x is None else x
    cy = p["label"]["y"] if y is None else y
    for node in sorted(doc["anchors"]["unit"]):
        if node.split("/")[0] != p["id"]:
            continue
        ux, uy = doc["anchors"]["unit"][node]
        dx, dy = (ux - cx) * fz, (uy - cy) * fz
        if abs(dx) < (w + tok) / 2 and abs(dy) < (h + tok) / 2:
            sy = cy + (dy + (tok + h) / 2 + DENSITY) / fz
            out.append((node, _drawn_box(cx, sy, w, h, below, 1.0 / fz)))
    return out


def footprint(doc: dict, p: dict, x: float | None = None, y: float | None = None, zoom: float = ZOOM):
    """Union of label_states: everywhere the label of `p` can be drawn."""
    return shapely.union_all(label_states(doc, p, x, y, zoom))


def overlaps(doc: dict, zoom: float = ZOOM, boxes: dict | None = None, occupied: bool = True) -> list[tuple[str, str, float]]:
    """Pairs of province labels that can overlap at `zoom` (footprints; only the standing boxes when `occupied`
    is False), with the overlap area (map units²)."""
    shape = footprint if occupied else label_box
    boxes = boxes or {p["id"]: shape(doc, p, zoom=zoom) for p in doc["provinces"]}
    ids = sorted(boxes)
    tree = shapely.STRtree([boxes[i] for i in ids])
    out = []
    for a_i, a in enumerate(ids):
        for b_i in sorted(int(j) for j in tree.query(boxes[a])):
            if b_i > a_i:
                ov = boxes[a].intersection(boxes[ids[b_i]]).area
                if ov > 0:
                    out.append((a, ids[b_i], ov))
    return out


def token_discs(doc: dict, zoom: float = ZOOM) -> list[tuple[str, str, object]]:
    """(province, node, disc) for every unit anchor: where a unit token is drawn at `zoom`."""
    r = token_units(doc, zoom) / 2
    return [(n.split("/")[0], n, Point(*doc["anchors"]["unit"][n]).buffer(r, quad_segs=8)) for n in sorted(doc["anchors"]["unit"])]


def under_tokens(doc: dict, zoom: float = ZOOM, min_area: float = 0.01) -> list[tuple[str, str, float]]:
    """(province, node, area): a label footprint lying under the token of another province's unit anchor."""
    discs = token_discs(doc, zoom)
    tree = shapely.STRtree([d for _, _, d in discs])
    out = []
    for p in doc["provinces"]:
        fp = footprint(doc, p, zoom=zoom)
        for j in sorted(int(j) for j in tree.query(fp)):
            base, node, d = discs[j]
            if base != p["id"]:
                ov = fp.intersection(d).area
                if ov > min_area:
                    out.append((p["id"], node, ov))
    return out


COVER_LABEL, COVER_TOKEN = 0.05, 0.15  # a token over a label box hides it when it covers this share of either


def covered_labels(doc: dict, zoom: float = ZOOM) -> list[tuple[str, int, str, float]]:
    """(province, state, node, share of the box): a box the label can take (label_states: 0 standing, then each
    shift) that the token of another province's unit anchor covers by more than COVER_LABEL of the box or
    COVER_TOKEN of the token. Below that a token only touches the end of a letter and the name stays readable;
    spread still pushes every overlap to the least area it can find."""
    discs = token_discs(doc, zoom)
    tree = shapely.STRtree([d for _, _, d in discs])
    out = []
    for p in doc["provinces"]:
        for k, b in enumerate(label_states(doc, p, zoom=zoom)):
            for j in sorted(int(j) for j in tree.query(b)):
                base, node, d = discs[j]
                ov = b.intersection(d).area
                if base != p["id"] and (ov > COVER_LABEL * b.area or ov > COVER_TOKEN * d.area):
                    out.append((p["id"], k, node, round(ov / b.area, 3)))
    return out


def marker_radius(doc: dict, zoom: float) -> float:
    """Radius in map units of a supply-centre marker drawn at `zoom` (MapView.drawOverlay: SC_RADIUS grown by
    zoom^0.35 like the token), with PAD_PX."""
    return (SC_DP * DENSITY * zoom ** 0.35 + PAD_PX) / (doc_fit(doc) * zoom)


def marker_discs(doc: dict, zoom: float) -> list[tuple[str, object]]:
    r = marker_radius(doc, zoom)
    return [(s, Point(*doc["anchors"]["sc"][s]).buffer(r, quad_segs=8)) for s in sorted(doc["anchors"]["sc"])]


def token_touches_marker(doc: dict, token_at, marker_at, zoom: float) -> bool:
    """MarkerLayers.tokenTouchesMarker: the app draws a marker that a token's square may touch above the tokens and
    the labels."""
    reach = token_units(doc, zoom) / 2 + (SC_DP * DENSITY * zoom ** 0.35) / (doc_fit(doc) * zoom)
    return abs(token_at[0] - marker_at[0]) < reach and abs(token_at[1] - marker_at[1]) < reach


def marker_overlaps(doc: dict, zoom: float = 1.0) -> list[tuple[str, str, float]]:
    """Pairs of supply-centre markers that cover each other at `zoom` (zoom 1 is the worst: the markers keep their
    screen size while the map shrinks), with the distance between them."""
    sc = doc["anchors"]["sc"]
    d = 2 * marker_radius(doc, zoom)
    ids = sorted(sc)
    return [(a, b, round(math.dist(sc[a], sc[b]), 1)) for i, a in enumerate(ids) for b in ids[i + 1:] if math.dist(sc[a], sc[b]) < d]


def marker_room(doc: dict, p: str, ground, zoom: float = 1.0):
    """Where the marker of `p` may stand at `zoom` without crossing its province's border, a coast or a lake drawn
    on it (`ground`: the province as the tiles draw it) and SC_MIN_SEP clear of its unit anchors; empty when the
    province has no such room."""
    from mapgen.anchors import SC_MIN_SEP

    units = [Point(*xy).buffer(SC_MIN_SEP, quad_segs=8) for n, xy in sorted(doc["anchors"]["unit"].items()) if n.split("/")[0] == p]
    return ground.buffer(-marker_radius(doc, zoom)).difference(shapely.union_all(units))


def marker_covers(doc: dict, grounds: dict, state: dict) -> dict:
    """For each supply centre: what the app may draw over its marker inside its province: the power names at zoom 1
    for `state` (power_boxes) and every box the province labels can take at zoom ZOOM (label_states)."""
    names = list(power_boxes(doc, state).values())
    labels = [b for p in doc["provinces"] for b in label_states(doc, p)]
    tree = shapely.STRtree(names + labels)
    out = {}
    for s in sorted(doc["anchors"]["sc"]):
        g = grounds[s]
        hit = [tree.geometries[int(j)] for j in sorted(tree.query(g))]
        out[s] = shapely.union_all(hit).intersection(g) if hit else shapely.Polygon()
    return out


def markers_off_ground(doc: dict, grounds: dict, zoom: float = 1.0, covers: dict | None = None) -> list[tuple[str, float]]:
    """(SC, share of the marker outside): markers that cross their province's border, a coast or a lake at `zoom`
    although the province has room for them (marker_room) clear of what is drawn over markers there (`covers`,
    marker_covers). The border and coast lines are ink like the marker's ring, so a marker on them reads as
    partly hidden; under a label or a power name it is hidden more."""
    covers = covers or {}
    out = []
    for s, d in marker_discs(doc, zoom):
        g = grounds[s]
        room = marker_room(doc, s, g, zoom)
        if s in covers:
            room = room.difference(covers[s].buffer(marker_radius(doc, zoom), quad_segs=8))
        if not g.contains(d) and not room.is_empty:
            out.append((s, round(d.difference(g).area / d.area, 3)))
    return out


# a label or power name over a supply-centre marker hides it when it covers more than this share of the marker
# disc (with PAD_PX): below that the ring still shows on three sides
COVER_MARKER = 0.25


def labels_over_markers(doc: dict, zoom: float = ZOOM, share: float = COVER_MARKER) -> list[tuple[str, int, str, float]]:
    """(province, state, SC, share of the marker): a box the label can take (label_states: 0 standing, then each
    shift below one of its unit tokens) that covers a supply-centre marker at `zoom`. The app draws the markers
    under the labels, except a marker that a token may touch (token_touches_marker): a label pushed below its own
    token never hides a marker that token touches."""
    unit = doc["anchors"]["unit"]
    sc = doc["anchors"]["sc"]
    discs = marker_discs(doc, zoom)
    tree = shapely.STRtree([d for _, d in discs])
    out = []
    for p in doc["provinces"]:
        for k, (node, b) in enumerate(_states(doc, p, zoom=zoom)):
            for j in sorted(int(j) for j in tree.query(b)):
                s, d = discs[j]
                if node is not None and token_touches_marker(doc, unit[node], sc[s], zoom):
                    continue
                ov = b.intersection(d).area
                if ov > share * d.area:
                    out.append((p["id"], k, s, round(ov / d.area, 3)))
    return out


def power_names(locale_file: str = "android/shared/src/commonMain/composeResources/values/strings.xml") -> dict:
    """The app's power names (string resources power_*, default locale) by resource key."""
    import xml.etree.ElementTree as ET

    root = ET.parse(paths.repo_root() / locale_file).getroot()
    return {e.get("name"): (e.text or "") for e in root.iter("string") if (e.get("name") or "").startswith("power_")}


def power_key(nation: str) -> str:
    """MapLabels.powerNameKey."""
    import re

    return "power_" + re.sub(r"[^a-z0-9]", "_", nation.lower())


_SHIFTS_X = (-0.5, 0.0, 0.5)
_SHIFTS_Y = (-1.0, -0.5, 0.0, 0.5, 1.0)


def power_layout(doc: dict, state: dict, fit: float | None = None) -> dict[str, tuple[float, float]]:
    """MapView.placePowerLabels + PowerLabelLayout.place: where the app centres each power name at zoom 1 for the
    game state `state` (core State JSON: units, control) at `fit` (default the reference fit)."""
    fit = fit or doc_fit(doc)
    names = power_names()
    unit, sc = doc["anchors"]["unit"], doc["anchors"]["sc"]
    halo = HALO_DP * DENSITY
    in_play = set(state.get("control", {}).values()) | {u["nation"] for u in state.get("units", [])}
    shown = [n for n in doc["powers"] if n in in_play] or list(doc["powers"])

    def square(at, px):
        r = px / fit / 2
        return (at[0] - r, at[1] - r, at[0] + r, at[1] + r)

    obstacles = [square(unit[u["province"]], TOKEN_DP * DENSITY) for u in state.get("units", []) if u["province"] in unit]
    obstacles += [square(xy, 2 * SC_DP * DENSITY) for xy in sc.values()]
    label_at = {p["id"]: (p["label"]["x"], p["label"]["y"]) for p in doc["provinces"]}
    control = state.get("control", {})
    reqs = []
    for n in shown:
        own = list(dict.fromkeys([k for k in sorted(control) if control[k] == n] + list(doc["powers"][n]["home"])))
        bases = [tuple(q) for i in own for q in (label_at.get(i), unit.get(i)) if q is not None]
        w, h = text_px(names.get(power_key(n), n), POWER_SP, POWER_SPACING, POWER_FONT)
        reqs.append((n, (w + halo) / fit, (h + halo) / fit, bases, tuple(power_anchor(doc, n))))

    def overlap(a, b):
        w = min(a[2], b[2]) - max(a[0], b[0])
        h = min(a[3], b[3]) - max(a[1], b[1])
        return w * h if w > 0 and h > 0 else 0.0

    bounds = (0.0, 0.0, float(doc["width"]), float(doc["height"]))
    placed, out = [], {}
    for n, w, h, bases, pref in sorted(reqs, key=lambda r: -r[1]):
        gap = 0.4 * h
        best, best_score = pref, math.inf
        for b in dict.fromkeys(bases + [pref]):
            for sx in _SHIFTS_X:
                for sy in _SHIFTS_Y:
                    c = (b[0] + sx * w, b[1] + sy * h)
                    rect = (c[0] - w / 2, c[1] - h / 2, c[0] + w / 2, c[1] + h / 2)
                    covered = sum(overlap(rect, o) for o in obstacles)
                    covered += sum(4.0 * overlap(rect, (p[0] - gap, p[1] - gap, p[2] + gap, p[3] + gap)) for p in placed)
                    covered += 4.0 * (w * h - overlap(rect, bounds))
                    score = covered + 0.02 * math.dist(c, pref) * h
                    if score < best_score:
                        best_score, best = score, c
        out[n] = best
        placed.append((best[0] - w / 2, best[1] - h / 2, best[0] + w / 2, best[1] + h / 2))
    return out


# Draw order at zoom 1 (MapView overlayLayers): the app draws every supply-centre marker above the power names
# (architecture §5.2), so a large power name ("Confederacy" over North Carolina) never hides a marker.
MARKERS_OVER_POWER_NAMES = True


def power_names_over_markers(doc: dict, state: dict, share: float = COVER_MARKER,
                             markers_over: bool | None = None) -> list[tuple[str, str, float]]:
    """(power, SC, share of the marker): a power name, placed as the app places it at zoom 1 for `state`
    (power_layout), that hides a supply-centre marker. With the markers drawn above the names
    (`markers_over`, default MARKERS_OVER_POWER_NAMES) none is hidden; with them below, a name hides a marker it
    covers by more than `share`, except a marker a unit token may touch (drawn above the names and the tokens)."""
    if MARKERS_OVER_POWER_NAMES if markers_over is None else markers_over:
        return []
    unit, sc = doc["anchors"]["unit"], doc["anchors"]["sc"]
    tokens = [unit[u["province"]] for u in state.get("units", []) if u["province"] in unit]
    discs = marker_discs(doc, 1.0)
    out = []
    for n, b in sorted(power_boxes(doc, state).items()):
        for s, d in discs:
            if any(token_touches_marker(doc, t, sc[s], 1.0) for t in tokens):
                continue
            ov = b.intersection(d).area
            if ov > share * d.area:
                out.append((n, s, round(ov / d.area, 3)))
    return out


def power_boxes(doc: dict, state: dict) -> dict:
    """The power names as the app draws them at zoom 1 for `state` (power_layout), as ink boxes in map units."""
    fit = doc_fit(doc)
    names = power_names()
    out = {}
    for n, (x, y) in sorted(power_layout(doc, state).items()):
        text = names.get(power_key(n), n)
        w, h = text_px(text, POWER_SP, POWER_SPACING, POWER_FONT)
        out[n] = _drawn_box(x, y, w, h, ink_below_px(text, POWER_SP, POWER_FONT), 1.0 / fit)
    return out


def power_fit(doc: dict) -> float:
    """The fit power names are checked at: the reference fit, but at most POWER_FIT (a map area ~1024 px wide for
    a 4096-wide map: a small screen or a wide order panel; classical's reference fit is 0.248 already)."""
    return min(doc_fit(doc), POWER_FIT)


def power_anchor(doc: dict, nation: str, labels: dict | None = None) -> tuple[float, float]:
    """MapModel.powerLabelAnchors: the label anchor (from `labels`, id -> (x, y); default the doc's) of the home
    province without a supply centre nearest to the mean of the home unit anchors; the mean when there is none."""
    units, sc = doc["anchors"]["unit"], doc["anchors"]["sc"]
    labels = labels or {p["id"]: (p["label"]["x"], p["label"]["y"]) for p in doc["provinces"]}
    home = doc["powers"][nation]["home"]
    pts = [units[h] for h in home if h in units]
    mean = (sum(q[0] for q in pts) / len(pts), sum(q[1] for q in pts) / len(pts)) if pts else (0.0, 0.0)
    cands = [tuple(labels[h]) for h in home if h not in sc and h in labels]
    return min(cands, key=lambda q: math.dist(q, mean)) if cands else mean


def power_province(doc: dict, nation: str, labels: dict) -> str | None:
    """The home province whose label anchor carries the power name, or None when the app uses the mean."""
    at = power_anchor(doc, nation, labels)
    home = [h for h in doc["powers"][nation]["home"] if h not in doc["anchors"]["sc"] and h in labels]
    return next((h for h in home if tuple(labels[h]) == tuple(at)), None)


def power_box(doc: dict, nation: str, at: tuple[float, float]):
    """The power name at `at` in map units at zoom 1 and power_fit."""
    w, h = text_px(nation, POWER_SP, POWER_SPACING, POWER_FONT)
    k = 1.0 / power_fit(doc)
    hw, hh = (w / 2 + PAD_PX) * k, (h / 2 + PAD_PX) * k
    return box(at[0] - hw, at[1] - hh, at[0] + hw, at[1] + hh)


def power_outside(doc: dict, nation: str, at: tuple[float, float]) -> float:
    """Area of the power name's box outside the map (0 when it fits)."""
    b = power_box(doc, nation, at)
    return b.area - b.intersection(box(0, 0, doc["width"], doc["height"])).area


def power_cut(doc: dict) -> list[str]:
    """Powers whose name the app would cut at the map edge at zoom 1."""
    return [n for n in sorted(doc["powers"]) if power_outside(doc, n, power_anchor(doc, n)) > 0]


OUTSIDE_COST = 1000.0
TILTS = (-30, -15, 15, 30)  # degrees: angles spread tries for a label that has no clear point level or at its own angle


def small(doc: dict, prov: dict, shape, zoom: float = ZOOM) -> bool:
    """The province is smaller than its own label at `zoom`."""
    return label_box(doc, prov, zoom=zoom).area > shape.area


def outside_reach(doc: dict, prov: dict, shape, zoom: float = ZOOM) -> float:
    """How far outside a small province (small) its label anchor may stand: half a unit token."""
    return token_units(doc, zoom) / 2


def spread(doc: dict, shapes: dict, zoom: float = ZOOM, rounds: int = 8, grid: int = 48,
           keep: frozenset = frozenset()) -> dict[str, dict]:
    """Move labels to other points inside their provinces until no two footprints overlap, no footprint lies under
    another province's unit token and no power name is cut at the map edge (or no move helps). A rotated label
    may also be laid level (angle 0) where that clears it. Deterministic: provinces in id order, candidates on a
    fixed grid, ties to the nearest point. Greedy single moves first; where they get stuck in a crowd, the two
    labels of an overlapping pair are placed together (pair_move), then the greedy pass runs again. Labels in
    `keep` never move; the others are placed around them. Supply-centre markers are fixed obstacles too
    (labels_over_markers: the app draws them under the labels); every candidate anchor lies inside the province."""

    provs = {p["id"]: p for p in doc["provinces"]}
    orig = {i: p["label"]["angle"] for i, p in provs.items()}
    state = {i: (p["label"]["x"], p["label"]["y"], p["label"]["angle"]) for i, p in provs.items()}
    discs = token_discs(doc, zoom)
    reach = max(text_px(p.get("name") or p["id"], LAND_SP, LAND_SPACING)[0] for p in provs.values()) / (doc_fit(doc) * zoom)
    tokens = {}
    for i in provs:
        zone = shapes[i].envelope.buffer(reach + token_units(doc, zoom))
        tokens[i] = shapely.union_all([d for base, _, d in discs if base != i and d.intersects(zone)] or [shapely.Polygon()])
    unit, sc = doc["anchors"]["unit"], doc["anchors"]["sc"]
    mdiscs = marker_discs(doc, zoom)
    markers = {}
    for i in provs:
        zone = shapes[i].envelope.buffer(reach + token_units(doc, zoom))
        markers[i] = [(s, d) for s, d in mdiscs if d.intersects(zone)]
    under_marks = {}

    def fp(i, s):
        """Footprint of label i at candidate s; the area it covers of supply-centre markers goes to under_marks."""
        states = _states(doc, dict(provs[i], label=dict(provs[i]["label"], angle=s[2])), s[0], s[1], zoom=zoom)
        area = 0.0
        for node, b in states:
            for m, d in markers[i]:
                if node is None or not token_touches_marker(doc, unit[node], sc[m], zoom):
                    ov = b.intersection(d).area
                    area += ov if ov > COVER_MARKER * d.area else 0.0
        f = shapely.union_all([b for _, b in states])
        under_marks[(i, s)] = area
        return f

    inside = {i: shapes[i].buffer(-0.5) for i in provs}

    def cost(i, s):
        """How far a candidate is from where the label stands; laying a rotated label level costs ANGLE_COST, and
        standing outside the province costs OUTSIDE_COST."""
        out = 0.0 if inside[i].contains(Point(s[:2])) else OUTSIDE_COST
        return math.dist(s[:2], state[i][:2]) + (ANGLE_COST if s[2] != orig[i] else 0.0) + out

    def carriers_now() -> dict:
        labels = {i: s[:2] for i, s in state.items()}
        out = {}
        for n in sorted(doc["powers"]):
            pp = power_province(doc, n, labels)
            if pp is not None:
                out[pp] = n
        return out

    carriers = carriers_now()

    def fixed(i, s, b) -> float:
        """Overlap with what other labels do not move: foreign tokens, supply-centre markers, and the map edge for a
        power name. `b` is fp(i, s)."""
        out = b.intersection(tokens[i]).area + under_marks[(i, s)]
        if i in carriers:
            out += power_outside(doc, carriers[i], s[:2])
        return out

    boxes = {i: fp(i, state[i]) for i in provs}

    def candidates(i, tilt=False):
        """Grid points inside the province at the label's angle and level; with `tilt`, at the TILTS instead
        (for a label that has no clear point otherwise)."""
        if i in keep:
            return [] if tilt else [state[i]]
        # a province smaller than its own label (coldwar Albania, 24 x 41 units under a 72 x 31 label) may have it
        # stand just outside, within outside_reach: candidates are ranked by overlap first, so an outside point
        # wins only where no inside point is clear
        inner = shapes[i].buffer(outside_reach(doc, provs[i], shapes[i], zoom)) if small(doc, provs[i], shapes[i], zoom) else inside[i]
        x0, y0, x1, y1 = inner.bounds
        step = max((x1 - x0), (y1 - y0)) / grid
        pts = ((round(x0 + gx * step, 1), round(y0 + gy * step, 1)) for gx in range(grid + 1) for gy in range(grid + 1))
        angles = [a for a in TILTS if a not in (orig[i], 0)] if tilt else ([orig[i], 0] if orig[i] else [0])
        return [(*q, a) for q in pts if inner.contains(Point(q)) for a in angles]

    def bad_ids():
        bad = set()
        for a, b, _ in overlaps(doc, zoom, boxes):
            bad |= {a, b}
        return sorted(bad | {i for i in provs if fixed(i, state[i], boxes[i]) > 0})

    def greedy():
        nonlocal carriers
        for _ in range(rounds):
            carriers = carriers_now()
            bad = bad_ids()
            if not bad:
                return
            moved = False
            for i in bad:
                others = shapely.union_all([boxes[j] for j in sorted(boxes) if j != i])
                cur = boxes[i].intersection(others).area + fixed(i, state[i], boxes[i])
                if cur == 0:
                    continue
                best = (cur, 0.0, state[i])
                for tilt in (False, True):
                    if tilt and best[0] == 0:
                        break
                    for s in candidates(i, tilt):
                        b = fp(i, s)
                        score = (b.intersection(others).area + fixed(i, s, b), cost(i, s))
                        if score < best[:2]:
                            best = (*score, s)
                if best[2] != state[i]:
                    state[i] = best[2]
                    boxes[i] = fp(i, state[i])
                    moved = True
            if not moved:
                return

    def pair_move(a, b) -> bool:
        """Place a and b together: the two candidates, each clear of every other label, of foreign tokens and of
        each other, with the least total cost."""
        rest = shapely.union_all([boxes[j] for j in sorted(boxes) if j not in (a, b)])
        clear = {}
        for i in (a, b):
            clear[i] = []
            for tilt in (False, True):
                if tilt and clear[i]:
                    break
                for s in candidates(i, tilt):
                    bx = fp(i, s)
                    if bx.intersection(rest).area == 0 and fixed(i, s, bx) == 0:
                        clear[i].append((cost(i, s), s, bx))
            clear[i].sort(key=lambda t: (t[0], t[1]))
        best = None
        for da, sa, ba in clear[a]:
            if best is not None and da >= best[0]:
                break
            for db, sb, bb in clear[b]:
                if best is not None and da + db >= best[0]:
                    break
                if ba.intersection(bb).area == 0:
                    best = (da + db, sa, ba, sb, bb)
                    break
        if best is None:
            return False
        _, state[a], boxes[a], state[b], boxes[b] = best
        return True

    greedy()
    for _ in range(rounds):
        bad = overlaps(doc, zoom, boxes)
        moved = [pair_move(a, b) for a, b, _ in sorted(bad) if boxes[a].intersection(boxes[b]).area > 0]
        if not any(moved):
            break
        greedy()
    return {i: _label_dict(s, provs[i]["label"].get("short", False)) for i, s in state.items()}


def _label_dict(s, short: bool) -> dict:
    out = {"x": float(s[0]), "y": float(s[1]), "angle": int(s[2])}
    if short:
        out["short"] = True
    return out


def label_trouble(doc: dict, pid: str, zoom: float = ZOOM) -> bool:
    """True when the label of `pid` breaks a real-layout check at `zoom` (the tests' rules): its footprint overlaps
    another footprint (overlaps), a foreign token covers one of its boxes (covered_labels) or one of its boxes
    covers a supply-centre marker (labels_over_markers)."""
    provs = {p["id"]: p for p in doc["provinces"]}
    p = provs[pid]
    f = footprint(doc, p, zoom=zoom)
    for q in doc["provinces"]:
        if q["id"] != pid and f.intersection(footprint(doc, q, zoom=zoom)).area > 0:
            return True
    unit, sc = doc["anchors"]["unit"], doc["anchors"]["sc"]
    discs = token_discs(doc, zoom)
    mdiscs = marker_discs(doc, zoom)
    for node, b in _states(doc, p, zoom=zoom):
        for base, _, d in discs:
            ov = b.intersection(d).area
            if base != pid and (ov > COVER_LABEL * b.area or ov > COVER_TOKEN * d.area):
                return True
        for s, d in mdiscs:
            if node is not None and token_touches_marker(doc, unit[node], sc[s], zoom):
                continue
            if b.intersection(d).area > COVER_MARKER * d.area:
                return True
    return False


def stands_inside(doc: dict, p: dict, shape, zoom: float = ZOOM) -> bool:
    """The label anchor of `p` lies inside its province, or within outside_reach of a province smaller than the
    label (a short form is small enough to stand inside where its full name could not)."""
    at = Point(p["label"]["x"], p["label"]["y"])
    if small(doc, p, shape, zoom):
        return shape.distance(at) <= outside_reach(doc, p, shape, zoom)
    return shape.contains(at)


class _Room:
    """What the label of one province must stay clear of at `zoom`: the other labels' footprints, the tokens of
    other provinces' unit anchors and (beyond COVER_MARKER) the supply-centre markers; the power name it may
    carry must stay inside the map. Strictly clear means no token touches the label at all; otherwise a token may
    cover as much as the tests allow (covered_labels: COVER_LABEL of the box, COVER_TOKEN of the token)."""

    def __init__(self, doc: dict, shapes: dict, pid: str, zoom: float):
        self.doc, self.zoom, self.pid = doc, zoom, pid
        self.prov = next(p for p in doc["provinces"] if p["id"] == pid)
        self.shape = shapes[pid]
        self.others = shapely.STRtree([footprint(doc, p, zoom=zoom) for p in doc["provinces"] if p["id"] != pid])
        self.tokens = shapely.STRtree([d for base, _, d in token_discs(doc, zoom) if base != pid])
        self.markers = marker_discs(doc, zoom)
        self.mtree = shapely.STRtree([d for _, d in self.markers])
        labels = {p["id"]: (p["label"]["x"], p["label"]["y"]) for p in doc["provinces"]}
        self.carrier = next((n for n in sorted(doc["powers"]) if power_province(doc, n, labels) == pid), None)

    def stands(self, label: dict) -> bool:
        return stands_inside(self.doc, dict(self.prov, label=label), self.shape, self.zoom)

    def clear(self, label: dict, lenient: bool = False) -> bool:
        if not self.stands(label):
            return False
        p = dict(self.prov, label=label)
        unit, sc = self.doc["anchors"]["unit"], self.doc["anchors"]["sc"]
        states = _states(self.doc, p, zoom=self.zoom)
        for _, b in states:
            for j in self.others.query(b, predicate="intersects"):
                if b.intersection(self.others.geometries[int(j)]).area > 0:
                    return False
        for _, b in states:
            for j in self.tokens.query(b, predicate="intersects"):
                d = self.tokens.geometries[int(j)]
                ov = b.intersection(d).area
                if (ov > COVER_LABEL * b.area or ov > COVER_TOKEN * d.area) if lenient else ov > 0:
                    return False
        for node, b in states:
            for j in sorted(int(j) for j in self.mtree.query(b)):
                s, d = self.markers[j]
                if node is not None and token_touches_marker(self.doc, unit[node], sc[s], self.zoom):
                    continue
                if b.intersection(d).area > COVER_MARKER * d.area:
                    return False
        if self.carrier is not None and power_outside(self.doc, self.carrier, (label["x"], label["y"])) > 0:
            return False
        return True

    def candidates(self, label: dict, grid: int) -> list[dict]:
        """labels.spread's candidates for this label, nearest first: grid points inside the province (a little
        outside for a province smaller than its label) at its own angle and level, then at the TILTS."""
        doc, prov, shape = self.doc, dict(self.prov, label=label), self.shape
        inner = shape.buffer(outside_reach(doc, prov, shape, self.zoom)) if small(doc, prov, shape, self.zoom) else shape.buffer(-0.5)
        if inner.is_empty:
            return []
        x0, y0, x1, y1 = inner.bounds
        step = max((x1 - x0), (y1 - y0)) / grid
        pts = [(round(x0 + gx * step, 1), round(y0 + gy * step, 1)) for gx in range(grid + 1) for gy in range(grid + 1)]
        pts = [q for q in pts if inner.contains(Point(q))]
        own = label["angle"]
        out = []
        for angles, extra in (([own, 0] if own else [0], 0.0), ([a for a in TILTS if a not in (own, 0)], 2 * ANGLE_COST)):
            for q in pts:
                for a in angles:
                    c = math.dist(q, (label["x"], label["y"])) + (ANGLE_COST if a != own else 0.0) + extra
                    out.append((c, q, a))
        out.sort()
        return [dict(label, x=float(q[0]), y=float(q[1]), angle=int(a)) for _, q, a in out]

    def best(self, label: dict, grid: int) -> dict | None:
        """The nearest strictly clear candidate of `label` (its own spot first), else the nearest clear one, or
        None. Every candidate stands in its province (stands)."""
        cands = [label] + self.candidates(label, grid)
        for lenient in (False, True):
            hit = next((c for c in cands if self.clear(c, lenient)), None)
            if hit is not None:
                return hit
        return None


def clear_spot(doc: dict, shapes: dict, pid: str, short: bool = False, zoom: float = ZOOM, grid: int = 48) -> dict | None:
    """Where the label of `pid` (its full name, or with `short` its short form) can stand clear of every other
    label, foreign token and supply-centre marker at `zoom` while the rest of the map stays as it is (_Room: the
    nearest strictly clear spot, else the nearest spot within the tests' token rule), or None when there is none."""
    prov = next(p for p in doc["provinces"] if p["id"] == pid)
    lab = {k: v for k, v in prov["label"].items() if k != "short"}
    if short:  # a short form (a few capitals) reads best level
        lab.update(angle=0, short=True)
    return _Room(doc, shapes, pid, zoom).best(lab, grid)


def inside_spot(doc: dict, shapes: dict, pid: str, short: bool = False, zoom: float = ZOOM, grid: int = 48) -> dict:
    """The label of `pid` where it stands now, or the nearest candidate that stands inside its province (_Room.stands)
    when it does not: the fallback for a label with no clear spot."""
    prov = next(p for p in doc["provinces"] if p["id"] == pid)
    lab = {k: v for k, v in prov["label"].items() if k != "short"}
    if short:
        lab.update(angle=0, short=True)
    room = _Room(doc, shapes, pid, zoom)
    return next((c for c in [lab] + room.candidates(lab, grid) if room.stands(c)), lab)


def shorten(doc: dict, shapes: dict, zoom: float = ZOOM, grid: int = 48, rounds: int = 6, log=None) -> list[str]:
    """Short labels where full names cannot fit (architecture §5.2). Every label that breaks a real-layout check
    (label_trouble) first moves its full name to the nearest clear spot (clear_spot); a label that has none is
    flagged `short` and its short form moves to the nearest clear spot. Last, a flagged label whose full name now
    fits somewhere loses the flag again, so a label is short only where its full name cannot stand clear on the
    final map. Deterministic: provinces in id order. Updates the labels of doc in place; returns the flagged ids."""
    provs = {p["id"]: p for p in doc["provinces"]}

    def put(i, lab, why):
        if log is not None and lab != provs[i]["label"]:
            log(f"labels: {i} {why} ({provs[i]['label']['x']:.0f},{provs[i]['label']['y']:.0f} -> {lab['x']:.0f},{lab['y']:.0f}, angle {lab['angle']}{', short' if lab.get('short') else ''})")
        provs[i]["label"] = lab

    def trouble(i):
        return not stands_inside(doc, provs[i], shapes[i], zoom) or label_trouble(doc, i, zoom)

    for _ in range(rounds):
        bad = [i for i in sorted(provs) if trouble(i)]
        if not bad:
            break
        changed = False
        for i in bad:  # full names first
            if provs[i]["label"].get("short") or not trouble(i):
                continue
            s = clear_spot(doc, shapes, i, zoom=zoom, grid=grid)
            if s is not None:
                put(i, s, "moved clear")
                changed = True
        for i in bad:
            if not trouble(i):
                continue
            s = clear_spot(doc, shapes, i, short=True, zoom=zoom, grid=grid)
            if s is None and (not provs[i]["label"].get("short") or not stands_inside(doc, provs[i], shapes[i], zoom)):
                s = inside_spot(doc, shapes, i, short=True, zoom=zoom, grid=grid)
            if s is not None:
                put(i, s, "short")
                changed = True
        if not changed:
            break
    for _ in range(rounds):
        changed = False
        for i in sorted(provs):
            if provs[i]["label"].get("short"):
                s = clear_spot(doc, shapes, i, zoom=zoom, grid=grid)
                if s is not None:
                    put(i, s, "full name fits again")
                    changed = True
        if not changed:
            break
    return sorted(i for i in provs if provs[i]["label"].get("short"))
