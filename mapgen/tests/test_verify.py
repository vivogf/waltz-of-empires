"""VERIFY gate: the clean build matches the engine graph; planted faults fail with an exact diff."""
import dataclasses
import hashlib
import math
import os
import subprocess

import shapely
from shapely.geometry import Point

from mapgen import build, geometry, paths
from mapgen.verify import verify


def _verify(b, geoms=None, coasts=None):
    res, _ = verify(geoms if geoms is not None else b.geoms, b.graph, coasts if coasts is not None else build.coast_points(b.spec, b.frame), b.spec.min_shared)
    return res


def test_clean_build_passes_verify(built):
    v = built.verify
    assert v.ok, "\n".join(v.lines())
    assert v.nodes == 81
    assert v.matched == v.expected
    # classical: 111 army and 148 fleet edges (coast nodes included)
    assert v.expected == {"Land": 111, "Sea": 148}


def test_build_consumes_fresh_graphdump(built):
    env = dict(os.environ, GOFLAGS="-buildvcs=false", GOTOOLCHAIN="local")
    root = paths.repo_root()
    fresh = subprocess.run(["go", "-C", str(root / "core"), "run", "./cmd/graphdump", "classical"], capture_output=True, env=env, check=True).stdout
    assert hashlib.sha256(fresh).hexdigest() == built.graph.raw_sha256
    with open(built.graph.path, "rb") as f:
        assert hashlib.sha256(f.read()).hexdigest() == built.graph.raw_sha256
    assert len(built.graph.nodes) == 81
    assert len(built.graph.provinces) == 75
    assert built.graph.coast_nodes == ["bul/ec", "bul/sc", "spa/nc", "spa/sc", "stp/nc", "stp/sc"]


def test_coast_subnodes_have_fleet_edges(built):
    adj = built.adjacency.edges
    for pair in [("bla", "bul/ec"), ("aeg", "bul/sc"), ("bar", "stp/nc"), ("bot", "stp/sc"), ("mid", "spa/nc"), ("gol", "spa/sc"), ("mid", "spa/sc"), ("por", "spa/nc"), ("por", "spa/sc")]:
        assert "Sea" in adj[tuple(sorted(pair))], pair
    assert ("aeg", "bul/ec") not in adj and ("bla", "bul/sc") not in adj


def test_planted_missing_edge(built):
    """Cut the Burgundy-Munich border (Alsace-Baden) with an impassable strip."""
    g = dict(built.geoms)
    strip = g["mun"].intersection(g["bur"].buffer(12))
    g["mun"] = geometry.polygonal(g["mun"].difference(strip))
    g["_imp"] = geometry.polygonal(shapely.union_all([g["_imp"], strip]))
    res = _verify(built, g)
    assert not res.ok
    assert ("bur", "mun", "Land") in res.missing
    assert any(line.strip() == "MISSING army edge bur-mun (in graph, not on the map)" for line in res.lines())


def test_planted_extra_edge(built):
    """Give the Odesa coast of Sevastopol to Ukraine: Ukraine gains a Black Sea coast."""
    g = dict(built.geoms)
    odesa = built.frame.point(30.73, 46.48)
    piece = g["sev"].intersection(odesa.buffer(40))
    g["sev"] = geometry.polygonal(g["sev"].difference(piece))
    g["ukr"] = geometry.polygonal(shapely.union_all([g["ukr"], piece]))
    res = _verify(built, g)
    assert not res.ok
    assert ("bla", "ukr", "Sea") in res.extra
    assert any(line.strip() == "EXTRA fleet edge bla-ukr (on the map, not in graph)" for line in res.lines())


def test_planted_wrong_coast_assignment(built):
    """Swap the coast points of Bulgaria: the Black Sea border moves from bul/ec to bul/sc."""
    coasts = build.coast_points(built.spec, built.frame)
    coasts["bul"] = {"bul/ec": coasts["bul"]["bul/sc"], "bul/sc": coasts["bul"]["bul/ec"]}
    res = _verify(built, coasts=coasts)
    assert not res.ok
    assert ("bla", "bul/ec", "Sea") in res.missing
    assert ("bla", "bul/sc", "Sea") in res.extra
    assert ("aeg", "bul/sc", "Sea") in res.missing
    assert ("aeg", "bul/ec", "Sea") in res.extra


def test_planted_seed_move_fails_full_pipeline(built):
    """Move the Odesa seed from Sevastopol to Ukraine in the spec and rebuild the geometry."""
    seeds = {k: list(v) for k, v in built.spec.seeds.items()}
    seeds["sev"].remove((30.73, 46.48))
    seeds["ukr"].append((30.73, 46.48))
    sp = dataclasses.replace(built.spec, seeds=seeds)
    geoms, _ = build.make_geometry(sp, built.frame, built.graph)
    res, _ = verify(geoms, built.graph, build.coast_points(sp, built.frame), sp.min_shared)
    assert not res.ok
    assert ("bla", "ukr", "Sea") in res.extra


def test_missing_geometry_is_reported(built):
    g = {k: v for k, v in built.geoms.items() if k != "boh"}
    res = _verify(built, g)
    assert not res.ok
    assert res.missing_geometry == ["boh"]
    assert ("boh", "mun", "Land") in res.missing


def test_build_cli_fails_on_mismatch(tmp_path, built):
    """`mapgen build` exits non-zero and prints the diff when the spec is wrong."""
    text = open(built.spec.path).read().replace("[30.73, 46.48], ", "")
    text = text.replace("  ukr: [[30.52, 50.45], ", "  ukr: [[30.52, 50.45], [30.73, 46.48], ")
    spec = tmp_path / "spec.yaml"
    spec.write_text(text)
    r = subprocess.run(["mapgen", "build", "classical", "--spec", str(spec), "--graph", built.graph.path, "--no-export"], capture_output=True, text=True)
    assert r.returncode == 1
    assert "EXTRA fleet edge bla-ukr" in r.stdout
    assert "verify: FAILED" in r.stdout
