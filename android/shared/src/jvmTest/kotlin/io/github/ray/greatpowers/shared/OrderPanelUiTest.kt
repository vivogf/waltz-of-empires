package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.test.waitUntilExactlyOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapOrdersKey
import io.github.ray.greatpowers.shared.map.MapTargetsKey
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.map.MapViewStateKey
import io.github.ray.greatpowers.shared.map.MapViewport
import io.github.ray.greatpowers.shared.map.ShippedMap
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.testing.fitWholeMap
import io.github.ray.greatpowers.shared.testing.isMapNodeTag
import io.github.ray.greatpowers.shared.testing.tapMapNode
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.GreatPowersApp
import io.github.ray.greatpowers.shared.ui.HomeStateHolder
import io.github.ray.greatpowers.shared.ui.READY_PROGRESS_TAG
import io.github.ray.greatpowers.shared.ui.READY_CONFIRM_BUTTON_TAG
import io.github.ray.greatpowers.shared.ui.READY_CONFIRM_TAG
import io.github.ray.greatpowers.shared.ui.newGameConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Game screen with its order arc, target dots and orders sheet, driven like a player (taps
 * on unit/province nodes, arc chips, target dots and sheet items) against [ScenarioFakeEngine],
 * which replays the Go-exported trees.
 */
@OptIn(ExperimentalTestApi::class)
class OrderPanelUiTest {
    private class Opened(val game: GameStateHolder, val engine: ScenarioFakeEngine, val scope: CoroutineScope)

    /**
     * Opens [scenario] in the Game screen filling the test window. The double-tap guard is off
     * ([guardMs] 0) unless a test sets it with its own [clock].
     */
    private fun ComposeUiTest.open(
        scenario: String = "f-start",
        engine: ScenarioFakeEngine = ScenarioFakeEngine(),
        guardMs: Long = 0,
        clock: () -> Long = { 0L },
        camera: Boolean = true,
    ): Opened {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        // These tests cover order entry, so Ready goes straight to the next phase.
        val game = GameStateHolder(GameRepository(engine), scope, clock, settings = MemoryAppSettings(false))
            .apply { pickGuardMs = guardMs }
        if (scenario == "f-start") game.newGame(newGameConfig("England", "normal", seed = 1)) else game.load(Scenarios.save(scenario))
        setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}, selectionCamera = camera) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        fitWholeMap()
        waitUntil(timeoutMillis = 10_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null }
        return Opened(game, engine, scope)
    }

    private fun ComposeUiTest.tap(tag: String) {
        if (isMapNodeTag(tag)) return tapMapNode(tag)
        onNodeWithTag(tag).performTouchInput { click() }
        waitForIdle()
    }

    /** Opens the orders sheet (rows, delete controls, errors and the target list live there). */
    private fun ComposeUiTest.openSheet() {
        if (onAllNodes(hasTestTag("sheet:orders")).fetchSemanticsNodes().isEmpty()) click("orders-handle")
    }

    /** The row of [src] in the opened orders sheet. */
    private fun ComposeUiTest.row(src: String): androidx.compose.ui.test.SemanticsNodeInteraction {
        openSheet()
        return onNodeWithTag("order-row:$src")
    }

    private fun ComposeUiTest.rows(): Set<String> {
        openSheet()
        return tagsWith("order-row:")
    }

    /** Scrolls the sheet to the node if it is in a scrolling list, then clicks it. */
    private fun ComposeUiTest.click(tag: String) {
        val node = onNodeWithTag(tag)
        runCatching { node.performScrollTo() }
        node.performClick()
        waitForIdle()
    }

    /** Tags with [prefix] of every node in the semantics tree, without the prefix. */
    private fun ComposeUiTest.tagsWith(prefix: String): Set<String> =
        onAllNodes(SemanticsMatcher("tag starts with $prefix") { n -> n.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true }, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.TestTag].removePrefix(prefix) }
            .toSet()

    private fun ComposeUiTest.mapConfig() = onNodeWithTag(MAP_TAG).fetchSemanticsNode().config

    // System back in a game: it closes the orders sheet first, then the open order entry (arc or
    // pick), and with neither open it is not the game's (the app goes Home). A plain province
    // selection without an arc does not take it.
    @Test
    fun systemBackClosesTheSheetThenTheEntryButNotAPlainSelection() = runAt {
        val o = open()
        openSheet()
        runOnIdle { assertTrue(o.game.back()) }
        waitForIdle()
        assertTrue(onAllNodes(hasTestTag("sheet:orders")).fetchSemanticsNodes().isEmpty(), "sheet still open")
        tap("unit:lon")
        click("order-type:Move")
        runOnIdle { assertTrue(o.game.back()) }
        waitForIdle()
        assertEquals(null, o.game.orders.value.draft)
        assertTrue(onAllNodes(hasTestTag("order-arc")).fetchSemanticsNodes().isEmpty(), "arc still open")
        tap("province:par")
        assertEquals("par", o.game.orders.value.selected)
        runOnIdle { kotlin.test.assertFalse(o.game.back()) }
        assertTrue(o.game.orders.value.orders.isEmpty())
        o.scope.cancel()
    }

    // A unit whose token the screen edge cuts (its centre just past the edge) is still on screen
    // for the player: its arc stays shown, with every chip inside the screen.
    @Test
    fun theArcOfAUnitCutByTheScreenEdgeStaysInsideTheScreen() = runAt {
        // The drags below are sized from a still view; the selection camera would pan it first.
        open(camera = false)
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        val c = Offset(root.width * 0.5f, root.height * 0.5f)
        // Zoomed to 4×, so London can be dragged down past the bottom edge.
        repeat(3) {
            onNodeWithTag(MAP_TAG).performTouchInput { pinch(c - Offset(40f, 0f), c - Offset(320f, 0f), c + Offset(40f, 0f), c + Offset(320f, 0f), 300) }
            waitForIdle()
        }
        assertEquals(4f, mapConfig()[MapViewStateKey].zoom, 0.01f)
        tap("unit:lon")
        waitUntilExactlyOneExists(hasTestTag("order-arc"), 5_000)
        // Drag lon's centre just below the bottom edge; the token's top part stays on screen. The
        // touch slop eats part of each drag, so drag in steps.
        // The unit nodes sit in the zoomed map layer: their centre maps through that transform.
        fun lonCentre() = onNodeWithTag("unit:lon", useUnmergedTree = true).fetchSemanticsNode().let { it.layoutInfo.coordinates.localToRoot(Offset(it.size.width / 2f, it.size.height / 2f)) }
        fun lonCentreY() = lonCentre().y
        val past = 8f
        val from = Offset(root.width * 0.5f, root.height * 0.2f)
        repeat(4) {
            val dy = root.bottom + past - lonCentreY()
            if (dy > 0f) {
                onNodeWithTag(MAP_TAG).performTouchInput { swipe(from, from + Offset(0f, dy), 600) }
                waitForIdle()
            }
        }
        val moved = onNodeWithTag("unit:lon", useUnmergedTree = true).fetchSemanticsNode()
        val at = lonCentre()
        assertTrue(at.y > root.bottom && at.y < root.bottom + 2 * past && at.x > root.left && at.x < root.right, "lon is not cut by the bottom edge: centre $at, bounds ${moved.boundsInRoot}")
        val chips = tagsWith("order-type:")
        assertTrue(chips.isNotEmpty(), "the arc lost its chips")
        // A hidden arc leaves its nodes in the tree but unplaced (with stale or zero bounds).
        val arcNode = onNodeWithTag("order-arc", useUnmergedTree = true).fetchSemanticsNode()
        val arc = arcNode.boundsInRoot
        assertTrue(arcNode.layoutInfo.isPlaced && arc.width > 0f && arc.height > 0f, "the arc is hidden: $arc")
        for (chip in chips) {
            val node = onNodeWithTag("order-type:$chip", useUnmergedTree = true).fetchSemanticsNode()
            assertTrue(node.layoutInfo.isPlaced, "chip $chip is not placed")
            val b = node.boundsInRoot
            assertTrue(arc.inflate(0.5f).contains(b.topLeft) && arc.inflate(0.5f).contains(b.bottomRight), "chip $chip at $b is outside the arc $arc")
            assertTrue(b.width > 0f && b.left >= root.left && b.top >= root.top && b.right <= root.right && b.bottom <= root.bottom, "chip $chip at $b is not inside the screen $root")
        }
    }

    // VAL-ORD-001: chips per own unit equal the tree types, all inside the one order arc; no side
    // panel, order panel or top bar; the map fills the whole screen (architecture §13).
    @Test
    fun chipsMatchTheTreeInsideTheArcOverTheWholeScreenMap() = runAt {
        val o = open()
        val tree = Scenarios.tree("f-start")
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        for (src in listOf("lon", "edi", "lvp")) {
            tap("unit:$src")
            assertEquals(tree.tree.children.getValue(src).children.keys, tagsWith("order-type:"), src)
            assertTrue(tagsWith("target:").isEmpty(), src)
            val arcs = onAllNodesWithTag("order-arc", useUnmergedTree = true).fetchSemanticsNodes()
            assertEquals(1, arcs.size, src)
            val arc = arcs.single().boundsInRoot
            assertTrue(arc.width < root.width / 2 && arc.height < root.height, "arc $arc is a full-screen node")
            for (chip in tagsWith("order-type:")) {
                val b = onNodeWithTag("order-type:$chip", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                assertTrue(arc.inflate(0.5f).contains(b.topLeft) && arc.inflate(0.5f).contains(b.bottomRight), "$src $chip $b outside the arc $arc")
            }
        }
        for (gone in listOf("side-panel", "order-panel", "game-top-bar", "hud:panel")) {
            assertTrue(onAllNodesWithTag(gone, useUnmergedTree = true).fetchSemanticsNodes().isEmpty(), "$gone still exists")
        }
        val map = onNodeWithTag(MAP_TAG).fetchSemanticsNode()
        assertEquals(root, map.boundsInRoot, "the map is not the whole screen")
        val v = map.config[MapViewStateKey]
        assertEquals(MapViewport.fitScale(ShippedMap.json.width, ShippedMap.json.height, root.width, root.height), v.fitScale, 1e-5f)
        o.scope.cancel()
    }

    // VAL-ORD-002, VAL-ORD-031: Move targets in the list = tree keys = map highlight; a list tap equals a map tap.
    @Test
    fun moveTargetsAreListedHighlightedAndPickable() = runAt {
        val o = open()
        val tree = Scenarios.tree("f-start")
        for (src in listOf("lon", "edi", "lvp")) {
            tap("unit:$src")
            click("order-type:Move")
            val want = tree.tree[src]!!["Move"]!!.children.keys
            assertEquals(want, tagsWith("target:"), src)
            assertEquals(want, mapConfig()[MapTargetsKey], src)
            click("btn:cancel-order")
        }
        tap("unit:lon")
        click("order-type:Move")
        // The sheet lists the same targets as the map dots; with the sheet open only the list is accessible.
        openSheet()
        assertEquals(setOf("eng", "nth", "wal", "yor"), tagsWith("target:"))
        val sheet = onNodeWithTag("sheet:orders").fetchSemanticsNode().boundsInRoot
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue(sheet.width <= root.width * 0.42f && sheet.left >= root.center.x, "sheet $sheet not on the right side")
        for (t in listOf("eng", "nth", "wal", "yor")) {
            val item = onNodeWithTag("target:$t").fetchSemanticsNode()
            assertTrue(sheet.contains(item.boundsInRoot.center), "target:$t outside the sheet")
            assertTrue(item.config[SemanticsProperties.Text].joinToString().isNotBlank(), "target:$t has no text")
        }
        onNodeWithTag("target:nth", useUnmergedTree = true).assertTextEquals("North Sea")
        click("target:nth")
        val listRow = row("lon").fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()
        assertEquals(1, onAllNodesWithTag("order-row:lon").fetchSemanticsNodes().size)
        // The same order through a map tap on the province.
        tap("unit:lon")
        click("order-type:Move")
        tap("province:nth")
        assertEquals(listRow, row("lon").fetchSemanticsNode().config[SemanticsProperties.Text].joinToString())
        assertEquals(listOf("lon", "Move", "nth"), o.game.orders.value.orders["lon"])
        o.scope.cancel()
    }

    // VAL-ORD-003, 004, 005, 006, 024 (UI part): rows for Move, Hold, Support hold, Support move.
    @Test
    fun movementOrderRowsNameTheirOrders() = runAt {
        val o = open()
        tap("unit:lon"); click("order-type:Move"); click("target:nth")
        row("lon").assertTextContains("Move", substring = true).assertTextContains("North Sea", substring = true)
        assertEquals(1, rows().size)
        tap("unit:edi"); click("order-type:Hold")
        row("edi").assertTextContains("Edinburgh: Hold")
        tap("unit:lvp"); click("order-type:Support"); click("target:edi")
        onNodeWithTag("target:edi", useUnmergedTree = true).assertTextEquals("Edinburgh (hold)")
        click("target:edi")
        row("lvp").assertTextContains("Liverpool: Support Edinburgh to hold")
        tap("unit:edi"); click("order-type:Support"); click("target:lon")
        assertEquals(Scenarios.tree("f-start").tree["edi"]!!["Support"]!!["lon"]!!.children.keys, tagsWith("target:"))
        click("target:nth")
        row("edi").assertTextContains("Edinburgh: Support London to North Sea")
        assertEquals(
            listOf(listOf("lon", "Move", "nth"), listOf("edi", "Support", "lon", "nth"), listOf("lvp", "Support", "edi", "edi")),
            o.game.orders.value.orders.values.toList(),
        )
        o.scope.cancel()
    }

    // VAL-ORD-007, VAL-ORD-008: convoy picks and the convoyed army move under the Move chip.
    @Test
    fun convoyAndConvoyedMove() = runAt {
        val o = open("f-convoy")
        val tree = Scenarios.tree("f-convoy")
        tap("unit:nth"); click("order-type:Convoy")
        assertEquals(tree.tree["nth"]!!["Convoy"]!!.children.keys, tagsWith("target:"))
        click("target:yor")
        assertEquals(tree.tree["nth"]!!["Convoy"]!!["yor"]!!.children.keys, tagsWith("target:"))
        click("target:nwy")
        row("nth").assertTextContains("North Sea: Convoy Yorkshire to Norway")
        tap("unit:yor")
        assertEquals(setOf("Hold", "Move", "Support"), tagsWith("order-type:"))
        click("order-type:Move")
        assertTrue("nwy" in tagsWith("target:"))
        click("target:nwy")
        row("yor").assertTextContains("Yorkshire: Move to Norway")
        o.scope.cancel()
    }

    // VAL-ORD-009: Spain is offered only as its two coasts.
    @Test
    fun splitCoastTargets() = runAt {
        val o = open("f-coast")
        tap("unit:mid"); click("order-type:Move")
        val spain = tagsWith("target:").filter { it.startsWith("spa") }.toSet()
        assertEquals(setOf("spa/nc", "spa/sc"), spain)
        tap("province:spa")
        assertEquals(setOf("spa/nc", "spa/sc"), tagsWith("target:"))
        click("target:spa/nc")
        row("mid").assertTextContains("Spain (north coast)", substring = true)
        assertEquals(listOf("mid", "Move", "spa/nc"), o.game.orders.value.orders["mid"])
        o.scope.cancel()
    }

    // VAL-ORD-019, VAL-ORD-020, VAL-ORD-032 (marks follow the list).
    @Test
    fun replaceDeleteAndMapMarks() = runAt {
        val o = open()
        tap("unit:lon"); click("order-type:Move"); click("target:nth")
        tap("unit:lon"); click("order-type:Hold")
        assertEquals(1, rows().size)
        tap("unit:lon"); click("order-type:Move"); click("target:eng")
        assertEquals(setOf("lon"), rows())
        row("lon").assertTextContains("English Channel", substring = true)
        assertEquals(listOf(listOf("lon", "Move", "eng")), o.game.orders.value.orders.values.toList())
        // VAL-ORD-032 orders: lon Move nth, edi Support lon → nth, lvp Hold.
        tap("unit:lon"); click("order-type:Move"); click("target:nth")
        tap("unit:edi"); click("order-type:Support"); click("target:lon"); click("target:nth")
        tap("unit:lvp"); click("order-type:Hold")
        assertEquals(
            listOf(listOf("lon", "Move", "nth"), listOf("edi", "Support", "lon", "nth"), listOf("lvp", "Hold")),
            mapConfig()[MapOrdersKey],
        )
        openSheet()
        click("order-delete:lon")
        assertEquals(setOf("edi", "lvp"), rows())
        assertTrue(mapConfig()[MapOrdersKey].none { it.first() == "lon" })
        o.scope.cancel()
    }

    // VAL-ORD-021: foreign units and non-targets add nothing; a non-target keeps the Move pick and
    // an own unit starts its own order.
    @Test
    fun foreignUnitsAndNonTargetsDoNothing() = runAt {
        val o = open()
        for (u in listOf("par", "ber", "mos")) {
            tap("unit:$u")
            assertTrue(tagsWith("order-type:").isEmpty() && tagsWith("target:").isEmpty(), u)
            assertTrue(onAllNodesWithTag("order-arc", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(), u)
            onNodeWithTag("ready-badge", useUnmergedTree = true).assertTextEquals("0/3")
        }
        tap("unit:lon"); click("order-type:Move")
        for (p in listOf("bel", "cly")) {
            tap("province:$p")
            assertEquals("Move", o.game.orders.value.draft?.chip, p)
            assertEquals("lon", o.game.orders.value.draft?.source, p)
            onNodeWithTag("ready-badge", useUnmergedTree = true).assertTextEquals("0/3")
        }
        tap("province:edi")
        assertEquals("edi", o.game.orders.value.draft?.source)
        assertEquals(Scenarios.tree("f-start").tree["edi"]!!.children.keys, tagsWith("order-type:"))
        assertTrue(o.game.orders.value.orders.isEmpty())
        // lon lies under edi's greyed Convoy button: the touch goes through to the unit.
        tap("unit:lon"); click("order-type:Move"); click("target:nth")
        assertEquals(setOf("lon"), rows())
        o.scope.cancel()
    }

    // VAL-ORD-026: progress within 100 ms, a second Ready does nothing, indicator gone after Advance.
    @Test
    fun readyShowsProgressAndBlocksASecondReady() = runAt {
        // Advance waits on a gate the test opens itself, so a slow or loaded machine cannot end it
        // (and clear the busy flag) before the second-Ready checks below.
        val gate = CompletableDeferred<Unit>()
        val o = open(engine = ScenarioFakeEngine(advanceGate = gate))
        onNodeWithTag(MAP_TAG).performTouchInput {
            val c = center
            val span = width * 0.2f
            pinch(c - Offset(span / 2, 0f), c - Offset(span, 0f),
                c + Offset(span / 2, 0f), c + Offset(span, 0f), 500)
        }
        waitForIdle()
        val beforePan = mapConfig()[MapViewStateKey]
        // Test time: with the clock stopped, the click plus 100 ms of frames must show the indicator.
        // No order is entered, so Ready asks first; the 100 ms count from End turn anyway.
        onNodeWithTag("btn:ready").performClick()
        waitUntilExactlyOneExists(hasTestTag(READY_CONFIRM_TAG), 5_000)
        assertEquals(0, o.engine.submitCalls)
        mainClock.autoAdvance = false
        val t0 = System.nanoTime()
        onNodeWithTag(READY_CONFIRM_BUTTON_TAG).performClick()
        mainClock.advanceTimeBy(100)
        onNodeWithTag(READY_PROGRESS_TAG).assertExists()
        val wallMs = (System.nanoTime() - t0) / 1e6
        assertTrue(o.game.orders.value.busy)
        // Submit is done and Advance is waiting on the gate.
        val deadline = System.nanoTime() + 10_000_000_000L
        while (o.engine.advanceCalls == 0 && System.nanoTime() < deadline) Thread.sleep(5)
        assertEquals(1, o.engine.advanceCalls)
        onNodeWithTag("btn:ready").assertIsNotEnabled()
        onNodeWithTag("btn:ready").performClick()
        o.game.ready()
        mainClock.advanceTimeBy(100)
        assertTrue(o.game.orders.value.busy)
        assertEquals(1, o.engine.submitCalls)
        assertEquals(1, o.engine.advanceCalls)
        // A deliberately unfinished Advance proves the map does not merely move after it ends.
        onNodeWithTag(MAP_TAG).performTouchInput { swipe(center, center + Offset(0f, 100f), 400) }
        mainClock.advanceTimeBy(100)
        assertTrue(kotlin.math.abs(mapConfig()[MapViewStateKey].offsetY - beforePan.offsetY) > 30f)
        assertTrue(o.game.orders.value.busy)
        gate.complete(Unit)
        mainClock.autoAdvance = true
        waitUntilDoesNotExist(hasTestTag(READY_PROGRESS_TAG), 10_000)
        assertEquals(1, o.engine.submitCalls)
        assertEquals(1, o.engine.advanceCalls)
        onNodeWithTag("phase-label").assertTextEquals("Fall 1901 Movement")
        println("VAL-ORD-026 indicator shown within 100 ms of test time (%.1f ms wall time incl. input injection); Submit calls %d, Advance calls %d".format(wallMs, o.engine.submitCalls, o.engine.advanceCalls))
        o.scope.cancel()
    }

    /**
     * VAL-ORD-028: Submit rejects the lvp order; its row shows the error, lon and edi show none.
     * The implementation does NOT call Advance when any order is rejected.
     */
    @Test
    fun submitErrorsAreShownOnTheirRows() = runAt {
        val reject = "illegal_order: lvp Hold rejected by the test engine"
        val o = open(engine = ScenarioFakeEngine(rejects = mapOf("lvp" to reject)))
        tap("unit:lon"); click("order-type:Move"); click("target:nth")
        tap("unit:edi"); click("order-type:Hold")
        tap("unit:lvp"); click("order-type:Hold")
        click("btn:ready")
        waitUntil(timeoutMillis = 5_000) { tagsWith("order-error:").isNotEmpty() }
        row("lvp").assertTextContains(reject, substring = true)
        assertTrue(tagsWith("order-error:") == setOf("lvp"), "errors on ${tagsWith("order-error:")}")
        assertEquals(1, o.engine.submitCalls)
        assertEquals(0, o.engine.advanceCalls)
        onNodeWithTag("phase-label").assertTextEquals("Spring 1901 Movement")
        o.scope.cancel()
    }

    // VAL-ORD-025 (UI part) and VAL-ORD-029 (JVM part): empty Ready submits no order; labels follow State.
    @Test
    fun phaseLabelFollowsStateAndEmptyReadySubmitsNothing() = runAt {
        val o = open()
        onNodeWithTag("phase-label").assertTextEquals("Spring 1901 Movement")
        click("btn:ready")
        click(READY_CONFIRM_BUTTON_TAG)
        waitUntilExactlyOneExists(hasTestTag("phase-label") and hasText("Fall 1901 Movement"), 5_000)
        assertEquals(listOf(emptyList<List<String>>()), o.engine.submitted)
        o.game.load(Scenarios.save("f-retreat"))
        waitUntilExactlyOneExists(hasTestTag("phase-label") and hasText("Fall 1901 Retreat"), 5_000)
        o.game.load(Scenarios.save("f-build"))
        waitUntilExactlyOneExists(hasTestTag("phase-label") and hasText("Fall 1901 Adjustment"), 5_000)
        o.scope.cancel()
    }

    @Test
    fun newGameScreenPicksPowerAndLevel() = runAt {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repo = GameRepository(ScenarioFakeEngine())
        val home = HomeStateHolder(repo, scope)
        val game = GameStateHolder(repo, scope)
        setContent { GreatPowersApp(home, AppNavigator(), game = game) }
        click("btn:new-game")
        waitUntilAtLeastOneExists(hasTestTag("variant:classical"), 10_000)
        click("variant:classical")
        assertEquals(setOf("Austria", "England", "France", "Germany", "Italy", "Russia", "Turkey"), tagsWith("power:"))
        // Levels are step 3: they appear once a power is picked.
        assertEquals(emptySet(), tagsWith("level:"))
        click("power:England")
        assertEquals(setOf("easy", "normal", "hard"), tagsWith("level:"))
        click("level:normal")
        click("btn:start")
        waitUntilExactlyOneExists(hasTestTag("phase-label") and hasText("Spring 1901 Movement"), 10_000)
        onNodeWithTag("power-label").assertTextEquals("England")
        waitUntilAtLeastOneExists(hasTestTag("btn:ready"), 5_000)
        scope.cancel()
    }

    // VAL-ORD-019 end to end: the replaced order is what Ready submits.
    @Test
    fun replacedOrderIsTheOneSubmitted() = runAt {
        val o = open()
        tap("unit:lon"); click("order-type:Move"); click("target:nth")
        tap("unit:lon"); click("order-type:Hold")
        tap("unit:lon"); click("order-type:Move"); click("target:eng")
        click("btn:ready")
        click(READY_CONFIRM_BUTTON_TAG)
        waitUntilExactlyOneExists(hasTestTag("phase-label") and hasText("Fall 1901 Movement"), 5_000)
        assertEquals(listOf(listOf("lon", "Move", "eng")), o.engine.submitted.last().filter { it.first() == "lon" })
        o.scope.cancel()
    }

    /**
     * A double tap on a list item must not also pick the item that takes its place in the next
     * step: lvp Support, then two more taps on the same spot 120 ms and 250 ms after the first
     * (shipped guard, 300 ms). A tap on another item right after is never dropped.
     */
    @Test
    fun doubleTapDoesNotPickTheNextStepsItem() = runAt {
        var now = 0L
        val o = open(guardMs = GameStateHolder.PICK_GUARD_MS, clock = { now })
        tap("unit:lvp")
        now = 1_000; click("order-type:Support")
        now = 2_000
        val at = onNodeWithTag("target:edi").fetchSemanticsNode().boundsInRoot.center
        onRoot().performTouchInput { click(at) }
        waitForIdle()
        assertEquals(listOf("edi"), o.game.orders.value.draft?.picks)
        now = 2_120
        onRoot().performTouchInput { click(at) }
        waitForIdle()
        now = 2_250
        onRoot().performTouchInput { click(at) }
        waitForIdle()
        assertTrue(o.game.orders.value.orders.isEmpty(), "same-spot taps entered ${o.game.orders.value.orders}")
        assertEquals(listOf("edi"), o.game.orders.value.draft?.picks)
        // The hold target sits on the same dot, so only a tap without a position (an accessibility
        // click) picks it this soon.
        now = 2_280
        onNodeWithTag("target:edi").performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        assertEquals(listOf("lvp", "Support", "edi", "edi"), o.game.orders.value.orders["lvp"])
        o.scope.cancel()
    }

    /**
     * A drag on the panel that ends without a click leaves no position behind: an accessibility
     * click (no pointer) on another item 80 ms after the pick is not taken for a double tap.
     */
    private fun dragThenAccessibilityClick(dragPx: Float) = runAt {
        var now = 0L
        val o = open(guardMs = GameStateHolder.PICK_GUARD_MS, clock = { now })
        tap("unit:lvp")
        now = 1_000; click("order-type:Support")
        now = 2_000
        val at = onNodeWithTag("target:edi").fetchSemanticsNode().boundsInRoot.center
        onRoot().performTouchInput { click(at) }
        waitForIdle()
        assertEquals(listOf("edi"), o.game.orders.value.draft?.picks)
        now = 2_040
        onRoot().performTouchInput {
            down(at)
            moveBy(Offset(dragPx, 0f))
            up()
        }
        waitForIdle()
        assertTrue(o.game.orders.value.orders.isEmpty(), "the drag entered ${o.game.orders.value.orders}")
        now = 2_080
        onNodeWithTag("target:cly").performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        assertEquals(listOf("lvp", "Support", "edi", "cly"), o.game.orders.value.orders["lvp"])
        o.scope.cancel()
    }

    @Test fun dragOf60PxThenAccessibilityClick() = dragThenAccessibilityClick(60f)
    @Test fun dragOf300PxThenAccessibilityClick() = dragThenAccessibilityClick(300f)

    // Shipped guard: unit, chip and target 300–350 ms apart enter the order.
    @Test
    fun quickDeliberateTapsAreKept() = runAt {
        var now = 0L
        val o = open(guardMs = GameStateHolder.PICK_GUARD_MS, clock = { now })
        tap("unit:lon")
        now = 320; click("order-type:Move")
        now = 650; click("target:nth")
        assertEquals(listOf("lon", "Move", "nth"), o.game.orders.value.orders["lon"])
        o.scope.cancel()
    }

    // Shipped guard: two deletes 300 ms apart (the second row slides into the first one's place) remove both.
    @Test
    fun twoDeletesThreeHundredMsApartRemoveBoth() = runAt {
        var now = 0L
        val o = open(guardMs = GameStateHolder.PICK_GUARD_MS, clock = { now })
        tap("unit:lon"); now += 400; click("order-type:Hold")
        tap("unit:edi"); now += 400; click("order-type:Hold")
        openSheet()
        now += 1_000; click("order-delete:lon")
        now += 300; click("order-delete:edi")
        assertTrue(o.game.orders.value.orders.isEmpty(), "left ${o.game.orders.value.orders}")
        o.scope.cancel()
    }

    // Shipped guard: three Holds by map tap + chip at 300–499 ms spacing are all entered.
    @Test
    fun threeHoldsAtShortSpacingAreAllEntered() = runAt {
        var now = 0L
        val o = open(guardMs = GameStateHolder.PICK_GUARD_MS, clock = { now })
        for ((i, src) in listOf("lon", "edi", "lvp").withIndex()) {
            now += 300 + 99L * i; tap("unit:$src")
            now += 300 + 99L * i; click("order-type:Hold")
        }
        assertEquals(setOf("lon", "edi", "lvp"), o.game.orders.value.orders.keys)
        o.scope.cancel()
    }
}
