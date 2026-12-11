package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.BorderTiles
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.map.MapViewProbe
import io.github.ray.greatpowers.shared.map.MapViewStateKey
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.fitWholeMap
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.READY_CONFIRM_BUTTON_TAG
import io.github.ray.greatpowers.shared.ui.READY_CONFIRM_TAG
import io.github.ray.greatpowers.shared.ui.READY_PROGRESS_TAG
import io.github.ray.greatpowers.shared.ui.SelectionCameraLog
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
 * The map body (its layers, nodes and semantics) recomposes only when the board, the selection,
 * the targets or the orders change, not on HUD changes or map motion:
 * - VAL-UI-042(b), VAL-ORD-026: the frame that shows Ready's busy state or the Ready
 *   confirmation card recomposes only Ready or the card. On the OPPO the first such frame after
 *   a cold start runs interpreted code, so every recomposed composable counts.
 * - VAL-UI-035: the frames of a selection camera move recompose nothing of the map; tile loads
 *   and the settled view reach its semantics without a recomposition.
 */
@OptIn(ExperimentalTestApi::class)
class MapRecompositionTest {
    private class Opened(val game: GameStateHolder, val gate: CompletableDeferred<Unit>, val scope: CoroutineScope)

    private fun ComposeUiTest.open(animation: Boolean = false): Opened {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        // Advance waits on the gate, so the busy state lasts until the test ends it.
        val gate = CompletableDeferred<Unit>()
        val game = GameStateHolder(GameRepository(ScenarioFakeEngine(advanceGate = gate)), scope, { 0L }, settings = MemoryAppSettings(animation))
            .apply { pickGuardMs = 0 }
        game.newGame(newGameConfig("England", "normal", seed = 1))
        setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        fitWholeMap()
        waitUntil(timeoutMillis = 10_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null }
        return Opened(game, gate, scope)
    }

    /** Taps [tag] with the clock stopped and returns how often the map body recomposed in the next [frames] frames. */
    private fun ComposeUiTest.mapRecompositionsAfterTap(tag: String, shows: String, frames: Int = 3): Int {
        waitForIdle()
        mainClock.autoAdvance = false
        try {
            val before = MapViewProbe.compositions
            onNodeWithTag(tag).performClick()
            repeat(frames) { mainClock.advanceTimeByFrame() }
            onNodeWithTag(shows, useUnmergedTree = true).assertExists()
            return MapViewProbe.compositions - before
        } finally {
            mainClock.autoAdvance = true
        }
    }

    @Test
    fun selectionCameraMoveDoesNotRecomposeTheMap() = runAt {
        val o = open(animation = true)
        try {
            for (unit in listOf("lon", "edi")) {
                waitForIdle()
                val starts = SelectionCameraLog.starts
                val was = onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapViewStateKey]
                mainClock.autoAdvance = false
                try {
                    runOnUiThread { o.game.select(unit) }
                    // The selection itself recomposes the map once (its highlight and nodes).
                    mainClock.advanceTimeByFrame()
                    val after = MapViewProbe.compositions
                    // The camera starts two frames later and moves for 300 ms; then tiles of the new view load.
                    repeat(40) { mainClock.advanceTimeByFrame() }
                    val n = MapViewProbe.compositions - after
                    println("selection camera to $unit: map body recomposed $n times in 40 frames after the selection frame")
                    assertTrue(SelectionCameraLog.starts > starts, "the camera did not move for $unit")
                    assertEquals(0, n, "the camera move to $unit recomposed the map")
                } finally {
                    mainClock.autoAdvance = true
                }
                waitForIdle()
                assertEquals(0, onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey], "tiles still pending after the move")
                assertTrue(onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapViewStateKey] != was, "the map semantics kept the old view")
            }
        } finally {
            o.gate.complete(Unit)
            o.scope.cancel()
        }
    }

    /**
     * VAL-BORD-013: a pinch with the fingers held down redraws the map (the border layer reads
     * the zoom while drawing to pick and weigh its tile levels) but recomposes neither the map
     * body nor its border layer.
     */
    @Test
    fun pinchDoesNotRecomposeTheMapOrItsBorders() = runAt {
        val o = open()
        try {
            waitForIdle()
            val map = onNodeWithTag(MAP_TAG)
            val box = map.fetchSemanticsNode().size
            val c = Offset(box.width / 2f, box.height / 2f)
            val from = map.fetchSemanticsNode().config[MapViewStateKey].zoom
            mainClock.autoAdvance = false
            try {
                map.performTouchInput {
                    down(0, c - Offset(60f, 0f))
                    down(1, c + Offset(60f, 0f))
                }
                mainClock.advanceTimeByFrame()
                val body = MapViewProbe.compositions
                val borders = MapViewProbe.borderCompositions
                for (i in 1..30) {
                    val half = 60f + 8f * i
                    map.performTouchInput {
                        updatePointerTo(0, c - Offset(half, 0f))
                        updatePointerTo(1, c + Offset(half, 0f))
                        move()
                    }
                    mainClock.advanceTimeByFrame()
                }
                val n = MapViewProbe.compositions - body
                val nb = MapViewProbe.borderCompositions - borders
                println("pinch, 30 frames with the fingers down: map body recomposed $n times, border layer $nb times")
                assertEquals(0, n, "the pinch recomposed the map")
                assertEquals(0, nb, "the pinch recomposed the border layer")
                map.performTouchInput {
                    up(0)
                    up(1)
                }
                mainClock.advanceTimeByFrame()
            } finally {
                mainClock.autoAdvance = true
            }
            waitForIdle()
            val to = onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapViewStateKey].zoom
            assertTrue(to > from * 2f, "the pinch zoomed from $from to $to")
            // Through a crossfade between two border levels and over a level zoom.
            assertTrue(from < BorderTiles.LEVELS[1] && to > BorderTiles.LEVELS[1], "the pinch from $from to $to crossed level ${BorderTiles.LEVELS[1]}")
        } finally {
            o.gate.complete(Unit)
            o.scope.cancel()
        }
    }

    @Test
    fun readyWithCompleteOrdersDoesNotRecomposeTheMap() = runAt {
        val o = open()
        try {
            for (unit in listOf("lon", "edi", "lvp")) {
                runOnIdle { o.game.select(unit) }
                waitUntilAtLeastOneExists(hasTestTag("order-type:Hold"), 5_000)
                runOnIdle { o.game.chooseType("Hold") }
                waitForIdle()
            }
            assertEquals(3, o.game.orders.value.orders.size)
            // The order pill and the map marks of the last order are on screen, as after a real entry.
            val n = mapRecompositionsAfterTap("btn:ready", READY_PROGRESS_TAG)
            assertTrue(o.game.orders.value.busy)
            println("Ready (complete orders): map body recomposed $n times in the first 3 frames")
            assertEquals(0, n, "the busy state recomposed the map")
        } finally {
            o.gate.complete(Unit)
            o.scope.cancel()
        }
    }

    @Test
    fun readyCardAndEndTurnAnywayDoNotRecomposeTheMap() = runAt {
        val o = open()
        try {
            val card = mapRecompositionsAfterTap("btn:ready", READY_CONFIRM_TAG)
            println("Ready (no orders): map body recomposed $card times in the first 3 frames")
            assertEquals(0, card, "the confirmation card recomposed the map")
            waitForIdle()
            val busy = mapRecompositionsAfterTap(READY_CONFIRM_BUTTON_TAG, READY_PROGRESS_TAG)
            assertTrue(o.game.orders.value.busy)
            println("End turn anyway: map body recomposed $busy times in the first 3 frames")
            assertEquals(0, busy, "the busy state recomposed the map")
        } finally {
            o.gate.complete(Unit)
            o.scope.cancel()
        }
    }
}
