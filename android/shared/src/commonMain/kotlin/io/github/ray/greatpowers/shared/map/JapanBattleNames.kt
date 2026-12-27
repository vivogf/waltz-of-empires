package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import io.github.ray.greatpowers.shared.map.ProvinceLabelLayout.Box
import io.github.ray.greatpowers.shared.map.ProvinceLabelLayout.FADE_FROM
import io.github.ray.greatpowers.shared.map.ProvinceLabelLayout.japanBox
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Keep the printed form and type size. Reserve the largest visible ink in each zoom band. */
internal fun japanBattleNames(
    model: MapModel,
    placed: List<LabelPlacement>,
    pieces: List<LabelObstacle>,
    fitDp: Float,
    marks: List<ResultNameLine>,
): BoardNames {
    val reach = ProvinceLabelLayout.Reach(fitDp, FADE_FROM, MapViewport.MAX_MANUAL_ZOOM)
    val board = ProvinceLabelLayout.JapanObstacles(pieces, reach)
    val w = model.width.toFloat()
    val h = model.height.toFloat()
    val boxes = placed.map { p ->
        japanBox(requireNotNull(p.request), p.center, p.angleDeg, p.size)
    }.toMutableList()
    val leaders = mutableListOf<Box>()
    val pins = mutableMapOf<String, Offset>()
    val out = placed.toMutableList()
    for ((i, p) in placed.withIndex()) {
        val r = requireNotNull(p.request)
        fun clear(b: Box, boxAt: (Float) -> Box): Boolean {
            if (!b.inside(w, h) || !board.clear(b) || leaders.any { it.overlaps(b) }) return false
            if (boxes.indices.any { it != i && boxes[it].overlaps(b) }) return false
            return marks.none { mark ->
                val scale = ProvinceLabelLayout.labelScale(mark.zoom)
                mark.touches(b) && (scale == 1f || mark.touches(boxAt(scale)))
            }
        }
        fun nameClear(at: Offset, angle: Float): Boolean =
            clear(japanBox(r, at, angle, p.size)) { scale -> japanBox(r, at, angle, p.size * scale) }

        val free = nameClear(p.center, p.angleDeg)
        if (free && p.angleDeg == 0f) continue
        val site = r.interiorSites.firstOrNull { nameClear(it.center, it.angle) }
            ?: ProvinceLabelLayout.interiorGuide(p, w, h, angleAllowed = { it == 0f }) { nameClear(it.center, it.angle) }
        if (site != null) {
            boxes[i] = site.box
            out[i] = p.copy(center = site.center, angleDeg = site.angle, place = NamePlace.Moved)
            continue
        }
        val callout = battleCallout(p, r, ::clear)
        if (callout != null) {
            boxes[i] = callout.panel
            leaders += callout.line
            pins[p.id] = callout.pin
            out[i] = p.copy(center = callout.center, angleDeg = 0f, place = NamePlace.Moved)
        } else if (!free && p.place != NamePlace.Covered) {
            val fallback = ProvinceLabelLayout.interiorGap(p, w, h, guideAngle = { it != 0f }) {
                nameClear(it.center, it.angle)
            } ?: continue
            boxes[i] = fallback.box
            out[i] = p.copy(center = fallback.center, angleDeg = fallback.angle, place = NamePlace.Moved)
        }
    }
    return BoardNames(out, pins)
}

private class Callout(val center: Offset, val pin: Offset, val panel: Box, val line: Box)

private fun panelBox(r: LabelRequest, at: Offset, size: Float): Box {
    val b = japanBox(r, at, 0f, size)
    return Box(b.c, b.hw + size * 0.16f, b.hh + size * 0.08f, 0f)
}

/** A short, straight stem from a free patch of its own province. Reserve the whole stem,
 * including the part underneath the panel that becomes exposed as the user zooms in. */
private fun battleCallout(p: LabelPlacement, r: LabelRequest, clear: (Box, (Float) -> Box) -> Boolean): Callout? {
    val em = p.size
    val origin = r.centre ?: r.anchor
    val ring = r.along(0f)
    val panel = panelBox(r, Offset.Zero, em)
    val radius = em * 0.22f
    fun inside(pin: Offset, gap: Float) = (-1..1).all {
        ring.insideLength(pin + Offset(0f, it * gap), -gap, gap) >= 1.99f * gap
    }
    val axes = listOf(Offset(-1f, 0f), Offset(1f, 0f), Offset(0f, -1f), Offset(0f, 1f))
    val directions = (0 until 48).map { i ->
        val angle = (i * PI / 24).toFloat()
        Offset(cos(angle), sin(angle))
    }
    var best: Callout? = null
    var bestCost = Float.POSITIVE_INFINITY
    fun tryPin(step: Int, dir: Offset) {
        val pin = origin + dir * (step * em / 8f)
        // The dot and halo must fit. Prefer more clearance from the border when possible.
        if (!inside(pin, radius) || !clear(Box(pin, radius, radius, 0f)) { scale ->
                Box(pin, radius * scale, radius * scale, 0f)
            }) return
        val nearBorder = if (inside(pin, em * 0.46f)) 0f else em
        for (axis in axes) {
            if (axis.x * dir.x + axis.y * dir.y < 0.45f) continue
            val half = if (axis.x != 0f) panel.hw else panel.hh
            for (length in listOf(0.85f, 1.2f, 1.6f, 2f)) {
                val distance = half + em * length
                val center = pin + axis * distance
                // Keep the wider side of the panel away from a junction beside the pin.
                val sideways = if (axis.x == 0f) 0f else 0.5f * em
                val cost = (center - origin).getDistance() + length * em * 0.5f + nearBorder + sideways
                if (cost >= bestCost) continue
                val box = panelBox(r, center, em)
                if (!clear(box) { scale -> panelBox(r, center, em * scale) }) continue
                val line = Box((pin + center) / 2f, distance / 2f + radius, radius, axis.x, axis.y)
                if (!clear(line) { scale ->
                        Box((pin + center) / 2f, distance / 2f + radius * scale, radius * scale, axis.x, axis.y)
                    }) continue
                bestCost = cost
                best = Callout(center, pin, box, line)
            }
        }
    }
    // Try the main bearings first. An unusually crowded coast can need the fine grid.
    for (step in 0..24) for (i in directions.indices step 4) tryPin(step, directions[i])
    if (best == null) for (step in 0..24) for (dir in directions) tryPin(step, dir)
    return best
}

/** The panel distinguishes an offset label from a name printed on the land below it. */
internal fun DrawScope.drawBattleCallout(p: LabelPlacement, anchor: Offset, fit: Float, scale: Float, alpha: Float) {
    val pin = anchor * fit
    val em = p.size * scale * fit
    val center = p.center * fit
    val box = panelBox(requireNotNull(p.request), center, em)
    val at = box.c - Offset(box.hw, box.hh)
    val size = Size(2f * box.hw, 2f * box.hh)
    val radius = CornerRadius(em * 0.23f)
    drawLine(MapPaper, pin, center, em * 0.18f, alpha = alpha)
    drawLine(MapInk, pin, center, em * 0.08f, alpha = alpha)
    drawCircle(MapPaper, em * 0.20f, pin, alpha = alpha)
    drawCircle(MapInk, em * 0.14f, pin, alpha = alpha)
    drawRoundRect(MapPaper, at, size, radius, alpha = alpha)
    drawRoundRect(MapInk, at, size, radius, alpha = alpha * 0.84f, style = Stroke(em * 0.06f))
}
