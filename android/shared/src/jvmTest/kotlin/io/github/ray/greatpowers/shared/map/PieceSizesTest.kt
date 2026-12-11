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

    @Test
    fun theRingIsWiderThanItsToken() {
        assertEquals(PieceSizes.TOKEN_DP * PieceSizes.RING_OUTER, PieceSizes.RING_DP, 1e-4f)
        assert(PieceSizes.RING_OUTER > 1.3f)
    }
}
