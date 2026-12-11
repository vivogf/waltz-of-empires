"""Optional political paint corrections, never logical province geometry."""
import shapely

from mapgen import export
from mapgen.geometry import polygonal

# Legacy coasts already within this map-unit tolerance need no duplicate outline.
# At the classical current gameplay viewport's maximum zoom this is <3 screen px.
COAST_TOLERANCE = 3.0
SIMPLIFY_TOLERANCE = 0.5


def province_paint(geoms, graph, tile_land):
    sea = shapely.union_all([geoms[p] for p in graph.provinces if graph.is_sea(p)])
    coast_band = tile_land.land.buffer(COAST_TOLERANCE)
    result = {}
    for p in graph.provinces:
        if graph.is_sea(p):
            continue
        g = geoms[p]
        coast = g.boundary.intersection(sea.boundary)
        if coast.difference(coast_band).is_empty:
            continue
        clipped = polygonal(g.intersection(tile_land.land))
        simplified = clipped.simplify(SIMPLIFY_TOLERANCE, preserve_topology=True)
        rounded = shapely.set_precision(simplified, 1.0)
        rounded = shapely.orient_polygons(polygonal(rounded), exterior_cw=False)
        result[p] = export.decode(export.encode(rounded))
    return result
