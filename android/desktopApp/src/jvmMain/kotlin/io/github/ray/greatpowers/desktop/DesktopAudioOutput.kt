package io.github.ray.greatpowers.desktop

import io.github.ray.greatpowers.AmbientPlaylist
import io.github.ray.greatpowers.AudioOutput
import io.github.ray.greatpowers.MusicTrack
import io.github.ray.greatpowers.shared.ui.TurnCue
import java.nio.file.Path
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import javax.sound.sampled.LineEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal object DesktopSoundtrack {
    const val menu = "waltz_ambient_00"
    fun ambient(index: Int): String = "waltz_ambient_${(index + 1).toString().padStart(2, '0')}"
    fun cue(event: TurnCue): String = when (event) {
        TurnCue.Resolved -> "waltz_gong"
        TurnCue.Built -> "cue_build"
        TurnCue.Battle -> "cue_battle"
        TurnCue.Victory -> "cue_victory"
        TurnCue.Defeat -> "cue_defeat"
    }

    val tracks = listOf(menu) + List(AmbientPlaylist.GAMEPLAY_TRACK_COUNT, ::ambient) + TurnCue.entries.map(::cue)
}

internal interface DesktopSound : AutoCloseable {
    fun start(loop: Boolean)
    fun stop()
    suspend fun awaitEnd()
}

internal fun openDesktopSound(wav: Path): DesktopSound? {
    val clip = runCatching { AudioSystem.getClip() }.getOrNull() ?: return null
    if (runCatching { AudioSystem.getAudioInputStream(wav.toFile()).use { clip.open(it) } }.isFailure ||
        clip.frameLength <= 0
    ) {
        runCatching { clip.close() }
        return null
    }
    return object : DesktopSound {
        private val ended = CompletableDeferred<Unit>()

        init {
            clip.addLineListener { event ->
                if (event.type == LineEvent.Type.STOP && event.framePosition >= clip.frameLength) ended.complete(Unit)
            }
        }

        override fun start(loop: Boolean) {
            if (clip.isRunning) return
            runCatching { if (loop) clip.loop(Clip.LOOP_CONTINUOUSLY) else clip.start() }
                .onFailure { ended.complete(Unit) }
        }

        override fun stop() { runCatching { clip.stop() } }
        override suspend fun awaitEnd() = ended.await()
        override fun close() { runCatching { clip.close() } }
    }
}

/** Only opening and closing WAV clips use I/O threads. Playback decisions run on the UI thread. */
internal class DesktopAudioOutput(
    private val scope: CoroutineScope,
    private val open: (String) -> DesktopSound?,
    private val onCueEnd: () -> Unit,
) : AudioOutput, AutoCloseable {
    private enum class Profile { Menu, Gameplay }

    private val ui = Dispatchers.Main.immediate
    private val musicWanted = MutableStateFlow(false)
    private var profile: Profile? = null
    private var music: DesktopSound? = null
    private var musicJob: Job? = null
    private var activeCue: DesktopSound? = null
    private var cueJob: Job? = null
    private var closed = false

    override fun requestFocus(): Boolean = !closed
    override fun abandonFocus() = Unit

    override fun setMusic(track: MusicTrack?, playing: Boolean) {
        if (closed) return
        val next = when (track) {
            MusicTrack.Menu -> Profile.Menu
            MusicTrack.MapA, MusicTrack.MapB -> Profile.Gameplay
            null -> null
        }
        val changed = profile != next
        if (!changed && musicWanted.value == playing) return
        musicWanted.value = playing
        if (changed) {
            stopMusic()
            profile = next
        }
        if (!playing) {
            music?.stop()
            return
        }
        music?.start(loop = next == Profile.Menu)
        if (next != null && musicJob?.isActive != true) musicJob = scope.launch(ui) { playMusic(next) }
    }

    private suspend fun playMusic(profile: Profile) {
        if (profile == Profile.Menu) {
            playTrack(DesktopSoundtrack.menu, loop = true)
            return
        }
        val playlist = AmbientPlaylist()
        var index = playlist.start()
        while (index != null) {
            musicWanted.first { it }
            if (!playTrack(DesktopSoundtrack.ambient(index), loop = false)) playlist.markFailed(index)
            index = playlist.advance()
        }
    }

    private suspend fun playTrack(track: String, loop: Boolean): Boolean = withSound(track) { sound ->
        music = sound
        try {
            if (musicWanted.value) sound.start(loop)
            sound.awaitEnd()
        } finally {
            if (music === sound) music = null
        }
    }

    override fun playCue(cue: TurnCue): Boolean {
        if (closed) return false
        stopCue()
        cueJob = scope.launch(ui) {
            try {
                withSound(DesktopSoundtrack.cue(cue)) { sound ->
                    activeCue = sound
                    try {
                        sound.start(loop = false)
                        sound.awaitEnd()
                    } finally {
                        if (activeCue === sound) activeCue = null
                    }
                }
            } finally {
                if (isActive) onCueEnd()
            }
        }
        return true
    }

    override fun stopCue() {
        activeCue?.stop()
        activeCue = null
        cueJob?.cancel()
        cueJob = null
    }

    private fun stopMusic() {
        music?.stop()
        music = null
        musicJob?.cancel()
        musicJob = null
    }

    private suspend fun withSound(track: String, play: suspend (DesktopSound) -> Unit): Boolean =
        withContext(Dispatchers.IO) {
            val sound = open(track) ?: return@withContext false
            sound.use { withContext(ui) { play(it) } }
            true
        }

    override fun close() {
        closed = true
        stopCue()
        stopMusic()
    }
}
