package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Density
import kotlin.concurrent.Volatile
import kotlin.math.ln

/** A level the border layer draws ([BorderTiles.LEVELS] index) and its share of the frame. */
data class LevelShare(val index: Int, val weight: Float)

/**
 * One border tile to draw: its share [weight] of the frame and, for a tile that stands in for a
 * tile of another level not baked yet, the area it covers there ([clip], content pixels).
 */
data class BorderDraw(val key: TileKey, val weight: Float, val clip: Rect?)

/**
 * The sea, province and power borders baked into tiles at four level zooms (architecture §6.1).
 *
 * Stroking the borders live on every frame made Skia rasterise each anti-aliased path on the CPU
 * on the OPPO (the "SW Path Mask" cache in gfxinfo grew to 177 MB, pan frames took 65 ms at P90).
 * A tile of level `L` is baked once, off the main thread, with every border kind at its exact
 * screen width ([BorderStrokes]) for the live zoom `L`. Between two levels the layer draws both,
 * weighted by the live zoom ([shares]): the line widens and narrows by at most about 3 % and does
 * not jump when a level hands over or the fingers lift.
 *
 * The two levels are added, not drawn one over the other ([drawBorderTiles]): two rasters of
 * the same α 0.9 line drawn src-over at half alpha each give α 0.70, a visibly lighter line.
 *
 * Tiles use the overlay's grid ([OverlayTiles]): content pixels, [OverlayTiles.TILE] square.
 */
object BorderTiles {
    const val STYLE = "borders"

    /** The level zooms; level 0 also serves the table view below it (0.9×). */
    val LEVELS: FloatArray = floatArrayOf(1f, 1.6f, 2.5f, MapViewport.MAX_ZOOM)

    /**
     * ARGB tiles, 1 MiB per full tile. The OPPO screen (1612 × 720) wants at most about 45 MiB at
     * once: the base, the levels in view and, at a level zoom, the next level ahead. The wanted
     * tiles are never evicted, so this cap bounds the spare tiles kept for a zoom back and the level
     * ahead ([wanted]); on a 1080p or bigger screen the levels in view alone can go over it.
     */
    const val MAX_BYTES = 56L shl 20

    // Weights this close to 0 or 1 count as a level zoom: no tiles of a level with no share.
    private const val SNAP = 1e-4f

    fun levelKey(index: Int): Int = OverlayTiles.level(LEVELS[index])

    /** The [LEVELS] index of tile level [level], or -1. */
    fun indexOf(level: Int): Int = LEVELS.indices.firstOrNull { levelKey(it) == level } ?: -1

    /**
     * The levels drawn at live zoom [zoom], with weights summing to 1: one level at a level zoom
     * (and below level 0 or above the last), else the two around it, weighted on a log scale so
     * that the midpoint of the crossfade is the geometric mean of the two levels.
     */
    fun shares(zoom: Float): List<LevelShare> {
        if (zoom <= LEVELS[0]) return listOf(LevelShare(0, 1f))
        if (zoom >= LEVELS.last()) return listOf(LevelShare(LEVELS.lastIndex, 1f))
        val a = (0 until LEVELS.lastIndex).last { LEVELS[it] <= zoom }
        val t = ln(zoom / LEVELS[a]) / ln(LEVELS[a + 1] / LEVELS[a])
        return when {
            t <= SNAP -> listOf(LevelShare(a, 1f))
            t >= 1f - SNAP -> listOf(LevelShare(a + 1, 1f))
            else -> listOf(LevelShare(a, 1f - t), LevelShare(a + 1, t))
        }
    }

    /** [shares] at [viewport]'s live zoom: read it while drawing, so a zoom frame does not recompose. */
    fun shares(viewport: MapViewport): List<LevelShare> = shares(viewport.zoom)

    /**
     * The simplification bucket ([BorderBuckets]) of level [index]: that of the highest zoom it is
     * drawn at (the next level up), so its lines stay within half a screen pixel there too.
     */
    fun bucket(index: Int): Int = BorderBuckets.bucketFor(LEVELS[minOf(index + 1, LEVELS.lastIndex)])

    /** The stroke of [kind] in map pixels on level [index] tiles: its exact screen width at the level zoom. */
    fun strokeMapPx(kind: BorderKind, fit: Float, index: Int, density: Float): Float =
        BorderStrokes.mapPx(BorderStrokes.width(kind), fit, LEVELS[index], density)

    fun window(visible: Rect, contentW: Int, contentH: Int, index: Int): TileWindow =
        OverlayTiles.window(visible, contentW, contentH, levelKey(index), STYLE)

    /** The level-0 tiles of the whole map: always kept, the last stand-in for any tile. */
    fun baseKeys(contentW: Int, contentH: Int): List<TileKey> =
        window(Rect(0f, 0f, contentW.toFloat(), contentH.toFloat()), contentW, contentH, 0).keys()

    /** The map content (content pixels) [viewport] shows now, at the live zoom and pan. */
    fun visibleContent(viewport: MapViewport, contentW: Int, contentH: Int): Rect {
        val fit = viewport.fitScale
        val v = viewport.visibleMapRect()
        val r = Rect(v.left * fit, v.top * fit, v.right * fit, v.bottom * fit).intersect(Rect(0f, 0f, contentW.toFloat(), contentH.toFloat()))
        return if (r.width > 0f && r.height > 0f) r else Rect.Zero
    }

    /**
     * The tiles to bake for [visible] at live zoom [zoom]: those of the levels drawn now and, at a
     * level zoom, of the next level in the zoom's [direction] (+1 in, -1 out, 0 none), so it is
     * ready when its turn comes. Between two levels the upper or lower drawn level is already the
     * one ahead; a third level there would about double the tiles. The level ahead is left out
     * when it and the drawn and base tiles would not fit in [MAX_BYTES] together.
     */
    fun wanted(visible: Rect, zoom: Float, direction: Int, contentW: Int, contentH: Int): List<TileKey> {
        if (visible.width <= 0f || visible.height <= 0f) return emptyList()
        val drawn = shares(zoom).map { it.index }
        val keys = drawn.flatMap { window(visible, contentW, contentH, it).keys() }
        val ahead = when {
            drawn.size > 1 -> -1
            direction > 0 -> drawn.last() + 1
            direction < 0 -> drawn.first() - 1
            else -> -1
        }
        if (ahead !in LEVELS.indices) return keys
        val aheadKeys = window(visible, contentW, contentH, ahead).keys()
        val bytes = (baseKeys(contentW, contentH) + keys + aheadKeys).distinct().sumOf { bytes(it, contentW, contentH) }
        return if (bytes <= MAX_BYTES) keys + aheadKeys else keys
    }

    private fun bytes(key: TileKey, contentW: Int, contentH: Int): Long {
        val (w, h) = OverlayTiles.tileSize(contentW, contentH, key.level, key.x, key.y)
        return w.toLong() * h * 4
    }

    /**
     * What to draw for [visible] from the [ready] tiles: each level of [shares] with its weight.
     * Where a tile is not ready, the nearest level with ready tiles there stands in, clipped to
     * the missing tile, with the missing tile's weight; so every visible point gets the whole
     * line (the weights there sum to 1) as soon as the level-0 tiles are baked.
     */
    fun plan(ready: Set<TileKey>, shares: List<LevelShare>, visible: Rect, contentW: Int, contentH: Int): List<BorderDraw> {
        if (visible.width <= 0f || visible.height <= 0f) return emptyList()
        val out = mutableListOf<BorderDraw>()
        for (s in shares) {
            // Nearest levels first; of two as near, the lower (fewer tiles, more likely baked).
            val order = LEVELS.indices.sortedWith(compareBy({ kotlin.math.abs(it - s.index) }, { it }))
            fill(ready, visible, null, order, 0, s.weight, contentW, contentH, out)
        }
        return out
    }

    private fun fill(ready: Set<TileKey>, area: Rect, clip: Rect?, order: List<Int>, at: Int, weight: Float, contentW: Int, contentH: Int, out: MutableList<BorderDraw>) {
        if (at >= order.size) return
        for (key in window(area, contentW, contentH, order[at]).keys()) {
            val cell = OverlayTiles.contentRect(key)
            val part = cell.intersect(area)
            if (part.width <= 0f || part.height <= 0f) continue
            if (key in ready) {
                out += BorderDraw(key, weight, if (clip == null) null else part)
            } else {
                fill(ready, part, part, order, at + 1, weight, contentW, contentH, out)
            }
        }
    }

    /** Bakes tile [key]: the borders of [paths] for [fit] screen pixels per map pixel at zoom 1. */
    internal fun bake(key: TileKey, paths: BorderPaths, fit: Float, contentW: Int, contentH: Int, density: Density): ImageBitmap {
        val index = indexOf(key.level)
        require(index >= 0) { "not a border level: $key" }
        BorderTilesGate.onBake?.invoke(key)
        val cell = OverlayTiles.contentRect(key)
        val mapRect = Rect(cell.left / fit, cell.top / fit, cell.right / fit, cell.bottom / fit)
        return OverlayTiles.bake(key, contentW, contentH, density) { drawBorderLevel(paths, fit, index, mapRect) }
    }
}

/** Bottom to top, as the overlay tiles drew them: the power borders over the others. */
private val BORDER_ORDER = listOf(BorderKind.Sea, BorderKind.Province, BorderKind.Power)

/**
 * Strokes the borders of [paths] that reach [mapRect] (map pixels) in content pixels ([fit]
 * content pixels per map pixel), with the bucket and widths of border level [index].
 */
internal fun DrawScope.drawBorderLevel(paths: BorderPaths, fit: Float, index: Int, mapRect: Rect) {
    val bucket = BorderTiles.bucket(index)
    scale(fit, fit, pivot = Offset.Zero) {
        for (kind in BORDER_ORDER) {
            val width = BorderTiles.strokeMapPx(kind, fit, index, density)
            val chunks = paths.chunks(kind, bucket)
            fun line(thickness: Float, colour: Color) {
                val stroke = Stroke(width = thickness, cap = StrokeCap.Round, join = StrokeJoin.Round)
                val reach = mapRect.inflate(thickness)
                for (c in chunks) if (c.bounds.overlaps(reach)) drawPath(c.path, colour, style = stroke)
            }
            if (!paths.painted) {
                line(width, borderColour(kind))
                continue
            }
            // A fine light rule above a dark outline stays visible over snow, forest and sea.
            when (kind) {
                BorderKind.Sea -> line(width, Color(0x9AD0E8DB))
                BorderKind.Province -> {
                    line(width * 1.75f, Color(0xC71A1511))
                    line(width * 0.64f, Color(0xB3FFF1CB))
                }
                BorderKind.Power -> {
                    line(width * 0.90f, Color(0xEA1F1610))
                    line(width * 0.36f, Color(0xFFFFD38A))
                }
            }
        }
    }
}

/**
 * Draws [plan] from [tiles] in content pixels, the layer clipped to [visible]. The tiles are added
 * (Plus) in a layer of their own: the weights of each point sum to 1, so the layer holds the
 * weighted mean of the levels' premultiplied pixels, and its line is as dark as one level's.
 */
fun DrawScope.drawBorderTiles(tiles: Map<TileKey, ImageBitmap>, plan: List<BorderDraw>, visible: Rect) {
    if (plan.isEmpty()) return
    val canvas = drawContext.canvas
    canvas.saveLayer(visible, Paint())
    try {
        for (d in plan) {
            val image = tiles[d.key] ?: continue
            val clip = d.clip
            if (clip == null) drawLevelTile(d.key, image, d.weight)
            else clipRect(clip.left, clip.top, clip.right, clip.bottom) { drawLevelTile(d.key, image, d.weight) }
        }
    } finally {
        canvas.restore()
    }
}

private fun DrawScope.drawLevelTile(key: TileKey, image: ImageBitmap, weight: Float) {
    val z = OverlayTiles.zoomOf(key.level)
    scale(1f / z, 1f / z, pivot = Offset.Zero) {
        translate(key.x * OverlayTiles.TILE.toFloat(), key.y * OverlayTiles.TILE.toFloat()) {
            drawImage(image, alpha = weight, blendMode = BlendMode.Plus)
        }
    }
}

/** Tests see each border tile bake here, on its bake thread. */
internal object BorderTilesGate {
    @Volatile
    var onBake: ((TileKey) -> Unit)? = null
}
