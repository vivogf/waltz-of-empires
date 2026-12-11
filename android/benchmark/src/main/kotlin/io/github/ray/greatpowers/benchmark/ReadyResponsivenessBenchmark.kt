package io.github.ray.greatpowers.benchmark

import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Ready responsiveness on the release app (VAL-UI-042, VAL-ORD-026/027 timing, VAL-UI-018 a):
 * how long after an injected tap the app shows the Ready confirmation card or the Ready progress
 * state. Each run starts the app afresh with the launch extra `seed` ([SEED]) and opens a new
 * classical England game (F-START, easy bots).
 *
 * - Complete orders: Hold for lon, edi and lvp through the order arc, then Ready; measured is the
 *   Ready tap to the progress state (`ready-progress`). [COMPLETE_TURNS] turns.
 * - Incomplete orders: a second new game; [CYCLES] cycles of Ready with no orders (measured: tap
 *   to `ready-confirm`), then End turn anyway (`btn:ready-confirm`; measured: tap to
 *   `ready-progress`), then Skip and the next phase.
 *
 * Timing: the latency is from the injected ACTION_UP (the click) to the end of the
 * first frame whose IntendedVsync is at or after it, from `dumpsys gfxinfo framestats`
 * (CLOCK_MONOTONIC, the clock of System.nanoTime). The click handler sets the card or the busy
 * state, so that frame is the first one that shows it; the driver then checks on screen which
 * state the tap led to. framestats keeps 120 frames, so it is read right after the tap until the
 * frame is in it (gfxinfo reset at each cycle start).
 * Every cycle also writes the full gfxinfo histogram (frames > 700 ms). Output:
 * `ready-responsiveness.json`, `ready-<run>-<cycle>-<step>-framestats.txt`.
 * Arguments: `runs` (default 3), `cycles` (default 20), `complete` (default 3), and `app`
 * (required): the app id to drive, such as a measurement build installed beside the real app.
 */
@RunWith(AndroidJUnit4::class)
class ReadyResponsivenessBenchmark {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val dir = checkNotNull(BenchmarkUi.outputDir())
    private val log = JSONObject()
    // No default: the driver force-stops the app and starts new games in it, so it must never pick
    // the installed real app by itself.
    private val pkg = requireNotNull(InstrumentationRegistry.getArguments().getString("app")) {
        "pass -e app <app id>, e.g. -e app $PACKAGE.measure; the driver has no default app"
    }

    @Test
    fun readyResponsiveness() {
        val args = InstrumentationRegistry.getArguments()
        val runs = args.getString("runs")?.toIntOrNull() ?: RUNS
        val cycles = args.getString("cycles")?.toIntOrNull() ?: CYCLES
        val complete = args.getString("complete")?.toIntOrNull() ?: COMPLETE_TURNS
        val runLog = JSONArray()
        log.put("method", "latency = end (max of FrameCompleted, SwapBuffersCompleted) of the first frame with IntendedVsync >= the injected ACTION_UP, minus that ACTION_UP (System.nanoTime, CLOCK_MONOTONIC), from dumpsys gfxinfo framestats read right after the tap; the state shown is checked on screen afterwards")
            .put("seed", SEED).put("package", pkg).put("runs", runLog)
        try {
            repeat(runs) { run ->
                val r = JSONObject().put("run", run)
                runLog.put(r)
                r.put("complete", completeOrders(run, complete))
                save()
                r.put("incomplete", incompleteOrders(run, cycles))
                save()
            }
        } finally {
            save()
        }
    }

    private fun save() = File(dir, "ready-responsiveness.json").writeText(log.toString(1))

    private fun newGame() {
        device.executeShellCommand("am force-stop $pkg")
        Thread.sleep(500)
        instrumentation.context.startActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(pkg, "${BenchmarkUi.NAMESPACE}.MainActivity")
                .putExtra("seed", SEED)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        BenchmarkUi.dismissImmersiveNotice(device)
        BenchmarkUi.startNewGame(device, "classical", "England", "easy")
        BenchmarkUi.waitGame(device)
        check(phase().contains("1901")) { "new game is not in 1901: ${phase()}" }
        settle()
    }

    /** Ready with every order entered: tap to progress state, [turns] turns. */
    private fun completeOrders(run: Int, turns: Int): JSONArray {
        newGame()
        val out = JSONArray()
        repeat(turns) { turn ->
            for (unit in UNITS) {
                BenchmarkUi.fitWhole(device)
                Thread.sleep(400)
                BenchmarkUi.tap(bounds("unit:$unit"))
                BenchmarkUi.waitFor(device, "order-type:Hold", "Hold chip of $unit")
                Thread.sleep(MOVE_WAIT_MS)
                BenchmarkUi.tap(bounds("order-type:Hold"))
                BenchmarkUi.await("arc of $unit closed", 10_000) { !device.hasObject(By.res(BenchmarkUi.ORDER_ARC)) }
            }
            settle()
            val badge = device.findObject(By.res("ready-badge"))?.text
            device.executeShellCommand("dumpsys gfxinfo $pkg reset")
            val ready = bounds("btn:ready")
            val from = phase()
            val m = measure(ready, PROGRESS, "ready-$run-c$turn-ready", alt = CARD).put("from", from)
            check(!device.hasObject(By.res(CARD))) { "orders were incomplete ($badge): the card opened" }
            out.put(m.put("turn", turn).put("phase", phase()).put("badge", badge ?: JSONObject.NULL))
            finishTurn(m)
            out.getJSONObject(out.length() - 1).put("histogram", histogram("ready-$run-c$turn-end"))
            save()
        }
        return out
    }

    /** [cycles] Ready + End turn anyway cycles with no orders from F-START. */
    private fun incompleteOrders(run: Int, cycles: Int): JSONArray {
        newGame()
        val out = JSONArray()
        for (cycle in 0 until cycles) {
            if (device.hasObject(By.res("game-over"))) {
                out.put(JSONObject().put("cycle", cycle).put("stopped", "game over"))
                break
            }
            val from = phase()
            device.executeShellCommand("dumpsys gfxinfo $pkg reset")
            settle(1_000)
            val c = JSONObject().put("cycle", cycle).put("from", from)
            val card = measure(bounds("btn:ready"), CARD, "ready-$run-i$cycle-card", alt = PROGRESS)
            c.put("readyToCard", card)
            if (card.optString("detected") == CARD) {
                Thread.sleep(CARD_SETTLE_MS)
                c.put("confirmToBusy", measure(bounds(CONFIRM), PROGRESS, "ready-$run-i$cycle-busy"))
            }
            finishTurn(c)
            c.put("to", phase()).put("histogram", histogram("ready-$run-i$cycle-end"))
            out.put(c)
            save()
        }
        return out
    }

    /**
     * Taps [target] and returns the time from the ACTION_UP (the click) to the first frame the
     * app completed after it, from `gfxinfo framestats` (frame end, CLOCK_MONOTONIC as
     * System.nanoTime). The click handler sets the card or the busy state, so that frame is the
     * first with it. framestats keeps the last 120 frames only, so it is read at once and again
     * every few ms until that frame is in it. Then waits until [tag] (or [alt]) is on screen or
     * the turn moved on, to record which state the tap led to.
     */
    private fun measure(target: Rect, tag: String, name: String, alt: String? = null): JSONObject {
        val ui = instrumentation.uiAutomation
        val fromPhase = phase()
        val x = target.exactCenterX()
        val y = target.exactCenterY()
        val down = SystemClock.uptimeMillis()
        fun send(action: Int) {
            val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            e.source = InputDevice.SOURCE_TOUCHSCREEN
            try { check(ui.injectInputEvent(e, true)) { "input event not injected: $e" } } finally { e.recycle() }
        }
        val t0 = System.nanoTime()
        send(MotionEvent.ACTION_DOWN)
        val up = System.nanoTime()
        send(MotionEvent.ACTION_UP)
        val upDone = System.nanoTime()
        var stats = ""
        var first: Long? = null
        var reads = 0
        val deadline = up + TimeUnit.SECONDS.toNanos(3)
        while (first == null && System.nanoTime() < deadline) {
            stats = device.executeShellCommand("dumpsys gfxinfo $pkg framestats")
            reads++
            first = completedFrames(stats, after = up).minOrNull()
            if (first == null) Thread.sleep(5)
        }
        File(dir, "$name-framestats.txt").writeText(stats)
        val oldest = startedFrames(stats).minOrNull()
        var seen: String? = null
        BenchmarkUi.await("$tag after the tap ($name)", 10_000) {
            seen = listOfNotNull(tag, alt).firstOrNull { device.hasObject(By.res(it)) }
                ?: if (tag == PROGRESS && (device.hasObject(By.res("btn:skip-anim")) || phase() != fromPhase)) "turn moved on" else null
            seen != null
        }
        return JSONObject()
            .put("detected", seen)
            .put("t0Ns", t0).put("downInjectMs", ms(up - t0)).put("upInjectMs", ms(upDone - up))
            .put("upToFirstFrameMs", first?.let { ms(it - up) } ?: JSONObject.NULL)
            .put("framestatsReads", reads)
            .put("framestatsCoversTap", oldest != null && oldest <= up)
            .put("framestats", "$name-framestats.txt")
    }

    /** IntendedVsync of every drawn row of a `framestats` dump. */
    private fun startedFrames(stats: String): List<Long> {
        val lines = stats.lines()
        val cols = lines.firstOrNull { it.startsWith("Flags,") }?.split(',') ?: return emptyList()
        val vsync = cols.indexOf("IntendedVsync")
        return lines.filter { it.isNotEmpty() && it[0].isDigit() }.mapNotNull { it.split(',').getOrNull(vsync)?.trim()?.toLongOrNull() }
    }

    /**
     * End of every drawn frame (Flags 0) of a `framestats` dump: the later of FrameCompleted and
     * SwapBuffersCompleted. On the OPPO (ColorOS, API 31) FrameCompleted sometimes holds a stale
     * GPU fence time seconds before the frame's own IntendedVsync.
     */
    private fun completedFrames(stats: String, after: Long = Long.MIN_VALUE): List<Long> {
        val lines = stats.lines()
        val header = lines.firstOrNull { it.startsWith("Flags,") } ?: return emptyList()
        val cols = header.split(',')
        val flags = cols.indexOf("Flags")
        val completed = cols.indexOf("FrameCompleted")
        val swapped = cols.indexOf("SwapBuffersCompleted")
        val vsync = cols.indexOf("IntendedVsync")
        return lines.filter { it.isNotEmpty() && it[0].isDigit() }.mapNotNull { row ->
            val v = row.split(',')
            if (v.size <= completed || v[flags].trim() != "0") null
            // [after] filters on IntendedVsync: a frame whose vsync came before it was started before the input.
            else if ((v[vsync].trim().toLongOrNull() ?: Long.MIN_VALUE) < after) null
            else maxOf(v[completed].trim().toLongOrNull() ?: 0L, v.getOrNull(swapped)?.trim()?.toLongOrNull() ?: 0L).takeIf { it > 0L }
        }
    }

    /** Skip and the turn results' Next (if shown), then wait for the next phase with an enabled Ready. */
    private fun finishTurn(out: JSONObject) {
        val start = SystemClock.uptimeMillis()
        val before = out.optString("from", "")
        BenchmarkUi.await("turn end") {
            runCatching { device.findObject(By.res("btn:skip-anim"))?.click() }
            runCatching { device.findObject(By.res("btn:results-next"))?.click() }
            device.hasObject(By.res("game-over")) ||
                (device.findObject(By.res("btn:ready"))?.isEnabled == true && !device.hasObject(By.res("btn:skip-anim")) &&
                    !device.hasObject(By.res("btn:results-next")) &&
                    !device.hasObject(By.res(PROGRESS)) && (before.isEmpty() || phase() != before))
        }
        out.put("turnMs", SystemClock.uptimeMillis() - start)
        settle()
    }

    /** Full gfxinfo of the cycle: total frames and the frames over 700 ms from the histogram. */
    private fun histogram(name: String): JSONObject {
        val text = device.executeShellCommand("dumpsys gfxinfo $pkg")
        File(dir, "$name-gfxinfo.txt").writeText(text)
        val total = Regex("Total frames rendered: (\\d+)").find(text)?.groupValues?.get(1)?.toInt() ?: -1
        val buckets = Regex("HISTOGRAM:(.*)").find(text)?.groupValues?.get(1).orEmpty()
            .trim().split(' ').mapNotNull { b -> b.split("ms=").takeIf { it.size == 2 }?.let { it[0].toInt() to it[1].toInt() } }
        val over = buckets.filter { it.first > 700 }.sumOf { it.second }
        val max = buckets.filter { it.second > 0 }.maxOfOrNull { it.first } ?: 0
        return JSONObject().put("frames", total).put("framesOver700Ms", over).put("maxBucketMs", max).put("file", "$name-gfxinfo.txt")
    }

    private fun bounds(tag: String): Rect {
        val end = SystemClock.uptimeMillis() + BenchmarkUi.TIMEOUT_MS
        while (true) {
            runCatching { device.findObject(By.res(tag))?.visibleBounds }.getOrNull()?.let { return it }
            if (SystemClock.uptimeMillis() > end) {
                BenchmarkUi.dumpUi(device, tag.replace(':', '_'))
                error("$tag not on screen")
            }
            Thread.sleep(50)
        }
    }

    private fun phase(): String {
        repeat(5) { runCatching { return device.findObject(By.res("phase-label"))?.text.orEmpty() } }
        return ""
    }

    private fun settle(ms: Long = SETTLE_MS) {
        Thread.sleep(ms)
        device.waitForIdle()
    }

    private fun ms(ns: Long) = Math.round(ns / 1e4) / 100.0

    private companion object {
        const val PACKAGE = BenchmarkUi.PACKAGE
        const val CARD = "ready-confirm"
        const val CONFIRM = "btn:ready-confirm"
        const val PROGRESS = "ready-progress"
        const val SEED = 20L
        const val RUNS = 3
        const val CYCLES = 20
        const val COMPLETE_TURNS = 3
        const val SETTLE_MS = 2_000L
        const val CARD_SETTLE_MS = 600L
        const val MOVE_WAIT_MS = 1_000L
        val UNITS = listOf("lon", "edi", "lvp")

        init { Log.i("ReadyResponsiveness", "driver loaded") }
    }
}
