package io.github.ray.greatpowers.desktop

import io.github.ray.greatpowers.AudioSession
import io.github.ray.greatpowers.audioScene
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.AppSettings
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.TurnCue
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

internal class DesktopAudio private constructor(private val folder: Path) {
    fun start(
        scope: CoroutineScope,
        navigator: AppNavigator,
        game: GameStateHolder,
        settings: AppSettings,
    ): DesktopAudioSession =
        DesktopAudioSession(scope, navigator, game, settings) { track -> openDesktopSound(folder.resolve("$track.wav")) }

    companion object {
        fun from(folder: Path): DesktopAudio? =
            if (DesktopSoundtrack.tracks.all { Files.isRegularFile(folder.resolve("$it.wav")) }) DesktopAudio(folder)
            else null
    }
}

/** Scene changes and cue delivery are confined to the game's UI thread. */
internal class DesktopAudioSession(
    scope: CoroutineScope,
    private val navigator: AppNavigator,
    private val game: GameStateHolder,
    private val settings: AppSettings,
    open: (String) -> DesktopSound?,
) : AutoCloseable {
    private val output = DesktopAudioOutput(scope, open, ::cueEnded)
    private val session: AudioSession = AudioSession(output)
    private var friendsGame: String? = null
    private var closed = false
    private val subscriptions = scope.launch {
        launch {
            combine(navigator.nav, game.state, settings.music, settings.soundEffects) { _, _, _, _ -> Unit }
                .collect { refresh() }
        }
        game.turnCues.collect { event ->
            refresh()
            val ready = game.state.value as? GameUiState.Ready
            if (navigator.mode == AppMode.Game && ready?.gameId == event.gameId) session.playCue(event.cue)
        }
    }

    fun friendsChanged(gameId: String?, cue: TurnCue?) {
        if (closed || navigator.mode != AppMode.Friends) return
        friendsGame = gameId
        refresh()
        if (gameId != null && cue != null) session.playCue(cue)
    }

    fun setForeground(active: Boolean) {
        if (closed) return
        if (active) refresh()
        session.setForeground(active)
    }

    private fun refresh() {
        if (closed) return
        val mode = navigator.mode
        if (mode != AppMode.Friends) friendsGame = null
        session.update(audioScene(mode, game.state.value, friendsGame), settings.music.value, settings.soundEffects.value)
    }

    private fun cueEnded() { session.cueEnded() }

    override fun close() {
        if (closed) return
        closed = true
        subscriptions.cancel()
        session.setForeground(false)
        output.close()
    }
}
