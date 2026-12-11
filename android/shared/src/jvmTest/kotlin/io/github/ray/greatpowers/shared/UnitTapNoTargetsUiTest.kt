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
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapTargetsKey
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.fitWholeMap
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.testing.tapMapNode
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * VAL-CHIP-001 in the Game screen: in F-CONVOY (England's A yor, F nth, F lon, with the classical
 * graph) a tap on the unit in Yorkshire offers no Move target. No `target:` node is on the map or
 * in the orders sheet, the order line shows the plain type prompt (`prompt_type`, English), and a
 * tap on Norway (convoy-only) or Wales (direct) enters no order for yor.
 */
@OptIn(ExperimentalTestApi::class)
class UnitTapNoTargetsUiTest {
    private class Opened(val game: GameStateHolder, val scope: CoroutineScope)

    private fun ComposeUiTest.open(): Opened {
        val engine = ScenarioFakeEngine(graph = true)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = GameStateHolder(GameRepository(engine), scope, settings = MemoryAppSettings(false)).apply { pickGuardMs = 0 }
        game.load(Scenarios.save("f-convoy"))
        setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        fitWholeMap()
        waitUntil(timeoutMillis = 10_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null && engine.graphCalls == 1 }
        waitUntil(timeoutMillis = 5_000) { game.graph.value != null }
        waitForIdle()
        return Opened(game, scope)
    }

    /** The English string [key] of the app's resources. */
    private fun res(key: String): String {
        val all = File("src/commonMain/composeResources/values/strings.xml").readText()
        return Regex("""<string name="$key">(.*?)</string>""").find(all)!!.groupValues[1]
    }

    /** Tags with [prefix] of every node in the semantics tree, without the prefix. */
    private fun ComposeUiTest.tagsWith(prefix: String): Set<String> =
        onAllNodes(SemanticsMatcher("tag starts with $prefix") { n -> n.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true }, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.TestTag].removePrefix(prefix) }
            .toSet()

    private fun ComposeUiTest.desc(tag: String): String =
        onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()

    /** No order of yor in the state, and no row of yor in the sheet that names a move. */
    private fun ComposeUiTest.assertNoMoveOfYor(after: String, game: GameStateHolder) {
        assertEquals(null, game.orders.value.orders["yor"], "$after: ${game.orders.value.orders}")
        onNodeWithTag("orders-handle").performClick()
        waitUntilAtLeastOneExists(hasTestTag("sheet:orders"), 5_000)
        waitForIdle()
        val rows = onAllNodes(hasTestTag("order-row:yor"), useUnmergedTree = true).fetchSemanticsNodes()
            .map { n -> n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ").orEmpty() }
        assertTrue(rows.none { "Move" in it }, "$after: order-row:yor $rows")
        onNodeWithTag("btn:close-orders").performClick()
        waitForIdle()
    }

    @Test
    fun theUnitTapOffersNoMove() = runAt {
        val o = open()
        tapMapNode("unit:yor")
        assertEquals("yor", o.game.orders.value.draft?.source)
        assertEquals(emptySet(), tagsWith("target:"), "map")
        // Nor does the map outline any province as a target (no dots, no gold outline).
        assertEquals(emptySet(), onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTargetsKey], "map outline")
        assertEquals(res("prompt_type"), desc("prompt-pill").substringAfter(": "))
        // The sheet, opened with the unit still selected, lists no targets either.
        onNodeWithTag("orders-handle").performClick()
        waitUntilAtLeastOneExists(hasTestTag("sheet:orders"), 5_000)
        waitForIdle()
        assertEquals("yor", o.game.orders.value.draft?.source)
        assertEquals(emptySet(), tagsWith("target:"), "sheet")
        onNodeWithTag("btn:close-orders").performClick()
        waitForIdle()
        // A tap on a place the Move chip would offer only selects it.
        tapMapNode("province:nwy")
        assertFalse(o.game.orders.value.draft?.source == "yor", "nwy: the entry of yor stays open")
        assertNoMoveOfYor("nwy", o.game)
        tapMapNode("unit:yor")
        assertEquals("yor", o.game.orders.value.draft?.source)
        tapMapNode("province:wal")
        assertNoMoveOfYor("wal", o.game)
        o.scope.cancel()
    }
}
