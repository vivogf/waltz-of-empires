package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp

private const val FILL_ALPHA = 0.35f

// Colour-blind territory pattern: line spacing and width on screen.
private val PATTERN_STEP = 9.dp
private val PATTERN_STROKE = 1.3.dp

/**
 * Political fills and colour-blind patterns: the part of the map baked into overlay tiles
 * ([OverlayTiles]). The borders are not in it: the border tiles ([BorderTiles]) carry them.
 */
internal class OverlayContent(
    val fills: List<Pair<Path, Color>>,
    /** Colour-blind mode: owner fill path, its bounds and the owner's pattern; empty when off. */
    val patternFills: List<Triple<Path, Rect, String>>,
)

/** The overlay of [model] for territory [control], with the colour-blind [patterns] (empty when off). */
internal fun overlayContent(model: MapModel, control: Map<String, String>, patterns: Map<String, String>): OverlayContent {
    val opacity = if (model.painted && patterns.isEmpty()) 0.23f else FILL_ALPHA
    val fills = control.mapNotNull { (id, nation) ->
        val path = model.ownerFillPath(id)
        val colour = model.powerColors[nation]
        if (path != null && colour != null) path to colour.copy(alpha = opacity) else null
    }
    val patternFills = if (patterns.isEmpty()) emptyList() else control.mapNotNull { (id, nation) ->
        val path = model.ownerFillPath(id)
        val pattern = patterns[nation]
        if (path != null && pattern != null) Triple(path, path.getBounds(), pattern) else null
    }
    return OverlayContent(fills, patternFills)
}

/**
 * Draws the fills and patterns in content pixels ([fit] content pixels per map pixel) for a
 * view at [zoom]: the pattern lines keep their screen width at the zoom the tile is baked for.
 */
internal fun DrawScope.drawOverlay(c: OverlayContent, fit: Float, zoom: Float) {
    val screenToMap = 1f / (fit * zoom)
    scale(fit, fit, pivot = Offset.Zero) {
        c.fills.forEach { (path, colour) -> drawPath(path, colour) }
        if (c.patternFills.isNotEmpty()) {
            val step = PATTERN_STEP.toPx() * screenToMap
            val stroke = PATTERN_STROKE.toPx() * screenToMap
            c.patternFills.forEach { (path, bounds, pattern) ->
                clipPath(path) { drawTerritoryPattern(pattern, bounds, step, stroke) }
            }
        }
    }
}
