package io.github.ray.greatpowers.orders

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.MotionEvent
import android.view.Window
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import io.github.ray.greatpowers.GreatPowersApplication
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.map.TestOutput
import io.github.ray.greatpowers.map.backToHome
import io.github.ray.greatpowers.shared.ui.GameUiState
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * VAL-ORD-027: while 20 consecutive Ready cycles (Submit + Advance with 6 random bots on the
 * real core) run from F-START, a watchdog posts a Runnable to the main looper every 50 ms and
 * records how late it runs. The largest delay must stay at or below 100 ms. Result in
 * `val-ord-027.txt`.
 *
 * No order is entered, so each Ready opens the confirmation card (`ready-confirm`) and the cycle
 * goes on with a real tap on End turn anyway (`btn:ready-confirm`). Two more 100 ms gates per
 * cycle: from the Ready tap to the first frame drawn with the card, and from the End turn anyway
 * tap to the first frame drawn with the busy state (the progress indicator, VAL-ORD-026).
 *
 * The test has no Compose test rule: that rule drives the app's frames from its own clock and
 * runs several of them inside one main-thread message, which is test work, not app work. Here
 * the app draws on the real Choreographer, Ready gets a real touch injected by the
 * instrumentation, and the test thread waits on the holder state, which needs no main thread.
 */
@RunWith(AndroidJUnit4::class)
class ReadyResponsivenessTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as GreatPowersApplication

    @Test
    fun mainLooperStaysResponsiveDuringTwentyReadyCycles() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val main = Handler(Looper.getMainLooper())
            val mainThread = Looper.getMainLooper().thread
            val running = AtomicBoolean(true)
            val maxDelay = AtomicLong(0)
            val samples = AtomicLong(0)
            val cycle = AtomicInteger(0)
            val hot = ConcurrentHashMap<String, Int>()
            val log = StringBuilder()
            val frames = SlowFrames()
            // This measures Submit + Advance off the main thread. Turn-animation frame time is
            // measured separately on the phone (VAL-ANIM-020), so the animation is off here.
            scenario.onActivity {
                app.settings.setAnimation(false)
                app.game.pickGuardMs = 0
                app.startGame(F_START)
            }
            try {
                waitFor(20_000, "F-START") { ready() != null && app.game.orders.value.entry != null }
                val device = UiDevice.getInstance(instrumentation)
                val button = device.wait(Until.findObject(By.res("btn:ready")), 10_000) ?: error("no Ready button")
                val at = button.visibleCenter
                // Where End turn anyway is: the card is opened once and closed before the measured cycles.
                scenario.onActivity { app.game.requestReady() }
                val confirmButton = device.wait(Until.findObject(By.res("btn:ready-confirm")), 10_000) ?: error("no End turn anyway button")
                val confirmAt = confirmButton.visibleCenter
                scenario.onActivity { app.game.cancelReady() }
                device.wait(Until.gone(By.res("ready-confirm")), 10_000)
                var maxCard = 0L
                var maxConfirm = 0L
                scenario.onActivity { frames.attach(it.window) { cycle.get() } }
                // Let the first tiles decode and the board settle: the gate is about Ready cycles.
                Thread.sleep(1_500)
                val watchdog = Thread {
                    while (running.get()) {
                        val posted = SystemClock.uptimeMillis()
                        val ran = AtomicBoolean(false)
                        main.post {
                            ran.set(true)
                            val late = SystemClock.uptimeMillis() - posted
                            maxDelay.accumulateAndGet(late) { a, b -> maxOf(a, b) }
                            samples.incrementAndGet()
                        }
                        // While a probe waits past 30 ms, sample the main thread every 5 ms and
                        // count the innermost app frames, so a failure names the work that held it.
                        while (SystemClock.uptimeMillis() - posted < 50) {
                            Thread.sleep(5)
                            if (!ran.get() && SystemClock.uptimeMillis() - posted > 30) {
                                hot.merge("cycle ${cycle.get()}: " + appFrames(mainThread), 1, Int::plus)
                            }
                        }
                    }
                }
                watchdog.start()
                val t0 = SystemClock.uptimeMillis()
                for (i in 1..20) {
                    cycle.set(i)
                    val before = ready()!!.game
                    // A touch can land before the button has drawn its enabled state; it is then
                    // ignored, so repeat it until the core call starts.
                    var cardMs = -1L
                    var confirmMs = -1L
                    val took = waitFor(60_000, "cycle $i") {
                        val now = ready()?.game
                        if (now != null && now.phase != before.phase) return@waitFor true
                        val busy = app.game.orders.value.busy
                        when {
                            busy -> Unit
                            app.game.readyConfirm.value != null -> {
                                val tapped = SystemClock.uptimeMillis()
                                tap(confirmAt.x.toFloat(), confirmAt.y.toFloat())
                                if (app.game.orders.value.busy) confirmMs = frameDrawnAfter(main) - tapped
                                else Thread.sleep(150)
                            }
                            else -> {
                                val tapped = SystemClock.uptimeMillis()
                                tap(at.x.toFloat(), at.y.toFloat())
                                if (app.game.readyConfirm.value != null) cardMs = frameDrawnAfter(main) - tapped
                                else if (!app.game.orders.value.busy) Thread.sleep(150)
                            }
                        }
                        false
                    }
                    waitFor(60_000, "cycle $i core") { !app.game.orders.value.busy }
                    // The turn results panel locks the next phase's Ready. Close it on the holder:
                    // a uiautomator query here would put accessibility work on the measured looper.
                    scenario.onActivity { app.game.dismissResults() }
                    val after = ready()!!.game
                    maxCard = maxOf(maxCard, cardMs)
                    maxConfirm = maxOf(maxConfirm, confirmMs)
                    log.append("cycle $i: ${before.phase} -> ${after.phase} in $took ms finished=${after.finished}; card ${if (cardMs < 0) "none (orders complete)" else "$cardMs ms"} after Ready, busy drawn $confirmMs ms after End turn anyway\n")
                    if (after.finished) break
                }
                running.set(false)
                watchdog.join()
                log.append("cycles took ${SystemClock.uptimeMillis() - t0} ms, watchdog samples ${samples.get()}, max main-looper delay ${maxDelay.get()} ms\n")
                log.append("max Ready tap -> card drawn $maxCard ms, max End turn anyway tap -> busy drawn $maxConfirm ms\n")
                cardGate = maxCard
                confirmGate = maxConfirm
            } finally {
                running.set(false)
                scenario.onActivity { frames.detach() }
                frames.report(log)
                hot.entries.sortedByDescending { it.value }.take(20)
                    .forEach { log.append("main thread busy ~${it.value * 5} ms in ${it.key}\n") }
                TestOutput.write("val-ord-027.txt", log.toString())
                Log.i("ReadyResponsivenessTest", log.toString())
                scenario.onActivity { app.settings.setAnimation(true) }
                scenario.backToHome()
            }
            assertTrue("main looper not sampled", samples.get() > 20)
            assertTrue("max main-looper delay ${maxDelay.get()} ms\n$log", maxDelay.get() <= 100)
            assertTrue("the card never showed\n$log", cardGate > 0)
            assertTrue("card drawn ${cardGate} ms after Ready\n$log", cardGate <= 100)
            assertTrue("busy drawn ${confirmGate} ms after End turn anyway\n$log", confirmGate in 0..100)
        }
    }

    private var cardGate = -1L
    private var confirmGate = -1L

    private fun ready() = app.game.state.value as? GameUiState.Ready

    /**
     * The time the frame after the current one starts: by then the frame that shows the state
     * changed on the main thread before this call has been drawn.
     */
    private fun frameDrawnAfter(main: Handler): Long {
        val latch = CountDownLatch(1)
        main.post { Choreographer.getInstance().postFrameCallback { Choreographer.getInstance().postFrameCallback { latch.countDown() } } }
        check(latch.await(2, TimeUnit.SECONDS)) { "no frame within 2 s" }
        return SystemClock.uptimeMillis()
    }

    private fun tap(x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        instrumentation.sendPointerSync(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0))
        instrumentation.sendPointerSync(MotionEvent.obtain(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, 0))
    }

    /** Polls [done] from the test thread every 20 ms; returns the time it took. */
    private fun waitFor(timeoutMs: Long, what: String, done: () -> Boolean): Long {
        val start = SystemClock.uptimeMillis()
        while (!done()) {
            check(SystemClock.uptimeMillis() - start < timeoutMs) { "$what: timed out after $timeoutMs ms" }
            Thread.sleep(20)
        }
        return SystemClock.uptimeMillis() - start
    }

    private fun appFrames(thread: Thread): String {
        val stack = thread.stackTrace
        val own = stack.filter { it.className.startsWith("io.github.ray.greatpowers") }
        return (own.ifEmpty { stack.toList() }).take(4)
            .joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
    }
}

/** Frame stages of every frame whose main-thread part took 40 ms or more, for a failure report. */
private class SlowFrames {
    private val thread = HandlerThread("frame-metrics").apply { start() }
    private val lines = Collections.synchronizedList(ArrayList<String>())
    private val count = AtomicInteger(0)
    private var window: Window? = null
    private var listener: Window.OnFrameMetricsAvailableListener? = null

    fun attach(window: Window, cycle: () -> Int) {
        val l = Window.OnFrameMetricsAvailableListener { _, m, _ ->
            count.incrementAndGet()
            fun ms(id: Int) = m.getMetric(id) / 1_000_000
            val main = ms(FrameMetrics.UNKNOWN_DELAY_DURATION) + ms(FrameMetrics.INPUT_HANDLING_DURATION) +
                ms(FrameMetrics.ANIMATION_DURATION) + ms(FrameMetrics.LAYOUT_MEASURE_DURATION) +
                ms(FrameMetrics.DRAW_DURATION) + ms(FrameMetrics.SYNC_DURATION)
            if (main >= 40 && lines.size < 40) {
                lines += "slow frame in cycle ${cycle()}: main $main ms (delay ${ms(FrameMetrics.UNKNOWN_DELAY_DURATION)}, " +
                    "compose ${ms(FrameMetrics.ANIMATION_DURATION)}, layout ${ms(FrameMetrics.LAYOUT_MEASURE_DURATION)}, " +
                    "draw ${ms(FrameMetrics.DRAW_DURATION)}, sync ${ms(FrameMetrics.SYNC_DURATION)}), total ${ms(FrameMetrics.TOTAL_DURATION)} ms"
            }
        }
        window.addOnFrameMetricsAvailableListener(l, Handler(thread.looper))
        this.window = window
        listener = l
    }

    fun detach() {
        listener?.let { l -> window?.let { w -> runCatching { w.removeOnFrameMetricsAvailableListener(l) } } }
        thread.quitSafely()
    }

    fun report(log: StringBuilder) {
        log.append("frames ${count.get()}\n")
        lines.toList().forEach { log.append(it).append('\n') }
    }
}
