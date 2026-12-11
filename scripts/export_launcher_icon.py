"""Render the launcher icon vector drawables (background + foreground) to a PNG with resvg.

The store icon (fastlane images/icon.png) is exported from the same vectors the APK ships, so the
two never drift apart. Only the subset of VectorDrawable used by these files is supported:
<path> with fillColor, fillType and pathData.

Usage: uv run --no-project --python 3.13 scripts/export_launcher_icon.py [size] [out.png ...]
Default: 512 px into fastlane/metadata/android/{en-US,ru}/images/icon.png.
"""
from __future__ import annotations

import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "android/androidApp/src/main/res/drawable"
LAYERS = ("ic_launcher_background.xml", "ic_launcher_foreground.xml")
DEFAULT_OUT = [ROOT / f"fastlane/metadata/android/{loc}/images/icon.png" for loc in ("en-US", "ru")]
A = "{http://schemas.android.com/apk/res/android}"


def svg_colour(argb: str) -> tuple[str, str]:
    """#RGB/#RRGGBB/#AARRGGBB -> (#RRGGBB, opacity)."""
    h = argb.lstrip("#")
    if len(h) == 3:
        h = "".join(c * 2 for c in h)
    alpha = "1"
    if len(h) == 8:
        alpha = f"{int(h[:2], 16) / 255:.4f}"
        h = h[2:]
    if len(h) != 6:
        raise ValueError(f"unsupported colour {argb}")
    return "#" + h, alpha


def layer_paths(xml: Path) -> tuple[str, list[str]]:
    root = ET.parse(xml).getroot()
    if root.tag != "vector":
        raise ValueError(f"{xml.name}: not a <vector>")
    box = f"0 0 {root.get(A + 'viewportWidth')} {root.get(A + 'viewportHeight')}"
    out = []
    for el in root:
        if el.tag != "path":
            raise ValueError(f"{xml.name}: unsupported element <{el.tag}>")
        unknown = {k for k in el.attrib if k not in {A + "fillColor", A + "fillType", A + "pathData"}}
        if unknown:
            raise ValueError(f"{xml.name}: unsupported attributes {sorted(unknown)}")
        fill, opacity = svg_colour(el.get(A + "fillColor", "#000000"))
        rule = "evenodd" if el.get(A + "fillType") == "evenOdd" else "nonzero"
        out.append(f'<path d="{el.get(A + "pathData")}" fill="{fill}" fill-opacity="{opacity}" fill-rule="{rule}"/>')
    return box, out


def main(argv: list[str]) -> int:
    size = int(argv[0]) if argv else 512
    outs = [Path(p) for p in argv[1:]] or DEFAULT_OUT
    boxes, body = set(), []
    for name in LAYERS:
        box, paths = layer_paths(RES / name)
        boxes.add(box)
        body += paths
    if len(boxes) != 1:
        raise ValueError(f"layers have different viewports: {boxes}")
    svg = f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{boxes.pop()}" width="{size}" height="{size}">' + "".join(body) + "</svg>\n"
    with tempfile.TemporaryDirectory() as tmp:
        src = Path(tmp) / "icon.svg"
        src.write_text(svg)
        for out in outs:
            out.parent.mkdir(parents=True, exist_ok=True)
            subprocess.run(["resvg", "-w", str(size), "-h", str(size), str(src), str(out)], check=True)
            print(f"wrote {out} ({size}x{size})")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
