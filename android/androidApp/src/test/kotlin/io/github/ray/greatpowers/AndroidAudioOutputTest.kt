package io.github.ray.greatpowers

import io.github.ray.greatpowers.shared.ui.TurnCue
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val trackCount = AmbientPlaylist.GAMEPLAY_TRACK_COUNT
private val soundtrackIds = listOf(
    "waltz_ambient_00", "waltz_ambient_01", "waltz_ambient_02", "waltz_ambient_03", "waltz_ambient_04",
    "waltz_gong", "cue_build", "cue_battle", "cue_victory", "cue_defeat",
).mapIndexed { index, name -> name to index + 1 }.toMap()

class AndroidAudioOutputTest {
    private class FakePlatform(private val resources: Map<String, Int> = soundtrackIds) : AudioPlatform {
        override val debug: Boolean = true
        val events = mutableListOf<String>()
        val openedResources = mutableListOf<Int>()
        val players = mutableListOf<FakePlayer>()
        val logs = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        var opens = 0
        var failOpens = 0
        var failPrepares = 0
        var failStarts = 0
        var focusRequests = 0
        var focusAbandons = 0
        private var nextId = 0

        override fun rawResourceId(name: String): Int = resources[name] ?: 0

        override fun newPlayer(raw: Int): AudioPlayer {
            opens++
            openedResources += raw
            events += "open:$opens"
            if (failOpens > 0) {
                failOpens--
                throw IllegalStateException("open failed")
            }
            return FakePlayer(nextId++, events, this).also { players += it }
        }

        override fun logDebug(message: String) {
            logs += message
        }

        override fun logWarn(message: String, error: Throwable?) {
            warnings += message
        }

        override fun requestFocus(onFocusChange: (FocusChange) -> Unit): Boolean {
            focusRequests++
            return true
        }

        override fun abandonFocus() {
            focusAbandons++
        }
    }

    private class FakePlayer(
        val id: Int,
        private val events: MutableList<String>,
        private val platform: FakePlatform,
    ) : AudioPlayer {
        var preparedListener: (() -> Unit)? = null
        var completionListener: (() -> Unit)? = null
        var errorListener: ((Int, Int) -> Boolean)? = null
        var next: AudioPlayer? = null
        var nextCalls = 0
        var starts = 0
        var pauses = 0
        var prepareCalls = 0
        var released = false
        var playing = false
        var loop = false
        var volumeLevel = 0f
        override var duration: Int = 1000
        override var currentPosition: Int = 0

        override fun setLooping(loop: Boolean) {
            this.loop = loop
        }

        override fun setVolume(volume: Float) {
            this.volumeLevel = volume
        }

        override fun setOnPreparedListener(listener: (() -> Unit)?) {
            preparedListener = listener
        }

        override fun setOnCompletionListener(listener: (() -> Unit)?) {
            completionListener = listener
        }

        override fun setOnErrorListener(listener: ((Int, Int) -> Boolean)?) {
            errorListener = listener
        }

        override fun prepareAsync() {
            prepareCalls++
            events += "p$id.prepare"
            if (platform.failPrepares > 0) {
                platform.failPrepares--
                throw IllegalStateException("prepare failed")
            }
        }

        override fun start() {
            if (platform.failStarts > 0) {
                platform.failStarts--
                events += "p$id.start-fail"
                throw IllegalStateException("start failed")
            }
            starts++
            playing = true
            events += "p$id.start"
        }

        override fun pause() {
            pauses++
            playing = false
            events += "p$id.pause"
        }

        override fun isPlaying(): Boolean = playing

        override fun setNextMediaPlayer(next: AudioPlayer?) {
            nextCalls++
            this.next = next
            events += "p$id.link=${(next as? FakePlayer)?.id ?: "null"}"
        }

        override fun release() {
            released = true
            playing = false
            events += "p$id.release"
        }

        fun prepare() {
            preparedListener?.invoke()
        }

        fun complete() {
            completionListener?.invoke()
        }

        fun fail() {
            errorListener?.invoke(1, -1004)
        }
    }

    private fun output(platform: FakePlatform) =
        AndroidAudioOutput({ _: FocusChange -> }, {}, platform)

    @Test
    fun absentOrIncompleteSoundtrackDoesNotOpenPlayersOrRequestFocus() {
        for (resources in listOf(emptyMap<String, Int>(), soundtrackIds - "cue_defeat")) {
            val platform = FakePlatform(resources)
            val out = output(platform)

            assertFalse(out.requestFocus())
            out.setMusic(MusicTrack.Menu, true)
            out.setMusic(MusicTrack.MapA, true)
            for (cue in TurnCue.entries) assertFalse(out.playCue(cue))
            out.close()

            assertEquals(0, platform.opens)
            assertEquals(0, platform.focusRequests)
            assertEquals(0, platform.focusAbandons)
            assertTrue(platform.warnings.isEmpty())
        }
    }

    @Test
    fun completeSoundtrackUsesTheOriginalNamesForMenuAndTurnCues() {
        val platform = FakePlatform()
        val out = output(platform)
        out.setMusic(MusicTrack.Menu, true)
        val cueNames = mapOf(
            TurnCue.Resolved to "waltz_gong",
            TurnCue.Built to "cue_build",
            TurnCue.Battle to "cue_battle",
            TurnCue.Victory to "cue_victory",
            TurnCue.Defeat to "cue_defeat",
        )
        for (cue in cueNames.keys) assertTrue(out.playCue(cue))

        val expectedResources = (listOf("waltz_ambient_00") + cueNames.values).map(soundtrackIds::getValue)
        assertEquals(expectedResources, platform.openedResources)
        out.close()
    }

    @Test
    fun pausingAtTheTrackBoundaryRetainsAndReattachesTheSuccessorBeforeResuming() {
        val platform = FakePlatform()
        val out = output(platform)
        out.setMusic(MusicTrack.MapA, true)
        val current = platform.players.single()
        current.prepare()
        val successor = platform.players[1]
        successor.prepare()
        assertSame(successor, current.next)
        assertEquals(1, current.starts)
        assertEquals(0, successor.starts)

        current.currentPosition = current.duration - 50
        out.setMusic(MusicTrack.MapA, false)

        assertFalse(current.released, "pausing must keep the current track")
        assertFalse(successor.released, "pausing must keep the prepared successor")
        assertFalse(current.playing)
        assertFalse(successor.playing)
        assertNull(current.next, "the native chain is disarmed while paused")
        assertEquals(2, platform.players.size)
        assertEquals(1, successor.prepareCalls, "the retained successor is not recreated")

        val beforeResume = platform.events.size
        out.setMusic(MusicTrack.MapA, true)

        assertTrue(current.playing)
        assertFalse(successor.playing)
        assertFalse(successor.released)
        assertSame(successor, current.next)
        assertEquals(2, platform.players.size)
        val resumeEvents = platform.events.drop(beforeResume)
        val reattach = resumeEvents.indexOf("p0.link=1")
        val resume = resumeEvents.indexOf("p0.start")
        assertTrue(reattach >= 0, "successor reattached on resume: $resumeEvents")
        assertTrue(resume > reattach, "successor reattached before current resumes: $resumeEvents")

        current.playing = false
        current.complete()
        assertTrue(current.released)
        assertTrue(successor.playing, "the retained successor follows the finished track in order")
        assertEquals(3, platform.players.size)
    }

    @Test
    fun successorPreparedWhilePausedStaysPreparedWithoutLinkingOrStarting() {
        val platform = FakePlatform()
        val out = output(platform)
        out.setMusic(MusicTrack.MapA, true)
        val current = platform.players[0]
        current.prepare()
        val successor = platform.players[1]

        out.setMusic(MusicTrack.MapA, false)
        val beforePrepare = platform.events.size
        successor.prepare()

        assertEquals(beforePrepare, platform.events.size)
        assertNull(current.next)
        assertFalse(current.playing)
        assertFalse(successor.playing)
        assertFalse(successor.released)
        assertEquals(2, platform.players.size)

        out.setMusic(MusicTrack.MapA, true)
        assertSame(successor, current.next)
        assertTrue(current.playing)
        assertFalse(successor.playing)
        val resumeEvents = platform.events.drop(beforePrepare)
        assertTrue(resumeEvents.indexOf("p0.link=1") in 0 until resumeEvents.indexOf("p0.start"))
        assertEquals(2, platform.players.size)
    }

    @Test
    fun pausingWithAnAlreadyAutostartedSuccessorSilencesItWithoutLeakingSound() {
        val platform = FakePlatform()
        val out = output(platform)
        out.setMusic(MusicTrack.MapA, true)
        val current = platform.players[0]
        current.prepare()
        val successor = platform.players[1]
        successor.prepare()
        assertSame(successor, current.next)

        current.currentPosition = current.duration
        current.playing = false
        successor.playing = true
        out.setMusic(MusicTrack.MapA, false)

        assertTrue(current.released)
        assertFalse(successor.released)
        assertFalse(successor.playing, "an autostarted successor must not leak sound while paused")

        out.setMusic(MusicTrack.MapA, true)
        assertTrue(successor.playing)
        assertFalse(current.playing)
    }

    @Test
    fun musicOffSceneChangeAndCloseReleaseRetainedTracks() {
        val platform = FakePlatform()
        val out = output(platform)
        out.setMusic(MusicTrack.MapA, true)
        val current = platform.players[0]
        current.prepare()
        val successor = platform.players[1]
        successor.prepare()
        out.setMusic(MusicTrack.MapA, false)
        assertFalse(current.released)
        assertFalse(successor.released)

        out.setMusic(null, false)
        assertTrue(current.released)
        assertTrue(successor.released)

        out.setMusic(MusicTrack.MapA, true)
        val nextCurrent = platform.players[2]
        nextCurrent.prepare()
        val nextSuccessor = platform.players[3]
        nextSuccessor.prepare()
        out.setMusic(MusicTrack.Menu, true)
        assertTrue(nextCurrent.released)
        assertTrue(nextSuccessor.released)

        val menu = platform.players.last()
        menu.prepare()
        assertTrue(menu.loop)
        assertTrue(out.requestFocus())
        assertEquals(1, platform.focusRequests)
        out.close()
        assertTrue(menu.released)
        assertEquals(1, platform.focusAbandons)
    }

    @Test
    fun menuSynchronousOpenFailureIsRetriedOnce() {
        val platform = FakePlatform()
        platform.failOpens = 1
        val out = output(platform)
        out.setMusic(MusicTrack.Menu, true)

        assertEquals(2, platform.opens)
        val player = platform.players.single()
        assertFalse(player.released)
        assertEquals(1, player.prepareCalls)
        player.prepare()
        assertTrue(player.playing)
        assertTrue(platform.logs.contains("track start menu"))
    }

    @Test
    fun menuSynchronousPrepareFailureIsRetriedOnce() {
        val platform = FakePlatform()
        platform.failPrepares = 1
        val out = output(platform)
        out.setMusic(MusicTrack.Menu, true)

        assertEquals(2, platform.opens)
        assertEquals(2, platform.players.size)
        val failed = platform.players[0]
        val retried = platform.players[1]
        assertTrue(failed.released)
        assertFalse(retried.released)
        assertEquals(1, retried.prepareCalls)
        retried.prepare()
        assertTrue(retried.playing)
    }

    @Test
    fun menuAsyncErrorRetriesOnceAndStaleCallbacksHaveNoEffect() {
        val platform = FakePlatform()
        val out = output(platform)
        out.setMusic(MusicTrack.Menu, true)
        val first = platform.players.single()
        val staleError = first.errorListener

        first.fail()
        assertTrue(first.released)
        assertEquals(2, platform.opens)
        val second = platform.players[1]
        assertFalse(second.released)
        assertEquals(1, second.prepareCalls)

        staleError?.invoke(1, -1004)
        assertEquals(2, platform.opens)
        assertFalse(second.released)

        second.fail()
        assertTrue(second.released)
        assertEquals(2, platform.opens)
        out.setMusic(MusicTrack.Menu, true)
        assertEquals(2, platform.opens, "the same intent must not retry forever")

        out.setMusic(MusicTrack.Menu, false)
        out.setMusic(MusicTrack.Menu, true)
        assertEquals(3, platform.opens, "a fresh intent permits a new attempt")
    }

    @Test
    fun completionBeforeSuccessorPreparesPromotesItWithoutReopening() {
        val platform = FakePlatform()
        val out = output(platform)
        out.setMusic(MusicTrack.MapA, true)
        val current = platform.players[0]
        current.prepare()
        val pending = platform.players[1]
        assertEquals(1, pending.prepareCalls)

        current.complete()

        assertTrue(current.released)
        assertFalse(pending.released, "the preparing successor must be promoted, not released")
        assertEquals(2, platform.players.size, "the pending player must not be reopened")
        assertEquals(1, pending.prepareCalls, "the pending prepare must not be repeated")
        assertEquals(0, pending.starts, "an unprepared slot cannot start yet")

        pending.prepare()

        assertFalse(pending.released)
        assertTrue(pending.playing, "the promoted slot starts once prepared")
        assertEquals(1, pending.starts)
        assertEquals(3, platform.players.size, "preparing the promoted slot reserves one successor")
        assertEquals(0, platform.players[2].starts)
        assertEquals(1, platform.players[2].prepareCalls)
    }

    @Test
    fun completionBeforeSuccessorPreparesWhilePausedStaysSilentUntilResume() {
        val platform = FakePlatform()
        val out = output(platform)
        out.setMusic(MusicTrack.MapA, true)
        val current = platform.players[0]
        current.prepare()
        val pending = platform.players[1]

        out.setMusic(MusicTrack.MapA, false)
        current.complete()

        assertTrue(current.released)
        assertFalse(pending.released)
        assertEquals(2, platform.players.size)

        pending.prepare()

        assertFalse(pending.playing, "a prepared replacement must stay silent while paused")
        assertEquals(0, pending.starts)
        assertEquals(2, platform.players.size, "paused preparation must not reserve another next")

        out.setMusic(MusicTrack.MapA, true)

        assertTrue(pending.playing)
        assertEquals(1, pending.starts)
        assertEquals(3, platform.players.size, "resume reserves one successor")
    }

    @Test
    fun menuStartThrowReleasesThePlayerAndRetriesOnce() {
        val platform = FakePlatform()
        platform.failStarts = 1
        val out = output(platform)
        out.setMusic(MusicTrack.Menu, true)
        val first = platform.players.single()

        first.prepare()

        assertTrue(first.released)
        assertFalse(first.playing)
        assertEquals(2, platform.opens)
        val retried = platform.players[1]
        assertFalse(retried.released)
        assertEquals(1, retried.prepareCalls)
        assertEquals(0, retried.starts)

        retried.prepare()

        assertTrue(retried.playing)
        assertEquals(1, retried.starts)
        assertTrue(platform.warnings.any { it.contains("Cannot start menu") })
    }

    @Test
    fun repeatedMenuStartThrowsExhaustAfterTwoOpensWithoutCallbacksOrLooping() {
        val platform = FakePlatform()
        platform.failStarts = 10
        val out = output(platform)
        out.setMusic(MusicTrack.Menu, true)
        val first = platform.players[0]

        first.prepare()

        assertTrue(first.released)
        assertEquals(2, platform.opens)
        val second = platform.players[1]
        assertFalse(second.released)

        second.prepare()

        assertTrue(second.released)
        assertEquals(2, platform.opens)
        assertTrue(platform.players.all { it.released })
        assertTrue(platform.players.all { it.starts == 0 })
        assertNull(first.completionListener)
        assertNull(second.completionListener)
        assertNull(second.errorListener)

        out.setMusic(MusicTrack.Menu, true)
        assertEquals(2, platform.opens, "the exhausted intent must not loop")
    }

    @Test
    fun gameplayStartThrowAdvancesAndKeepsThePreparedSuccessor() {
        val platform = FakePlatform()
        val out = output(platform)
        out.setMusic(MusicTrack.MapA, true)
        val current = platform.players[0]
        current.prepare()
        val successor = platform.players[1]
        successor.prepare()
        assertSame(successor, current.next)

        out.setMusic(MusicTrack.MapA, false)
        platform.failStarts = 1
        out.setMusic(MusicTrack.MapA, true)

        assertTrue(current.released)
        assertFalse(current.playing)
        assertFalse(successor.released, "the prepared successor must be retained")
        assertTrue(successor.playing, "the prepared successor replaces the failed track")
        assertEquals(1, successor.starts)
        assertEquals(1, successor.prepareCalls)
        assertEquals(3, platform.players.size, "one fresh successor is reserved after promotion")
        val nextSuccessor = platform.players[2]
        assertFalse(nextSuccessor.released)
        assertEquals(0, nextSuccessor.starts)
        assertEquals(1, nextSuccessor.prepareCalls)
    }

    @Test
    fun persistentMenuOpenFailureStopsAfterOneRetryUntilFreshIntentOrScene() {
        val platform = FakePlatform()
        platform.failOpens = 100
        val out = output(platform)
        out.setMusic(MusicTrack.Menu, true)

        assertEquals(2, platform.opens)
        assertTrue(platform.players.isEmpty())
        out.setMusic(MusicTrack.Menu, true)
        assertEquals(2, platform.opens, "repeating the same intent must not loop")

        out.setMusic(MusicTrack.Menu, false)
        out.setMusic(MusicTrack.Menu, true)
        assertEquals(4, platform.opens, "a fresh intent retries at most once again")

        platform.failOpens = 0
        out.setMusic(MusicTrack.MapA, true)
        val gameplay = platform.players.single()
        gameplay.prepare()
        val afterGameplay = platform.opens
        out.setMusic(MusicTrack.MapA, false)
        out.setMusic(MusicTrack.Menu, true)
        assertTrue(platform.opens > afterGameplay, "a fresh scene can load the menu again")
        val menu = platform.players.last()
        assertFalse(menu.released)
        menu.prepare()
        assertTrue(menu.playing)
    }

    private class SessionHarness {
        val platform = FakePlatform()
        private var audioSession: AudioSession? = null
        val output = AndroidAudioOutput(
            { change -> audioSession?.focusChanged(change) },
            {},
            platform,
        )
        val session = AudioSession(output).also { audioSession = it }
        val gameScene = AudioScene(MusicTrack.MapA, "game")

        fun startGameplay() {
            session.update(gameScene, music = true, effects = true)
            session.setForeground(true)
        }

        fun exhaustGameplayStarts() {
            platform.failStarts = trackCount
            repeat(trackCount) { platform.players.last().prepare() }
        }
    }

    @Test
    fun audioSessionMusicToggleRecoversAfterAllGameplayTracksFail() {
        val h = SessionHarness()
        h.startGameplay()
        assertEquals(1, h.platform.opens)
        h.exhaustGameplayStarts()
        assertEquals(trackCount, h.platform.opens)
        assertTrue(h.platform.players.all { it.released })

        h.session.update(h.gameScene, music = true, effects = false)
        h.session.update(h.gameScene, music = true, effects = true)
        assertEquals(trackCount, h.platform.opens, "ordinary updates must not reopen an exhausted cycle")

        h.session.update(h.gameScene, music = false, effects = true)
        assertEquals(trackCount, h.platform.opens)
        h.session.update(h.gameScene, music = true, effects = true)
        assertEquals(trackCount + 1, h.platform.opens, "a fresh music intent opens a new cycle")
        val recovered = h.platform.players.last()
        assertFalse(recovered.released)
        assertEquals(1, recovered.prepareCalls)
        assertEquals(0.40f, recovered.volumeLevel)
        recovered.prepare()
        assertTrue(recovered.playing)
        assertEquals(1, recovered.starts)
    }

    @Test
    fun audioSessionTemporaryFocusGainRecoversAfterAllGameplayTracksFail() {
        val h = SessionHarness()
        h.startGameplay()
        h.exhaustGameplayStarts()
        assertEquals(trackCount, h.platform.opens)
        h.session.update(h.gameScene, music = true, effects = false)
        h.session.update(h.gameScene, music = true, effects = true)
        assertEquals(trackCount, h.platform.opens)

        h.session.focusChanged(FocusChange.TemporaryLoss)
        assertEquals(trackCount, h.platform.opens)
        h.session.focusChanged(FocusChange.Gain)
        assertEquals(trackCount + 1, h.platform.opens, "focus gain opens one recovery cycle")
        val recovered = h.platform.players.last()
        assertFalse(recovered.released)
        assertEquals(1, recovered.prepareCalls)
        assertEquals(0.40f, recovered.volumeLevel)
        recovered.prepare()
        assertTrue(recovered.playing)
        assertEquals(1, recovered.starts)
        assertEquals(trackCount + 2, h.platform.opens)

        h.session.focusChanged(FocusChange.Gain)
        assertEquals(trackCount + 2, h.platform.opens, "repeated gain while playing must not retry")
    }

    @Test
    fun audioSessionForegroundResumeRecoversAfterAllGameplayTracksFail() {
        val h = SessionHarness()
        h.startGameplay()
        h.exhaustGameplayStarts()
        assertEquals(trackCount, h.platform.opens)
        h.session.update(h.gameScene, music = true, effects = false)
        h.session.update(h.gameScene, music = true, effects = true)
        assertEquals(trackCount, h.platform.opens)

        h.session.setForeground(false)
        assertEquals(trackCount, h.platform.opens)
        h.session.setForeground(true)
        assertEquals(trackCount + 1, h.platform.opens, "returning to the foreground opens one recovery cycle")
        val recovered = h.platform.players.last()
        assertFalse(recovered.released)
        assertEquals(1, recovered.prepareCalls)
        assertEquals(0.40f, recovered.volumeLevel)
        recovered.prepare()
        assertTrue(recovered.playing)
        assertEquals(1, recovered.starts)
        assertEquals(trackCount + 2, h.platform.opens)

        h.session.setForeground(true)
        assertEquals(trackCount + 2, h.platform.opens, "repeated foreground intent must not retry")
    }

    @Test
    fun exhaustedGameplayRecoveryPersistentFailureCappedAtPlaylistSize() {
        val h = SessionHarness()
        h.startGameplay()
        h.exhaustGameplayStarts()
        assertEquals(trackCount, h.platform.opens)
        assertTrue(h.platform.players.all { it.released })

        h.session.focusChanged(FocusChange.TemporaryLoss)
        h.platform.failStarts = trackCount
        h.session.focusChanged(FocusChange.Gain)
        assertEquals(trackCount + 1, h.platform.opens, "recovery opens one first track")
        repeat(trackCount) { h.platform.players.last().prepare() }
        assertEquals(2 * trackCount, h.platform.opens, "one recovery cycle attempts at most one playlist")
        assertTrue(h.platform.players.all { it.released })
        assertTrue(h.platform.players.all { it.starts == 0 })

        h.session.update(h.gameScene, music = true, effects = false)
        h.session.update(h.gameScene, music = true, effects = true)
        assertEquals(2 * trackCount, h.platform.opens, "ordinary updates do not start another cycle")

        h.session.setForeground(false)
        h.platform.failStarts = trackCount
        h.session.setForeground(true)
        assertEquals(2 * trackCount + 1, h.platform.opens, "the next cycle opens one first track")
        repeat(trackCount) { h.platform.players.last().prepare() }
        assertEquals(3 * trackCount, h.platform.opens, "each cycle is bounded to one pass")
        assertTrue(h.platform.players.all { it.released })
        assertTrue(h.platform.players.all { it.starts == 0 })
    }
}
