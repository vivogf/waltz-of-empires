package io.github.ray.greatpowers.orders

import android.util.Log
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.map.MapTestDriver
import io.github.ray.greatpowers.map.TestOutput
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapAssets
import io.github.ray.greatpowers.shared.map.MapOrdersKey
import io.github.ray.greatpowers.shared.map.MapTargetsKey
import io.github.ray.greatpowers.shared.model.OrderNode
import io.github.ray.greatpowers.shared.ui.ORDER_ARC_TAG
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Order entry with the real Go core on the landscape Game screen (validation contract,
 * VAL-ORD-001…009, 020, 024, 025, 029, 031, 032). Each test writes `val-ord-<nnn>.txt` with
 * expected vs. actual values (and screenshots where the contract asks for them) to the
 * additional test output dir; the same lines go to logcat (tag `OrderEntryRealCoreTest`).
 */
@RunWith(AndroidJUnit4::class)
class OrderEntryRealCoreTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private fun withScenario(name: String, evidence: String, block: OrderTestDriver.(StringBuilder) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val d = OrderTestDriver(rule, scenario)
            val log = StringBuilder("scenario $name\n")
            try {
                d.open(name)
                d.block(log)
            } finally {
                TestOutput.write("$evidence.txt", log.toString())
                Log.i(TAG, log.toString())
                d.close()
            }
        }
    }

    private fun OrderNode.at(vararg path: String): OrderNode = path.fold(this) { n, k -> n[k] ?: error("tree has no ${path.toList()}") }

    @Test
    fun val001_chipsMatchTheTreeInAnArcAtTheUnitOverTheWholeScreenMap() = withScenario("f-start", "val-ord-001") { log ->
        val tree = coreTree().tree
        for (src in listOf("lon", "edi", "lvp")) {
            tapMap("unit:$src")
            val want = tree.children.getValue(src).children.keys
            val got = tags("order-type:")
            log.append("$src expected=${want.sorted()} actual=${got.sorted()}\n")
            assertEquals(src, want, got)
            click("btn:cancel-order")
        }
        val map = bounds(MAP_TAG)
        tapMap("unit:lon")
        val arc = bounds(ORDER_ARC_TAG)
        val unit = bounds("unit:lon")
        log.append("map=$map arc=$arc unit:lon=$unit\n")
        // Architecture §13: the map is the whole screen; the chips sit in an arc at the unit.
        assertTrue("arc $arc is not at the unit $unit", arc.contains(unit.center))
        assertTrue("arc $arc is not a small overlay of $map", arc.width < map.width / 2 && arc.height < map.height * 0.8f)
        for (hud in listOf("phase-pill", "btn:menu", "orders-handle", "btn:ready")) {
            val b = bounds(hud)
            log.append("$hud=$b\n")
            assertTrue("$hud $b off the map", map.contains(b.center))
        }
        for (gone in listOf("side-panel", "order-panel", "game-top-bar", "hud:panel")) {
            assertTrue("$gone is still shown", rule.onAllNodesWithTag(gone, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        }
        TestOutput.screenshot("val-ord-001-arc")
        click("btn:cancel-order")
        // The selection camera keeps its zoom after the arc closes; the layout check is at 1.0x.
        MapTestDriver(rule).fitWhole()
        MapTestDriver(rule).assertWholeMapVisibleAtFitScreen(4096, 3835)
        log.append("fit-screen: whole map visible in the whole screen at 1.0x, ${MapTestDriver(rule).viewState()}\n")
        TestOutput.screenshot("val-ord-001-layout")
    }

    @Test
    fun val002_moveTargetsAreExactlyTheTreeKeys() = withScenario("f-start", "val-ord-002") { log ->
        val tree = coreTree().tree
        for (src in listOf("edi", "lvp", "lon")) {
            tapMap("unit:$src")
            click("order-type:Move")
            val want = tree.at(src, "Move").children.keys
            val got = tags("target:")
            val highlighted = rule.onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTargetsKey]
            log.append("$src expected=${want.sorted()} list=${got.sorted()} map=${highlighted.sorted()}\n")
            assertEquals(src, want, got)
            assertEquals(src, want, highlighted)
            if (src != "lon") click("btn:cancel-order")
        }
        assertEquals(setOf("eng", "nth", "wal", "yor"), tags("target:"))
        TestOutput.screenshot("ord-002-lon-move")
    }

    @Test
    fun val005_supportHoldIsAcceptedBySubmit() = withScenario("f-start", "val-ord-005") { log ->
        enter("lvp", "Support", "edi", "edi")
        val row = text("order-row:lvp")
        log.append("order-row:lvp '$row'\n")
        assertTrue(row, row.contains("Support") && row.contains("Edinburgh") && row.contains("hold"))
        readyAndWait()
        val res = game.lastSubmit!!
        log.append("submitted ${res.results.map { it.order }} result $res\n")
        assertEquals(listOf("lvp", "Support", "edi", "edi"), res.results.single().order)
        assertTrue(res.results.single().ok)
    }

    @Test
    fun val006_supportMoveOffersTheTreeDestinations() = withScenario("f-start", "val-ord-006") { log ->
        val want = coreTree().tree.at("edi", "Support", "lon").children.keys
        tapMap("unit:edi")
        click("order-type:Support")
        click("target:lon")
        val got = tags("target:")
        log.append("[edi Support lon] expected=${want.sorted()} actual=${got.sorted()}\n")
        assertEquals(want, got)
        click("target:nth")
        val row = text("order-row:edi")
        log.append("order-row:edi '$row'\n")
        assertTrue(row, row.contains("Support London to North Sea"))
    }

    @Test
    fun val007_val008_convoyAndConvoyedMove() = withScenario("f-convoy", "val-ord-007-008") { log ->
        val tree = coreTree().tree
        tapMap("unit:nth")
        click("order-type:Convoy")
        val first = tags("target:")
        log.append("first pick expected=${tree.at("nth", "Convoy").children.keys.sorted()} actual=${first.sorted()}\n")
        assertEquals(tree.at("nth", "Convoy").children.keys, first)
        click("target:yor")
        val second = tags("target:")
        log.append("second pick expected=${tree.at("nth", "Convoy", "yor").children.keys.sorted()} actual=${second.sorted()}\n")
        assertEquals(tree.at("nth", "Convoy", "yor").children.keys, second)
        TestOutput.screenshot("val-ord-007-second-pick")
        click("target:nwy")
        val convoyRow = text("order-row:nth")
        log.append("order-row:nth '$convoyRow'\n")
        assertTrue(convoyRow, convoyRow.contains("Convoy Yorkshire to Norway"))

        tapMap("unit:yor")
        click("order-type:Move")
        val moveTargets = tags("target:")
        log.append("yor Move targets ${moveTargets.sorted()} (nwy offered: ${"nwy" in moveTargets})\n")
        assertTrue("nwy" in moveTargets)
        click("target:nwy")
        val moveRow = text("order-row:yor")
        log.append("order-row:yor '$moveRow'\n")
        assertTrue(moveRow, moveRow.contains("Move to Norway"))
        readyAndWait()
        val report = game.lastAdvance!!.phases.first()
        val move = report.moves.firstOrNull { it.from == "yor" && it.to == "nwy" }
        log.append("submit ${game.lastSubmit}\nPhaseReport ${report.phase} move $move\n")
        assertTrue("no move yor→nwy via nth: ${report.moves}", move?.via?.contains("nth") == true)
    }

    @Test
    fun val009_splitCoastNeedsACoast() = withScenario("f-coast", "val-ord-009") { log ->
        val tree = coreTree().tree
        tapMap("unit:mid")
        click("order-type:Move")
        val spain = tags("target:").filter { it.substringBefore('/') == "spa" }.toSet()
        val want = tree.at("mid", "Move").children.keys.filter { it.substringBefore('/') == "spa" }.toSet()
        log.append("Spain targets expected=${want.sorted()} actual=${spain.sorted()}\n")
        assertEquals(setOf("spa/nc", "spa/sc"), want)
        assertEquals(want, spain)
        click("target:spa/nc")
        val row = text("order-row:mid")
        log.append("order-row:mid '$row'\n")
        assertTrue(row, row.contains("north coast"))
        readyAndWait()
        val sent = game.lastSubmit!!.results.single()
        log.append("submitted ${sent.order} ok=${sent.ok}\n")
        assertEquals("spa/nc", sent.order.last())
        assertTrue(sent.ok)
    }

    @Test
    fun val020_deletedOrderDefaultsToHold() = withScenario("f-start", "val-ord-020") { log ->
        enter("lon", "Move", "nth")
        tapMap("unit:edi")
        click("order-type:Hold")
        click("order-delete:lon")
        val rows = tags("order-row:")
        log.append("rows after delete $rows\n")
        assertEquals(setOf("edi"), rows)
        readyAndWait()
        val england = game.lastAdvance!!.phases.first().orders.filter { it.nation == "England" }
        log.append("England orders in the PhaseReport ${england.map { it.order }}\n")
        assertTrue(england.any { it.order == listOf("lon", "Hold") })
        assertTrue(game.lastAdvance!!.state.units.any { it.province == "lon" && it.nation == "England" })
    }

    @Test
    fun val024_everyOrderOfReadyIsAccepted() = withScenario("f-start", "val-ord-024") { log ->
        enter("lon", "Move", "nth")
        enter("edi", "Support", "lon", "nth")
        tapMap("unit:lvp")
        click("order-type:Hold")
        readyAndWait()
        val res = game.lastSubmit!!
        log.append("Submit result $res\n")
        assertEquals(3, res.accepted)
        assertTrue(res.results.all { it.ok })
        val sent = res.results.map { it.order }.toSet()
        val reported = game.lastAdvance!!.phases.first().orders.filter { it.nation == "England" }.map { it.order }.toSet()
        log.append("PhaseReport England orders $reported\n")
        assertEquals(sent, reported)
    }

    @Test
    fun val025_missingOrdersDefaultToHold() = withScenario("f-start", "val-ord-025") { log ->
        readyAndWait()
        val england = game.lastAdvance!!.phases.first().orders.filter { it.nation == "England" }.map { it.order }.toSet()
        log.append("submitted ${game.lastSubmit} England orders $england\n")
        assertEquals(setOf(listOf("edi", "Hold"), listOf("lon", "Hold"), listOf("lvp", "Hold")), england)
        val units = game.lastAdvance!!.state.units.filter { it.nation == "England" }.map { it.province }.toSet()
        log.append("English units after Advance $units\n")
        assertEquals(setOf("edi", "lon", "lvp"), units)
    }

    @Test
    fun val029_phaseLabelFollowsState() {
        val steps = mutableListOf<String>()
        fun label() = rule.onNodeWithTag("phase-label").fetchSemanticsNode().config[SemanticsProperties.Text].joinToString(" ")
        withScenario("f-start", "val-ord-029-start") { log ->
            steps += "F-START: ${label()}"
            assertEquals("Spring 1901 Movement", label())
            readyAndWait()
            steps += "after Ready: ${label()}"
            assertEquals("Fall 1901 Movement", label())
            log.append(steps.joinToString("\n"))
        }
        withScenario("f-retreat", "val-ord-029-retreat") { log ->
            log.append("F-RETREAT: ${label()}\n")
            assertEquals("Fall 1901 Retreat", label())
        }
        withScenario("f-build", "val-ord-029-build") { log ->
            log.append("F-BUILD: ${label()}\n")
            assertEquals("Fall 1901 Adjustment", label())
            readyAndWait()
            log.append("after Ready: ${label()}\n")
            assertEquals("Spring 1902 Movement", label())
        }
    }

    @Test
    fun val031_targetListMirrorsTheMapAndNeedsNoCoordinates() = withScenario("f-start", "val-ord-031") { log ->
        // Only node clicks by tag: the unit's province node (accessibility click), chips and list items.
        clickProvince("lon")
        click("order-type:Move")
        val listed = tags("target:")
        val texts = listed.associateWith { rule.onNodeWithTag("target:$it", useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString() }
        openSheet()
        val inSheet = tags("target:")
        val panel = bounds("sheet:orders")
        val map = bounds(MAP_TAG)
        log.append("Move dots $texts, sheet list $inSheet sheet=$panel map=$map\n")
        assertEquals(coreTree().tree.at("lon", "Move").children.keys, listed)
        assertEquals(listed, inSheet)
        assertTrue(texts.values.all { it.isNotBlank() })
        for (t in listed) {
            val b = bounds("target:$t")
            assertTrue("target:$t $b not in the sheet", panel.contains(b.center))
        }
        TestOutput.screenshot("val-ord-031-list")
        click("target:nth")
        assertEquals(listOf("lon", "Move", "nth"), game.orders.value.orders["lon"])
        clickProvince("edi")
        click("order-type:Support")
        val supported = tags("target:")
        assertEquals(coreTree().tree.at("edi", "Support").children.keys, supported)
        click("target:lon")
        val dests = tags("target:")
        assertEquals(coreTree().tree.at("edi", "Support", "lon").children.keys, dests)
        click("target:nth")
        log.append("Support lists $supported then $dests; rows ${tags("order-row:")}\n")
        assertEquals(setOf("lon", "edi"), tags("order-row:"))
    }

    @Test
    fun val032_ordersAreDrawnOnTheMap() = withScenario("f-start", "val-ord-032") { log ->
        enter("lon", "Move", "nth")
        enter("edi", "Support", "lon", "nth")
        tapMap("unit:lvp")
        click("order-type:Hold")
        val drawn = rule.onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapOrdersKey]
        log.append("drawn $drawn\n")
        assertEquals(3, drawn.size)
        TestOutput.screenshot("ord-032-orders-1x")
        // A closer look: about 3× around London (the marks keep their screen size).
        val m = MapTestDriver(rule)
        m.zoomTo(3f)
        m.centerOn(runBlocking { MapAssets.load("classical") }.unitAnchor("lon")!!)
        m.waitReady()
        log.append("zoomed ${m.viewState()}\n")
        TestOutput.screenshot("ord-032-orders")
        click("order-delete:lon")
        val after = rule.onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapOrdersKey]
        log.append("after delete $after\n")
        assertTrue(after.none { it.first() == "lon" })
        TestOutput.screenshot("ord-032-deleted")
    }

    private companion object {
        const val TAG = "OrderEntryRealCoreTest"
    }
}
