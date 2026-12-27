package io.github.ray.greatpowers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.TurnCue
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

internal class GameAudio(private val app: GreatPowersApplication) : DefaultLifecycleObserver {
    private val output = AndroidAudioOutput(app, ::focusChanged, ::cueEnded)
    private val session: AudioSession = AudioSession(output)
    private var subscriptions: Job? = null
    private var friendsGame: String? = null

    fun friendsChanged(gameId: String?, cue: TurnCue?) {
        friendsGame = gameId
        refresh()
        if (app.navigator.mode == AppMode.Friends && cue != null) session.playCue(cue)
    }
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) focusChanged(FocusChange.Loss)
        }
    }

    override fun onResume(owner: LifecycleOwner) {
        ContextCompat.registerReceiver(
            app, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        refresh()
        session.setForeground(true)
        subscriptions = owner.lifecycleScope.launch(start = CoroutineStart.UNDISPATCHED) {
            launch {
                combine(app.navigator.nav, app.game.state, app.settings.music, app.settings.soundEffects) { _, _, _, _ -> Unit }
                    .collect { refresh() }
            }
            app.game.turnCues.collect { event ->
                refresh()
                val current = app.game.state.value as? GameUiState.Ready
                if (app.navigator.mode == AppMode.Game && current?.gameId == event.gameId) session.playCue(event.cue)
            }
        }
    }

    override fun onPause(owner: LifecycleOwner) {
        subscriptions?.cancel()
        subscriptions = null
        session.setForeground(false)
        app.unregisterReceiver(noisy)
    }

    override fun onDestroy(owner: LifecycleOwner) = output.close()

    private fun refresh() {
        val scene = audioScene(app.navigator.mode, app.game.state.value, friendsGame)
        session.update(scene, app.settings.music.value, app.settings.soundEffects.value)
    }

    private fun focusChanged(change: FocusChange) = session.focusChanged(change)
    private fun cueEnded() = session.cueEnded()
}
