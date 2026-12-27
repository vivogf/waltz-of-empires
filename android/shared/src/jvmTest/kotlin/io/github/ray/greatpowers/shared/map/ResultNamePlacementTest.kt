package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertEquals

class ResultNamePlacementTest {
    @Test
    fun aLineAtTheNewEdgeReturnsTheNameToItsOriginalSizeWithoutMovingIt() {
        val model = ShippedMap.modelOf("classical")
        val centre = Offset(450f, 500f)
        val request = LabelRequest("test", centre, emptyList(), 4f, false, emptyList())
        val base = LabelPlacement("test", centre, 0f, 20f, NamePlace.Centre, request = request)
        val bigger = base.copy(size = base.size * ProvinceLabelLayout.FREE_GROWTH, beforeGrowth = base)
        fun withLineAt(dx: Float): LabelPlacement {
            val line = ResultNameLine(listOf(centre + Offset(dx, -60f), centre + Offset(dx, 60f)), 0.5f)
            return ProvinceLabelLayout.clearResultNames(
                listOf(bigger), emptyList(), model, 0.1f, listOf(line), emptyList(),
            ).single()
        }
        assertEquals(bigger, withLineAt(60f))
        assertEquals(base, withLineAt(47f))
    }

    @Test
    fun crossedNameCanUseItsOtherSeatUnlessItIsBlocked() {
        val id = "province"
        val targetId = "target"
        val seat = Offset(60f, 110f)
        val targetSeat = Offset(60f, 265f)
        val model = MapModel(
            MapJson(
                version = 1, variant = "test", width = 120, height = 320,
                provinces = listOf(
                    MapProvinceJson(id, "land", "Province", "M52 5l16 0l0 210l-16 0z", MapLabelJson(seat.x, seat.y)),
                    MapProvinceJson(targetId, "land", "Target", "M52 225l16 0l0 80l-16 0z", MapLabelJson(targetSeat.x, targetSeat.y)),
                ),
                anchors = MapAnchorsJson(
                    mapOf(id to listOf(seat.x, seat.y), targetId to listOf(targetSeat.x, targetSeat.y)),
                    mapOf(id to listOf(seat.x, seat.y), targetId to listOf(targetSeat.x, targetSeat.y)),
                ),
                tiles = emptyMap(), powers = emptyMap(),
            ),
        )
        val fitDp = 0.15f
        val size = 12f
        val reach = ProvinceLabelLayout.Reach(fitDp)
        val top = seat.y - PieceReach.OnCentre.up * reach.big
        val bottom = seat.y + PieceReach.OnCentre.down * reach.big
        val below = ProvinceLabelLayout.seatPivot(seat, top, bottom, reach.gap, size, below = true)
        val above = ProvinceLabelLayout.seatPivot(seat, top, bottom, reach.gap, size, below = false)
        val request = LabelRequest(id, seat, model.geometry.provinceRings.getValue(id), 2f, false, listOf(seat), centre = seat)
        val name = LabelPlacement(id, below, 0f, size, NamePlace.Seated, request = request)
        val pieces = boardPieces(model, listOf(id), emptyList())

        fun place(lines: List<ResultNameLine>, signs: List<ResultNameLine> = emptyList()) =
            ProvinceLabelLayout.clearResultNames(listOf(name), pieces, model, fitDp, lines, signs).single()
        fun placedBy(orders: List<List<String>>) =
            DraftOrderPlan(model, orders)
                .placeNames(listOf(name), pieces, fitDp, 1f).placements

        // The narrow province offers no sideways gap for a line leaving the token downwards.
        val stroke = ResultNameLine(listOf(Offset(seat.x, bottom + 1f), Offset(seat.x, model.height.toFloat())), 1f)
        assertEquals(name, place(emptyList()))
        assertEquals(name.copy(center = above), place(emptyList(), signs = listOf(ResultNameLine(listOf(below), 2f))))
        assertEquals(name.copy(center = above), place(listOf(stroke)))
        assertEquals(name, place(listOf(stroke), signs = listOf(ResultNameLine(listOf(above), 2f))))
        assertEquals(listOf(name), placedBy(emptyList()))
        assertEquals(listOf(name.copy(center = above)), placedBy(listOf(listOf(id, "Move", targetId))))
        assertEquals(listOf(name.copy(center = above)), placedBy(listOf(listOf(id, "Support", targetId, targetId))))
    }
}
