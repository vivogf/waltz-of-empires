package io.github.ray.greatpowers.benchmark

import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * How long the turn history takes to open on a long game (OPPO). Starts the app afresh with the
 * launch extra `seed` ([SEED]), opens a new classical England game (easy bots) and ends every
 * turn with no orders (Ready, then End turn anyway; one Ready may pass several phases, such as a
 * Retreat or Adjustment with nothing to order). After every [EVERY] turns it opens the
 * history [OPENS] times: Menu, then Turn history; measured is the tap on Turn history to the
 * first poll that finds the strip's ◀ (`btn:results-back`). Open 0 after each block of turns is
 * the first one at that position. «Now ▸» closes the history each time.
 *
 * The end of a measurement is a UiAutomator poll, not a frame: the time includes up to one poll
 * (`pollMs`, the mean poll time of that open, is recorded beside it).
 * Output: `history-open.json`. Arguments: `turns` (default [TURNS]), `every`, `opens`.
 */
@RunWith(AndroidJUnit4::class)
class HistoryOpenBenchmark {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val dir = checkNotNull(BenchmarkUi.outputDir())
    private val log = JSONObject()

    @Test
    fun historyOpen() {
        val args = InstrumentationRegistry.getArguments()
        val turns = args.getString("turns")?.toIntOrNull() ?: TURNS
        val every = args.getString("every")?.toIntOrNull() ?: EVERY
        val opens = args.getString("opens")?.toIntOrNull() ?: OPENS
        val points = JSONArray()
        log.put("method", "tap on menu:history (UiObject click) to the first UiAutomator poll that finds btn:results-back; open 0 of each point is the first open at that position")
            .put("seed", SEED).put("points", points)
        try {
            newGame()
            for (played in 1..turns) {
                if (device.hasObject(By.res("game-over"))) {
                    log.put("stopped", "game over after ${played - 1} turns")
                    break
                }
                endTurn()
                if (played % every == 0) {
                    points.put(JSONObject().put("turnsPlayed", played).put("phase", phase()).put("opens", openTimes(opens)))
                    save()
                }
            }
        } finally {
            save()
        }
    }

    private fun save() = File(dir, "history-open.json").writeText(log.toString(1))

    private fun newGame() {
        device.executeShellCommand("am force-stop $PACKAGE")
        Thread.sleep(500)
        instrumentation.context.startActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(PACKAGE, "${BenchmarkUi.NAMESPACE}.MainActivity")
                .putExtra("seed", SEED)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        BenchmarkUi.dismissImmersiveNotice(device)
        BenchmarkUi.startNewGame(device, "classical", "England", "easy")
        BenchmarkUi.waitGame(device)
        settle()
    }

    /** Ready with no orders; End turn anyway if the card asks; then past the animation and the results. */
    private fun endTurn() {
        val before = phase()
        device.findObject(By.res("btn:ready")).click()
        BenchmarkUi.await("turn end after $before") {
            runCatching { device.findObject(By.res(CONFIRM))?.click() }
            runCatching { device.findObject(By.res("btn:skip-anim"))?.click() }
            runCatching { device.findObject(By.res(NEXT))?.click() }
            device.hasObject(By.res("game-over")) ||
                (device.findObject(By.res("btn:ready"))?.isEnabled == true && !device.hasObject(By.res(NEXT)) &&
                    !device.hasObject(By.res("btn:skip-anim")) && phase() != before)
        }
        settle()
    }

    private fun openTimes(opens: Int): JSONArray {
        val out = JSONArray()
        repeat(opens) { i ->
            device.findObject(By.res("btn:menu")).click()
            BenchmarkUi.waitFor(device, "menu:history", "Turn history menu item")
            settle(600)
            val item = device.findObject(By.res("menu:history"))
            var polls = 0
            val t0 = SystemClock.uptimeMillis()
            item.click()
            val tapped = SystemClock.uptimeMillis()
            BenchmarkUi.await("history strip ($i)", 60_000) { polls++; device.hasObject(By.res(BACK)) }
            val end = SystemClock.uptimeMillis()
            out.put(
                JSONObject().put("open", i).put("ms", end - tapped).put("clickMs", tapped - t0)
                    .put("polls", polls).put("pollMs", (end - tapped) / polls.coerceAtLeast(1)),
            )
            device.findObject(By.res(NEXT)).click()
            BenchmarkUi.await("history closed ($i)") { !device.hasObject(By.res(BACK)) }
            settle()
        }
        return out
    }

    private fun phase(): String {
        repeat(5) { runCatching { return device.findObject(By.res("phase-label"))?.text.orEmpty() } }
        return ""
    }

    private fun settle(ms: Long = SETTLE_MS) {
        Thread.sleep(ms)
        device.waitForIdle()
    }

    private companion object {
        const val PACKAGE = BenchmarkUi.PACKAGE
        const val CONFIRM = "btn:ready-confirm"
        const val NEXT = "btn:results-next"
        const val BACK = "btn:results-back"
        const val SEED = 20L
        const val TURNS = 30
        const val EVERY = 10
        const val OPENS = 3
        const val SETTLE_MS = 1_500L
    }
}
