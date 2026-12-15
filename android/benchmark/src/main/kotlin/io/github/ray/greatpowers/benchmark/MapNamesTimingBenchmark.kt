package io.github.ray.greatpowers.benchmark

import android.content.Intent
import android.graphics.PointF
import android.os.Build
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMacrobenchmarkApi
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.TraceMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.benchmark.traceprocessor.TraceProcessor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Time from the map's request for province names to the first frame that draws them, on the
 * first open of a game, on its re-open in the same process and on a font scale change (MapView
 * traces `MapNames.request`, `.plan`, `.bake` and `.shown`).
 *
 * Arguments: `fontScale` (1 or 2, the scale measured) and `fontMode`:
 * - `none` (default): MainActivity at the system font scale, for the release-signed APK.
 * - `override`: the benchmark-only MapFontScaleActivity sets the scale by a configuration override
 *   and recreates the activity on a change, as the system does. No device setting changes.
 * - `system`: `settings put system font_scale`; emulators only, restored to 1.0 afterwards.
 */
@RunWith(AndroidJUnit4::class)
class MapNamesTimingBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    private val args get() = InstrumentationRegistry.getArguments()
    private val scale get() = args.getString("fontScale")?.toFloatOrNull() ?: 1f
    private val mode get() = args.getString("fontMode") ?: "none"
    private val iterations get() = args.getString("iterations")?.toIntOrNull() ?: 3

    @Test fun firstOpenWwii() = firstOpen("wwii", "Britain")
    @Test fun firstOpenCivilwar() = firstOpen("civilwar", "Union")
    @Test fun reopenWwii() = reopen("wwii", "Britain")
    @Test fun reopenCivilwar() = reopen("civilwar", "Union")
    @Test fun homeOpenWwii() = homeOpen("wwii", "Britain")
    @Test fun homeOpenCivilwar() = homeOpen("civilwar", "Union")
    @Test fun fontChangeWwii() = fontChange("wwii", "Britain")
    @Test fun fontChangeCivilwar() = fontChange("civilwar", "Union")

    @After
    fun restoreFontScale() {
        if (mode == "system") shell("settings put system font_scale 1.0")
    }

    @OptIn(ExperimentalMacrobenchmarkApi::class, ExperimentalMetricApi::class)
    private fun firstOpen(map: String, power: String) = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(MapNamesMetric()),
        compilationMode = CompilationMode.Ignore(),
        iterations = iterations,
        startupMode = null,
        setupBlock = {
            killProcess()
            launch(scale)
            BenchmarkUi.dismissImmersiveNotice(device)
            // Home shows the last game's map behind its card, and its names fill the layout cache:
            // a classical game is the last one, so the measured map is laid out cold in a new process.
            openGame("classical", "England")
            goHome()
            killProcess()
            launch(scale)
            BenchmarkUi.dismissImmersiveNotice(device)
        },
        measureBlock = {
            openGame(map, power)
            Thread.sleep(SETTLE_MS)
        },
    )

    /** A game left for the home screen and continued: the same map, screen, font and language. */
    @OptIn(ExperimentalMacrobenchmarkApi::class, ExperimentalMetricApi::class)
    private fun reopen(map: String, power: String) = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(MapNamesMetric()),
        compilationMode = CompilationMode.Ignore(),
        iterations = iterations,
        startupMode = null,
        setupBlock = {
            killProcess()
            launch(scale)
            BenchmarkUi.dismissImmersiveNotice(device)
            openGame(map, power)
            Thread.sleep(SETTLE_MS)
            goHome()
            BenchmarkUi.waitFor(device, "btn:continue", "Home with a game to continue")
            Thread.sleep(1_000)
        },
        measureBlock = {
            device.findObject(By.res("btn:continue")).click()
            BenchmarkUi.waitGame(device)
            Thread.sleep(SETTLE_MS)
        },
    )

    /**
     * The app started cold with [map]'s game the last one: Home shows that map behind its card and
     * lays its names out in a new process. The game is started at font 1, so this also covers a
     * font scale whose New Game sheet does not fit the screen.
     */
    @OptIn(ExperimentalMacrobenchmarkApi::class, ExperimentalMetricApi::class)
    private fun homeOpen(map: String, power: String) = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(MapNamesMetric()),
        compilationMode = CompilationMode.Ignore(),
        iterations = iterations,
        startupMode = null,
        setupBlock = {
            killProcess()
            launch(1f)
            BenchmarkUi.dismissImmersiveNotice(device)
            openGame(map, power)
            Thread.sleep(SETTLE_MS)
            goHome()
            killProcess()
        },
        measureBlock = {
            launch(scale)
            BenchmarkUi.dismissImmersiveNotice(device)
            BenchmarkUi.waitFor(device, "btn:continue", "Home with a game to continue")
            // Large fonts lay out for several seconds on a slow phone.
            Thread.sleep(3 * SETTLE_MS)
        },
    )

    @OptIn(ExperimentalMacrobenchmarkApi::class, ExperimentalMetricApi::class)
    private fun fontChange(map: String, power: String) {
        check(mode != "none") { "a font change needs fontMode override or system" }
        val from = if (scale == 1f) 2f else 1f
        rule.measureRepeated(
            packageName = PACKAGE,
            metrics = listOf(MapNamesMetric()),
            compilationMode = CompilationMode.Ignore(),
            iterations = iterations,
            startupMode = null,
            setupBlock = {
                killProcess()
                launch(from)
                BenchmarkUi.dismissImmersiveNotice(device)
                openGame(map, power)
                Thread.sleep(SETTLE_MS)
            },
            measureBlock = {
                if (mode == "system") {
                    shell("settings put system font_scale $scale")
                } else {
                    startActivityAndWait(Intent().setClassName(PACKAGE, "${BenchmarkUi.NAMESPACE}.MapFontScaleActivity").putExtra("fontScale", "$scale"))
                }
                Thread.sleep(1_000)
                BenchmarkUi.waitGame(device)
                Thread.sleep(SETTLE_MS)
            },
        )
    }

    private fun MacrobenchmarkScope.launch(fontScale: Float) {
        val intent = when (mode) {
            "override" -> Intent().setClassName(PACKAGE, "${BenchmarkUi.NAMESPACE}.MapFontScaleActivity").putExtra("fontScale", "$fontScale")
            else -> {
                if (mode == "system") shell("settings put system font_scale $fontScale")
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(PACKAGE, "${BenchmarkUi.NAMESPACE}.MainActivity")
            }
        }
        // wwii and civilwar are hidden from the New game sheet without the extra.
        startActivityAndWait(intent.putExtra("seed", "1").putExtra(BenchmarkUi.ALL_MAPS_EXTRA, "true"))
    }

    private fun MacrobenchmarkScope.goHome() {
        for (tag in listOf("btn:menu", "menu:home")) {
            BenchmarkUi.waitFor(device, tag)
            device.findObject(By.res(tag)).click()
        }
        BenchmarkUi.waitFor(device, "btn:new-game", "Home card")
    }

    private fun MacrobenchmarkScope.openGame(map: String, power: String) {
        BenchmarkUi.waitFor(device, "btn:new-game", "Home card")
        device.findObject(By.res("btn:new-game")).click()
        BenchmarkUi.pickMap(device, map)
        for (tag in listOf("power:$power", "level:easy")) reveal(tag).click()
        BenchmarkUi.await("Start enabled", 20_000) { device.findObject(By.res("btn:start"))?.isEnabled == true || run { scrollSheet(); false } }
        device.findObject(By.res("btn:start")).click()
        BenchmarkUi.waitGame(device)
    }

    /** With large text the sheet scrolls: swipes it up until [tag] shows. */
    private fun MacrobenchmarkScope.reveal(tag: String): androidx.test.uiautomator.UiObject2 {
        // The sheet composes only what is near the screen: a tag further down is not there before a swipe.
        BenchmarkUi.waitFor(device, "sheet:newgame", "New Game sheet")
        Thread.sleep(500)
        repeat(12) {
            device.findObject(By.res(tag))?.takeIf { it.visibleBounds.height() > 0 }?.let { return it }
            Thread.sleep(300)
            scrollSheet()
        }
        BenchmarkUi.dumpUi(device, tag.replace(':', '_'))
        error("$tag not reachable")
    }

    private fun MacrobenchmarkScope.scrollSheet() {
        val x = device.displayWidth / 2f
        val h = device.displayHeight
        BenchmarkUi.inject(listOf((0..10).map { PointF(x, h * (0.75f - 0.035f * it)) }))
        Thread.sleep(400)
    }


    private fun shell(command: String): String {
        check(!Build.MODEL.startsWith("CPH")) { "never change settings on the OPPO: $command" }
        return InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
            .let { pfd -> android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() } }
    }

    companion object {
        const val PACKAGE = BenchmarkUi.PACKAGE
        private const val SETTLE_MS = 6_000L
    }
}

/**
 * Name timings from a trace, per names cycle: from the end of the main-thread frame that composed
 * the map (its first `MapNames.request` after the previous `MapNames.shown`, or the trace start)
 * to the end of the first main-thread frame after the next `MapNames.shown`. `*FirstFrameMs` is
 * that first frame, from the request on.
 * - `mapNames*`: the last cycle, the map on screen at the end.
 * - `coldNames*`: the first cycle that laid the names out (`MapNames.place`): a map, screen, font
 *   and language not in the layout cache yet; -1 when every cycle hit the cache.
 */
@OptIn(ExperimentalMetricApi::class)
class MapNamesMetric : TraceMetric() {
    private class Row(val name: String, val ts: Long, val dur: Long)

    override fun getMeasurements(captureInfo: CaptureInfo, traceSession: TraceProcessor.Session): List<Measurement> {
        val rows = traceSession.query(
            """
            SELECT s.name AS name, s.ts AS ts, s.dur AS dur FROM slice s
            JOIN thread_track tt ON s.track_id = tt.id JOIN thread USING(utid) JOIN process USING(upid)
            WHERE process.name = '${captureInfo.targetPackageName}'
              AND s.name LIKE 'MapNames.%'
            ORDER BY s.ts
            """.trimIndent(),
        ).map { Row(it.string("name"), it.long("ts"), it.long("dur")) }.toList()
        val cycles = mutableListOf<List<Row>>()
        var open = mutableListOf<Row>()
        for (r in rows) {
            open += r
            if (r.name == "MapNames.shown") {
                cycles += open
                open = mutableListOf()
            }
        }
        check(cycles.isNotEmpty()) { "no MapNames.shown in the trace" }
        fun frameEnd(after: Long) = traceSession.query(
            """
            SELECT MIN(s.ts + s.dur) AS t FROM slice s
            JOIN thread_track tt ON s.track_id = tt.id JOIN thread USING(utid) JOIN process USING(upid)
            WHERE process.name = '${captureInfo.targetPackageName}' AND thread.tid = process.pid
              AND s.name LIKE 'Choreographer#doFrame%' AND s.ts >= $after
            """.trimIndent(),
        ).firstOrNull()?.long("t") ?: after
        val ms = { ns: Long -> ns / 1e6 }
        fun start(c: List<Row>) = checkNotNull(c.firstOrNull { it.name == "MapNames.request" }) { "no MapNames.request before the shown names" }.ts
        fun sum(c: List<Row>, name: String) = ms(c.filter { it.name == name }.sumOf { it.dur })
        // Waits from the end of the first frame that composed the map: the map is on screen from then.
        fun timings(prefix: String, c: List<Row>?): List<Measurement> {
            if (c == null) return listOf(Measurement("${prefix}WaitMs", -1.0))
            val request = start(c)
            val s = frameEnd(request)
            return listOf(
                Measurement("${prefix}WaitMs", ms(frameEnd(c.last().ts) - s)),
                Measurement("${prefix}FirstFrameMs", ms(s - request)),
                Measurement("${prefix}PlanMs", sum(c, "MapNames.plan")),
                Measurement("${prefix}BakeMs", sum(c, "MapNames.bake")),
            )
        }
        val last = cycles.last()
        val cold = cycles.firstOrNull { c -> c.any { it.name == "MapNames.place" } }
        // Where the names thread spent the cycle: running per CPU, or waiting for one.
        val focus = cold ?: last
        val plan = focus.firstOrNull { it.name == "MapNames.plan" }
        val threadStates = if (plan == null) emptyList() else traceSession.query(
            """
            SELECT ts.state AS state, ts.cpu AS cpu, SUM(MIN(ts.ts + ts.dur, ${focus.last().ts}) - MAX(ts.ts, ${plan.ts})) AS d
            FROM thread_state ts
            WHERE ts.utid = (SELECT tt.utid FROM slice s JOIN thread_track tt ON s.track_id = tt.id WHERE s.ts = ${plan.ts} AND s.name = 'MapNames.plan' LIMIT 1)
              AND ts.ts < ${focus.last().ts} AND ts.ts + ts.dur > ${plan.ts}
            GROUP BY ts.state, ts.cpu
            """.trimIndent(),
        ).map { r ->
            val state = r.string("state")
            val name = if (state == "Running") "namesThreadCpu${r.long("cpu")}Ms" else "namesThread${state.replace(Regex("[^A-Za-z]"), "")}Ms"
            name to ms(r.long("d"))
        }.toList().groupBy({ it.first }, { it.second }).map { (k, v) -> Measurement(k, v.sum()) }
        return timings("mapNames", last) + timings("coldNames", cold) + listOf(
            Measurement("mapNamesRequests", last.count { it.name == "MapNames.request" }.toDouble()),
            Measurement("mapNamesShown", cycles.size.toDouble()),
        ) + threadStates + (cold ?: last).groupBy { it.name }.filterKeys { it !in setOf("MapNames.request", "MapNames.shown") }.map { (name, slices) ->
            Measurement("section_${name.removePrefix("MapNames.")}Ms", ms(slices.sumOf { it.dur }))
        }
    }
}
