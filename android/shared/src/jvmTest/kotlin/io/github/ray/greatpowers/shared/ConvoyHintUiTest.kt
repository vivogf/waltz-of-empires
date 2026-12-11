package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.fitWholeMap
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.testing.tapMapNode
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.READY_CONFIRM_BUTTON_TAG
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The order rows of convoy-only army moves (VAL-CONVOY-001/002/004): in F-CONVOY (England's
 * A yor, F nth, F lon) godip offers Norway, Holland, Belgium and Denmark under yor's plain Move,
 * but only a convoy gets the army there. With the map's graph the row says "via convoy"; the
 * tokens sent to the core stay the plain Move. Without the graph nothing changes.
 */
@OptIn(ExperimentalTestApi::class)
class ConvoyHintUiTest {
    private class Opened(val game: GameStateHolder, val engine: ScenarioFakeEngine, val scope: CoroutineScope)

    /** F-CONVOY in the Game screen; with [graph] the classical graph has loaded before it returns. */
    private fun ComposeUiTest.open(graph: Boolean): Opened {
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

    /** Enters [src]'s plain Move to [dst] through the Move chip. */
    private fun ComposeUiTest.move(src: String, dst: String) {
        tapMapNode("unit:$src")
        click("order-type:Move")
        click("target:$dst")
    }

    /** The text of [src]'s row in the orders sheet (opened if closed). */
    private fun ComposeUiTest.rowText(src: String): String {
        if (onAllNodes(hasTestTag("sheet:orders")).fetchSemanticsNodes().isEmpty()) click("orders-handle")
        return onNodeWithTag("order-row:$src").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("\n")
    }

    @Test
    fun convoyOnlyMoveRowSaysViaConvoyAndSubmitsThePlainMove() = runAt {
        val o = open(graph = true)
        move("yor", "nwy")
        assertEquals("Yorkshire: Move to Norway via convoy", rowText("yor"))
        assertEquals(listOf("yor", "Move", "nwy"), o.game.orders.value.orders["yor"])
        // Two units hold: Ready asks, End turn anyway sends the orders as entered.
        click("btn:ready")
        click(READY_CONFIRM_BUTTON_TAG)
        waitUntil(timeoutMillis = 10_000) { o.engine.submitCalls == 1 }
        assertEquals(listOf(listOf(listOf("yor", "Move", "nwy"))), o.engine.submitted)
        o.scope.cancel()
    }

    @Test
    fun everyConvoyOnlyTargetGetsTheConvoyRow() = runAt {
        val o = open(graph = true)
        for ((dst, name) in listOf("hol" to "Holland", "bel" to "Belgium", "den" to "Denmark")) {
            move("yor", dst)
            assertEquals("Yorkshire: Move to $name via convoy", rowText("yor"))
        }
        o.scope.cancel()
    }

    @Test
    fun convoyOnlyRowInRussian() = runAt(locale = "ru") {
        val o = open(graph = true)
        move("yor", "nwy")
        val text = rowText("yor")
        assertTrue(text.endsWith("через конвой") && "ход →" in text, text)
        o.scope.cancel()
    }

    @Test
    fun directMovesAndFleetsKeepThePlainRow() = runAt {
        val o = open(graph = true)
        move("yor", "wal")
        assertEquals("Yorkshire: Move to Wales", rowText("yor"))
        move("yor", "edi")
        assertEquals("Yorkshire: Move to Edinburgh", rowText("yor"))
        move("nth", "nwy")
        assertEquals("North Sea: Move to Norway", rowText("nth"))
        o.scope.cancel()
    }

    /** The spoken description of [src]'s tile in the unit column. */
    private fun ComposeUiTest.tileDescription(src: String): String {
        val node = onNodeWithTag("unit-tile:$src")
        runCatching { node.performScrollTo() }
        return node.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString(" ")
    }

    /** A unit tile says its order as the row does, the unit's name once; a tile without an order says "<name>: no order". */
    @Test
    fun unitTileSaysTheOrderRowOnce() = runAt {
        val o = open(graph = true)
        move("yor", "nwy")
        assertEquals("Yorkshire: Move to Norway via convoy", tileDescription("yor"))
        move("nth", "nwy")
        assertEquals("North Sea: Move to Norway", tileDescription("nth"))
        assertEquals("London: no order", tileDescription("lon"))
        o.scope.cancel()
    }

    @Test
    fun unitTileSaysTheOrderRowOnceInRussian() = runAt(locale = "ru") {
        val o = open(graph = true)
        move("yor", "nwy")
        val row = rowText("yor")
        click("btn:close-orders")
        assertEquals(row, tileDescription("yor"))
        assertEquals(1, Regex("Йоркшир").findAll(tileDescription("yor")).count(), tileDescription("yor"))
        assertEquals("Лондон: без приказа", tileDescription("lon"))
        o.scope.cancel()
    }

    @Test
    fun withoutTheGraphTheRowIsAsBefore() = runAt {
        val o = open(graph = false)
        assertNull(o.game.graph.value)
        move("yor", "nwy")
        assertEquals("Yorkshire: Move to Norway", rowText("yor"))
        o.scope.cancel()
    }
}
