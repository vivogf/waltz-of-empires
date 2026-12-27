package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath

/** Army travelling by sea. The fleet's link uses dots and support uses short dashes. */
internal fun convoyMoveEffect(w: Float): PathEffect =
    PathEffect.dashPathEffect(floatArrayOf(w * 7f, w * 2.6f))

/** A convoy fleet's sign: a dark anchor on a light disc, rimmed in the fleet's colour and dark edge. */
internal fun DrawScope.drawConvoyAnchor(at: Offset, radius: Float, colour: Color, edge: Color) {
    if (radius <= 0f) return
    val alpha = colour.alpha
    fun point(x: Float, y: Float) = at + Offset(x, y) * radius
    // Concentric rims fill the caller's bounds exactly: dark edge, player colour, light centre.
    drawCircle(edge, radius, at)
    drawCircle(colour, radius * 0.90f, at)
    drawCircle(MapPaper.copy(alpha = alpha), radius * 0.76f, at)
    drawCircle(
        MapInk.copy(alpha = alpha), radius * 0.76f, at,
        style = Stroke(radius * 0.045f),
    )
    val ink = MapInk.copy(alpha = alpha)
    fun stroke(x: Float, y: Float, u: Float, v: Float, width: Float) =
        drawLine(ink, point(x, y), point(u, v), strokeWidth = width, cap = StrokeCap.Round)
    drawCircle(ink, radius * 0.155f, point(0f, -0.40f), style = Stroke(radius * 0.12f))
    stroke(0f, -0.25f, 0f, 0.50f, radius * 0.16f)
    stroke(-0.33f, -0.16f, 0.33f, -0.16f, radius * 0.14f)
    val arms = Path().apply {
        moveTo(point(-0.50f, 0.10f).x, point(-0.50f, 0.10f).y)
        quadraticTo(point(-0.38f, 0.50f).x, point(-0.38f, 0.50f).y, point(0f, 0.52f).x, point(0f, 0.52f).y)
        quadraticTo(point(0.38f, 0.50f).x, point(0.38f, 0.50f).y, point(0.50f, 0.10f).x, point(0.50f, 0.10f).y)
    }
    drawPath(arms, ink, style = Stroke(radius * 0.15f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    val flukes = Path().apply {
        for (side in listOf(-1f, 1f)) {
            val tip = point(side * 0.58f, -0.02f)
            val inner = point(side * 0.34f, 0.08f)
            val base = point(side * 0.48f, 0.28f)
            moveTo(tip.x, tip.y)
            lineTo(inner.x, inner.y)
            lineTo(base.x, base.y)
            close()
        }
    }
    drawPath(flukes, ink)
}

/** Same corners for the painted chevron, taps and label clearance. */
internal fun retreatWings(tip: Offset, direction: Offset, length: Float, span: Float): List<Offset> {
    if (length <= 0f || direction == Offset.Zero) return emptyList()
    val dir = direction / direction.getDistance()
    // Squeeze the chevron along the shaft on a short hop. Keep its wings wide.
    val depth = ((span / length - 1.25f) / 1.15f).coerceIn(0.50f, 1f)
    val apex = tip - dir * (length * (1f + 0.60f * depth))
    val back = apex - dir * (length * 0.55f * depth)
    val side = Offset(-dir.y, dir.x) * (length * 0.78f)
    return listOf(back + side, apex, back - side)
}

internal fun ResultShape.retreatWings(): List<Offset> {
    val h = head ?: return emptyList()
    if (kind != ResultKind.Retreat || points.isEmpty()) return emptyList()
    return retreatWings(h.tip, h.direction, h.length, (h.tip - points.first()).getDistance())
}

/** The light outline keeps the second arrowhead separate from the shaft. */
internal fun DrawScope.drawRetreatChevron(
    tip: Offset, direction: Offset, length: Float, colour: Color, underlay: Color, strokeWidth: Float,
    span: Float = Float.POSITIVE_INFINITY,
) {
    val corners = retreatWings(tip, direction, length, span)
    if (corners.isEmpty()) return
    val w = minOf(strokeWidth, length * 0.30f)
    val rim = w * 0.35f
    val casing = w * 1.7f + 2f * minOf(strokeWidth * 0.25f, length * 0.07f)
    val path = Path().apply {
        moveTo(corners[0].x, corners[0].y)
        lineTo(corners[1].x, corners[1].y)
        lineTo(corners[2].x, corners[2].y)
    }
    fun draw(c: Color, width: Float) =
        drawPath(path, c, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
    draw(MapPaper.copy(alpha = colour.alpha), casing)
    draw(underlay, w + 2f * rim)
    draw(colour, w)
}

/** Keep both the final dash and the ring behind the badge of a held supply centre. */
internal inline fun DrawScope.outsideHeldBadge(
    held: Offset?, token: Float, radius: Float, draw: DrawScope.() -> Unit,
) {
    if (held == null || radius <= 0f) return draw()
    val badge = Path().apply { addOval(Rect(scBadgeCentre(held, token), radius)) }
    clipPath(badge, ClipOp.Difference) { draw() }
}
