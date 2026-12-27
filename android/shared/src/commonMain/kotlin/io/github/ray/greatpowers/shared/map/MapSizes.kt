package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.unit.dp
import kotlin.math.pow

/**
 * The one source of the sizes of the pieces on the map, in dp at zoom 1. The map draws with
 * them ([MapView], [TurnPieces], [MapStamps]) and [ProvinceLabelLayout] keeps the names clear of
 * them; a second copy of a number would let a piece cover a name unnoticed. Pieces grow with
 * the zoom by `zoom ^` [GROWTH] up to the camera limit. Beyond it the map keeps
 * growing while pieces stay the same size on screen.
 */
object PieceSizes {
    /** Width of a unit token. */
    const val TOKEN_DP = 15f

    /** Radius of an empty supply-centre mark, to the outside of its ink edge: 1.5 × the first 4 dp, to be seen at a glance (owner, 2026-12-14). */
    const val MARK_DP = 6f

    /**
     * The mark radius a badge on a token is sized from: the first 4 dp. A badge from [MARK_DP]
     * would hide the token's ship or army and push the names beside the token smaller.
     */
    const val BADGE_BASE_DP = 4f

    /** Outer radius of the ring (white in a dark frame) of the human's own centre, in mark radii. */
    const val MARK_OWN = 1.38f

    /** Centre of the supply-centre badge of a token on a centre, from the token centre in token widths (y down): its bottom-left corner. */
    const val BADGE_DX = -0.43f
    const val BADGE_DY = 0.37f

    /** Radius of the centre's mark inside a badge, in mark radii ([MARK_DP]): 1.05 [BADGE_BASE_DP] radii. */
    const val BADGE_MARK = 1.05f * BADGE_BASE_DP / MARK_DP

    /** Outer radius of a badge's paper edge, in mark radii (the own ring of the human's centre reaches further): 1.28 [BADGE_BASE_DP] radii. */
    const val BADGE_OUTER = 1.28f * BADGE_BASE_DP / MARK_DP

    /**
     * The square, in token widths, of the old ring around a token on a supply centre, 12.15 dp
     * each way. The result arrows keep their room to it and the gesture test its tap margin; the
     * name layout reserves the badge itself ([PieceReach]).
     */
    const val RING_OUTER = 1.62f

    /** [RING_OUTER] in dp. */
    const val RING_DP = TOKEN_DP * RING_OUTER

    /** Centre of the colour-blind power mark, right and up from the token centre, in token widths ([drawUnitToken]). */
    const val POWER_MARK_AT = 0.4f

    /** Radius of the colour-blind power mark in token widths, to the middle of its ink edge. */
    const val POWER_MARK_RADIUS = 0.3f

    /**
     * How far a unit's piece reaches from its token centre, in token widths, for the name layout
     * ([PieceReach]): the token ([REACH_TOKEN]), its colour-blind mark at the top right with half
     * its edge ([REACH_MARK]), and on a supply centre its badge at the bottom left, as large as
     * the badge of the human's own centre ([REACH_BADGE]: 13.2 dp left, 12.3 dp down at zoom 1).
     */
    const val REACH_TOKEN = 0.5f
    const val REACH_MARK = POWER_MARK_AT + POWER_MARK_RADIUS * 1.08f
    const val REACH_BADGE = (MARK_DP / TOKEN_DP) * (BADGE_MARK * MARK_OWN + BADGE_OUTER - BADGE_MARK)

    /** Screen size of a piece = its size here × zoom ^ GROWTH. */
    const val GROWTH = 0.35f

    fun screenScale(zoom: Float): Float = zoom.coerceAtMost(MapViewport.MAX_ZOOM).pow(GROWTH)

    /** Radius of the pink disc under a dislodged unit, in token widths. */
    const val DISLODGED_RADIUS = 0.58f

    /** Width of the ink edge of that disc, in token widths. */
    const val DISLODGED_STROKE = 0.07f

    /**
     * Distance between a dislodged unit and its province's unit anchor, in token widths. Larger
     * shifts put the token (and its tap area) over the neighbours' anchors at 1× (hel and the
     * retreat target kie next to hol); RetreatAdjustSizesTest checks that they stay clear.
     */
    const val DISLODGED_SHIFT = 0.72f

    /** Radius of an empty supply-centre dot for the name layout, in mark radii: as large as the human's own, with its ring. */
    const val REACH_DOT = MARK_OWN
}

/**
 * The box a unit's piece covers around its token centre, in token widths, y down
 * ([PieceSizes.REACH_TOKEN]). [OnCentre] adds the supply-centre badge at the bottom left.
 */
class PieceReach(val left: Float, val right: Float, val up: Float, val down: Float) {
    companion object {
        val Token = PieceReach(PieceSizes.REACH_TOKEN, PieceSizes.REACH_MARK, PieceSizes.REACH_MARK, PieceSizes.REACH_TOKEN)
        val OnCentre = PieceReach(
            maxOf(PieceSizes.REACH_TOKEN, -PieceSizes.BADGE_DX + PieceSizes.REACH_BADGE), PieceSizes.REACH_MARK, PieceSizes.REACH_MARK,
            maxOf(PieceSizes.REACH_TOKEN, PieceSizes.BADGE_DY + PieceSizes.REACH_BADGE),
        )

        /** The piece of a unit on a supply centre ([onCentre]) or not. */
        fun of(onCentre: Boolean) = if (onCentre) OnCentre else Token
    }
}

internal val TOKEN_SIZE = PieceSizes.TOKEN_DP.dp
internal val SC_RADIUS = PieceSizes.MARK_DP.dp
