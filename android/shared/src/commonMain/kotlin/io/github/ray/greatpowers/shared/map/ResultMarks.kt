package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.model.DislodgedDto
import io.github.ray.greatpowers.shared.model.ScChangeDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.ui.ResultMark

/** The red of a failed order's cross and of a dislodged unit's ring. */
val ResultFailRed = Color(0xFFC62828)

/**
 * What the map shows while the turn results are open: the board the shown phase left
 * ([units], the dislodged units waiting to retreat, [retreating], and the centre owners before
 * the phase, [centres]) in place of the game's,
 * and on it the [marks] of the shown orders (their arrows start at the provinces the units left),
 * a red ring around each unit in [dislodged] (the nodes it stood on, coast included; the ring
 * circles the dislodged token while it waits beside the winner, else the province) and a ring in
 * the new owner's colour on each centre of [centreChanges]. The orders of the [retreating] units
 * and of the units that were dislodged when the phase began ([startBeside]) start at their
 * dislodged token.
 */
@Immutable
data class ResultsLayer(
    val units: List<UnitDto>,
    val retreating: List<DislodgedDto>,
    val centres: Map<String, String>,
    val marks: List<ResultMark>,
    val dislodged: Set<String>,
    val centreChanges: List<ScChangeDto>,
    val startBeside: Set<String> = emptySet(),
) {
    val retreatFrom: Set<String> get() = retreating.mapTo(HashSet()) { it.province } + startBeside
}

private val MARK_WIDTH = 2.5.dp
private val MARK_HALO = 1.25.dp

/** The player's own marks are this much wider, so they stand out among the bots' (as in the mockup). */
private const val OWN_WIDTH = 1.4f

/** Alpha of a failed order's mark and of its underlay: it reads as "did not happen". */
private const val FAILED_ALPHA = 0.45f

/**
 * The orders of a resolved phase on the map, each in its power's colour with the order marks'
 * line styles ([markArrow], [markLine], [markRing], [markDot]): a failed order is pale with a red
 * cross at its end, an unused convoy pale without one; a build is the unit silhouette in the
 * power's colour, a disband a cross. Sizes follow [OrderMarks].
 */
@Composable
internal fun ResultMarks(model: MapModel, layer: ResultsLayer, viewport: MapViewport, modifier: Modifier) {
    if (layer.marks.isEmpty() && layer.dislodged.isEmpty() && layer.centreChanges.isEmpty()) return
    val colours = remember(model, layer) { layer.marks.map { markColour(model, it.nation) } }
    val scAnchors = remember(model) { model.scAnchors() }
    val retreatFrom = remember(layer) { layer.retreatFrom }
    Canvas(modifier) {
        val fit = viewport.fitScale
        val zoom = viewport.zoom.coerceAtLeast(0.01f)
        val px = 1f / zoom
        val token = tokenContentPx(TOKEN_SIZE.toPx(), zoom)
        val ring = token * 0.75f
        val w = MARK_WIDTH.toPx() * px
        val halo = MARK_HALO.toPx() * px
        layer.centreChanges.forEach { c ->
            val at = scAnchors[c.province]?.let { it * fit } ?: return@forEach
            val colour = if (c.to.isEmpty()) MarkFallbackInk else markColour(model, c.to)
            markRing(at, token * 0.42f, colour, w, halo)
        }
        layer.dislodged.forEach { p ->
            // A dislodged unit that waits beside its province is circled there, not the winner's token.
            val at = (if (p in retreatFrom) dislodgedCenter(model, p, fit, token) else model.unitAnchor(p)?.let { it * fit }) ?: return@forEach
            markRing(at, ring * 1.05f, ResultFailRed, w, halo, PathEffect.dashPathEffect(floatArrayOf(w * 2f, w * 1.5f)))
        }
        layer.marks.forEachIndexed { i, m ->
            val from = if (m.order[0] in retreatFrom) dislodgedCenter(model, m.order[0], fit, token) else null
            drawResultMark(model, m, colours[i], fit, if (m.own) w * OWN_WIDTH else w, halo, token, ring, from)
        }
    }
}

private fun DrawScope.markRing(c: Offset, r: Float, colour: Color, w: Float, halo: Float, effect: PathEffect) {
    // A dashed ring: the primitives' ring is solid, so draw the circle as a closed dashed path.
    drawCircle(MarkUnderlay, r, c, style = androidx.compose.ui.graphics.drawscope.Stroke(w + 2f * halo, pathEffect = effect))
    drawCircle(colour, r, c, style = androidx.compose.ui.graphics.drawscope.Stroke(w, pathEffect = effect))
}

private fun DrawScope.drawResultMark(model: MapModel, m: ResultMark, base: Color, fit: Float, w: Float, halo: Float, token: Float, ring: Float, from: Offset?) {
    fun at(node: String): Offset? = model.unitAnchor(node)?.let { it * fit }
    val o = m.order
    val src = from ?: at(o[0]) ?: return
    val pale = m.failed || m.result == "convoyUnused"
    val colour = if (pale) base.copy(alpha = FAILED_ALPHA) else base
    val underlay = if (pale) MarkUnderlay.copy(alpha = MarkUnderlay.alpha * FAILED_ALPHA) else MarkUnderlay
    val dash = PathEffect.dashPathEffect(floatArrayOf(w * 3f, w * 2f))
    // Where the red cross of a failed order goes: the end of what it tried.
    var end: Offset? = null
    when (o.getOrNull(1)) {
        "Move", "MoveViaConvoy" -> {
            val dst = o.getOrNull(2)?.let(::at) ?: return
            markArrow(src, dst, ring, ring, colour, w, halo, if (o[1] == "MoveViaConvoy") dash else null, underlay)
            end = along(dst, src, minOf(ring, (dst - src).getDistance() * 0.25f) + w * 4f)
        }
        "Support" -> {
            val a = o.getOrNull(2)?.let(::at) ?: return
            val b = o.getOrNull(3)?.let(::at) ?: return
            if (o[2] == o[3]) {
                markLine(src, a, ring, ring * 0.95f, colour, w, halo, dash, underlay)
                markRing(a, ring * 0.95f, colour, w, halo, underlay)
                end = along(a, src, ring * 0.95f)
            } else {
                val mid = (a + b) / 2f
                markLine(src, mid, ring, w * 2f, colour, w, halo, dash, underlay)
                markDot(mid, w * 2f, colour, halo, underlay)
                end = mid
            }
        }
        "Convoy" -> {
            val a = o.getOrNull(2)?.let(::at) ?: return
            val b = o.getOrNull(3)?.let(::at) ?: return
            val mid = (a + b) / 2f
            markLine(src, mid, ring, w * 2f, colour, w, halo, PathEffect.dashPathEffect(floatArrayOf(w, w * 1.5f)), underlay)
            markDot(mid, w * 2f, colour, halo, underlay)
            end = mid
        }
        "Hold" -> {
            // A dislodged holder gets the red ring of the dislodged units instead.
            if (m.result != "dislodged") markRing(src, ring * 0.95f, colour, w, halo, underlay)
            return
        }
        "Build" -> {
            drawUnitToken(o.getOrNull(2) ?: "Army", src, token, colour, halo = MapPaper)
            end = src
        }
        "Disband" -> {
            val d = ring * 0.9f
            markLine(src - Offset(d, d), src + Offset(d, d), 0f, 0f, colour, w, halo, null, underlay)
            markLine(src - Offset(d, -d), src + Offset(d, -d), 0f, 0f, colour, w, halo, null, underlay)
            return
        }
    }
    if (m.failed && end != null) cross(end, w * 2.6f, w, halo)
}

private fun DrawScope.cross(c: Offset, d: Float, w: Float, halo: Float) {
    markLine(c - Offset(d, d), c + Offset(d, d), 0f, 0f, ResultFailRed, w, halo, null)
    markLine(c - Offset(d, -d), c + Offset(d, -d), 0f, 0f, ResultFailRed, w, halo, null)
}

/** Point [d] along the segment a→b from [a]. */
private fun along(a: Offset, b: Offset, d: Float): Offset {
    val v = b - a
    val len = v.getDistance()
    return if (len == 0f) a else a + v * (d / len)
}
