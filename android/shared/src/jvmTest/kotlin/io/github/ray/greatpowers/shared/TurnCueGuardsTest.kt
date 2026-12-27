package io.github.ray.greatpowers.shared

import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.AdvanceDto
import io.github.ray.greatpowers.shared.model.OrderTreeDto
import io.github.ray.greatpowers.shared.model.ReplayDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.testing.Fixtures
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.ui.CompletedTurn
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.RemoteTurn
import io.github.ray.greatpowers.shared.ui.TurnCue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Turns and their cues: one cue per confirmed, visible turn, never on order composition,
 * Ready confirmation, rejection, history or reopening; build and retreat use real fixtures.
 */
class TurnCueGuardsTest {
    private suspend fun CoroutineScope.collectCues(game: GameStateHolder): Pair<MutableList<CompletedTurn>, Job> {
        val events = mutableListOf<CompletedTurn>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { game.turnCues.collect { events += it } }
        return events to job
    }

    @Test
    fun buildFixtureCuesOnceWithoutCompositionConfirmationHistoryOrReopen() = runBlocking {
        withTimeout(5_000) {
            val engine = ScenarioFakeEngine()
            val game = GameStateHolder(GameRepository(engine), this, settings = MemoryAppSettings(false))
            val (events, job) = collectCues(game)
            game.load(Scenarios.save("f-build"))
            val opening = game.state.first { it is GameUiState.Ready } as GameUiState.Ready
            game.orders.first { it.entry != null }

            game.selectUnit("mos")
            game.chooseType("Build")
            game.pick("Army")
            assertTrue(events.isEmpty())
            game.deleteOrder("mos")
            assertTrue(game.orders.value.orders.isEmpty())
            assertTrue(events.isEmpty())

            game.requestReady()
            assertNotNull(game.readyConfirm.value, "missing builds ask for confirmation")
            assertTrue(events.isEmpty())
            assertEquals(0, engine.submitCalls)
            assertEquals(0, engine.advanceCalls)
            game.cancelReady()
            assertNull(game.readyConfirm.value)

            game.selectUnit("mos")
            game.chooseType("Build")
            game.pick("Army")
            assertTrue(events.isEmpty())
            game.ready()
            game.orders.first { !it.busy }
            yield()
            assertEquals(listOf(CompletedTurn(opening.gameId, TurnCue.Built)), events)
            assertEquals(1, engine.submitCalls)
            assertEquals(1, engine.advanceCalls)
            assertTrue(game.turnCues.replayCache.isEmpty())

            game.dismissResults()
            game.openHistory()
            game.results.first { it != null }
            game.dismissResults()
            yield()
            assertEquals(1, events.size)

            game.load(Scenarios.save("f-build"))
            game.state.first { it is GameUiState.Ready }
            game.orders.first { it.entry != null }
            yield()
            assertEquals(1, events.size)
            job.cancel()
        }
    }

    @Test
    fun retreatFixtureCuesOnceAcrossRepeatedSkipAndHistory() = runBlocking {
        withTimeout(5_000) {
            val engine = ScenarioFakeEngine()
            val game = GameStateHolder(GameRepository(engine), this, settings = MemoryAppSettings(true))
            game.manualAnimTime = 0
            val (events, job) = collectCues(game)
            game.load(Scenarios.save("f-retreat"))
            val opening = game.state.first { it is GameUiState.Ready } as GameUiState.Ready
            game.orders.first { it.entry != null }

            game.selectDislodged("hol")
            game.chooseType("Retreat")
            game.pick("bel")
            assertTrue(events.isEmpty())
            game.ready()
            game.playback.first { it != null }
            yield()
            assertTrue(events.isEmpty(), "the cue waits for the visible turn")

            game.finishAnimation()
            game.finishAnimation()
            game.finishAnimation()
            game.orders.first { !it.busy }
            yield()
            assertEquals(listOf(CompletedTurn(opening.gameId, TurnCue.Resolved)), events)
            assertEquals(1, engine.advanceCalls)

            game.dismissResults()
            game.openHistory()
            game.results.first { it != null }
            game.dismissResults()
            yield()
            assertEquals(1, events.size)
            job.cancel()
        }
    }

    @Test
    fun rejectedOrdersNeverAdvanceOrCue() = runBlocking {
        withTimeout(5_000) {
            val engine = ScenarioFakeEngine(rejects = mapOf("lon" to "illegal_order"))
            val game = GameStateHolder(GameRepository(engine), this, settings = MemoryAppSettings(false))
            val (events, job) = collectCues(game)
            game.newGame()
            game.state.first { it is GameUiState.Ready }
            game.orders.first { it.entry != null }

            game.selectUnit("lon")
            game.chooseType("Move")
            game.pick("nth")
            game.ready()
            game.orders.first { !it.busy && it.rowErrors.isNotEmpty() }
            yield()
            assertTrue(events.isEmpty())
            assertEquals(1, engine.submitCalls)
            assertEquals(0, engine.advanceCalls)
            job.cancel()
        }
    }

    @Test
    fun readyConfirmationAndDuplicateReadyCueOnlyOnTheTurn() = runBlocking {
        withTimeout(5_000) {
            val engine = ScenarioFakeEngine()
            val game = GameStateHolder(GameRepository(engine), this, settings = MemoryAppSettings(false))
            val (events, job) = collectCues(game)
            game.newGame()
            val opening = game.state.first { it is GameUiState.Ready } as GameUiState.Ready
            game.orders.first { it.entry != null }

            game.selectUnit("lon")
            game.chooseType("Move")
            game.pick("nth")
            game.requestReady()
            assertNotNull(game.readyConfirm.value)
            assertTrue(events.isEmpty())
            game.confirmReady()
            game.confirmReady()
            game.ready()
            game.orders.first { !it.busy }
            yield()
            assertEquals(listOf(CompletedTurn(opening.gameId, TurnCue.Resolved)), events)
            assertEquals(1, engine.submitCalls)
            assertEquals(1, engine.advanceCalls)
            job.cancel()
        }
    }

    @Test
    fun remoteSubmissionRejectionAndHistoryNeverEmitLocalCues() = runBlocking {
        withTimeout(5_000) {
            val state = CoreJson.decodeFromString<StateDto>(Fixtures.read("state_classical_england_s1901m.json"))
            val legal = CoreJson.decodeFromString<OrderTreeDto>(Fixtures.read("legal_orders_classical_england_s1901m.json"))
            val sent = mutableListOf<List<List<String>>>()
            val repo = GameRepository(ScenarioFakeEngine())
            val remote = GameStateHolder(repo, this, remote = RemoteTurn(state, legal, null, true) { sent += it })
            val (events, job) = collectCues(remote)
            remote.state.first { it is GameUiState.Ready }
            remote.orders.first { it.entry != null }

            remote.selectUnit("lon")
            remote.chooseType("Move")
            remote.pick("nth")
            remote.requestReady()
            assertNotNull(remote.readyConfirm.value)
            assertTrue(events.isEmpty())
            remote.confirmReady()
            remote.ready()
            remote.remoteRejected()
            yield()
            assertTrue(events.isEmpty())
            assertEquals(1, sent.size)
            assertEquals(listOf(listOf("lon", "Move", "nth")), sent.single())

            val advance = CoreJson.decodeFromString<AdvanceDto>(Fixtures.read("advance_classical_england_s1901m.json"))
            val history = GameStateHolder(
                GameRepository(ScenarioFakeEngine()), this,
                remote = RemoteTurn(state, legal, ReplayDto(1, 1, advance.phases, state), true) {},
            )
            val (historyEvents, historyJob) = collectCues(history)
            history.state.first { it is GameUiState.Ready }
            yield()
            assertTrue(historyEvents.isEmpty())
            history.dismissResults()
            yield()
            assertTrue(historyEvents.isEmpty())
            job.cancel()
            historyJob.cancel()
        }
    }
}
