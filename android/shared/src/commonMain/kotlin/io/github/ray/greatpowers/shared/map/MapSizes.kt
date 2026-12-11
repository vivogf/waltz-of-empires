package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.unit.dp

/**
 * The one source of the sizes of the pieces on the map, in dp at zoom 1. The map draws with
 * them ([MapView], [TurnPieces], [MapStamps]) and [ProvinceLabelLayout] keeps the names clear of
 * them; a second copy of a number would let a piece cover a name unnoticed. Pieces grow with
 * the zoom by `zoom ^` [GROWTH] on screen.
 */
object PieceSizes {
    /** Width of a unit token. */
    const val TOKEN_DP = 15f

    /** Radius of an empty supply-centre mark, to the outside of its ink edge. */
    const val MARK_DP = 4f

    /** Outer radius of the gold ring of the human's empty centre, in mark radii. */
    const val MARK_GOLD = 1.38f

    /**
     * Outer diameter of the ring around a token on a supply centre, gold ring included, in token
     * widths (so also the ring's outer radius in token radii).
     */
    const val RING_OUTER = 1.62f

    /** Outer diameter of the ring around a token on a supply centre, gold ring included. */
    const val RING_DP = TOKEN_DP * RING_OUTER

    /** Screen size of a piece = its size here × zoom ^ GROWTH. */
    const val GROWTH = 0.35f

    /** Radius of the red disc under a dislodged unit, in token widths. */
    const val DISLODGED_RADIUS = 0.58f

    /** Width of the ink edge of that disc, in token widths. */
    const val DISLODGED_STROKE = 0.07f

    /**
     * Distance between a dislodged unit and its province's unit anchor, in token widths. Larger
     * shifts put the token (and its tap area) over the neighbours' anchors at 1× (hel and the
     * retreat target kie next to hol); RetreatAdjustSizesTest checks that they stay clear.
     */
    const val DISLODGED_SHIFT = 0.72f
}

internal val TOKEN_SIZE = PieceSizes.TOKEN_DP.dp
internal val SC_RADIUS = PieceSizes.MARK_DP.dp
