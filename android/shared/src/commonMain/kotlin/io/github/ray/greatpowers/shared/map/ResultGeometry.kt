package io.github.ray.greatpowers.shared.map

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import io.github.ray.greatpowers.shared.model.UnitDto
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** The line colours of the turn results (variant Б, webDiplomacy's map colours). */
object ResultColors {
    val Move = Color(196, 32, 0)
    val SupportHold = Color(67, 206, 16)
    val SupportMove = Color(249, 249, 47)
    val Convoy = Color(4, 113, 160)
    val Retreat = Color(198, 39, 159)

    /** The cross of a failed order, drawn with a light outline. */
    val Cross = Color(200, 20, 20)
}

/** What a result line shows; it picks the line's [colour]. */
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
 * [points] (start to end; the head's tip is the last point), its [head] (moves, retreats and
 * supports to hold), the [cross] of a failed order on its line, and for a support of a move or a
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
)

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
private val HEAD_SHARES = listOf(1f, 0.7f, 0.5f)

/** A line shows at least this many head lengths of itself, or only its head. */
private const val LINE_OVER_HEAD = 1.25f

/** A head's length and a cross's reach from its centre, in line widths. */
private const val HEAD_LENGTH = 4f
private const val HOLD_HEAD_LENGTH = 3.2f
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

/** The bend of a head-to-head move: the control point's offset in line lengths (mid-line offset is half that). */
private const val HEAD_ON_BEND = 0.255f

/** Bends tried, in order, when a straight line runs over another piece. */
private val CLEAR_BENDS = listOf(0f, 0.14f, -0.14f, 0.24f, -0.24f, 0.34f, -0.34f)

/** Bends tried, in order, when a support's or convoy's straight line runs along a move. */
private val HELPER_BENDS = listOf(0f, 0.2f, -0.2f, 0.32f, -0.32f, 0.45f, -0.45f, 0.6f, -0.6f)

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
private class Piece(val at: Offset, val r: Float, val body: Float = r)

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
private fun boardPieces(model: MapModel, layer: ResultsLayer, fit: Float, token: Float, w: Float, sc: Map<String, Offset>, human: String): List<Piece> {
    val held = layer.units.mapTo(HashSet()) { base(it.province) }
    val changed = layer.centreChanges.mapTo(HashSet()) { it.province }
    val dot = token * PieceSizes.MARK_DP / PieceSizes.TOKEN_DP
    val badges = layer.units.filter { base(it.province) in sc }.mapNotNull { u ->
        val own = human.isNotEmpty() && layer.centres[base(u.province)] == human
        val badge = scBadgeRadius(dot, own)
        val r = if (base(u.province) in changed) changeRingOuter(changeRingRadius(badge, w), w) else badge
        model.unitAnchor(u.province)?.let { Piece(scBadgeCentre(it * fit, token), r) }
    }
    val dots = sc.filterKeys { it !in held }.map { (id, at) ->
        Piece(at * fit, if (id in changed) maxOf(token * DOT_R, changeRingOuter(token * CHANGE_RING, w)) else token * DOT_R)
    }
    return layer.units.mapNotNull { u -> model.unitAnchor(u.province)?.let { Piece(it * fit, token * if (base(u.province) in sc) RING_R else UNIT_R, token * UNIT_R) } } +
        layer.retreating.mapNotNull { d -> dislodgedCenter(model, d.province, fit, token)?.let { Piece(it, token * DISC_R) } } +
        dots + badges
}

/**
 * The lines of the turn results [layer] for a view where a map pixel is [fit] content pixels,
 * a unit token [token] content pixels wide and a line [w] wide. Everything comes from the map
 * data and the boards: a line starts at the order's unit before the phase (its dislodged token
 * for a retreat) and ends with a gap at the token or centre dot of its target as the phase left
 * it, on the chosen coast. No line starts, and no head or cross lies, on a token, the centre
 * badge of a token, a dislodged or destroyed unit or a dot: a head that has no room turns its
 * arrival, and a line with too little room between two tokens gets shorter, never its gaps. The
 * head's tip stays inside the target province. A move into a unit that moved into it at the
 * same time bends to one side, so the two show as two arcs; a straight line over another piece
 * bends too; moves into one province arrive from different sides. Supports join the middle of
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
    val pieces = boardPieces(model, layer, fit, token, w, sc, human) + destroyedPlaces(model, layer, fit, token, w, human).map { Piece(it.second, token * DISC_R) }
    val head = w * HEAD_LENGTH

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
        val gap = piece?.let { it.r + token * TIP_ROOM } ?: (token * BARE_GAP)
        val least = piece?.let { it.r + token * LEAST_ROOM } ?: (token * BARE_GAP * 0.5f)
        val headOn = marks.any { n -> n !== m && isMove(n.order.getOrNull(1)) && n.order.size > 2 && base(n.order[0]) == base(dest) && base(n.order[2]) == base(o[0]) }
        val bend = if (headOn) HEAD_ON_BEND else CLEAR_BENDS.firstOrNull { bend -> passes(quadratic(s, control(s, t, bend), t), s, t, gap, others(s, piece), token) } ?: 0f
        moves += MovePlan(i, base(o[0]), base(dest), s, t, piece, gap, least, headOn, bend)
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
    for (mv in moves) {
        val siblings = moves.filter { it !== mv && it.to == mv.to }
        val spread = if (siblings.isEmpty()) 0f else minOf(MIN_ARRIVAL_DEG, 360f / (siblings.size + 1)) * DEG
        val fitted = fitEnd(model, fit, mv, head, pieces, token, siblings.map { unit(it.c - it.b) }, spread)
        val m = marks[mv.index]
        val pts = trimStart(mv.start, mv.c, mv.b, pieces, token, fitted)
        val kind = if (mv.from in retreats) ResultKind.Retreat else ResultKind.Move
        val full = ResultHead(mv.b, unit(mv.b - mv.c), headLength(pts, fitted, w), open = m.failed)
        val (h, cross) = if (m.failed) crossBeside(pts, full, MOVE_CROSS_TRIES, pieces, w, token) else full to null
        shapes[mv.index] = ResultShape(mv.index, kind, pts, h, cross?.first, null, m.failed, crossSize = cross?.second ?: 1f)
    }
    val drawn = moves.map { shapes.getValue(it.index).points }

    /** The line of the move [from] → [to]: the drawn one, or the straight line it would take. */
    fun moveLine(from: String, to: String): List<Offset>? {
        moves.firstOrNull { it.from == base(from) && it.to == base(to) }?.let { return shapes.getValue(it.index).points }
        val a = source(from) ?: return null
        val (t, piece) = target(to) ?: return null
        val gap = piece?.let { it.r + token * TIP_ROOM } ?: (token * BARE_GAP)
        return listOf(along(a, t, token * START_GAP), along(t, a, gap))
    }

    // Supports and convoys.
    marks.forEachIndexed { i, m ->
        val o = m.order
        val type = o.getOrNull(1)
        if ((type != "Support" && type != "Convoy") || o.size < 4) return@forEachIndexed
        val s = source(o[0]) ?: return@forEachIndexed
        val unused = m.result == "convoyUnused"
        if (type == "Support" && base(o[2]) == base(o[3])) {
            // A support to hold: a green dashed line with a head at the held unit's token.
            val held = waiting[base(o[2])]?.let { dislodgedCenter(model, it.province, fit, token) }
                ?: after[base(o[2])]?.let { anchor(it.province) } ?: anchor(o[2]) ?: return@forEachIndexed
            val piece = pieces.firstOrNull { it.at == held }
            val hold = w * HOLD_HEAD_LENGTH
            val r = piece?.r ?: 0f
            val mv = MovePlan(i, base(o[0]), base(o[2]), s, held, piece, r + token * TIP_ROOM, r + token * LEAST_ROOM, false, 0f)
            mv.arrive = unit(s - held)
            val fitted = fitEnd(model, fit, mv, hold, pieces, token, emptyList(), 0f, inside = false)
            val pts = trimStart(s, mv.c, mv.b, pieces, token, fitted)
            // A cut one has an open head, as a failed move: it reads as failed where no cross fits.
            val full = ResultHead(mv.b, unit(mv.b - mv.c), headLength(pts, fitted, w), open = m.failed)
            val (h, cross) = if (m.failed) crossBeside(pts, full, HELPER_CROSS_TRIES, pieces, w, token) else full to null
            shapes[i] = ResultShape(i, ResultKind.SupportHold, pts, h, cross?.first, null, m.failed, crossSize = cross?.second ?: 1f)
            return@forEachIndexed
        }
        val move = moveLine(o[2], o[3]) ?: return@forEachIndexed
        val joins = if (type == "Convoy") listOf(nearestOn(move, s, CONVOY_JOIN_MIN, CONVOY_JOIN_MAX)) else SUPPORT_JOINS.map { pointAt(move, it) }
        val avoid = others(s)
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
                val pts = trimStart(s, c, at, pieces, token, 0f)
                val score = helperScore(pts, c, at, tangent, otherMoves, move, avoid, token)
                if (score > bestScore) { best = pts; join = at; bestScore = score }
                if (score >= 3.5f) break@search
            }
        }
        val pts = best ?: return@forEachIndexed
        val kind = if (type == "Convoy") ResultKind.Convoy else ResultKind.SupportMove
        // With no place clear of the pieces, the smallest cross where the line has the most room
        // off every token: a cut support has no head to show it failed, so it always has a cross.
        val cross = if (m.failed) crossOn(pts, null, HELPER_CROSS_TRIES, pieces, w, token) ?: roomiestOffBodies(pts, pieces)?.let { it to CROSS_SIZES.last() } else null
        shapes[i] = ResultShape(i, kind, pts, null, cross?.first, join, m.failed, unused, cross?.second ?: 1f)
    }
    return shapes.values.sortedBy { it.index }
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
    val taken = boardPieces(model, layer, fit, token, w, model.scAnchors(), human).toMutableList()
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
 * inside the target province ([inside]), with the head of length [head] clear of every other
 * piece of [pieces] (its own unit's included) and room for the line before it. When the straight
 * arrival has none, the line arrives from a side turned up to 90° (a head-to-head arc keeps its
 * side; a move among [siblings], their arrival directions, keeps [spread] from them). Sets the
 * tip and the control point, and returns the head's length: shorter where only a shorter one
 * fits. With no room anywhere, the place with the most room for the full head.
 */
private fun fitEnd(model: MapModel, fit: Float, mv: MovePlan, head: Float, pieces: List<Piece>, token: Float, siblings: List<Offset>, spread: Float, inside: Boolean = true): Float {
    val t = mv.target
    val from = mv.arrival
    val others = pieces.filter { it !== mv.targetPiece }
    val side = cross(mv.start, t, control(mv.start, t, mv.bend))
    var best: Pair<Offset, Offset>? = null
    var bestScore = Float.NEGATIVE_INFINITY
    // Between crowded tokens a shorter head may fit where the full one does not.
    for (h in HEAD_SHARES.map { head * it }) for (deg in TURN_STEPS_DEG) {
        val u = turn(from, deg * DEG)
        if (deg != 0f) {
            if (mv.fixed && cross(mv.start, t, t + u) * side <= 0f) continue
            if (siblings.any { angleBetween(u, it) < spread - 1e-3f }) continue
        }
        for (step in 0..3) {
            val g = mv.gap - (mv.gap - mv.least) * step / 3f
            val b = t + u * g
            // The control point stays behind the tip: a head-to-head arc keeps its control, a bent
            // line its bend, a turned one arrives straight along u.
            val c = when {
                deg == 0f && mv.fixed -> control(mv.start, t, mv.bend)
                deg == 0f && mv.arrive == null -> control(mv.start, b, mv.bend)
                else -> b + u * ((mv.start - b).getDistance() * 0.5f)
            }
            val inProvince = !inside || model.provinceAt(b / fit) == mv.to
            val room = headRoom(b, unit(b - c), h, others) - token * CLEAR_ROOM
            if (inProvince && room >= 0f && clearLine(mv.start, c, b, pieces, token, h) != null) { mv.b = b; mv.c = c; return h }
            val score = (if (inProvince) 1e6f else 0f) + room
            if (h == head && score > bestScore) { bestScore = score; best = b to c }
        }
    }
    best?.let { (b, c) -> mv.b = b; mv.c = c }
    return head
}

/** The least room between the head (tip [tip], pointing along [dir], [length] long) and the edges of [others]. */
private fun headRoom(tip: Offset, dir: Offset, length: Float, others: List<Piece>): Float {
    val back = tip - dir * length
    val n = Offset(-dir.y, dir.x) * (length * 0.6f)
    val pts = arrayOf(tip, tip - dir * (length * 0.5f), back, back + n, back - n)
    var room = Float.MAX_VALUE
    for (q in others) for (p in pts) room = minOf(room, (p - q.at).getDistance() - q.r)
    return room
}

/**
 * The curve from [s] through [c] to [b], sampled, from its first point at least [START_GAP]
 * from [s] and clear of every piece of [others]. With no such point before the last [head] of
 * the line, the line is only that last part.
 */
private fun trimStart(s: Offset, c: Offset, b: Offset, others: List<Piece>, token: Float, head: Float): List<Offset> =
    clearLine(s, c, b, others, token, head) ?: listOf(b - unit(b - c) * minOf(head, length(quadratic(s, c, b))).coerceAtLeast(1e-3f), b)

/** The curve of [trimStart] from its first clear point, or null when less than [head] of it is clear. */
private fun clearLine(s: Offset, c: Offset, b: Offset, others: List<Piece>, token: Float, head: Float): List<Offset>? {
    fun at(t: Float): Offset { val u = 1f - t; return s * (u * u) + c * (2f * u * t) + b * (t * t) }
    fun clear(p: Offset) = (p - s).getDistance() >= token * START_GAP && others.all { (p - it.at).getDistance() >= it.r + token * START_ROOM }
    val pts = quadratic(s, c, b)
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
private fun crossBeside(pts: List<Offset>, head: ResultHead, tries: List<Float>, pieces: List<Piece>, w: Float, token: Float): Pair<ResultHead, Pair<Offset, Float>?> {
    for (cut in HEAD_CUTS) {
        val h = head.copy(length = head.length * cut)
        crossOn(pts, h, tries, pieces, w, token)?.let { return h to it }
    }
    val start = pts.first()
    val size = CROSS_SIZES.last()
    return head to (start to size).takeIf { offBodies(start, pieces) && boxGap(start, w * CROSS_HALF * size, headTriangle(head)) >= w * CROSS_HEAD_ROOM }
}

/** The triangle the [h] head draws: its tip and the two corners of its base. */
private fun headTriangle(h: ResultHead): List<Offset> {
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
    for ((a, b) in pts.zipWithNext()) {
        run += (b - a).getDistance()
        if (run < len * 0.85f && others.any { (b - it.at).getDistance() < it.r + token * PASS_ROOM }) passes = false
        if (run < len * 0.2f || run > len * 0.7f) continue
        for (m in moves) room = minOf(room, distanceTo(b, m))
        room = minOf(room, distanceTo(b, move))
    }
    val steep = meet >= MEET_DEG * DEG
    val apart = room >= token * ALONG_ROOM
    // Running over a piece is the worst; among lines that meet as many of the three, the one farthest from the other moves.
    return (if (steep) 1f else 0f) + (if (apart) 1f else 0f) + (if (passes) 1.5f else 0f) + minOf(room / token, 1f) * 0.1f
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
        val d = distanceTo(p, listOf(a, b))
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

private fun length(pts: List<Offset>): Float = pts.zipWithNext { p, q -> (q - p).getDistance() }.sum()

/** The point at share [at] of the length of polyline [pts]. */
internal fun pointAt(pts: List<Offset>, at: Float): Offset {
    var left = length(pts) * at
    for ((p, q) in pts.zipWithNext()) {
        val l = (q - p).getDistance()
        if (left <= l && l > 0f) return p + (q - p) * (left / l)
        left -= l
    }
    return pts.last()
}

/** Distance from [p] to polyline [pts]. */
private fun distanceTo(p: Offset, pts: List<Offset>): Float {
    if (pts.size == 1) return (pts[0] - p).getDistance()
    return pts.zipWithNext { a, b ->
        val v = b - a
        val l2 = v.x * v.x + v.y * v.y
        val t = if (l2 == 0f) 0f else (((p - a).x * v.x + (p - a).y * v.y) / l2).coerceIn(0f, 1f)
        (a + v * t - p).getDistance()
    }.minOrNull() ?: Float.MAX_VALUE
}

private fun unit(v: Offset): Offset = v.getDistance().let { if (it == 0f) Offset(1f, 0f) else v / it }

/** Point [d] along the segment a→b from [a]. */
private fun along(a: Offset, b: Offset, d: Float): Offset {
    val v = b - a
    val len = v.getDistance()
    return if (len == 0f) a else a + v * (d / len)
}
