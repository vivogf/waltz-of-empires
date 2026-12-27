package io.github.ray.greatpowers.shared.map

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.ui.ResultMark
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Fixed retreat and failure colours, plus fallbacks for an unknown power. */
object ResultColors {
    val Move = Color(196, 32, 0)
    val SupportHold = Color(67, 206, 16)
    val SupportMove = Color(249, 249, 47)
    val Convoy = Color(4, 113, 160)
    val Retreat = Color(198, 39, 159)

    /** The cross of a failed order, drawn with a light outline. */
    val Cross = Color(200, 20, 20)
}

/** The shape of a result mark and its fallback [colour]. */
enum class ResultKind(val colour: Color) {
    Move(ResultColors.Move),
    Retreat(ResultColors.Retreat),
    SupportHold(ResultColors.SupportHold),
    SupportMove(ResultColors.SupportMove),
    Convoy(ResultColors.Convoy),
}

/** An arrowhead: its [tip], the unit [direction] it points in, its [length]; [open] for a failed move. */
@Immutable
data class ResultHead(val tip: Offset, val direction: Offset, val length: Float, val open: Boolean)

/**
 * The geometry of one drawn order of the turn results, in content pixels: the line through
 * [points] (start to end; the head's tip is the last point), its [head] (moves and retreats),
 * the [held] token of a support to hold, the [cross] of a failed order on its line, and for a support of a move or a
 * convoy the [join] on the line of the move it serves. [index] is the order's place in
 * [ResultsLayer.marks]. A later touch selection hit-tests these.
 */
@Immutable
data class ResultShape(
    val index: Int,
    val kind: ResultKind,
    val points: List<Offset>,
    val head: ResultHead?,
    val cross: Offset?,
    val join: Offset?,
    val failed: Boolean,
    /** A convoy that carried no army: drawn faint, with no cross. */
    val unused: Boolean = false,
    /** The [cross]'s size, a share of the full one: smaller on a line too short for it beside its head. */
    val crossSize: Float = 1f,
    /** The centre of the held unit's ring, including a unit displaced to a separate disc. */
    val held: Offset? = null,
    /** The anchor on the dotted link, kept off the army's shaft on long links. */
    val convoyIcon: Offset? = null,
    /** The held token's supply badge clips its support ring. Zero for an unbadged unit. */
    val heldBadgeRadius: Float = 0f,
    /** A short line joins a detached cut cross to this point on the support ring. */
    val holdCutRim: Offset? = null,
    /** A scale used only when the convoy cannot fit a full-size sign near its fleet. */
    val convoyIconScale: Float = 1f,
)

internal const val HOLD_RING_RADIUS = 0.7125f
internal const val CONVOY_ICON_RADIUS = 3.5f

/** Leave room for the army's arrow. On a very short link the fleet wears its own sign. */
internal fun convoyIconAt(
    points: List<Offset>, width: Float, fleet: Offset, token: Float, clear: (Offset) -> Boolean = { true },
): Offset {
    val span = length(points)
    val radius = width * CONVOY_ICON_RADIUS
    if (span > 2f * radius) {
        // Keep even a long convoy link's sign near its own fleet, independent of the view.
        fun nearFleet(at: Offset) = (at - fleet).getDistanceSquared() <= 4f * token * token && clear(at)
        val inset = minOf(span / 2f, radius + width * 2.4f)
        val near = pointAt(points, 1f - inset / span)
        if (nearFleet(near)) return near
        val far = pointAt(points, inset / span)
        if (nearFleet(far)) return far
    }
    // Fleets at sea have no supply badge. Put a small anchor on the free side of their rim.
    val out = unit(fleet - points.last()) * maxOf(token * 0.56f, token * 0.28f + radius)
    for (k in listOf(0, 1, -1, 2, -2, 3, -3)) {
        val at = fleet + turn(out, k * (PI / 4.0).toFloat())
        if (clear(at)) return at
    }
    return fleet + out
}

/** Gap between a line's start and the place its unit left, in token widths. */
private const val START_GAP = 0.6f

/**
 * Radii of the round pieces lines keep clear of, in token widths: a token; a token on a centre
 * (the room of the old ring around it, [PieceSizes.RING_OUTER]: the lines were tuned to it); a
 * dislodged or destroyed token's disc; an empty centre's dot. A token on a centre also carries
 * the centre's badge ([scBadgeCentre], [scBadgeRadius]), a piece of its own: it sticks out of
 * that room at the bottom left.
 */
private const val UNIT_R = 0.5f
private const val RING_R = PieceSizes.RING_OUTER / 2f
private const val DISC_R = PieceSizes.DISLODGED_RADIUS + PieceSizes.DISLODGED_STROKE / 2f
private const val DOT_R = PieceSizes.MARK_DP / PieceSizes.TOKEN_DP * PieceSizes.MARK_OWN

/** Room between a head's tip and the edge of the piece it points at, in token widths: wanted, and the least kept. */
private const val TIP_ROOM = 0.2f
private const val LEAST_ROOM = 0.08f

/** Gap at a province with neither a token nor a dot, in token widths. */
private const val BARE_GAP = 0.15f

/** Room between a line's start, a head or a cross and any other piece, in token widths. */
private const val START_ROOM = 0.1f
private const val CLEAR_ROOM = 0.05f

/** Room a line keeps from a piece it passes, in token widths. */
private const val PASS_ROOM = 0.1f

/** Where several moves arrive at one province, each head's tip stays this many head lengths from its centre (wanted, least). */
private const val GROUP_GAP = 1.4f
private const val GROUP_LEAST = 1.2f

/** Head lengths tried, as shares of the full one, where a full head has no room. */
private val HEAD_SHARES = floatArrayOf(1f, 0.7f, 0.5f)
private val CONTACT_HEAD_SHARES = HEAD_SHARES + floatArrayOf(0.35f, 0.25f)
private fun contactAngles(limit: Int) = listOf(0f) + (5..limit step 5).flatMap { listOf(it.toFloat(), -it.toFloat()) }
private val CONTACT_ANGLES = contactAngles(90)
private val RETREAT_FLANK_HEADS = floatArrayOf(0.7f, 0.5f, 0.35f)
private val RETREAT_FLANK_ANGLES = floatArrayOf(30f, -30f, 45f, -45f, 60f, -60f, 75f, -75f, 85f, -85f)
private val RETREAT_WIDE_ANGLES = floatArrayOf(60f, -60f, 75f, -75f, 85f, -85f, 100f, -100f)
private val RETREAT_DIAGONAL_SKEW = floatArrayOf(40f, 45f, 50f, 55f)
private val RETREAT_EXIT_SWEEP = floatArrayOf(15f, 30f, 45f, 60f, 75f)
private val RETREAT_ENTRY_SKEW = floatArrayOf(15f, 25f, 30f, 40f, 45f, 50f, 55f)
private val HEAD_ON_CONTACT_ANGLES = contactAngles(180)
private val CONTACT_TURNS = listOf(0f, 15f, -15f, 30f, -30f)

/** A line shows at least this many head lengths of itself, or only its head. */
private const val LINE_OVER_HEAD = 1.25f

/** A head's length and a cross's reach from its centre, in line widths. */
private const val HEAD_LENGTH = 4f
private const val CROSS_REACH = 2.6f

/** The drawn cross of a failed order: its arms reach this far along both axes, its red stroke is this wide, in line widths. */
internal const val CROSS_ARM = 1.8f
internal const val CROSS_STROKE = 1.1f

/** Half the side of the square a full cross covers, in line widths: its arms and half its ink rim (red, a light outline one line wide, two edges of 0.3 line). */
private const val CROSS_HALF = CROSS_ARM + (CROSS_STROKE + 1f + 0.6f) / 2f

/** Sizes tried, shares of the full one, for a cross that finds no room beside its head at full size. */
private val CROSS_SIZES = listOf(1f, 0.85f, 0.7f, 0.6f, 0.5f, 0.4f)

/** Shares of its length a failed line's head keeps, in turn, when even the smallest cross finds no room beside it. */
private val HEAD_CUTS = listOf(1f, 0.8f, 0.6f, 0.45f)

/** Places behind a line's start (token widths) a cross takes when the line has no room for it. */
private val CROSS_BEHIND = listOf(0.05f, 0.1f, 0.15f, 0.2f)

/** Line left in sight between a cross and the head of its line, in line widths. */
private const val CROSS_HEAD_ROOM = 1f

/** Then the line turns its arrival, in these steps, to find room for its head. */
private val TURN_STEPS_DEG = listOf(0f, 15f, -15f, 30f, -30f, 45f, -45f, 60f, -60f, 75f, -75f, 90f, -90f)
private val FINE_TURNS = TURN_STEPS_DEG + (1..90).filter { it % 15 != 0 }.flatMap { listOf(it.toFloat(), -it.toFloat()) }

/** The bend of a head-to-head move: the control point's offset in line lengths (mid-line offset is half that). */
private const val HEAD_ON_BEND = 0.255f

/** Bends tried, in order, when a straight line runs over another piece. */
private val CLEAR_BENDS = listOf(0f, 0.14f, -0.14f, 0.24f, -0.24f, 0.34f, -0.34f)

/** Both order entry and results draw the same two opposing arcs. */
internal fun headOnControl(a: Offset, b: Offset): Offset = control(a, b, HEAD_ON_BEND)

/**
 * Put each arc on its supporters' side of the board if that avoids more crossings.
 * Both orders use the same base anchors for this choice, even on different coasts.
 * Reversing the pair swaps the sides and the supporters, keeping the same bend.
 */
internal fun MapModel.reverseArcs(from: String, to: String, orders: List<List<String>>): Boolean {
    if (orders.size < 3) return false
    val a = unitAnchor(from) ?: return false
    val b = unitAnchor(to) ?: return false
    var votes = 0
    for (order in orders) {
        if (order.size < 4 || order[1] != "Support") continue
        val src = base(order[2])
        val dst = base(order[3])
        val side = when {
            src == from && dst == to -> 1
            src == to && dst == from -> -1
            else -> continue
        }
        val unit = unitAnchor(order[0]) ?: continue
        val offset = cross(a, b, unit)
        if (offset != 0f) votes += if (offset > 0f) side else -side
    }
    return votes < 0
}

/** Bends tried, in order, when a support's or convoy's straight line runs along a move. */
private val HELPER_BENDS = listOf(0f, 0.2f, -0.2f, 0.32f, -0.32f, 0.45f, -0.45f, 0.6f, -0.6f)
private val COMPACT_BENDS = HELPER_BENDS + listOf(0.8f, -0.8f, 1f, -1f)

/** A support or convoy line meets its move at least this steeply, in degrees, and keeps this far from other moves, in token widths. */
private const val MEET_DEG = 40f
private const val ALONG_ROOM = 0.4f

/** Moves into one province arrive at least this far apart, in degrees. */
private const val MIN_ARRIVAL_DEG = 50f

/** Where along its line a failed move's cross stands (share of the line's length): the first of these places clear of every piece. */
private val MOVE_CROSS_TRIES = listOf(0.31f, 0.28f, 0.34f, 0.25f, 0.37f, 0.22f, 0.4f, 0.45f, 0.5f, 0.55f, 0.6f, 0.18f, 0.15f, 0.1f, 0.05f, 0f)

/** Where along its line a failed support's or convoy's cross stands: the first of these places clear of every piece. */
private val HELPER_CROSS_TRIES = listOf(0.5f, 0.45f, 0.55f, 0.4f, 0.6f, 0.35f, 0.65f, 0.3f, 0.7f, 0.2f, 0.1f, 0f)

/** Where a support joins the line of the move it supports (the first, else the others where it reads better); a convoy joins at the point nearest its fleet, within these shares. */
private val SUPPORT_JOINS = listOf(0.56f, 0.48f, 0.64f)
private const val CONVOY_JOIN_MIN = 0.15f
private const val CONVOY_JOIN_MAX = 0.85f

/** Segments of a sampled curve. */
private const val CURVE_STEPS = 32

/** Places tried for a destroyed unit: distances from its province's anchor (token widths) and turns from its dislodged side (degrees). */
private val DESTROYED_REACH = listOf(0.72f, 0.95f, 1.2f, 1.45f, 1.7f, 2f, 2.4f)
private val DESTROYED_TURNS = listOf(0f, 30f, -30f, 60f, -60f, 90f, -90f, 120f, -120f, 150f, -150f, 180f)

private fun base(node: String) = node.substringBefore('/')

/**
 * A round piece the map draws under the results ([at], radius [r], content px): lines, heads and
 * crosses keep clear of it. Its [body] is what the map draws there: a token on a centre keeps the
 * room of the old ring, but its body is the token.
 */
private class Piece(
    val at: Offset, val r: Float, val body: Float = r, val ink: Float = body,
    /** Outer visible radius of an empty centre, including any ownership ring. */
    val dotRadius: Float = 0f,
)

/**
 * A move line before sampling: a quadratic from [start] through control [c] to the head's tip
 * [b]. It comes into its [target] bent by [bend] (see [control]), or, once turned, straight
 * along [arrive] (the unit direction from the target back towards where it comes from).
 */
private class MovePlan(
    val index: Int,
    val from: String,
    val to: String,
    val start: Offset,
    val target: Offset,
    /** The piece at the target (none: an empty province with no centre). */
    val targetPiece: Piece?,
    var gap: Float,
    var least: Float,
    /** A head-to-head arc: its bend stays. */
    val fixed: Boolean,
    val bend: Float,
    /** For a completed move, touch the arriving token instead of clearing an absent ring. */
    val arriving: UnitDto? = null,
    /** Radius to the start of the stroke at a vacated origin. Keep normal clearance otherwise. */
    val departure: Float? = null,
) {
    var arrive: Offset? = null
    var b: Offset = target
    var c: Offset = control(start, target, bend)

    /** The direction the line comes into its target from. */
    val arrival: Offset get() = arrive ?: unit(control(start, target, bend) - target)
}

/**
 * The pieces of the board the results show: tokens (with the room of the old ring on a centre),
 * dislodged discs, empty centres' dots, and the badges of the centres under tokens (at the
 * token's bottom-left corner; the [human]'s own centres have the wider badge, as the map draws).
 * A centre that changed owner reaches to the outer edge of its ring ([changeRingOuter]) drawn
 * [w] wide, around its badge or its dot.
 */
private fun boardPieces(model: MapModel, layer: ResultsLayer, fit: Float, token: Float, w: Float, sc: Map<String, Offset>, human: String): MutableList<Piece> {
    val held = layer.units.mapTo(HashSet()) { base(it.province) }
    val changed = layer.centreChanges.mapTo(HashSet()) { it.province }
    val dot = token * PieceSizes.MARK_DP / PieceSizes.TOKEN_DP
    // Keep the pick order for coincident anchors. A held centre contributes its badge instead of a dot.
    val pieces = ArrayList<Piece>(layer.units.size + layer.retreating.size + sc.size)
    for (u in layer.units) {
        val at = model.unitAnchor(u.province) ?: continue
        val radius = token * if (base(u.province) in sc) RING_R else UNIT_R
        pieces += Piece(at * fit, radius, token * UNIT_R)
    }
    for (d in layer.retreating) {
        val at = dislodgedCenter(model, d.province, fit, token) ?: continue
        pieces += Piece(at, token * DISC_R)
    }
    for ((id, at) in sc) {
        if (id in held) continue
        // When an order would disappear, its line may cross the paper ring of a neutral
        // centre. Keep the central pip, all owner marks and all changed centres clear.
        val ring = if (id in changed) changeRingOuter(token * CHANGE_RING, w) else 0f
        val r = maxOf(token * DOT_R, ring)
        val own = human.isNotEmpty() && layer.centres[id] == human
        val visible = maxOf(if (own) dot * PieceSizes.MARK_OWN else dot, ring)
        val ink = if (id !in changed && layer.centres[id].isNullOrEmpty()) dot * MARK_DOT else r
        pieces += Piece(at * fit, r, ink = ink, dotRadius = visible)
    }
    for (u in layer.units) {
        val id = base(u.province)
        if (id !in sc) continue
        val at = model.unitAnchor(u.province) ?: continue
        val own = human.isNotEmpty() && layer.centres[id] == human
        val badge = scBadgeRadius(dot, own)
        val r = if (id in changed) changeRingOuter(changeRingRadius(badge, w), w) else badge
        pieces += Piece(scBadgeCentre(at * fit, token), r)
    }
    return pieces
}

/**
 * The lines of the turn results [layer] for a view where a map pixel is [fit] content pixels,
 * a unit token [token] content pixels wide and a line [w] wide. Everything comes from the map
 * data and the boards. A completed retreat from an occupied province can connect the two
 * visible tokens. Other lines start at the order's unit before the phase, including its
 * dislodged token. A successful move touches its arriving token on the chosen coast. Other
 * orders keep a gap at their target. No line starts, and no head or cross lies, on a token, the centre
 * badge of a token, a dislodged or destroyed unit or a dot: a head that has no room turns its
 * arrival, and a line with too little room between two tokens gets shorter, never its gaps. The
 * head's tip stays inside its target when clearance permits. A move into a unit that moved into it at the
 * same time bends to one side, so the two show as two arcs. Ordinary moves follow the line
 * joining the two anchors. Convoys can skirt a fleet and competing arrivals keep their
 * tips apart. Supports join the middle of
 * the move they serve, at an angle; a convoy joins its move at the point nearest its fleet.
 * Holds, builds and disbands are not lines and have no shape here. [human] picks the centres
 * whose badges are drawn wider (the own ring).
 */
fun planResults(model: MapModel, layer: ResultsLayer, fit: Float, token: Float, w: Float, human: String = ""): List<ResultShape> {
    val marks = layer.marks
    val beside = layer.retreatFrom.mapTo(HashSet(), ::base)
    // A move of a unit that was waiting, dislodged, when the phase began is a retreat; a unit
    // dislodged in this phase starts beside its province too, but its move was an ordinary one.
    val retreats = layer.startBeside.mapTo(HashSet(), ::base)
    val after = layer.units.associateBy { base(it.province) }
    val waiting = layer.retreating.associateBy { base(it.province) }
    val sc = model.scAnchors()
    fun anchor(node: String): Offset? = model.unitAnchor(node)?.let { it * fit }
    val pieces = boardPieces(model, layer, fit, token, w, sc, human)
    for ((_, at) in destroyedPlaces(model, layer, fit, token, w, human)) pieces += Piece(at, token * DISC_R)
    val head = w * HEAD_LENGTH
    val visible = pieces.map { if (it.dotRadius > 0f) Piece(it.at, it.dotRadius, dotRadius = it.dotRadius) else it }

    /** Where the unit of [node] stood before the phase. */
    fun source(node: String): Offset? =
        if (base(node) in beside) dislodgedCenter(model, layer.retreating.firstOrNull { base(it.province) == base(node) }?.province ?: node, fit, token) ?: anchor(node)
        else anchor(node)

    /** The point a line into [node] aims at, and the piece there. */
    fun target(node: String): Pair<Offset, Piece?>? {
        val p = base(node)
        after[p]?.let { u -> val at = anchor(u.province) ?: return null; return at to pieces.firstOrNull { it.at == at } }
        if ('/' !in node) sc[p]?.let { val at = it * fit; return at to pieces.firstOrNull { q -> q.at == at } }
        return (anchor(node) ?: return null) to null
    }

    /** The pieces a line from [s] must not run over or start on, the one at [s] (its own unit) aside. */
    fun others(s: Offset, vararg skip: Piece?) = pieces.filter { q -> q.at != s && skip.none { it === q } }

    // Moves and retreats.
    val moves = ArrayList<MovePlan>()
    marks.forEachIndexed { i, m ->
        val o = m.order
        if (!isMove(o.getOrNull(1))) return@forEachIndexed
        val dest = o.getOrNull(2) ?: return@forEachIndexed
        val s = source(o[0]) ?: return@forEachIndexed
        val (t, piece) = target(dest) ?: return@forEachIndexed
        // A successful arrival points to the token itself. Its centre badge is a separate
        // obstacle, so no invisible ring needs to push the head back into the source province.
        val arriving = if (m.failed) null else after[base(dest)]
        val from = base(o[0])
        val departure = if (arriving != null && from !in beside && from !in after) {
            // Start on the rim of the empty dot, or right at a vacated province
            // anchor when it has no dot. The stroke ends in a round cap.
            val dot = pieces.firstOrNull { it.at == s && it.dotRadius > 0f }
            if (dot == null) 0f else dot.dotRadius + resultLineWidth(w, m.own) * 0.5f
        } else null
        val radius = piece?.let { if (arriving != null) it.body else it.r }
        val gap = radius?.let { it + token * TIP_ROOM } ?: (token * BARE_GAP)
        val least = radius?.let { it + token * LEAST_ROOM } ?: (token * BARE_GAP * 0.5f)
        val headOn = marks.any { n -> n !== m && isMove(n.order.getOrNull(1)) && n.order.size > 2 && base(n.order[0]) == base(dest) && base(n.order[2]) == base(o[0]) }
        val convoy = marks.any { it.order.getOrNull(1) == "Convoy" && it.order.size > 3 && base(it.order[2]) == from && base(it.order[3]) == base(dest) }
        val bend = when {
            headOn -> if (marks.size > 2 && model.reverseArcs(from, base(dest), marks.map { it.order })) -HEAD_ON_BEND else HEAD_ON_BEND
            convoy -> CLEAR_BENDS.firstOrNull { b ->
                passes(quadratic(s, control(s, t, b), t), s, t, gap, others(s, piece), token)
            } ?: 0f
            else -> 0f
        }
        moves += MovePlan(i, from, base(dest), s, t, piece, gap, least, headOn, bend, arriving, departure)
    }
    // Moves into one province come in from different sides, their heads apart.
    for (group in moves.groupBy { it.to }.values) {
        if (group.size < 2) continue
        spreadArrivals(group)
        for (mv in group) {
            mv.gap = maxOf(mv.gap, head * GROUP_GAP)
            mv.least = maxOf(mv.least, head * GROUP_LEAST)
        }
    }
    val shapes = HashMap<Int, ResultShape>()
    val gap = w * (0.5f + EDGE_SHARE)
    fun occupiedRetreat(mv: MovePlan, requireInside: Boolean, repair: Boolean = false): ResultShape? {
        val from = after[mv.from] ?: return null
        val to = mv.arriving ?: return null
        val start = anchor(from.province) ?: return null
        val axis = mv.target - start
        val span = axis.getDistance()
        if (span <= 0f) return null
        val dir = axis / span
        val edge = w * EDGE_SHARE
        val width = resultLineWidth(w, marks[mv.index].own)
        val cap = width / 2f + edge
        val fromBadge = if (mv.from in sc) scBadgeCentre(start, token) else null
        val toBadge = if (mv.to in sc) scBadgeCentre(mv.target, token) else null
        val sourceBadge = pieces.firstOrNull { it.at == fromBadge }
        val targetBadge = pieces.firstOrNull { it.at == toBadge }
        fun exitGap(out: Offset) = maxOf(
            tokenEdge(from.type == "Fleet", token, out) + cap,
            sourceBadge?.let { badgeGap(it.at - start, out, it.r + cap, 0f) } ?: 0f,
        )
        fun tailAt(degrees: Float): Offset {
            val out = turn(dir, degrees * DEG)
            return start + out * exitGap(out)
        }
        val source = exitGap(dir)
        val target = tokenEdge(to.type == "Fleet", token, -dir)
        val room = span - source - target
        val origin = start + dir * source
        val others = pieces.filter { it.at != start && it !== mv.targetPiece }
        fun touchesToken(points: List<Offset>, at: Offset, fleet: Boolean, padding: Float): Boolean {
            for (i in 1..points.lastIndex) {
                val step = (points[i] - points[i - 1]) / 16f
                for (j in 0..16) {
                    val d = points[i - 1] + step * j.toFloat() - at
                    if (d.getDistance() < tokenEdge(fleet, token, unit(d)) + padding) return true
                }
            }
            return false
        }
        val needsFullClearance = repair || !requireInside
        fun landingGap(landing: Offset, length: Float) = maxOf(
            tokenEdge(to.type == "Fleet", token, -landing),
            targetBadge?.let { badgeGap(it.at - mv.target, -landing, it.r + edge, length) } ?: 0f,
        )
        fun tryEnd(
            ray: Offset, share: Float, turned: Boolean, tail: Offset = origin, landing: Offset = ray,
            checkedGap: Float = Float.NaN,
        ): ResultShape? {
            val length = if (turned) head * share else minOf(head * share, maxOf(head * 0.25f, room / 3.25f))
            if (length < head * 0.25f) return null
            val end = if (checkedGap.isNaN()) landingGap(landing, length) else checkedGap
            val stroke = span - source - end
            if (!turned && stroke < length * 1.6f) return null
            val tip = mv.target - landing * end
            if (requireInside && checkedGap.isNaN() && model.provinceAt(tip / fit) != mv.to) return null
            if (needsFullClearance && length < head * 0.35f) return null
            if (shapes.values.any { (tip - it.head!!.tip).getDistanceSquared() < gap * gap }) return null
            val displacement = tip - tail
            val chord = displacement.getDistance()
            val forward = displacement.x * dir.x + displacement.y * dir.y
            if (turned && (forward <= 0f || chord < length * 1.6f || (share > 0.25f && chord < length * 2.8f))) return null
            val control = when {
                tail != origin -> tip - ray * maxOf(length * 1.7f, token * 0.8f)
                turned -> tip - ray * minOf(chord * 0.45f, forward * 0.8f)
                else -> (tail + tip) * 0.5f
            }
            val arrow = ResultHead(tip, ray, length, open = false)
            val wings = retreatWings(tip, ray, length, if (turned) chord else stroke)
            val triangle = headTriangle(arrow)
            val wingRadius = minOf(width * 1.1f, length * 0.325f)
            if (needsFullClearance && distanceToLine(tail, wings) < wingRadius + cap + w) return null
            if (repair && touchesConvoyHead(tail, edge + cap + w, triangle)) return null
            if (touchesToken(wings, start, from.type == "Fleet", wingRadius) ||
                touchesToken(wings, mv.target, to.type == "Fleet", wingRadius)) return null
            if (turned && (touchesToken(triangle + tip, start, from.type == "Fleet", edge) ||
                    touchesToken(triangle + tip, mv.target, to.type == "Fleet", -0.002f))) return null
            val geometry = when {
                landing != ray -> {
                    // Keep the final approach straight under the chevron while the
                    // earlier curve bends round the occupied part of the coast.
                    val join = tip - ray * (length * 1.8f)
                    val bend = join - ray * minOf(length * 0.55f, chord * 0.16f)
                    quadratic(tail, bend, join) + tip
                }
                turned -> quadratic(tail, control, tip)
                else -> listOf(tail, tip)
            }
            val shaft = when {
                needsFullClearance || tail != origin -> trimEnd(geometry, retreatShaftCut(length, cap))
                turned -> geometry
                else -> listOf(tail, tip - ray * (length * 0.6f))
            }
            if (turned && touchesToken(shaft, start, from.type == "Fleet", cap - 0.002f)) return null
            if ((needsFullClearance || tail != origin) && touchesToken(shaft, mv.target, to.type == "Fleet", cap - 0.002f)) return null
            if (others.any {
                distanceToLine(it.at, shaft) < it.ink + cap - 0.001f ||
                    touchesConvoyHead(it.at, (if (it.dotRadius > 0f) it.ink else it.r) + edge - 0.001f, triangle) ||
                    distanceToLine(it.at, wings) < it.ink + wingRadius - 0.001f
                }) return null
            mv.b = tip
            mv.c = control
            return ResultShape(mv.index, ResultKind.Retreat, geometry, arrow, null, null, false)
        }
        if (repair) {
            // A detached fallback can leave from one flank and arrive at a different angle.
            // Keep the same-side approach and a visible run before the head and chevron.
            for (degrees in RETREAT_WIDE_ANGLES) {
                val tail = tailAt(degrees)
                for (angle in 20..80 step 4) {
                    val ray = turn(dir, (if (degrees > 0f) -angle else angle) * DEG)
                    for (share in RETREAT_FLANK_HEADS) tryEnd(ray, share, turned = true, tail)?.let { return it }
                }
            }
            // A narrow coast can leave a usable rim only across the token. Approach that
            // rim diagonally and still place the full triangle and chevron outside the ink.
            for (angle in 91..145 step 2) for (sign in 1 downTo -1 step 2) {
                val landing = turn(dir, angle * sign * DEG)
                for (skew in RETREAT_DIAGONAL_SKEW) {
                    val approach = angle - skew
                    if (approach >= 88f) continue
                    val ray = turn(dir, approach * sign * DEG)
                    for (share in CONTACT_HEAD_SHARES)
                        tryEnd(ray, share, turned = true, landing = landing)?.let { return it }
                }
            }
            // Try the remaining flanks only for a rim point that is in the target.
            // Reuse each landing and each source contact across the possible headings.
            val tails = FloatArray(RETREAT_EXIT_SWEEP.size * 2)
            for (sign in 1 downTo -1 step 2) {
                for ((i, angle) in RETREAT_EXIT_SWEEP.withIndex()) {
                    val tail = tailAt(-angle * sign)
                    tails[2 * i] = tail.x
                    tails[2 * i + 1] = tail.y
                }
                for (angle in 86..132) {
                    val landing = turn(dir, angle * sign * DEG)
                    var previousGap = Float.NaN
                    var inside = false
                    for (share in CONTACT_HEAD_SHARES) {
                        if (share < .35f) continue
                        val end = landingGap(landing, head * share)
                        if (end != previousGap) {
                            previousGap = end
                            inside = model.provinceAt((mv.target - landing * end) / fit) == mv.to
                        }
                        if (!inside) continue
                        for (skew in RETREAT_ENTRY_SKEW) {
                            val approach = angle - skew
                            if (approach >= 88f) continue
                            val ray = turn(dir, approach * sign * DEG)
                            for (i in RETREAT_EXIT_SWEEP.indices) {
                                val tail = Offset(tails[2 * i], tails[2 * i + 1])
                                tryEnd(ray, share, turned = true, tail, landing, checkedGap = end)?.let { return it }
                            }
                        }
                    }
                }
            }
            return null
        }
        if (room > 0f) {
            for (share in CONTACT_HEAD_SHARES) tryEnd(dir, share, turned = false)?.let { return it }
            for (angle in CONTACT_ANGLES) {
                if (angle == 0f) continue
                val ray = turn(dir, angle * DEG)
                for (share in CONTACT_HEAD_SHARES) tryEnd(ray, share, turned = true)?.let { return it }
            }
        }
        // If the two tokens touch, connect their nearest clear flanks on the same side.
        // Do not draw a tiny head between them or point back into the origin.
        for (degrees in RETREAT_FLANK_ANGLES) {
            val ray = turn(dir, -degrees * DEG)
            val tail = tailAt(degrees)
            for (share in RETREAT_FLANK_HEADS) tryEnd(ray, share, true, tail)?.let { return it }
        }
        return null
    }

    fun planMove(mv: MovePlan): ResultShape {
        val siblings = moves.filter { it !== mv && it.to == mv.to }
        val completedRetreat = mv.from in retreats && mv.from !in waiting && !mv.fixed &&
            siblings.isEmpty() && mv.from in after && mv.arriving != null
        if (completedRetreat) occupiedRetreat(mv, requireInside = true)?.let { return it }
        val spread = if (siblings.isEmpty()) 0f else minOf(MIN_ARRIVAL_DEG, 360f / (siblings.size + 1)) * DEG
        val directions = siblings.map { unit(it.c - it.b) }
        val obstacles = if (mv.arriving == null || siblings.isNotEmpty()) pieces else visible
        val straight = mv.departure != null && mv.bend == 0f && siblings.isEmpty()
        val directLength = if (straight) straightEnd(mv, obstacles, token, head) else null
        var fitted = directLength ?: fitEnd(model, fit, mv, head, obstacles, token, directions, spread)
        // Neighbouring destinations can still have overlapping tips at low zoom.
        // Only search a finer set of angles if a tap could pick an earlier move.
        if (shapes.values.any { (mv.b - it.head!!.tip).getDistanceSquared() < gap * gap }) {
            fitted = fitEnd(model, fit, mv, head, obstacles, token, directions, spread,
                earlier = shapes.values, tipGap = gap)
        }
        val occupied = after[mv.to]
        var pathObstacles = obstacles
        val crowded = (mv.target - mv.start).getDistance() < mv.gap + token * START_GAP
        if (occupied != null && crowded) {
            // A helper and its move are fitted as a pair below.
            val unassisted = straight && marks.none {
                val order = it.order
                order.size >= 4 && (order[1] == "Support" || order[1] == "Convoy") &&
                    base(order[2]) == mv.from && base(order[3]) == mv.to
            }
            val outside = model.provinceAt(mv.b / fit) != mv.to
            val covered = unassisted && !outside && directLength != null && mv.to in sc &&
                obstacles.firstOrNull { it.at == scBadgeCentre(mv.target, token) }?.let {
                    headRoom(mv.b, unit(mv.b - mv.c), fitted, listOf(it)) < 0f
                } == true
            if (outside || covered) {
                // Allow contact with the token, respecting the actual badge and centre ink.
                val painted = obstacles.map { if (it === mv.targetPiece) it else Piece(it.at, it.ink, dotRadius = it.dotRadius) }
                val previous = mv.b
                val contact = fitEnd(model, fit, mv, head, painted, token, directions, spread,
                    earlier = shapes.values, tipGap = gap, touching = occupied, unassisted = unassisted)
                if (mv.b != previous) {
                    fitted = contact
                    pathObstacles = painted
                }
            }
        }
        // A fleet can cover an entire island. If the fallback tip also misses the land,
        // connect the visible tokens instead of leaving a gap at both ends.
        if (completedRetreat && model.provinceAt(mv.b / fit) != mv.to) {
            occupiedRetreat(mv, requireInside = false)?.let { return it }
        }
        val m = marks[mv.index]
        val pts = trimStart(mv.start, mv.c, mv.b, pathObstacles, token, fitted, mv.departure)
        val kind = if (mv.from in retreats) ResultKind.Retreat else ResultKind.Move
        val full = ResultHead(mv.b, unit(mv.b - mv.c), headLength(pts, fitted, w), open = m.failed)
        // Retry only a detached retreat whose head and entire path point back at the holder.
        if (completedRetreat && !m.failed && (full.tip - pts.first()).getDistance() < head * 1.6f &&
            model.provinceAt(full.tip / fit) == mv.to) {
            val start = anchor(after.getValue(mv.from).province)
            if (start != null) {
                val axis = unit(mv.target - start)
                val chord = full.tip - pts.first()
                if (axis.x * full.direction.x + axis.y * full.direction.y <= 0f &&
                    axis.x * chord.x + axis.y * chord.y <= 0f) {
                    occupiedRetreat(mv, requireInside = true, repair = true)?.let { return it }
                }
            }
        }
        val (h, cross) = if (m.failed) {
            val cutsSupport = marks.any { it.result == "supportCut" && it.order.getOrNull(1) == "Support" && base(it.order[0]) == mv.to }
            crossBeside(pts, full, MOVE_CROSS_TRIES, pieces, w, token, cutsSupport)
        } else full to null
        return ResultShape(mv.index, kind, pts, h, cross?.first, null, m.failed, crossSize = cross?.second ?: 1f)
    }
    for (mv in moves) {
        val current = planMove(mv)
        // A narrow destination can leave no second landing for the new tip.
        // Try moving the earlier arrow once while holding this one still.
        val close = shapes.values.firstOrNull { (mv.b - it.head!!.tip).getDistanceSquared() < gap * gap }
        shapes[mv.index] = current
        if (close != null) {
            val other = moves.first { it.index == close.index }
            shapes.remove(close.index)
            val b = other.b
            val c = other.c
            val revised = planMove(other)
            if (shapes.values.none { (other.b - it.head!!.tip).getDistanceSquared() < gap * gap }) {
                shapes[other.index] = revised
            } else {
                other.b = b
                other.c = c
                shapes[other.index] = close
            }
        }
    }
    val drawn = moves.map { shapes.getValue(it.index).points }.toMutableList()

    /** The straight route a missing move [from] → [to] would take. */
    fun impliedMove(from: String, to: String): List<Offset>? {
        val a = source(from) ?: return null
        val (t, piece) = target(to) ?: return null
        val gap = piece?.let { it.r + token * TIP_ROOM } ?: (token * BARE_GAP)
        // With nearby ports the two gaps can exhaust the whole route. Their ends
        // must never swap sides or run past the ports on the undrawn move.
        val start = token * START_GAP
        val span = (t - a).getDistance()
        if (span <= start + gap) {
            val mid = a + (t - a) * (start / (start + gap))
            return listOf(mid, mid)
        }
        return listOf(along(a, t, start), along(t, a, gap))
    }

    // Supports and convoys.
    marks.forEachIndexed { i, m ->
        val o = m.order
        val type = o.getOrNull(1)
        if ((type != "Support" && type != "Convoy") || o.size < 4) return@forEachIndexed
        val s = source(o[0]) ?: return@forEachIndexed
        val unused = m.result == "convoyUnused"
        if (type == "Support" && base(o[2]) == base(o[3])) {
            // Use the actual held token for the ring, including a split coast or a dislodged unit.
            val held = waiting[base(o[2])]?.let { dislodgedCenter(model, it.province, fit, token) }
                ?: after[base(o[2])]?.let { anchor(it.province) } ?: anchor(o[2]) ?: return@forEachIndexed
            val radius = token * HOLD_RING_RADIUS
            val end = held + unit(s - held) * radius
            val pts = trimStart(s, (s + end) / 2f, end, pieces, token, 0f)
            val cross = if (!m.failed) null else {
                crossOn(pts, null, HELPER_CROSS_TRIES, pieces, w, token)
                    ?: holdCutOnRing(held, s, radius, pieces, w)
            }
            val linked = if (m.failed && cross == null) holdCutBesideRing(held, s, radius, pieces, w) else null
            val badge = pieces.firstOrNull { it.at == scBadgeCentre(held, token) }
            shapes[i] = ResultShape(i, ResultKind.SupportHold, pts, null, cross?.first ?: linked?.first, null,
                m.failed, crossSize = cross?.second ?: if (linked == null) 1f else CROSS_SIZES.last(),
                held = held, heldBadgeRadius = badge?.r ?: 0f, holdCutRim = linked?.second)
            return@forEachIndexed
        }
        val route = moves.firstOrNull { it.from == base(o[2]) && it.to == base(o[3]) }
        val served = route?.let { shapes.getValue(it.index) }
        val move = served?.points ?: impliedMove(o[2], o[3]) ?: return@forEachIndexed
        val width = resultLineWidth(w, m.own)
        val radius = width * (if (m.failed) 1.45f else 1.1f) + w * EDGE_SHARE
        // Keep the dot on the shaft even when the arrowhead fills most of the route.
        val limit = served?.head?.let {
            val reserve = if (type == "Convoy") it.length + w else minOf(it.length, w * 2f) + w * 0.5f
            1f - (reserve + radius) / length(move).coerceAtLeast(0.001f)
        } ?: 1f
        val preferred = SUPPORT_JOINS.first()
        val joinLimit = limit.coerceAtLeast(0.46f)
        val openHead = served?.head?.takeIf { it.open }
        val exposedShaftJoin = if (type == "Support" && !m.failed && openHead != null && joinLimit < preferred &&
            (pointAt(move, joinLimit) - move.first()).getDistance() <= radius + w) {
            val normal = pointAt(move, preferred)
            val tip = openHead.tip
            val ink = w * (0.5f + EDGE_SHARE)
            // Recover a short shaft when the normal dot leaves the tip clear.
            normal.takeIf { at ->
                (at - tip).getDistance() >= radius + ink &&
                    pieces.none { (at - it.at).getDistance() < it.ink + radius }
            }
        } else null
        val joins = if (type == "Convoy") {
            listOf(convoyJoin(move, s, pieces, token, width, limit.coerceIn(0.37f, CONVOY_JOIN_MAX)))
        } else (listOfNotNull(exposedShaftJoin) + SUPPORT_JOINS.map { pointAt(move, minOf(it, joinLimit)) }).distinct()
        // Each quadratic stays in the convex hull of its three points. One disc
        // encloses all joins and both extreme controls, including the short trim stub.
        val bendLimit = HELPER_BENDS.maxOf { abs(it) }
        val reach = joins.maxOf { at ->
            maxOf((at - s).getDistance(), (control(s, at, bendLimit) - s).getDistance(),
                (control(s, at, -bendLimit) - s).getDistance())
        } + token * maxOf(START_ROOM, PASS_ROOM) + 0.1f
        val near = pieces.filter { (it.at - s).getDistance() <= reach + it.r }
        val avoid = near.filter { it.at != s }
        val otherMoves = drawn.filter { it !== move }
        // The straight line to the middle of the move, or the first bend or nearby join where it
        // meets the move steeply and runs clear of the other moves and the pieces.
        var best: List<Offset>? = null
        var join = joins.first()
        var bestScore = -1f
        search@ for (at in joins) {
            val tangent = tangentAt(move, at)
            for (bend in HELPER_BENDS) {
                val c = control(s, at, bend)
                val pts = trimStart(s, c, at, near, token, 0f)
                val score = helperScore(pts, c, at, tangent, otherMoves, move, avoid, token)
                if (score > bestScore) { best = pts; join = at; bestScore = score }
                if (score >= 3.5f) break@search
            }
        }
        val pts = best ?: return@forEachIndexed
        var chosen = pts
        // A trimmed support line shorter than one dash and gap of its drawn width (the player's
        // own support line is wider) is effectively invisible; helperScore can prefer such a stub
        // because a one-segment path has no middle samples in its scored range (so it reads as
        // apart and clear). Pick a visible existing candidate on the same move that clears the
        // pieces, leaving normal long lines to the loop above and convoys and support-holds untouched.
        if (type == "Support") {
            val minSpan = supportDashSpan(resultLineWidth(w, m.own))
            if (length(chosen) < minSpan) {
                var visible: List<Offset>? = null
                var visibleJoin = join
                var visibleScore = Float.NEGATIVE_INFINITY
                for (at in joins) {
                    val tangent = tangentAt(move, at)
                    for (bend in HELPER_BENDS) {
                        val c = control(s, at, bend)
                        val alt = trimStart(s, c, at, near, token, 0f)
                        if (length(alt) < minSpan) continue
                        if (!helperClears(alt, avoid, token)) continue
                        val score = helperScore(alt, c, at, tangent, otherMoves, move, avoid, token)
                        // Clears the pieces and meets the move steeply or keeps apart from it.
                        if (score >= 2.5f && score > visibleScore) {
                            visible = alt
                            visibleJoin = at
                            visibleScore = score
                        }
                    }
                }
                visible?.let {
                    chosen = it
                    join = visibleJoin
                }
            }
        }
        var compact = false
        // A single support and a short successful move can hide each other between
        // tokens. Try them together before accepting a dot or an ambiguous join.
        if (type == "Support" && (length(chosen) < w || length(move) < w * 2f ||
                (length(chosen) < supportDashSpan(w) && otherMoves.any { distanceToLine(join, it) <= w }))) {
            val mv = route
            if (mv != null && !mv.fixed && !marks[mv.index].failed && mv.from !in retreats &&
                moves.none { it !== mv && it.to == mv.to } &&
                marks.count { it.order.size >= 4 && base(it.order[2]) == mv.from && base(it.order[3]) == mv.to } == 1) {
                val wasInside = model.provinceAt(mv.b / fit) == mv.to
                val pair = compactPair(mv, s, otherMoves, pieces, token, w, width, m.failed) { tip ->
                    !wasInside || model.provinceAt(tip / fit) == mv.to
                } ?: if (m.result == "supportCut" && length(chosen) < supportDashSpan(width)) {
                    straightCutPair(mv, s, otherMoves, pieces, token, w, width) { tip ->
                        val province = model.provinceAt(tip / fit)
                        province == mv.from || province == mv.to
                    }
                } else null
                if (pair != null) {
                    val (line, link) = pair
                    val h = ResultHead(line.last(), unit(line.last() - line.first()), headLength(line, head, w), open = false)
                    shapes[mv.index] = shapes.getValue(mv.index).copy(points = line, head = h)
                    drawn[moves.indexOf(mv)] = line
                    chosen = link
                    join = link.last()
                    compact = true
                }
            }
        }
        if (served != null) {
            val current = shapes.getValue(served.index)
            shapes[served.index] = clearJoin(current, join, radius, pieces, token, w)
        }
        val kind = if (type == "Convoy") ResultKind.Convoy else ResultKind.SupportMove
        // With no place clear of the pieces, the smallest cross where the line has the most room
        // off every token: a cut support has no head to show it failed, so it always has a cross.
        val cross = when {
            !m.failed -> null
            compact -> {
                // Reserve space for the other failure marks and keep the join visible.
                val signs = shapes.values.mapNotNull { shape ->
                    shape.cross?.let { Piece(it, w * CROSS_REACH * shape.crossSize) }
                }
                val obstacles = pieces.map { Piece(it.at, it.ink) } + signs + Piece(join, w)
                roomiestOffBodies(chosen, obstacles)?.let { it to CROSS_SIZES.last() }
                    ?: roomiestOffBodies(chosen, pieces)?.let { it to CROSS_SIZES.last() }
            }
            else -> crossOn(chosen, null, HELPER_CROSS_TRIES, pieces, w, token)
                ?: roomiestOffBodies(chosen, pieces)?.let { it to CROSS_SIZES.last() }
        }
        val icon = if (kind == ResultKind.Convoy) {
            val radius = width * CONVOY_ICON_RADIUS
            convoyIconAt(chosen, width, s, token) { at ->
                (cross == null || (cross.first - at).getDistance() > radius + w * CROSS_REACH * cross.second) &&
                    (at - join).getDistance() > radius + width * 1.1f &&
                    pieces.none { it.at != s && (it.at - at).getDistance() < it.body + radius } &&
                    shapes.values.none { it.convoyIcon?.let { c -> (c - at).getDistance() < 2f * radius } == true }
            }
        } else null
        shapes[i] = ResultShape(i, kind, chosen, null, cross?.first, join, m.failed, unused, cross?.second ?: 1f, convoyIcon = icon)
    }
    val ordered = shapes.values.sortedBy { it.index }
    return clearConvoyIcons(ordered, pieces, model.width * fit, model.height * fit, token, w, marks, ::source)
}

private fun clearConvoyIcons(
    shapes: List<ResultShape>, pieces: List<Piece>, mapWidth: Float, mapHeight: Float,
    token: Float, w: Float, marks: List<ResultMark>, source: (String) -> Offset?,
): List<ResultShape> {
    val convoys = shapes.filter { it.convoyIcon != null }
    if (convoys.isEmpty()) return shapes
    fun radius(shape: ResultShape) =
        resultLineWidth(w, marks[shape.index].own) * CONVOY_ICON_RADIUS * shape.convoyIconScale
    val heads = shapes.mapNotNull { it.head }.map { headTriangle(it) }
    val retreats = shapes.filter { it.kind == ResultKind.Retreat }.map { it.retreatWings() }
    val signs = buildList {
        for (shape in shapes) {
            shape.cross?.let { add(Piece(it, w * CROSS_HALF * shape.crossSize * 1.4143f)) }
            val width = resultLineWidth(w, marks[shape.index].own)
            shape.join?.let { add(Piece(it, width * 1.5f)) }
            shape.held?.let { add(Piece(it, token * HOLD_RING_RADIUS + width * 0.39f + w * EDGE_SHARE)) }
        }
    }
    val fleets = convoys.associate { it.index to checkNotNull(source(marks[it.index].order[0])) }
    fun clear(at: Offset, r: Float, fleet: Offset): Boolean {
        val pad = 0.75f
        if (at.x !in r..(mapWidth - r) || at.y !in r..(mapHeight - r)) return false
        if ((at - fleet).getDistance() <= r + pad) return false
        if (pieces.any { it.at != fleet && (it.at - at).getDistance() < it.ink + r + pad }) return false
        if (signs.any { (it.at - at).getDistance() < it.r + r + pad }) return false
        val headGap = r + w * (0.5f + EDGE_SHARE) + pad
        if (heads.any { touchesConvoyHead(at, headGap, it) }) return false
        return retreats.none { distanceToLine(at, it) < headGap }
    }
    fun separate(at: Offset, r: Float, other: ResultShape): Boolean =
        other.convoyIcon?.let { (it - at).getDistance() >= r + radius(other) + 0.75f } ?: true
    val fitted = LinkedHashMap<Int, ResultShape>()
    for (shape in convoys) {
        val at = checkNotNull(shape.convoyIcon)
        val r = radius(shape)
        if (clear(at, r, fleets.getValue(shape.index)) &&
            convoys.all { it.index == shape.index || separate(at, r, it) }) fitted[shape.index] = shape
    }
    for (shape in convoys) {
        if (shape.index in fitted) continue
        val fleet = fleets.getValue(shape.index)
        val r = radius(shape)
        val (location, scale) = fitConvoyIconAt(checkNotNull(shape.convoyIcon), fleet, checkNotNull(shape.join), r, token, clear = { at, size ->
            clear(at, size, fleet) && fitted.values.all { separate(at, size, it) }
        }) { at, size ->
            var room = minOf(at.x, at.y, mapWidth - at.x, mapHeight - at.y)
            for (piece in pieces) if (piece.at != fleet) room = minOf(room, (piece.at - at).getDistance() - piece.ink)
            for (sign in signs) room = minOf(room, (sign.at - at).getDistance() - sign.r)
            for (other in fitted.values) other.convoyIcon?.let {
                room = minOf(room, (it - at).getDistance() - radius(other))
            }
            val headGap = size + w * (0.5f + EDGE_SHARE) + 0.75f
            if (heads.any { touchesConvoyHead(at, headGap, it) }) room -= token
            room
        }
        fitted[shape.index] = shape.copy(convoyIcon = location, convoyIconScale = scale)
    }
    return shapes.map { fitted[it.index] ?: it }
}

internal fun touchesConvoyHead(at: Offset, gap: Float, corners: List<Offset>): Boolean {
    val d = at - corners[0]
    val reach = (corners[1] - corners[0]).getDistance() + gap
    if (d.getDistanceSquared() > reach * reach) return false
    var left = false
    var right = false
    for (i in corners.indices) {
        val a = corners[i]
        val b = corners[(i + 1) % corners.size]
        val span = b - a
        val ray = at - a
        val side = span.x * ray.y - span.y * ray.x
        if (side < 0f) left = true else if (side > 0f) right = true
        if (distanceToLine(at, listOf(a, b)) < gap) return true
    }
    return !(left && right)
}

/** Position and scale for the same anchor at entry and after resolution. */
internal fun fitConvoyIconAt(
    before: Offset, fleet: Offset, join: Offset, fullRadius: Float, token: Float,
    clear: (Offset, Float) -> Boolean, room: ((Offset, Float) -> Float)? = null,
): Pair<Offset, Float> {
    val away = unit(fleet - join)
    val angles = listOf(0, 1, -1, 2, -2, 3, -3, 4, -4, 5, -5, 6, -6, 7, -7, 8)
    for (scale in listOf(1f, 0.85f, 0.7f, 0.55f, 0.4f)) {
        val r = fullRadius * scale
        if (clear(before, r)) return before to scale
        val rim = maxOf(token * 0.56f, token * 0.28f + r)
        for (extension in listOf(0f, 0.2f, 0.4f, 0.65f, 0.9f)) {
            val ray = away * (rim + token * extension)
            for (step in angles) {
                val at = fleet + turn(ray, step * (PI / 8.0).toFloat())
                if (clear(at, r)) return at to scale
            }
        }
    }
    // The coarse samples can miss the last narrow gap on a crowded shoreline.
    // Keep the same paint and tap clearance when fitting a smaller sign there.
    for (scale in listOf(0.4f, 0.32f)) {
        val r = fullRadius * scale
        if (r < 0.75f) continue
        val rim = maxOf(token * 0.56f, token * 0.28f + r)
        for (step in 0..14) {
            val ray = away * (rim + token * step / 10f)
            for (angle in -24 until 24) {
                val at = fleet + turn(ray, angle * (PI / 24.0).toFloat())
                if (clear(at, r)) return at to scale
            }
        }
    }
    // Keep a compact sign beside its fleet even on a completely crowded board.
    val scale = maxOf(0.32f, 0.75f / fullRadius).coerceAtMost(1f)
    val size = fullRadius * scale
    val rim = maxOf(token * 0.46f, size + 0.75f)
    val best = if (room == null) {
        fleet + away * rim
    } else {
        (-24 until 24).map { step ->
            fleet + turn(away * rim, step * (PI / 24.0).toFloat())
        }.maxBy { room(it, size) }
    }
    return best to scale
}

/** On a short move, shorten the head before losing its tip, and slide the cross toward the source. */
private fun clearJoin(
    move: ResultShape, at: Offset, radius: Float, pieces: List<Piece>, token: Float, w: Float,
): ResultShape {
    val head = move.head ?: return move
    val room = (at - head.tip).getDistance() - radius - w * 0.45f
    val length = minOf(head.length, maxOf(room, w * 2f))
    val h = if (length < head.length) head.copy(length = length) else head
    val cross = move.cross
    if (cross != null && (at - cross).getDistance() < radius + w * (CROSS_HALF * move.crossSize + 0.25f)) {
        val avoid = pieces + Piece(at, radius + w)
        val revised = crossOn(move.points, h, MOVE_CROSS_TRIES, avoid, w, token)
        if (revised != null) {
            val gap = (revised.first - at).getDistance() - radius - w * 0.45f
            val size = minOf(move.crossSize, revised.second, gap / (w * CROSS_HALF)).coerceAtLeast(CROSS_SIZES.last())
            return move.copy(head = h, cross = revised.first, crossSize = size)
        }
    }
    return if (h === head) move else move.copy(head = h)
}

/** Two touching units leave no dash for a cut. Mark the side of the ring nearest its helper. */
private fun holdCutOnRing(held: Offset, source: Offset, radius: Float, pieces: List<Piece>, w: Float): Pair<Offset, Float>? {
    val towards = unit(source - held) * radius
    val places = (0..12).flatMap { step ->
        val a = step * (PI / 12.0).toFloat()
        listOf(held + turn(towards, a), held + turn(towards, -a))
    }
    val small = CROSS_SIZES.last()
    val clear = places.firstOrNull { p -> pieces.all { (p - it.at).getDistance() >= it.body + w * CROSS_REACH * small } }
    val onRing = clear ?: places.firstOrNull { offBodies(it, pieces) }
    if (onRing != null) return onRing to small
    // Empty centres reserve more space than their pip paints. In a crowded ring,
    // test the cross's whole rectangle against the actual ink.
    val half = w * CROSS_HALF * small
    for (reach in listOf(radius, radius + w * 0.5f, radius + w)) {
        val spoke = unit(towards) * reach
        val fine = (0..36).flatMap { step ->
            val angle = step * (PI / 36.0).toFloat()
            listOf(held + turn(spoke, angle), held + turn(spoke, -angle))
        }
        val free = fine.firstOrNull { p ->
            pieces.all { piece ->
                val d = p - piece.at
                val x = (abs(d.x) - half).coerceAtLeast(0f)
                val y = (abs(d.y) - half).coerceAtLeast(0f)
                x * x + y * y >= piece.ink * piece.ink
            }
        }
        if (free != null) return free to small
    }
    return null
}

/** If the rim is too crowded, fit the complete cross and its short link together. */
private fun holdCutBesideRing(
    held: Offset, source: Offset, radius: Float, pieces: List<Piece>, w: Float,
): Pair<Offset, Offset>? {
    val size = CROSS_SIZES.last()
    val arm = w * CROSS_ARM * size
    val pen = w * (CROSS_HALF - CROSS_ARM) * size
    val down = Offset(arm, arm)
    val up = Offset(arm, -arm)
    val toward = unit(source - held)
    val reach = radius + w * 1.25f
    for (step in -36..36) {
        val spoke = turn(toward, step * (PI / 36.0).toFloat())
        val rim = held + spoke * radius
        val p = held + spoke * reach
        val link = listOf(rim, p)
        val first = listOf(p - down, p + down)
        val second = listOf(p - up, p + up)
        if (pieces.all {
            val gap = it.ink + pen
            distanceToLine(it.at, link) >= it.ink + w * 0.18f &&
                distanceToLine(it.at, first) >= gap && distanceToLine(it.at, second) >= gap
        }) return p to rim
    }
    return null
}

/** A short, straight approach to the actual token, with a clear dash back to the supporter.
 * Each candidate reserves both the arrowhead and a separate spot for the support join. */
private fun compactPair(
    mv: MovePlan, supporter: Offset, otherMoves: List<List<Offset>>, pieces: List<Piece>,
    token: Float, w: Float, linkWidth: Float, failed: Boolean, accepts: (Offset) -> Boolean,
): Pair<List<Offset>, List<Offset>>? {
    val back = unit(mv.start - mv.target)
    val span = supportDashSpan(linkWidth)
    val occupied = pieces.map { Piece(it.at, it.ink) }
    val others = occupied.filterIndexed { i, _ -> pieces[i] !== mv.targetPiece }
    for (angle in TURN_STEPS_DEG) {
        if (abs(angle) > 60f) continue
        val axis = turn(back, angle * DEG)
        val contact = mv.arriving?.let { tokenEdge(it.type == "Fleet", token, axis) }
        for (gap in listOfNotNull(contact, mv.least, mv.gap)) {
            val tip = mv.target + axis * gap
            if (!accepts(tip)) continue
            val line = listOf(tip + axis * (w * HEAD_LENGTH), tip)
            val obstacles = if (gap == contact) others else occupied
            if (obstacles.any { distanceToLine(it.at, line) < it.r + w * 0.5f }) continue
            if (headRoom(tip, -axis, headLength(line, w * HEAD_LENGTH, w), obstacles) < 0f) continue
            if (otherMoves.any { linesWithin(line, it, w) }) continue
            for (fraction in SUPPORT_JOINS) {
                val at = pointAt(line, fraction)
                for (bend in COMPACT_BENDS) {
                    val c = control(supporter, at, bend)
                    val alt = clearLine(supporter, c, at, occupied, token, 0f) ?: continue
                    if (length(alt) < span || occupied.any { distanceToLine(it.at, alt) < it.r + w * 0.45f }) continue
                    if (failed && roomiestOffBodies(alt, pieces) == null) continue
                    val mid = pointAt(alt, 0.5f)
                    if (distanceToLine(mid, line) <= w || otherMoves.any { linesWithin(alt, it, w) }) continue
                    return line to alt
                }
            }
        }
    }
    return null
}

/** Keep the move on its anchor axis when a cut support needs a longer route around its badge. */
private fun straightCutPair(
    mv: MovePlan, supporter: Offset, otherMoves: List<List<Offset>>, pieces: List<Piece>,
    token: Float, w: Float, linkWidth: Float, accepts: (Offset) -> Boolean,
): Pair<List<Offset>, List<Offset>>? {
    val arriving = mv.arriving ?: return null
    val departure = mv.departure ?: return null
    val axis = unit(mv.target - mv.start)
    val start = mv.start + axis * departure
    val body = tokenEdge(arriving.type == "Fleet", token, -axis)
    val firstTip = mv.target - axis * body
    val span = (mv.target - mv.start).getDistance() - departure
    if (span <= body) return null
    val head = headLength(listOf(start, firstTip), w * HEAD_LENGTH, w)
    val badge = pieces.firstOrNull { it.at == scBadgeCentre(mv.target, token) }
    val contact = if (badge == null) body else maxOf(body, badgeGap(badge.at - mv.target, -axis, badge.r, head))
    if (contact >= span) return null
    val tip = mv.target - axis * contact
    if (!accepts(tip)) return null
    val ink = pieces.map { Piece(it.at, it.ink) }
    val otherInk = ink.filterIndexed { i, _ -> pieces[i] !== mv.targetPiece && pieces[i] !== badge }
    val line = listOf(0f, 0.15f, 0.3f, 0.45f).firstNotNullOfOrNull { share ->
        val candidate = listOf(start + (tip - start) * share, tip)
        candidate.takeIf { otherInk.none { distanceToLine(it.at, candidate) < it.r + w * 0.45f } }
    } ?: return null

    for (share in listOf(0.3f, 0.25f, 0.2f, 0.1f, 0f)) {
        val at = pointAt(line, share)
        for (bend in listOf(2f, -2f, 2.2f, -2.2f, 2.5f, -2.5f)) {
            val c = control(supporter, at, bend) + (at - supporter) * 2f
            val alt = clearLine(supporter, c, at, ink, token, 0f) ?: continue
            if (length(alt) < supportDashSpan(linkWidth) || ink.any { distanceToLine(it.at, alt) < it.r + w * 0.45f }) continue
            if (roomiestOffBodies(alt, pieces) == null || otherMoves.any { linesWithin(alt, it, w) }) continue
            if (distanceToLine(pointAt(alt, 0.5f), line) <= w) continue
            return line to alt
        }
    }
    return null
}

/** Closest points are at a segment endpoint unless the two segments cross. */
private fun linesWithin(a: List<Offset>, b: List<Offset>, limit: Float): Boolean {
    if (a.any { distanceToLine(it, b) <= limit } || b.any { distanceToLine(it, a) <= limit }) return true
    for (i in 1 until a.size) for (j in 1 until b.size) {
        val p = a[i - 1]
        val q = a[i]
        val r = b[j - 1]
        val s = b[j]
        if (cross(p, q, r) * cross(p, q, s) < 0f && cross(r, s, p) * cross(r, s, q) < 0f) return true
    }
    return false
}

private fun isMove(type: String?) = type == "Move" || type == "MoveViaConvoy"

private const val DEG = (PI / 180.0).toFloat()

/**
 * Where the units of [ResultsLayer.destroyed] are drawn: on their province's anchor when it is
 * free, else beside it, at the first place that clears every token, badge, dislodged disc, dot,
 * change ring (drawn [w] wide) and other destroyed unit, inside the province when one does.
 */
fun destroyedPlaces(model: MapModel, layer: ResultsLayer, fit: Float, token: Float, w: Float, human: String = ""): List<Pair<UnitDto, Offset>> {
    if (layer.destroyed.isEmpty()) return emptyList()
    val taken = boardPieces(model, layer, fit, token, w, model.scAnchors(), human)
    val r = token * DISC_R
    return layer.destroyed.mapNotNull { u ->
        val anchor = model.unitAnchor(u.province)?.let { it * fit } ?: return@mapNotNull null
        val side = model.dislodgedDirection(u.province)
        fun free(p: Offset) = taken.all { (p - it.at).getDistance() >= it.r + r + token * CLEAR_ROOM }
        val spots = sequenceOf(anchor) + DESTROYED_REACH.asSequence().flatMap { d -> DESTROYED_TURNS.asSequence().map { deg -> anchor + turn(side, deg * DEG) * (token * d) } }
        val at = spots.firstOrNull { free(it) && model.provinceAt(it / fit) == base(u.province) }
            ?: spots.firstOrNull(::free) ?: dislodgedCenter(model, u.province, fit, token) ?: anchor
        taken += Piece(at, r)
        u to at
    }
}

/** The control point of a line a → b bent by [bend] (0: straight). */
private fun control(a: Offset, b: Offset, bend: Float): Offset {
    val d = b - a
    return (a + b) / 2f + Offset(-d.y, d.x) * bend
}

/**
 * Whether the curve [pts] from [s] into [t] passes clear of [others]: its part beyond the first
 * clear point after [s] and outside [gap] of [t] keeps [PASS_ROOM] from each.
 */
private fun passes(pts: List<Offset>, s: Offset, t: Offset, gap: Float, others: List<Piece>, token: Float): Boolean {
    var out = false
    for (p in pts) {
        if ((p - t).getDistance() < gap) break
        val clear = (p - s).getDistance() >= token * START_GAP && others.all { (p - it.at).getDistance() >= it.r + token * START_ROOM }
        if (!out) { out = clear; continue }
        if (others.any { (p - it.at).getDistance() < it.r + token * PASS_ROOM }) return false
    }
    return true
}

/** Radius at which the triangular head just clears a token's round badge.
 * Project it onto the line of travel. The nearest contact can be at the tip,
 * along either sloping side (half-width 0.6 × length), or at a rear corner.
 */
internal fun badgeGap(delta: Offset, outward: Offset, radius: Float, length: Float): Float {
    val along = delta.x * outward.x + delta.y * outward.y
    val side = abs(delta.x * outward.y - delta.y * outward.x)
    val slope = 0.6f
    val y = (side - radius / sqrt(1f + slope * slope)).coerceIn(0f, slope * length)
    val dy = side - y
    if (dy >= radius) return 0f
    return along + sqrt(radius * radius - dy * dy) - y / slope
}

/** One line between the two province anchors. Only its visible ends are trimmed. */
private fun straightEnd(mv: MovePlan, pieces: List<Piece>, token: Float, head: Float): Float? {
    val d = mv.start - mv.target
    val u = unit(d)
    val r = mv.arriving?.let { tokenEdge(it.type == "Fleet", token, u) } ?: mv.gap
    val at = scBadgeCentre(mv.target, token)
    val badge = pieces.firstOrNull { it.at == at }
    val end = if (badge == null) r else maxOf(r, badgeGap(at - mv.target, u, badge.r + token * 0.01f, head))
    val distance = d.getDistance()
    val minimum = minOf(distance * 0.75f, head * 0.3f)
    val room = distance - minimum
    mv.b = mv.target + u * minOf(end, room)
    mv.c = (mv.start + mv.b) * 0.5f
    val length = minOf(head, ((mv.start - mv.b).getDistance() - (mv.departure ?: 0f)).coerceAtLeast(minimum))
    val others = pieces.filter { it !== mv.targetPiece && it !== badge && it.dotRadius == 0f }
    if (headRoom(mv.b, -u, length, others) < 0f) return null
    return length
}

/**
 * Turns the arrivals of [group] (moves into one target) apart to at least [MIN_ARRIVAL_DEG]:
 * a move that must turn arrives straight along its new direction. A head-to-head arc keeps its
 * bend; the others turn away from it.
 */
private fun spreadArrivals(group: List<MovePlan>) {
    val t = group.first().target
    val n = group.size
    val min = minOf(MIN_ARRIVAL_DEG, 360f / n) * DEG
    // The direction each line comes from, seen from the target.
    val ang = group.map { mv -> mv.arrival.let { atan2(it.y, it.x) } }.toFloatArray()
    val fixed = group.map { it.fixed }
    val order = ang.indices.sortedBy { ang[it] }
    val two = 2f * PI.toFloat()
    repeat(20) {
        var moved = false
        for (k in order.indices) {
            val i = order[k]
            val j = order[(k + 1) % n]
            var gap = ang[j] - ang[i]
            if (k == n - 1) gap += two
            if (gap >= min - 1e-4f || (fixed[i] && fixed[j])) continue
            val push = min - gap
            when {
                fixed[i] -> ang[j] += push
                fixed[j] -> ang[i] -= push
                else -> { ang[i] -= push / 2f; ang[j] += push / 2f }
            }
            moved = true
        }
        if (!moved) return@repeat
    }
    group.forEachIndexed { k, mv ->
        if (mv.fixed) return@forEachIndexed
        val now = mv.arrival.let { atan2(it.y, it.x) }
        var turn = ang[k] - now
        while (turn > PI) turn -= two
        while (turn < -PI) turn += two
        if (abs(turn) >= 1e-3f) mv.arrive = Offset(cos(ang[k]), sin(ang[k]))
    }
}

/**
 * The end of [mv]: its head's tip at [MovePlan.gap] from its target, down to [MovePlan.least],
 * inside the target province, with the head of length [head] clear of every other
 * piece of [pieces] (its own unit's included) and room for the line before it. When the straight
 * arrival has none, the line arrives from a side turned up to 90° (a head-to-head arc keeps its
 * side; a move among [siblings], their arrival directions, keeps [spread] from them). Sets the
 * tip and the control point, and returns the head's length: shorter where only a shorter one
 * fits. With no room anywhere, the place with the most room for the full head.
 */
private fun fitEnd(
    model: MapModel, fit: Float, mv: MovePlan, head: Float, pieces: List<Piece>, token: Float,
    siblings: List<Offset>, spread: Float,
    earlier: Collection<ResultShape> = emptyList(), tipGap: Float = 0f, touching: UnitDto? = null, unassisted: Boolean = false,
): Float {
    val t = mv.target
    val from = mv.arrival
    val others = pieces.filter { it !== mv.targetPiece }
    val side = cross(mv.start, t, control(mv.start, t, mv.bend))
    fun ownSide(u: Offset) = cross(mv.start, t, t + u) * side > 0f
    val angles = when {
        touching != null -> {
            // Keep a lone move on its approach side. Opposing arcs first keep
            // their own side, but can use the rest of the rim if it is the only fit.
            if (!mv.fixed) CONTACT_ANGLES else {
                val (sameSide, otherSide) = HEAD_ON_CONTACT_ANGLES.partition { ownSide(turn(from, it * DEG)) }
                sameSide + otherSide
            }
        }
        earlier.isEmpty() -> TURN_STEPS_DEG
        else -> FINE_TURNS
    }
    var best: Pair<Offset, Offset>? = null
    var bestScore = Float.NEGATIVE_INFINITY
    var bestLength = head
    var bestInside = false
    val keepInside = unassisted && model.provinceAt(mv.b / fit) == mv.to
    val badge = if (unassisted) others.firstOrNull { it.at == scBadgeCentre(t, token) } else null
    // A contact fallback can have room for a head only.
    val lengths = if (touching == null) HEAD_SHARES else CONTACT_HEAD_SHARES
    for (share in lengths) for (deg in angles) {
        val h = head * share
        val u = turn(from, deg * DEG)
        if (deg != 0f) {
            if (touching == null && mv.fixed && !ownSide(u)) continue
            if (siblings.any { angleBetween(u, it) < spread - 1e-3f }) continue
        }
        val contact = (touching ?: mv.arriving)?.let { tokenEdge(it.type == "Fleet", token, u) }
        // Hold the approach when possible. A bulky badge or change ring may
        // leave room only a little farther out along this same ray.
        val badgeEdge = badge?.let { badgeGap(it.at - t, u, it.r + token * 0.01f, h) }
        val trials = when {
            touching == null -> (if (contact == null) 0 else -1)..3
            badgeEdge != null && badgeEdge > checkNotNull(contact) -> -1..0
            else -> -1..-1
        }
        for (step in trials) {
            val g = when {
                step < 0 -> checkNotNull(contact)
                touching != null -> checkNotNull(badgeEdge)
                else -> mv.gap - (mv.gap - mv.least) * step / 3f
            }
            if (contact != null && g < contact) continue
            val b = t + u * g
            // On a short move the token gap can push the tip past the bend or even
            // past the start. Keep a bend only if its final tangent points towards t.
            val bend = when {
                touching != null || deg != 0f || mv.arrive != null -> null
                mv.fixed -> control(mv.start, t, mv.bend)
                else -> control(mv.start, b, mv.bend)
            }
            val c = if (bend != null && (bend.x - b.x) * u.x + (bend.y - b.y) * u.y > 0f) {
                bend
            } else {
                b + u * maxOf((mv.start - b).getDistance() * 0.5f, 1e-3f)
            }
            val inProvince = model.provinceAt(b / fit) == mv.to
            val room = headRoom(b, unit(b - c), h, others) - token * CLEAR_ROOM
            val space = if (earlier.isEmpty()) tipGap else earlier.minOf { (b - it.head!!.tip).getDistance() }
            val apart = space >= tipGap
            // When only the head fits, trimStart keeps a short approach to it.
            if (apart && inProvince && room >= 0f &&
                (touching != null || clearLine(mv.start, c, b, pieces, token, h, mv.departure) != null)) {
                mv.b = b
                mv.c = c
                return h
            }
            if (touching != null) {
                // Adjacent centres can touch. Keep the tip on the token and turn only
                // its approach until both wings clear the origin and the target badge.
                if (!unassisted || !apart || bestInside || (!inProvince && (keepInside || best != null || badge == null))) continue
                if (others.any { (b - it.at).getDistance() < it.r }) continue
                for (angle in CONTACT_TURNS) {
                    if (abs(deg + angle) > 90f) continue
                    val ray = turn(u, angle * DEG)
                    val pivot = b + ray * maxOf(h, (mv.start - b).getDistance() * 0.5f)
                    // The visible head can be shorter than the available approach.
                    val route = trimStart(mv.start, pivot, b, pieces, token, h, mv.departure)
                    val drawnLength = headLength(route, h, head / HEAD_LENGTH)
                    if (headRoom(b, -ray, drawnLength, others) < 0f) continue
                    best = b to pivot
                    bestLength = h
                    bestInside = inProvince
                    break
                }
                continue
            }
            // When the entire pocket inside the destination is narrower than the gap,
            // prefer the end with more space. A single shared penalty leaves tips stacked.
            val shortfall = if (apart) 0f else 1f - space / tipGap
            val score = (if (inProvince) 1e6f else 0f) + room - token * shortfall
            if (h == head && score > bestScore) { bestScore = score; best = b to c }
        }
    }
    best?.let { (b, c) -> mv.b = b; mv.c = c }
    return bestLength
}

/** The least room between the head (tip [tip], pointing along [dir], [length] long) and the edges of [others]. */
private fun headRoom(tip: Offset, dir: Offset, length: Float, others: List<Piece>): Float {
    val back = tip - dir * length
    val n = Offset(-dir.y, dir.x) * (length * 0.6f)
    // Offset is a value class. Keeping the five samples local avoids boxing a new array for each trial.
    val middle = tip - dir * (length * 0.5f)
    val left = back + n
    val right = back - n
    var room = Float.MAX_VALUE
    for (q in others) {
        room = minOf(room, (tip - q.at).getDistance() - q.r)
        room = minOf(room, (middle - q.at).getDistance() - q.r)
        room = minOf(room, (back - q.at).getDistance() - q.r)
        room = minOf(room, (left - q.at).getDistance() - q.r)
        room = minOf(room, (right - q.at).getDistance() - q.r)
    }
    return room
}

/**
 * The curve from [s] through [c] to [b], sampled, from the rim of a vacated centre
 * or the normal [START_GAP] from [s] and clear of every piece of [others]. With no such point before the last [head] of
 * the line, the line is only that last part.
 */
private fun trimStart(s: Offset, c: Offset, b: Offset, others: List<Piece>, token: Float, head: Float, departure: Float? = null): List<Offset> {
    val pts = quadratic(s, c, b)
    return clearLine(s, c, b, others, token, head, departure, pts)
        ?: listOf(b - unit(b - c) * minOf(head, length(pts)).coerceAtLeast(1e-3f), b)
}

/** The curve of [trimStart] from its first clear point, or null when less than [head] of it is clear. */
private fun clearLine(
    s: Offset, c: Offset, b: Offset, others: List<Piece>, token: Float, head: Float,
    departure: Float? = null, pts: List<Offset> = quadratic(s, c, b),
): List<Offset>? {
    fun at(t: Float): Offset { val u = 1f - t; return s * (u * u) + c * (2f * u * t) + b * (t * t) }
    fun clear(p: Offset) = (p - s).getDistance() >= (departure ?: (token * START_GAP)) && others.all {
        (departure != null && it.at == s && it.dotRadius > 0f) || (p - it.at).getDistance() >= (if (departure != null) it.body else it.r) + token * START_ROOM
    }
    val k = pts.indexOfFirst(::clear)
    if (k < 0 || length(pts.subList(k, pts.size)) < minOf(head * LINE_OVER_HEAD, length(pts))) return null
    if (k == 0) return pts
    // The exact place where the line comes clear, between samples k-1 and k.
    var lo = (k - 1) / CURVE_STEPS.toFloat()
    var hi = k / CURVE_STEPS.toFloat()
    repeat(10) { val mid = (lo + hi) / 2f; if (clear(at(mid))) hi = mid else lo = mid }
    return listOf(at(hi)) + pts.subList(k, pts.size)
}

/** A head [head] long, shorter on a short line (the whole line at most). */
private fun headLength(pts: List<Offset>, head: Float, w: Float): Float {
    val len = length(pts)
    return minOf(head, maxOf(len * 0.6f, minOf(len, w * 2.5f)))
}

/**
 * The [head] of the failed line [pts] and its cross (place and size, [crossOn]): on a line too
 * short for even the smallest cross beside its head, the head gets shorter; failing that, the
 * smallest cross stands at the line's start. Where that cross would cover a token (a line between
 * tokens on top of each other is only its head: rom↔apu at the opening zoom) or the head (a line
 * half a token long at the farthest zoom), the line gets no cross: its open head and pale line
 * still show the failure.
 */
private fun crossBeside(
    pts: List<Offset>, head: ResultHead, tries: List<Float>, pieces: List<Piece>,
    w: Float, token: Float, cutsSupport: Boolean = false,
): Pair<ResultHead, Pair<Offset, Float>?> {
    for (cut in HEAD_CUTS) {
        val h = head.copy(length = head.length * cut)
        crossOn(pts, h, tries, pieces, w, token)?.let { return h to it }
    }
    val start = pts.first()
    val size = CROSS_SIZES.last()
    val half = w * CROSS_HALF * size
    if (offBodies(start, pieces) && boxGap(start, half, headTriangle(head)) >= w * CROSS_HEAD_ROOM) {
        return head to (start to size)
    }
    // Keep both failure signs in a crowded cut: the smallest bounce cross can sit behind
    // the shaft when its whole square clears the painted pieces and the shortened head.
    if (cutsSupport) {
        val back = unit(start - pts[1])
        val places = CROSS_BEHIND.map { start + back * (token * it) }.filter { p ->
            pieces.all {
                val d = p - it.at
                val x = (abs(d.x) - half).coerceAtLeast(0f)
                val y = (abs(d.y) - half).coerceAtLeast(0f)
                val room = it.body + token * CLEAR_ROOM
                x * x + y * y >= room * room
            }
        }
        for (cut in HEAD_CUTS) {
            val h = head.copy(length = head.length * cut)
            val triangle = headTriangle(h)
            val p = places.firstOrNull { boxGap(it, half, triangle) >= w * 0.5f }
            if (p != null) return h to (p to size)
        }
    }
    return head to null
}

/** The triangle the [h] head draws: its tip and the two corners of its base. */
internal fun headTriangle(h: ResultHead): List<Offset> {
    val back = h.tip - h.direction * h.length
    val n = Offset(-h.direction.y, h.direction.x) * (h.length * 0.6f)
    return listOf(h.tip, back + n, back - n)
}

/** The point of the line [pts] (sampled every twentieth) farthest from the pieces, off the body of each; null when none is. */
private fun roomiestOffBodies(pts: List<Offset>, pieces: List<Piece>): Offset? =
    (0..20).map { pointAt(pts, it / 20f) }.filter { offBodies(it, pieces) }
        .maxByOrNull { p -> pieces.minOfOrNull { (p - it.at).getDistance() - it.body } ?: Float.MAX_VALUE }

/** Whether [p] lies off the [Piece.body] of every piece of [pieces]: a cross there covers no token, badge, disc or dot. */
private fun offBodies(p: Offset, pieces: List<Piece>): Boolean = pieces.all { (p - it.at).getDistance() >= it.body }

/**
 * Where on the line [pts] its cross stands, and its size (a share of the full one). The first
 * place of [tries] (shares of the line) where the cross clears every piece and leaves some line
 * in sight before the [head]; at full size, else smaller. With no place clear of the pieces, the
 * largest cross that clears the head, where it has the most room, off the body of every piece;
 * null when no cross clears it there.
 * A line too short for a cross beside its head gets it just behind its start.
 */
private fun crossOn(pts: List<Offset>, head: ResultHead?, tries: List<Float>, pieces: List<Piece>, w: Float, token: Float): Pair<Offset, Float>? {
    val tri = head?.let(::headTriangle)
    // Then, on a line too short for it, behind the line's start, in the gap before its unit.
    val back = unit(pts.first() - pts[1])
    val places = tries.map { pointAt(pts, it) } + CROSS_BEHIND.map { pts.first() + back * (token * it) }.filter { p -> pieces.all { (p - it.at).getDistance() > it.r } }
    fun clearsHead(p: Offset, size: Float) = tri == null || boxGap(p, w * CROSS_HALF * size, tri) >= w * CROSS_HEAD_ROOM
    fun room(p: Offset) = pieces.minOfOrNull { (p - it.at).getDistance() - it.r } ?: Float.MAX_VALUE
    for (size in CROSS_SIZES) for (p in places) {
        if (clearsHead(p, size) && room(p) >= w * CROSS_REACH * size + token * CLEAR_ROOM) return p to size
    }
    for (size in CROSS_SIZES) places.filter { clearsHead(it, size) && offBodies(it, pieces) }.maxByOrNull(::room)?.let { return it to size }
    return null
}

/** How far the square of half side [half] around [c] keeps from the triangle [tri] (at least; negative when they overlap). */
private fun boxGap(c: Offset, half: Float, tri: List<Offset>): Float {
    val axes = listOf(Offset(1f, 0f), Offset(0f, 1f)) + tri.indices.map { k -> (tri[(k + 1) % 3] - tri[k]).let { unit(Offset(-it.y, it.x)) } }
    return axes.maxOf { a ->
        val mid = c.x * a.x + c.y * a.y
        val reach = half * (abs(a.x) + abs(a.y))
        val ts = tri.map { it.x * a.x + it.y * a.y }
        maxOf(ts.min() - (mid + reach), (mid - reach) - ts.max())
    }
}

/**
 * Whether the trimmed helper line [pts] keeps [PASS_ROOM] from every piece of [others] on
 * the way into its join. Samples both segment ends and middles, so a short trimmed path
 * cannot slip between samples.
 */
private fun helperClears(pts: List<Offset>, others: List<Piece>, token: Float): Boolean {
    val len = length(pts)
    var run = 0f
    for (i in 1 until pts.size) {
        val a = pts[i - 1]
        val b = pts[i]
        val d = (b - a).getDistance()
        val mid = (a + b) / 2f
        if (run + d * 0.5f < len * 0.85f && others.any { (mid - it.at).getDistance() < it.r + token * PASS_ROOM }) return false
        run += d
        if (run < len * 0.85f && others.any { (b - it.at).getDistance() < it.r + token * PASS_ROOM }) return false
    }
    return true
}

/**
 * How well a support's or convoy's line [pts] (control [c]) to [join] on its move reads, 0 to 3.6:
 * it meets the move (direction [tangent] there) at [MEET_DEG] or more; its middle keeps
 * [ALONG_ROOM] from the [moves] and from its own [move] away from the join; it passes clear of [others].
 */
private fun helperScore(pts: List<Offset>, c: Offset, join: Offset, tangent: Offset, moves: List<List<Offset>>, move: List<Offset>, others: List<Piece>, token: Float): Float {
    val meet = angleBetween(unit(join - c), tangent).let { if (it > PI.toFloat() / 2f) PI.toFloat() - it else it }
    val len = length(pts)
    var run = 0f
    var room = Float.MAX_VALUE
    var passes = true
    for (i in 1 until pts.size) {
        val b = pts[i]
        run += (b - pts[i - 1]).getDistance()
        if (passes && run < len * 0.85f && others.any { (b - it.at).getDistance() < it.r + token * PASS_ROOM }) passes = false
        if (run < len * 0.2f || run > len * 0.7f) continue
        for (m in moves) room = minOf(room, distanceToLine(b, m))
        room = minOf(room, distanceToLine(b, move))
    }
    val steep = meet >= MEET_DEG * DEG
    val apart = room >= token * ALONG_ROOM
    // Running over a piece is the worst; among lines that meet as many of the three, the one farthest from the other moves.
    return (if (steep) 1f else 0f) + (if (apart) 1f else 0f) + (if (passes) 1.5f else 0f) + minOf(room / token, 1f) * 0.1f
}

/** Use the old join when it clears the start; otherwise stay on the same part of the move. */
private fun convoyJoin(move: List<Offset>, fleet: Offset, pieces: List<Piece>, token: Float, w: Float, limit: Float): Offset {
    val nearest = nearestOn(move, fleet, CONVOY_JOIN_MIN, limit)
    val blocked = pieces.map { Piece(it.at, it.r + token * START_ROOM) } + Piece(fleet, token * START_GAP)
    if (blocked.all { (nearest - it.at).getDistance() >= it.r }) return nearest

    // A point just on the clearance circle can leave no visible convoy stroke after trimming.
    return closestClearConvoyJoin(move, fleet, blocked, w, limit)
        ?: closestClearConvoyJoin(move, fleet, blocked, 0f, limit)
        ?: nearest
}

/** For each clipped segment, the nearest free point can be its projection, end, or a circle exit. */
private fun closestClearConvoyJoin(move: List<Offset>, fleet: Offset, blocked: List<Piece>, room: Float, limit: Float): Offset? {
    val full = length(move)
    var best = Float.POSITIVE_INFINITY
    var chosen: Offset? = null
    var run = 0f
    for ((a, b) in move.zipWithNext()) {
        val v = b - a
        val len = v.getDistance()
        if (len == 0f) continue
        val lo = maxOf(0f, full * CONVOY_JOIN_MIN - run)
        val hi = minOf(len, full * limit - run)
        run += len
        if (lo > hi) continue
        val direction = v / len
        fun along(p: Offset): Float {
            val d = p - a
            return d.x * direction.x + d.y * direction.y
        }
        fun consider(distance: Float) {
            if (distance !in lo..hi) return
            val p = a + direction * distance
            val d = (p - fleet).getDistanceSquared()
            if (d < best && blocked.all { (p - it.at).getDistance() >= it.r + room }) {
                best = d
                chosen = p
            }
        }
        consider(along(fleet).coerceIn(lo, hi))
        consider(lo)
        consider(hi)
        for (disk in blocked) {
            val axis = along(disk.at)
            val side = disk.at - (a + direction * axis)
            val radius = disk.r + room
            val span = radius * radius - side.getDistanceSquared()
            if (span < 0f) continue
            // Stay just outside the circle after Float rounding.
            val half = sqrt(span) + 0.001f
            consider(axis - half)
            consider(axis + half)
        }
    }
    return chosen
}

/** The point of polyline [pts] nearest [p], kept between shares [min] and [max] of its length. */
private fun nearestOn(pts: List<Offset>, p: Offset, min: Float, max: Float): Offset {
    val total = length(pts)
    var best = Float.MAX_VALUE
    var at = 0f
    var run = 0f
    for ((a, b) in pts.zipWithNext()) {
        val v = b - a
        val l = v.getDistance()
        val t = if (l == 0f) 0f else (((p - a).x * v.x + (p - a).y * v.y) / (l * l)).coerceIn(0f, 1f)
        val d = (a + v * t - p).getDistance()
        if (d < best) { best = d; at = run + t * l }
        run += l
    }
    return pointAt(pts, if (total == 0f) 0f else (at / total).coerceIn(min, max))
}

/** The direction of polyline [pts] at its point nearest [p]. */
private fun tangentAt(pts: List<Offset>, p: Offset): Offset {
    var best = Float.MAX_VALUE
    var dir = unit(pts.last() - pts.first())
    for ((a, b) in pts.zipWithNext()) {
        val d = distanceToLine(p, listOf(a, b))
        if (d < best && b != a) { best = d; dir = unit(b - a) }
    }
    return dir
}

/** Which side of the line a → b the point [p] lies on (the sign), times the line's length. */
private fun cross(a: Offset, b: Offset, p: Offset): Float = (b - a).let { v -> v.x * (p - a).y - v.y * (p - a).x }

/** The angle between unit vectors [u] and [v], radians. */
private fun angleBetween(u: Offset, v: Offset): Float = acos((u.x * v.x + u.y * v.y).coerceIn(-1f, 1f))

/** [v] turned by [r] radians. */
private fun turn(v: Offset, r: Float): Offset = Offset(v.x * cos(r) - v.y * sin(r), v.x * sin(r) + v.y * cos(r))

private fun quadratic(a: Offset, c: Offset, b: Offset): List<Offset> = (0..CURVE_STEPS).map { k ->
    val t = k / CURVE_STEPS.toFloat()
    val u = 1f - t
    a * (u * u) + c * (2f * u * t) + b * (t * t)
}

private fun length(pts: List<Offset>): Float {
    var total = 0f
    for (i in 1 until pts.size) total += (pts[i] - pts[i - 1]).getDistance()
    return total
}

/** The point at share [at] of the length of polyline [pts]. */
internal fun pointAt(pts: List<Offset>, at: Float): Offset {
    var left = length(pts) * at
    for (i in 1 until pts.size) {
        val p = pts[i - 1]
        val q = pts[i]
        val l = (q - p).getDistance()
        if (left <= l && l > 0f) return p + (q - p) * (left / l)
        left -= l
    }
    return pts.last()
}

private fun unit(v: Offset): Offset = v.getDistance().let { if (it == 0f) Offset(1f, 0f) else v / it }

/** Point [d] along the segment a→b from [a]. */
private fun along(a: Offset, b: Offset, d: Float): Offset {
    val v = b - a
    val len = v.getDistance()
    return if (len == 0f) a else a + v * (d / len)
}
