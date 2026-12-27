package io.github.ray.greatpowers

import io.github.ray.greatpowers.shared.ui.TurnCue
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AudioSessionTest {
    private val output = RecordingOutput()
    private val session = AudioSession(output)
    private val menu = AudioScene(MusicTrack.Menu)
    private val map = AudioScene(MusicTrack.MapA, "a")

    @Test
    fun repeatedUpdatesDoNotRestartAndHomeCancelsACue() {
        session.update(menu, true, true)
        assertFalse(output.focus)
        session.setForeground(true)
        session.setForeground(true)
        session.update(menu, true, true)
        assertEquals(listOf(MusicTrack.Menu), output.starts)
        session.update(map, true, true)
        session.playCue(TurnCue.Resolved)
        session.update(map, true, true)
        assertEquals(TurnCue.Resolved, output.cue)
        assertTrue(output.playing, "music stays on under the cue")
        session.update(menu, true, true)
        assertNull(output.cue)
        assertEquals(listOf(MusicTrack.Menu, MusicTrack.MapA, MusicTrack.Menu), output.starts)
    }

    @Test
    fun effectsOnlyTakeFocusDuringTheCueAndMutedEventsStayDropped() {
        session.setForeground(true)
        session.update(map, false, true)
        assertFalse(output.focus)
        session.playCue(TurnCue.Victory)
        assertTrue(output.focus)
        assertEquals(TurnCue.Victory, output.cue)
        output.stopCue()
        session.cueEnded()
        assertFalse(output.focus)
        session.update(map, true, false)
        session.playCue(TurnCue.Defeat)
        session.update(map, true, true)
        assertNull(output.cue)
        assertEquals(listOf(MusicTrack.MapA), output.starts)
    }

    @Test
    fun interruptionAndBackgroundResumeOnlyMusic() {
        session.update(map, true, true)
        session.setForeground(true)
        session.playCue(TurnCue.Defeat)
        assertTrue(output.playing, "cue overlays music")
        session.focusChanged(FocusChange.TemporaryLoss)
        session.playCue(TurnCue.Resolved)
        assertNull(output.cue)
        assertFalse(output.playing)
        session.focusChanged(FocusChange.Gain)
        assertTrue(output.playing)
        session.playCue(TurnCue.Resolved)
        assertTrue(output.playing, "second cue also overlays")
        session.setForeground(false)
        session.focusChanged(FocusChange.Gain)
        session.playCue(TurnCue.Victory)
        assertFalse(output.playing)
        assertFalse(output.focus)
        session.setForeground(true)
        assertTrue(output.playing)
        assertEquals(2, output.cues)
        assertNull(output.cue)
        assertEquals(listOf(MusicTrack.MapA), output.starts)
    }

    @Test
    fun deniedAndLostFocusStaySilent() {
        output.allowed = false
        session.setForeground(true)
        session.update(map, true, true)
        session.playCue(TurnCue.Resolved)
        assertFalse(output.playing)
        assertNull(output.cue)
        output.allowed = true
        session.setForeground(false)
        session.setForeground(true)
        assertTrue(output.playing)
        session.focusChanged(FocusChange.Loss)
        session.focusChanged(FocusChange.Gain)
        session.playCue(TurnCue.Victory)
        session.update(menu, true, true)
        assertFalse(output.playing)
        assertFalse(output.focus)
    }

    @Test
    fun replacementAndLiveMuteNeverMixTwoSounds() {
        session.setForeground(true)
        session.update(map, true, true)
        session.playCue(TurnCue.Resolved)
        assertTrue(output.playing, "music remains playing under Resolved")
        session.playCue(TurnCue.Victory)
        assertEquals(TurnCue.Victory, output.cue)
        assertTrue(output.playing, "music remains playing under Victory")
        session.playCue(TurnCue.Defeat)
        assertEquals(TurnCue.Defeat, output.cue)
        assertTrue(output.playing, "music remains playing under Defeat")
        session.update(map, true, false)
        assertNull(output.cue)
        assertTrue(output.playing)
        session.update(map, false, false)
        assertFalse(output.focus)
        assertFalse(output.playing)
    }

    @Test
    fun cueOverlaysWithoutPausingOrReacquiringHeldFocus() {
        session.setForeground(true)
        session.update(map, true, true)
        assertEquals(1, output.requests)
        val pauses = output.pauses
        val starts = output.starts.size

        session.playCue(TurnCue.Resolved)
        assertTrue(output.playing)
        assertEquals(TurnCue.Resolved, output.cue)
        assertEquals(1, output.requests)
        assertEquals(pauses, output.pauses)
        assertEquals(starts, output.starts.size)

        session.playCue(TurnCue.Victory)
        assertEquals(TurnCue.Victory, output.cue)
        assertEquals(1, output.requests)
        assertEquals(pauses, output.pauses)
        assertTrue(output.playing)

        session.playCue(TurnCue.Defeat)
        assertEquals(TurnCue.Defeat, output.cue)
        assertEquals(1, output.requests)
        assertEquals(pauses, output.pauses)

        output.stopCue()
        session.cueEnded()
        assertEquals(0, output.pauses)
        assertEquals(1, output.requests)
        assertTrue(output.playing)
    }

    @Test
    fun musicAndEffectsTogglesStayIndependent() {
        session.setForeground(true)
        session.update(map, true, true)
        session.playCue(TurnCue.Resolved)
        assertTrue(output.playing)

        session.update(map, false, true)
        assertFalse(output.playing)
        assertEquals(TurnCue.Resolved, output.cue)
        assertTrue(output.focus, "focus stays for the cue")
        output.stopCue()
        session.cueEnded()
        assertFalse(output.focus)

        session.update(map, true, true)
        assertTrue(output.playing)
        session.playCue(TurnCue.Victory)
        session.update(map, true, false)
        assertNull(output.cue)
        assertTrue(output.playing, "muting effects keeps music")
        session.playCue(TurnCue.Defeat)
        assertNull(output.cue)
        assertTrue(output.playing)
        session.update(map, true, true)
        assertNull(output.cue, "re-enabling effects does not replay")
        assertTrue(output.playing)
    }

    @Test
    fun focusAndBackgroundPauseAndResumeTheSameIntent() {
        session.setForeground(true)
        session.update(map, true, true)
        session.focusChanged(FocusChange.TemporaryLoss)
        session.playCue(TurnCue.Resolved)
        assertNull(output.cue)
        assertFalse(output.playing)
        session.focusChanged(FocusChange.Gain)
        assertTrue(output.playing)
        assertEquals(1, output.requests)
        assertEquals(listOf(MusicTrack.MapA), output.starts)

        session.setForeground(false)
        assertFalse(output.playing)
        assertFalse(output.focus)
        session.playCue(TurnCue.Victory)
        assertNull(output.cue)
        session.setForeground(true)
        assertTrue(output.playing)
        assertEquals(listOf(MusicTrack.MapA), output.starts)
    }

    private class RecordingOutput : AudioOutput {
        var allowed = true
        var focus = false
        var playing = false
        var requests = 0
        var pauses = 0
        val starts = mutableListOf<MusicTrack>()
        var cue: TurnCue? = null
        var cues = 0
        private var startedTrack: MusicTrack? = null

        override fun requestFocus(): Boolean {
            requests++
            check(!focus)
            focus = allowed
            return focus
        }

        override fun abandonFocus() {
            check(focus)
            focus = false
        }

        override fun setMusic(track: MusicTrack?, playing: Boolean) {
            if (playing) {
                check(focus)
                checkNotNull(track)
                if (startedTrack != track) {
                    starts += track
                    startedTrack = track
                }
            } else {
                if (this.playing) pauses++
                if (track == null) startedTrack = null
            }
            this.playing = playing
        }

        override fun playCue(cue: TurnCue): Boolean {
            check(focus && this.cue == null)
            this.cue = cue
            cues++
            return true
        }

        override fun stopCue() {
            cue = null
        }
    }
}
