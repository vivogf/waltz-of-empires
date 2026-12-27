package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.ray.greatpowers.shared.map.ProvinceLabelLayout.Box
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** A result stroke in map pixels, including its outline. */
internal class ResultNameLine(
    private val points: List<Offset>,
    private val radius: Float,
    private val disc: Boolean = false,
    val zoom: Float = ProvinceLabelLayout.FADE_FROM,
    private val endRadius: Float = radius,
) {
    private val bounds = Rect(
        points.minOf { it.x }, points.minOf { it.y },
        points.maxOf { it.x }, points.maxOf { it.y },
    ).inflate(radius)

    fun touches(b: Box): Boolean {
        if (b.cx + b.ex < bounds.left || b.cx - b.ex > bounds.right ||
            b.cy + b.ey < bounds.top || b.cy - b.ey > bounds.bottom
        ) return false
        if (disc) {
            return if (points.size == 1) b.touchesDisc(points[0], radius)
            else b.touchesMovingDisc(points[0], points[1], radius, endRadius)
        }
        val ink = Rect(-b.hw - radius, -b.hh - radius, b.hw + radius, b.hh + radius)
        fun relative(at: Offset): Offset {
            val dx = at.x - b.cx
            val dy = at.y - b.cy
            return Offset(dx * b.ux + dy * b.uy, -dx * b.uy + dy * b.ux)
        }
        var a = relative(points.first())
        if (ink.contains(a)) return true
        for (i in 1 until points.size) {
            val end = relative(points[i])
            if (lengthInside(a, end, ink) > 0f) return true
            a = end
        }
        return false
    }
}

/** A result may annotate a province without attaching any drawing state to the base layout. */
internal class BoardNames(
    val placements: List<LabelPlacement>,
    val battlePins: Map<String, Offset> = emptyMap(),
)

/** Name positions for a resolved phase, fixed throughout the zoom range in which names are visible. */
internal fun resultNamePlacements(
    model: MapModel,
    placed: List<LabelPlacement>,
    pieces: List<LabelObstacle>,
    layer: ResultsLayer,
    fit: Float,
    density: Float,
    human: String,
    patterns: Map<String, String> = emptyMap(),
): BoardNames {
    val japan = model.mapId == "sengoku8"
    if (placed.isEmpty() || !fit.isFinite() || fit <= 0f || (!japan && layer.marks.isEmpty())) return BoardNames(placed)
    val full = ProvinceLabelLayout.FADE_FULL
    val middle = (ProvinceLabelLayout.FADE_FROM + full) / 2f
    val zooms = if (japan) planZooms(ProvinceLabelLayout.FADE_FROM, MapViewport.MAX_MANUAL_ZOOM) else listOf(middle, full)
    val width = RESULT_LINE_WIDTH.value * density
    val token = PieceSizes.TOKEN_DP * density
    val strokes = ArrayList<ResultNameLine>()
    val signs = ArrayList<ResultNameLine>()
    // Each step reads the same immutable board. Gather the results in zoom order.
    val plans = inParts(zooms) { group ->
        group.map { zoom -> plannedResults(model, layer, fit, zoom, token, width, human) }
    }
    for ((index, zoom) in zooms.withIndex()) {
        val plan = planZoom(zoom)
        val inkZoom = maxOf(ProvinceLabelLayout.FADE_FROM, plan)
        val shapes = plans[index]
        for (shape in shapes) {
            val lineWidth = resultLineWidth(width, layer.marks[shape.index].own)
            val radius = (lineWidth / 2f + width * EDGE_SHARE) / (fit * plan)
            for (path in shape.nameObstacles()) {
                if (path.isNotEmpty()) strokes += ResultNameLine(path.map { it / fit }, radius, zoom = inkZoom)
            }
            shape.join?.let { signs += ResultNameLine(listOf(it / fit), radius * 3f, zoom = inkZoom) }
            shape.cross?.let {
                if (japan) {
                    // Match drawCross, including the light and dark outlines. Crosses use
                    // the unweighted stroke even on the human player's bold orders.
                    val c = it / fit
                    val w = width * shape.crossSize / (fit * plan)
                    val arm = w * CROSS_ARM
                    val rim = w * (CROSS_STROKE + 1f + 2f * EDGE_SHARE) / 2f
                    for (d in listOf(Offset(arm, arm), Offset(arm, -arm))) {
                        signs += ResultNameLine(listOf(c - d, c + d), rim, zoom = inkZoom)
                    }
                    shape.holdCutRim?.let { start -> signs += ResultNameLine(listOf(start / fit, c), radius, zoom = inkZoom) }
                } else signs += ResultNameLine(listOf(it / fit), radius * 3f, zoom = inkZoom)
            }
            shape.convoyIcon?.let { at ->
                signs += ResultNameLine(listOf(at / fit), lineWidth * CONVOY_ICON_RADIUS * shape.convoyIconScale / (fit * plan), zoom = inkZoom)
            }
            shape.held?.let { at ->
                val ringRadius = tokenContentPx(token, plan) * HOLD_RING_RADIUS / fit
                val ringStroke = (lineWidth * 0.39f + width * EDGE_SHARE) / (fit * plan)
                val centre = at / fit
                val ring = (0..16).map { k ->
                    val angle = k * PI.toFloat() / 8f
                    centre + Offset(cos(angle), sin(angle)) * ringRadius
                }
                strokes += ResultNameLine(ring, ringStroke + if (japan) ringRadius * 0.02f else 0f, zoom = inkZoom)
            }
        }
        val radius = tokenContentPx(token, plan) * (PieceSizes.DISLODGED_RADIUS + PieceSizes.DISLODGED_STROKE) / fit
        for ((_, at) in plannedDestroyed(model, layer, fit, zoom, token, width, human)) {
            signs += ResultNameLine(listOf(at / fit), radius, zoom = inkZoom)
        }
    }
    if (japan) {
        val start = ProvinceLabelLayout.FADE_FROM
        val scale = fit * start
        val ranges = listOf(start, MapViewport.MAX_ZOOM, MapViewport.MAX_MANUAL_ZOOM).zipWithNext()
        for (ring in changeRings(model, layer, human)) {
            // On each side of the piece-size cap, sweep the two endpoint discs.
            fun unit(zoom: Float) = tokenContentPx(token, zoom) / fit
            fun center(zoom: Float) = if (ring.onBadge) scBadgeCentre(ring.at, unit(zoom)) else ring.at
            fun radius(zoom: Float): Float {
                val dot = unit(zoom) * PieceSizes.MARK_DP / PieceSizes.TOKEN_DP
                val w = width / (fit * zoom)
                val rim = if (ring.onBadge) changeRingRadius(scBadgeRadius(dot, ring.own), w) else unit(zoom) * CHANGE_RING
                return changeRingOuter(rim, w) + density / (fit * zoom)
            }
            for ((first, last) in ranges) {
                signs += ResultNameLine(listOf(center(first), center(last)), radius(first), disc = true,
                    zoom = first, endRadius = radius(last))
            }
        }
        val builds = layer.marks.filter { it.order.getOrNull(1) == "Build" && !it.failed }.map { it.order }
        signs += buildGhostNameObstacles(model, builds, layer.centres, human, fit, density)
        for ((anchor, hasPowerMark) in newlyBuiltAnchors(model, layer, patterns)) {
            val near = tokenContentPx(token, start) / fit
            val far = tokenContentPx(token, MapViewport.MAX_MANUAL_ZOOM) / fit
            signs += ResultNameLine(listOf(anchor + newlyBuiltOffset(near, hasPowerMark),
                anchor + newlyBuiltOffset(far, hasPowerMark)), newlyBuiltOuterRadius(near), disc = true,
                endRadius = newlyBuiltOuterRadius(far))
        }
        for (bridge in model.crossings) {
            signs += ResultNameLine(listOf(bridge.start.toOffset(), bridge.end.toOffset()), 5f * density / scale)
        }
        return japanBattleNames(model, placed, pieces, fit / density, strokes + signs)
    }
    return BoardNames(ProvinceLabelLayout.clearResultNames(placed, pieces, model, fit / density, strokes, signs))
}
