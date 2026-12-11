package io.github.ray.greatpowers.shared.orders

import io.github.ray.greatpowers.shared.testing.Scenarios
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Owner item 3 (architecture §4.3, VAL-BUILD-003…006, VAL-OWN-003): an entered Adjustment order
 * can be cancelled from the open draft of its source, the unit type can be replaced, a build can
 * move to another free centre after a cancel, and a tap on another legal root at the limit says
 * the limit is full instead of doing nothing. Movement and Retreat entry does not change.
 */
class OrderCancelMoveTest {
    private fun session(name: String) = OrderSession.withEntry(OrderEntry(Scenarios.tree(name)))

    private fun OrdersUiState.tap(base: String?) = OrderSession.tapProvince(this, base)
    private fun OrdersUiState.chip(c: String) = OrderSession.chooseType(this, c)
    private fun OrdersUiState.pick(t: String) = OrderSession.pick(this, t)

    private fun buildAt(s: OrdersUiState, base: String, type: String, coast: String? = null): OrdersUiState {
        val withType = s.tap(base).chip(Chips.BUILD).pick(type)
        return if (coast != null) withType.pick(coast) else withType
    }

    // VAL-BUILD-003: cancel of an entered build from the open draft of its source.
    @Test
    fun cancelRemovesAnEnteredBuildAndItsShortfallGrows() {
        val s = buildAt(session("f-build"), "mos", "Army")
        assertEquals(mapOf("mos" to listOf("mos", "Build", "Army")), s.orders)
        assertEquals(ReadyShortfall(ShortfallKind.Builds, 1), OrderSession.shortfall(s))
        // A tap on the centre with the pending build reopens its choice.
        val open = s.tap("mos")
        assertEquals("mos", open.draft?.source)
        assertTrue(open.step is Step.ChooseType)
        val cancelled = OrderSession.cancelOrder(open)
        assertTrue(cancelled.orders.isEmpty())
        assertNull(cancelled.draft)
        assertNull(cancelled.selected)
        assertEquals(ReadyShortfall(ShortfallKind.Builds, 2), OrderSession.shortfall(cancelled))
        assertEquals(2, OrderSession.expected(cancelled))
    }

    // VAL-BUILD-006: a pending disband is cancelled the same way.
    @Test
    fun cancelRemovesAnEnteredDisband() {
        val s = session("f-disband").tap("gal").chip(Chips.DISBAND)
        assertEquals(mapOf("gal" to listOf("gal", "Disband")), s.orders)
        assertEquals(ReadyShortfall(ShortfallKind.Disbands, 1), OrderSession.shortfall(s))
        val cancelled = OrderSession.cancelOrder(s.tap("gal"))
        assertTrue(cancelled.orders.isEmpty())
        assertNull(cancelled.draft)
        assertEquals(ReadyShortfall(ShortfallKind.Disbands, 2), OrderSession.shortfall(cancelled))
    }

    // The cancel chip belongs to an Adjustment source with an order; nothing else offers it.
    @Test
    fun cancelIsOfferedOnlyForAnAdjustmentSourceWithAnOrder() {
        val build = session("f-build")
        assertFalse(OrderSession.canCancelOrder(build.tap("mos")))
        assertTrue(OrderSession.canCancelOrder(buildAt(build, "mos", "Army").tap("mos")))
        val disband = session("f-disband")
        assertFalse(OrderSession.canCancelOrder(disband.tap("gal")))
        assertTrue(OrderSession.canCancelOrder(disband.tap("gal").chip(Chips.DISBAND).tap("gal")))
        // Movement and Retreat: no cancel of an order, even with one entered.
        val move = session("f-start").tap("lon").chip(Chips.MOVE).tap("nth")
        assertFalse(OrderSession.canCancelOrder(move.tap("lon")))
        val retreat = session("f-retreat").tapDislodged("hol").chip(Chips.DISBAND)
        assertFalse(OrderSession.canCancelOrder(retreat.tapDislodged("hol")))
        // A draft still being entered (no order yet) offers no cancel either.
        assertFalse(OrderSession.canCancelOrder(build.tap("mos").chip(Chips.BUILD)))
        assertFalse(OrderSession.canCancelOrder(OrdersUiState()))
    }

    private fun OrdersUiState.tapDislodged(base: String) = OrderSession.tapProvince(this, base, dislodged = true)

    // cancelOrder without an Adjustment order in the draft's source leaves the state unchanged.
    @Test
    fun cancelOrderWithoutAnEnteredAdjustmentOrderDoesNothing() {
        val build = session("f-build")
        assertEquals(build, OrderSession.cancelOrder(build))
        val open = build.tap("mos")
        assertEquals(open, OrderSession.cancelOrder(open))
        val move = session("f-start").tap("lon").chip(Chips.MOVE).tap("nth").tap("lon")
        assertEquals(move, OrderSession.cancelOrder(move))
        val busy = buildAt(build, "mos", "Army").tap("mos").copy(busy = true)
        assertEquals(busy, OrderSession.cancelOrder(busy))
    }

    // VAL-BUILD-004: the other unit type replaces the order; one row, same count.
    @Test
    fun theOtherUnitTypeReplacesTheBuild() {
        val s = buildAt(session("f-build-a"), "edi", "Army")
        assertEquals(mapOf("edi" to listOf("edi", "Build", "Army")), s.orders)
        val fleet = s.tap("edi").chip(Chips.BUILD).pick("Fleet")
        assertEquals(mapOf("edi" to listOf("edi", "Build", "Fleet")), fleet.orders)
        assertEquals(1, fleet.orders.size)
        assertNull(fleet.draft)
        // And back again, from the reopened choice.
        val army = fleet.tap("edi").chip(Chips.BUILD).pick("Army")
        assertEquals(mapOf("edi" to listOf("edi", "Build", "Army")), army.orders)
        // A split-coast fleet keeps its coast choice on replace.
        val stp = buildAt(session("f-build"), "stp", "Fleet", "stp/sc")
        assertEquals(listOf("stp/sc", "Build", "Fleet"), stp.orders["stp"])
        val armyStp = stp.tap("stp").chip(Chips.BUILD).pick("Army")
        assertEquals(mapOf("stp" to listOf("stp", "Build", "Army")), armyStp.orders)
    }

    // VAL-BUILD-005: after a cancel the build goes to another free home centre.
    @Test
    fun afterCancelTheBuildGoesToAnotherFreeCentre() {
        val s = buildAt(session("f-build"), "mos", "Army")
        val cancelled = OrderSession.cancelOrder(s.tap("mos"))
        val moved = buildAt(cancelled, "war", "Army")
        assertEquals(mapOf("war" to listOf("war", "Build", "Army")), moved.orders)
        assertEquals(ReadyShortfall(ShortfallKind.Builds, 1), OrderSession.shortfall(moved))
    }

    // VAL-BUILD-005: at the limit a tap on another legal root reports the full limit, no order.
    @Test
    fun aTapAtTheLimitReportsTheFullLimitAndCreatesNoOrder() {
        val two = buildAt(buildAt(session("f-build"), "mos", "Army"), "sev", "Fleet")
        assertEquals(2, two.orders.size)
        for (p in listOf("war", "stp")) {
            val tapped = two.tap(p)
            assertTrue(OrderSession.limitFull(tapped), p)
            assertEquals(p, tapped.selected, p)
            assertNull(tapped.draft, p)
            assertEquals(two.orders, tapped.orders, p)
        }
        // The disband limit reports the same.
        val dis = session("f-disband").tap("gal").chip(Chips.DISBAND).let { OrderSession.tapProvince(it, "alb") }.chip(Chips.DISBAND)
        assertTrue(OrderSession.limitFull(dis.tap("vie")))
        assertEquals(dis.orders, dis.tap("vie").orders)
        // Not full: no report.
        assertFalse(OrderSession.limitFull(session("f-build")))
        assertFalse(OrderSession.limitFull(buildAt(session("f-build"), "mos", "Army")))
        // A source that already has an order is not "another" root: no report.
        assertFalse(OrderSession.limitFull(two.tap("mos")))
        // A province with no tree root is not a legal root: no report (nth is a sea, never a build site).
        assertFalse(OrderSession.limitFull(two.tap("nth")))
        // Movement and Retreat never report a limit.
        assertFalse(OrderSession.limitFull(session("f-start").tap("par")))
        assertFalse(OrderSession.limitFull(session("f-retreat").tap("nth")))
    }

    // The limit report goes on the next tap or order change.
    @Test
    fun theLimitReportGoesOnTheNextTapOrOrderChange() {
        val two = buildAt(buildAt(session("f-build"), "mos", "Army"), "sev", "Fleet")
        val full = two.tap("war")
        assertTrue(OrderSession.limitFull(full))
        // The next tap (any province, even the same one) clears it.
        assertFalse(OrderSession.limitFull(full.tap("war")))
        assertFalse(OrderSession.limitFull(full.tap("mos")))
        assertFalse(OrderSession.limitFull(full.tap(null)))
        // An order change clears it too: delete from the sheet, then a new entry.
        val deleted = OrderSession.delete(full, "mos")
        assertFalse(OrderSession.limitFull(deleted))
        val entered = buildAt(deleted, "war", "Army")
        assertFalse(OrderSession.limitFull(entered))
        // A unit tile selection clears it as well.
        assertFalse(OrderSession.limitFull(OrderSession.selectUnit(full, "mos")))
    }

    // VAL-BUILD-005: a unit tile (HUD selection) of a free root at the limit reports the full
    // limit too, not a silent selection; the next tile or tap clears it.
    @Test
    fun aUnitTileAtTheLimitReportsTheFullLimit() {
        val two = buildAt(buildAt(session("f-build"), "mos", "Army"), "sev", "Fleet")
        val tiled = OrderSession.selectUnit(two, "war")
        assertTrue(OrderSession.limitFull(tiled))
        assertEquals("war", tiled.selected)
        assertNull(tiled.draft)
        assertEquals(two.orders, tiled.orders)
        // The next selection of the same tile clears the report.
        assertFalse(OrderSession.limitFull(OrderSession.selectUnit(tiled, "war")))
        // A tile of a source that already has an order opens its choice instead (no report).
        val own = OrderSession.selectUnit(two, "mos")
        assertFalse(OrderSession.limitFull(own))
        assertEquals("mos", own.draft?.source)
        // Disband phase: the same for a unit without a disband at mustDisband.
        val dis = session("f-disband").tap("gal").chip(Chips.DISBAND).let { OrderSession.tapProvince(it, "alb") }.chip(Chips.DISBAND)
        assertTrue(OrderSession.limitFull(OrderSession.selectUnit(dis, "vie")))
    }

    // VAL-BUILD-005: a tap on another free root at the limit while a pick is open records the
    // full limit (the prompt pill shows it over the open pick); the pick stays open, no order.
    @Test
    fun aTapAtTheLimitWithAnOpenPickReportsAndKeepsThePick() {
        val two = buildAt(buildAt(session("f-build"), "mos", "Army"), "sev", "Fleet")
        // Reopen sev's choice and start its type pick (Army/Fleet), then tap the free war.
        val picking = two.tap("sev").chip(Chips.BUILD)
        assertTrue(picking.step is Step.Pick)
        val tapped = picking.tap("war")
        assertTrue(OrderSession.limitFull(tapped))
        assertEquals("sev", tapped.draft?.source)
        assertEquals(two.orders, tapped.orders)
        // The next tap clears the report.
        assertFalse(OrderSession.limitFull(tapped.tap("war")))
    }

    // VAL-BUILD-005: closing the pick (the pill's X or Back) after an at-limit tap clears the
    // report, so the next at-limit tap reports again instead of being silent.
    @Test
    fun closingThePickAfterAnAtLimitTapLetsTheNextTapReport() {
        val two = buildAt(buildAt(session("f-build"), "mos", "Army"), "sev", "Fleet")
        val tapped = two.tap("sev").chip(Chips.BUILD).tap("war")
        assertTrue(OrderSession.limitFull(tapped))
        val closed = OrderSession.cancel(tapped)
        assertNull(closed.draft)
        assertFalse(OrderSession.limitFull(closed))
        // The next first at-limit tap reports again (map tap and unit tile).
        assertTrue(OrderSession.limitFull(closed.tap("stp")))
        assertTrue(OrderSession.limitFull(OrderSession.selectUnit(closed, "stp")))
    }

    // The report goes with any order change: back to the types and a type choice clear it too.
    @Test
    fun draftStepsClearTheFullLimitReport() {
        val two = buildAt(buildAt(session("f-build"), "mos", "Army"), "sev", "Fleet")
        val tapped = two.tap("sev").chip(Chips.BUILD).tap("war")
        assertTrue(OrderSession.limitFull(tapped))
        assertFalse(OrderSession.limitFull(OrderSession.backToTypes(tapped)))
        assertFalse(OrderSession.limitFull(tapped.chip(Chips.BUILD)))
    }

    // VAL-OWN-003: pending orders restored from a save behave the same.
    @Test
    fun pendingOrdersOfASaveCancelAndReplaceTheSameWay() {
        // F-BUILD-A's save holds one pending build: [["edi","Build","Army"]].
        val s = OrderSession.withEntry(OrderEntry(Scenarios.tree("f-build-a")), listOf(listOf("edi", "Build", "Army")))
        assertEquals(mapOf("edi" to listOf("edi", "Build", "Army")), s.orders)
        val open = s.tap("edi")
        assertTrue(OrderSession.canCancelOrder(open))
        val cancelled = OrderSession.cancelOrder(open)
        assertTrue(cancelled.orders.isEmpty())
        val moved = buildAt(cancelled, "lon", "Fleet")
        assertEquals(mapOf("lon" to listOf("lon", "Build", "Fleet")), moved.orders)
        // At the limit (maxOrders 1) another free centre reports the full limit.
        assertTrue(OrderSession.limitFull(s.tap("lon")))
        assertEquals(s.orders, s.tap("lon").orders)
    }

    // The sheet delete keeps working next to the map cancel.
    @Test
    fun sheetDeleteStillWorks() {
        val s = buildAt(buildAt(session("f-build"), "mos", "Army"), "sev", "Fleet")
        val d = OrderSession.delete(s, "mos")
        assertEquals(mapOf("sev" to listOf("sev", "Build", "Fleet")), d.orders)
        assertNotNull(OrderSession.shortfall(d))
        // After the delete the freed limit takes a new build.
        assertTrue(OrderSession.canOrder(d, "war"))
    }
}
