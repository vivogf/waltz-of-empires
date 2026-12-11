package io.github.ray.greatpowers.shared.orders

import io.github.ray.greatpowers.shared.testing.Scenarios
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** S8 one-screen order entry rules (architecture §13): dismissal taps, switching units, the Ready badge count. */
class OrderSessionS8Test {
    private fun session(name: String) = OrderSession.withEntry(OrderEntry(Scenarios.tree(name)))

    private fun OrdersUiState.tap(base: String?) = OrderSession.tapProvince(this, base)
    private fun OrdersUiState.chip(c: String) = OrderSession.chooseType(this, c)

    // VAL-UI-014 (a), VAL-UI-015 (c): a tap on the empty background closes the arc, also during a pick.
    @Test
    fun emptyMapTapClosesTheArcAndCancelsAPick() {
        val arc = session("f-start").tap("edi")
        val closed = arc.tap(null)
        assertNull(closed.draft)
        assertNull(closed.selected)
        val pick = session("f-start").tap("edi").chip(Chips.SUPPORT).let { OrderSession.pick(it, "lon") }
        assertTrue(pick.step is Step.Pick)
        val cancelled = pick.tap(null)
        assertNull(cancelled.draft)
        assertNull(cancelled.selected)
        assertTrue(cancelled.orders.isEmpty())
    }

    // VAL-ORD-021 (b): non-targets keep the Move pick; another own unit gets its own arc; no row.
    @Test
    fun nonTargetsKeepThePickAndAnOwnUnitStartsItsOwnOrder() {
        val move = session("f-start").tap("lon").chip(Chips.MOVE)
        for (p in listOf("bel", "cly")) {
            val after = move.tap(p)
            assertEquals(move.draft, after.draft, p)
            assertTrue(after.orders.isEmpty(), p)
        }
        val edi = move.tap("edi")
        assertEquals(Draft("edi"), edi.draft)
        assertEquals("edi", edi.selected)
        assertTrue(edi.step is Step.ChooseType)
        assertTrue(edi.orders.isEmpty())
        val done = edi.tap("lon").chip(Chips.MOVE).tap("nth")
        assertEquals(mapOf("lon" to listOf("lon", "Move", "nth")), done.orders)
    }

    // VAL-UI-013 (d): expected = own units (Movement), own dislodged units (Retreat), maxOrders (builds), mustDisband (disbands).
    @Test
    fun expectedOrdersPerPhase() {
        assertEquals(3, OrderSession.expected(session("f-start")))
        assertEquals(1, OrderSession.expected(session("f-retreat")))
        assertEquals(2, OrderSession.expected(session("f-build")))
        assertEquals(2, OrderSession.expected(session("f-disband")))
        assertEquals(0, OrderSession.expected(OrdersUiState()))
    }
}
