package io.github.ray.greatpowers.shared

import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.testing.BotGameFakeEngine
import io.github.ray.greatpowers.shared.ui.DebugBotsStateHolder
import io.github.ray.greatpowers.shared.ui.DebugBotsUiState
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DebugBotsStateHolderTest {
    @Test
    fun playsToTheEndOf1905() = runTest {
        val engine = BotGameFakeEngine()
        val holder = DebugBotsStateHolder(GameRepository(engine), this)
        assertEquals(DebugBotsUiState.Idle, holder.state.value)
        holder.run()
        testScheduler.advanceUntilIdle()
        val done = assertIs<DebugBotsUiState.Done>(holder.state.value)
        assertEquals(1905, done.year)
        assertEquals("", done.winner)
        assertEquals(PhaseDto(1905, "Fall", "Adjustment"), done.lastPhase)
        assertEquals(15, engine.advances, "5 years x 3 phases")
        assertEquals(listOf("g1"), engine.deleted)
    }

    @Test
    fun stopsEarlyOnSolo() = runTest {
        val engine = BotGameFakeEngine(soloAfter = 7)
        val holder = DebugBotsStateHolder(GameRepository(engine), this)
        holder.run()
        testScheduler.advanceUntilIdle()
        val done = assertIs<DebugBotsUiState.Done>(holder.state.value)
        assertEquals(1903, done.year)
        assertEquals("Russia", done.winner)
        assertEquals(PhaseDto(1903, "Spring", "Movement"), done.lastPhase)
        assertEquals(7, engine.advances)
    }

    @Test
    fun coreErrorBecomesFailedStateWithTheCoreText() = runTest {
        val engine = BotGameFakeEngine(failAt = 4, error = "internal: panic in bot")
        val holder = DebugBotsStateHolder(GameRepository(engine), this)
        holder.run()
        testScheduler.advanceUntilIdle()
        val failed = assertIs<DebugBotsUiState.Failed>(holder.state.value)
        assertTrue(failed.message.contains("internal: panic in bot"), failed.message)
        assertEquals(PhaseDto(1901, "Fall", "Adjustment"), failed.lastPhase)
        assertEquals(listOf("g1"), engine.deleted)
    }

    @Test
    fun runCanBeRepeatedAfterAnError() = runTest {
        val engine = BotGameFakeEngine(failAt = 1)
        val holder = DebugBotsStateHolder(GameRepository(engine), this)
        holder.run()
        testScheduler.advanceUntilIdle()
        assertIs<DebugBotsUiState.Failed>(holder.state.value)
        holder.run()
        testScheduler.advanceUntilIdle()
        assertIs<DebugBotsUiState.Done>(holder.state.value)
    }
}
