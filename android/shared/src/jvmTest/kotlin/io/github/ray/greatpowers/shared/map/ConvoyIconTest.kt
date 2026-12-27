package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.ui.ResultMark
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConvoyIconTest {
    private val model = ShippedMap.model

    private fun sharedRouteLayer() = ResultsLayer(
        units = listOf(
            UnitDto("syr", "Italy", "Army"),
            UnitDto("ion", "Italy", "Fleet"),
            UnitDto("eas", "Italy", "Fleet"),
        ),
        retreating = emptyList(),
        centres = emptyMap(),
        marks = listOf(
            ResultMark(listOf("tun", "MoveViaConvoy", "syr"), "Italy", "success", own = false),
            ResultMark(listOf("ion", "Convoy", "tun", "syr"), "Italy", "success", own = false),
            ResultMark(listOf("eas", "Convoy", "tun", "syr"), "Italy", "success", own = false),
        ),
        centreChanges = emptyList(),
    )

    @Test
    fun twoFleetsOfTheSameRouteKeepSeparateAnchorsOnLongAndShortLinks() {
        val layer = sharedRouteLayer()
        val w = 2.5f
        val radius = CONVOY_ICON_RADIUS * resultLineWidth(w, false)
        var checkedShort = false
        var checkedLong = false
        for (token in listOf(12f, 30f, 70f)) {
            val shapes = planResults(model, layer, 1f, token, w)
            assertNull(shapes.single { it.kind == ResultKind.Move }.convoyIcon)
            val convoys = shapes.filter { it.kind == ResultKind.Convoy }
            assertEquals(2, convoys.size)
            val icons = convoys.map { shape ->
                val at = assertNotNull(shape.convoyIcon)
                val fleet = model.unitAnchor(layer.marks[shape.index].order.first())!!
                assertTrue((at - fleet).getDistance() >= token * 0.53f, "icon over fleet")
                assertTrue((at - assertNotNull(shape.join)).getDistance() > radius, "icon over join")
                if (distanceToLine(at, shape.points) < 0.05f) checkedLong = true
                else {
                    assertTrue((at - fleet).getDistance() < token * 0.6f + radius, "icon lost its fleet")
                    checkedShort = true
                }
                at
            }
            assertTrue((icons.first() - icons.last()).getDistance() >= 2f * radius, "anchors overlap")
        }
        assertTrue(checkedLong && checkedShort, "fixture must exercise both placements")
    }

    @Test
    fun crowdedEnglishFleetsKeepAnchorsClearOfArrowAndEachOther() {
        val fleets = listOf("nth", "eng", "mid")
        val marks = listOf(
            ResultMark(listOf("lon", "MoveViaConvoy", "bre"), "England", "success", own = false),
        ) + fleets.map { ResultMark(listOf(it, "Convoy", "lon", "bre"), "England", "success", own = false) }
        val layer = ResultsLayer(
            fleets.map { UnitDto(it, "England", "Fleet") } + UnitDto("bre", "England", "Army"),
            emptyList(), emptyMap(), marks, emptyList(),
        )
        val fit = MapViewport.fitScale(model.width, model.height, 1280f, 600f)
        val w = RESULT_LINE_WIDTH.value * 2f
        val token = tokenContentPx(PieceSizes.TOKEN_DP * 2f, 1f)
        val shapes = planResults(model, layer, fit, token, w)
        val move = assertNotNull(shapes.single { it.kind == ResultKind.Move }.head)
        val triangle = headTriangle(move)
        val icons = shapes.filter { it.kind == ResultKind.Convoy }.map { shape ->
            val r = resultLineWidth(w, marks[shape.index].own) * CONVOY_ICON_RADIUS * shape.convoyIconScale
            assertNotNull(shape.convoyIcon) to r
        }
        assertEquals(3, icons.size)
        for ((at, r) in icons) {
            val gap = r + w * (0.5f + EDGE_SHARE) + 0.75f
            for (fleet in fleets) {
                val centre = assertNotNull(model.unitAnchor(fleet)) * fit
                assertTrue((at - centre).getDistance() > r, "anchor covers $fleet")
            }
            assertTrue(!touchesConvoyHead(at, gap, triangle), "anchor overlaps arrowhead")
        }
        for (i in icons.indices) for (j in i + 1 until icons.size) {
            val (a, ra) = icons[i]
            val (b, rb) = icons[j]
            assertTrue((a - b).getDistance() >= ra + rb + 0.75f, "anchors overlap")
        }
    }

    @Test
    fun aLongConvoyKeepsTheSignBesideTheFleetWhenZoomedIn() {
        val board = ShippedMap.modelOf("southamerica4")
        val nation = board.json.powers.keys.first()
        val fleets = listOf("gpa", "gse", "spa", "sse")
        val marks = listOf(ResultMark(listOf("med", "MoveViaConvoy", "tfu"), nation, "success", own = false)) +
            fleets.map { ResultMark(listOf(it, "Convoy", "med", "tfu"), nation, "success", own = false) }
        val layer = ResultsLayer(
            fleets.map { UnitDto(it, nation, "Fleet") } + UnitDto("tfu", nation, "Army"),
            emptyList(), emptyMap(), marks, emptyList(),
        )
        val fit = MapViewport.fitScale(board.width, board.height, 1280f, 600f)
        val tokenPx = PieceSizes.TOKEN_DP * 2f
        val linePx = RESULT_LINE_WIDTH.value * 2f
        for (zoom in listOf(2f, 4f, 8f)) {
            val token = tokenContentPx(tokenPx, planZoom(zoom))
            val shapes = plannedResults(board, layer, fit, zoom, tokenPx, linePx, "")
            val ship = assertNotNull(board.unitAnchor("gpa")) * fit
            val sign = assertNotNull(shapes.single { it.index == 1 }.convoyIcon)
            assertTrue((sign - ship).getDistance() <= 2f * token, "sign left the fleet at ${zoom}x")
            assertEquals(1, pickResult(board, layer, shapes, emptyList(), sign, fit, token,
                RESULT_TAP_REACH.value * 2f / zoom, linePx / planZoom(zoom)))
        }
    }
}
