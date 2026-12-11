package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.orders.OrderSession
import io.github.ray.greatpowers.shared.orders.ReadyShortfall
import io.github.ray.greatpowers.shared.orders.ShortfallKind
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.fitWholeMap
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.testing.tapMapNode
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.READY_CONFIRM_BUTTON_TAG
import io.github.ray.greatpowers.shared.ui.READY_CONFIRM_TAG
import io.github.ray.greatpowers.shared.ui.READY_CONFIRM_TEXT_TAG
import io.github.ray.greatpowers.shared.ui.READY_SHOW_TAG
import io.github.ray.greatpowers.shared.ui.newGameConfig
import io.github.ray.greatpowers.shared.ui.shortfallText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Ready confirmation card (architecture §13; VAL-UI-036…042, VAL-ORD-016/018/020/025…027):
 * Ready with orders missing asks first, per phase type, and Show, End turn anyway, back and an
 * outside tap do what the card says. Driven like a player against [ScenarioFakeEngine].
 */
@OptIn(ExperimentalTestApi::class)
class ReadyConfirmTest {
    private class Opened(val game: GameStateHolder, val engine: ScenarioFakeEngine, val scope: CoroutineScope) {
        val phase: String get() = (game.state.value as GameUiState.Ready).game.phase.let { "${it.season} ${it.year} ${it.type}" }
    }

    /** F-START (new game, England, seed 1) without [scenario], else the save of [scenario]. */
    private fun ComposeUiTest.open(scenario: String? = null): Opened {
        val engine = ScenarioFakeEngine()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = GameStateHolder(GameRepository(engine), scope, settings = MemoryAppSettings(false)).apply { pickGuardMs = 0 }
        if (scenario == null) game.newGame(newGameConfig("England", "normal", seed = 1)) else game.load(Scenarios.save(scenario))
        setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        fitWholeMap()
        waitUntil(timeoutMillis = 10_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null }
        waitForIdle()
        return Opened(game, engine, scope)
    }

    private fun ComposeUiTest.click(tag: String) {
        onNodeWithTag(tag).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.has(tag: String) = onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.tags(prefix: String): Set<String> =
        onAllNodes(SemanticsMatcher("tag starts with $prefix") { n -> n.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true }, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.TestTag].removePrefix(prefix) }
            .toSet()

    private fun ComposeUiTest.cardText(): String =
        onNodeWithTag(READY_CONFIRM_TEXT_TAG, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()

    private fun ComposeUiTest.top(tag: String): Float = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y

    private fun ComposeUiTest.bounds(tag: String): Rect = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    /** Ready opens the card with [text]; nothing is submitted and the phase stays. */
    private fun ComposeUiTest.readyAsks(o: Opened, text: String) {
        val phase = o.phase
        click("btn:ready")
        assertTrue(has(READY_CONFIRM_TAG), "no confirmation card")
        assertEquals(text, cardText())
        assertTrue(has(READY_SHOW_TAG) && has(READY_CONFIRM_BUTTON_TAG))
        assertEquals(0, o.engine.submitCalls)
        assertEquals(0, o.engine.advanceCalls)
        assertEquals(phase, o.phase)
    }

    /**
     * End turn anyway: one Submit and one Advance, the card gone, the next phase [next] (null:
     * the fake engine has no scripted Advance for these orders, the real-core tests check it).
     */
    private fun ComposeUiTest.endTurnAnyway(o: Opened, next: String?) {
        click(READY_CONFIRM_BUTTON_TAG)
        waitUntil(timeoutMillis = 10_000) { !o.game.orders.value.busy && o.engine.advanceCalls == 1 }
        waitForIdle()
        assertTrue(!has(READY_CONFIRM_TAG))
        assertEquals(1, o.engine.submitCalls)
        assertEquals(1, o.engine.advanceCalls)
        if (next != null) assertEquals(next, o.phase)
    }

    @Test
    fun movementAsksAndEndTurnAnywaySubmitsOnce() = runAt {
        val o = open()
        tapMapNode("unit:lon"); click("order-type:Move"); click("target:nth")
        readyAsks(o, "2 units have no orders — they will hold")
        endTurnAnyway(o, "Fall 1901 Movement")
        assertEquals(listOf(listOf(listOf("lon", "Move", "nth"))), o.engine.submitted)
        o.scope.cancel()
    }

    @Test
    fun movementWithNoOrdersCountsEveryUnit() = runAt {
        val o = open()
        readyAsks(o, "3 units have no orders — they will hold")
        endTurnAnyway(o, "Fall 1901 Movement")
        assertEquals(listOf(emptyList<List<String>>()), o.engine.submitted)
        o.scope.cancel()
    }

    @Test
    fun retreatAsksAndTheCoreDisbands() = runAt {
        val o = open("f-retreat")
        readyAsks(o, "1 unit has no retreat — it will be disbanded")
        endTurnAnyway(o, null)
        assertEquals(listOf(emptyList<List<String>>()), o.engine.submitted)
        o.scope.cancel()
    }

    @Test
    fun disbandsMissingAsk() = runAt {
        val o = open("f-disband")
        readyAsks(o, "2 disbands missing — the game will choose")
        o.game.back()
        waitForIdle()
        tapMapNode("unit:gal"); click("order-type:Disband")
        readyAsks(o, "1 disband missing — the game will choose")
        o.game.back()
        waitForIdle()
        // The card counts again from the orders: with the disband deleted both are missing.
        o.game.deleteOrder("gal")
        waitForIdle()
        readyAsks(o, "2 disbands missing — the game will choose")
        endTurnAnyway(o, "Spring 1902 Movement")
        assertEquals(listOf(emptyList<List<String>>()), o.engine.submitted)
        o.scope.cancel()
    }

    @Test
    fun unusedBuildsAsk() = runAt {
        val o = open("f-build")
        readyAsks(o, "2 builds unused — they will be lost")
        o.game.back()
        waitForIdle()
        tapMapNode("province:mos"); click("order-type:Build"); click("choice:Army")
        readyAsks(o, "1 build unused — it will be lost")
        endTurnAnyway(o, "Spring 1902 Movement")
        assertEquals(listOf(listOf(listOf("mos", "Build", "Army"))), o.engine.submitted)
        o.scope.cancel()
    }

    /** Complete orders: Ready starts the turn at once and no card ever shows. */
    @Test
    fun completeOrdersAdvanceWithoutTheCard() = runAt {
        val o = open()
        tapMapNode("unit:lon"); click("order-type:Move"); click("target:nth")
        tapMapNode("unit:edi"); click("order-type:Hold")
        tapMapNode("unit:lvp"); click("order-type:Hold")
        assertNull(OrderSession.shortfall(o.game.orders.value))
        click("btn:ready")
        assertTrue(!has(READY_CONFIRM_TAG), "a card with complete orders")
        waitUntil(timeoutMillis = 10_000) { !o.game.orders.value.busy && o.engine.advanceCalls == 1 }
        waitForIdle()
        assertEquals(1, o.engine.submitCalls)
        assertEquals("Fall 1901 Movement", o.phase)
        assertTrue(!has(READY_CONFIRM_TAG))
        o.scope.cancel()
    }

    @Test
    fun completeRetreatAndFullBuildsAdvanceWithoutTheCard() = runAt {
        val o = open("f-retreat")
        tapMapNode("unit-dislodged:hol"); click("order-type:Disband")
        click("btn:ready")
        assertTrue(!has(READY_CONFIRM_TAG))
        waitUntil(timeoutMillis = 10_000) { !o.game.orders.value.busy && o.engine.advanceCalls == 1 }
        o.scope.cancel()
    }

    /** The card shows within 100 ms of test time after the Ready tap. */
    @Test
    fun cardShowsWithin100Ms() = runAt {
        val o = open()
        mainClock.autoAdvance = false
        onNodeWithTag("btn:ready").performClick()
        mainClock.advanceTimeBy(100)
        onNodeWithTag(READY_CONFIRM_TAG).assertExists()
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals(0, o.engine.submitCalls)
        o.scope.cancel()
    }

    @Test
    fun backCancelsAndChangesNothing() = runAt {
        val o = open()
        tapMapNode("unit:lon"); click("order-type:Move"); click("target:nth")
        readyAsks(o, "2 units have no orders — they will hold")
        assertTrue(runOnIdle { o.game.back() })
        waitUntilDoesNotExist(hasTestTag(READY_CONFIRM_TAG), 5_000)
        waitForIdle()
        assertEquals("Spring 1901 Movement", o.phase)
        assertEquals(setOf("lon"), o.game.orders.value.orders.keys)
        assertNull(o.game.orders.value.selected)
        assertEquals(0, o.engine.submitCalls)
        assertTrue(!has("sheet:orders"))
        o.scope.cancel()
    }

    /** A tap outside the card on an own unit only closes the card: no selection, no arc. */
    @Test
    fun outsideTapCancelsWithoutSelecting() = runAt {
        val o = open()
        readyAsks(o, "3 units have no orders — they will hold")
        val card = bounds(READY_CONFIRM_TAG)
        val unit = listOf("lon", "edi", "lvp").map { bounds("unit:$it").center }.firstOrNull { !card.contains(it) }
        // With the whole map fitted the English units may sit under the centred card: tap a corner then.
        val point = unit ?: Offset(card.left / 2f, card.center.y)
        onRoot().performTouchInput { click(point) }
        waitUntilDoesNotExist(hasTestTag(READY_CONFIRM_TAG), 5_000)
        waitForIdle()
        assertNull(o.game.orders.value.selected)
        assertNull(o.game.orders.value.draft)
        assertEquals(emptySet(), tags("order-type:"))
        assertEquals("Spring 1901 Movement", o.phase)
        assertEquals(0, o.engine.submitCalls)
        // Ready asks again: the cancel changed nothing.
        readyAsks(o, "3 units have no orders — they will hold")
        o.scope.cancel()
    }

    /** Show: the card closes, the orders sheet opens with the units without an order on top. */
    @Test
    fun showOpensTheSheetWithTheMissingOrdersFirst() = runAt {
        val o = open()
        tapMapNode("unit:lon"); click("order-type:Move"); click("target:nth")
        readyAsks(o, "2 units have no orders — they will hold")
        click(READY_SHOW_TAG)
        waitUntilAtLeastOneExists(hasTestTag("sheet:orders"), 5_000)
        waitForIdle()
        assertTrue(!has(READY_CONFIRM_TAG))
        assertEquals(setOf("edi", "lvp"), tags("order-missing:"))
        // Unclipped positions: the entered row may sit below the visible part of the sheet.
        val firstRow = top("order-row:lon")
        for (src in listOf("edi", "lvp")) assertTrue(top("order-missing:$src") < firstRow, "order-missing:$src not above the rows")
        // The missing rows are the first thing the sheet shows under its title.
        assertTrue(bounds("order-missing:edi").height > 0f, "the first missing row is not visible")
        assertEquals(0, o.engine.submitCalls)
        assertEquals("Spring 1901 Movement", o.phase)
        // Closed and opened again from its handle, the sheet has its usual order.
        click("orders-handle")
        click("orders-handle")
        waitForIdle()
        assertTrue(top("order-missing:edi") > top("order-row:lon"))
        o.scope.cancel()
    }

    @Test
    fun showInAnAdjustmentListsTheUnusedBuilds() = runAt {
        val o = open("f-build")
        readyAsks(o, "2 builds unused — they will be lost")
        click(READY_SHOW_TAG)
        waitUntilAtLeastOneExists(hasTestTag("sheet:orders"), 5_000)
        assertEquals(setOf("builds"), tags("order-missing:"))
        assertEquals(0, o.engine.submitCalls)
        o.scope.cancel()
    }

    /** Show in a Retreat and a disband phase: the missing retreat or disbands are the first row of the sheet. */
    @Test
    fun showInRetreatAndDisbandPutsTheMissingRowFirst() = runAt {
        for ((scenario, row) in listOf("f-retreat" to "order-missing:hol", "f-disband" to "order-missing:disbands")) {
            val o = open(scenario)
            click("btn:ready")
            click(READY_SHOW_TAG)
            waitUntilAtLeastOneExists(hasTestTag("sheet:orders"), 5_000)
            waitForIdle()
            val scroll = top("orders-scroll")
            val first = onAllNodes(SemanticsMatcher("sheet part") { n ->
                val tag = n.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
                tag.startsWith("order-") || tag == "phase-hint" || tag == "orders-empty"
            }, useUnmergedTree = true).fetchSemanticsNodes().filter { it.positionInRoot.y >= scroll - 1f }.minBy { it.positionInRoot.y }
            assertEquals(row, first.config[SemanticsProperties.TestTag], scenario)
            assertEquals(0, o.engine.submitCalls)
            o.scope.cancel()
        }
    }

    /** The card is announced (pane title, live text) and read text → Show → End turn anyway. */
    @Test
    fun cardSemanticsAndTraversalOrder() = runAt {
        val o = open()
        readyAsks(o, "3 units have no orders — they will hold")
        val card = onNodeWithTag(READY_CONFIRM_TAG, useUnmergedTree = true).fetchSemanticsNode()
        assertEquals("End the turn?", card.config[SemanticsProperties.PaneTitle])
        val text = onNodeWithTag(READY_CONFIRM_TEXT_TAG, useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(androidx.compose.ui.semantics.LiveRegionMode.Polite, text.config[SemanticsProperties.LiveRegion])
        val order = mutableListOf<String>()
        fun walk(n: androidx.compose.ui.semantics.SemanticsNode) {
            n.config.getOrNull(SemanticsProperties.TestTag)?.let { order += it }
            n.children.forEach(::walk)
        }
        walk(onNodeWithTag(READY_CONFIRM_TAG).fetchSemanticsNode())
        assertEquals(listOf(READY_CONFIRM_TAG, READY_CONFIRM_TEXT_TAG, READY_SHOW_TAG, READY_CONFIRM_BUTTON_TAG), order)
        assertEquals("Show", onNodeWithTag(READY_SHOW_TAG).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString())
        assertEquals("End turn anyway", onNodeWithTag(READY_CONFIRM_BUTTON_TAG).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString())
        // Centred on the screen and inside it.
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        val b = bounds(READY_CONFIRM_TAG)
        assertTrue(kotlin.math.abs(b.center.x - root.center.x) <= root.width * 0.05f && kotlin.math.abs(b.center.y - root.center.y) <= root.height * 0.05f, "card $b not centred in $root")
        o.scope.cancel()
    }

    /** Both buttons are at least 48 dp high, and the card fits the screen in Russian at the largest text. */
    @Test
    fun russianLargestTextFits() = runAt(TestScreen.SMALL, locale = "ru", fontScale = 2f) {
        val o = open()
        readyAsks(o, "3 отряда без приказа — останутся на месте")
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        for (tag in listOf(READY_SHOW_TAG, READY_CONFIRM_BUTTON_TAG)) {
            val b = bounds(tag)
            assertTrue(b.height >= 48f * density.density - 0.5f, "$tag is ${b.height / density.density} dp high")
            assertTrue(root.contains(b.topLeft) && b.right <= root.right + 0.5f && b.bottom <= root.bottom + 0.5f, "$tag $b outside $root")
        }
        val text = onNodeWithTag(READY_CONFIRM_TEXT_TAG, useUnmergedTree = true).fetchSemanticsNode()
        val layout = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        text.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
        assertTrue(!layout.single().hasVisualOverflow, "the card text is cut")
        o.scope.cancel()
    }

    private val counts = listOf(1, 2, 5, 11, 21, 22)

    private fun ComposeUiTest.plurals(kind: ShortfallKind): List<String> {
        var out = emptyList<String>()
        setContent { Column { counts.forEach { Text(shortfallText(ReadyShortfall(kind, it)), Modifier.testTag("p$it")) } } }
        waitForIdle()
        out = counts.map { onNodeWithTag("p$it").fetchSemanticsNode().config[SemanticsProperties.Text].joinToString() }
        return out
    }

    @Test
    fun englishPlurals() = runAt {
        assertEquals(
            listOf("1 unit has no order — it will hold") + counts.drop(1).map { "$it units have no orders — they will hold" },
            plurals(ShortfallKind.Holds),
        )
    }

    @Test
    fun englishPluralsOfEveryKind() = runAt {
        assertEquals(listOf("1 build unused — it will be lost") + counts.drop(1).map { "$it builds unused — they will be lost" }, plurals(ShortfallKind.Builds))
    }

    @Test
    fun englishRetreatPlurals() = runAt {
        assertEquals(listOf("1 unit has no retreat — it will be disbanded") + counts.drop(1).map { "$it units have no retreat — they will be disbanded" }, plurals(ShortfallKind.Retreats))
    }

    @Test
    fun englishDisbandPlurals() = runAt {
        assertEquals(listOf("1 disband missing — the game will choose") + counts.drop(1).map { "$it disbands missing — the game will choose" }, plurals(ShortfallKind.Disbands))
    }

    @Test
    fun russianHoldPlurals() = runAt(locale = "ru") {
        assertEquals(
            listOf(
                "1 отряд без приказа — останется на месте",
                "2 отряда без приказа — останутся на месте",
                "5 отрядов без приказа — останутся на месте",
                "11 отрядов без приказа — останутся на месте",
                "21 отряд без приказа — останется на месте",
                "22 отряда без приказа — останутся на месте",
            ),
            plurals(ShortfallKind.Holds),
        )
    }

    @Test
    fun russianRetreatPlurals() = runAt(locale = "ru") {
        assertEquals(
            listOf(
                "1 отряд без отступления — будет распущен",
                "2 отряда без отступления — будут распущены",
                "5 отрядов без отступления — будут распущены",
                "11 отрядов без отступления — будут распущены",
                "21 отряд без отступления — будет распущен",
                "22 отряда без отступления — будут распущены",
            ),
            plurals(ShortfallKind.Retreats),
        )
    }

    @Test
    fun russianDisbandPlurals() = runAt(locale = "ru") {
        assertEquals(
            listOf(
                "1 роспуск не выбран — его выберет игра",
                "2 роспуска не выбраны — их выберет игра",
                "5 роспусков не выбрано — их выберет игра",
                "11 роспусков не выбрано — их выберет игра",
                "21 роспуск не выбран — его выберет игра",
                "22 роспуска не выбраны — их выберет игра",
            ),
            plurals(ShortfallKind.Disbands),
        )
    }

    @Test
    fun russianBuildPlurals() = runAt(locale = "ru") {
        assertEquals(
            listOf(
                "1 постройка не использована — она пропадёт",
                "2 постройки не использованы — они пропадут",
                "5 построек не использовано — они пропадут",
                "11 построек не использовано — они пропадут",
                "21 постройка не использована — она пропадёт",
                "22 постройки не использованы — они пропадут",
            ),
            plurals(ShortfallKind.Builds),
        )
    }
}
