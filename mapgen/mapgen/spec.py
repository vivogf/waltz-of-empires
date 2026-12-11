"""Per-map inputs (maps/<variant>/spec.yaml)."""
from __future__ import annotations

from dataclasses import dataclass, field
from pathlib import Path

import yaml


@dataclass
class Spec:
    variant: str
    crs: str
    extent: tuple[float, float, float, float]  # projected metres: xmin, ymin, xmax, ymax
    width: int
    simplify_km: float
    min_island_km2: float
    close_km: float  # fill water inlets narrower than 2 * close_km into the land
    drop_land: list[tuple[float, float]]  # [lon, lat] points: islands holding one are left to the seas
    island_attach_km: float
    min_shared: float  # map units: shorter shared borders count as corner contacts
    seeds: dict[str, list[tuple[float, float]]]  # province/sea/_imp/_lake -> [(lon, lat)], first = main city
    assign: dict[str, list[str]]  # province -> admin-1 codes or names forced into it
    water: dict[str, list[list[tuple[float, float]]]]  # province -> lon/lat polygons of water it owns
    coasts: dict[str, dict[str, list[tuple[float, float]]]]  # parent -> coast node -> lon/lat points on that coast
    tiles: dict[str, dict]
    powers: dict[str, dict]
    attribution: list[str]
    labels: dict[str, dict] = field(default_factory=dict)
    bake: dict = field(default_factory=dict)  # tile bake inputs: etopo source, seed, preview crops
    extra_land: dict[str, list[list[tuple[float, float]]]] = field(default_factory=dict)  # province -> hand-drawn lon/lat land polygons
    seam_lon: float | None = None  # world maps: the meridian at the left/right map edge (geometry is cut there)
    rivers: dict[str, dict] = field(default_factory=dict)  # navigable rivers: {points | ne names, cut, draw} (see river_spec)
    sea_like: list[str] = field(default_factory=list)  # verify: land provinces whose borders are fleet-only
    links: list[dict] = field(default_factory=list)  # verify: junction crossings {a, b, flags, max_gap_km, note}
    multipart: list[str] = field(default_factory=list)  # verify: provinces allowed several substantial parts (islands, exclaves)
    enclaves: list[tuple[str, tuple[float, float]]] = field(default_factory=list)  # verify: (id, lon/lat inside) of each allowed land-locked exclave (West Berlin)
    label_spread: bool = False  # move overlapping province labels apart (labels.spread); classical keeps its labels
    path: str = ""
    lakes: list[str] = field(default_factory=list)  # Natural Earth lake names removed from logical land
    units: dict[str, dict] = field(default_factory=dict)  # node -> {x, y}: unit anchors (map units) that no anchor pass moves
    labels_fixed: bool = False  # labels.spread leaves the labels given in `labels` where they are
    labels_short: bool = False  # labels.shorten: short labels where a full name cannot stand clear at 4x (architecture §5.2)

    def coast_parent(self, node: str) -> str:
        return node.split("/")[0]


def _pts(v) -> list[tuple[float, float]]:
    return [(float(a), float(b)) for a, b in v]


def river_spec(v) -> dict:
    """A river is a lon/lat line, or {ne: [Natural Earth river names], cut: bool, draw: bool}.

    cut: the river splits admin-1 atoms into banks and makes borders along/across it coastal (verify);
    draw: the tiles draw it (only rivers taken from Natural Earth are drawn)."""
    if isinstance(v, dict):
        return {"points": _pts(v["points"]) if v.get("points") else None, "ne": [str(x) for x in v.get("ne", [])],
                "cut": bool(v.get("cut", True)), "draw": bool(v.get("draw", bool(v.get("ne"))))}
    return {"points": _pts(v), "ne": [], "cut": True, "draw": False}


def enclave_pin(x) -> tuple[str, tuple[float, float]]:
    """verify.enclaves entry {id: wge, at: [13.3, 52.5]}: the one enclave of `id` that contains `at` is allowed."""
    if not isinstance(x, dict) or set(x) != {"id", "at"}:
        raise ValueError(f"verify.enclaves: pin each allowed enclave as {{id: <province>, at: [lon, lat]}}, got {x!r}")
    return str(x["id"]), (float(x["at"][0]), float(x["at"][1]))


def load(path: Path) -> Spec:
    d = yaml.safe_load(path.read_text())
    return from_dict(d, str(path))


def from_dict(d: dict, path: str = "") -> Spec:
    ext = d["extent"]
    return Spec(
        variant=d["variant"],
        crs=d["projection"],
        extent=(float(ext["xmin"]), float(ext["ymin"]), float(ext["xmax"]), float(ext["ymax"])),
        width=int(d["width"]),
        simplify_km=float(d["simplify_km"]),
        min_island_km2=float(d["min_island_km2"]),
        close_km=float(d.get("close_km", 0)),
        drop_land=_pts(d.get("drop_land") or []),
        island_attach_km=float(d["island_attach_km"]),
        min_shared=float(d["verify"]["min_shared_border"]),
        seeds={k: _pts(v) for k, v in d["seeds"].items()},
        assign={k: [str(x) for x in v] for k, v in (d.get("assign") or {}).items()},
        water={k: [_pts(poly) for poly in v] for k, v in (d.get("water") or {}).items()},
        coasts={p: {c: _pts(v) for c, v in cs.items()} for p, cs in (d.get("coasts") or {}).items()},
        tiles=d["tiles"],
        powers=d["powers"],
        attribution=list(d["attribution"]),
        labels=d.get("labels") or {},
        bake=d.get("bake") or {},
        extra_land={k: [_pts(poly) for poly in v] for k, v in (d.get("extra_land") or {}).items()},
        seam_lon=float(d["seam_lon"]) if d.get("seam_lon") is not None else None,
        rivers={k: river_spec(v) for k, v in (d.get("rivers") or {}).items()},
        sea_like=[str(x) for x in d["verify"].get("sea_like", [])],
        links=list(d["verify"].get("links", [])),
        multipart=[str(x) for x in d["verify"].get("multipart", [])],
        enclaves=[enclave_pin(x) for x in d["verify"].get("enclaves", [])],
        label_spread=bool(d.get("label_spread", False)),
        path=path,
        lakes=[str(x) for x in d.get("lakes", [])],
        units={str(k): {"x": float(v["x"]), "y": float(v["y"])} for k, v in (d.get("units") or {}).items()},
        labels_fixed=bool(d.get("labels_fixed", False)),
        labels_short=bool(d.get("labels_short", False)),
    )
