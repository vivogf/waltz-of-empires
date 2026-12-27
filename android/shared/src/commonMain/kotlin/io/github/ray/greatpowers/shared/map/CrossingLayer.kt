package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.orders.baseOf
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.roundToInt

private val BridgeOutline = Color(0xFF3D2D24)
private val BridgeDeck = Color(0xFFEFD4A5)
private val BridgeSeam = Color(0xFFAA8059)
private val BridgeBeam = Color(0xFF8D6543)
private val BridgeSelected = Color(0xFFFFC34D)
private val BridgeSelectedSeam = Color(0xFFB37427)
private val BridgeSelectedBeam = Color(0xFFDA922C)

/** On the first turn most banks are empty or hold fleets. Tapping an empty
 * bank should explain the crossing before the player has marched an army there. */
internal fun MapModel.crossingBank(state: StateDto, selected: String?): String? {
    if (crossings.isEmpty() || selected == null || state.phase.type != "Movement") return null
    val bank = baseOf(selected)
    return bank.takeIf {
        crossings.any { it.otherBank(bank) != null } &&
            state.units.none { baseOf(it.province) == bank && it.type != "Army" }
    }
}

/** Use the names actually printed on the map. Iyo has two distinct crossings. */
internal fun MapModel.crossingRoute(state: StateDto, selected: String?): String? {
    val bank = crossingBank(state, selected) ?: return null
    fun name(id: String) = json.provinces.first { it.id == id }.name
    val destinations = crossings.mapNotNull { it.otherBank(bank) }.joinToString(", ") { name(it) }
    return "${name(bank)} ↔ $destinations"
}

@Composable
internal fun CrossingLayer(
    crossings: List<MapCrossingJson>,
    viewport: MapViewport,
    selectedBank: String?,
    modifier: Modifier,
) {
    Canvas(modifier) {
        val zoom = viewport.zoom
        val fit = viewport.fitScale
        if (zoom <= 0f || fit <= 0f) return@Canvas

        for (crossing in crossings) {
            val start = crossing.start.toOffset() * fit
            val end = crossing.end.toOffset() * fit
            val gold = selectedBank != null && crossing.otherBank(selectedBank) != null
            drawCrossing(start, end, zoom, gold)
        }
    }
}

/** One footprint for the plank drawing and the gap in the bank's selection outline. */
private inline fun withDeck(start: Offset, end: Offset, zoom: Float, density: Float, draw: (Rect, Float) -> Unit) {
    if (start == end || zoom <= 0f) return
    val span = end - start
    val center = (start + end) / 2f
    val dp = density / zoom
    val width = (4.6f + 0.44f * (zoom - 1f).coerceIn(0f, 7f)) * dp
    // Keep a recognisable deck over very narrow gaps such as Chikuzen–Nagato.
    val length = span.getDistance().coerceAtLeast(12f * dp)
    val angle = (atan2(span.y, span.x) * 180.0 / PI).toFloat()
    draw(Rect(center - Offset(length, width) / 2f, Size(length, width)), angle)
}

/** Highlight the coast but keep both ends of the deck clear, even when the far bank
 * is lit as a destination. The deck stays under the tokens, labels and orders. */
internal inline fun DrawScope.highlightBanks(
    model: MapModel,
    viewport: MapViewport,
    highlighted: (String) -> Boolean,
    draw: DrawScope.() -> Unit,
) {
    val fit = viewport.fitScale
    if (fit <= 0f) return
    val dp = density
    withTransform({
        for (bridge in model.crossings) {
            if (!highlighted(bridge.a) && !highlighted(bridge.b)) continue
            withDeck(bridge.start.toOffset() * fit, bridge.end.toOffset() * fit, viewport.zoom, dp) { rect, angle ->
                rotate(angle, rect.center)
                clipRect(rect.left, rect.top, rect.right, rect.bottom, ClipOp.Difference)
                rotate(-angle, rect.center)
            }
        }
        scale(fit, fit, pivot = Offset.Zero)
    }, draw)
}

/** Paint a deck between two points in canvas coordinates. Use zoom 1 for an unscaled canvas. */
internal fun DrawScope.drawCrossing(start: Offset, end: Offset, zoom: Float, selected: Boolean) =
    withDeck(start, end, zoom, density) { rect, angle ->
        rotate(angle, rect.center) { drawPlanks(rect, density / zoom, selected) }
    }

private fun DrawScope.drawPlanks(rect: Rect, dp: Float, selected: Boolean) {
    val left = rect.left
    val top = rect.top
    val length = rect.width
    val width = rect.height
    val edge = 0.9f * dp
    val beam = 1.45f * dp
    val innerWidth = width - 2f * edge
    val seamStart = left + edge + beam
    val plankArea = length - 2f * (edge + beam)
    val plankCount = (plankArea / (3.2f * dp)).roundToInt().coerceAtLeast(2)

    drawRect(BridgeOutline, Offset(left, top), Size(length, width))
    drawRect(
        if (selected) BridgeSelected else BridgeDeck,
        Offset(left + edge, top + edge),
        Size(length - 2f * edge, innerWidth),
    )

    val seam = if (selected) BridgeSelectedSeam else BridgeSeam
    for (i in 1 until plankCount) {
        val x = seamStart + plankArea * i / plankCount
        drawLine(seam, Offset(x, top + edge), Offset(x, top + width - edge), strokeWidth = 0.55f * dp)
    }

    val timber = if (selected) BridgeSelectedBeam else BridgeBeam
    drawRect(timber, Offset(left + edge, top + edge), Size(beam, innerWidth))
    drawRect(timber, Offset(left + length - edge - beam, top + edge), Size(beam, innerWidth))
}
