"""Land and water shapes for the tiles (map units).

The tiles draw the real coast from Natural Earth land, not the simplified province paths: straits owned by a
land province (Danish belts, Marmara) stay water, and land the provinces leave out (islands dropped by spec
`drop_land` or smaller than `min_island_km2`: Iceland, Corsica, Sardinia, Crete, Cyprus, the Aegean
islands...) is drawn as land. Such islands have no province, no supply centre and no tap target.
"""
from __future__ import annotations

import hashlib
import pickle
from dataclasses import dataclass

import shapefile
import shapely
from shapely.geometry import box, shape

from mapgen import fetch, paths
from mapgen.frame import Frame
from mapgen.geometry import IMP, LAKE, polygonal, polys

LAKE_MIN_KM2 = 150.0


@dataclass
class TileLand:
    land: object  # everything drawn as land
    islands: object  # the part of `land` that is not in any province
    lakes: object  # inland water drawn on top of the land
    shoals: object = shapely.Polygon()  # hand-drawn land of the spec (extra_land, e.g. trade islands): sand banks


def _load_ne(name: str, frame: Frame, keep=lambda rec: True) -> list:
    lon0, lat0, lon1, lat1 = frame.lonlat_bbox()
    clip = box(lon0, lat0, lon1, lat1)
    rect = frame.rect()
    out = []
    with shapefile.Reader(str(fetch.ensure(name))) as reader:
        for sr in reader.iterShapeRecords():
            bx0, by0, bx1, by1 = sr.shape.bbox
            if bx1 < lon0 or bx0 > lon1 or by1 < lat0 or by0 > lat1 or not keep(sr.record.as_dict()):
                continue
            g = shapely.make_valid(shape(sr.shape.__geo_interface__)).intersection(clip)
            if g.is_empty:
                continue
            g = polygonal(shapely.make_valid(frame.project(g.segmentize(0.05))).intersection(rect))
            if not g.is_empty:
                out.append(g)
    return out


def _cached(tag: str, frame: Frame, fn):
    key = hashlib.sha256(repr((tag, fetch.SOURCES[tag].sha256, frame.crs, frame.xmin, frame.ymin, frame.xmax, frame.ymax, frame.width, shapely.__version__) + ((frame.seam_lon, "lon-180-180") if frame.seam_lon is not None else ())).encode()).hexdigest()[:16]
    cp = paths.cache_dir() / f"tiles-{tag.split('.')[0]}-{key}.pickle"
    if cp.exists():
        return pickle.loads(cp.read_bytes())
    v = fn()
    cp.write_bytes(pickle.dumps(v))
    return v


def natural_earth_land(frame: Frame):
    return _cached("ne_10m_land.zip", frame, lambda: polygonal(shapely.union_all(_load_ne("ne_10m_land.zip", frame))))


def natural_earth_lakes(frame: Frame):
    def load():
        ps = _load_ne("ne_10m_lakes.zip", frame, lambda r: r["featurecla"] != "Reservoir")
        return polygonal(shapely.union_all(ps))

    return _cached("ne_10m_lakes.zip", frame, load)


def tile_land(frame: Frame, graph, geoms: dict, extra=None, lake_min_km2: float = LAKE_MIN_KM2, min_island_km2: float = 0.0) -> TileLand:
    prov_land = polygonal(shapely.union_all([g for k, g in sorted(geoms.items()) if k != LAKE and (k == IMP or (not k.startswith("_") and not graph.is_sea(k)))]))
    ne = natural_earth_land(frame)
    if min_island_km2 > 0:  # world scale: specks of land would only draw rings of waterlines
        ne = polygonal(shapely.MultiPolygon([p for p in polys(ne) if p.area >= frame.area_units(min_island_km2)]))
    islands = []
    for p in polys(ne):
        if p.area <= 0.5:
            continue
        rest = p.difference(prov_land)
        if rest.area > 0.5 * p.area:
            islands.append(p)
    isl = polygonal(shapely.union_all(islands)) if islands else shapely.Polygon()
    min_area = frame.area_units(lake_min_km2)
    lakes = [p for p in polys(natural_earth_lakes(frame)) if p.area >= min_area]
    lk = polygonal(shapely.union_all(lakes).intersection(ne)) if lakes else shapely.Polygon()
    if extra is not None and not extra.is_empty:
        return TileLand(land=polygonal(shapely.union_all([ne, extra])), islands=isl, lakes=lk, shoals=extra)
    return TileLand(land=ne, islands=isl, lakes=lk)
