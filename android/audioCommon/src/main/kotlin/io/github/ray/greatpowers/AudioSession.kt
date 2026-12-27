package io.github.ray.greatpowers

import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.TurnCue

/** The menu loops one track; both map entries select the same shuffled gameplay playlist. */
internal enum class MusicTrack { Menu, MapA, MapB }
internal data class AudioScene(val track: MusicTrack?, val gameId: String? = null)
internal enum class FocusChange { Gain, TemporaryLoss, Loss }

internal interface AudioOutput {
    fun requestFocus(): Boolean
    fun abandonFocus()
    fun setMusic(track: MusicTrack?, playing: Boolean)
    fun playCue(cue: TurnCue): Boolean
    fun stopCue()
}

/** All calls run on the main thread. A cue replaces any previous cue and overlays the loop. */
internal class AudioSession(private val output: AudioOutput) {
    private enum class Focus { None, Held, Interrupted }

    private var focus = Focus.None
    private var foreground = false
    private var scene = AudioScene(null)
    private var music = false
    private var effects = false
    private var cuePlaying = false
    private var blocked = false
    private val wantsMusic get() = foreground && music && scene.track != null

    fun update(scene: AudioScene, music: Boolean, effects: Boolean) {
        if (scene == this.scene && music == this.music && effects == this.effects) return
        if (scene != this.scene || !effects) stopCue()
        if ((!this.music && music) || (!this.effects && effects)) blocked = false
        this.scene = scene
        this.music = music
        this.effects = effects
        if (wantsMusic) acquireFocus()
        syncMusic()
    }

    fun setForeground(active: Boolean) {
        if (active == foreground) return
        foreground = active
        blocked = false
        if (active && wantsMusic) acquireFocus()
        if (!active) stopCue()
        syncMusic()
    }

    fun playCue(cue: TurnCue) {
        if (!foreground || !effects || !acquireFocus()) return
        stopCue()
        cuePlaying = output.playCue(cue)
        syncMusic()
    }

    fun cueEnded() {
        cuePlaying = false
        syncMusic()
    }

    fun focusChanged(change: FocusChange) {
        if (focus == Focus.None) return
        when (change) {
            FocusChange.Gain -> focus = Focus.Held
            FocusChange.TemporaryLoss -> {
                focus = Focus.Interrupted
                stopCue()
            }
            FocusChange.Loss -> {
                blocked = true
                stopCue()
                releaseFocus()
            }
        }
        syncMusic()
    }

    private fun acquireFocus(): Boolean {
        if (blocked) return false
        if (focus == Focus.None && output.requestFocus()) focus = Focus.Held
        return focus == Focus.Held
    }

    private fun releaseFocus() {
        if (focus == Focus.None) return
        focus = Focus.None
        output.abandonFocus()
    }

    private fun syncMusic() {
        output.setMusic(if (music) scene.track else null, wantsMusic && focus == Focus.Held)
        if (!wantsMusic && !cuePlaying) releaseFocus()
    }

    private fun stopCue() {
        if (!cuePlaying) return
        cuePlaying = false
        output.stopCue()
    }
}

internal fun audioScene(mode: AppMode, state: GameUiState, friendsGame: String?): AudioScene = when (mode) {
    AppMode.Home, AppMode.DebugBots -> AudioScene(MusicTrack.Menu)
    AppMode.Friends -> if (friendsGame == null) AudioScene(MusicTrack.Menu) else AudioScene(MusicTrack.MapA, friendsGame)
    AppMode.Tutorial -> AudioScene(MusicTrack.MapA)
    AppMode.Game -> {
        val game = state as? GameUiState.Ready
        if (game == null) AudioScene(null) else
            AudioScene(if (game.game.variant == "classical") MusicTrack.MapA else MusicTrack.MapB, game.gameId)
    }
}
