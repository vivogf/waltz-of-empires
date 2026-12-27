package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * On-screen widths of the borders ([BorderTiles] bakes each level at them) and of the selection
 * outline, whose stroke is worked out from the live zoom on every frame, so its width holds
 * through a pinch and a camera move, not only once the view settles.
 */
internal object BorderStrokes {
    val SEA: Dp = 0.8.dp
    val PROVINCE: Dp = 1.dp
    val POWER: Dp = 3.dp
    val SELECTION: Dp = 3.dp

    fun width(kind: BorderKind): Dp = when (kind) {
        BorderKind.Sea -> SEA
        BorderKind.Province -> PROVINCE
        BorderKind.Power -> POWER
    }

    /**
     * Stroke width in map pixels that shows [width] on screen at [zoom], where [fit] is screen
     * pixels per map pixel at zoom 1 and [density] pixels per dp.
     */
    fun mapPx(width: Dp, fit: Float, zoom: Float, density: Float): Float = width.value * density / (fit * zoom)

    /** [mapPx] at [viewport]'s live zoom; read it while drawing, so a zoom frame does not recompose. */
    fun mapPx(width: Dp, viewport: MapViewport, density: Float): Float = mapPx(width, viewport.fitScale, viewport.zoom, density)
}

/** Ink of each border kind (the colours and alphas the overlay tiles baked before the border tiles). */
internal fun borderColour(kind: BorderKind): Color = when (kind) {
    BorderKind.Sea -> MapSeaInk.copy(alpha = 0.45f)
    BorderKind.Province -> MapInk.copy(alpha = 0.6f)
    BorderKind.Power -> MapInk.copy(alpha = 0.9f)
}

/**
 * Three simplification levels of the borders. Bucket `i` serves the zooms above `UPPER[i - 1]`
 * up to `UPPER[i]` and keeps every border within [MAX_ERROR_PX] screen pixels of the original up
 * to its highest zoom; each border tile level uses the bucket of the highest zoom it is drawn at
 * ([BorderTiles.bucket]), so a level hand-over moves a line by at most a pixel and never shows.
 */
internal object BorderBuckets {
    val UPPER: FloatArray = floatArrayOf(1.6f, 2.6f, MapViewport.MAX_ZOOM)
    const val MAX_ERROR_PX = 0.5f

    fun bucketFor(zoom: Float): Int = UPPER.indexOfFirst { zoom <= it }.let { if (it < 0) UPPER.lastIndex else it }

    /** The lowest zoom [bucket] serves (the table view for the first). */
    fun lowestZoom(bucket: Int): Float = if (bucket == 0) MapViewport.TABLE_MIN_ZOOM else UPPER[bucket - 1]

    /** The simplification tolerance of [bucket] in map pixels, for [fit] screen pixels per map pixel at zoom 1. */
    fun tolerance(bucket: Int, fit: Float): Float = MAX_ERROR_PX / (fit * UPPER[bucket])
}

/** The runs of one border kind at one bucket that lie in one grid cell: one path and its bounds (map pixels). */
internal class BorderChunk(val bounds: Rect, val lines: List<IntArray>, val path: Path)

/**
 * What the border tiles bake for one board: per kind and bucket, the simplified border
 * runs ([MapGeometry.borderRuns]) in chunks of [CELL] map pixels, so a tile strokes only the
 * chunks that reach it. A run goes to the cell of its centre and is never split, so runs meet only
 * at junctions, as on the old baked tiles.
 */
internal class BorderPaths(private val chunks: Map<BorderKind, List<List<BorderChunk>>>, val painted: Boolean = false) {
    fun chunks(kind: BorderKind, bucket: Int): List<BorderChunk> = chunks[kind]?.getOrNull(bucket).orEmpty()

    companion object {
        const val CELL = 512

        /** The borders of territory [control] for a map shown at [fit] screen pixels per map pixel at zoom 1. */
        fun build(geometry: MapGeometry, control: Map<String, String>, fit: Float, painted: Boolean = false): BorderPaths {
            val byKind = geometry.borderRuns(control).mapValues { (_, runs) ->
                // One cell per run, from its original vertices: the same at every bucket.
                val cells = runs.indices.groupBy { cellOf(runs[it]) }.values
                BorderBuckets.UPPER.indices.map { bucket ->
                    val tolerance = BorderBuckets.tolerance(bucket, fit)
                    cells.map { members ->
                        val lines = members.map { MapGeometry.simplify(runs[it], tolerance) }
                        BorderChunk(boundsOf(lines), lines, MapModel.polylinesPath(lines))
                    }
                }
            }
            return BorderPaths(byKind, painted)
        }

        private fun cellOf(run: IntArray): Long {
            var x0 = Int.MAX_VALUE
            var y0 = Int.MAX_VALUE
            var x1 = Int.MIN_VALUE
            var y1 = Int.MIN_VALUE
            for (i in 0 until run.size / 2) {
                x0 = minOf(x0, run[2 * i]); x1 = maxOf(x1, run[2 * i])
                y0 = minOf(y0, run[2 * i + 1]); y1 = maxOf(y1, run[2 * i + 1])
            }
            val cx = ((x0 + x1) / 2).floorDiv(CELL)
            val cy = ((y0 + y1) / 2).floorDiv(CELL)
            return (cx.toLong() shl 32) or (cy.toLong() and 0xFFFFFFFFL)
        }

        private fun boundsOf(lines: List<IntArray>): Rect {
            var x0 = Float.MAX_VALUE
            var y0 = Float.MAX_VALUE
            var x1 = -Float.MAX_VALUE
            var y1 = -Float.MAX_VALUE
            for (l in lines) for (i in 0 until l.size / 2) {
                x0 = minOf(x0, l[2 * i].toFloat()); x1 = maxOf(x1, l[2 * i].toFloat())
                y0 = minOf(y0, l[2 * i + 1].toFloat()); y1 = maxOf(y1, l[2 * i + 1].toFloat())
            }
            return Rect(x0, y0, x1, y1)
        }
    }
}

/** One board's border tiles: their cache, the content size and fit they were baked for, and the paths they draw. */
internal class BorderTileSet(val cache: TileCache, val contentW: Int, val contentH: Int, val fit: Float, val paths: BorderPaths) {
    /** True when [other]'s tiles lie where this set's would: only the board differs. */
    fun sameGeometry(other: BorderTileSet): Boolean = contentW == other.contentW && contentH == other.contentH && fit == other.fit
}

/**
 * The border tiles the layer draws ([shown]) and the set still baking for a newer board or size
 * ([next]). A newer set is shown only once the tiles of the view are baked, so a recolour never
 * shows the map without its borders.
 */
@Stable
internal class BorderTileState {
    var shown by mutableStateOf<BorderTileSet?>(null)
    var next by mutableStateOf<BorderTileSet?>(null)

    /** Tiles still to bake, plus one while a newer set waits to be shown. */
    val pending: Int get() = (next?.cache?.pending ?: 0) + if (next != null && next !== shown) 1 else 0
}

/**
 * The border layer of the map content box (architecture §6.1): above the baked fills and
 * patterns, under the pieces and the frame's edge shade. It draws the baked border tiles
 * ([BorderTiles]) of the levels around the live zoom, reading the zoom and pan while drawing, so a
 * gesture frame redraws it without a recomposition and strokes no path.
 */
@Composable
internal fun BorderLayer(tiles: BorderTileState, viewport: MapViewport, modifier: Modifier) {
    MapViewProbe.borderCompositions++
    // A layer of its own: a zoom frame re-records only the borders, not the tile layers below.
    Canvas(modifier.graphicsLayer()) {
        val set = tiles.shown ?: return@Canvas
        if (viewport.fitScale <= 0f) return@Canvas
        val visible = BorderTiles.visibleContent(viewport, set.contentW, set.contentH)
        val ready = set.cache.tiles
        drawBorderTiles(ready, BorderTiles.plan(ready.keys, BorderTiles.shares(viewport), visible, set.contentW, set.contentH), visible)
    }
}
