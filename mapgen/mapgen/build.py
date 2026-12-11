"""`mapgen build <variant>`: graph -> geometry -> VERIFY gate -> anchors -> map.json export."""
from __future__ import annotations

import hashlib
import pickle
import sys
import time
from dataclasses import dataclass
from pathlib import Path

import shapely

from mapgen import anchors as anchors_mod
from mapgen import labels as labels_mod
from mapgen import export, fetch, geometry, graph as graph_mod, land as land_mod, paint, paths, preview, schematic, styles, tiles
from mapgen import spec as spec_mod
from mapgen.frame import Frame
from mapgen.verify import SPECK, Link, VerifyResult, enclave_parts, verify


class VerifyFailed(RuntimeError):
    pass


@dataclass
class Built:
    spec: object
    frame: Frame
    graph: object
    geoms: dict  # final integer geometry (decoded from the exported paths)
    verify: VerifyResult
    adjacency: object
    anchors: dict | None
    doc: dict | None
    text: str | None
    stats: dict
    tile_land: object = None  # land_mod.TileLand the tiles are baked from (None for schematic maps or no bake spec)

    @property
    def owned_water(self):
        return self.stats["report"].get("owned_water")


def marker_grounds(doc: dict, geoms: dict, tile_land) -> dict:
    """For each supply centre: its province as the tiles draw it (land, without the lakes painted on it), where the
    SC marker must stand (labels.markers_off_ground)."""
    out = {}
    for s in sorted(doc["anchors"]["sc"]):
        g = geoms[s]
        if tile_land is not None:
            g = shapely.make_valid(g.intersection(tile_land.land).difference(tile_land.lakes))
        out[s] = g
    return out


def coast_points(spec, frame) -> dict:
    return {p: {c: [frame.point(*q) for q in pts] for c, pts in sorted(cs.items())} for p, cs in sorted(spec.coasts.items())}


def load_atoms_cached(frame: Frame) -> list:
    """Projected admin-1 atoms, cached by data sha256 + frame (pure function of both)."""
    src = fetch.ensure("ne_10m_admin_1_states_provinces.zip")
    key = hashlib.sha256(repr((fetch.SOURCES[src.name].sha256, frame.crs, frame.xmin, frame.ymin, frame.xmax, frame.ymax, frame.width, shapely.__version__) + ((frame.seam_lon, "lon-180-180") if frame.seam_lon is not None else ())).encode()).hexdigest()[:16]
    cp = paths.cache_dir() / f"atoms-{key}.pickle"
    if cp.exists():
        return pickle.loads(cp.read_bytes())
    atoms = geometry.load_atoms(src, frame)
    cp.write_bytes(pickle.dumps(atoms))
    return atoms


def fill_gaps(geoms: dict, frame) -> dict:
    """Give every hole left in the coverage after simplification (tiny slivers where several thin parts meet)
    to the area with the longest border around it, so the shipped shapes tile the frame."""
    rest = frame.rect().difference(shapely.union_all(list(geoms.values())))
    out = dict(geoms)
    for gap in sorted(geometry.polys(rest), key=lambda p: p.bounds):
        if gap.area < 0.5:
            continue
        best = max(sorted(out), key=lambda k: gap.boundary.intersection(out[k].boundary).length)
        merged = geometry.polygonal(shapely.union_all([out[best], gap]))
        out[best] = export.decode(export.encode(shapely.orient_polygons(merged, exterior_cw=False)))
    return out


def absorb_specks(geoms: dict, graph, water, log=None) -> dict:
    """Give each land-locked speck (an enclave part of at most verify.SPECK map units^2: simplification leftovers,
    Baarle-style micro-enclaves, invisible even at 4x) to the neighbour with the longest border around it, so a
    province never ships an invisible exclave; a real exclave (West Berlin) is larger and must be pinned in
    verify.enclaves. `log` gets one line per speck moved."""
    out = dict(geoms)
    for _ in range(4):  # a speck can sit next to another one; recompute until none is left
        touched, moved = set(), False
        for p, q, around in enclave_parts(out, graph, water):
            if q.area > SPECK or not around or p in touched:
                continue
            best = max(around, key=lambda k: (q.boundary.intersection(out[k].boundary).length, k))
            if best in touched:
                continue
            if log is not None:
                c = q.representative_point()
                log(f"absorb: speck of {p} ({q.area:.1f} units^2 at {c.x:.0f},{c.y:.0f}) joins {best}")
            out[p] = export.decode(export.encode(shapely.orient_polygons(geometry.polygonal(out[p].difference(q)), exterior_cw=False)))
            merged = geometry.polygonal(shapely.union_all([out[best], q]))
            out[best] = export.decode(export.encode(shapely.orient_polygons(merged, exterior_cw=False)))
            touched |= {p, best}
            moved = True
        if not moved:
            break
    return out


def make_geometry(spec, frame, graph) -> tuple[dict, dict]:
    atoms = load_atoms_cached(frame)
    part = geometry.partition(spec, frame, graph, atoms)
    noded = geometry.node_coverage(part.raw, 1.0)
    simp = geometry.simplify_coverage(noded, frame.units(spec.simplify_km))
    # coverage_simplify can leave slivers of overlap or gap next to very thin parts; re-noding gives
    # every sliver to exactly one province, so the shipped polygons tile the frame.
    simp = {k: shapely.orient_polygons(g, exterior_cw=False) for k, g in geometry.node_coverage(simp, 1.0).items() if not g.is_empty}
    # Round-trip through the exported path encoding so every later step sees exactly the shipped shapes.
    final = {k: export.decode(export.encode(g)) for k, g in simp.items() if export.encode(g)}
    final = fill_gaps(final, frame)
    absorbed = []
    final = absorb_specks(final, graph, navigable_water(spec, frame, part.owned_water), absorbed.append)
    rep = dict(part.report, owned_water=part.owned_water, absorbed=absorbed)
    return final, rep


def navigable_water(spec, frame, owned_water):
    """Owned straits plus spec rivers (1 unit wide): water a land border may run along or cross."""
    parts = [owned_water] if owned_water is not None and not owned_water.is_empty else []
    for line in geometry.river_lines(spec, frame, "cut"):
        parts.append(line.buffer(1.0))
    return shapely.union_all(parts) if parts else None


def links(spec, frame) -> list:
    return [Link(d["a"], d["b"], frozenset(d["flags"]), frame.units(float(d["max_gap_km"])), d.get("note", "")) for d in spec.links]


def verify_map(sp, frame, g, geoms, owned_water):
    pins = [spec_mod.enclave_pin(e) if not isinstance(e, tuple) else e for e in sp.enclaves]
    return verify(geoms, g, coast_points(sp, frame), sp.min_shared, navigable_water(sp, frame, owned_water), sp.sea_like, links(sp, frame),
                  sp.multipart, [(i, frame.point(*at)) for i, at in pins], owned_water)



def bake_input(sp, frame, g, geoms, tile_land=None) -> styles.BakeInput:
    tl = tile_land if tile_land is not None else land_mod.tile_land(frame, g, geoms, geometry.extra_land_shape(sp, frame), float(sp.bake.get("lake_min_km2", land_mod.LAKE_MIN_KM2)), float(sp.bake.get("min_island_km2", 0)))
    return styles.BakeInput(frame, tl, sp.bake["etopo"], int(sp.bake["seed"]), int(sp.bake.get("graticule_deg", 5)), geometry.river_lines(sp, frame, "draw"))


def bake_tiles(sp, frame, g, geoms, doc, out: Path, dest: Path | None, log=print, tile_land=None) -> dict:
    inp = bake_input(sp, frame, g, geoms, tile_land)
    files = {}
    for st in sorted(sp.tiles):
        t0 = time.time()
        part = tiles.pyramid(st, inp, frame.width, frame.height, sp.tiles[st])
        files.update(part)
        log(f"tiles {st}: {len(part)} files, {sum(map(len, part.values()))} bytes, {time.time() - t0:.1f} s")
    tiles.write(files, out / "tiles", sorted(sp.tiles))
    if dest is not None:
        tiles.write(files, dest / "tiles", sorted(sp.tiles))
    sz = tiles.sizes(files)
    log("tiles: " + ", ".join(f"{st} {v / 1e6:.3f} MB" for st, v in sorted(sz.items())) + f", total {sum(sz.values()) / 1e6:.3f} MB")
    tiles.write_previews(out / "tiles", out, doc, frame, {k: tuple(v) for k, v in sp.bake.get("crops", {}).items()})
    return sz


def run(variant: str, spec_file: Path | None = None, graph_file: Path | None = None, do_export: bool = True, log=print, with_tiles: bool = True) -> Built:
    t0 = time.time()
    spec_path = Path(spec_file) if spec_file else paths.spec_path(variant)
    sp = None if schematic.is_schematic(spec_path) else spec_mod.load(spec_path)
    out = paths.out_dir(variant)
    out.mkdir(parents=True, exist_ok=True)
    if graph_file:
        g = graph_mod.load(graph_file)
    else:
        g = graph_mod.dump(variant, out / "graph.json")
    log(f"graph: {g.path} sha256 {g.raw_sha256} nodes {len(g.nodes)} ({len(g.provinces)} provinces + {len(g.coast_nodes)} coasts: {' '.join(g.coast_nodes)})")
    if sp is None:  # hand-designed schematic map (pure)
        dest = paths.export_dir(variant) if do_export else None
        res, doc, text, sizes = schematic.run(variant, spec_path, g, out, dest, log, with_tiles)
        sc = schematic.load(spec_path)
        geoms = {p: schematic.territory(sc, p) for p in g.provinces}
        stats = {"seconds": round(time.time() - t0, 1), "report": {}, "tiles": sizes}
        if text is not None:
            stats.update({"vertices": sum(export.vertex_count(p["path"]) for p in doc["provinces"]), "bytes": len(text.encode())})
        return Built(sc, None, g, geoms, res, None, None, doc, text, stats)
    frame = Frame.from_spec(sp)
    geoms, rep = make_geometry(sp, frame, g)
    for line in rep["absorbed"]:
        log(line)
    res, adj = verify_map(sp, frame, g, geoms, rep["owned_water"])
    for line in res.lines():
        log(line)
    (out / "verify.txt").write_text("\n".join(res.lines()) + "\n")
    stats = {"seconds": 0.0, "report": rep}
    try:
        preview.write_svg(out / "provinces.svg", frame, geoms, g, adj)
    except Exception as e:  # preview is a debugging aid only
        log(f"preview: skipped ({e})")
    if not res.ok:
        stats["seconds"] = round(time.time() - t0, 1)
        return Built(sp, frame, g, geoms, res, adj, None, None, None, stats)
    city = {p: frame.point(*sp.seeds[p][0]) for p in g.provinces}
    token = labels_mod.token_units({"variant": variant, "width": frame.width, "height": frame.height})
    anc = anchors_mod.compute(geoms, g, adj.coastlines, city, sp.labels, token, sp.units)
    tile_land = land_mod.tile_land(frame, g, geoms, geometry.extra_land_shape(sp, frame), float(sp.bake.get("lake_min_km2", land_mod.LAKE_MIN_KM2)), float(sp.bake.get("min_island_km2", 0))) if sp.bake else None
    paint_geoms = paint.province_paint(geoms, g, tile_land) if tile_land is not None else None
    doc = export.build_map_json(spec=sp, frame=frame, graph=g, geoms=geoms, anchors=anc, min_shared=sp.min_shared, paint_geoms=paint_geoms)
    if sp.label_spread:
        grounds = marker_grounds(doc, geoms, tile_land)

        def markers():
            for s, a, b in anchors_mod.place_markers(doc, grounds):
                log(f"anchors: SC marker {s} moved {a.distance(b):.1f} units ({a.x:.0f},{a.y:.0f} -> {b.x:.0f},{b.y:.0f}) to stand clear at 1x")

        def place():
            placed = labels_mod.spread(doc, geoms, keep=frozenset(sp.labels) if sp.labels_fixed else frozenset())
            for p in doc["provinces"]:
                p["label"] = placed[p["id"]]
                anc["labels"][p["id"]] = placed[p["id"]]

        markers()
        place()
        # a label still under another province's token: move a unit anchor, then place the markers and labels again
        moved = anchors_mod.clear_labels(doc, geoms, g, adj.coastlines, anc["radius"], city, token, fixed=frozenset(sp.units))
        for n, a, b in moved:
            log(f"anchors: {n} moved {a.distance(b):.1f} units ({a.x:.0f},{a.y:.0f} -> {b.x:.0f},{b.y:.0f}) to clear a label")
        if moved:
            markers()
            place()
        # a label (4x) or a power name (1x, at the game's start) the app draws over a supply-centre marker: move
        # the marker clear of them where its province has room, then place the labels again (power names follow)
        start = graph_mod.start_state(variant)
        for _ in range(3):
            if not (labels_mod.power_names_over_markers(doc, start) or labels_mod.labels_over_markers(doc)):
                break
            moves = anchors_mod.place_markers(doc, grounds, avoid=labels_mod.marker_covers(doc, grounds, start))
            for s, a, b in moves:
                log(f"anchors: SC marker {s} moved {a.distance(b):.1f} units ({a.x:.0f},{a.y:.0f} -> {b.x:.0f},{b.y:.0f}) from under a label")
            if not moves:
                break
            place()
        if sp.labels_short:
            # last, so the short flags are checked on the final anchors; spec labels may carry `short` from an
            # earlier solve, then the passes above already see the short boxes and nothing moves here
            labels_mod.shorten(doc, geoms, log=log)
            for p in doc["provinces"]:
                anc["labels"][p["id"]] = p["label"]
        for k in ("unit", "sc", "dislodged"):
            anc[k] = doc["anchors"][k]
    cut = labels_mod.power_cut(doc)
    if cut:  # the app would draw these power names cut at the map edge at zoom 1
        log(f"labels: FAILED: power name cut at the map edge: {' '.join(cut)} (move a label of a home without a supply centre inward)")
        stats.update({"seconds": round(time.time() - t0, 1), "power_cut": cut})
        return Built(sp, frame, g, geoms, res, adj, anc, doc, None, stats, tile_land)
    text = export.dumps(doc)
    verts = sum(export.vertex_count(p["path"]) for p in doc["provinces"])
    paint_verts = sum(export.vertex_count(p.get("paintPath", "")) for p in doc["provinces"])
    decor_verts = sum(export.vertex_count(p["path"]) for p in doc["decor"])
    stats.update({"vertices": verts + paint_verts, "logical_vertices": verts, "paint_vertices": paint_verts,
                  "decor_vertices": decor_verts, "all_vertices": verts + paint_verts + decor_verts,
                  "bytes": len(text.encode())})
    if variant == "classical" and verts + paint_verts > 25000:
        raise ValueError(f"classical vertex budget exceeded: {verts} logical + {paint_verts} paint")
    log(f"map.json: {len(doc['provinces'])} provinces, {verts} logical + {paint_verts} paint vertices, {len(text.encode())} bytes")
    log(f"vertices including existing decor: {verts + paint_verts + decor_verts} ({decor_verts} decor; province budget {verts + paint_verts}/25000)")
    (out / "map.json").write_text(text)
    if do_export:
        dest = paths.export_dir(variant)
        dest.mkdir(parents=True, exist_ok=True)
        (dest / "map.json").write_text(text)
        log(f"export: {dest / 'map.json'} sha256 {hashlib.sha256(text.encode()).hexdigest()}")
    if with_tiles:
        try:
            stats["tiles"] = bake_tiles(sp, frame, g, geoms, doc, out, paths.export_dir(variant) if do_export else None, log, tile_land)
        except (OSError, fetch.Unpinned) as e:  # an input raster cannot be fetched (no network, host blocked) or pinned
            stats["tiles_error"] = f"{type(e).__name__}: {e}"
            log(f"tiles: NOT baked: {stats['tiles_error']}")
    stats["seconds"] = round(time.time() - t0, 1)
    log(f"build: {variant} done in {stats['seconds']} s")
    return Built(sp, frame, g, geoms, res, adj, anc, doc, text, stats, tile_land)


def main_build(variant: str, spec_file: str | None, graph_file: str | None, do_export: bool, with_tiles: bool = True) -> int:
    b = run(variant, Path(spec_file) if spec_file else None, Path(graph_file) if graph_file else None, do_export, with_tiles=with_tiles)
    if not b.verify.ok:
        print(f"build: {variant} FAILED the verify gate (see diff above)", file=sys.stderr)
        return 1
    if b.stats.get("power_cut"):
        print(f"build: {variant} FAILED: power names cut at the map edge: {' '.join(b.stats['power_cut'])}", file=sys.stderr)
        return 1
    if "tiles_error" in b.stats:
        print(f"build: {variant} INCOMPLETE: map.json written, tiles not baked ({b.stats['tiles_error']})", file=sys.stderr)
        return 2
    return 0
