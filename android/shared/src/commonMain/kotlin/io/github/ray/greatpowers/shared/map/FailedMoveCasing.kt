package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The ink of one drawn political border level inside [powerBorderOverlap]: its simplification
 * [bucket] and half its stroke width (map pixels). The width is the level's baked width
 * ([BorderTiles.strokeMapPx] for [BorderStrokes.POWER]), not a screen-width approximation.
 */
internal class PowerInk(val bucket: Int, val radius: Float)

/** A part of a chevron arm ([lo]..[hi] along the arm, 0..1) that overlaps a power border's ink. */
internal data class OverlapSpan(val lo: Float, val hi: Float)

/** The gap of a failed move's chevron casing beyond the dark rim, as a share of the result line width. */
internal const val CASING_LINE_SHARE = 1.5f / 2.5f

/**
 * The parts of the segment [from]..[to] (map pixels) that lie within [headRadius] plus the
 * border ink's half width of a [BorderKind.Power] border of [paths]. [inks] lists the border
 * levels drawn at the view's quantized zoom, with their buckets and baked half widths. The
 * capsule around each border segment is its round-capped stroke; the result is the union of
 * the intervals, clipped to the segment. Chunk bounds and per-segment bounds narrow the search;
 * the interval itself is the exact point-to-segment distance, including crossing, touching,
 * collinear and degenerate segments. With a [clip], only border ink in that tile counts.
 */
internal fun powerBorderOverlap(
    from: Offset,
    to: Offset,
    paths: BorderPaths,
    inks: List<PowerInk>,
    headRadius: Float,
    clip: Rect? = null,
): List<OverlapSpan> {
    if (inks.isEmpty()) return emptyList()
    val minX = min(from.x, to.x)
    val maxX = max(from.x, to.x)
    val minY = min(from.y, to.y)
    val maxY = max(from.y, to.y)
    // Away from tile edges the ordinary, unclipped distance test is sufficient.
    val tile = clip?.takeUnless {
        minX - headRadius >= it.left && maxX + headRadius <= it.right &&
            minY - headRadius >= it.top && maxY + headRadius <= it.bottom
    }
    val ax = from.x.toDouble()
    val ay = from.y.toDouble()
    val bx = to.x.toDouble()
    val by = to.y.toDouble()
    val found = ArrayList<Span>()
    for (ink in inks) {
        val reach = headRadius + ink.radius
        if (reach < 0f) continue
        fun addSegment(x: Double, y: Double, x1: Double, y1: Double) {
            val span = capsuleSpan(ax, ay, bx, by, x, y, x1, y1, reach.toDouble()) ?: return
            if (tile == null) found += span
            else visibleSpan(span, ax, ay, bx, by, x, y, x1, y1, headRadius.toDouble(), ink.radius.toDouble(), tile)
                ?.let(found::add)
        }
        for (chunk in paths.chunks(BorderKind.Power, ink.bucket)) {
            val b = chunk.bounds
            if (b.right + reach < minX || b.left - reach > maxX || b.bottom + reach < minY || b.top - reach > maxY) continue
            for (line in chunk.lines) {
                val n = line.size / 2
                if (n <= 0) continue
                if (n == 1) {
                    val x = line[0].toDouble()
                    val y = line[1].toDouble()
                    if (x + reach < minX || x - reach > maxX || y + reach < minY || y - reach > maxY) continue
                    addSegment(x, y, x, y)
                    continue
                }
                for (i in 0 until n - 1) {
                    val x0 = line[2 * i].toDouble()
                    val y0 = line[2 * i + 1].toDouble()
                    val x1 = line[2 * i + 2].toDouble()
                    val y1 = line[2 * i + 3].toDouble()
                    if (max(x0, x1) + reach < minX || min(x0, x1) - reach > maxX ||
                        max(y0, y1) + reach < minY || min(y0, y1) - reach > maxY
                    ) continue
                    addSegment(x0, y0, x1, y1)
                }
            }
        }
    }
    if (found.isEmpty()) return emptyList()
    found.sortBy { it.lo }
    val out = ArrayList<OverlapSpan>()
    var lo = found[0].lo
    var hi = found[0].hi
    for (i in 1 until found.size) {
        val s = found[i]
        if (s.lo <= hi + 1e-5) {
            if (s.hi > hi) hi = s.hi
        } else {
            out += OverlapSpan(lo.toFloat().coerceIn(0f, 1f), hi.toFloat().coerceIn(0f, 1f))
            lo = s.lo
            hi = s.hi
        }
    }
    out += OverlapSpan(lo.toFloat().coerceIn(0f, 1f), hi.toFloat().coerceIn(0f, 1f))
    return out
}

/**
 * The MapPaper casing stub paths of an open failed-move chevron: one path of the parts of its two
 * arms (from tip and back±normal, content pixels) that overlap a political border's ink, in
 * content pixels. Null when neither arm overlaps.
 */
internal fun failedMoveCasingPath(
    head: ResultHead,
    fit: Float,
    paths: BorderPaths,
    inks: List<PowerInk>,
    headRadius: Float,
): Path? {
    if (!head.open || fit <= 0f || inks.isEmpty()) return null
    val back = head.tip - head.direction * head.length
    val n = Offset(-head.direction.y, head.direction.x) * (head.length * 0.6f)
    val arms = arrayOf(back + n to head.tip, back - n to head.tip)
    var path: Path? = null
    for ((from, to) in arms) {
        val spans = powerBorderOverlap(
            Offset(from.x / fit, from.y / fit),
            Offset(to.x / fit, to.y / fit),
            paths, inks, headRadius,
        )
        if (spans.isEmpty()) continue
        val p = path ?: Path().also { path = it }
        val dx = to.x - from.x
        val dy = to.y - from.y
        for (s in spans) {
            var t0 = s.lo
            var t1 = s.hi
            if (t1 - t0 < 1e-5f) {
                // A touch is a point span: keep a vanishingly short segment so its round cap draws.
                val mid = (t0 + t1) / 2f
                t0 = (mid - 1e-4f).coerceAtLeast(0f)
                t1 = (mid + 1e-4f).coerceAtMost(1f)
            }
            p.moveTo(from.x + dx * t0, from.y + dy * t0)
            p.lineTo(from.x + dx * t1, from.y + dy * t1)
        }
    }
    return path
}

/**
 * The casing path of an open failed-move [head] for the border tiles actually drawn at the
 * chevron: [BorderTiles.plan] over a local content rectangle around its arms with the ready
 * [ready] tiles and active [shares]. Each draw/stand-in tile is clipped to its own clip (or
 * tile rect) and uses the ink radius and bucket of its own level. A thick arm can
 * overlap ink across a seam even if its axis stays in the neighbouring tile.
 * [mapFit] is the baked fit in content pixels per map pixel. [headRadiusContent]
 * is the chevron's head radius in content pixels.
 */
internal fun failedMoveCasingPathForTiles(
    head: ResultHead,
    mapFit: Float,
    paths: BorderPaths,
    ready: Set<TileKey>,
    shares: List<LevelShare>,
    contentW: Int,
    contentH: Int,
    density: Float,
    headRadiusContent: Float,
): Path? {
    if (!head.open || mapFit <= 0f || density <= 0f || ready.isEmpty() || shares.isEmpty() || contentW <= 0 || contentH <= 0) return null
    val back = head.tip - head.direction * head.length
    val n = Offset(-head.direction.y, head.direction.x) * (head.length * 0.6f)
    val arms = arrayOf(back + n to head.tip, back - n to head.tip)
    var minX = Float.MAX_VALUE
    var minY = Float.MAX_VALUE
    var maxX = -Float.MAX_VALUE
    var maxY = -Float.MAX_VALUE
    for ((a, b) in arms) {
        minX = minOf(minX, a.x, b.x)
        maxX = maxOf(maxX, a.x, b.x)
        minY = minOf(minY, a.y, b.y)
        maxY = maxOf(maxY, a.y, b.y)
    }
    val content = Rect(0f, 0f, contentW.toFloat(), contentH.toFloat())
    val margin = maxOf(1f, headRadiusContent)
    val local = Rect(minX - margin, minY - margin, maxX + margin, maxY + margin).intersect(content)
    if (local.width <= 0f || local.height <= 0f) return null
    val plan = BorderTiles.plan(ready, shares, local, contentW, contentH)
    if (plan.isEmpty()) return null
    val draws = ArrayList<Pair<PowerInk, Rect>>(plan.size)
    for (d in plan) {
        val index = BorderTiles.indexOf(d.key.level)
        if (index < 0) continue
        val rect = (d.clip ?: OverlayTiles.contentRect(d.key)).intersect(local)
        if (rect.width <= 0f || rect.height <= 0f) continue
        val ink = PowerInk(
            BorderTiles.bucket(index),
            BorderTiles.strokeMapPx(BorderKind.Power, mapFit, index, density) / 2f,
        )
        val mapRect = Rect(rect.left / mapFit, rect.top / mapFit, rect.right / mapFit, rect.bottom / mapFit)
        draws += ink to mapRect
    }
    if (draws.isEmpty()) return null
    val headRadius = headRadiusContent / mapFit
    var path: Path? = null
    for ((from, to) in arms) {
        val fromMap = Offset(from.x / mapFit, from.y / mapFit)
        val toMap = Offset(to.x / mapFit, to.y / mapFit)
        val found = ArrayList<OverlapSpan>()
        for ((ink, rect) in draws) {
            found += powerBorderOverlap(fromMap, toMap, paths, listOf(ink), headRadius, rect)
        }
        if (found.isEmpty()) continue
        found.sortBy { it.lo }
        val merged = ArrayList<OverlapSpan>()
        var lo = found[0].lo
        var hi = found[0].hi
        for (i in 1 until found.size) {
            val s = found[i]
            if (s.lo <= hi + 1e-5f) {
                if (s.hi > hi) hi = s.hi
            } else {
                merged += OverlapSpan(lo.coerceIn(0f, 1f), hi.coerceIn(0f, 1f))
                lo = s.lo
                hi = s.hi
            }
        }
        merged += OverlapSpan(lo.coerceIn(0f, 1f), hi.coerceIn(0f, 1f))
        val p = path ?: Path().also { path = it }
        val dx = to.x - from.x
        val dy = to.y - from.y
        for (s in merged) {
            var t0 = s.lo
            var t1 = s.hi
            if (t1 - t0 < 1e-5f) {
                val mid = (t0 + t1) / 2f
                t0 = (mid - 1e-4f).coerceAtLeast(0f)
                t1 = (mid + 1e-4f).coerceAtMost(1f)
            }
            p.moveTo(from.x + dx * t0, from.y + dy * t0)
            p.lineTo(from.x + dx * t1, from.y + dy * t1)
        }
    }
    return path
}

/**
 * Intersect the border stroke with the tile before testing the arm's width. The
 * intersection is convex, so its contact with the moving arm disc is one interval.
 * An extreme is either an original contact inside the tile or a contact on an edge.
 */
private fun visibleSpan(
    span: Span, ax: Double, ay: Double, bx: Double, by: Double,
    cx: Double, cy: Double, dx: Double, dy: Double,
    arm: Double, ink: Double, rect: Rect,
): Span? {
    val left = rect.left.toDouble()
    val top = rect.top.toDouble()
    val right = rect.right.toDouble()
    val bottom = rect.bottom.toDouble()
    val ux = bx - ax
    val uy = by - ay
    val vx = dx - cx
    val vy = dy - cy
    val length2 = vx * vx + vy * vy
    val share = if (arm + ink > 0.0) arm / (arm + ink) else 0.0
    // A point shared by the two strokes, on the shortest line between their axes.
    fun inside(t: Double): Boolean {
        val x = ax + t * ux
        val y = ay + t * uy
        val p = if (length2 == 0.0) 0.0 else (((x - cx) * vx + (y - cy) * vy) / length2).coerceIn(0.0, 1.0)
        val px = x + (cx + p * vx - x) * share
        val py = y + (cy + p * vy - y) * share
        return px in left..right && py in top..bottom
    }
    val start = inside(span.lo)
    val end = inside(span.hi)
    var lo = if (start) span.lo else Double.POSITIVE_INFINITY
    var hi = if (end) span.hi else Double.NEGATIVE_INFINITY
    if (!start || !end) {
        fun edge(x: Double, y: Double, ex: Double, ey: Double) {
            val s = capsuleSpan(x, y, ex, ey, cx, cy, dx, dy, ink) ?: return
            val contact = capsuleSpan(
                ax, ay, bx, by,
                x + (ex - x) * s.lo, y + (ey - y) * s.lo,
                x + (ex - x) * s.hi, y + (ey - y) * s.hi, arm,
            ) ?: return
            lo = min(lo, contact.lo)
            hi = max(hi, contact.hi)
        }
        edge(left, top, right, top)
        edge(left, bottom, right, bottom)
        edge(left, top, left, bottom)
        edge(right, top, right, bottom)
    }
    if (lo > hi) return null
    // Don't lengthen the casing into the neighbouring tile along the arm. Project
    // the tile onto the arm axis, keeping round caps that touch beyond an endpoint.
    val len2 = ux * ux + uy * uy
    if (len2 == 0.0) return span
    val x0 = (left - ax) * ux
    val x1 = (right - ax) * ux
    val y0 = (top - ay) * uy
    val y1 = (bottom - ay) * uy
    val first = ((min(x0, x1) + min(y0, y1)) / len2).coerceIn(0.0, 1.0)
    val last = ((max(x0, x1) + max(y0, y1)) / len2).coerceIn(0.0, 1.0)
    return clipSpan(max(lo, first), min(hi, last))
}

private class Span(val lo: Double, val hi: Double)

private fun clipSpan(lo: Double, hi: Double): Span? {
    val l = max(lo, 0.0)
    val h = min(hi, 1.0)
    if (l > h) {
        // Round an exact touch (or a tiny rounding miss at it) to its point.
        val tol = 1e-7 * (abs(l) + abs(h) + 1.0)
        if (l - h > tol) return null
        val m = ((l + h) / 2.0).coerceIn(0.0, 1.0)
        return Span(m, m)
    }
    return Span(l, h)
}

private fun intersect(a: Span, b: Span): Span? = clipSpan(max(a.lo, b.lo), min(a.hi, b.hi))

/** t in [0,1] with lo <= c0 + c1*t <= hi. */
private fun linearSpan(c0: Double, c1: Double, lo: Double, hi: Double): Span? {
    if (abs(c1) <= 1e-18) {
        val tol = 1e-7 * (abs(c0) + abs(lo) + abs(hi) + 1.0)
        return if (c0 >= lo - tol && c0 <= hi + tol) Span(0.0, 1.0) else null
    }
    val t1 = (lo - c0) / c1
    val t2 = (hi - c0) / c1
    return clipSpan(min(t1, t2), max(t1, t2))
}

/** t in [0,1] where point a+d*t lies within radius r of centre c. */
private fun circleSpan(ax: Double, ay: Double, dx: Double, dy: Double, cx: Double, cy: Double, r: Double): Span? {
    val wx = ax - cx
    val wy = ay - cy
    val a = dx * dx + dy * dy
    val b = 2.0 * (wx * dx + wy * dy)
    val c = wx * wx + wy * wy - r * r
    if (a <= 1e-18) {
        val tol = 1e-7 * (abs(c) + 1.0)
        return if (c <= tol) Span(0.0, 1.0) else null
    }
    val disc = b * b - 4.0 * a * c
    if (disc < 0.0) {
        val tol = 1e-7 * (b * b + abs(4.0 * a * c) + 1.0)
        if (disc < -tol) return null
        val t = -b / (2.0 * a)
        return clipSpan(t, t)
    }
    val root = sqrt(disc)
    return clipSpan((-b - root) / (2.0 * a), (-b + root) / (2.0 * a))
}

/**
 * The interval of t in [0,1] where segment a+d*t is within r of segment c..d (the distance to
 * the segment's capsule). The closest-point projection is split into the two endpoint discs and
 * the strip around the segment's line, each an exact quadratic/linear inequality; the level set
 * is convex, so their union's hull is the interval.
 */
private fun capsuleSpan(
    ax: Double, ay: Double, bx: Double, by: Double,
    cx: Double, cy: Double, dx: Double, dy: Double,
    r: Double,
): Span? {
    val ux = bx - ax
    val uy = by - ay
    val vx = dx - cx
    val vy = dy - cy
    val l2 = vx * vx + vy * vy
    if (l2 <= 1e-18) return circleSpan(ax, ay, ux, uy, cx, cy, r)
    val wx = ax - cx
    val wy = ay - cy
    val s0 = (wx * vx + wy * vy) / l2
    val s1 = (ux * vx + uy * vy) / l2
    val parts = ArrayList<Span>(3)
    // Projection before the start endpoint: closest to c.
    linearSpan(s0, s1, -1e30, 0.0)?.let { l ->
        circleSpan(ax, ay, ux, uy, cx, cy, r)?.let { c -> intersect(l, c)?.let(parts::add) }
    }
    // Projection after the end endpoint: closest to d.
    linearSpan(s0, s1, 1.0, 1e30)?.let { l ->
        circleSpan(ax, ay, ux, uy, dx, dy, r)?.let { c -> intersect(l, c)?.let(parts::add) }
    }
    // Projection on the segment: distance to the infinite line.
    val onSegment = linearSpan(s0, s1, 0.0, 1.0)
    if (onSegment != null) {
        val len = sqrt(l2)
        val u0 = vx * wy - vy * wx
        val u1 = vx * uy - vy * ux
        linearSpan(u0, u1, -r * len, r * len)?.let { strip -> intersect(onSegment, strip)?.let(parts::add) }
    }
    if (parts.isEmpty()) return null
    var lo = parts[0].lo
    var hi = parts[0].hi
    for (i in 1 until parts.size) {
        if (parts[i].lo < lo) lo = parts[i].lo
        if (parts[i].hi > hi) hi = parts[i].hi
    }
    return Span(lo, hi)
}
