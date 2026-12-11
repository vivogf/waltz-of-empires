package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.fitWholeMap
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.testing.tapMapNode
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.ORDER_ARC_TAG
import io.github.ray.greatpowers.shared.ui.PROMPT_PILL_TAG
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The order fan never covers a Move target. Right after a tap on a unit (no order type chosen
 * yet) the map shows no target dots: a move goes through the fan's Move button. Once Move is
 * chosen the targets show as dots and the fan has no buttons at all (the via-convoy switch is in
 * the bottom order line), so no dot can be under one, also after the map is dragged by hand or
 * pinched. Seen on the OPPO with England's A yor zoomed out to the whole map: Move, Support and
 * Convoy covered the dots of Holland and Belgium. F-CONVOY (England's A yor, F nth, F lon) from
 * the whole-map view, once the selection camera has framed the unit.
 */
@OptIn(ExperimentalTestApi::class)
class FanClearsTargetsUiTest {
    /** The Move targets of A yor (London holds an own unit, still a target of the Move pick). */
    private val targets = setOf("edi", "lvp", "wal", "lon", "nwy", "hol", "bel", "den")

    /** Test tag prefixes of the fan's buttons: order types, disabled types, switches and choices. */
    private val fanPrefixes = listOf("order-type:", "order-off:", "toggle:", "choice:")

    private fun ComposeUiTest.open(): CoroutineScope {
        val engine = ScenarioFakeEngine(graph = true)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = GameStateHolder(GameRepository(engine), scope, settings = MemoryAppSettings(false)).apply { pickGuardMs = 0 }
        game.load(Scenarios.save("f-convoy"))
        setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        fitWholeMap()
        waitUntil(timeoutMillis = 10_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null && engine.graphCalls == 1 && game.graph.value != null }
        waitForIdle()
        return scope
    }

    /** Bounds in the root of every node whose test tag starts with [prefix], by the rest of the tag. */
    private fun ComposeUiTest.bounds(prefix: String): Map<String, Rect> =
        onAllNodes(SemanticsMatcher("tag starts with $prefix") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true })
            .fetchSemanticsNodes()
            .associate { it.config[SemanticsProperties.TestTag].removePrefix(prefix) to it.boundsInRoot }

    /**
     * No fan button anywhere: no fan node and no order type, choice or switch outside the order
     * line (the via-convoy switch lives in the line).
     */
    private fun ComposeUiTest.assertNoFan(case: String) {
        assertEquals(0, onAllNodesWithTag(ORDER_ARC_TAG).fetchSemanticsNodes().size, "$case: the fan is open")
        val fan = fanPrefixes.flatMap { p -> bounds(p).keys.map { "$p$it" } }
            .filter { t -> onAllNodes(hasTestTag(t) and hasAnyAncestor(hasTestTag(PROMPT_PILL_TAG))).fetchSemanticsNodes().isEmpty() }
        assertEquals(emptyList(), fan, "$case: fan buttons")
    }

    private fun check(screen: TestScreen, locale: String = "en") = runAt(screen, locale) {
        val scope = open()
        tapMapNode("unit:yor")
        waitUntilAtLeastOneExists(hasTestTag("order-type:Move"), 5_000)
        waitForIdle()
        assertEquals(emptySet(), bounds("target:").keys, "$screen $locale: target dots before an order type")
        onNodeWithTag("order-type:Move").performClick()
        waitForIdle()
        val dots = bounds("target:")
        assertEquals(targets, dots.keys, "$screen $locale: Move targets")
        assertNoFan("$screen $locale after Move")
        // A hand drag and a pinch move the map, never a fan button over a dot: there is none.
        val map = onNodeWithTag(MAP_TAG).fetchSemanticsNode().boundsInRoot
        val c = Offset(map.width / 2f, map.height / 2f)
        onNodeWithTag(MAP_TAG).performTouchInput { swipe(c, c + Offset(map.width / 6f, map.height / 8f), 400) }
        waitForIdle()
        assertNoFan("$screen $locale after a drag")
        onNodeWithTag(MAP_TAG).performTouchInput { pinch(c - Offset(40f, 0f), c - Offset(160f, 0f), c + Offset(40f, 0f), c + Offset(160f, 0f), 400) }
        waitForIdle()
        assertTrue(bounds("target:").isNotEmpty(), "$screen $locale: no target dots after a pinch")
        assertNoFan("$screen $locale after a pinch")
        scope.cancel()
    }

    @Test fun phone() = check(TestScreen.PHONE)

    @Test fun oppoSafeArea() = check(TestScreen.OPPO_SAFE)

    @Test fun oppoSafeAreaInRussian() = check(TestScreen.OPPO_SAFE, "ru")

    @Test fun emulator() = check(TestScreen.EMULATOR)
}
