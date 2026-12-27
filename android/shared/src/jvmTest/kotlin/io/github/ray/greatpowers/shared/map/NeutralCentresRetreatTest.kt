package io.github.ray.greatpowers.shared.map

import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.ui.ResultMark
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NeutralCentresRetreatTest {
    @Test fun englishChannelApproachKeepsTheNeutralPip() =
        audit("atlanticcolonies", "ech", "lon", "Fleet", claimedMustClear = true)

    @Test fun jacksonvilleApproachKeepsTheNeutralPip() =
        audit("civilwar", "jac", "tam", "Army")

    private fun audit(map: String, from: String, to: String, kind: String, claimedMustClear: Boolean = false) {
        val model = ShippedMap.modelOf(map)
        val powers = model.json.powers.keys.take(2)
        val centreOwner = powers.first()
        val tokenOwner = powers.last()
        val zoom = 4f
        val line = RESULT_LINE_WIDTH.value * 2f
        val tokenPx = PieceSizes.TOKEN_DP * 2f
        val token = tokenContentPx(tokenPx, zoom)
        val w = line / planZoom(zoom)
        val edge = w * EDGE_SHARE
        val width = resultLineWidth(w, own = true)
        val cap = width / 2f + edge
        val dot = token * PieceSizes.MARK_DP / PieceSizes.TOKEN_DP
        val markers = model.scAnchors().filterKeys { it !in setOf(from, to) }
        val owned = listOf(from, to).filter { it in model.scAnchors() }.associateWith { centreOwner }
        val units = listOf(UnitDto(from, tokenOwner, kind), UnitDto(to, centreOwner, kind))
        val mark = ResultMark(listOf(from, "Move", to), centreOwner, "success", true)
        val game = ResultsLayer(units, emptyList(), owned, listOf(mark), emptyList(), startBeside = setOf(from))
        val fit = minOf(1280f / model.width, 600f / model.height)
        fun distances(layer: ResultsLayer): Pair<ResultShape, Map<String, Float>> {
            val shape = plannedResults(model, layer, fit, zoom, tokenPx, line, centreOwner).single()
            val h = checkNotNull(shape.head)
            val triangle = headTriangle(h)
            val stem = trimEnd(shape.points, retreatShaftCut(h.length, cap))
            val wings = shape.retreatWings()
            val wingRadius = .85f * minOf(width, h.length * .30f) + minOf(width * .25f, h.length * .07f)
            assertEquals(to, model.provinceAt(h.tip / fit))
            return shape to markers.mapValues { (_, point) ->
                val at = point * fit
                val headDist = distanceToLine(at, triangle + h.tip)
                val signed = if (touchesConvoyHead(at, 0f, triangle)) -headDist else headDist
                minOf(distanceToLine(at, stem) - cap, signed - edge, distanceToLine(at, wings) - wingRadius)
            }
        }
        // Missing ownership and explicit neutral ownership both retain every unoccupied map anchor.
        val (shape, distances) = distances(game)
        val (neutral, explicit) = distances(game.copy(centres = markers.keys.associateWith { "" } + owned))
        assertEquals(shape, neutral)
        assertEquals(distances, explicit)
        assertTrue(distances.values.all { (it - dot * MARK_DOT) * zoom > -.05f }, "neutral pip")
        val nearest = distances.minBy { it.value }
        val (_, claimedDistances) = distances(game.copy(centres = owned + (nearest.key to tokenOwner)))
        val ownedGap = (claimedDistances.getValue(nearest.key) - dot) * zoom
        assertTrue((claimedDistances.getValue(nearest.key) - dot * MARK_DOT) * zoom > -.05f, "owned pip")
        if (claimedMustClear) assertTrue(ownedGap > -.05f, "the owned dot keeps its full ring")
    }
}
