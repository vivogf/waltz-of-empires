package io.github.ray.greatpowers.shared.map

import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.ui.ResultMark
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** At 640 × 300 dp the default join can be buried under a badge or the attacking move. */
class CrowdedSupportTest {
    @Test fun balticSea() = cutSupport("bal", "dan", "kon", "cop", "Fleet")
    @Test fun frankfurt() = cutSupport("fra", "rhe", "mun", "ess", "Army")

    private fun cutSupport(s: String, a: String, b: String, c: String, cuttingType: String) {
        val units = listOf(UnitDto(b, "Germany", "Army"), UnitDto(s, "Germany", cuttingType), UnitDto(c, "Britain", cuttingType))
        val marks = listOf(
            ResultMark(listOf(a, "Move", b), "Germany", "success", false),
            ResultMark(listOf(s, "Support", a, b), "Germany", "supportCut", false),
            ResultMark(listOf(c, "Move", s), "Britain", "bounce", false),
        )
        val shapes = checkScene("wwii", 1f, units, marks)
        val support = shapes[1]
        val join = assertNotNull(support.join)
        val span = support.points.zipWithNext { x, y -> (y - x).getDistance() }.sum()
        assertTrue(span >= supportDashSpan(5f), "short support: $span")
        val cut = assertNotNull(support.cross, "Failed support needs a cross")
        val bounce = assertNotNull(shapes[2].cross)
        val nearest = (cut - bounce).getDistance()
        assertTrue(nearest > 5f * CROSS_ARM * (support.crossSize + shapes[2].crossSize), "crosses overlap: $nearest")
        assertTrue((cut - join).getDistance() > 5f * CROSS_ARM * support.crossSize, "cross hides the join")
        assertTrue(distanceToLine(join, shapes[0].points) < 0.05f)
        assertTrue(distanceToLine(join, shapes[2].points) > 5f, "join on the cutting move")
    }

    @Test fun maineToBeauce() {
        val units = listOf(UnitDto("bea", "Union", "Army"), UnitDto("vem", "Union", "Army"))
        val marks = listOf(
            ResultMark(listOf("mai", "Move", "bea"), "Union", "success", false),
            ResultMark(listOf("vem", "Support", "mai", "bea"), "Union", "success", false),
        )
        val shapes = checkScene("civilwar", 2f, units, marks)
        val move = shapes.first()
        assertTrue(assertNotNull(move.head).length >= 5f, "head smaller than two line widths")
        assertTrue(distanceToLine(assertNotNull(shapes[1].join), move.points) < 0.05f)
    }

    private fun checkScene(id: String, z: Float, units: List<UnitDto>, marks: List<ResultMark>): List<ResultShape> {
        val map = ShippedMap.modelOf(id)
        val layer = ResultsLayer(units, emptyList(), emptyMap(), marks, emptyList(), emptySet(), emptyList())
        val fit = MapViewport.fitScale(map.width, map.height, 1280f, 600f)
        val token = PieceSizes.TOKEN_DP * 2f
        val shapes = plannedResults(map, layer, fit, z, token, RESULT_LINE_WIDTH.value * 2f, "")
        assertEquals(marks.size, shapes.size)
        for (shape in shapes) {
            val head = shape.head ?: continue
            val toward = assertNotNull(map.unitAnchor(marks[shape.index].order.last())) * fit - head.tip
            assertTrue(toward.x * head.direction.x + toward.y * head.direction.y > 0f)
            val picked = pickResult(map, layer, shapes, emptyList(), head.tip, fit, tokenContentPx(token, z), RESULT_TAP_REACH.value * 2f / z)
            assertEquals(shape.index, picked)
        }
        return shapes
    }
}
