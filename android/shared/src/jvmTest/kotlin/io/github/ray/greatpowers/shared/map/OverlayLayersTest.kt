package io.github.ray.greatpowers.shared.map

import io.github.ray.greatpowers.shared.map.OverlayLayer.Badges
import io.github.ray.greatpowers.shared.map.OverlayLayer.ChangeRings
import io.github.ray.greatpowers.shared.map.OverlayLayer.Dislodged
import io.github.ray.greatpowers.shared.map.OverlayLayer.MarkersOver
import io.github.ray.greatpowers.shared.map.OverlayLayer.MarkersUnder
import io.github.ray.greatpowers.shared.map.OverlayLayer.ProvinceLabels
import io.github.ray.greatpowers.shared.map.OverlayLayer.Tokens
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Draw order of the map overlay above the fills and borders (architecture §5.2, §6.1). */
class OverlayLayersTest {
    @Test
    fun scMarkersAreDrawnUnderProvinceNames() {
        assertEquals(listOf(MarkersUnder, ProvinceLabels, Tokens, Badges, MarkersOver, ChangeRings, Dislodged), overlayLayers())
    }

    /** VAL-BORD-011: the border tiles lie over the fills and patterns and under every piece and the selection. */
    @Test
    fun bordersAreDrawnBetweenTheOverlayTilesAndThePieces() {
        assertEquals(
            listOf(
                MapContentLayer.PaperTiles, MapContentLayer.ReliefTiles, MapContentLayer.Overlay, MapContentLayer.Borders,
                MapContentLayer.Crossings, MapContentLayer.Pieces, MapContentLayer.TurnPieces, MapContentLayer.Targets, MapContentLayer.Selection, MapContentLayer.Results, MapContentLayer.Orders,
            ),
            mapContentLayers(),
        )
    }

    @Test
    fun badgesAreDrawnOverTheirTokens() {
        // A badge sits on its token's bottom-left corner: under the token it would be half hidden.
        // A dot that a badge touches still goes above it.
        val order = overlayLayers()
        assertTrue(order.indexOf(Badges) > order.indexOf(Tokens))
        assertTrue(order.indexOf(Badges) < order.indexOf(MarkersOver))
    }
}
