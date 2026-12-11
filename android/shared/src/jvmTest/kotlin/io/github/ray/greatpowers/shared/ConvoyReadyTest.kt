package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.orders.MOVE_VIA_CONVOY
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.fitWholeMap
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.testing.tapMapNode
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.READY_CONFIRM_BUTTON_TAG
import io.github.ray.greatpowers.shared.ui.READY_CONFIRM_TAG
import io.github.ray.greatpowers.shared.ui.READY_CONFIRM_TEXT_TAG
import io.github.ray.greatpowers.shared.ui.READY_CONVOY_TAG
import io.github.ray.greatpowers.shared.ui.READY_SHOW_TAG
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The convoy warning of the Ready card (VAL-CONVOY-004/006/007/008): in F-CONVOY (England's
 * A yor, F nth, F lon) an army move by sea that no own Convoy order carries makes Ready ask
 * first. The warning never blocks: End turn anyway sends the orders as entered.
 */
@OptIn(ExperimentalTestApi::class)
class ConvoyReadyTest {
    private class Opened(val game: GameStateHolder, val engine: ScenarioFakeEngine, val scope: CoroutineScope)

    /** F-CONVOY in the Game screen; with [graph] the classical graph has loaded before it returns. */
    private fun ComposeUiTest.open(graph: Boolean = true): Opened {
        val engine = ScenarioFakeEngine(graph = graph)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = GameStateHolder(GameRepository(engine), scope, settings = MemoryAppSettings(false)).apply { pickGuardMs = 0 }
        game.load(Scenarios.save("f-convoy"))
        setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        fitWholeMap()
        waitUntil(timeoutMillis = 10_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null && engine.graphCalls == 1 }
        if (graph) waitUntil(timeoutMillis = 5_000) { game.graph.value != null }
        waitForIdle()
        return Opened(game, engine, scope)
    }

    private fun ComposeUiTest.click(tag: String) {
        val node = onNodeWithTag(tag)
        runCatching { node.performScrollTo() }
        node.performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.has(tag: String) = onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.text(tag: String): String =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()

    /** The test tags that start with [prefix], without it. */
    private fun ComposeUiTest.tags(prefix: String): Set<String> =
        onAllNodes(SemanticsMatcher("tag starts with $prefix") { n -> n.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true }, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.TestTag].removePrefix(prefix) }
            .toSet()

    private fun ComposeUiTest.move(src: String, dst: String) {
        tapMapNode("unit:$src")
        click("order-type:Move")
        click("target:$dst")
    }

    private fun ComposeUiTest.hold(src: String) {
        tapMapNode("unit:$src")
        click("order-type:Hold")
    }

    private val warning = "Yorkshire → Norway needs a convoy, but none of your fleets carries it."

    /** Ready with complete orders and no warning: no card, one Submit with [orders]. */
    private fun ComposeUiTest.readySubmitsAtOnce(o: Opened, orders: List<List<String>>) {
        click("btn:ready")
        assertTrue(!has(READY_CONFIRM_TAG), "a card without a warning")
        waitUntil(timeoutMillis = 10_000) { o.engine.submitCalls == 1 }
        waitForIdle()
        assertTrue(!has(READY_CONFIRM_TAG))
        assertEquals(listOf(orders), o.engine.submitted)
    }

    @Test
    fun warningAndEndTurnAnywaySubmitsOnce() = runAt {
        val o = open()
        move("yor", "nwy"); hold("nth"); hold("lon")
        click("btn:ready")
        assertTrue(has(READY_CONFIRM_TAG), "no card for the convoy-only move")
        assertTrue(!has(READY_CONFIRM_TEXT_TAG), "a missing-orders line with every unit ordered")
        assertEquals(setOf("yor"), tags("$READY_CONVOY_TAG:"))
        assertEquals(warning, text("$READY_CONVOY_TAG:yor"))
        assertEquals(0, o.engine.submitCalls)
        assertEquals(0, o.engine.advanceCalls)
        click(READY_CONFIRM_BUTTON_TAG)
        waitUntil(timeoutMillis = 10_000) { o.engine.submitCalls == 1 }
        waitForIdle()
        assertTrue(!has(READY_CONFIRM_TAG))
        assertEquals(1, o.engine.submitCalls)
        assertEquals(listOf(listOf(listOf("yor", "Move", "nwy"), listOf("nth", "Hold"), listOf("lon", "Hold"))), o.engine.submitted)
        o.scope.cancel()
    }

    /** Show closes the card and sends nothing; the sheet does not claim missing orders. */
    @Test
    fun warningAndShowSubmitsNothing() = runAt {
        val o = open()
        move("yor", "nwy"); hold("nth"); hold("lon")
        click("btn:ready")
        assertTrue(has(READY_CONFIRM_TAG))
        click(READY_SHOW_TAG)
        // Show opens the orders sheet in its usual order (no orders are missing): wait for its rows.
        waitUntilAtLeastOneExists(hasTestTag("sheet:orders"), 5_000)
        waitUntil(timeoutMillis = 5_000) { tags("order-row:") == setOf("yor", "nth", "lon") }
        assertTrue(o.game.sheetOpen.value)
        assertTrue(!has(READY_CONFIRM_TAG))
        assertNull(o.game.readyConfirm.value)
        assertEquals(emptySet(), tags("order-missing:"))
        assertTrue(!o.game.missingFirst.value)
        assertEquals(0, o.engine.submitCalls)
        assertEquals(0, o.engine.advanceCalls)
        assertEquals(listOf("yor", "Move", "nwy"), o.game.orders.value.orders["yor"])
        o.scope.cancel()
    }

    @Test
    fun warningInRussian() = runAt(locale = "ru") {
        val o = open()
        move("yor", "nwy"); hold("nth"); hold("lon")
        click("btn:ready")
        val text = text("$READY_CONVOY_TAG:yor")
        assertTrue(text.endsWith("нужен конвой, но ни один ваш флот его не везёт.") && "→" in text, text)
        o.scope.cancel()
    }

    @Test
    fun ownConvoyOrderMeansNoCard() = runAt {
        val o = open()
        move("yor", "nwy")
        tapMapNode("unit:nth"); click("order-type:Convoy"); click("target:yor"); click("target:nwy")
        hold("lon")
        readySubmitsAtOnce(o, listOf(listOf("yor", "Move", "nwy"), listOf("nth", "Convoy", "yor", "nwy"), listOf("lon", "Hold")))
        o.scope.cancel()
    }

    @Test
    fun missingOrdersAndWarningShareOneCard() = runAt {
        val o = open()
        move("yor", "nwy")
        click("btn:ready")
        assertEquals(1, onAllNodes(hasTestTag(READY_CONFIRM_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals("2 units have no orders — they will hold", text(READY_CONFIRM_TEXT_TAG))
        assertEquals(warning, text("$READY_CONVOY_TAG:yor"))
        assertEquals(0, o.engine.submitCalls)
        // Show with orders missing still lists them first.
        click(READY_SHOW_TAG)
        waitUntilAtLeastOneExists(hasTestTag("sheet:orders"), 5_000)
        assertEquals(setOf("nth", "lon"), tags("order-missing:"))
        assertEquals(0, o.engine.submitCalls)
        o.scope.cancel()
    }

    @Test
    fun moveViaConvoyWithoutAConvoyWarns() = runAt {
        val o = open()
        tapMapNode("unit:yor"); click("order-type:Move"); click("toggle:via-convoy"); click("target:nwy")
        assertEquals(listOf("yor", MOVE_VIA_CONVOY, "nwy"), o.game.orders.value.orders["yor"])
        hold("nth"); hold("lon")
        click("btn:ready")
        assertTrue(has(READY_CONFIRM_TAG))
        assertEquals(warning, text("$READY_CONVOY_TAG:yor"))
        assertEquals(0, o.engine.submitCalls)
        o.scope.cancel()
    }

    @Test
    fun directMoveGivesNoCard() = runAt {
        val o = open()
        move("yor", "wal"); hold("nth"); hold("lon")
        readySubmitsAtOnce(o, listOf(listOf("yor", "Move", "wal"), listOf("nth", "Hold"), listOf("lon", "Hold")))
        o.scope.cancel()
    }

    @Test
    fun withoutTheGraphAPlainMoveGivesNoWarning() = runAt {
        val o = open(graph = false)
        assertNull(o.game.graph.value)
        move("yor", "nwy"); hold("nth"); hold("lon")
        readySubmitsAtOnce(o, listOf(listOf("yor", "Move", "nwy"), listOf("nth", "Hold"), listOf("lon", "Hold")))
        o.scope.cancel()
    }
}
