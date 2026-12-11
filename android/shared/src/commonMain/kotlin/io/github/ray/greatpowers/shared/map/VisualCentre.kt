package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The visual centre of a province outline [rings] (map pixels, even-odd): its pole of
 * inaccessibility, the inside point farthest from the border (the polylabel search, Agafonkin
 * 2016). Square cells cover the bounds; a cell is split while a point in it could still be more
 * than [precision] map pixels deeper than the best point found. Null for an outline with no inside.
 */
fun visualCentre(rings: List<IntArray>, precision: Float = 1f): Offset? {
    var x0 = Float.MAX_VALUE
    var y0 = Float.MAX_VALUE
    var x1 = -Float.MAX_VALUE
    var y1 = -Float.MAX_VALUE
    for (r in rings) for (k in 0 until r.size / 2) {
        x0 = min(x0, r[2 * k].toFloat()); x1 = max(x1, r[2 * k].toFloat())
        y0 = min(y0, r[2 * k + 1].toFloat()); y1 = max(y1, r[2 * k + 1].toFloat())
    }
    if (x1 <= x0 || y1 <= y0) return null
    val segs = Segments(rings)
    val cells = CellHeap()
    val side = min(x1 - x0, y1 - y0)
    var y = y0
    while (y < y1) {
        var x = x0
        while (x < x1) {
            cells.push(x + side / 2f, y + side / 2f, side / 2f, segs.depth(x + side / 2f, y + side / 2f))
            x += side
        }
        y += side
    }
    var bx = (x0 + x1) / 2f
    var by = (y0 + y1) / 2f
    var best = segs.depth(bx, by)
    // The area centroid is often deep already: a good first best prunes most cells.
    areaCentroid(rings)?.let { (cx, cy) ->
        val d = segs.depth(cx, cy)
        if (d > best) {
            best = d; bx = cx; by = cy
        }
    }
    while (cells.size > 0) {
        val cx = cells.topX
        val cy = cells.topY
        val h = cells.topH
        val d = cells.topD
        cells.pop()
        if (d > best) {
            best = d
            bx = cx
            by = cy
        }
        // The deepest a point of this cell can be: its middle's depth plus the half diagonal.
        if (d + h * SQRT2 - best <= precision) continue
        val q = h / 2f
        for ((dx, dy) in QUARTERS) cells.push(cx + dx * q, cy + dy * q, q, segs.depth(cx + dx * q, cy + dy * q))
    }
    return if (best > 0f) Offset(bx, by) else null
}

/**
 * The direction of the longest chord of [rings] through [centre], in whole degrees from −90
 * (reading upwards) to 85, in [LONG_AXIS_STEP] steps: the province's long axis at its centre.
 */
fun longAxis(rings: List<IntArray>, centre: Offset): Float {
    var best = 0f
    var longest = -1f
    var a = -90
    while (a < 90) {
        val l = ProvinceLabelLayout.chord(rings, centre, a.toFloat())
        if (l > longest + 1e-3f) {
            longest = l
            best = a.toFloat()
        }
        a += LONG_AXIS_STEP
    }
    return best
}

/** The centroid of the area of [rings] (signed, so holes count out), or null with no area. */
private fun areaCentroid(rings: List<IntArray>): Pair<Float, Float>? {
    var a = 0.0
    var cx = 0.0
    var cy = 0.0
    for (r in rings) {
        val n = r.size / 2
        for (k in 0 until n) {
            val x0 = r[2 * k].toDouble()
            val y0 = r[2 * k + 1].toDouble()
            val x1 = r[(2 * k + 2) % r.size].toDouble()
            val y1 = r[(2 * k + 3) % r.size].toDouble()
            val f = x0 * y1 - x1 * y0
            a += f
            cx += (x0 + x1) * f
            cy += (y0 + y1) * f
        }
    }
    if (a == 0.0) return null
    return (cx / (3 * a)).toFloat() to (cy / (3 * a)).toFloat()
}

private const val LONG_AXIS_STEP = 5
private const val SQRT2 = 1.4142135f
private val QUARTERS = listOf(-1 to -1, 1 to -1, -1 to 1, 1 to 1)

/** The edges of an outline as flat arrays, for [depth]: one start point, one direction and its 1 / length² per edge. */
private class Segments(rings: List<IntArray>) {
    private val n = rings.sumOf { it.size / 2 }
    private val ax = FloatArray(n)
    private val ay = FloatArray(n)
    private val dx = FloatArray(n)
    private val dy = FloatArray(n)
    private val il = FloatArray(n)

    init {
        var e = 0
        for (ring in rings) for (k in 0 until ring.size / 2) {
            ax[e] = ring[2 * k].toFloat()
            ay[e] = ring[2 * k + 1].toFloat()
            dx[e] = ring[(2 * k + 2) % ring.size] - ax[e]
            dy[e] = ring[(2 * k + 3) % ring.size] - ay[e]
            val l = dx[e] * dx[e] + dy[e] * dy[e]
            il[e] = if (l == 0f) 0f else 1f / l
            e++
        }
    }

    /** Distance from ([x], [y]) to the nearest edge: positive inside (even-odd), negative outside. */
    fun depth(x: Float, y: Float): Float {
        var inside = false
        var d2 = Float.MAX_VALUE
        for (e in 0 until n) {
            val px = x - ax[e]
            val py = y - ay[e]
            val ex = dx[e]
            val ey = dy[e]
            val by = ay[e] + ey
            // The ray to the right crosses the edge: px < py · ex / ey, multiplied out by ey.
            if ((ay[e] > y) != (by > y) && ((px * ey < py * ex) == (ey > 0f))) inside = !inside
            val t = ((px * ex + py * ey) * il[e]).coerceIn(0f, 1f)
            val qx = px - t * ex
            val qy = py - t * ey
            val q = qx * qx + qy * qy
            if (q < d2) d2 = q
        }
        val d = if (d2 == Float.MAX_VALUE) 0f else sqrt(d2)
        return if (inside) d else -d
    }
}

/** Cells of [visualCentre] by the deepest a point in them can be, deepest first (a binary heap). */
private class CellHeap {
    private var x = FloatArray(64)
    private var y = FloatArray(64)
    private var h = FloatArray(64)
    private var d = FloatArray(64)
    var size = 0
        private set

    val topX get() = x[0]
    val topY get() = y[0]
    val topH get() = h[0]
    val topD get() = d[0]

    private fun key(i: Int) = d[i] + h[i] * SQRT2

    fun push(cx: Float, cy: Float, ch: Float, cd: Float) {
        if (size == x.size) {
            x = x.copyOf(size * 2); y = y.copyOf(size * 2); h = h.copyOf(size * 2); d = d.copyOf(size * 2)
        }
        var i = size++
        x[i] = cx; y[i] = cy; h[i] = ch; d[i] = cd
        while (i > 0) {
            val p = (i - 1) / 2
            if (key(p) >= key(i)) break
            swap(i, p)
            i = p
        }
    }

    fun pop() {
        size--
        if (size == 0) return
        swap(0, size)
        var i = 0
        while (true) {
            val l = 2 * i + 1
            val r = l + 1
            var m = i
            if (l < size && key(l) > key(m)) m = l
            if (r < size && key(r) > key(m)) m = r
            if (m == i) return
            swap(i, m)
            i = m
        }
    }

    private fun swap(i: Int, j: Int) {
        var t = x[i]; x[i] = x[j]; x[j] = t
        t = y[i]; y[i] = y[j]; y[j] = t
        t = h[i]; h[i] = h[j]; h[j] = t
        t = d[i]; d[i] = d[j]; d[j] = t
    }
}
