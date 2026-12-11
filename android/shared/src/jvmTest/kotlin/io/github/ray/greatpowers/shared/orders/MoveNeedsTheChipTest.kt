package io.github.ray.greatpowers.shared.orders

import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.GameHandleDto
import io.github.ray.greatpowers.shared.model.GraphDto
import io.github.ray.greatpowers.shared.testing.Fixtures
import io.github.ray.greatpowers.shared.testing.Scenarios
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A move is entered only through the order fan (owner's decision, queue 5): tap the unit, choose
 * Move (Retreat in a Retreat phase), then tap a target. Right after the unit tap no target is
 * offered, and a tap on a province the unit could move to only selects it, like any other tap.
 */
class MoveNeedsTheChipTest {
    private fun session(name: String) = OrderSession.withEntry(OrderEntry(Scenarios.tree(name)))

    private fun OrdersUiState.tap(base: String?) = OrderSession.tapProvince(this, base)
    private fun OrdersUiState.tapDislodged(base: String) = OrderSession.tapProvince(this, base, dislodged = true)
    private fun OrdersUiState.chip(c: String) = OrderSession.chooseType(this, c)
    private fun OrdersUiState.pick(t: String) = OrderSession.pick(this, t)

    /**
     * F-CONVOY (England's A yor, F nth, F lon): right after the unit tap nothing of the Move is
     * offered. None of the Move chip's targets, direct (wal) or convoy-only (nwy), enters a move
     * from the sheet's list or from the map, and no target is marked as convoy-only.
     */
    @Test
    fun noTargetsRightAfterTheUnitTap() {
        val graph = CoreJson.decodeFromString(GraphDto.serializer(), Fixtures.read("graph_classical.json"))
        val state = CoreJson.decodeFromString(GameHandleDto.serializer(), Scenarios.read("f-convoy.load.json")).state
        val s = session("f-convoy").tap("yor")
        assertTrue(s.step is Step.ChooseType)
        assertTrue(s.targets.isEmpty(), "targets ${s.targets}")
        val moves = s.chip(Chips.MOVE).targets
        assertTrue("wal" in moves && "nwy" in moves, "Move targets $moves")
        for (t in moves) {
            assertEquals(s, s.pick(t), "pick $t")
            assertTrue(s.tap(t).orders.isEmpty(), "tap $t: ${s.tap(t).orders}")
        }
        assertEquals(emptySet(), ConvoyOnly.pickTargets(graph, state, s))
    }

    @Test
    fun aMoveTargetTappedBeforeTheChipEntersNothing() {
        val s = session("f-start").tap("lon").tap("nth")
        assertTrue(s.orders.isEmpty(), "orders ${s.orders}")
        // Like any other non-unit tap: the province is selected and the entry closes.
        assertNull(s.draft)
        assertEquals("nth", s.selected)
        assertNull(s.lastEntered)
    }

    @Test
    fun aMoveTargetPickedBeforeTheChipEntersNothing() {
        val s = session("f-start").tap("lon")
        assertEquals(s, s.pick("nth"))
    }

    @Test
    fun theChipThenTheTargetEntersTheMove() {
        val chosen = session("f-start").tap("lon").chip(Chips.MOVE)
        assertTrue("nth" in chosen.targets, "targets ${chosen.targets}")
        val s = chosen.tap("nth")
        assertEquals(mapOf("lon" to listOf("lon", "Move", "nth")), s.orders)
        assertNull(s.draft)
        assertEquals("lon", s.lastEntered)
        // The sheet's list enters it too.
        assertEquals(s.orders, chosen.pick("nth").orders)
    }

    @Test
    fun anOwnUnitTappedBeforeTheChipIsSelected() {
        val s = session("f-start").tap("lvp").tap("edi")
        assertTrue(s.orders.isEmpty())
        assertEquals("edi", s.draft?.source)
        assertTrue(s.step is Step.ChooseType)
    }

    @Test
    fun anOwnUnitAmongTheTargetsAfterTheChipIsMovedTo() {
        // lvp's army may move to edi, where England's fleet stands: after the Move chip the tap
        // enters the move instead of selecting that fleet.
        val chosen = session("f-start").tap("lvp").chip(Chips.MOVE)
        assertTrue("edi" in chosen.targets, "targets ${chosen.targets}")
        val s = chosen.tap("edi")
        assertEquals(listOf("lvp", "Move", "edi"), s.orders["lvp"])
        assertNull(s.draft)
    }

    @Test
    fun retreatPhaseNeedsTheRetreatChip() {
        val s = session("f-retreat").tapDislodged("hol")
        assertTrue(s.targets.isEmpty(), "targets ${s.targets}")
        assertTrue(s.tap("bel").orders.isEmpty())
        assertTrue(s.pick("bel").orders.isEmpty())
        val chosen = s.chip(Chips.RETREAT)
        assertEquals(listOf("bel", "kie"), chosen.targets)
        assertEquals(listOf("hol", "Move", "bel"), chosen.tap("bel").orders["hol"])
    }
}
