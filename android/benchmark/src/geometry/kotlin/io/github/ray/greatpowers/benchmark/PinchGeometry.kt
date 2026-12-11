package io.github.ray.greatpowers.benchmark

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** A screen rectangle in px; [contains] matches android.graphics.Rect (right and bottom exclusive). */
internal data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
    fun contains(x: Int, y: Int) = left < right && top < bottom && x >= left && x < right && y >= top && y < bottom
}

internal data class Pt(val x: Float, val y: Float)

/**
 * A pinch line through the map centre at [angle] degrees (unit vector [ux], [uy]): both fingers may be anywhere
 * from [inner] to [outer] px from the centre, on opposite sides, without touching an overlay.
 */
internal data class PinchBand(val angle: Int, val ux: Float, val uy: Float, val inner: Float, val outer: Float) {
    /** The largest zoom change one pinch inside the band can make. */
    val reach: Float get() = outer / inner
}

/** Pinch and zoom-reading geometry of MapZoomPanBenchmark, free of Android classes so that a JVM test covers it. */
internal object PinchGeometry {
    /** Slack for float rounding: a ratio that equals reach^k needs k parts, not k + 1. */
    private const val EPS = 1e-4f

    /** A node side may differ from the common side by this much from rounding; any more is a cut node. */
    private const val SIDE_TOLERANCE = 1

    /**
     * The clear band with the largest reach over [angles] (the first one wins a tie), or null if no point is clear.
     * A finger distance t is sampled from [minSpan]/2 outwards by [step] while both points stay [edgeMargin] inside
     * [area]; it is clear when neither point lies in a [covers] box. The band is the run of clear samples with the
     * largest outer/inner ratio. The centre itself may be covered: the fingers never go nearer than [minSpan]/2.
     */
    fun band(area: Box, cx: Float, cy: Float, covers: List<Box>, angles: List<Int>, step: Float, edgeMargin: Int, minSpan: Float): PinchBand? {
        fun inside(x: Float, y: Float) =
            x > area.left + edgeMargin && x < area.right - edgeMargin && y > area.top + edgeMargin && y < area.bottom - edgeMargin
        fun free(x: Float, y: Float) = covers.none { it.contains(x.roundToInt(), y.roundToInt()) }
        var best: PinchBand? = null
        for (deg in angles) {
            val rad = Math.toRadians(deg.toDouble())
            val ux = cos(rad).toFloat()
            val uy = sin(rad).toFloat()
            var runStart = -1f
            var runEnd = -1f
            fun closeRun() {
                if (runStart >= 0f) {
                    val b = PinchBand(deg, ux, uy, runStart, runEnd)
                    if (best == null || b.reach > best!!.reach) best = b
                }
                runStart = -1f
            }
            var k = 0
            while (true) {
                val t = minSpan / 2 + k * step
                val ax = cx + t * ux
                val ay = cy + t * uy
                val bx = cx - t * ux
                val by = cy - t * uy
                if (!inside(ax, ay) || !inside(bx, by)) break
                if (free(ax, ay) && free(bx, by)) {
                    if (runStart < 0f) runStart = t
                    runEnd = t
                } else {
                    closeRun()
                }
                k++
            }
            closeRun()
        }
        return best
    }

    /** How many equal pinches inside [band] make the zoom change [ratio]; null if the band allows no change. */
    fun parts(ratio: Float, band: PinchBand): Int? {
        val need = abs(ln(ratio))
        if (need < EPS) return 1
        val per = ln(band.reach)
        if (per < EPS) return null
        return max(1, ceil(need / per - EPS).toInt())
    }

    /** True when a zoom change by [remaining] is no change. */
    fun done(remaining: Float): Boolean = abs(ln(remaining)) < EPS

    /** The zoom change of the next pinch that is left of [remaining]; null when nothing is left or the band allows no change. */
    fun nextPart(remaining: Float, band: PinchBand): Float? {
        if (done(remaining)) return null
        val k = parts(remaining, band) ?: return null
        return remaining.pow(1f / k)
    }

    /**
     * Start and end distance between the fingers of one pinch by [ratio] inside [band]: the larger one is the full
     * band (2 * outer), so the fingers move as far from the centre as the band allows.
     */
    fun spans(ratio: Float, band: PinchBand): Pair<Float, Float> {
        val far = 2f * band.outer
        return if (ratio >= 1f) (far / ratio) to far else far to (far * ratio)
    }

    /**
     * Centres of the `province:` nodes shown whole inside [area]. Province nodes are squares of one size that
     * scales with the zoom; Compose shrinks a node to the part that other nodes or controls leave uncovered, and
     * the area edge cuts nodes, so only squares of the most common side are whole.
     */
    fun wholeNodes(nodes: Map<String, Box>, area: Box, minSide: Int = 1): Map<String, Pt> =
        wholeBoxes(nodes, area, minSide).mapValues { (_, r) -> Pt((r.left + r.right) / 2f, (r.top + r.bottom) / 2f) }

    /**
     * The boxes behind [wholeNodes]. Squares smaller than [minSide] are left out before the common side is taken:
     * a node never gets smaller than at the farthest zoom, and many small clipped squares could outnumber the whole
     * nodes.
     */
    fun wholeBoxes(nodes: Map<String, Box>, area: Box, minSide: Int = 1): Map<String, Box> {
        val squares = nodes.filter { (tag, r) ->
            tag.startsWith("province:") && r.width >= minSide && abs(r.width - r.height) <= SIDE_TOLERANCE &&
                r.left >= area.left && r.top >= area.top && r.right <= area.right && r.bottom <= area.bottom
        }
        val side = nodeSide(squares) ?: return emptyMap()
        return squares.filterValues { abs(it.width - side) <= SIDE_TOLERANCE && abs(it.height - side) <= SIDE_TOLERANCE }
    }

    /** The most common width of [boxes] (the larger one on a tie), or null if there are none. */
    fun nodeSide(boxes: Map<String, Box>): Int? = boxes.values.groupingBy { it.width }.eachCount()
        .maxWithOrNull(compareBy<Map.Entry<Int, Int>> { it.value }.thenBy { it.key })?.key

    /**
     * Pairs of nodes known at both readings, farthest apart now first; pairs nearer than [minDistance] at the
     * first reading are left out (a pixel of rounding is too large a share of them).
     */
    fun zoomPairs(at1x: Map<String, Pt>, now: Map<String, Pt>, minDistance: Float): List<Pair<String, String>> {
        val tags = now.keys.filter { it in at1x }.sorted()
        val pairs = ArrayList<Pair<Pair<String, String>, Float>>()
        for (i in tags.indices) for (j in i + 1 until tags.size) {
            val a = tags[i]
            val b = tags[j]
            if (dist(at1x.getValue(a), at1x.getValue(b)) >= minDistance) pairs.add((a to b) to dist(now.getValue(a), now.getValue(b)))
        }
        return pairs.sortedByDescending { it.second }.map { it.first }
    }

    /** The zoom now, from the distance of [pair] now and at the first reading, made at [farZoom]. */
    fun zoom(at1x: Map<String, Pt>, now: Map<String, Pt>, pair: Pair<String, String>, farZoom: Float): Float =
        dist(now.getValue(pair.first), now.getValue(pair.second)) / dist(at1x.getValue(pair.first), at1x.getValue(pair.second)) * farZoom

    private fun dist(a: Pt, b: Pt) = hypot(a.x - b.x, a.y - b.y)
}
