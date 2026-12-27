package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import kotlin.math.ceil
import kotlin.math.max

/** Cap height of EB Garamond in em (OS/2 sCapHeight 650 per 1000 units). */
const val CAP_EM = 0.65f

/**
 * One name baked into a sprite page: its pixels at [src] of page [page], and [pivot], the point
 * of them that is put on the name's place: the middle of the advance width, half the cap height
 * above the baseline, so the letters (not the line box) are centred on the place.
 */
internal class LabelSprite(val page: Int, val src: IntOffset, val size: IntSize, val pivot: Offset, val scale: Float = 1f)

/** Names baked into a few bitmaps ("pages"); [sprites] is in the order of the sources, null for a null source. */
internal class SpritePages(val pages: List<ImageBitmap>, val sprites: List<LabelSprite?>) {
    val bytes: Long get() = pages.sumOf { it.width.toLong() * it.height * 4 }
}

/**
 * A name to bake: its layout, measured at the pixel size it is baked at, drawn twice: a paper
 * halo stroke [haloPx] wide, then the [ink] fill. [scale] is the size wanted over the size baked
 * ([quantizedPx]): the sprite is drawn that much larger.
 */
internal class SpriteSource(val fill: TextLayoutResult, val haloPx: Float, val fontPx: Float, val ink: Color, val scale: Float = 1f, val halo: Color = HaloPaper)

/** Measures [text] for a sprite: [fontPx] pixels high, a halo [haloPx] wide under the ink. */
internal fun TextMeasurer.spriteSource(text: String, style: TextStyle, fontPx: Float, haloPx: Float, ink: Color, scale: Float = 1f, halo: Color = HaloPaper): SpriteSource =
    // Density 1: sp are pixels, so the bake does not depend on the screen's density or font scale.
    SpriteSource(measure(text, style.copy(fontSize = fontPx.sp), density = UNIT_DENSITY), haloPx, fontPx, ink, scale, halo)

/**
 * [px] rounded to a whole pixel (at least 1). Names baked at one of a few sizes share the glyphs
 * the text engine rasterises once per size; with a size of its own every name rasterised all its
 * glyphs again, the most of the bake time on a slow phone. Drawn [px] / result larger, a sprite
 * keeps its exact size.
 */
internal fun quantizedPx(px: Float): Float = kotlin.math.round(px).coerceAtLeast(1f)

private val HaloPaper = MapPaper.copy(alpha = 0.85f)

internal val UNIT_DENSITY = Density(1f, 1f)

/** Advance width of [text] in em, letter spacing included. */
internal fun TextMeasurer.widthEm(text: String, style: TextStyle): Float =
    measure(text, style.copy(fontSize = 100.sp), density = UNIT_DENSITY).size.width / 100f

internal object SpriteBaker {
    const val PAGE = 2048
    const val GAP = 2

    /**
     * Packs [sources] in shelves onto pages [PAGE] pixels wide and at most [PAGE] high, and draws
     * them; a null source gets no sprite. The tallest go first, so each shelf holds names of
     * nearly one height and wastes little. The drawing runs on the caller's thread: a
     * TextLayoutResult sets colours on its own paint while drawing, so one thread must own the layouts.
     */
    fun bake(sources: List<SpriteSource?>, upload: (ImageBitmap) -> ImageBitmap = { it }): SpritePages =
        bakeSets(listOf(sources), upload).single()

    /** [bake] for several sets of sources, on the caller's thread. */
    fun bakeSets(sets: List<List<SpriteSource?>>, upload: (ImageBitmap) -> ImageBitmap = { it }): List<SpritePages> {
        val packed = sets.map { pack(it) }
        val jobs = sets.indices.flatMap { set -> packed[set].second.indices.map { page -> set to page } }
        fun drawPage(set: Int, page: Int): ImageBitmap {
            val sources = sets[set]
            val (slots, sizes) = packed[set]
            val image = ImageBitmap(sizes[page].width, sizes[page].height)
            val scope = CanvasDrawScope()
            val canvas = Canvas(image)
            for (i in sources.indices) {
                val s = sources[i] ?: continue
                val slot = slots[i]!!
                if (slot.page != page) continue
                scope.draw(UNIT_DENSITY, LayoutDirection.Ltr, canvas, Size(image.width.toFloat(), image.height.toFloat())) {
                    val topLeft = Offset(slot.x + slot.pad, slot.y + slot.pad)
                    drawText(s.fill, s.halo, topLeft, drawStyle = Stroke(width = s.haloPx, join = StrokeJoin.Round))
                    // Fill named, not left null: Android keeps the last draw style on the layout's paint.
                    drawText(s.fill, s.ink, topLeft, drawStyle = Fill)
                }
            }
            return upload(image)
        }
        // One thread: on the OPPO four threads drew slower (686 ms against 500), sharing the cores
        // and the glyph cache with the map tiles baked at the same time.
        val images = jobs.map { (set, page) -> drawPage(set, page) }
        var next = 0
        return sets.indices.map { set ->
            val sources = sets[set]
            val (slots, sizes) = packed[set]
            val pages = images.subList(next, next + sizes.size).also { next += sizes.size }
            val sprites = sources.mapIndexed { i, s ->
                if (s == null) return@mapIndexed null
                val slot = slots[i]!!
                val pivot = Offset(slot.pad + s.fill.size.width / 2f, slot.pad + s.fill.firstBaseline - CAP_EM * s.fontPx / 2f)
                LabelSprite(slot.page, IntOffset(slot.x, slot.y), IntSize(slot.w, slot.h), pivot, s.scale)
            }
            SpritePages(pages.toList(), sprites)
        }
    }

    /** Bytes of the pages [bake] would allocate for [sources], without allocating them. */
    fun bytes(sources: List<SpriteSource?>): Long = pack(sources).second.sumOf { it.width.toLong() * it.height * 4 }

    private class Slot(val page: Int, val x: Int, val y: Int, val w: Int, val h: Int, val pad: Float)

    private fun pack(sources: List<SpriteSource?>): Pair<Array<Slot?>, List<IntSize>> {
        val slots = arrayOfNulls<Slot>(sources.size)
        val order = sources.indices.filter { sources[it] != null }.sortedByDescending { sources[it]!!.fill.size.height }
        val heights = ArrayList<Int>()
        val widths = ArrayList<Int>()
        var page = 0
        var x = 0
        var y = 0
        var shelf = 0
        var pageW = 0
        for (i in order) {
            val s = sources[i]!!
            val pad = s.haloPx / 2f + 1f
            val w = ceil(s.fill.size.width + 2f * pad).toInt()
            val h = ceil(s.fill.size.height + 2f * pad).toInt()
            if (x > 0 && x + w > PAGE) {
                x = 0
                y += shelf + GAP
                shelf = 0
            }
            if (y > 0 && y + h > PAGE) {
                heights += y + shelf
                widths += pageW
                page++
                x = 0
                y = 0
                shelf = 0
                pageW = 0
            }
            slots[i] = Slot(page, x, y, w, h, pad)
            x += w + GAP
            shelf = max(shelf, h)
            pageW = max(pageW, x)
        }
        heights += y + shelf
        widths += pageW
        return slots to heights.indices.map { IntSize(max(1, widths[it]), max(1, heights[it])) }
    }
}
