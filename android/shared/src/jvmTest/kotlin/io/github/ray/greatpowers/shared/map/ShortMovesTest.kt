package io.github.ray.greatpowers.shared.map

import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.ui.ResultMark
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** At the short phone's 640 × 300 dp the token clearance can exceed the bend's distance to the target. */
class ShortMovesTest {
    @Test fun romeAndVeniceOnTheFirstItalianTurn() =
        checkPair("classical", "rom", "ven", "Italy", "Italy", 1f)

    @Test fun closeForeignArmiesInTheAncientMediterranean() =
        checkPair("ancientmediterranean", "etr", "rom", "Rome", "Carthage", 1f)

    @Test fun closeForeignArmiesInTheAtlanticAtMaximumZoom() =
        checkPair("atlanticcolonies", "alg", "nmo", "France", "Spain", 4f)

    @Test fun aShortMoveIntoVienna() =
        checkSuccess("wwii", "saz", "vie", "Italy", retreat = false)

    @Test fun aRetreatStartsBesideTheOldPosition() =
        checkSuccess("atlanticcolonies", "rja", "ssa", "Portugal", retreat = true)

    private fun checkSuccess(map: String, a: String, b: String, nation: String, retreat: Boolean) {
        val marks = listOf(ResultMark(listOf(a, "Move", b), nation, "success", false))
        val layer = ResultsLayer(
            listOf(UnitDto(b, nation, "Army")), emptyList(), emptyMap(), marks, emptyList(),
            startBeside = if (retreat) setOf(a) else emptySet(),
        )
        checkHeads(map, layer, 1f, "")
    }

    private fun checkPair(map: String, a: String, b: String, first: String, second: String, zoom: Float) {
        val model = ShippedMap.modelOf(map)
        val human = if (first == second) first else ""
        val units = listOf(UnitDto(a, first, "Army"), UnitDto(b, second, "Army"))
        val centres = units.filter { it.province in model.json.anchors.sc }.associate { it.province to it.nation }
        val marks = listOf(
            ResultMark(listOf(a, "Move", b), first, "bounce", first == human),
            ResultMark(listOf(b, "Move", a), second, "bounce", second == human),
        )
        checkHeads(map, ResultsLayer(units, emptyList(), centres, marks, emptyList()), zoom, human)
    }

    private fun checkHeads(map: String, layer: ResultsLayer, zoom: Float, human: String) {
        val model = ShippedMap.modelOf(map)
        val fit = MapViewport.fitScale(model.width, model.height, 1280f, 600f)
        val token = PieceSizes.TOKEN_DP * 2f
        val shapes = plannedResults(model, layer, fit, zoom, token, RESULT_LINE_WIDTH.value * 2f, human)
        assertEquals(layer.marks.size, shapes.size)
        for (shape in shapes) {
            val mark = layer.marks[shape.index]
            val order = mark.order
            val kind = if (order.first() in layer.startBeside) ResultKind.Retreat else ResultKind.Move
            assertEquals(kind, shape.kind)
            val head = assertNotNull(shape.head)
            assertEquals(mark.failed, head.open)
            val target = assertNotNull(model.unitAnchor(order.last())) * fit - head.tip
            assertTrue(head.direction.x * target.x + head.direction.y * target.y > 0f, "$map $order faces away at $zoom")
            if (shape.index == 0) assertEquals(order.last(), model.provinceAt(head.tip / fit), "$map $order")
            val picked = pickResult(model, layer, shapes, emptyList(), head.tip, fit, tokenContentPx(token, zoom), 28f / zoom)
            assertEquals(shape.index, picked, "$map $order at $zoom")
        }
    }
}
