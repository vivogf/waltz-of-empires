"""Rebuild the Veyrnel map and its tile pyramid."""
import argparse
import json
import tempfile
from math import ceil
from pathlib import Path

from PIL import Image

from atlas import overview, paint
from layout import H, W, fit_camera_sites, geometry, new_board, save_json

ROOT = Path(__file__).resolve().parent
TILE = 512
PROFILES = {"A": (.25,.5,1.), "B": (.25,.5)}


def write_pyramid(out, art, style):
    atlas = out / "tiles" / style
    info = {"tileSize": TILE, "levels": []}
    count = 0
    for z, scale in enumerate(PROFILES[style]):
        size = round(W*scale), round(H*scale)
        pixels = art.resize(size, Image.Resampling.LANCZOS)
        cols, rows = ceil(size[0]/TILE), ceil(size[1]/TILE)
        level = atlas / str(z)
        level.mkdir(parents=True, exist_ok=True)
        info["levels"].append(dict(scale=scale, cols=cols, rows=rows))
        for row in range(rows):
            for col in range(cols):
                left, top = col*TILE, row*TILE
                tile = pixels.crop((left, top, min(size[0], left+TILE), min(size[1], top+TILE)))
                tile.save(level / f"{col}_{row}.webp", format="WEBP", quality=88, method=6)
                count += 1
    return info, count


def preview_level(out, style, meta, graph, curves, target):
    levels = meta["levels"]
    index = len(levels) - 1
    scale = levels[index]["scale"]
    image = Image.new("RGB", (round(W*scale), round(H*scale)))
    for tile in sorted((out / "tiles" / style / str(index)).glob("*.webp")):
        col, row = map(int, tile.stem.split("_"))
        with Image.open(tile) as colour:
            image.paste(colour, (col*TILE, row*TILE))
    overview(image, graph, curves).save(target)


def update(map_path, out, preview):
    metadata = json.loads(map_path.read_text())
    graph = json.loads((ROOT/"topology.json").read_text())
    names = {p["id"]: p for p in metadata["provinces"]}
    if (metadata.get("variant") != "veyrnel" or len(names) != len(metadata["provinces"])
            or names.keys() != graph["provinces"].keys()
            or not all(p.get("name", "").strip() for p in names.values()) or not metadata.get("powers")):
        raise ValueError("Provide the named Veyrnel map with all 68 provinces and its powers")
    _, cells, curves, _ = new_board(graph)
    layout, links, margins = geometry(graph, cells)
    art_sites = layout["anchors"]["unit"].copy()
    fit_camera_sites(layout, cells, margins)
    assert (len(cells),len(links),len(layout["anchors"]["sc"])) == (68,176,30)
    assert all(min(p[1:3]) >= 100 and 100 <= p[3] <= W-416 and 100 <= p[4] <= H-100 for p in margins)
    layout["provinces"] = [names[p["id"]] | p for p in layout["provinces"]]
    out.mkdir(parents=True, exist_ok=True)
    if preview is not None:
        preview.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix=".veyrnel-", dir=out) as temp:
        stage = Path(temp)
        layout["tiles"] = {}
        count = 0
        for style in PROFILES:
            art = paint(cells, graph, round(W*max(PROFILES[style])), style, art_sites)
            tile_meta, style_count = write_pyramid(stage, art, style)
            del art
            layout["tiles"][style] = tile_meta
            count += style_count
            if preview is not None:
                preview_level(stage, style, tile_meta, graph, curves, preview/f"veyrnel-{style}.png")
        assert count == len(list((stage/"tiles").rglob("*.webp"))) == 87
        save_json(stage/"map.json", metadata | layout)
        existing = out/"tiles"
        backup = stage/"previous-tiles"
        if existing.exists():
            existing.rename(backup)
        try:
            (stage/"tiles").rename(existing)
            (stage/"map.json").replace(out/"map.json")
        except OSError:
            if existing.exists():
                existing.rename(stage/"tiles")
            if backup.exists():
                backup.rename(existing)
            raise
    print(f"{len(cells)} provinces, {len(links)} links, {len(layout['anchors']['sc'])} centres, {count} WebP tiles")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--map",type=Path,required=True,help="existing named Veyrnel map.json")
    parser.add_argument("--out",type=Path,help="output directory (default: the map.json directory)")
    parser.add_argument("--preview",type=Path,help="optional directory for full A/B PNGs with vector borders")
    a = parser.parse_args()
    update(a.map, a.out or a.map.parent, a.preview)
