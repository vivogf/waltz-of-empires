package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ShortSupportedMovePickTest {
    @Test fun theShortTyroliaShaftDoesNotShareItsTapWithTriestesSupport() {
        val model = ShippedMap.model
        val view = BusyF1904.view
        val layer = ResultsLayer(view.after.units, view.retreating, view.centresBefore,
            view.marks, view.centreChanges, view.retreatStarts, view.destroyed)
        // The settled phone view frames Venice when Trieste's support is selected.
        val fit = 720f / model.height
        val zoom = 2.0806208f
        val offset = Offset(180.19531f, -734.6953f)
        val width = RESULT_LINE_WIDTH.value * 2f
        val token = PieceSizes.TOKEN_DP * 2f
        val shapes = plannedResults(model, layer, fit, zoom, token, width, "England")
        val move = shapes.single { view.marks[it.index].order == listOf("tyr", "Move", "ven") }
        val support = shapes.single { view.marks[it.index].order == listOf("tri", "Support", "tyr", "ven") }
        val head = assertNotNull(move.head)
        val join = assertNotNull(support.join)
        assertTrue(head.open)
        assertEquals(join, support.points.last())
        assertTrue(distanceToLine(join, move.points) < 0.001f)
        fun rounded(point: Offset): Offset {
            val screen = offset + point * zoom
            return (Offset(screen.x.roundToInt().toFloat(), screen.y.roundToInt().toFloat()) - offset) / zoom
        }
        fun pick(point: Offset, reach: Float) =
            pickResult(model, layer, shapes, emptyList(), point, fit, tokenContentPx(token, zoom), reach, width / zoom)

        val shaft = pointAt(move.points, 0.3f)
        assertEquals(move.index, pick(shaft, 0f), "the shaft picks its move")
        assertEquals(move.index, pick(rounded(shaft), RESULT_TAP_REACH.value * 2f / zoom), "the rounded shaft tap")
        assertEquals(support.index, pick(join, 0f), "the support dot picks its support")
        assertEquals(support.index, pick(rounded(join), 0f), "the rounded support dot picks its support")
        assertEquals(move.index, pick(rounded(head.tip), 0f), "the arrow tip picks its move")
    }
}
