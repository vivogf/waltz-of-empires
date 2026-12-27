package io.github.ray.greatpowers.shared.map

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.ui.ResultMark
import io.github.ray.greatpowers.shared.ui.resultFocus

/**
 * The order the player picked in the turn results (android.md §3): [selected] is its place in
 * [ResultsLayer.marks], [linked] the orders drawn at full strength with it (itself included,
 * [linkedResults]); [start] and [target] are the nodes whose names the map keeps in sight at any
 * zoom. The map outlines [target]'s province and dims every other line.
 */
@Immutable
data class ResultFocus(val selected: Int, val linked: Set<Int>, val start: String, val target: String)

/** A tap this close to a result line, on screen, picks its order: a fingertip's reach. */
val RESULT_TAP_REACH = 24.dp

private fun base(node: String) = node.substringBefore('/')

private fun isMove(type: String?) = type == "Move" || type == "MoveViaConvoy"

/**
 * The province an order aims at: a move's destination, the target of the move a support or
 * convoy serves, the held unit of a support to hold; for any other order its own province.
 * Base id.
 */
fun resultTarget(order: List<String>): String = base(
    when (order.getOrNull(1)) {
        "Move", "MoveViaConvoy" -> order.getOrNull(2) ?: order[0]
        "Support", "Convoy" -> order.getOrNull(3) ?: order[0]
        else -> order[0]
    },
)

/**
 * The move an order is part of, as (from, to) base ids: a move's own, the one a support or convoy
 * serves; a hold, a support to hold and every other order stand for the unit holding in place.
 */
private fun movement(order: List<String>): Pair<String, String> {
    val type = order.getOrNull(1)
    return when {
        isMove(type) && order.size > 2 -> base(order[0]) to base(order[2])
        (type == "Support" || type == "Convoy") && order.size > 3 -> base(order[2]) to base(order[3])
        else -> base(order[0]) to base(order[0])
    }
}

/**
 * The orders drawn with the order at [index] of [marks]: every order of the same move (the move,
 * its supports and convoys) or, for a unit that held, its hold and the supports to hold it. A
 * support to hold also lights up the order the held unit gave; an order cut or dislodged
 * ("supportCut", "dislodged") lights up the moves into its province, which broke it.
 * Includes [index]. Empty when [index] is out of range.
 */
fun linkedResults(marks: List<ResultMark>, index: Int): Set<Int> {
    val m = marks.getOrNull(index) ?: return emptySet()
    val key = movement(m.order)
    val out = marks.indices.filterTo(LinkedHashSet()) { movement(marks[it].order) == key }
    val o = m.order
    if (o.getOrNull(1) == "Support" && (o.size == 3 || (o.size > 3 && base(o[2]) == base(o[3])))) {
        marks.indices.filterTo(out) { base(marks[it].order[0]) == base(o[2]) }
    }
    if (m.result == "supportCut" || m.result == "dislodged") {
        val home = base(o[0])
        marks.indices.filterTo(out) { val a = marks[it].order; isMove(a.getOrNull(1)) && a.size > 2 && base(a[2]) == home }
    }
    return out
}

/**
 * The order of the unit the map shows at [province] (base id) after the phase: the successful
 * move or retreat into it, else the order the unit standing there gave. A [dislodged] unit (on its
 * disc beside the province, or destroyed) gave the order of [province] itself. Null: no order.
 */
fun resultOrderAt(marks: List<ResultMark>, province: String, dislodged: Boolean = false): Int? {
    if (!dislodged) {
        val arrived = marks.indexOfFirst { isMove(it.order.getOrNull(1)) && !it.failed && it.order.size > 2 && base(it.order[2]) == province }
        if (arrived >= 0) return arrived
    }
    return marks.indexOfFirst { base(it.order[0]) == province && !(isMove(it.order.getOrNull(1)) && !it.failed) }.takeIf { it >= 0 }
}

/** Distance from [p] to the polyline [pts]. */
internal fun distanceToLine(p: Offset, pts: List<Offset>): Float {
    if (pts.size == 1) return (p - pts[0]).getDistance()
    var best = Float.MAX_VALUE
    for (k in 1 until pts.size) {
        val a = pts[k - 1]
        val v = pts[k] - a
        val l2 = v.x * v.x + v.y * v.y
        val t = if (l2 == 0f) 0f else (((p - a).x * v.x + (p - a).y * v.y) / l2).coerceIn(0f, 1f)
        best = minOf(best, (a + v * t - p).getDistance())
    }
    return best
}

/** Distance to the visible part of a straight hold-support stroke clipped by its badge. */
private fun distanceToClippedStroke(p: Offset, pts: List<Offset>, badge: Offset, radius: Float): Float {
    val a = pts.firstOrNull() ?: return Float.MAX_VALUE
    val b = pts.last()
    val span = (b - a).getDistance()
    val r2 = radius * radius
    if (span == 0f) return if ((a - badge).getDistanceSquared() >= r2) (p - a).getDistance() else Float.MAX_VALUE
    val direction = (b - a) / span
    fun along(at: Offset) = (at - a).let { it.x * direction.x + it.y * direction.y }
    fun point(at: Float) = a + direction * at
    val nearest = point(along(p).coerceIn(0f, span))
    if ((nearest - badge).getDistanceSquared() >= r2) return (nearest - p).getDistance()
    val at = along(badge)
    val half = kotlin.math.sqrt((r2 - (point(at) - badge).getDistanceSquared()).coerceAtLeast(0f))
    return listOf(at - half, at + half).filter { it in 0f..span }
        .minOfOrNull { (point(it) - p).getDistance() } ?: Float.MAX_VALUE
}

/** Only direct hits on the head count here. Keep the hollow of a failed move tappable. */
private fun ResultHead.covers(p: Offset, lineWidth: Float): Boolean {
    if (length <= 0f) return false
    val d = tip - p
    val along = d.x * direction.x + d.y * direction.y
    val across = kotlin.math.abs(d.x * direction.y - d.y * direction.x)
    // A filled head also has a round outline. Behind its base the nearest point
    // is on the base segment, or on one of the arm endpoints outside that span.
    val edge = lineWidth * EDGE_SHARE
    if (!open && along in 0f..(length + edge) && across <= minOf(along, length) * 0.6f) return true
    // Both shapes use the same arms, but an open head also has the line stroke.
    val radius = if (open) lineWidth * (0.5f + EDGE_SHARE) else edge
    val nearest = ((along + across * 0.6f) / (1f + 0.6f * 0.6f)).coerceIn(0f, length)
    val dx = along - nearest
    val dy = across - nearest * 0.6f
    return dx * dx + dy * dy <= radius * radius
}

/**
 * A single tip takes priority, then a uniquely hit arrowhead, except at the centre of its own support dot.
 * Otherwise a sign picks its order and a token picks [resultOrderAt].
 * Without a direct hit, choose the nearest line, then token within [reach]. Tokens include
 * units on the shown board, retreating units' discs and [destroyed] units.
 * Distances are content pixels: one map pixel is [fit] of them, one token is [token] wide.
 */
fun pickResult(
    model: MapModel,
    layer: ResultsLayer,
    shapes: List<ResultShape>,
    destroyed: List<Pair<io.github.ray.greatpowers.shared.model.UnitDto, Offset>>,
    at: Offset,
    fit: Float,
    token: Float,
    reach: Float,
    lineWidth: Float = reach * (RESULT_LINE_WIDTH / RESULT_TAP_REACH),
): Int? {
    // A pixel-rounded tip can also fall on a token, another head or a crossing line.
    // A single distinct tip wins. Coincident tips still fall through to the token.
    val edge = lineWidth * EDGE_SHARE
    fun heldBadge(shape: ResultShape): Offset? =
        if (shape.heldBadgeRadius > 0f) shape.held?.let { scBadgeCentre(it, token) } else null
    val visible = shapes.filterNot { shape ->
        heldBadge(shape)?.let { (it - at).getDistance() <= shape.heldBadgeRadius } == true
    }
    visible.singleOrNull { shape ->
        val head = shape.head ?: return@singleOrNull false
        head.length > 0f && (head.tip - at).getDistanceSquared() <= edge * edge
    }?.let { return it.index }
    // Each token: how far the finger is outside it (negative inside) and the order it stands for.
    class Hit(val gap: Float, val order: Int)
    val tokens = ArrayList<Hit>()
    for (u in layer.units) {
        val c = model.unitAnchor(u.province)?.let { it * fit } ?: continue
        val order = resultOrderAt(layer.marks, base(u.province)) ?: continue
        tokens += Hit((at - c).getDistance() - token * 0.5f, order)
    }
    val disc = token * (PieceSizes.DISLODGED_RADIUS + PieceSizes.DISLODGED_STROKE / 2f)
    for (d in layer.retreating) {
        val c = dislodgedCenter(model, d.province, fit, token) ?: continue
        val order = resultOrderAt(layer.marks, base(d.province), dislodged = true) ?: continue
        tokens += Hit((at - c).getDistance() - disc, order)
    }
    for ((u, c) in destroyed) {
        val order = resultOrderAt(layer.marks, base(u.province), dislodged = true) ?: continue
        tokens += Hit((at - c).getDistance() - disc, order)
    }
    val tokenHit = tokens.filter { it.gap <= 0f }.minByOrNull { it.gap }
    val sign = visible.singleOrNull { shape ->
        val width = resultLineWidth(lineWidth, layer.marks.getOrNull(shape.index)?.own == true)
        when (shape.kind) {
            ResultKind.SupportMove -> shape.join?.let {
                val distance = (it - at).getDistance()
                val radius = width * 1.1f
                if (shape.failed) kotlin.math.abs(distance - radius) <= width * 0.35f + edge
                else distance <= radius
            }
            ResultKind.SupportHold -> {
                val ring = shape.held?.let {
                    kotlin.math.abs((it - at).getDistance() - token * HOLD_RING_RADIUS) <= width * 0.39f + edge
                } == true
                ring || (shape.holdCutRim != null && shape.cross?.let { cross ->
                    val arm = lineWidth * CROSS_ARM * shape.crossSize
                    val rim = lineWidth * (CROSS_STROKE + 1f + 2f * EDGE_SHARE) * shape.crossSize / 2f
                    val down = Offset(arm, arm)
                    val up = Offset(arm, -arm)
                    distanceToLine(at, listOf(cross - down, cross + down)) <= rim ||
                        distanceToLine(at, listOf(cross - up, cross + up)) <= rim
                } == true)
            }
            ResultKind.Retreat -> shape.retreatWings().let { corners ->
                corners.isNotEmpty() && distanceToLine(at, corners) <= width * 0.85f + edge
            }
            ResultKind.Convoy -> shape.convoyIcon?.let { (it - at).getDistance() <= width * CONVOY_ICON_RADIUS * shape.convoyIconScale }
            else -> null
        } == true
    }
    val heads = visible.filter { it.head?.covers(at, lineWidth) == true }
    heads.singleOrNull()?.let { head ->
        // A filled dot is drawn over its own move. Preserve its centre without
        // taking the head of an unrelated move that may be highlighted above it.
        if (head.kind == ResultKind.Move && sign?.kind == ResultKind.SupportMove && !sign.failed &&
            sign.join?.let { (it - at).getDistanceSquared() <= edge * edge } == true) {
            val supported = layer.marks.getOrNull(sign.index)?.order?.let(::movement)
            if (supported != null && layer.marks.getOrNull(head.index)?.order?.let(::movement) == supported) {
                return sign.index
            }
        }
        return head.index
    }
    if (sign != null && heads.isEmpty()) return sign.index
    if (tokenHit != null) return tokenHit.order
    visible.map { shape ->
        val badge = heldBadge(shape)
        val distance = if (badge == null) distanceToLine(at, shape.points)
        else distanceToClippedStroke(at, shape.points, badge, shape.heldBadgeRadius)
        shape.index to distance
    }.filter { it.second <= reach }.minByOrNull { it.second }?.let { return it.first }
    return tokens.filter { it.gap <= reach }.minByOrNull { it.gap }?.order
}

/**
 * The provinces the [linked] orders of [marks] name ([resultFocus]): under a pick their signs
 * (change rings, destroyed units, build silhouettes) keep full strength, the others fade.
 */
internal fun linkedProvinces(marks: List<ResultMark>, linked: Set<Int>): Set<String> =
    linked.flatMapTo(HashSet()) { i -> marks.getOrNull(i)?.let { resultFocus(it.order) }.orEmpty() }
