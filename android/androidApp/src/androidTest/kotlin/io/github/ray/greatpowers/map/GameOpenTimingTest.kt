package io.github.ray.greatpowers.map

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import io.github.ray.greatpowers.MainActivity
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * The game open on the real app, three times in one process: the first open builds the grain
 * tile of the table around the game map (once per process), the next two reuse it. Each open goes
 * Home → New game → classical, England, normal → a real tap on Start, and records the time from
 * that tap to an enabled Ready (polled every 10 ms), the longest main-thread stall (a probe posted
 * every 16 ms) and the frames longer than 700 ms (FrameMetrics). Reported only, in
 * `game-open-timing.txt`: an emulator number is not a gate.
 */
@RunWith(AndroidJUnit4::class)
class GameOpenTimingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun openAClassicalGameThreeTimes() {
        val device = UiDevice.getInstance(instrumentation)
        val log = StringBuilder("open: tap Start -> Ready enabled (ms), longest main-thread stall (ms), frames > 700 ms, frames > 16 ms\n")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            try {
                for (i in 1..3) {
                    check(device.wait(Until.hasObject(By.res("btn:new-game")), 30_000) == true) { "open $i: no Home" }
                    device.findObject(By.res("btn:new-game")).click()
                    for (tag in listOf("variant:classical", "power:England", "level:normal")) {
                        check(device.wait(Until.hasObject(By.res(tag)), 10_000) == true) { "open $i: no $tag" }
                        device.findObject(By.res(tag)).click()
                    }
                    check(device.wait(Until.hasObject(By.res("btn:start").enabled(true)), 10_000) == true) { "open $i: Start not enabled" }
                    val start = device.findObject(By.res("btn:start"))
                    val stall = Stalls()
                    val frames = SlowFrames()
                    scenario.onActivity { frames.attach(it.window) }
                    stall.start()
                    val t0 = SystemClock.uptimeMillis()
                    start.click()
                    var ms = -1L
                    while (SystemClock.uptimeMillis() - t0 < 60_000) {
                        if (device.hasObject(By.res("btn:ready").enabled(true))) {
                            ms = SystemClock.uptimeMillis() - t0
                            break
                        }
                        Thread.sleep(10)
                    }
                    // The first frames of the map after Ready (tiles, names) belong to the open too.
                    Thread.sleep(2_000)
                    stall.stop()
                    scenario.onActivity { frames.detach(it.window) }
                    log.append("open $i: $ms ms, stall ${stall.max.get()} ms, frames > 700 ms ${frames.frozen.get()}, frames > 16 ms ${frames.slow.get()} of ${frames.all.get()}\n")
                    check(ms >= 0) { "open $i: Ready did not become enabled" }
                    scenario.backToHome()
                }
            } finally {
                TestOutput.write("game-open-timing.txt", log.toString())
                android.util.Log.i("GameOpenTimingTest", log.toString())
            }
        }
    }

    /** Posts a probe to the main looper every 16 ms and keeps the longest delay before one ran. */
    private class Stalls {
        val max = AtomicLong(0)
        private val running = AtomicBoolean(true)
        private val main = Handler(Looper.getMainLooper())
        private val thread = Thread {
            while (running.get()) {
                val posted = SystemClock.uptimeMillis()
                main.post { max.accumulateAndGet(SystemClock.uptimeMillis() - posted) { a, b -> maxOf(a, b) } }
                Thread.sleep(16)
            }
        }

        fun start() = thread.start()

        fun stop() {
            running.set(false)
            thread.join()
        }
    }

    /** Counts the window's frames, those longer than 16 ms and those longer than 700 ms. */
    private class SlowFrames {
        val all = AtomicInteger(0)
        val slow = AtomicInteger(0)
        val frozen = AtomicInteger(0)
        private val handler = Handler(HandlerThread("open-frames").apply { start() }.looper)
        private val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            val ms = metrics.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000
            all.incrementAndGet()
            if (ms > 16) slow.incrementAndGet()
            if (ms > 700) frozen.incrementAndGet()
        }

        fun attach(window: Window) = window.addOnFrameMetricsAvailableListener(listener, handler)

        fun detach(window: Window) = window.removeOnFrameMetricsAvailableListener(listener)
    }
}
