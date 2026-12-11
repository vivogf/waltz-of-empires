import pytest

from mapgen import build, export, paths

_BUILDS: dict = {}


def build_map(variant: str):
    """One build per variant and test session (no export, no tiles)."""
    if variant not in _BUILDS:
        _BUILDS[variant] = build.run(variant, do_export=False, log=lambda *a: None, with_tiles=False)
    return _BUILDS[variant]


def map_ids() -> list[str]:
    """Every map with a spec except classical (which has its own detailed tests)."""
    return sorted(p.name for p in (paths.mapgen_root() / "maps").iterdir() if (p / "spec.yaml").exists() and p.name != "classical")


@pytest.fixture(scope="session")
def built():
    b = build_map("classical")
    assert b.doc is not None, "\n".join(b.verify.lines())
    return b


@pytest.fixture(scope="session")
def doc(built):
    return built.doc


@pytest.fixture(scope="session")
def graph(built):
    return built.graph


@pytest.fixture(scope="session")
def shapes(doc):
    """Province polygons decoded from the map.json paths (what the app draws)."""
    return {p["id"]: export.decode(p["path"]) for p in doc["provinces"]}
