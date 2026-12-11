package io.github.ray.greatpowers.shared.ui

import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.tutorial.TutorialLessons
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The tutorial: its own [game] (never written to the saved games, so Continue and the saves list
 * are untouched) and the current lesson [step]. The step follows the game: entering the order a
 * lesson names, or the resolved turn, moves it on (see [TutorialLessons.advance]).
 */
class TutorialStateHolder(
    repository: GameRepository,
    private val scope: CoroutineScope,
    settings: AppSettings = MemoryAppSettings(),
) {
    /** The lessons follow the board themselves: no results panel after a turn. */
    val game = GameStateHolder(repository, scope, settings = settings, turnResults = false)

    private val _step = MutableStateFlow(TutorialLessons.INTRO)
    val step: StateFlow<Int> = _step.asStateFlow()

    private var watch: Job? = null

    /** Starts the tutorial from step 1 with a new game (the previous tutorial game is deleted). */
    fun start() {
        watch?.cancel()
        _step.value = TutorialLessons.INTRO
        game.newGame(TutorialLessons.CONFIG)
        watch = scope.launch {
            combine(game.state, game.orders, game.playback) { s, o, p ->
                Triple((s as? GameUiState.Ready)?.game?.phase, o.orders, p != null)
            }.collect { (phase, orders, playing) ->
                _step.update { TutorialLessons.advance(it, orders, phase, playing) }
            }
        }
    }

    /** The Next control of a step that has one. */
    fun next() {
        _step.update { if (TutorialLessons.hasNext(it)) it + 1 else it }
    }

    /** Stops following the game when the tutorial is left. */
    fun stop() {
        watch?.cancel()
        watch = null
    }
}
