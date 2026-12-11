package io.github.ray.greatpowers.map

import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.GreatPowersApplication
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.orders.F_START
import io.github.ray.greatpowers.shared.map.MapViewState
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.SelectionCameraLog
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections

/**
 * VAL-UI-033 (a), (b) on the app's own frame clock (Choreographer frames, no Compose test rule:
 * that rule's clock ignores the animator scale): F-START from the default view panned left by a
 * swipe, `lon` selected. (At the default view itself London and its targets already sit in the
 * free area, so the camera stays.)
 * At animator scale 0 the camera jumps (one trace entry); at scale 1 it glides for about 300 ms.
 * The report is `selection-camera-scale.txt`. The scale is set back to 1, also on failure.
 */
@RunWith(AndroidJUnit4::class)
class SelectionCameraScaleTest {
    private val app: GreatPowersApplication
        get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as GreatPowersApplication

    private fun scale(v: String) {
        shell("settings put global animator_duration_scale $v")
    }

    private fun shell(cmd: String): String =
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(cmd).let { fd ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).bufferedReader().use { it.readText() }
        }

    private fun waitFor(ms: Long, ok: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + ms
        while (!ok()) {
            check(SystemClock.uptimeMillis() < end) { "timed out after $ms ms" }
            Thread.sleep(20)
        }
    }

    /**
     * Pans the map a third of the screen to the left with a real swipe, so London leaves the
     * middle of the free area and the camera has to move it back.
     */
    private fun panAway() {
        val m = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics
        val w = maxOf(m.widthPixels, m.heightPixels)
        val h = minOf(m.widthPixels, m.heightPixels)
        shell("input swipe ${w / 2} ${h / 2} ${w / 6} ${h / 2} 400")
    }

    /** The camera frames of one selection of `lon` in a fresh F-START, started in [scenario]. */
    private fun selectLon(scenario: ActivityScenario<MainActivity>): List<Pair<Long, MapViewState>> {
        try {
            scenario.onActivity { app.game.pickGuardMs = 0; app.startGame(F_START) }
            waitFor(30_000) { (app.game.state.value as? GameUiState.Ready)?.game?.human == "England" && app.game.orders.value.entry != null }
            // The map lays out and the HUD settles.
            Thread.sleep(1_500)
            panAway()
            Thread.sleep(1_000)
            val trace = Collections.synchronizedList(mutableListOf<Pair<Long, MapViewState>>())
            SelectionCameraLog.trace = trace
            scenario.onActivity { app.game.select("lon") }
            waitFor(5_000) { trace.isNotEmpty() }
            var n = -1
            while (n != trace.size) {
                n = trace.size
                Thread.sleep(600)
            }
            return synchronized(trace) { trace.toList() }
        } finally {
            SelectionCameraLog.trace = null
            scenario.onActivity { do { } while (app.navigator.back()) }
        }
    }

    // Both cases run in one activity, and the scale changes while it is shown: Compose's
    // animator-scale flow keeps its last value when its last window goes away, so a scale set
    // between two activities would not reach the second one.
    @Test
    fun scaleZeroJumpsAndScaleOneGlides() {
        val log = StringBuilder()
        val failures = mutableListOf<String>()
        val animation = app.settings.animation.value
        try {
            app.settings.setAnimation(true)
            scale("1")
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val one = selectLon(scenario)
                log.append("a animator scale 1: ${one.size} frames\n")
                one.forEach { (t, v) -> log.append("  %6.1f ms zoom %.3f (%.1f, %.1f)\n".format(t / 1e6, v.zoom, v.offsetX, v.offsetY)) }
                val end = one.lastOrNull()?.first ?: 0L
                log.append("last frame at %.1f ms\n".format(end / 1e6))
                if (one.size < 5 || one.any { it.first < 0 }) failures += "scale 1: ${one.size} frames, not a glide"
                if (end / 1e6 !in 250.0..400.0) failures += "scale 1: the move ended at %.1f ms".format(end / 1e6)
                val zero = try {
                    scale("0")
                    Thread.sleep(1_000)
                    selectLon(scenario)
                } finally {
                    scale("1")
                }
                log.append("b animator scale 0: ${zero.size} entries ${zero.map { it.first }}, final ${zero.lastOrNull()?.second}\n")
                if (!(zero.size == 1 && zero.single().first == -1L)) failures += "scale 0: not one jump: ${zero.map { it.first }}"
                if (zero.lastOrNull()?.second?.zoom != one.lastOrNull()?.second?.zoom) failures += "scale 0 and 1 end at different views"
            }
        } finally {
            app.settings.setAnimation(animation)
            TestOutput.write("selection-camera-scale.txt", log.toString() + "\nfailures (${failures.size}):\n" + failures.joinToString("\n"))
            Log.i("SelectionCameraScaleTest", log.toString())
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
