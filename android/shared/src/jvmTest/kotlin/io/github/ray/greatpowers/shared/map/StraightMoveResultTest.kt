package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import io.github.ray.greatpowers.shared.model.MoveDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.ui.ResultMark
import kotlin.math.abs
import kotlin.math.round
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class StraightMoveResultTest {
    @Test fun anUnopposedSuccessfulMoveFollowsTheUnitAnchors() {
        val moves = listOf(
            "classical" to MoveDto("bre", "par", "France", "Army"),
            "classical" to MoveDto("kie", "den", "Germany", "Fleet"),
            "civilwar" to MoveDto("ten", "ric", "Confederacy", "Army"),
            "civilwar" to MoveDto("jac", "geo", "Confederacy", "Fleet"),
        )
        val maps = moves.map { it.first }.distinct().associateWith(ShippedMap::modelOf)
        for ((mapId, move) in moves) {
            val model = maps.getValue(mapId)
            val fit = MapViewport.fitScale(model.width, model.height, 1280f, 600f)
            val a = assertNotNull(model.unitAnchor(move.from)) * fit
            val b = assertNotNull(model.unitAnchor(move.to)) * fit
            val axis = (b - a) / (b - a).getDistance()
            val order = listOf(move.from, "Move", move.to)
            assertTrue(move.to in model.scAnchors(), "$mapId $order must arrive on a centre badge")
            val layer = ResultsLayer(
                units = listOf(UnitDto(move.to, move.nation, move.type)),
                retreating = emptyList(),
                centres = mapOf(move.from to move.nation, move.to to move.nation),
                marks = listOf(ResultMark(order, move.nation, "success", own = true)),
                centreChanges = emptyList(),
            )
            for (zoom in listOf(1f, 2f, 4f, MapViewport.MAX_MANUAL_ZOOM)) {
                val label = "$mapId ${move.type} $order at $zoom×"
                val token = tokenContentPx(2f * PieceSizes.TOKEN_DP, zoom)
                val width = 2f * RESULT_LINE_WIDTH.value / zoom
                val reach = 2f * RESULT_TAP_REACH.value / zoom
                val shapes = planResults(model, layer, fit, token, width, move.nation)
                val shape = shapes.single()
                assertEquals(0, shape.index, label)
                assertEquals(ResultKind.Move, shape.kind, label)
                val head = assertNotNull(shape.head, label)
                assertFalse(head.open, label)
                assertTrue(head.length > 0f, label)
                assertEquals(head.tip, shape.points.last(), label)
                assertTrue((head.direction - axis).getDistance() < 0.0001f, "$label head turned")

                // Compare the complete path to the anchors, allowing only float rounding.
                val tolerance = 0.001f
                val distances = shape.points.map {
                    val d = it - a
                    assertTrue(abs(d.x * axis.y - d.y * axis.x) < tolerance, "$label line bent at $it")
                    d.x * axis.x + d.y * axis.y
                }
                assertTrue(distances.first() >= -tolerance && distances.last() <= (b - a).getDistance() + tolerance, label)
                assertTrue(distances.last() > distances.first(), "$label empty line")
                assertTrue(distances.zipWithNext().all { (p, q) -> q + tolerance >= p }, "$label line doubles back")

                // Centre the viewport on the two provinces and check the rounded screen tap too.
                val offset = Offset(640f, 300f) - (a + b) * (zoom / 2f)
                val screenTip = head.tip * zoom + offset
                val rounded = Offset(round(screenTip.x), round(screenTip.y))
                for (at in listOf(head.tip, (rounded - offset) / zoom)) {
                    assertEquals(shape.index, pickResult(model, layer, shapes, emptyList(), at, fit, token, reach, width), label)
                }
            }
        }
    }
}
