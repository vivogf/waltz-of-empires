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
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The target dots of a destination pick (VAL-CONVOY-003/004): in F-CONVOY (England's A yor,
 * F nth, F lon) the targets that yor reaches only by convoy (Norway, Holland, Belgium, Denmark)
 * carry a via-convoy description in the Move chip's pick (before a type is chosen there are no
 * dots); the direct ones and the picks without the graph keep today's semantics. With the orders sheet open the
 * `target:<node>` items of its target list carry the same description. A fleet's Move pick marks nothing.
 */
@OptIn(ExperimentalTestApi::class)
class ConvoyTargetsUiTest {
    private val convoyOnly = listOf("nwy", "hol", "bel", "den")
    private val direct = listOf("edi", "lon", "lvp", "wal")

    /** F-CONVOY in the Game screen; with [graph] the classical graph has loaded before it returns. */
    private fun ComposeUiTest.open(graph: Boolean): CoroutineScope {
        val engine = ScenarioFakeEngine(graph = graph)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = GameStateHolder(GameRepository(engine), scope, settings = MemoryAppSettings(false)).apply { pickGuardMs = 0 }
        game.load(Scenarios.save("f-convoy"))
        setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        fitWholeMap()
        waitUntil(timeoutMillis = 10_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null && engine.graphCalls == 1 }
        if (graph) waitUntil(timeoutMillis = 5_000) { game.graph.value != null } else assertNull(game.graph.value)
        waitForIdle()
        return scope
    }

    /** The content description of the target dot of [node] (null when it has none). */
    private fun ComposeUiTest.description(node: String): String? =
        onNodeWithTag("target:$node").fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")

    /** The text of the target dot of [node]. */
    private fun ComposeUiTest.text(node: String): String =
        onNodeWithTag("target:$node").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ")

    private fun ComposeUiTest.assertMarked(names: Map<String, String>, via: String, direct: List<String>) {
        for (node in convoyOnly) {
            val d = description(node)
            assertTrue(d != null && via in d && names.getValue(node) in d, "$node: $d")
            assertEquals(names.getValue(node), text(node))
        }
        for (node in direct) assertNull(description(node), node)
    }

    private val en = mapOf("nwy" to "Norway", "hol" to "Holland", "bel" to "Belgium", "den" to "Denmark")

    @Test
    fun moveChipPickMarksConvoyOnlyTargets() = runAt {
        val scope = open(graph = true)
        tapMapNode("unit:yor")
        onNodeWithTag("order-type:Move").performClick()
        waitForIdle()
        assertMarked(en, "via convoy", direct)
        scope.cancel()
    }

    @Test
    fun noTargetsBeforeTheMoveChip() = runAt {
        val scope = open(graph = true)
        tapMapNode("unit:yor")
        waitForIdle()
        for (node in convoyOnly + direct) assertEquals(0, onAllNodesWithTag("target:$node").fetchSemanticsNodes().size, node)
        scope.cancel()
    }

    @Test
    fun convoySwitchOnMarksNothingNew() = runAt {
        val scope = open(graph = true)
        tapMapNode("unit:yor")
        onNodeWithTag("order-type:Move").performClick()
        waitForIdle()
        onNodeWithTag("toggle:via-convoy").performClick()
        waitForIdle()
        assertNull(description("nwy"))
        scope.cancel()
    }

    @Test
    fun convoyOnlyTargetInRussian() = runAt(locale = "ru") {
        val scope = open(graph = true)
        tapMapNode("unit:yor")
        onNodeWithTag("order-type:Move").performClick()
        waitForIdle()
        val d = description("nwy")
        assertTrue(d != null && "через конвой" in d, "$d")
        assertNull(description("edi"))
        scope.cancel()
    }

    @Test
    fun withoutTheGraphNoTargetIsMarked() = runAt {
        val scope = open(graph = false)
        tapMapNode("unit:yor")
        onNodeWithTag("order-type:Move").performClick()
        waitForIdle()
        for (node in convoyOnly + direct) assertNull(description(node), node)
        assertEquals("Norway", text("nwy"))
        scope.cancel()
    }

    /** Opens the orders sheet: its target list then carries the `target:<node>` tags (the map dots go silent). */
    private fun ComposeUiTest.openSheet() {
        onNodeWithTag("orders-handle").performClick()
        waitUntilAtLeastOneExists(hasTestTag("sheet:orders"), 5_000)
        waitForIdle()
        // Only the sheet's items are there to read, one per target.
        assertEquals(1, onAllNodesWithTag("target:nwy").fetchSemanticsNodes().size)
        assertTrue(onAllNodesWithTag("target:nwy").fetchSemanticsNodes().single().let { n ->
            generateSequence(n.parent) { it.parent }.any { it.config.getOrNull(SemanticsProperties.TestTag) == "sheet:orders" }
        }, "target:nwy is not the sheet's item")
    }

    @Test
    fun sheetListMarksConvoyOnlyTargetsAfterTheMoveChip() = runAt {
        val scope = open(graph = true)
        tapMapNode("unit:yor")
        onNodeWithTag("order-type:Move").performClick()
        waitForIdle()
        openSheet()
        assertMarked(en, "via convoy", direct)
        scope.cancel()
    }

    @Test
    fun sheetListConvoyOnlyTargetInRussian() = runAt(locale = "ru") {
        val scope = open(graph = true)
        tapMapNode("unit:yor")
        onNodeWithTag("order-type:Move").performClick()
        waitForIdle()
        openSheet()
        val d = description("nwy")
        assertTrue(d != null && "через конвой" in d && text("nwy") in d, "$d")
        assertNull(description("edi"))
        scope.cancel()
    }

    @Test
    fun sheetListWithoutTheGraphMarksNothing() = runAt {
        val scope = open(graph = false)
        tapMapNode("unit:yor")
        onNodeWithTag("order-type:Move").performClick()
        waitForIdle()
        openSheet()
        for (node in convoyOnly + direct) assertNull(description(node), node)
        assertEquals("Norway", text("nwy"))
        scope.cancel()
    }

    /** Every `target:<node>` shown now; none may carry a description. */
    private fun ComposeUiTest.assertNoTargetMarked(where: String) {
        val nodes = onAllNodes(SemanticsMatcher("tag starts with target:") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("target:") == true })
            .fetchSemanticsNodes()
        assertTrue(nodes.isNotEmpty(), "$where: no targets")
        for (n in nodes) assertNull(n.config.getOrNull(SemanticsProperties.ContentDescription), "$where: ${n.config[SemanticsProperties.TestTag]}")
    }

    @Test
    fun fleetMovePickMarksNoTarget() = runAt {
        val scope = open(graph = true)
        // The Move chip's pick of the fleet, in the sheet and, closed, on the map.
        tapMapNode("unit:nth")
        onNodeWithTag("order-type:Move").performClick()
        waitForIdle()
        openSheet()
        assertNoTargetMarked("chip sheet")
        onNodeWithTag("btn:close-orders").performClick()
        waitForIdle()
        assertNoTargetMarked("chip map")
        scope.cancel()
    }
}
