package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import io.github.ray.greatpowers.shared.model.DislodgedDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.ui.ResultMark
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ResultSignPickTest {
    private val model = ShippedMap.model
    private val width = 5f
    private val token = 30f
    private val centre = Offset(100f, 100f)

    private fun mark(vararg order: String, own: Boolean = false) =
        ResultMark(order.toList(), "Germany", "success", own)

    private fun shape(i: Int, kind: ResultKind, from: Offset, to: Offset) =
        ResultShape(i, kind, listOf(from, to), null, null, null, false)

    private fun pick(layer: ResultsLayer, at: Offset, vararg shapes: ResultShape, reach: Float = 35f) =
        pickResult(model, layer, shapes.toList(), emptyList(), at, 1f, token, reach, width)

    private fun layer(vararg marks: ResultMark) = ResultsLayer(emptyList(), emptyList(), emptyMap(), marks.toList(), emptyList())

    @Test fun aSupportDiskUsesItsOwnWidthAndPreservesTheNearbyHead() {
        val board = layer(mark("bur", "Move", "mun"), mark("ruh", "Support", "bur", "mun", own = true))
        val tip = centre + Offset(7f, 0f)
        val move = shape(0, ResultKind.Move, Offset(50f, 100f), tip)
            .copy(head = ResultHead(tip, Offset(1f, 0f), 17f, open = false))
        val support = shape(1, ResultKind.SupportMove, Offset(100f, 65f), centre).copy(join = centre)
        assertEquals(1, pick(board, centre + Offset(0f, 7.25f), move, support), "wider own join")
        assertEquals(0, pick(board, centre + Offset(0f, 8.25f), move, support), "visible move beside the join")
        assertEquals(0, pick(board, tip, move, support), "the exact tip keeps its move")
        assertEquals(0, pick(board, tip + Offset(0f, 0.5f), move, support), "the rounded tip keeps its move")
        assertEquals(0, pick(board, centre + Offset(4f, 1f), move, support), "visible head over the join")
        assertEquals(1, pick(board, centre, move, support, reach = 0f), "dot centre over the head")
        assertEquals(1, pick(board, centre + Offset(0.5f, 0f), move, support, reach = 0f), "rounded dot centre over the head")
    }

    @Test fun anUnrelatedHeadKeepsItsBodyAndTipOverTheSupportDot() {
        val board = layer(mark("bur", "Move", "par"), mark("ruh", "Support", "bur", "mun", own = true))
        val tip = centre + Offset(7f, 0f)
        val move = shape(0, ResultKind.Move, Offset(50f, 100f), tip)
            .copy(head = ResultHead(tip, Offset(1f, 0f), 17f, open = false))
        val support = shape(1, ResultKind.SupportMove, Offset(100f, 65f), centre).copy(join = centre)
        val shapes = listOf(move, support)
        for (selected in shapes.indices) {
            val linked = linkedResults(board.marks, selected)
            assertEquals(setOf(selected), linked)
            val painted = shapes.sortedBy { it.index in linked }.toTypedArray()
            assertEquals(0, pick(board, centre, *painted, reach = 0f), "head body with order $selected selected")
            assertEquals(0, pick(board, tip, *painted, reach = 0f), "exact tip with order $selected selected")
        }
    }

    @Test fun aCutSupportRingLeavesItsHollowForTheCrossingMove() {
        val board = layer(mark("bur", "Move", "mun"), mark("ruh", "Support", "bur", "mun").copy(result = "supportCut"))
        val move = shape(0, ResultKind.Move, Offset(50f, 100f), Offset(145f, 100f))
        val support = shape(1, ResultKind.SupportMove, Offset(100f, 65f), centre).copy(join = centre, failed = true)
        assertEquals(1, pick(board, centre + Offset(7f, 0f), move, support), "open ring stroke")
        assertEquals(0, pick(board, centre, move, support), "move visible through the ring")
        assertEquals(0, pick(board, centre + Offset(10f, 0f), move, support), "move beyond the ring")
    }

    @Test fun aConvoyIconUsesItsPaintedPositionAwayFromTheJoin() {
        val board = layer(mark("lon", "MoveViaConvoy", "bel"), mark("eng", "Convoy", "lon", "bel"))
        val join = centre + Offset(40f, 0f)
        val move = shape(0, ResultKind.Move, Offset(50f, 100f), Offset(160f, 100f))
        val convoy = shape(1, ResultKind.Convoy, Offset(100f, 65f), join).copy(join = join, convoyIcon = centre)
        assertEquals(1, pick(board, centre, move, convoy), "ink over another line")
        assertEquals(1, pick(board, centre + Offset(CONVOY_ICON_RADIUS * width - 0.5f, 0f), move, convoy), "convoy symbol rim")
        assertEquals(0, pick(board, centre + Offset(CONVOY_ICON_RADIUS * width + 0.5f, 0f), move, convoy), "move outside the convoy symbol")
        assertEquals(0, pick(board, join, move, convoy), "the separate crossing on the carried move")
    }

    @Test fun aSupportHoldRingDoesNotStealTheHeldUnitOrAdjacentMove() {
        val held = assertNotNull(model.unitAnchor("mun"))
        val board = layer(mark("mun", "Hold"), mark("kie", "Support", "mun", "mun"), mark("ruh", "Move", "bur"))
            .copy(units = listOf(UnitDto("mun", "Germany", "Army")))
        val rim = held + Offset(token * HOLD_RING_RADIUS, 0f)
        val support = shape(1, ResultKind.SupportHold, held - Offset(100f, 50f), held - Offset(50f, 20f)).copy(held = held)
        val move = shape(2, ResultKind.Move, rim - Offset(9f, 0f), rim + Offset(55f, 0f))
        assertEquals(1, pick(board, rim, move, support), "ring over a neighboring line")
        assertEquals(0, pick(board, held, move, support), "unit at the ring centre still picks its hold")
        assertEquals(2, pick(board, rim + Offset(3.8f, 0f), move, support), "move beyond ring ink")
        assertEquals(2, pick(board, rim, move, support.copy(held = null)), "an absent ring cannot take the tap")
    }

    @Test fun theHeldCentresBadgeClipsDomesticAndForeignSupportAlike() {
        val held = assertNotNull(model.unitAnchor("mun"))
        val badge = scBadgeCentre(held, token)
        val outward = (badge - held) / (badge - held).getDistance()
        val rim = outward * (token * HOLD_RING_RADIUS)
        val clipped = held + rim
        for (nation in listOf("Germany", "France")) {
            val order = mark("kie", "Support", "mun", "mun", own = nation == "Germany").copy(nation = nation)
            val board = layer(mark("mun", "Hold"), order, mark("ruh", "Move", "bur"))
                .copy(units = listOf(UnitDto("mun", "Germany", "Army"), UnitDto("kie", nation, "Army")),
                    centres = mapOf("mun" to "Germany"))
            val support = planResults(model, board, 1f, token, width, "Germany").single { it.index == 1 }
            val adjacent = shape(2, ResultKind.Move, clipped - Offset(30f, 0f), clipped + Offset(30f, 0f))
            assertTrue((clipped - badge).getDistance() < support.heldBadgeRadius, "$nation fixture must clip the ring")
            assertEquals(2, pick(board, clipped, adjacent, support), "$nation ring behind the badge")
            assertEquals(1, pick(board, held - rim, adjacent, support), "$nation painted half of the ring")
        }
    }

    @Test fun clippingTheHoldStrokePreservesAnAdjacentMove() {
        val board = layer(mark("bur", "Move", "mun"), mark("kie", "Support", "mun", "mun"))
        val badge = scBadgeCentre(centre, token)
        val dir = (badge - centre) / (badge - centre).getDistance()
        val side = Offset(-dir.y, dir.x)
        val support = shape(1, ResultKind.SupportHold, badge - side * 18f, badge + side * 18f)
            .copy(held = centre, heldBadgeRadius = 10f)
        val at = badge + dir * 11f
        val beside = at + dir * 12f
        val move = shape(0, ResultKind.Move, beside - side * 18f, beside + side * 18f)
        assertEquals(0, pick(board, badge, move, support), "badge covers the old support stroke")
        assertEquals(0, pick(board, at, move, support), "visible move is nearer than the clipped stroke")
    }

    @Test fun aSupportHoldRingUsesTheDislodgedUnitsPlannedPosition() {
        val victim = DislodgedDto("mun", "Germany", "Army", "tyr")
        val board = layer(mark("mun", "Hold"), mark("kie", "Support", "mun", "mun"))
            .copy(retreating = listOf(victim))
        val centre = assertNotNull(dislodgedCenter(model, victim.province, 1f, token))
        val original = assertNotNull(model.unitAnchor(victim.province))
        val direction = (centre - original) / (centre - original).getDistance()
        val rim = centre + direction * (token * HOLD_RING_RADIUS)
        val planned = planResults(model, board, 1f, token, width).single()
        assertEquals(centre, planned.held)
        assertEquals(0f, planned.heldBadgeRadius)
        assertNull(planned.head)
        assertEquals(token * HOLD_RING_RADIUS, (planned.points.last() - centre).getDistance(), 0.001f)
        assertEquals(1, pick(board, rim, planned), "ring on the displaced token")
        assertEquals(0, pick(board, centre, planned), "token at the ring centre")
    }

    @Test fun aRetreatChevronWingTipAtZeroReachBeatsACrossingMove() {
        val board = layer(mark("bur", "Move", "mun"), mark("mun", "Move", "bur"))
        val direction = Offset(1f, 0f)
        val tip = centre + Offset(100f, 0f)
        val length = 20f
        // The retreat shank is five head lengths, so its line is not shortened.
        // Wing tips as drawn by drawRetreatChevron in OrderSymbols.kt.
        val apex = tip - direction * (length * 1.60f)
        val back = apex - direction * (length * 0.55f)
        val side = Offset(-direction.y, direction.x) * (length * 0.78f)
        for (open in listOf(false, true)) {
            val retreat = shape(1, ResultKind.Retreat, centre, tip)
                .copy(head = ResultHead(tip, direction, length, open))
            for (wingSign in listOf(-1f, 1f)) {
                val wing = back + side * wingSign
                val move = shape(0, ResultKind.Move, wing - Offset(100f, 0f), wing + Offset(100f, 0f))
                assertEquals(1, pick(board, wing, move, retreat, reach = 0f), "wing tip (open=$open, side=$wingSign)")
            }
        }
    }
}
