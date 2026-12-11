package io.github.ray.greatpowers.shared.anim

import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The product clock (not the compose test clock). VAL-ANIM-002: the motion runs to its end,
 * and a test can freeze a frame without the clock skipping the rest.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AnimationClockTest {
    @Test
    fun clockFinishesTheMotionAndShowsTheNextPhase() {
        val h = Harness()
        h.start()
        val duration = TurnTimeline.durationOf(h.game.playback.value!!.reports)
        h.now = duration.toLong()
        h.scheduler.advanceTimeBy(20)
        h.scheduler.runCurrent()
        assertNull(h.game.playback.value)
        assertEquals(false, h.game.orders.value.busy)
        val ready = h.game.state.value as GameUiState.Ready
        assertEquals("Fall", ready.game.phase.season)
        assertEquals(1901, ready.game.phase.year)
        assertEquals("Movement", ready.game.phase.type)
        h.close()
    }

    @Test
    fun manualTimePausesTheRunningClock() {
        val h = Harness()
        h.start()
        h.now = 200
        h.scheduler.advanceTimeBy(16)
        h.scheduler.runCurrent()
        val elapsed = h.game.animElapsed.value
        assertTrue(elapsed in 150..250, "elapsed $elapsed")
        assertNotNull(h.game.playback.value)
        // Freeze before moving the clock, so the pause does not swallow the jump.
        h.game.manualAnimTime = elapsed
        h.scheduler.advanceTimeBy(16)
        h.scheduler.runCurrent()
        h.now = 20_000
        h.scheduler.advanceTimeBy(200)
        h.scheduler.runCurrent()
        assertNotNull(h.game.playback.value)
        val frozen = h.game.animElapsed.value
        assertTrue(frozen < TurnTimeline.MOTION_MS, "freeze did not hold elapsed=$frozen")
        h.game.manualAnimTime = null
        h.scheduler.advanceTimeBy(16)
        h.scheduler.runCurrent()
        assertNotNull(h.game.playback.value)
        assertTrue(
            h.game.animElapsed.value <= frozen + 40,
            "resume jumped elapsed=${h.game.animElapsed.value} frozen=$frozen",
        )
        val remain = TurnTimeline.durationOf(h.game.playback.value!!.reports) - frozen
        h.now = 20_000 + remain.toLong() + 40
        h.scheduler.advanceTimeBy(20)
        h.scheduler.runCurrent()
        assertNull(h.game.playback.value)
        assertEquals(false, h.game.orders.value.busy)
        h.close()
    }

    @Test
    fun slowdownStretchesTheRunningClock() {
        val h = Harness()
        h.game.animSlowdown = 4
        h.start()
        val duration = TurnTimeline.durationOf(h.game.playback.value!!.reports)
        h.now = duration.toLong()
        h.scheduler.advanceTimeBy(20)
        h.scheduler.runCurrent()
        assertNotNull(h.game.playback.value, "slowed animation ended at 1x time")
        val elapsed = h.game.animElapsed.value
        assertTrue(elapsed in duration / 4 - 20..duration / 4 + 20, "elapsed $elapsed")
        h.now = duration * 4L
        h.scheduler.advanceTimeBy(20)
        h.scheduler.runCurrent()
        assertNull(h.game.playback.value)
        h.close()
    }

    private class Harness {
        val scheduler = TestCoroutineScheduler()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(scheduler))
        var now = 0L
        val game = GameStateHolder(
            GameRepository(ScenarioFakeEngine()),
            scope,
            clockMs = { now },
            settings = MemoryAppSettings(true),
        )

        fun start() {
            game.load(Scenarios.save("f-move"))
            scheduler.advanceUntilIdle()
            assertTrue(game.state.value is GameUiState.Ready)
            game.ready()
            // The clock delays until the motion ends, so advanceUntilIdle would never return.
            scheduler.runCurrent()
            assertNotNull(game.playback.value, "no playback error=${game.orders.value.error}")
        }

        fun close() = scope.cancel()
    }
}
