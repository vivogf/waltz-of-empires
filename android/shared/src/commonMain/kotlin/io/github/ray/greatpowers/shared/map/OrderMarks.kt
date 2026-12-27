package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.model.DislodgedDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.orders.baseOf
import kotlin.math.atan2
import kotlin.math.pow
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Highlight of the provinces offered as targets: a gold outline and a light gold fill that pulse. */
val TargetColor = Color(0xFFF2CF63)

/**
 * Retreats share a dedicated pink. Other orders use the issuing power’s colour and their
 * own line style. This ink is for a mark whose unit is not on the board (a disband of a unit the
 * board does not show).
 */
val MarkFallbackInk = Color(0xFF7A1F12)

/**
 * The dark line under every order mark (as on the web map): a light power colour such as
 * Turkey's yellow #E0B13C does not read as a thin line on paper without it.
 */
val MarkUnderlay = MapInk.copy(alpha = 0.8f)

/** The painted sea, forest and volcanic slopes need a light edge under dark orders. */
internal fun MapModel.markUnderlay(colour: Color): Color =
    if (painted && colour.luminance() < 0.24f) Color(0xF0FFF1CC) else MarkUnderlay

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
        highlightBanks(model, viewport, targets::contains) {
            paths.forEach { path ->
                drawPath(path, TargetColor.copy(alpha = 0.18f + 0.17f * p))
                drawPath(path, MapInk.copy(alpha = 0.7f), style = Stroke(width * 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(path, TargetColor.copy(alpha = 0.75f + 0.25f * p), style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

/**
 * One plan supplies the order layer and name placement. Movement and helpers use the
 * issuing power’s colour. A retreat starts on the displaced token and uses a pink chevron.
 */
internal class DraftOrderPlan(
    private val model: MapModel,
    private val orders: List<List<String>>,
    private val dislodgedSources: Set<String> = emptySet(),
    private val units: List<UnitDto> = emptyList(),
    private val dislodged: List<DislodgedDto> = emptyList(),
    private val owners: Map<String, String> = emptyMap(),
    private val human: String = "",
    private val patterns: Map<String, String> = emptyMap(),
) {
    private val colours = orders.map { order ->
        if (order[0] in dislodgedSources && order.getOrNull(1) == "Move") ResultColors.Retreat
        else markColour(model, markNation(order[0], units, dislodged, dislodgedSources))
    }
    private val moves = orders.mapNotNull { order ->
        val type = order.getOrNull(1)
        order.getOrNull(2)?.takeIf { type == "Move" || type == "MoveViaConvoy" }
            ?.let { baseOf(order[0]) to (order[0] to it) }
    }.toMap()
    private val standing = units.associateBy { baseOf(it.province) }
    private val drawnOrders = orders.map { order ->
        if (order.size < 4 || order[1] != "Support") return@map order
        // Legality uses base provinces. Draw from the fleet's coast and join the entered move's coast.
        val supported = standing[baseOf(order[2])]?.province ?: order[2]
        val moveTarget = moves[baseOf(order[2])]?.second
        val target = when {
            order[2] == order[3] -> supported
            moveTarget != null && baseOf(moveTarget) == order[3] -> moveTarget
            else -> order[3]
        }
        listOf(order[0], order[1], supported, target)
    }
    // Paint the moves first so a later shaft cannot cover its helpers' signs.
    private val paintOrder = drawnOrders.indices.sortedBy { when (drawnOrders[it].getOrNull(1)) {
        "Support", "Convoy" -> 1
        else -> 0
    } }
    private val occupied = units.mapTo(HashSet()) { baseOf(it.province) }.apply {
        dislodged.mapTo(this) { baseOf(it.province) }
    }

    /** A plain Move in [convoyOnly] is dashed like an explicit MoveViaConvoy. */
    @Composable
    fun OrderMarks(viewport: MapViewport, modifier: Modifier, convoyOnly: Set<String> = emptySet()) {
        val density = LocalDensity.current
        val fit0 = viewport.fitScale
        val restack = remember(this, fit0, viewport.minZoom, density) {
            buildRestack(model, orders, units, owners, human, viewport.minZoom, fit0, with(density) { TOKEN_SIZE.toPx() }, with(density) { SC_RADIUS.toPx() })
        }
        Canvas(modifier) {
            val fit = viewport.fitScale
            // The live zoom, read while drawing: the marks keep their screen size relative to the
            // unit tokens mid-pinch and do not snap on finger-up (the content box scales by it).
            val zoom = viewport.zoom.coerceAtLeast(0.01f)
            draw(this, fit, zoom, restack, convoyOnly)
        }
    }

    // During a pinch only the projection changes.
    private inner class Projection(val fit: Float, zoom: Float, density: Float) {
        // Content pixels per screen pixel; marks keep a screen size that grows slowly with zoom.
        val px = 1f / zoom
        val token = tokenContentPx(TOKEN_SIZE.value * density, zoom)
        val dot = tokenContentPx(SC_RADIUS.value * density, zoom)
        val ring = token * 0.75f
        val w = MARK_WIDTH.value * density * px
        val halo = MARK_HALO.value * density * px
        fun at(node: String) = model.unitAnchor(node)?.times(fit)
        fun source(node: String) =
            if (node in dislodgedSources) dislodgedCenter(model, node, fit, token) else at(node)
        fun moveEndGap(node: String): Float {
            val province = baseOf(node)
            if (province in occupied) return ring
            val centre = model.scAnchors()[province] ?: return 0f
            // The marker may still be off the destination anchor, especially for a split coast.
            if (centre != model.unitAnchor(node)) return ring
            val dotScale = if (human.isNotEmpty() && owners[province] == human) PieceSizes.MARK_OWN else 1f
            return minOf(ring, dot * dotScale + halo)
        }
        fun contact(unit: UnitDto, ray: Offset, rim: Float, head: Float, clip: Boolean): Float {
            // Leave half a screen pixel for antialiasing at the two painted edges.
            val padding = rim + 0.5f * px
            // Take a clipped start cap under the token, so the coloured shaft meets its outline.
            val bodyPadding = if (!clip) padding else if (head == 0f) -rim else 0f
            var edge = tokenEdge(unit.type == "Fleet", token, ray) + bodyPadding
            val province = baseOf(unit.province)
            if (province in model.scAnchors()) {
                val own = human.isNotEmpty() && owners[province] == human
                val cap = scBadgeRadius(dot, own) + padding
                edge = maxOf(edge, badgeGap(scBadgeCentre(Offset.Zero, token), ray, cap, head))
            }
            if (patterns[unit.nation] != null) {
                val at = PieceSizes.POWER_MARK_AT * token
                val cap = (PieceSizes.REACH_MARK - PieceSizes.POWER_MARK_AT) * token + padding
                edge = maxOf(edge, badgeGap(Offset(at, -at), ray, cap, head))
            }
            return edge
        }
        val retreatDisc = token * (PieceSizes.DISLODGED_RADIUS + PieceSizes.DISLODGED_STROKE / 2f)
        val retreatInk = if (dislodgedSources.isEmpty()) emptyList() else buildList {
            for (u in units) {
                val centre = at(u.province) ?: continue
                val body = if (u.type == "Fleet") 0.55f else 0.67f
                add(centre to token * body)
                val province = baseOf(u.province)
                if (province in model.scAnchors()) {
                    val own = human.isNotEmpty() && owners[province] == human
                    add(scBadgeCentre(centre, token) to scBadgeRadius(dot, own))
                }
                if (patterns[u.nation] != null) add(retreatPowerMark(centre, token))
            }
            for ((province, centre) in model.scAnchors()) {
                if (province in occupied) continue
                val own = human.isNotEmpty() && owners[province] == human
                add(centre * fit to dot * (if (own) PieceSizes.MARK_OWN else 1f))
            }
        }
        val retreatingInk = dislodged.mapNotNull { unit ->
            source(unit.province)?.let { unit to it }
        }
        val arrows = moves.mapNotNull { (province, move) ->
            val (from, to) = move
            val a = source(from) ?: return@mapNotNull null
            val b = at(to) ?: return@mapNotNull null
            if (a == b) return@mapNotNull null
            val headOn = dislodgedSources.isEmpty() && moves[baseOf(to)]?.second?.let(::baseOf) == province
            val arc = if (headOn) {
                val reverse = model.reverseArcs(province, baseOf(to), drawnOrders)
                val control = if (reverse) headOnControl(b, a) else headOnControl(a, b)
                val path = Path().apply {
                    moveTo(a.x, a.y)
                    quadraticTo(control.x, control.y, b.x, b.y)
                }
                PathMeasure().apply { setPath(path, false) }
            } else null
            val length = arc?.length ?: (b - a).getDistance()
            val startUnit = standing[province]?.takeIf { at(it.province) == a }
            val endUnit = standing[baseOf(to)]?.takeIf { at(it.province) == b }
            val endGap = moveEndGap(to)
            val departure = startUnit?.takeIf { dislodgedSources.isEmpty() }
            val arrival = endUnit?.takeIf { departure != null }
            // Curves and short direct routes can meet the silhouette with their coloured stroke.
            val clip = arc != null || length < 2f * token
            val space = if (departure != null) {
                val axis = (b - a) / (b - a).getDistance()
                fun gap(unit: UnitDto, departure: Boolean, rim: Float, head: Float = 0f): Float {
                    val centre = if (departure) a else b
                    val ray = if (departure) axis else -axis
                    return arc?.contactDistance(centre, departure) { contact(unit, it, rim, head, clip) }
                        ?: contact(unit, ray, rim, head, clip)
                }
                fitOrderArrow(length, w) { scale ->
                    val start = gap(departure, true, (w / 2f + halo) * scale)
                    val end = arrival?.let { gap(it, false, halo * scale, 4f * w * scale) } ?: endGap
                    OrderArrowSpace(start, end, scale)
                }
            } else {
                val (start, end) = trims(length, ring, endGap)
                OrderArrowSpace(start, end, 1f)
            }
            val retreatTail = if (from in dislodgedSources && space.start > retreatDisc + w / 2f) {
                val blockers = retreatInk + buildList {
                    for ((unit, centre) in retreatingInk) {
                        if (unit.province != from) add(centre to retreatDisc)
                        if (patterns[unit.nation] != null) add(retreatPowerMark(centre, token * 0.76f))
                    }
                }
                retreatTailStart(a, b, space.start, retreatDisc + w / 2f - 0.5f * px,
                    w / 2f + halo + 0.5f * px, blockers)
            } else null
            val arrow = OrderArrow(
                to, a, b, arc, length, space, w, halo, token,
                departure?.takeIf { clip && !space.overRims }?.let { it.type == "Fleet" },
                arrival?.takeIf { clip && !space.overRims }?.let { it.type == "Fleet" },
                retreatTail,
            )
            province to arrow
        }.toMap()
        // Only a convoy pays for the signs its anchor must keep clear of.
        val convoyObstacles = if (drawnOrders.any { it.getOrNull(1) == "Convoy" }) {
            val heads = arrows.values.mapNotNull { arrow ->
                val heading = arrow.heading
                val length = heading.getDistance()
                if (arrow.head <= 0f || length <= 0f) null
                else headTriangle(ResultHead(arrow.tip, heading / length, arrow.head, open = false))
            }
            val unitsAt = standing.values.mapNotNull { at(it.province) }
            val signs = model.scAnchors().map { (province, centre) ->
                val own = human.isNotEmpty() && owners[province] == human
                val unit = standing[province]?.let { at(it.province) }
                if (unit == null) centre * fit to dot * (if (own) PieceSizes.MARK_OWN else 1f)
                else scBadgeCentre(unit, token) to scBadgeRadius(dot, own)
            }
            ConvoyIconObstacles(heads, unitsAt, signs, model.width * fit, model.height * fit)
        } else null
    }

    private fun draw(scope: DrawScope, fit: Float, zoom: Float, restack: BuildRestack, convoyOnly: Set<String>) =
        with(scope) { with(Projection(fit, zoom, density)) {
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
            for (i in paintOrder) {
                val o = drawnOrders[i]
                if (o.getOrNull(1) == "Build") continue
                // The order of a dislodged unit starts at its token beside the attacker.
                val from = source(o[0]) ?: continue
                val held = if (o.size >= 4 && o[1] == "Support" && o[2] == o[3]) baseOf(o[2]) else null
                val badge = if (held != null && held in standing && held in model.scAnchors()) {
                    scBadgeRadius(dot, human.isNotEmpty() && owners[held] == human)
                } else 0f
                outsideHeldBadge(held?.let { at(o[2]) }, token, badge) {
                    drawOrderMark(model, o, colours[i], fit, w, halo, token, from,
                        dashedMove(o, convoyOnly), arrows, o[0] in dislodgedSources, convoyObstacles)
                }
            }
            // Later dotted shafts can pass through an earlier convoy's sign.
            convoyObstacles?.placed?.forEach { drawConvoyAnchor(it.at, it.radius, it.colour, it.under) }
        } }

    /** Resolve just once for the visible range. Reuse the same shafts, helper joins and fleet signs as draw. */
    fun placeNames(placed: List<LabelPlacement>, pieces: List<LabelObstacle>, fit: Float, density: Float): BoardNames {
        if (orders.isEmpty() || placed.isEmpty() || !fit.isFinite() || fit <= 0f || density <= 0f) return BoardNames(placed)
        val lines = ArrayList<ResultNameLine>()
        val signs = ArrayList<ResultNameLine>()
        val japan = model.mapId == "sengoku8"
        val zooms = if (japan) planZooms(ProvinceLabelLayout.FADE_FROM, MapViewport.MAX_MANUAL_ZOOM).filter {
            it in ProvinceLabelLayout.FADE_FROM..MapViewport.MAX_MANUAL_ZOOM
        } +
            listOf(ProvinceLabelLayout.FADE_FROM, MapViewport.MAX_MANUAL_ZOOM)
        else listOf(ProvinceLabelLayout.FADE_FROM, MapViewport.MAX_ZOOM)
        for (z in zooms) with(Projection(fit, z, density)) {
            fun stroke(points: List<Offset>, radius: Float) {
                if (points.isNotEmpty()) lines += ResultNameLine(points.map { it / fit }, radius / fit, zoom = z)
            }
            for ((source, arrow) in arrows) {
                val first = arrow.retreatTail ?: arrow.start
                val last = arrow.shaftEnd + arrow.head
                val points = if (arrow.arc == null) listOf(arrow.at(first), arrow.tip)
                    else (0..16).map { arrow.at(first + (last - first) * (it / 16f)) }
                val radius = arrow.w / 2f + arrow.halo
                stroke(points, radius)
                if (arrow.head <= 0f || arrow.heading == Offset.Zero) continue
                val head = ResultHead(arrow.tip, arrow.heading / arrow.heading.getDistance(), arrow.head, open = false)
                val corners = headTriangle(head)
                stroke(corners + corners.first(), radius)
                if (moves.getValue(source).first in dislodgedSources) {
                    stroke(retreatWings(arrow.tip, arrow.heading, arrow.head, last - arrow.start), radius)
                }
            }
            for (i in paintOrder) {
                val o = drawnOrders[i]
                if (japan && o.getOrNull(1) == "Disband") {
                    val center = source(o[0]) ?: continue
                    val d = ring * 0.9f
                    for (arm in listOf(Offset(d, d), Offset(d, -d))) {
                        stroke(listOf(center - arm, center + arm), w / 2f + halo)
                    }
                    continue
                }
                val convoy = o.getOrNull(1) == "Convoy"
                if (!convoy && o.getOrNull(1) != "Support") continue
                val start = source(o[0]) ?: continue
                val end = helperJoin(o, model, fit, arrows, w) ?: continue
                stroke(listOf(start, end), w / 2f + halo)
                if (convoy) {
                    checkNotNull(convoyObstacles).place(start, end, w, token, colours[i], model.markUnderlay(colours[i]))
                } else if (japan && o[2] == o[3]) {
                    val radius = token * HOLD_RING_RADIUS
                    val circle = (0..32).map { step ->
                        val angle = step * kotlin.math.PI / 16
                        end + Offset(kotlin.math.cos(angle).toFloat(), kotlin.math.sin(angle).toFloat()) * radius
                    }
                    stroke(circle, w * 0.39f + halo + radius * 0.005f)
                }
                if (japan && (convoy || o[2] != o[3])) {
                    signs += ResultNameLine(listOf(end / fit), (w * 1.1f + halo) / fit, disc = true, zoom = z)
                }
            }
            convoyObstacles?.placed?.forEach { signs += ResultNameLine(listOf(it.at / fit), it.radius / fit, zoom = z) }
        }
        if (japan) {
            signs += buildGhostNameObstacles(model, orders, owners, human, fit, density)
            return japanBattleNames(model, placed, pieces, fit / density, lines + signs)
        }
        return BoardNames(ProvinceLabelLayout.clearResultNames(placed, pieces, model, fit / density, lines, signs))
    }
}

internal fun buildGhostNameObstacles(
    model: MapModel, orders: List<List<String>>, owners: Map<String, String>, human: String,
    fit: Float, density: Float,
): List<ResultNameLine> {
    if (orders.none { it.getOrNull(1) == "Build" }) return emptyList()
    val start = ProvinceLabelLayout.FADE_FROM
    val tokenPx = PieceSizes.TOKEN_DP * density
    val dotPx = PieceSizes.MARK_DP * density
    val builds = buildRestack(model, orders, emptyList(), owners, human, start, fit, tokenPx, dotPx).builds
    val near = tokenContentPx(tokenPx, start) / fit
    val far = tokenContentPx(tokenPx, MapViewport.MAX_MANUAL_ZOOM) / fit
    return builds.flatMap { build ->
        buildList {
            // The silhouette's halo extends past the token's edge.
            add(ResultNameLine(listOf(build.at), near * (if (build.type == "Fleet") 0.59f else 0.70f), disc = true))
            if (build.sc) {
                val dotRatio = PieceSizes.MARK_DP / PieceSizes.TOKEN_DP
                add(ResultNameLine(listOf(scBadgeCentre(build.at, near), scBadgeCentre(build.at, far)),
                    scBadgeRadius(near * dotRatio, build.own), disc = true,
                    endRadius = scBadgeRadius(far * dotRatio, build.own)))
            }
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
 * Whether the arrow of move [order] carries the long sea dash: a MoveViaConvoy, or a plain Move
 * from a source in [convoyOnly] (its destination is reached only by convoy). A direct move is solid.
 */
internal fun dashedMove(order: List<String>, convoyOnly: Set<String>): Boolean =
    order.getOrNull(1) == "MoveViaConvoy" || (order.getOrNull(1) == "Move" && order[0] in convoyOnly)

/** The colour of an order mark of [nation]: its power colour, or [MarkFallbackInk] without one. */
internal fun markColour(model: MapModel, nation: String?): Color = nation?.let { model.powerColors[it] } ?: MarkFallbackInk

private fun helperJoin(o: List<String>, model: MapModel, fit: Float, arrows: Map<String, OrderArrow>, w: Float): Offset? {
    val a = o.getOrNull(2)?.let { model.unitAnchor(it)?.times(fit) } ?: return null
    val b = o.getOrNull(3)?.let { model.unitAnchor(it)?.times(fit) } ?: return null
    if (o[1] == "Support" && o[2] == o[3]) return a
    return arrows[baseOf(o[2])]?.takeIf { it.destination == o[3] || baseOf(it.destination) == o[3] }
        ?.join(w) ?: (a + b) / 2f
}

private fun ConvoyIconObstacles.place(src: Offset, mid: Offset, w: Float, token: Float, colour: Color, under: Color) {
    val start = along(src, mid, minOf(token * 0.75f, (mid - src).getDistance() * 0.25f))
    val before = convoyIconAt(listOf(start, mid), w, src, token)
    val fullRadius = w * CONVOY_ICON_RADIUS
    val (icon, scale) = fitConvoyIconAt(before, src, mid, fullRadius, token, clear = { at, radius ->
        clear(at, radius, src, mid, token, w)
    })
    placed += DraftConvoyIcon(icon, fullRadius * scale, colour, under)
}

private fun DrawScope.drawOrderMark(
    model: MapModel, o: List<String>, colour: Color, fit: Float, w: Float, halo: Float, token: Float,
    src: Offset, dashed: Boolean, arrows: Map<String, OrderArrow>, retreat: Boolean,
    convoyObstacles: ConvoyIconObstacles?,
) {
    val ring = token * 0.75f
    val under = model.markUnderlay(colour)
    when (o.getOrNull(1)) {
        "Move", "MoveViaConvoy" -> {
            val arrow = arrows[baseOf(o[0])] ?: return
            val dash = if (dashed) convoyMoveEffect(arrow.w) else null
            outsideArrowToken(arrow.startFleet, arrow.a, arrow.token) {
                outsideArrowToken(arrow.endFleet, arrow.b, arrow.token) {
                    markArrow(arrow, colour, dash, under)
                    if (retreat) drawRetreatChevron(arrow.tip, arrow.heading, arrow.head, colour, under, arrow.w,
                        arrow.shaftEnd - arrow.start + arrow.head)
                }
            }
        }
        "Support" -> {
            val mid = helperJoin(o, model, fit, arrows, w) ?: return
            val dash = supportDashEffect(w)
            if (o[2] == o[3]) {
                markLine(src, mid, ring, token * HOLD_RING_RADIUS, colour, w, halo, dash, under)
                markRing(mid, token * HOLD_RING_RADIUS, colour, w * 0.78f, halo, under)
            } else {
                markLine(src, mid, ring, w * 1.1f, colour, w, halo, dash, under)
                markDot(mid, w * 1.1f, colour, halo, under)
            }
        }
        "Convoy" -> {
            val mid = helperJoin(o, model, fit, arrows, w) ?: return
            val dots = PathEffect.dashPathEffect(floatArrayOf(w * 0.1f, w * 1.9f))
            markLine(src, mid, ring, w, colour, w, halo, dots, under)
            markDot(mid, w * 1.1f, colour, halo, under)
            checkNotNull(convoyObstacles).place(src, mid, w, token, colour, under)
        }
        // A hold draws nothing: the order list names it.
        // A build is drawn first, with its centre's badge ([OrderMarks], [buildRestack]).
        "Disband" -> {
            val d = ring * 0.9f
            markLine(src - Offset(d, d), src + Offset(d, d), 0f, 0f, colour, w, halo, null, under)
            markLine(src - Offset(d, -d), src + Offset(d, -d), 0f, 0f, colour, w, halo, null, under)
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

/** Convert a visible radial edge to a distance along this curve. */
internal fun PathMeasure.contactDistance(
    centre: Offset,
    departure: Boolean,
    edge: (Offset) -> Float,
): Float {
    var before = 0f
    // A badge can extend past halfway. A full-length gap tells fitOrderArrow that no space remains.
    var after = length
    repeat(10) {
        val distance = (before + after) / 2f
        val at = getPosition(if (departure) distance else length - distance)
        val ray = at - centre
        val radius = ray.getDistance()
        if (radius > 0f && radius >= edge(ray / radius)) after = distance else before = distance
    }
    return after
}

private fun retreatPowerMark(centre: Offset, token: Float) =
    centre + Offset(PieceSizes.POWER_MARK_AT, -PieceSizes.POWER_MARK_AT) * token to
        (PieceSizes.REACH_MARK - PieceSizes.POWER_MARK_AT) * token

/** Extend the tail only through space outside the other painted pieces. */
private fun retreatTailStart(
    from: Offset, to: Offset, old: Float, contact: Float, stroke: Float,
    obstacles: List<Pair<Offset, Float>>,
): Float? {
    val axis = (to - from) / (to - from).getDistance()
    var start = contact
    for ((centre, radius) in obstacles) {
        val d = centre - from
        val along = d.x * axis.x + d.y * axis.y
        val across = d.x * axis.y - d.y * axis.x
        val reach = radius + stroke
        if (kotlin.math.abs(across) >= reach) continue
        val half = sqrt(reach * reach - across * across)
        if (along - half <= old && along + half > start) start = along + half
    }
    return start.takeIf { it < old }
}

private class OrderArrowSpace(val start: Float, val end: Float, val scale: Float, val overRims: Boolean = false)

/** First fit the actual outlines. When they touch, keep a short arrow over their shared edge. */
private fun fitOrderArrow(
    length: Float, width: Float, spaceAt: (Float) -> OrderArrowSpace,
): OrderArrowSpace {
    val full = spaceAt(1f)
    if (length - full.start - full.end >= 2f * width) return full
    val small = spaceAt(0.7f)
    if (length - small.start - small.end >= 1.6f * width) return small
    // Shrink both clearances proportionally. A bare destination still ends at its anchor.
    val span = minOf(3.6f * width, 0.6f * length)
    val trim = length - span
    val total = small.start + small.end
    val start = if (total > 0f) trim * (small.start / total).coerceIn(0f, 1f) else trim / 2f
    return OrderArrowSpace(start, trim - start, minOf(0.8f, span / (4f * width)), overRims = true)
}

/** A move from its source to its destination, clipped to the room beside both tokens. */
private class OrderArrow(
    val destination: String,
    val a: Offset,
    val b: Offset,
    val arc: PathMeasure?,
    private val length: Float,
    space: OrderArrowSpace,
    width: Float,
    outline: Float,
    val token: Float,
    val startFleet: Boolean?,
    val endFleet: Boolean?,
    val retreatTail: Float? = null,
) {
    val w = width * space.scale
    val halo = outline * space.scale
    val start = space.start
    private val end = length - space.end
    val head = minOf(w * 4f, (end - start) * 0.5f)
    val shaftEnd = end - head
    val tip = at(end)
    val base = at(shaftEnd)
    val heading = arc?.getTangent(end) ?: (tip - base)

    fun at(distance: Float): Offset = arc?.getPosition(distance) ?: along(a, b, distance)

    // The middle of the route, moved up the visible shaft if the arrowhead reaches it.
    fun join(w: Float): Offset {
        val room = shaftEnd - start
        if (room <= 2f * w) return at(start + room * 0.5f)
        return at((length * 0.5f).coerceIn(start + w, shaftEnd - w))
    }
}

private data class DraftConvoyIcon(val at: Offset, val radius: Float, val colour: Color, val under: Color)

/**
 * What a draft convoy anchor keeps clear, built only when a convoy is drawn: every other
 * unit, the drawn move heads, supply centres and badges and the convoy anchors already
 * placed (the caller also passes the fleet and its own join).
 */
private class ConvoyIconObstacles(
    val heads: List<List<Offset>>,
    val unitsAt: List<Offset>,
    val badges: List<Pair<Offset, Float>>,
    val mapWidth: Float,
    val mapHeight: Float,
) {
    val placed = mutableListOf<DraftConvoyIcon>()

    fun clear(at: Offset, radius: Float, fleet: Offset, join: Offset, token: Float, w: Float): Boolean {
        val pad = 0.75f
        if (at.x !in radius..(mapWidth - radius) || at.y !in radius..(mapHeight - radius)) return false
        if ((at - fleet).getDistance() <= radius + pad) return false
        if (unitsAt.any { it != fleet && (it - at).getDistance() < token * 0.5f + radius + pad }) return false
        if (badges.any { (it.first - at).getDistance() < it.second + radius + pad }) return false
        if ((at - join).getDistance() < radius + w * 1.5f + pad) return false
        val headGap = radius + w * (0.5f + EDGE_SHARE) + pad
        if (heads.any { touchesConvoyHead(at, headGap, it) }) return false
        return placed.none { (it.at - at).getDistance() < radius + it.radius + pad }
    }
}

/** Let the paint meet the token, including its edge, while keeping the unit symbol clear. */
private inline fun DrawScope.outsideArrowToken(fleet: Boolean?, at: Offset, token: Float, crossinline paint: DrawScope.() -> Unit) {
    if (fleet == null) paint() else drawOutsideToken(fleet, at, token) { paint() }
}

/** An arrow with a filled head and a straight or curved shaft. */
private fun DrawScope.markArrow(
    arrow: OrderArrow, colour: Color, effect: PathEffect?, underlay: Color,
) {
    val w = arrow.w
    val halo = arrow.halo
    val tip = arrow.tip
    val angle = atan2(arrow.heading.y, arrow.heading.x)
    val base = if (arrow.arc == null) arrow.base else tip - Offset(cos(angle), sin(angle)) * arrow.head
    val side = arrow.head * 0.6f
    val left = base + Offset(-sin(angle) * side, cos(angle) * side)
    val right = base + Offset(sin(angle) * side, -cos(angle) * side)
    val head = Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(left.x, left.y)
        lineTo(right.x, right.y)
        close()
    }
    drawPath(head, underlay, style = Stroke(halo * 2f, join = StrokeJoin.Round))
    // The shaft covers the outline of the head at their join.
    if (arrow.arc == null) {
        val retreatTail = arrow.retreatTail
        if (retreatTail == null) markLine(arrow.at(arrow.start), base, 0f, 0f, colour, w, halo, effect, underlay)
        else {
            val radius = arrow.token * (PieceSizes.DISLODGED_RADIUS + PieceSizes.DISLODGED_STROKE / 2f)
            val rim = Path().apply { addOval(Rect(arrow.a, radius)) }
            clipPath(rim, ClipOp.Difference) {
                markLine(arrow.at(retreatTail), base, 0f, 0f, colour, w, halo, effect, underlay)
            }
        }
    } else {
        val shaft = Path()
        // Keep the end of the curved shaft inside the tangent-aligned triangle.
        arrow.arc.getSegment(arrow.start, arrow.shaftEnd + arrow.head * 0.25f, shaft, startWithMoveTo = true)
        drawPath(shaft, underlay, style = Stroke(w + 2f * halo, cap = StrokeCap.Round, pathEffect = effect))
        drawPath(shaft, colour, style = Stroke(w, cap = StrokeCap.Round, pathEffect = effect))
    }
    drawPath(head, colour)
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
