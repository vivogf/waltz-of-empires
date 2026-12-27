package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.anim.AnimSample
import io.github.ray.greatpowers.shared.anim.AnimWipe
import io.github.ray.greatpowers.shared.anim.TurnTimeline
import io.github.ray.greatpowers.shared.model.PhaseReportDto
import io.github.ray.greatpowers.shared.model.StateDto

/** Red of the bounce cross. It sits on the province the units failed to enter. */
private val BumpColor = Color(0xFFE23B2B)

/** Same translucency as the fill baked into the overlay. */
private const val FILL_ALPHA = 0.35f

/** Same pattern spacing and line width as the baked overlay (MapView). */
private val PATTERN_STEP_DP = 9.dp
private val PATTERN_STROKE_DP = 1.3.dp

/**
 * The timeline of [reports] from the board [state], or null when nothing plays.
 * Positions are map pixels. A dislodged token is stored at its province anchor; [TurnPieces]
 * shifts it beside the attacker with the live zoom (the same offset as [dislodgedCenter]), so
 * the cached boards stay zoom-independent.
 * [frozenMs] is a test freeze: once it passes the last step, [onFinished] is called. The
 * running clock lives in the state holder, which ends the animation itself.
 */
@Composable
internal fun rememberTurnTimeline(
    model: MapModel,
    state: StateDto,
    viewport: MapViewport,
    reports: List<PhaseReportDto>?,
    frozenMs: Int?,
    onFinished: () -> Unit,
): TurnTimeline? {
    if (reports == null) return null
    val fit = viewport.fitScale
    if (fit <= 0f) return null
    val tokenPx = with(LocalDensity.current) { TOKEN_SIZE.toPx() }
    // The timeline caches its boards, so its positions must not depend on the zoom: a dislodged
    // token is stored at its province anchor, and TurnPieces applies the screen-sized shift with
    // the live zoom while drawing. The timeline's identity does not change with the zoom (no
    // recomposition during a pinch), and the pink disc keeps its screen offset mid-pinch.
    val timeline = remember(reports, state.units, state.dislodged, model, fit, tokenPx) {
        TurnTimeline(reports, state.units, state.dislodged, model::unitAnchor, model::unitAnchor)
    }
    val onDone by rememberUpdatedState(onFinished)
    LaunchedEffect(timeline, frozenMs) {
        if (frozenMs != null && timeline.sample(frozenMs).done) onDone()
    }
    return timeline
}

/**
 * Tokens, bounce crosses, supply-centre wipes and the centres' dots and badges (owned by
 * [owners] before the turn; the own ring for [human]) drawn in the map content box (the same
 * coordinates as the baked overlay). They replace the baked pieces while [timeline] plays.
 * [timeMs] is read only while drawing, so a clock tick redraws this layer without
 * recomposing the screen.
 */
@Composable
internal fun TurnPieces(
    model: MapModel,
    timeline: TurnTimeline?,
    timeMs: () -> Int,
    viewport: MapViewport,
    modifier: Modifier = Modifier,
    patterns: Map<String, String> = emptyMap(),
    owners: Map<String, String> = emptyMap(),
    human: String = "",
) {
    if (timeline == null) return
    val patternStep = with(LocalDensity.current) { PATTERN_STEP_DP.toPx() }
    val patternStroke = with(LocalDensity.current) { PATTERN_STROKE_DP.toPx() }
    val tokenPx = with(LocalDensity.current) { TOKEN_SIZE.toPx() }
    val markerPx = with(LocalDensity.current) { SC_RADIUS.toPx() }
    val scAnchors = remember(model) { model.scAnchors() }
    val settledWipes = remember { SettledWipes() }
    val restack = remember { RestackScratch() }
    // Isolate clock invalidations: the terrain, baked overlay and order arrows are static.
    // Without a layer, each animation frame re-records their shared parent display list.
    Canvas(modifier.graphicsLayer()) {
        val sample = timeline.sample(timeMs())
        val fit = viewport.fitScale
        if (fit <= 0f) return@Canvas
        // The live zoom, read while drawing: the turn layer keeps its screen size mid-pinch.
        val zoom = viewport.zoom.coerceAtLeast(0.01f)
        val size = tokenContentPx(tokenPx, zoom)
        val markerRadius = tokenContentPx(markerPx, zoom)
        // The dislodged shift in map pixels, from the live zoom: the timeline stores a dislodged
        // token at its province anchor (zoom-independent), so the pink disc keeps its screen offset
        // beside the attacker mid-pinch and does not snap on finger-up.
        val dislodgedShift = size * PieceSizes.DISLODGED_SHIFT / fit
        scale(fit, fit, pivot = Offset.Zero) {
            val screenToMap = 1f / (fit * zoom)
            drawWipes(model, sample.wipes, settledWipes, patterns, patternStep * screenToMap, patternStroke * screenToMap)
        }
        // The centres as the board shows them, with each badge carried by its moving token.
        val standing = sample.tokens.mapNotNull { t -> t.at.takeIf { !t.dislodged && t.alpha > MIN_PIECE_ALPHA } }
        val centres = layerCentres(animCentrePieces(scAnchors, sample, owners, human), standing, markerRadius / fit, size / fit)
        centres.under.forEach { withAlpha(it.alpha) { drawScMark(it.at * fit, markerRadius, model.centreColour(it.owner), it.own) } }
        // The timeline stores a dislodged token at its province anchor and a shift fraction
        // (1 parked, 0→1 sliding out, 1→0 retreating); apply that fraction of the live-zoom
        // offset so the disc keeps its screen place mid-pinch and glides instead of teleporting.
        val drawnAt = sample.tokens.map { t -> (t.at + model.dislodgedDirection(t.province) * (dislodgedShift * t.shift)) * fit }
        fun drawToken(i: Int) {
            val t = sample.tokens[i]
            val colour = model.powerColors[t.nation] ?: Color.Gray
            withAlpha(t.alpha) {
                if (t.dislodged) drawDislodgedToken(t.type, drawnAt[i], size, colour, patterns[t.nation])
                else drawUnitToken(t.type, drawnAt[i], size, colour, patterns[t.nation])
            }
        }
        fun drawBadge(c: CentrePiece) = withAlpha(c.alpha) { drawScBadge(scBadgeCentre(c.at * fit, size), markerRadius, model.centreColour(c.owner), c.own) }
        sample.tokens.indices.forEach { drawToken(it) }
        centres.badges.forEach { drawBadge(it) }
        // A badge stays under the token of any other unit: such tokens come again, with their badges.
        // The tokens move, so the pairs are found per frame.
        // The badge's token: the last one that holds its centre, as in animCentrePieces.
        // Buffers kept between frames (RestackScratch): the restack allocates nothing per frame.
        val n = sample.tokens.size
        restack.ensure(n)
        val badgeOf = restack.badgeOf
        val radius = restack.radius
        for (c in centres.badges) {
            val holder = sample.tokens.indexOfLast { t ->
                !t.dislodged && !t.sliding && t.alpha > MIN_PIECE_ALPHA && baseIs(t.province, c.province)
            }
            if (holder >= 0) {
                badgeOf[holder] = c
                radius[holder] = scBadgeRadius(markerRadius, c.own)
            }
        }
        restackOrderInto(drawnAt, radius, size, restack)
        for (k in 0 until restack.count) {
            val i = restack.order[k]
            drawToken(i)
            badgeOf[i]?.let { drawBadge(it) }
        }
        centres.over.forEach { withAlpha(it.alpha) { drawScMark(it.at * fit, markerRadius, model.centreColour(it.owner), it.own) } }
        sample.bumps.forEach { b -> drawBump(model, b.province, b.alpha, fit, size) }
    }
}

/** Merged fill paths of the finished ownership wipes, one path per nation. */
private class SettledWipes {
    var key: List<Pair<String, String>> = emptyList()
    var merged: Map<String, Path> = emptyMap()
}

/**
 * Finished wipes are the same province fills on every frame of the animation, so they are
 * merged into one path per nation and rebuilt only when the settled set changes. Provinces
 * never overlap, so one merged translucent fill paints the same pixels as one fill per wipe.
 * A running wipe still animates with its own clipped fill.
 */
private fun DrawScope.drawWipes(model: MapModel, wipes: List<AnimWipe>, cache: SettledWipes, patterns: Map<String, String>, step: Float, stroke: Float) {
    val settled = wipes.filter { it.progress >= 0.999f }
    val live = wipes.filter { it.progress < 0.999f }
    val key = settled.map { it.province to it.toNation }
    if (key != cache.key) {
        val perNation = HashMap<String, Path>()
        for (w in settled) {
            val src = model.ownerFillPath(w.province) ?: continue
            perNation.getOrPut(w.toNation) { Path() }.addPath(src)
        }
        cache.key = key
        cache.merged = perNation
    }
    for ((nation, path) in cache.merged) {
        val colour = model.powerColors[nation] ?: continue
        drawPath(path, colour.copy(alpha = FILL_ALPHA))
        patterns[nation]?.let { p -> clipPath(path) { drawTerritoryPattern(p, path.getBounds(), step, stroke) } }
    }
    for (w in live) drawWipe(model, w.province, w.toNation, w.progress, patterns[w.toNation], step, stroke)
}

/** A left-to-right wipe of [nation]'s fill across [province]. [progress] 0 draws nothing. */
private fun DrawScope.drawWipe(model: MapModel, province: String, nation: String, progress: Float, pattern: String?, step: Float, stroke: Float) {
    if (progress <= 0.001f) return
    val path = model.ownerFillPath(province) ?: return
    val colour = model.powerColors[nation] ?: return
    val paint = colour.copy(alpha = FILL_ALPHA)
    val b = path.getBounds()
    val edge = if (progress >= 0.999f) b.right else b.left + b.width * progress
    clipRect(b.left, b.top, edge, b.bottom) {
        drawPath(path, paint)
        if (pattern != null) clipPath(path) { drawTerritoryPattern(pattern, b, step, stroke) }
    }
}

private fun DrawScope.drawBump(model: MapModel, province: String, alpha: Float, fit: Float, size: Float) {
    if (alpha <= 0.02f) return
    val at = model.unitAnchor(province) ?: return
    val c = at * fit
    val arm = size * 0.55f
    val sw = size * 0.14f
    withAlpha(alpha) {
        drawLine(BumpColor, Offset(c.x - arm, c.y - arm), Offset(c.x + arm, c.y + arm), sw, StrokeCap.Round)
        drawLine(BumpColor, Offset(c.x + arm, c.y - arm), Offset(c.x - arm, c.y + arm), sw, StrokeCap.Round)
    }
}

private fun DrawScope.withAlpha(alpha: Float, block: DrawScope.() -> Unit) {
    if (alpha <= 0.02f) return
    if (alpha >= 0.99f) {
        block()
        return
    }
    val paint = Paint().apply { this.alpha = alpha }
    drawContext.canvas.saveLayer(Rect(Offset.Zero, drawContext.size), paint)
    try {
        block()
    } finally {
        drawContext.canvas.restore()
    }
}

/** Whether [province] (a province or a coast node) lies in province [base], without a substring. */
private fun baseIs(province: String, base: String): Boolean =
    province.startsWith(base) && (province.length == base.length || province[base.length] == '/')
