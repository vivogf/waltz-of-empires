"""Filesystem locations: mapgen root, data cache, map specs, repo root and export dir."""
from __future__ import annotations

import os
import subprocess
from pathlib import Path

PACKAGE_DIR = Path(__file__).resolve().parent


def mapgen_root() -> Path:
    """The mapgen project dir: the current dir if it holds maps/, else the package's parent."""
    env = os.environ.get("MAPGEN_ROOT")
    if env:
        return Path(env).resolve()
    cwd = Path.cwd().resolve()
    for d in (cwd, *cwd.parents):
        if (d / "pyproject.toml").exists() and (d / "maps").is_dir():
            return d
    return PACKAGE_DIR.parent


def cache_dir() -> Path:
    return mapgen_root() / ".cache"


def out_dir(variant: str) -> Path:
    return mapgen_root() / "out" / variant


def spec_path(variant: str) -> Path:
    return mapgen_root() / "maps" / variant / "spec.yaml"


def _is_repo(d: Path) -> bool:
    return (d / "core" / "go.mod").exists() and (d / "core" / "cmd" / "graphdump").is_dir()


def _git_toplevel() -> Path | None:
    """The git work tree that holds the current dir, or None outside git."""
    try:
        out = subprocess.run(
            ["git", "rev-parse", "--show-toplevel"],
            cwd=Path.cwd(), capture_output=True, text=True, check=True,
        ).stdout.strip()
    except (OSError, subprocess.CalledProcessError):
        return None
    return Path(out).resolve() if out else None


def repo_root() -> Path:
    env = os.environ.get("MAPGEN_REPO_ROOT")
    if env:
        return Path(env).resolve()
    for start in (mapgen_root(), PACKAGE_DIR):
        for d in (start, *start.parents):
            if _is_repo(d):
                return d
    # Last resort for a mapgen copy outside the repository (e.g. /tmp): the git tree of the current dir.
    top = _git_toplevel()
    if top is not None and _is_repo(top):
        return top
    raise RuntimeError("cannot find the repository root (core/cmd/graphdump); set MAPGEN_REPO_ROOT")


def export_dir(variant: str) -> Path:
    """App asset dir when mapgen runs inside the repo; a local dir for copies elsewhere."""
    root = mapgen_root()
    repo = repo_root()
    if root.parent == repo:
        return repo / "android" / "shared" / "src" / "commonMain" / "composeResources" / "files" / "maps" / variant
    return out_dir(variant) / "export"
