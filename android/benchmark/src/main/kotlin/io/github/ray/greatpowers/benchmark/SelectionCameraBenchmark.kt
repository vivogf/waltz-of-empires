package io.github.ray.greatpowers.benchmark

import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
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
 * Frame timing of the selection camera (architecture §13, VAL-UI-030): on the classical start
 * position (England, Spring 1901) each iteration starts the app afresh, opens the game (New game
 * once, then Continue), and selects London, Edinburgh and Liverpool in turn, four rounds (12
 * selections). Before each selection Back closes the open arc and the map's "Show the whole map"
 * action sets zoom 1; the tap on the unit then opens its order arc and the camera glides about
 * 300 ms to frame the unit and its targets.
 *
 * gfxinfo driver (no Macrobenchmark trace; works on ColorOS and on release builds): the
 * histogram is reset after the game opens and dumped (`selection-camera-gfxinfo-<i>.txt`, with
 * framestats) after the 12 selections, so it holds the 12 camera moves, their arc
 * placements, the arc closes and the fit-whole jumps. `selection-camera.json` records for every selection
 * how much the unit's province node grew (the camera zoomed in) and its bounds after the move,
 * and the move window alone: the frames of the framestats dump (no reset) whose IntendedVsync
 * is at or after the tap, each as its end (the later of FrameCompleted and SwapBuffersCompleted) − IntendedVsync.
 * Arguments: `iterations` (default 3).
 */
@RunWith(AndroidJUnit4::class)
class SelectionCameraBenchmark {
    private val device: UiDevice = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val log = JSONArray()

    @Test
    fun selectionCamera() {
        val iterations = InstrumentationRegistry.getArguments().getString("iterations")?.toIntOrNull() ?: ITERATIONS
        val dir = BenchmarkUi.outputDir()
        repeat(iterations) { i ->
            openGame(first = i == 0)
            if (i == 0) dir?.let { File(it, "selection-camera-meminfo-before.txt").writeText(device.executeShellCommand("dumpsys meminfo $PACKAGE")) }
            dir?.let { File(it, "selection-camera-gfxinfo-reset-$i.txt").writeText(device.executeShellCommand("dumpsys gfxinfo $PACKAGE reset")) }
            val moves = JSONArray()
            repeat(ROUNDS) { round -> for (unit in UNITS) moves.put(select(unit, snap = i == 0 && round == 0)) }
            dir?.let { File(it, "selection-camera-gfxinfo-$i.txt").writeText(device.executeShellCommand("dumpsys gfxinfo $PACKAGE framestats")) }
            BenchmarkUi.hudVisible(device, arc = true)?.let { error("iteration $i: $it") }
            log.put(JSONObject().put("iteration", i).put("selections", moves))
            dir?.let { File(it, "selection-camera.json").writeText(log.toString(1)) }
            if (i == iterations - 1) dir?.let { File(it, "selection-camera-meminfo-after.txt").writeText(device.executeShellCommand("dumpsys meminfo $PACKAGE")) }
        }
    }

    private fun openGame(first: Boolean) {
        device.executeShellCommand("am force-stop $PACKAGE")
        device.executeShellCommand("monkey -p $PACKAGE -c android.intent.category.LAUNCHER 1")
        BenchmarkUi.dismissImmersiveNotice(device)
        BenchmarkUi.waitFor(device, "home-card", "Home card")
        val resume = if (!first) device.findObject(By.res("btn:continue")) else null
        if (resume != null) resume.click() else BenchmarkUi.startNewGame(device, "classical", "England", "normal")
        BenchmarkUi.waitGame(device)
        val phase = device.findObject(By.res("phase-label"))?.text.orEmpty()
        check(phase.contains("1901")) { "the game is not in 1901: $phase" }
        settle()
    }

    /**
     * Zoom 1, then a tap on [unit]; its province node before and after the camera move (a
     * province node scales with the zoom, a unit token less).
     */
    private fun select(unit: String, snap: Boolean): JSONObject {
        closeArc()
        BenchmarkUi.fitWhole(device)
        settle()
        val before = bounds("province:$unit")
        val target = bounds("unit:$unit")
        val t0 = System.nanoTime()
        BenchmarkUi.tap(target)
        BenchmarkUi.waitFor(device, BenchmarkUi.ORDER_ARC, "order arc of $unit")
        // The move lasts 300 ms at animator scale 1; the arc is placed again when it ends.
        Thread.sleep(MOVE_WAIT_MS)
        device.waitForIdle()
        val window = moveFrames(device.executeShellCommand("dumpsys gfxinfo $PACKAGE framestats"), t0)
        val after = bounds("province:$unit")
        val grow = after.width().toFloat() / before.width()
        Log.i(TAG, "$unit: node ${before.toShortString()} -> ${after.toShortString()} (x%.2f)".format(grow))
        if (snap) BenchmarkUi.outputDir()?.let { device.takeScreenshot(File(it, "selection-camera-$unit.png")) }
        check(grow > 1.1f) { "selecting $unit did not zoom in: node ${before.toShortString()} -> ${after.toShortString()}" }
        return JSONObject().put("unit", unit).put("nodeGrow", (grow * 100).toInt() / 100.0)
            .put("before", before.toShortString()).put("after", after.toShortString()).put("moveWindow", window)
    }

    /** Drawn frames (Flags 0) of [stats] with IntendedVsync ≥ [t0] (CLOCK_MONOTONIC, as System.nanoTime). */
    private fun moveFrames(stats: String, t0: Long): JSONObject {
        val lines = stats.lines()
        val header = lines.firstOrNull { it.startsWith("Flags,") }?.split(',') ?: return JSONObject().put("error", "no framestats")
        val flags = header.indexOf("Flags")
        val vsync = header.indexOf("IntendedVsync")
        val done = header.indexOf("FrameCompleted")
        // ColorOS sometimes leaves a stale GPU fence time in FrameCompleted; SwapBuffersCompleted bounds it.
        val swapped = header.indexOf("SwapBuffersCompleted")
        val rows = lines.filter { it.isNotEmpty() && it[0].isDigit() }.mapNotNull { row ->
            val v = row.split(',')
            if (v.size <= done) null else Triple(
                v[flags].trim().toLongOrNull(), v[vsync].trim().toLongOrNull(),
                maxOf(v[done].trim().toLongOrNull() ?: 0L, v.getOrNull(swapped)?.trim()?.toLongOrNull() ?: 0L),
            )
        }
        val oldest = rows.mapNotNull { it.second }.minOrNull()
        val ms = rows.filter { (f, s, c) -> f == 0L && s != null && c != null && s >= t0 }
            .map { (_, s, c) -> (c!! - s!!) / 1e6 }
        return JSONObject().put("frames", ms.size).put("truncated", oldest != null && oldest > t0)
            .put("frameMs", JSONArray(ms.map { Math.round(it * 10) / 10.0 }))
    }

    /** Back closes the open order arc (one overlay per press); Game mode stays. */
    private fun closeArc() {
        if (!device.hasObject(By.res(BenchmarkUi.ORDER_ARC))) return
        device.pressBack()
        BenchmarkUi.await("order arc closed", 10_000) { !device.hasObject(By.res(BenchmarkUi.ORDER_ARC)) }
        check(!device.hasObject(By.res("home-card")) && device.hasObject(By.res("btn:ready"))) { "back left Game mode" }
    }

    private fun bounds(tag: String): Rect {
        val end = SystemClock.uptimeMillis() + BenchmarkUi.TIMEOUT_MS
        while (true) {
            device.findObject(By.res(tag))?.visibleBounds?.let { return it }
            if (SystemClock.uptimeMillis() > end) {
                BenchmarkUi.dumpUi(device, tag.replace(':', '_'))
                error("$tag not on screen")
            }
            Thread.sleep(50)
        }
    }

    /** Tile decoding and overlay baking end before a measured step. */
    private fun settle() {
        Thread.sleep(SETTLE_MS)
        device.waitForIdle()
    }

    companion object {
        private const val TAG = "SelectionCameraBenchmark"
        private const val PACKAGE = BenchmarkUi.PACKAGE
        private const val ITERATIONS = 3
        private val UNITS = listOf("lon", "edi", "lvp")

        /** Rounds over [UNITS] per iteration: 12 selections, each a camera move (VAL-UI-035: at least 10). */
        private const val ROUNDS = 4
        private const val SETTLE_MS = 2_000L
        private const val MOVE_WAIT_MS = 1_200L
    }
}
