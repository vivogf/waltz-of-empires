package io.github.ray.greatpowers.shared.orders

import io.github.ray.greatpowers.shared.map.ShippedMap
import io.github.ray.greatpowers.shared.testing.Scenarios
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Order entry rules on the LegalOrders trees exported by the Go core for the order-entry
 * scenarios (F-START, F-CONVOY, F-COAST, F-RETREAT, F-BUILD, F-DISBAND). The Game screen only
 * forwards taps to [OrderSession], so these tests cover what the UI can enter.
 */
class OrderEntryTest {
    private fun session(name: String) = OrderSession.withEntry(OrderEntry(Scenarios.tree(name)))

    private fun OrdersUiState.tap(base: String) = OrderSession.tapProvince(this, base)
    private fun OrdersUiState.tapDislodged(base: String) = OrderSession.tapProvince(this, base, dislodged = true)
    private fun OrdersUiState.chip(c: String) = OrderSession.chooseType(this, c)
    private fun OrdersUiState.pick(t: String) = OrderSession.pick(this, t)

    private val provinces: List<String> by lazy { ShippedMap.json.provinces.map { it.id } }

    // VAL-ORD-001 (logic): chips = order-type keys of the tree under each own unit.
    @Test
    fun chipsAreTheTreeTypesOfEachOwnUnit() {
        val tree = Scenarios.tree("f-start")
        for (src in listOf("lon", "edi", "lvp")) {
            val s = session("f-start").tap(src)
            val chips = (s.step as Step.ChooseType).chips.toSet()
            assertEquals(tree.tree.children.getValue(src).children.keys, chips, src)
        }
    }

    // VAL-ORD-002 (logic): Move targets = keys under [src, Move].
    @Test
    fun moveTargetsAreTheTreeKeys() {
        val tree = Scenarios.tree("f-start")
        for (src in listOf("lon", "edi", "lvp")) {
            val s = session("f-start").tap(src).chip(Chips.MOVE)
            assertEquals(tree.tree.children.getValue(src)["Move"]!!.children.keys.toList(), s.targets, src)
        }
        assertEquals(listOf("eng", "nth", "wal", "yor"), session("f-start").tap("lon").chip(Chips.MOVE).targets)
    }

    // VAL-ORD-003 / VAL-ORD-004
    @Test
    fun moveNeedsOneTargetAndHoldNone() {
        val move = session("f-start").tap("lon").chip(Chips.MOVE).tap("nth")
        assertEquals(mapOf("lon" to listOf("lon", "Move", "nth")), move.orders)
        assertNull(move.draft)
        val hold = session("f-start").tap("edi").chip(Chips.HOLD)
        assertEquals(mapOf("edi" to listOf("edi", "Hold")), hold.orders)
    }

    // VAL-ORD-005: support hold = [lvp, Support, edi, edi] after two picks.
    @Test
    fun supportHoldTakesTwoPicks() {
        val s1 = session("f-start").tap("lvp").chip(Chips.SUPPORT)
        assertEquals(PickKind.SupportedUnit, (s1.step as Step.Pick).kind)
        assertEquals(listOf("edi", "lon"), s1.targets)
        val s2 = s1.pick("edi")
        assertEquals(PickKind.SupportDestination, (s2.step as Step.Pick).kind)
        assertEquals(listOf("cly", "edi", "yor"), s2.targets)
        assertTrue(s2.orders.isEmpty())
        val s3 = s2.pick("edi")
        assertEquals(listOf("lvp", "Support", "edi", "edi"), s3.orders["lvp"])
    }

    // VAL-ORD-006: support move destinations = keys under [edi, Support, lon].
    @Test
    fun supportMoveOffersOnlyTheTreeDestinations() {
        val tree = Scenarios.tree("f-start")
        val s = session("f-start").tap("edi").chip(Chips.SUPPORT).pick("lon")
        assertEquals(tree.tree["edi"]!!["Support"]!!["lon"]!!.children.keys.toList(), s.targets)
        assertEquals(listOf("edi", "Support", "lon", "nth"), s.tap("nth").orders["edi"])
    }

    // VAL-ORD-007: convoy picks: armies under [nth, Convoy], then destinations under [nth, Convoy, yor].
    @Test
    fun convoyOffersTreeArmiesThenTreeDestinations() {
        val tree = Scenarios.tree("f-convoy")
        val s1 = session("f-convoy").tap("nth").chip(Chips.CONVOY)
        assertEquals(PickKind.ConvoyedArmy, (s1.step as Step.Pick).kind)
        assertEquals(tree.tree["nth"]!!["Convoy"]!!.children.keys.toList(), s1.targets)
        val s2 = s1.pick("yor")
        assertEquals(PickKind.ConvoyDestination, (s2.step as Step.Pick).kind)
        assertEquals(tree.tree["nth"]!!["Convoy"]!!["yor"]!!.children.keys.toList(), s2.targets)
        assertEquals(listOf("nth", "Convoy", "yor", "nwy"), s2.pick("nwy").orders["nth"])
    }

    // VAL-ORD-008: nwy (not adjacent to yor) is a target of the Move chip; the convoy switch gives MoveViaConvoy.
    @Test
    fun convoyedMoveIsUnderTheMoveChip() {
        val s = session("f-convoy").tap("yor")
        val chips = (s.step as Step.ChooseType).chips
        assertTrue(Chips.MOVE in chips && MOVE_VIA_CONVOY !in chips, "chips $chips")
        val move = s.chip(Chips.MOVE)
        assertTrue("nwy" in move.targets, "targets ${move.targets}")
        assertEquals(listOf("yor", "Move", "nwy"), move.tap("nwy").orders["yor"])
        val via = OrderSession.setViaConvoy(move, true)
        assertEquals(Scenarios.tree("f-convoy").tree["yor"]!![MOVE_VIA_CONVOY]!!.children.keys.toList(), via.targets)
        assertEquals(listOf("yor", MOVE_VIA_CONVOY, "nwy"), via.tap("nwy").orders["yor"])
    }

    // VAL-ORD-009: the Spain targets of mid are the coast nodes; a map tap on spa asks for the coast.
    @Test
    fun splitCoastNeedsACoastChoice() {
        val s = session("f-coast").tap("mid").chip(Chips.MOVE)
        assertEquals(listOf("spa/nc", "spa/sc"), s.targets.filter { baseOf(it) == "spa" })
        assertTrue("spa" !in s.targets)
        val tapped = s.tap("spa")
        assertTrue(tapped.orders.isEmpty())
        assertEquals(listOf("spa/nc", "spa/sc"), tapped.targets)
        assertEquals(listOf("mid", "Move", "spa/nc"), tapped.pick("spa/nc").orders["mid"])
        assertEquals(listOf("mid", "Move", "spa/sc"), s.pick("spa/sc").orders["mid"])
    }

    // VAL-ORD-019: one row per unit; a new order replaces the old one.
    @Test
    fun newOrderReplacesTheOldOne() {
        var s = session("f-start").tap("lon").chip(Chips.MOVE).tap("nth")
        assertEquals(1, s.orders.size)
        s = s.tap("lon").chip(Chips.HOLD)
        assertEquals(mapOf("lon" to listOf("lon", "Hold")), s.orders)
        s = s.tap("lon").chip(Chips.MOVE).tap("eng")
        assertEquals(mapOf("lon" to listOf("lon", "Move", "eng")), s.orders)
        assertEquals(listOf(listOf("lon", "Move", "eng")), OrderSession.submitList(s))
    }

    // VAL-ORD-020
    @Test
    fun deleteRemovesOnlyThatRow() {
        val s = session("f-start").tap("lon").chip(Chips.MOVE).tap("nth").tap("edi").chip(Chips.HOLD)
        val d = OrderSession.delete(s, "lon")
        assertEquals(mapOf("edi" to listOf("edi", "Hold")), d.orders)
    }

    // VAL-ORD-021: foreign units and non-target provinces add nothing.
    @Test
    fun foreignUnitsAndNonTargetsAddNothing() {
        for (foreign in listOf("par", "ber", "mos")) {
            val s = session("f-start").tap(foreign)
            assertNull(s.step, foreign)
            assertTrue(s.targets.isEmpty() && s.orders.isEmpty(), foreign)
        }
        var s = session("f-start").tap("lon").chip(Chips.MOVE)
        for (p in listOf("bel", "cly")) {
            s = s.tap(p)
            assertTrue(s.orders.isEmpty(), p)
            assertEquals("lon", s.draft?.source, p)
        }
        assertEquals(listOf("lon", "Move", "nth"), s.tap("nth").orders["lon"])
        // S8: an own unit that is not a target starts its own order (VAL-ORD-021 b).
        val edi = s.tap("edi")
        assertTrue(edi.orders.isEmpty())
        assertEquals("edi", edi.draft?.source)
    }

    @Test
    fun retreatPhaseShowsRetreatAndDisbandOnlyForTheDislodgedUnit() {
        val base = session("f-retreat")
        assertNull(base.tap("nth").step)
        assertNull(base.tap("lon").step)
        // A plain tap on hol (the attacker's token or the province) only selects it.
        assertNull(base.tap("hol").draft)
        assertEquals("hol", base.tap("hol").selected)
        assertEquals(listOf(Chips.RETREAT, Chips.DISBAND), (base.tapDislodged("hol").step as Step.ChooseType).chips)
        val pick = base.tapDislodged("hol").chip(Chips.RETREAT)
        assertEquals(listOf("bel", "kie"), pick.targets)
        assertEquals(listOf("bel", "kie"), pick.tap("hol").targets)
        assertEquals(Step.ChooseType::class, pick.tapDislodged("hol").step!!::class)
        assertEquals(listOf("hol", "Move", "bel"), pick.tap("bel").orders["hol"])
    }

    @Test
    fun buildsOfferUnitTypesAndCoastsAndStopAtTheLimit() {
        val base = session("f-build")
        assertEquals(listOf("Army"), base.tap("mos").chip(Chips.BUILD).choices)
        assertEquals(listOf("Army", "Fleet"), base.tap("stp").chip(Chips.BUILD).choices)
        val fleet = base.tap("stp").chip(Chips.BUILD).pick("Fleet")
        assertEquals(PickKind.Coast, (fleet.step as Step.Pick).kind)
        assertEquals(listOf("stp/nc", "stp/sc"), fleet.targets)
        assertEquals(listOf("stp/sc", "Build", "Fleet"), fleet.pick("stp/sc").orders["stp"])
        val two = base.tap("mos").chip(Chips.BUILD).pick("Army").tap("sev").chip(Chips.BUILD).pick("Fleet")
        assertEquals(2, two.orders.size)
        assertNull(two.tap("war").step)
        assertNull(two.tap("stp").step)
        assertTrue(OrderSession.delete(two, "mos").tap("war").step is Step.ChooseType)
    }

    @Test
    fun disbandsStopAtMustDisband() {
        val s = session("f-disband").tap("gal").chip(Chips.DISBAND).tap("alb").chip(Chips.DISBAND)
        assertEquals(setOf("gal", "alb"), s.orders.keys)
        assertNull(s.tap("vie").step)
    }

    /**
     * VAL-ORD-023 (logic): from an empty order list, walk every province tap, every chip, the
     * convoy switch and every list item at every pick step; the orders that reach the list are
     * exactly the tree paths, for all six scenarios.
     */
    @Test
    fun exactlyTheTreePathsCanBeEntered() {
        val report = StringBuilder()
        for (name in Scenarios.names) {
            val tree = Scenarios.tree(name)
            val start = session(name)
            val entered = mutableSetOf<List<String>>()
            val seen = mutableSetOf<Draft?>()
            fun explore(s: OrdersUiState) {
                if (s.orders.isNotEmpty()) {
                    entered += s.orders.values
                    return
                }
                if (!seen.add(s.draft)) return
                val next = mutableListOf<OrdersUiState>()
                provinces.forEach { next += s.tap(it) }
                // Dislodged units have their own token (Retreat phase).
                s.entry?.tree?.takeIf { it.phase.type == "Retreat" }?.let { provinces.forEach { next += s.tapDislodged(it) } }
                (s.step as? Step.ChooseType)?.chips?.forEach { next += s.chip(it) }
                (s.step as? Step.Pick)?.let { pick ->
                    pick.options.forEach { next += s.pick(it) }
                    s.draft?.let { d -> s.entry?.let { e -> if (e.hasViaConvoy(d.source)) next += OrderSession.setViaConvoy(s, !d.viaConvoy) } }
                }
                (s.draft?.chip)?.let { _ -> s.draft?.let { d -> s.entry?.chips(d.source)?.forEach { next += s.chip(it) } } }
                next.forEach(::explore)
            }
            explore(start)
            val paths = tree.paths().toSet()
            report.append("$name paths=${paths.size} entered=${entered.size} missing=${paths - entered} extra=${entered - paths}\n")
            assertEquals(paths, entered, name)
        }
        println(report)
    }
}
