package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.model.DislodgedDto
import io.github.ray.greatpowers.shared.model.ScChangeDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.ui.ResultMark
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.pow

/** The fill of a disbanded or destroyed unit's token. */
val DestroyedGrey = Color(0xFF8C8478)

/**
 * What the map shows while the turn results are open: the board the shown phase left
 * ([units], the dislodged units waiting to retreat, [retreating], and the centre owners before
 * the phase, [centres]) in place of the game's, and on it the [marks] of the shown orders (their
 * lines start at the provinces the units left), the units [destroyed] in the phase (grey, struck
 * through) and a ring in the new owner's colour on each centre of [centreChanges]. The map draws
 * the [retreating] units on a magenta disc. Their orders start there. [startBeside] identifies
 * retreats. After a successful retreat, connect the two visible tokens when the arrow fits.
 * [builtProvinces] are the exact nodes (including coasts) of units built in this phase.
 * The ring of a centre with a unit on it is drawn by the map, over the pieces but cut out of
 * that unit's token ([changeRings]).
 */
@Immutable
data class ResultsLayer(
    val units: List<UnitDto>,
    val retreating: List<DislodgedDto>,
    val centres: Map<String, String>,
    val marks: List<ResultMark>,
    val centreChanges: List<ScChangeDto>,
    val startBeside: Set<String> = emptySet(),
    val destroyed: List<UnitDto> = emptyList(),
    val builtProvinces: Set<String> = emptySet(),
) {
    val retreatFrom: Set<String> get() = retreating.mapTo(HashSet()) { it.province } + startBeside
}

/** Reserve pink for retreat. The order records the issuing power even when another unit has arrived. */
internal fun resultLineColour(model: MapModel, mark: ResultMark, kind: ResultKind): Color =
    if (kind == ResultKind.Retreat) ResultColors.Retreat else model.powerColors[mark.nation] ?: kind.colour

/** The width of a result line on screen, before the player's own lines widen it. */
internal val RESULT_LINE_WIDTH = 2.5.dp
private val MARK_WIDTH = RESULT_LINE_WIDTH

/** The thin dark edge under every result line, on each side. */
private val MARK_EDGE = 0.75.dp

/** The player's own lines are this much wider, so they stand out among the bots'. */
private const val OWN_WIDTH = 1.4f

/** One dash and the gap after it of a support line, in line widths, as both draw and planner see them. */
internal const val SUPPORT_DASH_SHARE = 2.4f
internal const val SUPPORT_GAP_SHARE = 1.8f

/** The width a result line draws with: [w], widened [OWN_WIDTH] times for the player's own orders. */
internal fun resultLineWidth(w: Float, own: Boolean): Float = if (own) w * OWN_WIDTH else w

/** The length of one dash and one gap of a support line drawn [w] wide. */
internal fun supportDashSpan(w: Float): Float = w * (SUPPORT_DASH_SHARE + SUPPORT_GAP_SHARE)

/** The dash effect of a support or support-to-hold line drawn [w] wide. */
internal fun supportDashEffect(w: Float): PathEffect =
    PathEffect.dashPathEffect(floatArrayOf(w * SUPPORT_DASH_SHARE, w * SUPPORT_GAP_SHARE))

/** Alpha of a failed order's line and head (its cross stays opaque): it reads as "did not happen". */
private const val FAILED_ALPHA = 0.6f

/** Alpha of a convoy that carried no army. */
private const val UNUSED_ALPHA = 0.5f

/** Share of their alpha the lines keep that a selected order does not involve ([ResultFocus]). */
internal const val DIMMED_ALPHA = 0.22f

/** The results are planned at zoom steps, this many per doubling, so a pinch re-plans only now and then. */
private const val PLAN_STEPS = 12

/** How many planned zoom steps stay cached, so a pinch back and forth does not plan again. */
private const val PLANS_KEPT = 6

/**
 * The zoom the results are planned at for a view at [zoom]: the step at or below it. Pieces are
 * a little larger at a lower zoom (in content pixels), so the gaps planned there stay clear.
 */
internal fun planZoom(zoom: Float): Float = stepZoom(planStep(zoom))

/**
 * The result lines as [ResultMarks] draws them at [zoom] ([planResults] at that zoom's step), for
 * a tap to hit-test: content pixels, [tokenPx] and [widthPx] the token and line widths on screen.
 */
internal fun plannedResults(model: MapModel, layer: ResultsLayer, fit: Float, zoom: Float, tokenPx: Float, widthPx: Float, human: String): List<ResultShape> {
    val zq = stepZoom(planStep(zoom))
    return planResults(model, layer, fit, tokenContentPx(tokenPx, zq), widthPx / zq, human)
}

/** The destroyed units' places as [ResultMarks] draws them at [zoom] ([destroyedPlaces] at that zoom's step). */
internal fun plannedDestroyed(model: MapModel, layer: ResultsLayer, fit: Float, zoom: Float, tokenPx: Float, widthPx: Float, human: String): List<Pair<UnitDto, Offset>> {
    val zq = stepZoom(planStep(zoom))
    return destroyedPlaces(model, layer, fit, tokenContentPx(tokenPx, zq), widthPx / zq, human)
}

/** One representative strictly inside each rendering step, so rounding cannot pick its predecessor. */
internal fun planZooms(first: Float, last: Float): List<Float> =
    (planStep(first)..planStep(last)).map { (stepZoom(it) + stepZoom(it + 1)) / 2f }

private fun planStep(zoom: Float): Int = floor(log2(zoom) * PLAN_STEPS).toInt()

private fun stepZoom(step: Int): Float = 2f.pow(step.toFloat() / PLAN_STEPS)

/**
 * Retreats are pink. Other orders use the issuing power's colour. Moves have an arrowhead, sea crossings long dashes and retreats an extra chevron.
 * Dashed supports end at a dot on a move or a ring around a held unit. A dotted convoy
 * bears an anchor. A failed order has a cross and an open end. A hold draws nothing; a build is the unit silhouette in the power's colour, carrying its centre's
 * badge as a token on the board does; a disbanded or destroyed unit is a grey token with a
 * diagonal stroke. An empty centre that changed owner gets a ring in the new owner's colour
 * around its dot; the ring around a badge is drawn by the map ([drawBadgeRings]). With a pick
 * ([focus]) the signs of the provinces its linked orders do not name (rings, destroyed units,
 * build silhouettes) fade to [DIMMED_ALPHA] as the other lines do ([linkedProvinces]). The lines
 * are planned and built once per zoom step ([planZoom]), not on every frame of a pinch. [human]
 * and [patterns] draw the centre badges and the tokens as the board does (the own ring, the
 * colour-blind marks).
 */
@Composable
internal fun ResultMarks(
    model: MapModel,
    layer: ResultsLayer,
    viewport: MapViewport,
    modifier: Modifier,
    human: String = "",
    patterns: Map<String, String> = emptyMap(),
    focus: ResultFocus? = null,
    borderTiles: BorderTileState? = null,
) {
    if (layer.marks.isEmpty() && layer.destroyed.isEmpty() && layer.centreChanges.isEmpty() && layer.builtProvinces.isEmpty()) return
    val builtAnchors = remember(model, layer.builtProvinces, layer.units, patterns) {
        newlyBuiltAnchors(model, layer, patterns)
    }
    val rings = remember(model, layer, human) { changeRings(model, layer, human) }
    val named = remember(layer, focus) { focus?.let { linkedProvinces(layer.marks, it.linked) } }
    val fade = remember { Paint().apply { alpha = DIMMED_ALPHA } }
    val dimBuilds = remember(model, layer, named) {
        if (named == null) emptySet()
        else layer.marks.filter { it.order.getOrNull(1) == "Build" && it.order[0].substringBefore('/') !in named }.mapNotNullTo(HashSet()) { model.unitAnchor(it.order[0]) }
    }
    val plans = remember(model, layer, human) { PlanCache() }
    val casings = remember { CasingCache() }
    val density = LocalDensity.current
    val fit0 = viewport.fitScale
    // The builds with their centres' badges, and the tokens those badges reach drawn again over
    // them, as in order entry (buildRestack). The built units stand on the shown board already.
    // A build that failed added no unit: no silhouette and no badge (its centre keeps its dot).
    val built = remember(layer) { layer.marks.filter { it.order.getOrNull(1) == "Build" && !it.failed } }
    val builds = remember(model, layer, human, fit0, viewport.minZoom, density) {
        val orders = built.map { it.order }
        val provinces = orders.mapTo(HashSet()) { it[0].substringBefore('/') }
        val others = layer.units.filter { it.province.substringBefore('/') !in provinces }
        buildRestack(model, orders, others, layer.centres, human, viewport.minZoom, fit0, with(density) { TOKEN_SIZE.toPx() }, with(density) { SC_RADIUS.toPx() })
    }
    // Each silhouette's colour, and its power's mark for a colour-blind player, as on the board.
    val buildLooks = remember(model, built, patterns) {
        built.mapNotNull { m -> model.unitAnchor(m.order[0])?.let { it to (markColour(model, m.nation) to patterns[m.nation]) } }.toMap()
    }
    Canvas(modifier) {
        val fit = viewport.fitScale
        val zoom = viewport.zoom.coerceAtLeast(0.01f)
        val px = 1f / zoom
        val tokenPx = TOKEN_SIZE.toPx()
        val token = tokenContentPx(tokenPx, zoom)
        val w = MARK_WIDTH.toPx() * px
        val edge = MARK_EDGE.toPx() * px
        val dot = tokenContentPx(SC_RADIUS.toPx(), zoom)
        for (i in rings.indices) {
            val r = rings[i]
            if (!r.onBadge) faded(named != null && r.province !in named, fade, r.at * fit, token) { markRing(r.at * fit, token * CHANGE_RING, r.colour, w, edge) }
        }
        val borderSet = borderTiles?.shown
        val ready = borderSet?.cache?.tiles?.toMap()
        val shares = BorderTiles.shares(viewport)
        val densityPx = density.density
        val drawing = plans.get(fit, planStep(zoom), tokenPx, MARK_WIDTH.toPx(), MARK_EDGE.toPx()) { step ->
            val zq = stepZoom(step)
            ResultDrawing(model, layer, fit, tokenContentPx(tokenPx, zq), MARK_WIDTH.toPx() / zq, MARK_EDGE.toPx() / zq, human)
        }
        drawing.destroyed.forEach { (u, at) ->
            faded(named != null && u.province.substringBefore('/') !in named, fade, at, token) { drawDestroyed(u.type, at, token, markColour(model, u.nation), w, edge) }
        }
        val casingPaths = if (borderSet != null && ready != null) {
            val levels = shares.fold(0) { acc, share -> acc or (1 shl share.index) }
            casings.get(drawing, borderSet, ready, levels, densityPx) {
                drawing.casings(borderSet, ready, shares, densityPx)
            }
        } else null
        drawing.draw(this, focus?.linked, casingPaths, fade, viewport)
        fun drawPiece(p: BuildRestackPiece) {
            if (p.nation == null) {
                val look = buildLooks[p.at]
                drawUnitToken(p.type, p.at * fit, token, look?.first ?: MarkFallbackInk, look?.second, halo = MapPaper)
            }
            else drawUnitToken(p.type, p.at * fit, token, model.powerColors[p.nation] ?: Color.Gray, patterns[p.nation])
            if (p.sc) drawScBadge(scBadgeCentre(p.at * fit, token), dot, model.centreColour(p.owner), p.own)
        }
        // A build's silhouette fades unless the pick names its centre; the board's tokens drawn again stay.
        fun drawBuild(p: BuildRestackPiece) = faded(p.nation == null && p.at in dimBuilds, fade, p.at * fit, token * 1.5f) { drawPiece(p) }
        builds.builds.forEach { drawBuild(it) }
        builds.again.forEach { drawBuild(it) }
        drawTouchedDots(model, builds, fit, token, dot)
        // Draw once after the pieces and dots, including tokens drawn again by the build restack.
        builtAnchors.forEach { (anchor, hasPowerMark) ->
            drawNewlyBuiltBadge(anchor * fit, token, hasPowerMark)
        }
    }
}

private val NewlyBuiltColor = Color(0xFF4ADE80)
private val NewlyBuiltHalo = Color(0xFF121A27)

internal fun newlyBuiltAnchors(model: MapModel, layer: ResultsLayer, patterns: Map<String, String>): List<Pair<Offset, Boolean>> {
    val unitsByProvince = layer.units.associateBy { it.province }
    return layer.builtProvinces.mapNotNull { province ->
        model.unitAnchor(province)?.let { anchor ->
            anchor to (unitsByProvince[province]?.let { patterns[it.nation] } != null)
        }
    }
}

internal fun newlyBuiltOffset(token: Float, hasPowerMark: Boolean): Offset =
    Offset(if (hasPowerMark) -0.485f * token else 0.485f * token, -0.485f * token)

internal fun newlyBuiltOuterRadius(token: Float): Float = token * 0.265f + token * 0.045f

/** Draws a green plus badge in the top corner clear of the power mark. */
internal fun DrawScope.drawNewlyBuiltBadge(center: Offset, tokenSize: Float, hasPowerMark: Boolean = false) {
    val badgeCenter = center + newlyBuiltOffset(tokenSize, hasPowerMark)
    val badgeRadius = tokenSize * 0.265f
    drawCircle(NewlyBuiltHalo, newlyBuiltOuterRadius(tokenSize), badgeCenter)
    drawCircle(NewlyBuiltColor, badgeRadius, badgeCenter)
    val arm = badgeRadius * 0.56f
    val plusStroke = badgeRadius * 0.354f
    drawLine(NewlyBuiltHalo, badgeCenter - Offset(arm, 0f), badgeCenter + Offset(arm, 0f), plusStroke, StrokeCap.Round)
    drawLine(NewlyBuiltHalo, badgeCenter - Offset(0f, arm), badgeCenter + Offset(0f, arm), plusStroke, StrokeCap.Round)
}

/** Radius of the ring of a centre that changed owner around its dot, in token widths. */
internal const val CHANGE_RING = 0.42f

/** Room between a badge's paper edge and the dark edge of its change ring, in line widths. */
private const val RING_GAP = 0.3f

/** The dark edge of a result line on each side, in line widths. */
internal val EDGE_SHARE = MARK_EDGE / MARK_WIDTH

/**
 * A centre that changed owner in the shown phase, ringed in its new owner's [colour]. With a unit
 * on it on the shown board ([onBadge]) the ring hugs that unit's badge: [at] is the unit's anchor,
 * [own] gives the badge its own ring ([scBadgeRadius]) and [fleet] the token's outline. Else the
 * ring goes around the centre's dot at [at]. Map pixels.
 */
@Immutable
internal class ChangeRing(val province: String, val at: Offset, val onBadge: Boolean, val own: Boolean, val colour: Color, val fleet: Boolean = false)

/**
 * The rings of [layer]'s centre changes ([ChangeRing]). The board shown with the results decides
 * where each sign is: the badge of the unit that stands on the centre after the phase, else the
 * dot. A centre the [human] owned before the phase has the wider own badge.
 */
internal fun changeRings(model: MapModel, layer: ResultsLayer, human: String): List<ChangeRing> {
    val sc = model.scAnchors()
    val held = layer.units.associateBy { it.province.substringBefore('/') }
    return layer.centreChanges.mapNotNull { c ->
        val colour = if (c.to.isEmpty()) MarkFallbackInk else markColour(model, c.to)
        val unit = held[c.province]
        val unitAt = unit?.let { model.unitAnchor(it.province) }
        if (unitAt != null) ChangeRing(c.province, unitAt, true, human.isNotEmpty() && layer.centres[c.province] == human, colour, unit.type == "Fleet")
        else sc[c.province]?.let { ChangeRing(c.province, it, false, false, colour) }
    }
}

/** The radius, to the middle of its line [w] wide, of the change ring around a badge of radius [badge]: a gap off the badge. */
internal fun changeRingRadius(badge: Float, w: Float): Float = badge + w * (RING_GAP + EDGE_SHARE + 0.5f)

/** The outer radius, its dark edge included, of a change ring of radius [r] drawn [w] wide. */
internal fun changeRingOuter(r: Float, w: Float): Float = r + w * (0.5f + EDGE_SHARE)

/**
 * The rings of [rings] around badges, for the map to draw over its tokens and badges: each ring
 * is cut out of its own token's outline ([drawOutsideToken]), so it shows around the badge's
 * outer side, over a crowd of neighbours too, and never crosses its token's symbol. A paper
 * casing ([RING_CASING]) past its outer dark edge keeps it apart from a neighbour token of its
 * own colour. [token] and [dot] are the token width and dot radius in content pixels at [zoom].
 */
internal fun DrawScope.drawBadgeRings(rings: List<ChangeRing>, fit: Float, token: Float, dot: Float, zoom: Float, named: Set<String>? = null, fade: Paint? = null) {
    val w = MARK_WIDTH.toPx() / zoom
    val edge = MARK_EDGE.toPx() / zoom
    val casing = RING_CASING.toPx() / zoom
    for (i in rings.indices) {
        val r = rings[i]
        if (!r.onBadge) continue
        val at = r.at * fit
        faded(named != null && fade != null && r.province !in named, fade, at, token * 1.5f) {
            drawOutsideToken(r.fleet, at, token) {
                val c = scBadgeCentre(at, token)
                val radius = changeRingRadius(scBadgeRadius(dot, r.own), w)
                drawCircle(MapPaper, radius + w / 2f + edge + casing / 2f, c, style = Stroke(casing))
                markRing(c, radius, r.colour, w, edge)
            }
        }
    }
}

/** The paper casing past a badge ring's outer dark edge. */
private val RING_CASING = 1.dp

/**
 * Draws [block] through [paint] (its alpha: [DIMMED_ALPHA]) when [dim], as one picture, so its
 * overlapping strokes do not add up; [reach] around [at] bounds the layer. Else draws it as is.
 */
internal inline fun DrawScope.faded(dim: Boolean, paint: Paint?, at: Offset, reach: Float, block: DrawScope.() -> Unit) {
    if (!dim || paint == null) return block()
    drawContext.canvas.saveLayer(Rect(at, reach), paint)
    block()
    drawContext.canvas.restore()
}

/** The drawings of the last few zoom steps, kept while the screen size and line widths stay the same. */
private class PlanCache {
    private val key = FloatArray(4) { Float.NaN }
    private var keyed = false
    private val drawings = LinkedHashMap<Int, ResultDrawing>()

    fun get(
        fit: Float, step: Int, tokenPx: Float, widthPx: Float, edgePx: Float,
        build: (Int) -> ResultDrawing,
    ): ResultDrawing {
        if (!keyed || key[0] != fit || key[1] != tokenPx || key[2] != widthPx || key[3] != edgePx) {
            drawings.clear()
            key[0] = fit; key[1] = tokenPx; key[2] = widthPx; key[3] = edgePx
            keyed = true
        }
        drawings[step]?.let { return it }
        if (drawings.size >= PLANS_KEPT) drawings.remove(drawings.keys.first())
        return build(step).also { drawings[step] = it }
    }
}

/** The casing paths of one drawing, cached for its shown border set, tile snapshot and live level mask. */
private class CasingCache {
    private var drawing: ResultDrawing? = null
    private var borders: BorderTileSet? = null
    private var ready: Map<TileKey, ImageBitmap>? = null
    private var levels = 0
    private var density = Float.NaN
    private var paths: List<Path?>? = null

    fun get(
        drawing: ResultDrawing,
        borders: BorderTileSet,
        ready: Map<TileKey, ImageBitmap>,
        levels: Int,
        density: Float,
        build: () -> List<Path?>,
    ): List<Path?> {
        val old = this.ready
        if (paths != null && drawing === this.drawing && borders === this.borders &&
            levels == this.levels && density == this.density &&
            (ready === old || (old != null && ready == old))
        ) return paths!!
        return build().also {
            this.drawing = drawing
            this.borders = borders
            this.ready = ready
            this.levels = levels
            this.density = density
            this.paths = it
        }
    }
}

/**
 * The turn results planned for one zoom step, with everything a frame draws built once: the
 * [shapes] (for a later touch selection), the [destroyed] units' places, and for each line its
 * path, head and strokes, at line width [w] and edge [edge] (content px of that step).
 */
private class ResultDrawing(
    model: MapModel, layer: ResultsLayer, fit: Float, token: Float, w: Float, edge: Float, human: String,
) {
    val shapes: List<ResultShape> = planResults(model, layer, fit, token, w, human)
    val destroyed: List<Pair<UnitDto, Offset>> = destroyedPlaces(model, layer, fit, token, w, human)

    private class Line(
        val index: Int,
        val path: Path,
        val colour: Color,
        val under: Color,
        val underStroke: Stroke,
        val stroke: Stroke,
        val head: Path?,
        val headOpen: Boolean,
        val join: Offset?,
        val held: Offset?,
        val heldBadgeRadius: Float,
        val anchor: Offset?,
        val anchorScale: Float,
        val holdCutLink: Pair<Offset, Offset>?,
        val retreat: ResultHead?,
        val span: Float,
        val w: Float,
        /** A failed support or convoy: its join is hollow and drawn over the move's line, as a failed move's head is open. */
        val joinOpen: Boolean,
        /** A failed move's open head for the MapPaper casing, its head radius (content px) and casing width. */
        val casingHead: ResultHead?,
        val casingHeadRadius: Float,
        val casingWidth: Float,
    )

    // Supports and convoys under the moves they join, the moves' crosses on top of all lines.
    private val lines: List<Line> = shapes.sortedBy { if (it.kind == ResultKind.Move || it.kind == ResultKind.Retreat) 1 else 0 }.map { s ->
        val mark = layer.marks[s.index]
        val colour = resultLineColour(model, mark, s.kind)
        val lw = resultLineWidth(w, mark.own)
        val alpha = when {
            s.unused -> UNUSED_ALPHA
            s.failed -> FAILED_ALPHA
            else -> 1f
        }
        val effect = when (s.kind) {
            ResultKind.SupportHold, ResultKind.SupportMove -> supportDashEffect(lw)
            ResultKind.Convoy -> PathEffect.dashPathEffect(floatArrayOf(lw * 0.1f, lw * 1.9f))
            ResultKind.Move -> if (mark.sailed || mark.order.getOrNull(1) == "MoveViaConvoy" ||
                mark.result == "convoyFailed"
            ) convoyMoveEffect(lw) else null
            else -> null
        }
        val h = s.head
        // A filled head covers the line's end: stop the line at the head's middle so its round cap hides.
        val pts = if (h != null && !h.open) {
            val middle = h.length * 0.6f
            // A very short retreat has a head smaller than the shaft's round cap.
            trimEnd(s.points, if (s.kind == ResultKind.Retreat) retreatShaftCut(h.length, lw / 2f + edge) else middle)
        } else s.points
        val path = Path().apply {
            moveTo(pts[0].x, pts[0].y)
            for (k in 1 until pts.size) lineTo(pts[k].x, pts[k].y)
        }
        val head = h?.let {
            val back = it.tip - it.direction * it.length
            val n = Offset(-it.direction.y, it.direction.x) * (it.length * 0.6f)
            Path().apply {
                moveTo(back.x + n.x, back.y + n.y)
                lineTo(it.tip.x, it.tip.y)
                lineTo(back.x - n.x, back.y - n.y)
                if (!it.open) close()
            }
        }
        val casingHead = if (h != null && h.open && (s.kind == ResultKind.Move || s.kind == ResultKind.Retreat) && s.failed && !s.unused) h else null
        val casingWidth = w + 2f * edge + 2f * (w * CASING_LINE_SHARE)
        val under = model.markUnderlay(colour)
        Line(
            s.index, path, colour.copy(alpha = alpha), under.copy(alpha = under.alpha * alpha),
            Stroke(lw + 2f * edge, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = effect),
            Stroke(lw, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = effect),
            head, h?.open == true, s.join, s.held, s.heldBadgeRadius, s.convoyIcon, s.convoyIconScale,
            s.holdCutRim?.let { it to checkNotNull(s.cross) }, h?.takeIf { s.kind == ResultKind.Retreat },
            if (s.kind == ResultKind.Retreat) (s.points.last() - s.points.first()).getDistance() else 0f,
            lw, s.failed && !s.unused,
            casingHead, w / 2f + edge, casingWidth,
        )
    }
    private val headUnder = Stroke(w + 2f * edge, cap = StrokeCap.Round, join = StrokeJoin.Round)
    private val headLine = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round)
    private val headEdge = Stroke(edge * 2f, join = StrokeJoin.Round)
    private val edge = edge
    private val token = token
    private val holdCutWidth = w * 0.35f
    private val casingStroke = Stroke(w + 2f * edge + 2f * (w * CASING_LINE_SHARE), cap = StrokeCap.Round, join = StrokeJoin.Round)
    private val crossShapes = shapes.filter { it.cross != null }
    private val crossOrders: IntArray = crossShapes.map { it.index }.toIntArray()
    private val crosses: List<Offset> = crossShapes.map { it.cross!! }
    private val crossSizes: FloatArray = crossShapes.map { it.crossSize }.toFloatArray()

    /** The red cross of a failed order at full size: an ink rim, a light outline, the red. */
    private val crossReach = w * CROSS_ARM
    private val crossWidths = floatArrayOf(w * CROSS_STROKE + w + 2f * edge, w * CROSS_STROKE + w, w * CROSS_STROKE)
    private val crossColours = arrayOf(MapInk, MapPaper, ResultColors.Cross)

    /** The casing path of every failed open move, from the shown border set's tiles at the live levels. */
    fun casings(
        borderSet: BorderTileSet,
        ready: Map<TileKey, ImageBitmap>,
        shares: List<LevelShare>,
        density: Float,
    ): List<Path?> {
        val paths = borderSet.paths
        val fit = borderSet.fit
        return lines.map { l ->
            val head = l.casingHead ?: return@map null
            if (fit <= 0f || density <= 0f) null else failedMoveCasingPathForTiles(
                head, fit, paths, ready.keys, shares, borderSet.contentW, borderSet.contentH, density, l.casingHeadRadius,
            )
        }
    }

    /**
     * Draws every line, head, join and cross. With [linked] (a selected order's, [ResultFocus])
     * the other orders' lines, rings and crosses fade to [DIMMED_ALPHA] and the linked ones are
     * drawn over them at full strength.
     */
    fun draw(scope: DrawScope, linked: Set<Int>?, casings: List<Path?>?, fade: Paint, viewport: MapViewport) = with(scope) {
        if (linked == null) {
            drawLayer(null, casings)
            return@with
        }
        if (lines.any { it.index !in linked }) {
            // Composite the strokes of each dimmed order together before applying the opacity.
            // Bound the layer to the viewport so zooming does not enlarge its buffer.
            val visible = viewport.visibleMapRect()
            val fit = viewport.fitScale
            drawContext.canvas.saveLayer(Rect(visible.topLeft * fit, visible.bottomRight * fit), fade)
            try {
                drawLayer({ it !in linked }, casings)
            } finally {
                drawContext.canvas.restore()
            }
        }
        drawLayer({ it in linked }, casings)
    }

    /** The lines, then the signs of supports and convoys, then the crosses, of the orders [take] keeps (all when null). */
    private fun DrawScope.drawLayer(take: ((Int) -> Boolean)?, casings: List<Path?>?) {
        for (i in lines.indices) {
            val l = lines[i]
            if (take == null || take(l.index)) outsideHeldBadge(l.held, token, l.heldBadgeRadius) {
                drawLine(l, casings?.getOrNull(i))
                l.holdCutLink?.let { (rim, cross) ->
                    drawLine(l.colour, rim, cross, holdCutWidth, cap = StrokeCap.Round)
                }
                l.held?.let {
                    markRing(it, token * HOLD_RING_RADIUS, l.colour, l.w * 0.78f, edge, l.under)
                }
            }
        }
        // A move must not paint over its supporter's join, even if the orders arrive in reverse.
        for (l in lines) {
            if (l.join == null || (take != null && !take(l.index))) continue
            if (l.joinOpen) markRing(l.join, l.w * 1.1f, l.colour, l.w * 0.7f, edge, l.under)
            else markDot(l.join, l.w * 1.1f, l.colour, edge, l.under)
            l.anchor?.let { drawConvoyAnchor(it, l.w * CONVOY_ICON_RADIUS * l.anchorScale, l.colour, l.under) }
        }
        for (j in crosses.indices) if (take == null || take(crossOrders[j])) drawCross(j)
    }

    private fun DrawScope.drawLine(l: Line, casing: Path?) {
        drawPath(l.path, l.under, style = l.underStroke)
        drawPath(l.path, l.colour, style = l.stroke)
        // A filled triangle, or for a failed move an open chevron, over the line's edge colour.
        l.head?.let { head ->
            if (l.headOpen) {
                if (casing != null) {
                    val b = head.getBounds()
                    val pad = l.casingWidth / 2f + 1f
                    drawContext.canvas.saveLayer(Rect(b.left - pad, b.top - pad, b.right + pad, b.bottom + pad), Paint())
                    try {
                        drawPath(casing, MapPaper, style = casingStroke)
                        drawPath(head, Color.Black, style = headUnder, blendMode = BlendMode.Clear)
                    } finally {
                        drawContext.canvas.restore()
                    }
                }
                drawPath(head, l.under, style = headUnder)
                drawPath(head, l.colour, style = headLine)
            } else {
                drawPath(head, l.under, style = headEdge)
                drawPath(head, l.colour)
            }
        }
        l.retreat?.let {
            drawRetreatChevron(it.tip, it.direction, it.length, l.colour, l.under, l.w, l.span)
        }
    }

    private fun DrawScope.drawCross(j: Int) {
        val c = crosses[j]
        val size = crossSizes[j]
        val d = crossReach * size
        for (k in crossWidths.indices) {
            val colour = crossColours[k]
            drawLine(colour, Offset(c.x - d, c.y - d), Offset(c.x + d, c.y + d), strokeWidth = crossWidths[k] * size, cap = StrokeCap.Round)
            drawLine(colour, Offset(c.x - d, c.y + d), Offset(c.x + d, c.y - d), strokeWidth = crossWidths[k] * size, cap = StrokeCap.Round)
        }
    }
}

/**
 * A disbanded or destroyed unit at [at]: a grey token on a light disc edged in its power's
 * [colour], struck through by one diagonal ink stroke with a light outline.
 */
private fun DrawScope.drawDestroyed(type: String, at: Offset, token: Float, colour: Color, w: Float, edge: Float) {
    drawCircle(MapPaper.copy(alpha = 0.92f), token * PieceSizes.DISLODGED_RADIUS, at)
    drawCircle(colour, token * PieceSizes.DISLODGED_RADIUS, at, style = Stroke(token * 0.09f))
    drawUnitToken(type, at, token * 0.76f, DestroyedGrey)
    val d = token * 0.42f
    val a = at + Offset(d, -d)
    val b = at + Offset(-d, d)
    drawLine(MapPaper, a, b, strokeWidth = w * 1.3f + 2f * edge + w * 0.8f, cap = StrokeCap.Round)
    drawLine(MapInk, a, b, strokeWidth = w * 1.3f, cap = StrokeCap.Round)
}

/** Stop the round cap just inside the tip, including when the shaft bends into the head. */
internal fun retreatShaftCut(head: Float, cap: Float): Float = maxOf(head * 0.6f, cap * 1.05f)

/** [pts] without its last [cut] of length. */
internal fun trimEnd(pts: List<Offset>, cut: Float): List<Offset> {
    var left = cut
    val out = pts.toMutableList()
    while (out.size > 1) {
        val q = out.last()
        val p = out[out.size - 2]
        val l = (q - p).getDistance()
        if (l > left) {
            out[out.size - 1] = q + (p - q) * (left / l)
            return out
        }
        left -= l
        out.removeAt(out.size - 1)
    }
    return pts.take(1) + pts.take(1)
}
