package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import io.github.ray.greatpowers.shared.anim.AnimSample
import io.github.ray.greatpowers.shared.model.StateDto
import kotlin.math.abs

/**
 * A supply centre as the map draws it (K3). With [ring], a unit stands on the centre: the centre
 * is a ring around that unit's token at [at] (its unit anchor, or its place in the turn
 * animation). Otherwise the centre is empty: a mark at its SC anchor [at]. [owner] is the
 * centre's owner (null: neutral), [gold] marks the human's own centres, [alpha] follows a token
 * that fades in or out.
 */
internal data class CentrePiece(
    val province: String,
    val at: Offset,
    val owner: String?,
    val gold: Boolean,
    val ring: Boolean,
    val alpha: Float = 1f,
)

/**
 * The supply centres split into draw layers: [rings] under the province names and the tokens,
 * [under] marks under the rings, [over] marks above the tokens.
 */
internal class MarkerLayers(val rings: List<CentrePiece>, val under: List<CentrePiece>, val over: List<CentrePiece>)

/**
 * The centre of every SC anchor in [scAnchors] (base province ids): a ring when [occupied] (base
 * id → token position) has a token on it, else an empty mark. [owners] maps a centre to its owner;
 * a centre owned by [human] gets gold (an empty [human], a bots-only game, gets none).
 */
internal fun centrePieces(scAnchors: Map<String, Offset>, occupied: Map<String, Offset>, owners: Map<String, String>, human: String): List<CentrePiece> =
    scAnchors.map { (id, sc) ->
        val owner = owners[id]?.takeIf { it.isNotEmpty() }
        val gold = owner != null && owner == human
        val on = occupied[id]
        if (on != null) CentrePiece(id, on, owner, gold, ring = true) else CentrePiece(id, sc, owner, gold, ring = false)
    }

/**
 * The centres of [state]: a unit on a coast (`stp/nc`) stands on its base province's centre. A
 * dislodged unit stands beside its province on its red disc and gets no ring.
 */
internal fun centrePieces(model: MapModel, state: StateDto): List<CentrePiece> {
    val occupied = HashMap<String, Offset>()
    for (u in state.units) model.unitAnchor(u.province)?.let { occupied[u.province.substringBefore('/')] = it }
    return centrePieces(model.scAnchors(), occupied, state.supplyCenters, state.human)
}

/**
 * The centres in one turn-animation frame [sample]. A token carries its ring while it moves: it
 * stands on the centre of its `province` (the start until it arrives). A dislodged token, or
 * one sliding to its red disc, has no ring. [owners] are the owners
 * before the turn; each ownership wipe hands its centre to the new owner halfway through. A
 * centre whose token fades in or out has both its ring and its mark, with alphas adding to 1.
 */
internal fun animCentrePieces(scAnchors: Map<String, Offset>, sample: AnimSample, owners: Map<String, String>, human: String): List<CentrePiece> {
    val occupied = HashMap<String, Offset>()
    val alpha = HashMap<String, Float>()
    for (t in sample.tokens) {
        // The loser of a dislodgement still shares the province with the winner while it
        // slides to its red disc: the ring stays with the unit that holds the centre.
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
    // A token fading in (a build) or out (a disband) cross-fades its ring with the empty mark.
    return centrePieces(scAnchors, occupied, now, human).flatMap { c ->
        val a = alpha[c.province] ?: 1f
        if (!c.ring || a >= 1f) listOf(c) else listOf(c.copy(alpha = a), c.copy(at = scAnchors.getValue(c.province), ring = false, alpha = 1f - a))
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
 * Splits [pieces] into layers. Every empty-centre mark that a token of [tokenSize] at [tokens] or
 * a ring touches goes to [MarkerLayers.over], so it is drawn above the tokens at its own anchor
 * and stays visible; the others stay under the tokens and the province names ([overlayLayers]). Marks have [markerRadius] (gold ones [PieceSizes.MARK_GOLD]
 * times more), rings [PieceSizes.RING_OUTER] token widths; one coordinate space for all.
 */
internal fun layerCentres(pieces: List<CentrePiece>, tokens: List<Offset>, markerRadius: Float, tokenSize: Float): MarkerLayers {
    val rings = pieces.filter { it.ring }
    val ringSize = tokenSize * PieceSizes.RING_OUTER
    val (over, under) = pieces.filter { !it.ring }.partition { m ->
        val r = if (m.gold) markerRadius * PieceSizes.MARK_GOLD else markerRadius
        tokens.any { tokenTouchesMarker(it, tokenSize, m.at, r) } || rings.any { tokenTouchesMarker(it.at, ringSize, m.at, r) }
    }
    return MarkerLayers(rings, under, over)
}
