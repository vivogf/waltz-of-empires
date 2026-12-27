package io.github.ray.greatpowers

import io.github.ray.greatpowers.shared.ui.TurnCue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Runs unchanged against the old AudioSession (which paused the loop inside playCue) and
 * fails there: the phase cue must overlay uninterrupted music.
 */
class CuePauseRegressionTest {
    private class OverlayOutput : AudioOutput {
        var focus = false
        var playing = false
        var pauses = 0
        var cue: TurnCue? = null

        override fun requestFocus(): Boolean {
            focus = true
            return true
        }

        override fun abandonFocus() {
            focus = false
        }

        override fun setMusic(track: MusicTrack?, playing: Boolean) {
            if (this.playing && !playing) pauses++
            this.playing = playing
        }

        override fun playCue(cue: TurnCue): Boolean {
            this.cue = cue
            return true
        }

        override fun stopCue() {
            cue = null
        }
    }

    @Test
    fun phaseCueNeverPausesThePlayingLoop() {
        val output = OverlayOutput()
        val session = AudioSession(output)
        session.update(AudioScene(MusicTrack.Menu), music = true, effects = true)
        session.setForeground(true)
        assertTrue("music runs before the cue", output.playing)

        session.playCue(TurnCue.Resolved)

        assertEquals("the phase cue paused the loop", 0, output.pauses)
        assertTrue("music keeps playing under the cue", output.playing)
        assertEquals(TurnCue.Resolved, output.cue)

        session.cueEnded()
        assertEquals("the cue end must not pause the loop", 0, output.pauses)
        assertTrue("music keeps playing after the cue", output.playing)
    }
}
