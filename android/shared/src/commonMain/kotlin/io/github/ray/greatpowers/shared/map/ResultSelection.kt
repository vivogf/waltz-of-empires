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

/**
 * The order a tap at [at] picks in the turn results [layer], or null (nothing there): a token
 * under the finger first (its unit's order, [resultOrderAt]), then the nearest line within
 * [reach] of the finger ([shapes], as drawn), then the nearest token within [reach]. Tokens are
 * the units on the shown board, the dislodged units' discs and the destroyed units ([destroyed]).
 * Content pixels: a map pixel is [fit] of them, a token [token] wide.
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
): Int? {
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
    tokens.filter { it.gap <= 0f }.minByOrNull { it.gap }?.let { return it.order }
    shapes.map { it.index to distanceToLine(at, it.points) }.filter { it.second <= reach }.minByOrNull { it.second }?.let { return it.first }
    return tokens.filter { it.gap <= reach }.minByOrNull { it.gap }?.order
}

/**
 * The provinces the [linked] orders of [marks] name ([resultFocus]): under a pick their signs
 * (change rings, destroyed units, build silhouettes) keep full strength, the others fade.
 */
internal fun linkedProvinces(marks: List<ResultMark>, linked: Set<Int>): Set<String> =
    linked.flatMapTo(HashSet()) { i -> marks.getOrNull(i)?.let { resultFocus(it.order) }.orEmpty() }
