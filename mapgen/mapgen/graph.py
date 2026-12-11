"""The engine graph (graph.json from core/cmd/graphdump) as consumed by the build."""
from __future__ import annotations

import hashlib
import json
import os
import subprocess
from dataclasses import dataclass, field
from pathlib import Path

from mapgen.paths import repo_root


@dataclass
class Graph:
    variant: str
    nodes: dict[str, dict]  # id -> {kind, province, sc, name}
    edges: dict[tuple[str, str], frozenset[str]]  # sorted pair -> {"Land","Sea"}
    nations: list[str]
    home_scs: dict[str, list[str]]
    raw_sha256: str = ""
    path: str = ""
    raw: dict = field(default_factory=dict, repr=False)

    @property
    def provinces(self) -> list[str]:
        return sorted(n for n, d in self.nodes.items() if d["kind"] != "coast")

    @property
    def coast_nodes(self) -> list[str]:
        return sorted(n for n, d in self.nodes.items() if d["kind"] == "coast")

    @property
    def scs(self) -> list[str]:
        return sorted(n for n, d in self.nodes.items() if d["sc"])

    def kind(self, node: str) -> str:
        return self.nodes[node]["kind"]

    def is_sea(self, node: str) -> bool:
        return self.nodes[node]["kind"] == "sea"

    def neighbours(self, node: str) -> set[str]:
        return {b if a == node else a for (a, b) in self.edges if node in (a, b)}

    def province_pairs(self) -> set[tuple[str, str]]:
        """Base-province pairs with at least one edge between them or their coast nodes."""
        out = set()
        for a, b in self.edges:
            pa, pb = self.nodes[a]["province"], self.nodes[b]["province"]
            if pa != pb:
                out.add(tuple(sorted((pa, pb))))
        return out


def parse(data: bytes, path: str = "") -> Graph:
    raw = json.loads(data)
    nodes = {n["id"]: {"kind": n["kind"], "province": n["province"], "sc": bool(n["sc"]), "name": n["name"]} for n in raw["nodes"]}
    edges: dict[tuple[str, str], set[str]] = {}
    for e in raw["edges"]:
        key = tuple(sorted((e["from"], e["to"])))
        edges.setdefault(key, set()).update(e["flags"])
    return Graph(
        variant=raw["variant"],
        nodes=nodes,
        edges={k: frozenset(v) for k, v in sorted(edges.items())},
        nations=list(raw["nations"]),
        home_scs={k: list(v) for k, v in raw["homeSCs"].items()},
        raw_sha256=hashlib.sha256(data).hexdigest(),
        path=path,
        raw=raw,
    )


def dump(variant: str, dest: Path) -> Graph:
    """Run `go -C core run ./cmd/graphdump <variant>` and keep its exact bytes in dest."""
    env = dict(os.environ, GOFLAGS="-buildvcs=false", GOTOOLCHAIN="local")
    root = repo_root()
    res = subprocess.run(
        ["go", "-C", str(root / "core"), "run", "./cmd/graphdump", variant],
        capture_output=True, env=env, cwd=root, check=False,
    )
    if res.returncode != 0:
        raise RuntimeError(f"graphdump {variant} failed: {res.stderr.decode(errors='replace')}")
    dest.parent.mkdir(parents=True, exist_ok=True)
    dest.write_bytes(res.stdout)
    return parse(res.stdout, str(dest))


def start_state(variant: str) -> dict:
    """The core's start State of `variant` (corecli new, no human player): the units and control the app shows
    when a game begins."""
    env = dict(os.environ, GOFLAGS="-buildvcs=false", GOTOOLCHAIN="local")
    root = repo_root()
    config = json.dumps({"variant": variant, "seed": 1, "human": "", "botLevel": "random"})
    res = subprocess.run(["go", "-C", str(root / "core"), "run", "./cmd/corecli", "new", config],
                         capture_output=True, env=env, cwd=root, check=False)
    if res.returncode != 0:
        raise RuntimeError(f"corecli new {variant} failed: {res.stderr.decode(errors='replace')}")
    return json.loads(res.stdout)["state"]


def load(path: Path) -> Graph:
    return parse(path.read_bytes(), str(path))
