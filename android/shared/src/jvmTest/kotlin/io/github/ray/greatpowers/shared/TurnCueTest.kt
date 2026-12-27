package io.github.ray.greatpowers.shared

import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.AdvanceDto
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.ui.CompletedTurn
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.TurnCue
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TurnCueTest {
    @Test
    fun severalPhasesAndRepeatedSkipEmitOnce() = checkTurn("f-multi", TurnCue.Battle, animation = true)

    @Test
    fun actualBuildAfterAnimation() = checkTurn("f-build-a", TurnCue.Built, animation = true)

    @Test
    fun attackAndDefence() {
        checkTurn("f-dislodge", TurnCue.Battle)
        checkTurn("f-own-dislodge", TurnCue.Battle)
        checkTurn("f-support-cut", TurnCue.Battle)
    }

    @Test
    fun routineAndFriendlyMovesOnlyPlayThePhaseCue() {
        checkTurn("f-move", TurnCue.Resolved)
        checkTurn("f-convoy-sc", TurnCue.Resolved)
        checkTurn("f-bounce", TurnCue.Resolved)
        checkTurn("f-bounce-standoff", TurnCue.Resolved)
    }

    @Test
    fun unrelatedEventsOnlyPlayThePhaseCue() {
        for (scenario in listOf("f-build-a", "f-dislodge", "f-support-cut")) {
            val turn = CoreJson.decodeFromString<AdvanceDto>(Scenarios.advance(scenario))
            assertEquals(TurnCue.Resolved, TurnCue.of(turn.state.copy(human = "Italy"), turn.phases), scenario)
            assertEquals(TurnCue.Resolved, TurnCue.of(turn.state.copy(human = ""), turn.phases), scenario)
        }
    }

    @Test
    fun oneBuildCueWhenBuildingAfterCombat() {
        val turn = CoreJson.decodeFromString<AdvanceDto>(Scenarios.advance("f-multi"))
        assertEquals(TurnCue.Built, TurnCue.of(turn.state.copy(human = "Germany"), turn.phases))
    }

    @Test
    fun humanWins() = checkTurn("f-solo", TurnCue.Victory)

    @Test
    fun eliminationIsDefeat() = checkTurn("f-elim", TurnCue.Defeat)

    @Test
    fun drawIsNotDefeat() = checkTurn("f-cap", TurnCue.Resolved)

    private fun checkTurn(scenario: String, expected: TurnCue, animation: Boolean = false) = runBlocking {
        withTimeout(5_000) {
            val game = GameStateHolder(GameRepository(ScenarioFakeEngine()), this, settings = MemoryAppSettings(animation))
            game.manualAnimTime = 0
            val events = mutableListOf<CompletedTurn>()
            val collector = launch(start = CoroutineStart.UNDISPATCHED) { game.turnCues.collect { events += it } }
            game.load(Scenarios.save(scenario))
            val opening = game.state.first { it is GameUiState.Ready } as GameUiState.Ready
            assertTrue(events.isEmpty())
            if (scenario == "f-solo") {
                game.select("ukr")
                game.chooseType("Move")
                game.pick("rum")
            }
            game.ready()
            if (animation) {
                game.playback.first { it != null }
                assertTrue(events.isEmpty())
                game.finishAnimation()
                game.finishAnimation()
            }
            game.orders.first { !it.busy }
            yield()
            assertEquals(listOf(CompletedTurn(opening.gameId, expected)), events)
            assertTrue(game.turnCues.replayCache.isEmpty())
            if (expected == TurnCue.Victory) {
                val won = (game.state.value as GameUiState.Ready).game
                assertEquals(TurnCue.Defeat, TurnCue.of(won.copy(human = "Austria")))
                assertEquals(TurnCue.Resolved, TurnCue.of(won.copy(human = "")))
            }
            game.dismissResults()
            game.openHistory()
            game.results.first { it != null }
            yield()
            assertEquals(1, events.size)
            collector.cancel()
        }
    }
}
