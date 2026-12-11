"""Projection from lon/lat to integer-friendly map units (x right, y down, width = spec.width)."""
from __future__ import annotations

from dataclasses import dataclass

import numpy as np
import shapely
from pyproj import Transformer
from shapely.geometry import Point, Polygon, box

from mapgen.spec import Spec

SEAM_EPS = 1e-6  # degrees kept clear on both sides of a world map seam


@dataclass
class Frame:
    crs: str
    xmin: float
    ymin: float
    xmax: float
    ymax: float
    width: int
    seam_lon: float | None = None  # world maps: lon of the left/right edge; geometry is cut there before projecting

    def __post_init__(self):
        self.scale = self.width / (self.xmax - self.xmin)  # map units per metre
        self.height = int(round((self.ymax - self.ymin) * self.scale))
        self._fwd = Transformer.from_crs("EPSG:4326", self.crs, always_xy=True)
        self._inv = Transformer.from_crs(self.crs, "EPSG:4326", always_xy=True)

    @classmethod
    def from_spec(cls, spec: Spec) -> "Frame":
        return cls(spec.crs, *spec.extent, spec.width, spec.seam_lon)

    def units(self, km: float) -> float:
        return km * 1000.0 * self.scale

    def area_units(self, km2: float) -> float:
        return km2 * (1000.0 * self.scale) ** 2

    def _xy(self, coords: np.ndarray) -> np.ndarray:
        x, y = self._fwd.transform(coords[:, 0], coords[:, 1])
        return np.column_stack([(np.asarray(x) - self.xmin) * self.scale, (self.ymax - np.asarray(y)) * self.scale])

    def project(self, geom):
        if self.seam_lon is None:
            return shapely.transform(geom, self._xy)
        # World map: the seam meridian is the left and right map edge. A shape crossing it is cut there, so
        # each side lands on its own edge instead of being stretched across the whole map.
        s = ((self.seam_lon + 180.0) % 360.0) - 180.0
        sides = [box(-180.0, -90.0, s - SEAM_EPS, 90.0), box(s + SEAM_EPS, -90.0, 180.0, 90.0)]
        parts = [shapely.transform(p, self._xy) for p in (shapely.intersection(geom, b) for b in sides) if not p.is_empty]
        if not parts:
            return shapely.transform(geom, self._xy)
        return parts[0] if len(parts) == 1 else shapely.union_all(parts)

    def point(self, lon: float, lat: float) -> Point:
        return Point(self._xy(np.array([[lon, lat]], dtype=float))[0])

    def polygon(self, lonlat: list[tuple[float, float]]) -> Polygon:
        return self.project(Polygon(lonlat).segmentize(0.1))

    def rect(self) -> Polygon:
        return box(0, 0, self.width, self.height)

    def lonlat_bbox(self, margin: float = 1.0) -> tuple[float, float, float, float]:
        n = 200
        xs = np.concatenate([np.linspace(self.xmin, self.xmax, n), np.full(n, self.xmax), np.linspace(self.xmax, self.xmin, n), np.full(n, self.xmin)])
        ys = np.concatenate([np.full(n, self.ymin), np.linspace(self.ymin, self.ymax, n), np.full(n, self.ymax), np.linspace(self.ymax, self.ymin, n)])
        lon, lat = self._inv.transform(xs, ys)
        if self.seam_lon is not None:  # a world map spans every meridian; sampled border lons miss the ones next to 180
            return (-180.0, float(np.min(lat)) - margin, 180.0, min(89.0, float(np.max(lat)) + margin))
        return (float(np.min(lon)) - margin, float(np.min(lat)) - margin, float(np.max(lon)) + margin, min(89.0, float(np.max(lat)) + margin))
