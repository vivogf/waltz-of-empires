package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapReachKey
import io.github.ray.greatpowers.shared.map.MapTargetsKey
import io.github.ray.greatpowers.shared.map.MapViewStateKey
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.fitWholeMap
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.testing.tapMapNode
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.newGameConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A tap on another power's unit in a Movement phase outlines where it can move this turn (owner
 * item 5), from the map's graph loaded once per map; the map does not move, no order opens, and
 * the order line says what the outline means. The player's own unit still opens its order, and
 * the tutorial (enemyReach = false) shows none.
 */
@OptIn(ExperimentalTestApi::class)
class EnemyReachUiTest {
    private val vienna = setOf("boh", "bud", "gal", "tri", "tyr")

    private fun ComposeUiTest.open(engine: ScenarioFakeEngine, enemyReach: Boolean = true): Pair<GameStateHolder, CoroutineScope> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = GameStateHolder(GameRepository(engine), scope).apply { pickGuardMs = 0 }
        game.newGame(newGameConfig("England", "normal", seed = 1))
        setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}, enemyReach = enemyReach) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        fitWholeMap()
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null }
        waitForIdle()
        return game to scope
    }

    private fun ComposeUiTest.map() = onNodeWithTag(MAP_TAG).fetchSemanticsNode().config

    private fun ComposeUiTest.hint(): String =
        onNodeWithTag("hint-pill-text", useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()

    private fun reachShownOnTap(locale: String, want: String) = runAt(TestScreen.PHONE, locale) {
        val engine = ScenarioFakeEngine(graph = true)
        val (game, scope) = open(engine)
        waitUntil(timeoutMillis = 5_000) { game.graph.value != null }
        val view = map()[MapViewStateKey]
        tapMapNode("unit:vie")
        assertEquals(vienna, map()[MapReachKey])
        assertTrue(map()[MapTargetsKey].isEmpty(), "targets during the reach")
        assertNull(game.orders.value.draft, "an order opened for Austria's unit")
        assertEquals(want, hint())
        // The reach is a glance: the selection camera does not move the map for it.
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        assertEquals(view, map()[MapViewStateKey])
        // A fleet on a split coast (St Petersburg's south coast): its own coast's sea edges only.
        tapMapNode("unit:stp")
        assertEquals(setOf("bot", "fin", "lvn"), map()[MapReachKey])
        // The player's own unit opens its order; the outline goes.
        tapMapNode("unit:lon")
        assertNotNull(game.orders.value.draft)
        assertTrue(map()[MapReachKey].isEmpty(), "reach left while an order is entered")
        waitUntilAtLeastOneExists(hasTestTag("order-type:Move"), 5_000)
        // With the Move pick open, Vienna is no target: the pick stays and no reach shows.
        game.chooseType("Move")
        waitForIdle()
        tapMapNode("unit:vie")
        assertEquals("Move", game.orders.value.draft?.chip)
        assertTrue(map()[MapReachKey].isEmpty(), "reach during a pick")
        assertEquals(1, engine.graphCalls)
        scope.cancel()
    }

    @Test fun reachShownOnTapEn() = reachShownOnTap("en", "Vienna (Austria): the outline shows where it can move this turn.")
    @Test fun reachShownOnTapRu() = reachShownOnTap("ru", "Вена (Австрия): обведено, куда отряд может пойти в этот ход.")

    @Test
    fun tutorialShowsNoReach() = runAt(TestScreen.PHONE, "en") {
        val (game, scope) = open(ScenarioFakeEngine(graph = true), enemyReach = false)
        waitUntil(timeoutMillis = 5_000) { game.graph.value != null }
        tapMapNode("unit:vie")
        assertTrue(map()[MapReachKey].isEmpty())
        assertEquals("Vienna: nothing to order here.", hint())
        scope.cancel()
    }

    @Test
    fun graphLoadedOncePerMap() = runAt(TestScreen.PHONE, "en") {
        val engine = ScenarioFakeEngine(graph = true)
        val (game, scope) = open(engine)
        waitUntil(timeoutMillis = 5_000) { game.graph.value != null }
        game.load(Scenarios.save("f-convoy"))
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null && game.graph.value != null }
        waitForIdle()
        assertEquals(1, engine.graphCalls)
        scope.cancel()
    }

    @Test
    fun failedGraphLeavesTheOldHint() = runAt(TestScreen.PHONE, "en") {
        val engine = ScenarioFakeEngine()
        val (game, scope) = open(engine)
        waitUntil(timeoutMillis = 5_000) { engine.graphCalls == 1 }
        waitForIdle()
        assertNull(game.graph.value)
        tapMapNode("unit:vie")
        assertTrue(map()[MapReachKey].isEmpty())
        assertEquals("Vienna: nothing to order here.", hint())
        scope.cancel()
    }
}
