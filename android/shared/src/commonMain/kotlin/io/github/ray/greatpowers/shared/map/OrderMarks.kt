package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.model.DislodgedDto
import io.github.ray.greatpowers.shared.model.UnitDto
import kotlin.math.atan2
import kotlin.math.pow
import kotlin.math.cos
import kotlin.math.sin

/** Highlight of the provinces offered as targets: a gold outline and a light gold fill that pulse. */
val TargetColor = Color(0xFFF2CF63)

/**
 * An order mark is drawn in the colour of its unit's power; the order type is told apart by the
 * line style. This ink is for a mark whose unit is not on the board (a disband of a unit the
 * board does not show).
 */
val MarkFallbackInk = Color(0xFF7A1F12)

/**
 * The dark line under every order mark (as on the web map): a light power colour such as
 * Turkey's yellow #E0B13C does not read as a thin line on paper without it.
 */
val MarkUnderlay = MapInk.copy(alpha = 0.8f)

/**
 * The one build green of a pending Build silhouette. It reads as "new unit" and stays clear of
 * every power colour of classical and ancientmediterranean (the nearest, Italy/Persia #3E9A4A,
 * is a lighter yellow-green); the paper halo keeps it apart from a dark fill under it.
 */
val BuildColor = Color(0xFF0E5C38)

private val TARGET_BORDER = 2.5.dp
private val MARK_WIDTH = 2.5.dp
private val MARK_HALO = 1.25.dp

/**
 * Fill and outline of every province in [targets] (base ids), at a constant screen width.
 * [pulse] (0..1, read only while drawing) widens the outline and strengthens the fill.
 */
@Composable
internal fun TargetHighlight(model: MapModel, targets: Set<String>, viewport: MapViewport, modifier: Modifier, pulse: () -> Float = { 0f }) {
    val paths = targets.mapNotNull { model.provincePaths[it] }
    if (paths.isEmpty()) return
    Canvas(modifier) {
        val fit = viewport.fitScale
        // The live zoom, read while drawing: the outline keeps its screen width mid-pinch.
        val screenToMap = 1f / (fit * viewport.zoom.coerceAtLeast(0.01f))
        val p = pulse()
        val width = TARGET_BORDER.toPx() * (1f + 0.6f * p) * screenToMap
        scale(fit, fit, pivot = Offset.Zero) {
            paths.forEach { path ->
                drawPath(path, TargetColor.copy(alpha = 0.18f + 0.17f * p))
                drawPath(path, MapInk.copy(alpha = 0.7f), style = Stroke(width * 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(path, TargetColor.copy(alpha = 0.75f + 0.25f * p), style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

/**
 * The entered orders drawn on the map, each in the colour of its unit's power: a move is an
 * arrow from the unit to its destination (dashed when via convoy), a support a dashed line to the
 * middle of the supported move (or a ring around a unit that is supported to hold), a convoy a
 * dotted line to the middle of the convoyed move, a build the army/fleet silhouette in build
 * green with the centre's badge (owner in [owners], own ring for [human]) at its bottom-left,
 * as on a token, a disband a cross. A hold («Стоять») draws nothing: the order list tells it
 * apart from no order. [units] and [dislodged] give the power of each order's unit; the order
 * of a unit in [dislodgedSources] is the dislodged unit's. The plain Move of a source in
 * [convoyOnly] (the army gets there only by convoy) is dashed too.
 */
@Composable
internal fun OrderMarks(
    model: MapModel,
    orders: List<List<String>>,
    viewport: MapViewport,
    modifier: Modifier,
    dislodgedSources: Set<String> = emptySet(),
    units: List<UnitDto> = emptyList(),
    dislodged: List<DislodgedDto> = emptyList(),
    convoyOnly: Set<String> = emptySet(),
    owners: Map<String, String> = emptyMap(),
    human: String = "",
    patterns: Map<String, String> = emptyMap(),
) {
    if (orders.isEmpty()) return
    val colours = remember(model, orders, units, dislodged, dislodgedSources) {
        orders.map { markColour(model, markNation(it[0], units, dislodged, dislodgedSources)) }
    }
    val density = LocalDensity.current
    val fit0 = viewport.fitScale
    val restack = remember(model, orders, units, owners, human, fit0, viewport.minZoom, density) {
        buildRestack(model, orders, units, owners, human, viewport.minZoom, fit0, with(density) { TOKEN_SIZE.toPx() }, with(density) { SC_RADIUS.toPx() })
    }
    Canvas(modifier) {
        val fit = viewport.fitScale
        // The live zoom, read while drawing: the marks keep their screen size relative to the
        // unit tokens mid-pinch and do not snap on finger-up (the content box scales by it).
        val zoom = viewport.zoom.coerceAtLeast(0.01f)
        // Content pixels per screen pixel; marks keep a screen size that grows slowly with zoom.
        val px = 1f / zoom
        val token = tokenContentPx(TOKEN_SIZE.toPx(), zoom)
        val dot = tokenContentPx(SC_RADIUS.toPx(), zoom)
        val ring = token * 0.75f
        fun drawPiece(p: BuildRestackPiece) {
            // A build: the unit silhouette in the one build green, at the token size, on the build
            // anchor (the chosen coast for a fleet). The paper halo keeps it apart from the fill under it.
            if (p.nation == null) drawUnitToken(p.type, p.at * fit, token, BuildColor, halo = MapPaper)
            else drawUnitToken(p.type, p.at * fit, token, model.powerColors[p.nation] ?: Color.Gray, patterns[p.nation])
            if (p.sc) drawScBadge(scBadgeCentre(p.at * fit, token), dot, model.centreColour(p.owner), p.own)
        }
        // Builds first: the silhouette in build green covers the dot of a centre on the unit place,
        // so it carries the centre's badge, as a token does. A token that such a badge reaches
        // comes again over it, with its own badge, before the other marks are drawn over the tokens.
        restack.builds.forEach { drawPiece(it) }
        restack.again.forEach { drawPiece(it) }
        drawTouchedDots(model, restack, fit, token, dot)
        orders.forEachIndexed { i, o ->
            if (o.getOrNull(1) == "Build") return@forEachIndexed
            // The order of a dislodged unit starts at its token beside the attacker.
            val from = if (o[0] in dislodgedSources) dislodgedCenter(model, o[0], fit, token) else null
            drawOrderMark(model, o, colours[i], fit, px, token, ring, from, dashedMove(o, convoyOnly))
        }
    }
}

/**
 * A token or a pending build in the build restack ([buildRestack]): its anchor (map pixels), unit
 * kind, power ([nation] null: a build silhouette), and its centre's badge ([sc], [owner], [own]).
 */
internal class BuildRestackPiece(val at: Offset, val type: String, val nation: String?, val sc: Boolean, val owner: String?, val own: Boolean)

/**
 * The pending builds of a board, and the tokens their badges reach, in drawing order
 * ([restackOrder]); and the [dots] of empty centres these pieces may touch ([drawTouchedDots]).
 */
internal class BuildRestack(val builds: List<BuildRestackPiece>, val again: List<BuildRestackPiece>, val dots: List<BuildRestackDot> = emptyList())

/** The dot of an empty centre at [at] (map px) with its [owner]; [own]: the human's. */
internal class BuildRestackDot(val at: Offset, val owner: String?, val own: Boolean)

/**
 * The [BuildRestack] of the Build [orders] on a board of [units] with centre [owners]: pairs
 * found once at the farthest zoom [minZoom] (fit [fit], token [tokenPx] and dot [dotPx] screen
 * pixels at zoom 1), where they reach most.
 */
internal fun buildRestack(
    model: MapModel,
    orders: List<List<String>>,
    units: List<UnitDto>,
    owners: Map<String, String>,
    human: String,
    minZoom: Float,
    fit: Float,
    tokenPx: Float,
    dotPx: Float,
): BuildRestack {
    val scs = model.scAnchors().keys
    fun piece(node: String, type: String, nation: String?): BuildRestackPiece? {
        val at = model.unitAnchor(node) ?: return null
        val base = node.substringBefore('/')
        val owner = owners[base]?.takeIf { it.isNotEmpty() }
        return BuildRestackPiece(at, type, nation, base in scs, owner, owner != null && owner == human)
    }
    val builds = orders.filter { it.getOrNull(1) == "Build" }.mapNotNull { piece(it[0], it.getOrNull(2) ?: "Army", null) }
    if (builds.isEmpty() || fit <= 0f) return BuildRestack(builds, emptyList())
    val pieces = units.mapNotNull { piece(it.province, it.type, it.nation) } + builds
    val grow = minZoom.pow(PieceSizes.GROWTH) / minZoom / fit
    val radius = FloatArray(pieces.size) { i -> if (pieces[i].sc) scBadgeRadius(dotPx * grow, pieces[i].own) else 0f }
    val first = pieces.size - builds.size
    val order = restackOrder(pieces.map { it.at }, radius, tokenPx * grow, from = (first until pieces.size).toList())
    val again = order.map { pieces[it] }
    // The empty centres whose dot a build or a token drawn again may touch: the board draws such a
    // dot over the tokens, so it comes again over them too.
    val held = units.mapTo(HashSet()) { it.province.substringBefore('/') }
    orders.forEach { if (it.getOrNull(1) == "Build") held += it[0].substringBefore('/') }
    val dots = model.scAnchors().filterKeys { it !in held }.mapNotNull { (id, at) ->
        val owner = owners[id]?.takeIf { it.isNotEmpty() }
        val own = owner != null && owner == human
        BuildRestackDot(at, owner, own).takeIf { dotTouched(builds, at, dotPx * grow, own, 1f, tokenPx * grow, dotPx * grow) || dotTouched(again, at, dotPx * grow, own, 1f, tokenPx * grow, dotPx * grow) }
    }
    return BuildRestack(builds, again, dots)
}

/**
 * Whether a token of [pieces] (at × [fit]) or its badge touches the dot at [at] of radius [dot]
 * ([own]: the wider own dot), as [layerCentres] decides it for the board. Token [token] wide,
 * badge dot [badgeDot]; one coordinate space for all.
 */
private fun dotTouched(pieces: List<BuildRestackPiece>, at: Offset, dot: Float, own: Boolean, fit: Float, token: Float, badgeDot: Float): Boolean {
    val r = if (own) dot * PieceSizes.MARK_OWN else dot
    for (i in pieces.indices) {
        val p = pieces[i]
        val c = p.at * fit
        if (tokenTouchesMarker(c, token, at, r)) return true
        if (p.sc && tokenTouchesMarker(scBadgeCentre(c, token), 2f * scBadgeRadius(badgeDot, p.own), at, r)) return true
    }
    return false
}

/**
 * Draws again the dots of [BuildRestack.dots] that a build or a token drawn again touches at
 * this zoom (token [token], dot [dot], content px), over those pieces, as the board does.
 */
internal fun DrawScope.drawTouchedDots(model: MapModel, restack: BuildRestack, fit: Float, token: Float, dot: Float) {
    val dots = restack.dots
    for (i in dots.indices) {
        val d = dots[i]
        val at = d.at * fit
        if (dotTouched(restack.builds, at, dot, d.own, fit, token, dot) || dotTouched(restack.again, at, dot, d.own, fit, token, dot)) {
            drawScMark(at, dot, model.centreColour(d.owner), d.own)
        }
    }
}

/**
 * The power of the unit that gives an order from [source] (a province or a coast node): the
 * dislodged unit there when [source] is in [retreatFrom] (in a retreat phase the attacker stands
 * in the same province), else the unit there. Null when no unit stands there (a build).
 */
internal fun markNation(source: String, units: List<UnitDto>, dislodged: List<DislodgedDto>, retreatFrom: Set<String>): String? {
    val base = source.substringBefore('/')
    fun at(province: String) = province == source || province.substringBefore('/') == base
    return if (source in retreatFrom || base in retreatFrom) dislodged.firstOrNull { at(it.province) }?.nation
    else units.firstOrNull { at(it.province) }?.nation
}

/**
 * Whether the arrow of move [order] is dashed: a MoveViaConvoy, or a plain Move from a source in
 * [convoyOnly] (its destination is reached only by convoy). A direct move is solid.
 */
internal fun dashedMove(order: List<String>, convoyOnly: Set<String>): Boolean =
    order.getOrNull(1) == "MoveViaConvoy" || (order.getOrNull(1) == "Move" && order[0] in convoyOnly)

/** The colour of an order mark of [nation]: its power colour, or [MarkFallbackInk] without one. */
internal fun markColour(model: MapModel, nation: String?): Color = nation?.let { model.powerColors[it] } ?: MarkFallbackInk

private fun DrawScope.drawOrderMark(model: MapModel, o: List<String>, colour: Color, fit: Float, px: Float, token: Float, ring: Float, from: Offset?, dashed: Boolean) {
    fun at(node: String): Offset? = model.unitAnchor(node)?.let { it * fit }
    val src = from ?: at(o[0]) ?: return
    val w = MARK_WIDTH.toPx() * px
    val halo = MARK_HALO.toPx() * px
    when (o.getOrNull(1)) {
        "Move", "MoveViaConvoy" -> {
            val dst = o.getOrNull(2)?.let(::at) ?: return
            markArrow(src, dst, ring, ring, colour, w, halo, if (dashed) PathEffect.dashPathEffect(floatArrayOf(w * 3f, w * 2f)) else null)
        }
        "Support" -> {
            val a = o.getOrNull(2)?.let(::at) ?: return
            val b = o.getOrNull(3)?.let(::at) ?: return
            val dash = PathEffect.dashPathEffect(floatArrayOf(w * 3f, w * 2f))
            if (o[2] == o[3]) {
                markLine(src, a, ring, ring * 0.95f, colour, w, halo, dash)
                markRing(a, ring * 0.95f, colour, w, halo)
            } else {
                val mid = (a + b) / 2f
                markLine(src, mid, ring, w * 2f, colour, w, halo, dash)
                markDot(mid, w * 2f, colour, halo)
            }
        }
        "Convoy" -> {
            val a = o.getOrNull(2)?.let(::at) ?: return
            val b = o.getOrNull(3)?.let(::at) ?: return
            val mid = (a + b) / 2f
            markLine(src, mid, ring, w * 2f, colour, w, halo, PathEffect.dashPathEffect(floatArrayOf(w, w * 1.5f)))
            markDot(mid, w * 2f, colour, halo)
        }
        // A hold draws nothing: the order list names it.
        // A build is drawn first, with its centre's badge ([OrderMarks], [buildRestack]).
        "Disband" -> {
            val d = ring * 0.9f
            markLine(src - Offset(d, d), src + Offset(d, d), 0f, 0f, colour, w, halo, null)
            markLine(src - Offset(d, -d), src + Offset(d, -d), 0f, 0f, colour, w, halo, null)
        }
    }
}

/** Point [d] along the segment a→b from [a]. */
private fun along(a: Offset, b: Offset, d: Float): Offset {
    val v = b - a
    val len = v.getDistance()
    return if (len == 0f) a else a + v * (d / len)
}

/**
 * Trims of a mark between two anchors: up to [start]/[end], but never more than a quarter of
 * the distance, so neighbouring provinces still get a visible mark at fit-screen zoom.
 */
private fun trims(len: Float, start: Float, end: Float): Pair<Float, Float> = minOf(start, len * 0.25f) to minOf(end, len * 0.25f)

/*
 * The drawing primitives of the order marks, shared with the turn-results layer. Sizes are in
 * the canvas's pixels: [w] the line width, [halo] the underlay width on each side of the line.
 */

/** A line a→b trimmed by [trimStart]/[trimEnd] (see [trims]), over the [underlay]. */
internal fun DrawScope.markLine(a: Offset, b: Offset, trimStart: Float, trimEnd: Float, colour: Color, w: Float, halo: Float, effect: PathEffect?, underlay: Color = MarkUnderlay) {
    val len = (b - a).getDistance()
    if (len == 0f) return
    val (ts, te) = trims(len, trimStart, trimEnd)
    val s = along(a, b, ts)
    val e = along(b, a, te)
    drawLine(underlay, s, e, strokeWidth = w + 2f * halo, cap = StrokeCap.Round, pathEffect = effect)
    drawLine(colour, s, e, strokeWidth = w, cap = StrokeCap.Round, pathEffect = effect)
}

/** An arrow a→b, trimmed like [markLine], with a solid head at b. */
internal fun DrawScope.markArrow(a: Offset, b: Offset, trimStart: Float, trimEnd: Float, colour: Color, w: Float, halo: Float, effect: PathEffect?, underlay: Color = MarkUnderlay) {
    val len = (b - a).getDistance()
    if (len == 0f) return
    val (ts, te) = trims(len, trimStart, trimEnd)
    val head = minOf(w * 4f, (len - ts - te) * 0.5f)
    val tip = along(b, a, te)
    val base = along(tip, a, head)
    markLine(along(a, b, ts), base, 0f, 0f, colour, w, halo, effect, underlay)
    val angle = atan2(tip.y - a.y, tip.x - a.x)
    val side = head * 0.6f
    val left = base + Offset(-sin(angle) * side, cos(angle) * side)
    val right = base + Offset(sin(angle) * side, -cos(angle) * side)
    val path = Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(left.x, left.y)
        lineTo(right.x, right.y)
        close()
    }
    drawPath(path, underlay, style = Stroke(halo * 2f, join = StrokeJoin.Round))
    drawPath(path, colour)
}

/** A ring of radius [r] around [c]. */
internal fun DrawScope.markRing(c: Offset, r: Float, colour: Color, w: Float, halo: Float, underlay: Color = MarkUnderlay) {
    drawCircle(underlay, r, c, style = Stroke(w + 2f * halo))
    drawCircle(colour, r, c, style = Stroke(w))
}

/** A filled dot of radius [r] at [c]. */
internal fun DrawScope.markDot(c: Offset, r: Float, colour: Color, halo: Float, underlay: Color = MarkUnderlay) {
    drawCircle(underlay, r + halo, c)
    drawCircle(colour, r, c)
}
