# Veyrnel atlas

Veyrnel uses its own coast and province geometry. The original itch20 generator places the board
junctions from a fixed seed using the coordinate-free topology in `topology.json`. Terrain is drawn
from the resulting land shapes and procedural relief, with no input art or coordinates from another map.

Style B has warm paper, shallow coastal waterlines and engraved relief for the overview. Style A has
deeper water and shaded terrain for close inspection. The app adds political fills, borders, labels
and units. The generator preserves the input names, province IDs and powers.

## Regenerate

Use Python 3.13 with `requirements.txt`. Run from the repository root.

```sh
maps=android/shared/src/commonMain/composeResources/files/maps
python -B scripts/veyrnel/build.py --map "$maps/veyrnel/map.json" --preview /tmp/veyrnel-previews
```

This writes the map geometry, anchors and 87 WebP tiles. `--out` writes to a separate directory.
The optional previews assemble the WebP tiles and add the vector borders.

## Verify

Set `prior_map` to the previous Veyrnel manifest. Export the current Veyrnel rules graph directly
from the core.

```sh
(cd core && go run ./cmd/graphdump veyrnel) > /tmp/veyrnel-graph.json
python -B scripts/veyrnel/verify.py "$maps/veyrnel/map.json" "$prior_map" /tmp/veyrnel-graph.json
```

The check compares names, province kinds, powers, centres and movement edges. It tests the complete
polygon coverage, samples both sides of each border, verifies anchor clearance and decodes every tile.
