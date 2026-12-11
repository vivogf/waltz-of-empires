package io.github.ray.greatpowers.shared.ui

import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.engine.CoreException
import io.github.ray.greatpowers.shared.model.NewGameConfig
import io.github.ray.greatpowers.shared.model.PhaseDto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Progress of the debug bots-only game. [lastPhase] is the last phase the core resolved. */
sealed interface DebugBotsUiState {
    val lastPhase: PhaseDto?

    data object Idle : DebugBotsUiState {
        override val lastPhase: PhaseDto? = null
    }

    data class Running(override val lastPhase: PhaseDto?, val phasesPlayed: Int) : DebugBotsUiState

    /** [year] is the year of the last resolved phase; [winner] is empty unless a power took a solo. */
    data class Done(override val lastPhase: PhaseDto?, val year: Int, val winner: String) : DebugBotsUiState

    data class Failed(override val lastPhase: PhaseDto?, val message: String) : DebugBotsUiState
}

/**
 * Debug smoke test of the whole stack: a bots-only game (human "") played with the real core,
 * one `Advance` per phase, until the game leaves [untilYear] or ends. Core errors end the run
 * as [DebugBotsUiState.Failed] with the core error text.
 */
class DebugBotsStateHolder(
    private val repository: GameRepository,
    private val scope: CoroutineScope,
    private val config: NewGameConfig = DEFAULT_CONFIG,
    private val untilYear: Int = 1905,
) {
    private val _state = MutableStateFlow<DebugBotsUiState>(DebugBotsUiState.Idle)
    val state: StateFlow<DebugBotsUiState> = _state.asStateFlow()

    private var job: Job? = null

    fun run() {
        if (job?.isActive == true) return
        _state.value = DebugBotsUiState.Running(lastPhase = null, phasesPlayed = 0)
        job = scope.launch { play() }
    }

    private suspend fun play() {
        var lastPhase: PhaseDto? = null
        var gameId: String? = null
        try {
            val game = repository.newGame(config)
            gameId = game.gameId
            var state = game.state
            var played = 0
            while (!state.finished && state.phase.year <= untilYear) {
                val adv = repository.advance(game.gameId)
                adv.phases.lastOrNull()?.let { lastPhase = it.phase }
                played += adv.phases.size
                state = adv.state
                _state.value = DebugBotsUiState.Running(lastPhase, played)
            }
            _state.value = DebugBotsUiState.Done(lastPhase, lastPhase?.year ?: state.phase.year, state.winner)
        } catch (e: CoreException) {
            _state.value = DebugBotsUiState.Failed(lastPhase, e.message.orEmpty())
        } finally {
            gameId?.let { id -> withContext(NonCancellable) { runCatching { repository.deleteGame(id) } } }
        }
    }

    companion object {
        val DEFAULT_CONFIG = NewGameConfig(variant = "classical", seed = 1, human = "", botLevel = "random")
    }
}
