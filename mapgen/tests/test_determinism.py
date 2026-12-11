"""Determinism: two builds give byte-identical map.json; the committed asset equals a fresh build."""
from mapgen import build, paths


def test_two_builds_identical(built):
    again = build.run("classical", graph_file=None, do_export=False, log=lambda *a: None, with_tiles=False)
    assert again.text == built.text


def test_committed_asset_is_current(built):
    committed = paths.export_dir("classical") / "map.json"
    assert committed.exists(), committed
    assert committed.read_text() == built.text
