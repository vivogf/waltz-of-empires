package io.github.ray.greatpowers.desktop

import io.github.ray.greatpowers.MusicTrack
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.TurnCue
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

class DesktopAudioTest {
    @Test
    fun menuLoopsAndBothMapProfilesShareOneShuffleWithoutRepeats() = checkAudio {
        val sounds = RecordingSounds()
        DesktopAudioOutput(this, sounds::open, {}).use { output ->
            output.setMusic(MusicTrack.Menu, playing = true)
            val menu = sounds.started.receive()
            assertEquals("waltz_ambient_00", menu.track)
            assertTrue(menu.loop)
            output.setMusic(MusicTrack.MapA, playing = true)
            assertFalse(menu.playing)
            val heard = mutableListOf<String>()
            repeat(4) {
                val playing = sounds.started.receive()
                assertFalse(playing.loop)
                if (it == 0) output.setMusic(MusicTrack.MapB, playing = true)
                assertTrue(playing.playing)
                heard += playing.track
                playing.end.complete(Unit)
            }
            val nextCycle = sounds.started.receive()
            assertEquals(DesktopSoundtrack.tracks.drop(1).take(4).toSet(), heard.toSet())
            assertTrue(nextCycle.track != heard.last())
            assertEquals(10, DesktopSoundtrack.tracks.distinct().size)
            assertEquals("cue_build", DesktopSoundtrack.cue(TurnCue.Built))
            assertEquals("cue_battle", DesktopSoundtrack.cue(TurnCue.Battle))
        }
    }

    @Test
    fun lobbyNavigationAndMinimizingNeverReplayCuesOrRestartTheSameTrack() = checkAudio {
        val nav = AppNavigator(AppMode.Friends)
        val settings = MemoryAppSettings()
        val engine = SidecarEngine(Path.of("unused-core"))
        val game = GameStateHolder(GameRepository(engine), this, settings = settings)
        val sounds = RecordingSounds()
        try {
            DesktopAudioSession(this, nav, game, settings, sounds::open).use { audio ->
                audio.setForeground(true)
                assertEquals(DesktopSoundtrack.menu, sounds.started.receive().track)
                audio.friendsChanged("first", null)
                val ambience = sounds.started.receive()
                assertTrue(ambience.track.startsWith("waltz_ambient_") && ambience.track != DesktopSoundtrack.menu)
                audio.friendsChanged("first", null)
                audio.friendsChanged("first", TurnCue.Resolved)
                val gong = sounds.started.receive()
                assertEquals("waltz_gong", gong.track)
                assertTrue(ambience.playing)

                audio.friendsChanged("second", null)
                assertFalse(gong.playing)
                assertTrue(ambience.playing)
                audio.friendsChanged("second", TurnCue.Victory)
                val victory = sounds.started.receive()
                assertEquals("cue_victory", victory.track)
                audio.setForeground(false)
                assertFalse(victory.playing)
                assertFalse(ambience.playing)
                audio.friendsChanged("second", TurnCue.Defeat)
                audio.setForeground(true)
                assertTrue(sounds.started.receive() === ambience)

                audio.friendsChanged(null, null)
                val lobby = sounds.started.receive()
                assertEquals(DesktopSoundtrack.menu, lobby.track)
                assertFalse(ambience.playing)
                nav.setMode(AppMode.Home)
                audio.friendsChanged("stale", TurnCue.Defeat)
                audio.close()
                assertFalse(lobby.playing)
                assertNull(withTimeoutOrNull(200) { sounds.started.receive() })
            }
        } finally {
            engine.close()
        }
    }

    @Test
    fun closingDuringAnOpenDisposesTheClipBeforeItCanPlay() = checkAudio {
        val entered = CompletableDeferred<Unit>()
        val allowOpen = CountDownLatch(1)
        val sounds = RecordingSounds()
        val pending = sounds.open("cue_defeat")
        DesktopAudioOutput(this, {
            entered.complete(Unit)
            check(allowOpen.await(5, TimeUnit.SECONDS))
            pending
        }, {}).use { output ->
            try {
                assertTrue(output.playCue(TurnCue.Defeat))
                entered.await()
                output.close()
                assertFalse(output.playCue(TurnCue.Victory))
            } finally {
                allowOpen.countDown()
            }
            pending.closed.await()
            assertFalse(pending.playing)
            assertNull(sounds.started.tryReceive().getOrNull())
        }
    }

    private fun checkAudio(block: suspend CoroutineScope.() -> Unit) = runBlocking {
        withContext(Dispatchers.Main.immediate) { withTimeout(10_000, block) }
    }

    private class RecordingSounds {
        val started = Channel<Sound>(Channel.UNLIMITED)
        fun open(track: String) = Sound(track, started)
    }

    private class Sound(val track: String, private val started: Channel<Sound>) : DesktopSound {
        val end = CompletableDeferred<Unit>()
        val closed = CompletableDeferred<Unit>()
        var playing = false
            private set
        var loop = false
            private set

        override fun start(loop: Boolean) {
            check(!closed.isCompleted)
            this.loop = loop
            playing = true
            check(started.trySend(this).isSuccess)
        }

        override fun stop() {
            playing = false
        }

        override suspend fun awaitEnd() = end.await()

        override fun close() {
            playing = false
            closed.complete(Unit)
        }
    }
}
