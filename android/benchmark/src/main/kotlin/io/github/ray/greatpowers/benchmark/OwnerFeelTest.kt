package io.github.ray.greatpowers.benchmark

import android.graphics.PointF
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What a player feels on whatever build of the app is installed (debug or release): no trace
 * sections and no Macrobenchmark, only taps and the window's frame stats.
 * - [openGame]: from the tap on Start (New Game) to an enabled Ready (`openReadyMs`); the frames
 *   drawn in the 8 s after the tap (`dumpsys gfxinfo`); a screen recording (`/sdcard/gpo.mp4`).
 * - [tutorial]: the tutorial played through as the lessons ask, with a drag and a pinch on the map
 *   in each step; frame stats per step.
 * Results go to `owner-feel-<test>.txt` in the test output dir (default: the driver's external files
 * dir, `/sdcard/Android/data/io.github.ray.greatpowers.benchmark/files/`) and to logcat (tag
 * `OwnerFeelTest`). Argument `map`: `classical`, `civilwar` or `wwii`.
 */
@RunWith(AndroidJUnit4::class)
class OwnerFeelTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(inst)
    private val args = InstrumentationRegistry.getArguments()
    private val out = StringBuilder()

    @Test
    fun openGame() {
        val map = args.getString("map") ?: "classical"
        val power = mapOf("classical" to "England", "civilwar" to "Union", "wwii" to "Britain").getValue(map)
        coldHome(allMaps = map != "classical")
        click("btn:new-game")
        pickMap(map)
        reveal("power:$power").click()
        reveal("level:easy").click()
        BenchmarkUi.await("Start enabled", 20_000) { device.findObject(By.res("btn:start"))?.isEnabled == true }
        SystemClock.sleep(1_000)
        // A screen recording from 1.5 s before the tap: the first change in it is the tap's answer.
        sh("rm -f $VIDEO")
        val rec = inst.uiAutomation.executeShellCommand("screenrecord --bit-rate 6000000 --time-limit 13 $VIDEO")
        SystemClock.sleep(1_500)
        sh("dumpsys gfxinfo $PKG reset")
        val start = device.findObject(By.res("btn:start"))
        val t0 = SystemClock.uptimeMillis()
        start.click()
        BenchmarkUi.await("Ready enabled", 60_000) { device.findObject(By.res("btn:ready").enabled(true)) != null }
        val ready = SystemClock.uptimeMillis() - t0
        SystemClock.sleep((8_000 - (SystemClock.uptimeMillis() - t0)).coerceAtLeast(0))
        line("open $map: openReadyMs=$ready ${frames()}")
        SystemClock.sleep(4_000)
        rec.close()
        save("owner-feel-open-$map")
    }

    @Test
    fun tutorial() {
        coldHome()
        sh("dumpsys gfxinfo $PKG reset")
        val t0 = SystemClock.uptimeMillis()
        click("btn:tutorial")
        BenchmarkUi.await("tutorial step 1", 60_000) { device.hasObject(By.res("tutorial:step-1")) }
        val shown = SystemClock.uptimeMillis() - t0
        BenchmarkUi.await("tutorial unit", 60_000) { device.hasObject(By.res("unit:lon")) }
        val unit = SystemClock.uptimeMillis() - t0
        SystemClock.sleep(2_000)
        line("tutorial open: step1Ms=$shown unitMs=$unit ${frames()}")

        step(1) { explore(); click("tutorial:next") }
        step(2) { explore(); tapNode("unit:lon"); click("order-type:Move"); tapNode("target:par") }
        step(3) { explore(); tapNode("unit:lon"); click("order-type:Hold") }
        step(4) { explore(); tapNode("unit:lon"); click("order-type:Support"); tapNode("target:par"); tapNode("target:ber") }
        step(5) { explore(); click("btn:ready") }
        step(6) { explore() }
        save("owner-feel-tutorial")
    }

    /**
     * Slow pinches on an open classical game under a screen recording (`/sdcard/gpz.mp4`): two
     * pinches out, then two in, each followed by a 1.5 s rest. The log gives each gesture's end in
     * ms from the recording's start, to pick the frames before and after it.
     */
    @Test
    fun zoomBorders() {
        coldHome()
        click("btn:new-game")
        pickMap("classical")
        reveal("power:England").click()
        reveal("level:easy").click()
        BenchmarkUi.await("Start enabled", 20_000) { device.findObject(By.res("btn:start"))?.isEnabled == true }
        device.findObject(By.res("btn:start")).click()
        BenchmarkUi.await("Ready enabled", 60_000) { device.findObject(By.res("btn:ready").enabled(true)) != null }
        SystemClock.sleep(4_000)
        sh("rm -f $ZOOM_VIDEO")
        val rec = inst.uiAutomation.executeShellCommand("screenrecord --bit-rate 20000000 --time-limit 16 $ZOOM_VIDEO")
        val t0 = SystemClock.uptimeMillis()
        SystemClock.sleep(1_000)
        val w = device.displayWidth.toFloat()
        val h = device.displayHeight.toFloat()
        val cx = w * 0.45f
        val cy = h * 0.5f
        val d = h * 0.06f
        val g = h * 0.30f
        val n = 60
        fun pinch(out: Boolean, label: String) {
            val a = (0..n).map { val s = if (out) d + (g - d) * it / n else g - (g - d) * it / n; PointF(cx - s, cy) }
            val b = (0..n).map { val s = if (out) d + (g - d) * it / n else g - (g - d) * it / n; PointF(cx + s, cy) }
            val start = SystemClock.uptimeMillis() - t0
            BenchmarkUi.inject(listOf(a, b))
            line("zoom $label: start=${start}ms end=${SystemClock.uptimeMillis() - t0}ms")
            SystemClock.sleep(1_800)
        }
        pinch(true, "out1")
        pinch(true, "out2")
        pinch(false, "in1")
        pinch(false, "in2")
        SystemClock.sleep(3_000)
        rec.close()
        save("owner-feel-zoom")
    }
    /** One lesson: frame stats from its start to the next lesson's card. */
    private fun step(n: Int, actions: () -> Unit) {
        BenchmarkUi.await("tutorial step $n", 60_000) { device.hasObject(By.res("tutorial:step-$n")) }
        SystemClock.sleep(800)
        sh("dumpsys gfxinfo $PKG reset")
        val t0 = SystemClock.uptimeMillis()
        actions()
        if (n < 6) BenchmarkUi.await("tutorial step ${n + 1}", 90_000) { device.hasObject(By.res("tutorial:step-${n + 1}")) }
        SystemClock.sleep(600)
        line("tutorial step $n: ms=${SystemClock.uptimeMillis() - t0} ${frames()}")
    }

    /** A drag across the map, then a pinch out and back in, as a player looks around. */
    private fun explore() {
        val w = device.displayWidth.toFloat()
        val h = device.displayHeight.toFloat()
        val cx = w * 0.45f
        val cy = h * 0.5f
        BenchmarkUi.inject(listOf((0..30).map { PointF(cx + w * 0.15f - it * w * 0.01f, cy + (it % 10) * 2f) }))
        SystemClock.sleep(400)
        BenchmarkUi.inject(listOf((0..30).map { PointF(cx + w * 0.15f - it * w * 0.01f, cy) }.reversed()))
        SystemClock.sleep(400)
        val d = h * 0.08f
        val g = h * 0.30f
        BenchmarkUi.inject(listOf((0..25).map { PointF(cx - d - (g - d) * it / 25f, cy) }, (0..25).map { PointF(cx + d + (g - d) * it / 25f, cy) }))
        SystemClock.sleep(600)
        BenchmarkUi.inject(listOf((0..25).map { PointF(cx - g + (g - d) * it / 25f, cy) }, (0..25).map { PointF(cx + g - (g - d) * it / 25f, cy) }))
        SystemClock.sleep(800)
    }

    /** [allMaps]: civilwar and wwii are hidden from the New game sheet without the launch extra. */
    private fun coldHome(allMaps: Boolean = false) {
        sh("am force-stop $PKG")
        SystemClock.sleep(500)
        val extra = if (allMaps) " ${BenchmarkUi.ALL_MAPS_AM_ARG}" else ""
        val start = sh("am start -W -n $PKG/${BenchmarkUi.NAMESPACE}.MainActivity$extra")
        line("cold start: ${start.lines().firstOrNull { it.startsWith("TotalTime") } ?: "?"}")
        awaitHome()
        SystemClock.sleep(3_000)
    }

    /**
     * Waits for Home's New Game button. A cold release start on a slow phone can outlast the 20 s
     * default, and Android's one-time full-screen notice can show at any point of the wait, so the
     * notice is answered on every poll. A window of another app or a system sheet in focus (on the
     * OPPO: «Использовать USB для» after an adb restart) is not the test's to close: when it keeps
     * the focus, the test stops at once and names it instead of timing out on a covered Home.
     */
    private fun awaitHome() {
        val start = SystemClock.uptimeMillis()
        var foreignSince = -1L
        var focus: String? = null
        while (!device.hasObject(By.res("btn:new-game"))) {
            BenchmarkUi.dismissImmersiveNotice(device, waitMs = 0)
            val now = SystemClock.uptimeMillis()
            focus = focusedWindow()
            if (focus == null || focus.startsWith("$PKG/")) {
                foreignSince = -1L
            } else {
                if (foreignSince < 0) foreignSince = now
                if (now - foreignSince >= FOREIGN_FOCUS_MS) {
                    BenchmarkUi.dumpUi(device, "home-foreign-focus")
                    error("Home covered: focus stays on a foreign window '$focus' (system sheet or another app)")
                }
            }
            if (now - start >= HOME_TIMEOUT_MS) {
                BenchmarkUi.dumpUi(device, "home")
                error("Home did not appear in ${HOME_TIMEOUT_MS / 1000} s; focus '$focus'")
            }
            SystemClock.sleep(500)
        }
    }

    /** The focused window's title (`package/class` for an activity), or null when no window has the focus. */
    private fun focusedWindow(): String? =
        sh("dumpsys window").lineSequence().firstOrNull { it.trim().startsWith("mCurrentFocus=") }
            ?.let { FOCUS.find(it)?.groupValues?.get(1) }

    private fun click(tag: String) {
        BenchmarkUi.await(tag, 30_000) { device.findObject(By.res(tag))?.let { it.isEnabled && it.visibleBounds.height() > 0 } == true }
        device.findObject(By.res(tag)).click()
    }

    /** A map element: a short touch at its centre (the map handles taps itself). */
    private fun tapNode(tag: String) {
        BenchmarkUi.await(tag, 30_000) { device.findObject(By.res(tag))?.visibleBounds?.let { it.width() > 0 } == true }
        SystemClock.sleep(300)
        BenchmarkUi.tap(device.findObject(By.res(tag)).visibleBounds)
        SystemClock.sleep(300)
    }

    private fun reveal(tag: String): UiObject2 {
        BenchmarkUi.waitFor(device, "sheet:newgame", "New Game sheet")
        SystemClock.sleep(500)
        repeat(12) {
            device.findObject(By.res(tag))?.takeIf { it.visibleBounds.height() > 0 }?.let { return it }
            val x = device.displayWidth / 2f
            val h = device.displayHeight
            BenchmarkUi.inject(listOf((0..10).map { PointF(x, h * (0.75f - 0.035f * it)) }))
            SystemClock.sleep(500)
        }
        error("$tag not reachable")
    }

    private fun pickMap(map: String) {
        BenchmarkUi.waitFor(device, "map-cards")
        repeat(40) {
            val card = device.findObject(By.res("variant:$map"))?.visibleBounds
            if (card != null && card.height() > 0 && card.width() > 0) {
                BenchmarkUi.tap(card)
                return
            }
            BenchmarkUi.mapListSwipe(device)
            SystemClock.sleep(500)
        }
        error("map card $map not reachable")
    }

    /**
     * The window's frame stats since the last reset: count, janky share, percentiles and the frozen
     * frames (`over700ms`: the sum of the histogram buckets above 700 ms; "?" without a histogram).
     */
    private fun frames(): String {
        val g = sh("dumpsys gfxinfo $PKG")
        fun v(key: String) = g.lines().firstOrNull { it.trim().startsWith(key) }?.substringAfter(':')?.trim()?.substringBefore(' ') ?: "?"
        return "frames=${v("Total frames rendered")} janky=${v("Janky frames")} p50=${v("50th percentile")} p90=${v("90th percentile")} " +
            "p95=${v("95th percentile")} p99=${v("99th percentile")} missedVsync=${v("Number Missed Vsync")} slowUi=${v("Number Slow UI thread")} " +
            "slowDraw=${v("Number Slow issue draw commands")} deadline=${v("Number Frame deadline missed")} over700ms=${framesOver(g, 700)}"
    }

    /** Frames slower than [ms] from the first `HISTOGRAM:` line of a gfxinfo dump (`<bucket>ms=<count>` pairs). */
    private fun framesOver(gfxinfo: String, ms: Int): String {
        val histogram = gfxinfo.lineSequence().firstOrNull { it.trim().startsWith("HISTOGRAM:") } ?: return "?"
        return BUCKET.findAll(histogram).filter { it.groupValues[1].toInt() > ms }.sumOf { it.groupValues[2].toInt() }.toString()
    }

    private fun line(s: String) {
        Log.i(TAG, s)
        out.append(s).append('\n')
    }

    private fun save(name: String) {
        BenchmarkUi.outputDir()?.let { File(it, "$name.txt").writeText(out.toString()) }
    }

    private fun sh(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(command)).bufferedReader().use { it.readText() }

    private companion object {
        const val PKG = BenchmarkUi.PACKAGE
        const val TAG = "OwnerFeelTest"
        const val VIDEO = "/sdcard/gpo.mp4"
        const val ZOOM_VIDEO = "/sdcard/gpz.mp4"
        const val HOME_TIMEOUT_MS = 60_000L
        const val FOREIGN_FOCUS_MS = 5_000L
        val FOCUS = Regex("""Window\{\S+ \S+ ([^}]+)\}""")
        val BUCKET = Regex("""(\d+)ms=(\d+)""")
    }
}
