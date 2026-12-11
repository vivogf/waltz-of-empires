package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.orders.Chips
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.TestScreen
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

/**
 * A slow double tap on a fan button that opens a pick: the fan leaves the screen with the pick,
 * so the second tap lands on the map where the button was. On PHONE Denmark (a target) lies
 * under the Move button of England's A yor (F-CONVOY), so a second tap 400 ms later (past the
 * 300 ms double-tap window) entered [yor, Move, den], a move only a convoy makes. Shipped guard
 * ([GameStateHolder.PICK_GUARD_MS]) on a clock the test sets.
 */
@OptIn(ExperimentalTestApi::class)
class OldButtonTapUiTest {
    private class Opened(val game: GameStateHolder, val scope: CoroutineScope)

    private fun ComposeUiTest.open(clock: () -> Long): Opened {
        val engine = ScenarioFakeEngine(graph = true)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = GameStateHolder(GameRepository(engine), scope, clock, settings = MemoryAppSettings(false))
            .apply { pickGuardMs = GameStateHolder.PICK_GUARD_MS }
        game.load(Scenarios.save("f-convoy"))
        setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        fitWholeMap()
        waitUntil(timeoutMillis = 10_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null && engine.graphCalls == 1 && game.graph.value != null }
        waitForIdle()
        return Opened(game, scope)
    }

    private fun ComposeUiTest.touch(at: Offset) {
        onRoot().performTouchInput { click(at) }
        waitForIdle()
    }

    /**
     * yor, then a touch on the centre of its Move button at 1 000 ms; returns where that touch
     * went down. The Move pick is open afterwards; the spot is in Denmark, a target of the pick.
     */
    private fun ComposeUiTest.moveChip(o: Opened, now: (Long) -> Unit): Offset {
        now(0)
        tapMapNode("unit:yor")
        waitUntilAtLeastOneExists(hasTestTag("order-type:Move"), 5_000)
        waitForIdle()
        val at = onNodeWithTag("order-type:Move").fetchSemanticsNode().boundsInRoot.center
        now(1_000)
        touch(at)
        assertEquals(Chips.MOVE, o.game.orders.value.draft?.chip, "the Move pick is open")
        return at
    }

    @Test
    fun secondTapOnTheOldButton400MsLaterEntersNoOrder() = runAt(TestScreen.PHONE) {
        var now = 0L
        val o = open { now }
        val at = moveChip(o) { now = it }
        now = 1_400
        touch(at)
        assertEquals(emptyMap(), o.game.orders.value.orders, "the slow second tap entered an order")
        assertEquals(Chips.MOVE, o.game.orders.value.draft?.chip, "the Move pick stays open")
        o.scope.cancel()
    }

    @Test
    fun tapOnTheOldButton700MsLaterPicksTheTarget() = runAt(TestScreen.PHONE) {
        var now = 0L
        val o = open { now }
        val at = moveChip(o) { now = it }
        now = 1_700
        touch(at)
        assertEquals(listOf("yor", "Move", "den"), o.game.orders.value.orders["yor"])
        o.scope.cancel()
    }

    @Test
    fun tapOnAnotherTarget400MsLaterPicksIt() = runAt(TestScreen.PHONE) {
        var now = 0L
        val o = open { now }
        moveChip(o) { now = it }
        now = 1_400
        touch(onNodeWithTag("target:edi").fetchSemanticsNode().boundsInRoot.center)
        assertEquals(listOf("yor", "Move", "edi"), o.game.orders.value.orders["yor"])
        o.scope.cancel()
    }
}
