package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import io.github.ray.greatpowers.shared.anim.AnimSample
import io.github.ray.greatpowers.shared.model.StateDto
import kotlin.math.abs

/**
 * A supply centre as the map draws it: one sign per centre. With [badge], a unit stands on the
 * centre: the centre is a badge at the bottom-left corner of that unit's token at [at] (its unit
 * anchor, or its place in the turn animation; [scBadgeCentre]), and its dot is hidden. Otherwise
 * the centre is empty: a dot at its SC anchor [at]. [owner] is the centre's owner (null:
 * neutral), [own] marks the human's own centres, [alpha] follows a token that fades in or out.
 */
internal data class CentrePiece(
    val province: String,
    val at: Offset,
    val owner: String?,
    val own: Boolean,
    val badge: Boolean,
    val alpha: Float = 1f,
)

/**
 * The supply centres split into draw layers: [under] dots under the province names and the
 * tokens, [badges] over their tokens, [over] dots above the tokens and badges.
 */
internal class MarkerLayers(val badges: List<CentrePiece>, val under: List<CentrePiece>, val over: List<CentrePiece>)

/** Centre of the badge of a token [tokenSize] wide at [token] ([PieceSizes.BADGE_DX], [PieceSizes.BADGE_DY]). */
internal fun scBadgeCentre(token: Offset, tokenSize: Float): Offset =
    Offset(token.x + PieceSizes.BADGE_DX * tokenSize, token.y + PieceSizes.BADGE_DY * tokenSize)

/** Outer radius of a badge for marks of [markRadius]: its paper edge, wider around the own ring of the human's centre. */
internal fun scBadgeRadius(markRadius: Float, own: Boolean): Float {
    val mark = markRadius * PieceSizes.BADGE_MARK
    return (if (own) mark * PieceSizes.MARK_OWN else mark) + markRadius * (PieceSizes.BADGE_OUTER - PieceSizes.BADGE_MARK)
}

/**
 * True when a token of [tokenSize] at [token] may lie under part of a badge of [radius] at
 * [badge]: the token's box with its colour-blind mark or pink disc (0.75 token widths each way)
 * meets the badge's box.
 */
internal fun badgeMayReach(badge: Offset, radius: Float, token: Offset, tokenSize: Float): Boolean =
    tokenTouchesMarker(token, tokenSize * 1.5f, badge, radius)

/**
 * The pieces to draw again, each followed by its own badge, after all tokens and badges are
 * drawn, so that no badge stays over the token of another piece. A badge sits over its own
 * token's bottom-left corner and may reach a neighbour's token; that neighbour is drawn again,
 * and so is its badge. [at] are the token centres, [badge] the badge radius of each piece (0: no
 * badge), [tokenSize] the token width, one coordinate space for all. The result lists every
 * piece that another piece's badge may reach ([badgeMayReach]), each after the pieces whose
 * badges reach it (in a cycle, which only tokens on top of each other make, by index). With
 * [from], only the pieces reached from those, directly or through others.
 *
 * The reach only grows with the sizes, so pairs found at the largest size (the farthest zoom)
 * hold at every zoom: callers compute it once per board and draw a few tokens twice when close up.
 */
internal fun restackOrder(at: List<Offset>, badge: FloatArray, tokenSize: Float, from: Collection<Int>? = null): IntArray {
    val scratch = RestackScratch().apply { ensure(at.size) }
    restackOrderInto(at, badge, tokenSize, scratch, from)
    return scratch.order.copyOf(scratch.count)
}

/**
 * Buffers for [restackOrderInto], kept between animation frames so a frame allocates nothing for
 * the restack: the first [count] entries of [order] are the result; [badgeOf] and [radius] are
 * free for the caller's own per-piece data. They grow with the number of pieces.
 */
internal class RestackScratch {
    var order = IntArray(0)
        private set
    var count = 0
        private set
    var badgeOf = arrayOfNulls<CentrePiece>(0)
        private set
    var radius = FloatArray(0)
        private set
    private var reach = BooleanArray(0)
    private var wanted = BooleanArray(0)
    private var done = BooleanArray(0)
    private var waits = IntArray(0)
    private var stack = IntArray(0)

    /** Room for [n] pieces, with [badgeOf] and [radius] cleared for them. */
    fun ensure(n: Int) {
        if (order.size < n) {
            order = IntArray(n)
            badgeOf = arrayOfNulls(n)
            radius = FloatArray(n)
            reach = BooleanArray(n * n)
            wanted = BooleanArray(n)
            done = BooleanArray(n)
            waits = IntArray(n)
            stack = IntArray(n)
        }
        for (i in 0 until n) {
            badgeOf[i] = null
            radius[i] = 0f
        }
    }

    /** [restackOrder] into [order], after [ensure] for at least as many pieces; [badge] may be longer than [at]. */
    fun fill(at: List<Offset>, badge: FloatArray, tokenSize: Float, from: Collection<Int>?) {
        val n = at.size
        check(order.size >= n) { "ensure($n) first" }
        for (i in 0 until n) {
            wanted[i] = false
            done[i] = false
            waits[i] = 0
        }
        for (i in 0 until n) {
            val c = if (badge[i] > 0f) scBadgeCentre(at[i], tokenSize) else Offset.Zero
            for (j in 0 until n) reach[i * n + j] = badge[i] > 0f && j != i && badgeMayReach(c, badge[i], at[j], tokenSize)
        }
        if (from == null) {
            for (i in 0 until n) for (j in 0 until n) if (reach[i * n + j]) wanted[j] = true
        } else {
            // Every piece reached from [from], directly or through others.
            var top = 0
            for (i in from) for (j in 0 until n) if (reach[i * n + j] && !wanted[j]) {
                wanted[j] = true
                stack[top++] = j
            }
            while (top > 0) {
                val i = stack[--top]
                for (j in 0 until n) if (reach[i * n + j] && !wanted[j]) {
                    wanted[j] = true
                    stack[top++] = j
                }
            }
        }
        // Kahn's order over the wanted pieces: a piece waits for every wanted piece whose badge reaches it.
        for (i in 0 until n) if (wanted[i]) for (j in 0 until n) if (reach[i * n + j] && wanted[j]) waits[j]++
        count = 0
        while (true) {
            var next = -1
            for (k in 0 until n) if (wanted[k] && !done[k] && waits[k] == 0) { next = k; break }
            if (next < 0) for (k in 0 until n) if (wanted[k] && !done[k]) { next = k; break }
            if (next < 0) break
            done[next] = true
            order[count++] = next
            for (j in 0 until n) if (reach[next * n + j] && wanted[j]) waits[j]--
        }
    }
}

/** [restackOrder] into the buffers of [scratch] ([RestackScratch.order], [RestackScratch.count]). */
internal fun restackOrderInto(at: List<Offset>, badge: FloatArray, tokenSize: Float, scratch: RestackScratch, from: Collection<Int>? = null) =
    scratch.fill(at, badge, tokenSize, from)

/**
 * The centre of every SC anchor in [scAnchors] (base province ids): a badge when [occupied] (base
 * id → token position) has a token on it, else a dot. [owners] maps a centre to its owner; a
 * centre owned by [human] is marked own (an empty [human], a bots-only game, has none).
 */
internal fun centrePieces(scAnchors: Map<String, Offset>, occupied: Map<String, Offset>, owners: Map<String, String>, human: String): List<CentrePiece> =
    scAnchors.map { (id, sc) ->
        val owner = owners[id]?.takeIf { it.isNotEmpty() }
        val own = owner != null && owner == human
        val on = occupied[id]
        if (on != null) CentrePiece(id, on, owner, own, badge = true) else CentrePiece(id, sc, owner, own, badge = false)
    }

/**
 * The centres of [state]: a unit on a coast (`stp/nc`) stands on its base province's centre. A
 * dislodged unit stands beside its province on its pink disc and carries no badge.
 */
internal fun centrePieces(model: MapModel, state: StateDto): List<CentrePiece> {
    val occupied = HashMap<String, Offset>()
    for (u in state.units) model.unitAnchor(u.province)?.let { occupied[u.province.substringBefore('/')] = it }
    return centrePieces(model.scAnchors(), occupied, state.supplyCenters, state.human)
}

/**
 * The centres in one turn-animation frame [sample]. A token carries its badge while it moves: it
 * stands on the centre of its `province` (the start until it arrives). A dislodged token, or
 * one sliding to its pink disc, has no badge. [owners] are the owners
 * before the turn; each ownership wipe hands its centre to the new owner halfway through. A
 * centre whose token fades in or out has both its badge and its dot, with alphas adding to 1.
 */
internal fun animCentrePieces(scAnchors: Map<String, Offset>, sample: AnimSample, owners: Map<String, String>, human: String): List<CentrePiece> {
    val occupied = HashMap<String, Offset>()
    val alpha = HashMap<String, Float>()
    for (t in sample.tokens) {
        // The loser of a dislodgement still shares the province with the winner while it
        // slides to its pink disc: the badge stays with the unit that holds the centre.
        if (t.dislodged || t.sliding || t.alpha <= MIN_PIECE_ALPHA) continue
        val base = t.province.substringBefore('/')
        occupied[base] = t.at
        alpha[base] = t.alpha
    }
    val now = if (sample.wipes.isEmpty()) {
        owners
    } else {
        HashMap(owners).apply {
            for (w in sample.wipes) if (w.progress >= 0.5f) {
                if (w.toNation.isEmpty()) remove(w.province) else put(w.province, w.toNation)
            }
        }
    }
    // A token fading in (a build) or out (a disband) cross-fades its badge with the dot.
    return centrePieces(scAnchors, occupied, now, human).flatMap { c ->
        val a = alpha[c.province] ?: 1f
        if (!c.badge || a >= 1f) listOf(c) else listOf(c.copy(alpha = a), c.copy(at = scAnchors.getValue(c.province), badge = false, alpha = 1f - a))
    }
}

/** Below this alpha a fading token no longer holds its centre. */
internal const val MIN_PIECE_ALPHA = 0.02f

/**
 * True when a token of [tokenSize] at [token] may cover any part of a marker of [markerRadius]
 * at [marker]: the token's square bounding box overlaps the marker's.
 */
internal fun tokenTouchesMarker(token: Offset, tokenSize: Float, marker: Offset, markerRadius: Float): Boolean {
    val reach = tokenSize / 2f + markerRadius
    return abs(token.x - marker.x) < reach && abs(token.y - marker.y) < reach
}

/**
 * Splits [pieces] into layers. Every dot that a token of [tokenSize] at [tokens] or a badge
 * touches goes to [MarkerLayers.over], so it is drawn above the tokens and badges at its own
 * anchor and stays visible; the others stay under the tokens and the province names
 * ([overlayLayers]). Dots have [markerRadius] (own ones [PieceSizes.MARK_OWN] times more), badges
 * [scBadgeRadius]; one coordinate space for all.
 */
internal fun layerCentres(pieces: List<CentrePiece>, tokens: List<Offset>, markerRadius: Float, tokenSize: Float): MarkerLayers {
    val badges = pieces.filter { it.badge }
    val (over, under) = pieces.filter { !it.badge }.partition { m ->
        val r = if (m.own) markerRadius * PieceSizes.MARK_OWN else markerRadius
        tokens.any { tokenTouchesMarker(it, tokenSize, m.at, r) } ||
            badges.any { tokenTouchesMarker(scBadgeCentre(it.at, tokenSize), 2f * scBadgeRadius(markerRadius, it.own), m.at, r) }
    }
    return MarkerLayers(badges, under, over)
}
