package io.github.ray.greatpowers.shared.map

import kotlin.test.Test
import kotlin.test.assertEquals

/** One size source for the map pieces: drawing and the name layout read the same numbers. */
class PieceSizesTest {
    @Test
    fun drawingAndNameLayoutUseTheSameTokenSize() {
        assertEquals(PieceSizes.TOKEN_DP, TOKEN_SIZE.value)
        assertEquals(PieceSizes.MARK_DP, SC_RADIUS.value)
        // One map pixel per dp at zoom 1: the layout's token is the drawn token.
        assertEquals(PieceSizes.TOKEN_DP, ProvinceLabelLayout.tokenMap(1f, 1f), 1e-4f)
        assertEquals(tokenContentPx(PieceSizes.TOKEN_DP, 3f), ProvinceLabelLayout.tokenMap(3f, 1f), 1e-4f)
    }

    /** Owner (2026-12-14): the empty centre dots grow 1.5× to be seen at a glance; the badges on tokens keep the 4-dp mark size. */
    @Test
    fun emptyDotsGrewAndBadgesKeptTheirSize() {
        assertEquals(6f, PieceSizes.MARK_DP)
        assertEquals(4f, PieceSizes.BADGE_BASE_DP)
        assertEquals(4f * 1.28f, scBadgeRadius(PieceSizes.MARK_DP, own = false), 1e-4f)
    }

    @Test
    fun theRingIsWiderThanItsToken() {
        assertEquals(PieceSizes.TOKEN_DP * PieceSizes.RING_OUTER, PieceSizes.RING_DP, 1e-4f)
        assert(PieceSizes.RING_OUTER > 1.3f)
    }

    @Test
    fun theNameLayoutReachesAsFarAsTheBadgeOfTheHumansOwnCentre() {
        // The K3 ring is gone (queue 8): the own badge reaches 13.2 dp left and 12.3 dp down at zoom 1.
        val t = PieceSizes.TOKEN_DP
        val badge = scBadgeCentre(androidx.compose.ui.geometry.Offset.Zero, t)
        val r = scBadgeRadius(PieceSizes.MARK_DP, own = true)
        assertEquals(-badge.x + r, PieceReach.OnCentre.left * t, 1e-3f)
        assertEquals(badge.y + r, PieceReach.OnCentre.down * t, 1e-3f)
        assertEquals(13.17f, PieceReach.OnCentre.left * t, 0.01f)
        assertEquals(12.27f, PieceReach.OnCentre.down * t, 0.01f)
        // The colour-blind mark at the top right, with half its ink edge.
        assert(PieceReach.Token.right > PieceSizes.POWER_MARK_AT + PieceSizes.POWER_MARK_RADIUS)
    }
}
