package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp

private val REACH_BORDER = 2.dp

/**
 * The provinces another power's unit can move to ([provinces], base ids): a still outline in
 * that power's [colour] over a dark ink line, and a faint fill, at a constant screen width. Not
 * a target: no pulse, no dots, no taps.
 */
@Composable
internal fun ReachHighlight(model: MapModel, provinces: Set<String>, colour: Color, viewport: MapViewport, modifier: Modifier) {
    val paths = provinces.mapNotNull { model.provincePaths[it] }
    if (paths.isEmpty()) return
    Canvas(modifier) {
        val fit = viewport.fitScale
        // The live zoom, read while drawing: the outline keeps its screen width mid-pinch.
        val width = REACH_BORDER.toPx() / (fit * viewport.zoom.coerceAtLeast(0.01f))
        scale(fit, fit, pivot = Offset.Zero) {
            paths.forEach { path ->
                drawPath(path, colour.copy(alpha = 0.16f))
                drawPath(path, MapInk.copy(alpha = 0.7f), style = Stroke(width * 2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(path, colour, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}
