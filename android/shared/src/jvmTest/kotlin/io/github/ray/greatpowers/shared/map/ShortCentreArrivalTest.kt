package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.ui.ResultMark
import kotlin.math.abs
import kotlin.math.round
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ShortCentreArrivalTest {
    @Test
    fun armyAndFleetClearBothCentresOnTheShortMoveIntoMassachusetts() {
        val model = ShippedMap.modelOf("civilwar")
        val fit = MapViewport.fitScale(model.width, model.height, 1280f, 600f)
        val zoom = 4f
        val token = tokenContentPx(PieceSizes.TOKEN_DP * 2f, zoom)
        val width = RESULT_LINE_WIDTH.value * 2f / zoom
        val reach = RESULT_TAP_REACH.value * 2f / zoom
        val dot = token * PieceSizes.MARK_DP / PieceSizes.TOKEN_DP
        val origin = checkNotNull(model.unitAnchor("nyc")) * fit
        val arrival = checkNotNull(model.unitAnchor("mas")) * fit
        val badge = scBadgeCentre(arrival, token)
        val badgeRadius = scBadgeRadius(dot, own = false)
        val offset = Offset((1280f - model.width * fit * zoom) / 2, (600f - model.height * fit * zoom) / 2)
        val nation = model.json.powers.keys.first()
        for (type in listOf("Army", "Fleet")) {
            val layer = ResultsLayer(
                listOf(UnitDto("mas", nation, type)), emptyList(), mapOf("nyc" to nation),
                listOf(ResultMark(listOf("nyc", "Move", "mas"), nation, "success", true)), emptyList(),
            )
            val shapes = planResults(model, layer, fit, token, width, nation)
            val shape = shapes.single()
            val head = checkNotNull(shape.head)
            assertEquals("mas", model.provinceAt(head.tip / fit), type)
            assertTrue(head.length * zoom >= 10f, "$type arrow must have a legible head")
            val dotRadius = dot * PieceSizes.MARK_OWN
            assertTrue((shape.points.first() - origin).getDistance() >= dotRadius, "$type starts under its own dot")
            assertTrue(headTriangle(head).all { (it - badge).getDistance() >= badgeRadius - 0.001f },
                "$type head covers the destination's badge")
            assertTrue(headTriangle(head).all { (it - origin).getDistance() >= dotRadius }, "$type head covers the source dot")
            val outward = head.tip - arrival
            val tokenContact = tokenEdge(type == "Fleet", token, outward / outward.getDistance())
            assertTrue(abs(outward.getDistance() - tokenContact) * zoom < 0.2f, "$type tip must meet the unit")
            val tip = head.tip * zoom + offset
            val rounded = (Offset(round(tip.x), round(tip.y)) - offset) / zoom
            for (at in listOf(head.tip, rounded)) {
                assertEquals(0, pickResult(model, layer, shapes, emptyList(), at, fit, token, reach, width), type)
            }
        }
    }
}
