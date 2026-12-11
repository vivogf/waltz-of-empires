package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The political overlay (territory fills and colour-blind patterns) baked into bitmap tiles.
 * Borders are not baked here: a stroke baked at the settled zoom grows with a pinch and snaps
 * back when the tiles re-bake; the border tiles ([BorderTiles]) bake them at fixed level zooms.
 *
 * Drawing the overlay as vector paths on every frame of a gesture costs about 100 ms per frame on
 * the PowerVR GE8320 of the OPPO A17, and its path masks filled hundreds of MB of GPU memory.
 * Instead, each tile is drawn once in software, off the main thread, at the settled zoom, so that
 * one tile pixel is one screen pixel at rest; during a gesture the tiles are scaled like the map tiles.
 *
 * Coordinates: "content pixels" are those of the map content box at zoom 1 (map pixels × fit).
 * A tile of level `l` (the zoom × [LEVEL_STEPS], rounded) covers [TILE] × [TILE] content pixels
 * scaled by that zoom. Edge tiles are smaller, so no tile is ever larger than [TILE] × [TILE].
 */
/** One overlay tile to draw, clipped to [clip] (content pixels) when it is not null. */
data class OverlayDraw(val key: TileKey, val clip: Rect?)

object OverlayTiles {
    const val TILE = 512
    const val STYLE = "overlay"
    private const val LEVEL_STEPS = 1000

    /** The zoom-1 level: always baked, drawn where a sharper tile is not ready yet. */
    const val BASE_LEVEL = LEVEL_STEPS

    /**
     * ARGB 512² tiles are 1 MiB each. 24 MiB holds the base tiles plus the visible set at 4× on
     * the OPPO in landscape (fit-height content 769 × 720, at most 5 × 3 detail tiles). On larger
     * screens the wanted tiles are never evicted, so the cache then just keeps no spare tiles.
     */
    const val MAX_BYTES = 24L shl 20

    fun level(zoom: Float): Int = (zoom * LEVEL_STEPS).roundToInt().coerceAtLeast(1)

    fun zoomOf(level: Int): Float = level.toFloat() / LEVEL_STEPS

    /** Columns and rows of [level] for content of [contentW] × [contentH] content pixels. */
    fun grid(contentW: Int, contentH: Int, level: Int): Pair<Int, Int> {
        val z = zoomOf(level)
        return ceil(contentW * z / TILE).toInt().coerceAtLeast(1) to ceil(contentH * z / TILE).toInt().coerceAtLeast(1)
    }

    /** Pixel size of tile [x], [y] of [level]: [TILE] except at the right and bottom edges. */
    fun tileSize(contentW: Int, contentH: Int, level: Int, x: Int, y: Int): Pair<Int, Int> {
        val z = zoomOf(level)
        val w = ceil(contentW * z).toInt()
        val h = ceil(contentH * z).toInt()
        return min(TILE, w - x * TILE) to min(TILE, h - y * TILE)
    }

    /** Content pixels covered by tile [key]. */
    fun contentRect(key: TileKey): Rect {
        val span = TILE / zoomOf(key.level)
        return Rect(key.x * span, key.y * span, (key.x + 1) * span, (key.y + 1) * span)
    }

    /** The tiles of [level] that cover [visible] (content pixels). */
    fun window(visible: Rect, contentW: Int, contentH: Int, level: Int, style: String = STYLE): TileWindow {
        val (cols, rows) = grid(contentW, contentH, level)
        val span = TILE / zoomOf(level)
        fun col(v: Float) = floor(v / span).toInt().coerceIn(0, cols - 1)
        fun row(v: Float) = floor(v / span).toInt().coerceIn(0, rows - 1)
        // A rect that ends exactly on a tile edge does not need the next tile.
        val e = 0.001f
        return TileWindow(style, level, col(visible.left), row(visible.top), col(visible.right - e), row(visible.bottom - e))
    }

    /**
     * The detail window for viewport [vp]: at rest, the tiles of the visible view; while a pinch
     * changes the zoom, the tiles of the last settled view (scaled with the layer until it ends).
     */
    fun window(vp: MapViewport, contentW: Int, contentH: Int): TileWindow? {
        val fit = vp.fitScale
        if (contentW <= 0 || contentH <= 0 || fit == 0f) return null
        val settled = vp.settled
        val visible = if (abs(vp.zoom - settled.zoom) < 0.001f) vp.visibleMapRect() else vp.visibleMapRect(settled)
        val r = Rect(visible.left * fit, visible.top * fit, visible.right * fit, visible.bottom * fit)
        return window(r, contentW, contentH, level(settled.zoom))
    }

    /**
     * What to draw, in order, from the [ready] tiles: the ready [detail] tiles, and the [base]
     * tiles clipped to every area they leave uncovered (missing detail tiles and everything
     * outside the detail window, which a pinch-out exposes). Base pixels never land under a
     * ready detail tile, so no label is drawn twice.
     */
    fun plan(ready: Set<TileKey>, base: List<TileKey>, detail: List<TileKey>): List<OverlayDraw> {
        val readyBase = base.filter { it in ready }
        if (detail.isEmpty() || detail.all { it.level == BASE_LEVEL }) return readyBase.map { OverlayDraw(it, null) }
        val gaps = detail.filter { it !in ready }.map(::contentRect) + outside(windowRect(detail), baseRect(base))
        return buildList {
            detail.filter { it in ready }.forEach { add(OverlayDraw(it, null)) }
            for (clip in gaps) for (k in readyBase) {
                if (contentRect(k).overlaps(clip)) add(OverlayDraw(k, clip))
            }
        }
    }

    private fun windowRect(keys: List<TileKey>): Rect = keys.map(::contentRect).reduce { a, b ->
        Rect(min(a.left, b.left), min(a.top, b.top), max(a.right, b.right), max(a.bottom, b.bottom))
    }

    private fun baseRect(base: List<TileKey>): Rect =
        if (base.isEmpty()) Rect.Zero else windowRect(base)

    /** Up to four disjoint strips of [bounds] around [inner]: top, bottom, left, right. */
    private fun outside(inner: Rect, bounds: Rect): List<Rect> {
        val top = min(max(inner.top, bounds.top), bounds.bottom)
        val bottom = max(min(inner.bottom, bounds.bottom), top)
        return listOf(
            Rect(bounds.left, bounds.top, bounds.right, top),
            Rect(bounds.left, bottom, bounds.right, bounds.bottom),
            Rect(bounds.left, top, min(inner.left, bounds.right), bottom),
            Rect(max(inner.right, bounds.left), top, bounds.right, bottom),
        ).filter { it.width > 0f && it.height > 0f }
    }
    fun baseKeys(contentW: Int, contentH: Int): List<TileKey> =
        window(Rect(0f, 0f, contentW.toFloat(), contentH.toFloat()), contentW, contentH, BASE_LEVEL).keys()

    /**
     * Draws tile [key] into a new bitmap: [draw] gets a scope in content pixels and the zoom of
     * the level (for screen-sized strokes, markers and labels).
     */
    fun bake(key: TileKey, contentW: Int, contentH: Int, density: Density, draw: DrawScope.(zoom: Float) -> Unit): ImageBitmap {
        val (w, h) = tileSize(contentW, contentH, key.level, key.x, key.y)
        val image = ImageBitmap(w, h)
        val z = zoomOf(key.level)
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(image), Size(w.toFloat(), h.toFloat())) {
            translate(-key.x * TILE.toFloat(), -key.y * TILE.toFloat()) {
                scale(z, z, pivot = Offset.Zero) { draw(z) }
            }
        }
        return image
    }

    /** Draws a baked tile in content pixels. */
    fun DrawScope.drawTile(key: TileKey, image: ImageBitmap) {
        val z = zoomOf(key.level)
        scale(1f / z, 1f / z, pivot = Offset.Zero) {
            drawImage(image, topLeft = Offset(key.x * TILE.toFloat(), key.y * TILE.toFloat()))
        }
    }

    /** Draws the [OverlayDraw]s of [plan] for the loaded [tiles]. */
    fun DrawScope.drawTiles(tiles: Map<TileKey, ImageBitmap>, base: List<TileKey>, detail: List<TileKey>) {
        for (d in plan(tiles.keys, base, detail)) {
            val image = tiles[d.key] ?: continue
            val clip = d.clip
            if (clip == null) drawTile(d.key, image) else clipRect(clip.left, clip.top, clip.right, clip.bottom) { drawTile(d.key, image) }
        }
    }
}
