package io.github.ray.greatpowers.shared.map

import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.ui.ResultMark
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ResultHeadDirectionTest {
    @Test
    fun etruriaAndRomeBounceWithHeadsPointingToTheirTargets() =
        checkBounce("ancientmediterranean", "etr", "Rome", "rom", "Carthage", 1f)

    @Test
    fun algeriaAndNorthMoroccoBounceWithHeadsPointingToTheirTargets() =
        checkBounce("atlanticcolonies", "alg", "France", "nmo", "Spain", 4f)

    private fun checkBounce(variant: String, from: String, first: String, to: String, second: String, zoom: Float) {
        val model = ShippedMap.modelOf(variant)
        val fit = minOf(1280f / model.width, 600f / model.height)
        val layer = ResultsLayer(
            units = listOf(UnitDto(from, first, "Army"), UnitDto(to, second, "Army")),
            retreating = emptyList(),
            centres = model.scAnchors().keys.associateWith { "" },
            marks = listOf(
                ResultMark(listOf(from, "Move", to), first, "bounce", own = false),
                ResultMark(listOf(to, "Move", from), second, "bounce", own = false),
            ),
            centreChanges = emptyList(),
        )
        val shapes = plannedResults(model, layer, fit, zoom, PieceSizes.TOKEN_DP * 2f, RESULT_LINE_WIDTH.value * 2f, "")
        assertEquals(2, shapes.size)
        for (shape in shapes) {
            val mark = layer.marks[shape.index]
            val target = mark.order.last()
            val head = assertNotNull(shape.head)
            assertTrue(head.open)
            assertEquals(target, model.provinceAt(head.tip / fit))
            val toTarget = assertNotNull(model.unitAnchor(target)) * fit - head.tip
            val dot = head.direction.x * toTarget.x + head.direction.y * toTarget.y
            assertTrue(dot > 0f, "${mark.order} points away from its target (dot=$dot)")
        }
    }
}
