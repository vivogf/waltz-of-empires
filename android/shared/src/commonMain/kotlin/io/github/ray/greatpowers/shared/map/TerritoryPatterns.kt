package io.github.ray.greatpowers.shared.map

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Territory patterns of colour-blind mode, by their `pattern` name in map.json. Every map gives
 * its powers pairwise different patterns (mapgen checks it), so a pattern, and the unit mark
 * drawn from it ([drawPowerMark]), names one power of the map without colour.
 */
val TERRITORY_PATTERNS = listOf("diag", "hstripe", "vstripe", "cross", "dots", "grid", "checker", "backdiag")

/** Colour-blind mode: territory patterns and power marks on units. Off unless the app sets it. */
val LocalColorBlind = compositionLocalOf { false }

/**
 * The system font scale for map labels. The in-app text size scales the UI text only; the map
 * keeps its label sizes, because label placement is checked at those sizes. Null: no override.
 */
val LocalMapFontScale = staticCompositionLocalOf<Float?> { null }

/** Ink of the territory patterns, over the translucent owner fill. */
val PatternInk = MapInk.copy(alpha = 0.6f)

/**
 * Draws [pattern] over [bounds] (the caller clips to the province) with lines [stroke] wide every
 * [step], both in the current coordinates. The grid is anchored at the origin, so neighbouring
 * provinces of one power join into one continuous pattern.
 */
fun DrawScope.drawTerritoryPattern(pattern: String, bounds: Rect, step: Float, stroke: Float, color: Color = PatternInk) {
    if (step <= 0f || bounds.isEmpty) return
    val line = Stroke(width = stroke, cap = StrokeCap.Butt)
    fun from(v: Float) = floor(v / step) * step
    fun to(v: Float) = ceil(v / step) * step
    val horizontal = Path().apply {
        var y = from(bounds.top)
        while (y <= bounds.bottom) { moveTo(bounds.left, y); lineTo(bounds.right, y); y += step }
    }
    val vertical = Path().apply {
        var x = from(bounds.left)
        while (x <= bounds.right) { moveTo(x, bounds.top); lineTo(x, bounds.bottom); x += step }
    }
    // Diagonals x + y = c ("/") and x - y = c ("\"), every step along the axis.
    val rising = Path().apply {
        var c = from(bounds.left + bounds.top)
        val end = to(bounds.right + bounds.bottom)
        while (c <= end) { moveTo(c - bounds.bottom, bounds.bottom); lineTo(c - bounds.top, bounds.top); c += step }
    }
    val falling = Path().apply {
        var c = from(bounds.left - bounds.bottom)
        val end = to(bounds.right - bounds.top)
        while (c <= end) { moveTo(c + bounds.top, bounds.top); lineTo(c + bounds.bottom, bounds.bottom); c += step }
    }
    when (pattern) {
        "hstripe" -> drawPath(horizontal, color, style = line)
        "vstripe" -> drawPath(vertical, color, style = line)
        "backdiag" -> drawPath(falling, color, style = line)
        "grid" -> { drawPath(horizontal, color, style = line); drawPath(vertical, color, style = line) }
        "cross" -> { drawPath(rising, color, style = line); drawPath(falling, color, style = line) }
        "dots" -> {
            val r = stroke * 1.3f
            val dots = Path().apply {
                var y = from(bounds.top)
                var row = floor(bounds.top / step).toInt()
                while (y <= bounds.bottom + step) {
                    // Every other row is shifted by half a step: dots never line up into stripes.
                    var x = from(bounds.left) - step + if (row % 2 == 0) 0f else step / 2f
                    while (x <= bounds.right + step) { addOval(Rect(Offset(x, y), r)); x += step }
                    y += step
                    row++
                }
            }
            drawPath(dots, color)
        }
        "checker" -> {
            val cell = step * 0.75f
            val squares = Path().apply {
                var j = floor(bounds.top / cell).toInt()
                while (j * cell <= bounds.bottom) {
                    var i = floor(bounds.left / cell).toInt()
                    while (i * cell <= bounds.right) {
                        if ((i + j) % 2 == 0) addRect(Rect(i * cell, j * cell, (i + 1) * cell, (j + 1) * cell))
                        i++
                    }
                    j++
                }
            }
            drawPath(squares, color.copy(alpha = color.alpha * 0.6f))
        }
        else -> drawPath(rising, color, style = line) // "diag" and any name a newer map may bring
    }
}

/**
 * The non-colour mark of a power on its unit tokens: an ink shape on a paper disc of [radius]
 * at [center], chosen by the power's territory [pattern], so it is unique within a map.
 */
fun DrawScope.drawPowerMark(pattern: String, center: Offset, radius: Float) {
    drawCircle(MapPaper, radius, center)
    drawCircle(MapInk, radius, center, style = Stroke(width = radius * 0.16f))
    val s = radius * 0.62f
    val bar = Stroke(width = s * 0.42f, cap = StrokeCap.Butt, join = StrokeJoin.Miter)
    fun at(x: Float, y: Float) = Offset(center.x + x * s, center.y + y * s)
    when (pattern) {
        "hstripe" -> drawRect(MapInk, at(-0.75f, -0.75f), androidx.compose.ui.geometry.Size(1.5f * s, 1.5f * s))
        "vstripe" -> drawPath(polygon(listOf(at(0f, -1f), at(1f, 0f), at(0f, 1f), at(-1f, 0f))), MapInk)
        "cross" -> {
            drawLine(MapInk, at(-0.8f, -0.8f), at(0.8f, 0.8f), bar.width)
            drawLine(MapInk, at(0.8f, -0.8f), at(-0.8f, 0.8f), bar.width)
        }
        "dots" -> drawCircle(MapInk, s * 0.62f, center)
        "backdiag" -> drawPath(polygon(listOf(at(-0.9f, -0.7f), at(0.9f, -0.7f), at(0f, 0.95f))), MapInk)
        "grid" -> {
            drawLine(MapInk, at(-1f, 0f), at(1f, 0f), bar.width)
            drawLine(MapInk, at(0f, -1f), at(0f, 1f), bar.width)
        }
        "checker" -> {
            val pts = (0 until 10).map { k ->
                val a = -PI / 2 + k * PI / 5
                val r = if (k % 2 == 0) 1.05f else 0.42f
                at((cos(a) * r).toFloat(), (sin(a) * r).toFloat())
            }
            drawPath(polygon(pts), MapInk)
        }
        else -> drawPath(polygon(listOf(at(0f, -0.95f), at(0.9f, 0.7f), at(-0.9f, 0.7f))), MapInk)
    }
}

private fun polygon(points: List<Offset>) = Path().apply {
    moveTo(points[0].x, points[0].y)
    for (p in points.drop(1)) lineTo(p.x, p.y)
    close()
}
