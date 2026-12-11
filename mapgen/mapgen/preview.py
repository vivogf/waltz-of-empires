"""Debug SVG of the province partition (mapgen/out/<variant>/provinces.svg, optional PNG via resvg)."""
from __future__ import annotations

import shutil
import subprocess
from pathlib import Path

from mapgen.anchors import inscribed
from mapgen.geometry import polys


def _d(g) -> str:
    out = []
    for p in polys(g):
        for ring in (p.exterior, *p.interiors):
            cs = list(ring.coords)
            out.append("M" + "L".join(f"{x:.0f} {y:.0f}" for x, y in cs) + "Z")
    return "".join(out)


def write_svg(path: Path, frame, geoms: dict, graph, adj=None, png: bool = True, view=None, png_width: int = 2048) -> None:
    w, h = frame.width, frame.height
    vx, vy, vw, vh = view or (0, 0, w, h)
    s = [f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{vx} {vy} {vw} {vh}" width="{vw}" height="{vh}">', f'<rect width="{w}" height="{h}" fill="#fff"/>']
    for k in sorted(geoms):
        g = geoms[k]
        if k.startswith("_"):
            fill = "#bbb" if k == "_imp" else "#9cf"
        elif graph.is_sea(k):
            fill = "#a9cbe6"
        else:
            fill = "#efe4c8" if graph.kind(k) == "coastal" else "#e2d3b0"
        s.append(f'<path d="{_d(g)}" fill="{fill}" fill-rule="evenodd" stroke="#333" stroke-width="{vw / 2500:.2f}"/>')
    for k in sorted(geoms):
        if k.startswith("_") or geoms[k].is_empty:
            continue
        c, r = inscribed(geoms[k])
        s.append(f'<text x="{c.x:.0f}" y="{c.y:.0f}" font-family="Helvetica" font-size="{max(8, round(vw / 90))}" text-anchor="middle" fill="#000">{k}</text>')
    if adj is not None:
        for c, line in sorted(adj.coastlines.items()):
            for part in getattr(line, "geoms", []):
                s.append('<path d="M' + "L".join(f"{x:.0f} {y:.0f}" for x, y in part.coords) + '" fill="none" stroke="#d00" stroke-width="5"/>')
    s.append("</svg>")
    path.write_text("\n".join(s))
    if png and shutil.which("resvg"):
        subprocess.run(["resvg", "-w", str(png_width), str(path), str(path.with_suffix(".png"))], check=False, capture_output=True)
