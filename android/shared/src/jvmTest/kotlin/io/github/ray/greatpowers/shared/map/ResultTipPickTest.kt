package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.orders.baseOf
import io.github.ray.greatpowers.shared.ui.ResultMark
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * A tap exactly on a move's head picks that move even where the head is drawn over another
 * unit's token ([pickResult]): the old token-first precedence picked the unit under the finger.
 * Only an unambiguous direct hit on the head's ink does this; taps on a unit's centre, on a
 * dislodged unit's disc and beside (within reach of) a line keep their old picks, and a tap
 * beyond every token and line picks nothing. Boards are taken from the test game's units; the
 * scenario built on them is a held unit and failed moves into it, whose heads land on its token.
 */
class ResultTipPickTest {
    private val model = ShippedMap.model
    private val token = 100f
    private val reach = 25f

    private val shown: List<UnitDto> = F1901.layer.units.take(3)
    private val held: UnitDto = shown[0]
    private val heldBase: String = baseOf(held.province)
    private val heldAt: Offset = assertNotNull(model.unitAnchor(held.province))
    private val marks: List<ResultMark> = listOf(
        ResultMark(listOf(heldBase, "Hold"), held.nation, "success", false),
        ResultMark(listOf(baseOf(shown[1].province), "Move", heldBase), shown[1].nation, "bounce", false),
        ResultMark(listOf(baseOf(shown[2].province), "Move", heldBase), shown[2].nation, "bounce", false),
    )
    private val layer = ResultsLayer(shown, emptyList(), emptyMap(), marks, emptyList())

    private val dir = Offset(1f, 0f)
    private val tip = heldAt + Offset(token * 0.25f, 0f)
    private val headLength = token * 0.8f
    private val back = tip - dir * headLength
    private val corner = Offset(-dir.y, dir.x) * (headLength * 0.6f)

    private fun headShape(index: Int, at: Offset, direction: Offset, length: Float, open: Boolean) = ResultShape(
        index = index,
        kind = ResultKind.Move,
        points = listOf(at - direction * length * 2f, at),
        head = ResultHead(at, direction, length, open),
        cross = null,
        join = null,
        failed = open,
    )

    private fun pick(at: Offset, shapes: List<ResultShape>) =
        pickResult(model, layer, shapes, emptyList(), at, 1f, token, reach)

    @Test
    fun anExactTipOverAnotherTokenPicksItsMoveNotTheToken() {
        val shapes = listOf(headShape(1, tip, dir, headLength, open = false))
        // The tip really is under the finger inside the held token (gap < 0 in the old terms).
        assertEquals(1, pick(tip, shapes), "exact tip of move 1 over the held token")
        val centroid = (tip + (back + corner) + (back - corner)) / 3f
        assertEquals(1, pick(centroid, shapes), "inside the filled head over the held token")
    }

    @Test
    fun aChevronArmOverAnotherTokenPicksItsMoveButItsHollowDoesNot() {
        val shapes = listOf(headShape(1, tip, dir, headLength, open = true))
        val armMid = (tip + (back + corner)) / 2f
        assertEquals(1, pick(armMid, shapes), "on a chevron arm over the held token")
        assertEquals(1, pick(tip, shapes), "the chevron's tip over the held token")
        // Behind the tip, between the arms: drawn hollow, so the token under the finger keeps it.
        val hollow = tip - dir * (headLength * 0.5f)
        assertEquals(0, pick(hollow, shapes), "inside the open chevron over the held token")
    }

    @Test
    fun shortChevronsKeepTheirStrokeWidthEvenWhenTheHeadShrinks() {
        val width = reach * (RESULT_LINE_WIDTH / RESULT_TAP_REACH)
        val length = width * 1.6f
        val shapes = listOf(headShape(1, tip, dir, length, open = true))
        val arm = Offset(-length, length * 0.6f)
        val normal = Offset(arm.y, -arm.x) / arm.getDistance()
        val midpoint = tip + arm * 0.5f
        assertEquals(1, pick(midpoint + normal * (0.3f * width), shapes), "inside the painted arm")
        assertEquals(1, pick(tip + dir * (0.3f * width), shapes), "inside the round cap")
        assertEquals(0, pick(midpoint + normal * width, shapes), "outside the painted arm")
    }

    @Test
    fun solidHeadEdgeStrokeJustOutsideTheTrianglePicksItsMoveOverTheToken() {
        val width = reach * (RESULT_LINE_WIDTH / RESULT_TAP_REACH)
        val edge = width * EDGE_SHARE
        val length = token * 0.4f
        val shapes = listOf(headShape(1, tip, dir, length, open = false))
        val back = tip - dir * length
        val corner = Offset(-dir.y, dir.x) * (length * 0.6f)
        val arm = Offset(-length, length * 0.6f)
        val outward = Offset(arm.y, -arm.x) / arm.getDistance()
        val armMid = (tip + (back + corner)) / 2f
        // Half the edge stroke past the filled triangle: on its side, tip, base and base corner.
        assertEquals(1, pick(armMid + outward * (edge * 0.5f), shapes), "just outside a side, inside the edge stroke")
        assertEquals(1, pick(tip + dir * (edge * 0.5f), shapes), "just past the tip corner, inside the edge stroke")
        assertEquals(1, pick(back - dir * (edge * 0.5f), shapes), "just behind the base, inside the edge stroke")
        assertEquals(1, pick(back + corner + Offset(-edge * 0.5f, edge * 0.5f), shapes), "just past a base corner, inside the edge stroke")
        // Past the edge stroke there is no extra padding: the token under the finger keeps it.
        assertEquals(0, pick(armMid + outward * (edge * 1.5f), shapes), "outside a side and its edge stroke")
        assertEquals(0, pick(tip + dir * (edge * 1.5f), shapes), "outside the tip corner and its edge stroke")
        assertEquals(0, pick(back - dir * (edge * 1.5f), shapes), "behind the base, outside its edge stroke")
        assertEquals(0, pick(back + corner + Offset(-edge * 1.5f, edge * 1.5f), shapes), "outside a base corner and its edge stroke")
    }

    @Test
    fun solidHeadEdgeStrokeRoundsItsCornersAtAnyRotation() {
        val width = reach * (RESULT_LINE_WIDTH / RESULT_TAP_REACH)
        val edge = width * EDGE_SHARE
        val length = token * 0.4f
        val rotated = Offset(0.6f, 0.8f)
        val across = Offset(-rotated.y, rotated.x)
        val rotatedTip = heldAt + rotated * (token * 0.1f)
        val shapes = listOf(headShape(1, rotatedTip, rotated, length, open = false))
        // Local head coordinates: [along] back from the tip, [side] across (the arm is at 0.6 x along).
        fun local(along: Float, side: Float) = rotatedTip - rotated * along + across * side
        val outward = (rotated * 0.6f + across).let { it / it.getDistance() }
        val armMid = local(length * 0.5f, length * 0.3f)
        assertEquals(1, pick(local(-edge * 0.5f, 0f), shapes), "inside the edge stroke past the rotated tip")
        assertEquals(1, pick(armMid + outward * (edge * 0.5f), shapes), "inside the edge stroke outside a rotated side")
        assertEquals(1, pick(local(length + edge * 0.5f, length * 0.6f + edge * 0.5f), shapes), "inside the edge stroke past a rotated base corner")
        assertEquals(0, pick(local(-edge * 1.5f, 0f), shapes), "outside the edge stroke past the rotated tip")
        assertEquals(0, pick(armMid + outward * (edge * 1.5f), shapes), "outside the edge stroke outside a rotated side")
        assertEquals(0, pick(local(length + edge * 1.5f, length * 0.6f + edge * 1.5f), shapes), "outside the edge stroke past a rotated base corner")
    }

    @Test
    fun aTapRoundedToThePixelKeepsTheTipOverACrossingLine() {
        val shapes = listOf(
            headShape(1, Offset(20f, 0f), dir, 12f, open = false),
            headShape(2, Offset.Zero, Offset(0f, 1f), 12f, open = false),
        )
        val empty = layer.copy(units = emptyList())
        fun tap(x: Float) = pickResult(model, empty, shapes, emptyList(), Offset(x, 0f), 1f, token, reach)
        assertEquals(2, tap(0.5f), "rounded onto the crossing line within the tip's outline")
        assertEquals(1, tap(1.5f), "outside the tip's outline, the line keeps the tap")
    }

    @Test
    fun aDistinctTipOverAnotherArrowAndATokenStillPicksItsOwnMove() {
        // The first chevron's arm crosses the second tip on a held token.
        val crossing = tip + Offset(headLength * 0.5f, headLength * 0.3f)
        val shapes = listOf(
            headShape(1, crossing, dir, headLength, open = true),
            headShape(2, tip, dir, headLength, open = false),
        )
        assertEquals(2, pick(tip, shapes))
        assertEquals(2, pick(tip + Offset(0.5f, 0f), shapes.reversed()))
    }

    @Test
    fun headsOverlappingAtOnePointStayAmbiguousAndTheTokenKeepsItsPick() {
        val shapes = listOf(
            headShape(1, tip, dir, headLength, open = false),
            headShape(2, tip, -dir, headLength, open = false),
        )
        assertEquals(0, pick(tip, shapes), "two heads on the held token pick its hold")
    }

    @Test
    fun aUnitCentreAndTheLineBesideItKeepTheirPicks() {
        // A line passing above the held token, its head far from the token: no direct head hit.
        val lineAt = heldAt + Offset(0f, -token * 0.75f)
        val shapes = listOf(headShape(1, lineAt + Offset(token * 1.5f, 0f), dir, headLength, open = false))
        assertEquals(0, pick(heldAt, shapes), "the held unit's centre")
        assertEquals(1, pick(lineAt, shapes), "on the line just above the held token")
        assertEquals(1, pick(lineAt + Offset(0f, -reach * 0.5f), shapes), "beside the line within reach")
    }

    @Test
    fun aDislodgedDiscCentreKeepsItsPickAgainstANearbyLine() {
        val waiting = S1903.layer.retreating.first()
        val at = assertNotNull(dislodgedCenter(model, waiting.province, 1f, token))
        val expected = assertNotNull(resultOrderAt(S1903.layer.marks, baseOf(waiting.province), dislodged = true))
        // A line within reach of the disc, but no head ink on the disc itself.
        val near = headShape(0, at + Offset(token * 2f, -reach * 0.5f), dir, headLength, open = false)
        val picked = pickResult(model, S1903.layer, listOf(near), emptyList(), at, 1f, token, reach)
        assertEquals(expected, picked, "the dislodged disc")
    }

    @Test
    fun tapsBeyondTokenAndLinePickNothing() {
        assertNull(pick(heldAt + Offset(token * 0.9f, 0f), emptyList()), "outside the token by more than the reach")
        assertNull(pick(heldAt + Offset(-10000f, 0f), emptyList()), "far from every token")
    }
}
