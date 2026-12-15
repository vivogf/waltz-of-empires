package io.github.ray.greatpowers.benchmark

import android.content.Intent
import android.graphics.PointF
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMacrobenchmarkApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Frame timing of map zoom and pan on the start position (units, labels, territory fill).
 * The map zooms by the ratio of the finger spans, so a two-finger gesture whose span grows
 * from d to 4·d takes the map from 1× to 4× (through the 2.2×–3.1× crossfade band).
 * The farthest zoom is [farZoom] (the map with its frame on the table), below fit-screen.
 *
 * - [zoom]: pinch farthest → 4× → farthest, twice per iteration.
 * - [pan]: at about 2×, one-finger vertical drags; at 4×, drags along both axes with range.
 *   With the 38% order panel the OPPO has some horizontal range at 2× too, but the required
 *   tour uses its larger vertical range. Always derive distances from the actual map area.
 *   Each drag stays inside the free range of the map, so the map moves by the full drag
 *   length, and the test checks that move on a province or unit node after every drag. Each
 *   exercised axis gets at least two map-area lengths of map movement per zoom level.
 *   The geometry and every drag are written to `pan-geometry.json` in the test output.
 *
 * S8 (architecture §13): the map fills the screen under the Game HUD. Each iteration opens the
 * game (New game once, then Continue), sets zoom 1 with the map's "Show the whole map" action
 * (the map is then centred, which the drag ranges rely on), and keeps every gesture start point
 * clear of the HUD bounds. With the instrumentation argument `arc true` the order arc of the
 * London fleet stays open during the scripts (the selection camera's zoom-in is undone with the
 * same action before they start). The gfxinfo branch also checks that the HUD is
 * shown after every iteration and saves screenshots of the first one.
 *
 * With `entry fixture` (benchmark build only, classical) each iteration opens the F-PERF position
 * through the benchmark-only `AnimationBenchmarkActivity` instead of New game: the game is
 * transient, so no save is written. With `results true` as well it then plays that turn and runs
 * the scripts with the turn results shown.
 */
@RunWith(AndroidJUnit4::class)
class MapZoomPanBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    /**
     * The farthest zoom of the build under test, where "Show the whole map" leaves the map:
     * instrumentation argument `farZoom`, for builds from before the table (1.0).
     */
    private val farZoom get() = InstrumentationRegistry.getArguments().getString("farZoom")?.toFloatOrNull() ?: FAR_ZOOM

    /** The map under test: instrumentation argument `variant` (classical by default, or wwii). */
    private val variant: BenchVariant by lazy { BenchVariant.of(InstrumentationRegistry.getArguments().getString("variant")) }

    /**
     * Centres of the province nodes shown whole at the farthest zoom, read before the arc opens; the
     * yardstick of the zoom (see [zoomNow]).
     */
    private var provincesAtFar: Map<String, Pt> = emptyMap()

    /** Side of a whole province node at the farthest zoom; nodes are never smaller at a nearer zoom. */
    private var nodeSideAtFar = 1

    /** The zoom last read from the screen. */
    private var currentZoom = 1f
    private val zoomReads = JSONArray()
    private var failures = 0
    private var firstRecord: PanRecord? = null
    private val iterationTotals = JSONArray()
    private val gfxinfoFallback get() = InstrumentationRegistry.getArguments().getString("gfxinfo") == "true"
    private val arcOpen get() = InstrumentationRegistry.getArguments().getString("arc") == "true"
    private val fixture get() = InstrumentationRegistry.getArguments().getString("entry") == "fixture"
    private val resultsShown get() = InstrumentationRegistry.getArguments().getString("results") == "true"
    /** Output file prefix: the map when it is not classical, then `fixture-`, `results-` and `arc-` by run. */
    private val prefix get() = (if (variant.id == BenchVariant.CLASSICAL.id) "" else "${variant.id}-") +
        (if (fixture) "fixture-" else "") + (if (resultsShown) "results-" else "") + if (arcOpen) "arc-" else ""
    private var iteration = 0

    /** Bounds of the overlays shown in this iteration (HUD, and the arc when it is open). */
    private var overlays: List<Pair<String, Rect>> = emptyList()
    private val hudLog = JSONArray()

    @Test
    fun zoom() = measure("zoom", setup = {
        openMapAt1x()
        checkPinch(MAX_ZOOM / farZoom)
        repeat(2) { pinch(farZoom / MAX_ZOOM) }
        settle()
        awaitZoom(farZoom, "the setup pinches back").let { check(near(it, farZoom)) { "setup did not return to the farthest zoom: ${it}x" } }
    }) {
        repeat(2) { round ->
            if (round == 0) snap("zoom-far")
            pinch(MAX_ZOOM / farZoom)
            if (gfxinfoFallback) awaitZoom(MAX_ZOOM, "the zoom tour pinch to 4x").let { check(near(it, MAX_ZOOM)) { "zoom tour did not reach 4x: ${it}x" } }
            if (round == 0) snap("zoom-4x")
            pinch(farZoom / MAX_ZOOM)
            if (gfxinfoFallback) awaitZoom(farZoom, "the zoom tour pinch to ${farZoom}x").let { check(near(it, farZoom)) { "zoom tour did not return to the farthest zoom: ${it}x" } }
        }
    }

    @Test
    fun pan() = measure("pan", setup = { openMapAt1x(); checkPinch(2f / farZoom) }) {
        val rec = PanRecord(geometry(), keepDrags = firstRecord == null, overlays)
        if (firstRecord == null) firstRecord = rec
        panTour(rec)
        // A bit more than 2× so that the zoom ends at the 4× limit, not a few per cent below it.
        pinch(2.2f)
        val first = awaitZoom(MAX_ZOOM, "the pinch to 4x")
        if (!near(first, MAX_ZOOM)) {
            // A ColorOS freeze of this process can cut the pinch short; the zoom is capped, so
            // pinching again ends at 4× too.
            Log.w(TAG, "pinch to 4x ended at ${first}x; pinching again")
            pinch(2.2f)
            awaitZoom(MAX_ZOOM, "the second pinch to 4x").let { check(near(it, MAX_ZOOM)) { "pinch to 4x zoomed the map to ${it}x" } }
        }
        snap("pan-4x")
        panTour(rec)
        iterationTotals.put(rec.totals())
        outputDir()?.let { File(it, "${prefix}pan-geometry.json").writeText(firstRecord!!.toJson(iterationTotals).toString(1)) }
    }

    // ColorOS 12 (CPH2477) rejects `cmd package compile`, and the profile reset of None/Partial
    // reinstalls the app from the device shell, which opens a Play Protect dialog. Ignore() skips both.
    @OptIn(ExperimentalMacrobenchmarkApi::class)
    private fun measure(name: String, setup: MacrobenchmarkScope.() -> Unit, block: MacrobenchmarkScope.() -> Unit) {
        val iterations = InstrumentationRegistry.getArguments().getString("iterations")?.toIntOrNull() ?: ITERATIONS
        if (gfxinfoFallback) {
            val scope = MacrobenchmarkScope(TARGET_PACKAGE, true)
            val file = "$prefix$name"
            repeat(iterations) { i ->
                iteration = i
                scope.setup()
                if (i == 0) saveMeminfo("$file-meminfo-before.txt")
                hudCheck(scope, "$file setup $i")
                snap("$name-setup")
                outputDir()?.let { dir ->
                    File(dir, "$file-gfxinfo-reset-$i.txt").writeText(scope.device.executeShellCommand("dumpsys gfxinfo $TARGET_PACKAGE reset"))
                }
                scope.block()
                // The full histogram covers every frame; framestats lists only the last 120.
                outputDir()?.let { dir ->
                    File(dir, "$file-gfxinfo-$i.txt").writeText(
                        scope.device.executeShellCommand("dumpsys gfxinfo $TARGET_PACKAGE framestats"))
                }
                hudCheck(scope, "$file end $i")
                if (i == iterations - 1) saveMeminfo("$file-meminfo-after.txt")
                outputDir()?.let {
                    File(it, "$file-hud.json").writeText(hudLog.toString(1))
                    File(it, "$file-zoom-reads.json").writeText(zoomReads.toString(1))
                }
            }
            return
        }
        var done = 0
        rule.measureRepeated(
            packageName = TARGET_PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            iterations = iterations,
            compilationMode = CompilationMode.Ignore(),
            startupMode = null,
            setupBlock = {
                setup()
                if (done == 0) saveMeminfo("$name-meminfo-before.txt")
            },
            measureBlock = {
                block()
                // The rule stops the app after the last iteration, so "after" is read inside it,
                // once the gestures are over (dumpsys draws no frames in the app).
                if (++done == iterations) saveMeminfo("$name-meminfo-after.txt")
            },
        )
    }

    private fun outputDir(): File? = BenchmarkUi.outputDir()

    /** A screenshot of the first iteration (no app frame is drawn for it). */
    private fun snap(name: String) {
        if (!gfxinfoFallback || iteration != 0) return
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        outputDir()?.let { device.takeScreenshot(File(it, "$prefix$name.png")) }
    }

    /**
     * Fails unless the Game HUD is shown, and in the arc run the arc too while London's unit token
     * lies fully inside the map area. The app hides the arc while the token's centre is off
     * screen, and a token cut by the area edge may have its centre on either side; records the check.
     * When the token comes back on screen the arc shows again a moment later, so a problem is read
     * again for up to [NODE_WAIT_MS] before the check fails.
     */
    private fun hudCheck(scope: MacrobenchmarkScope, at: String) {
        val start = SystemClock.uptimeMillis()
        var unitShown: Boolean
        var problem: String?
        while (true) {
            unitShown = arcOpen && scope.arcUnitShown()
            // The turn results replace the order line and Ready until «Дальше».
            problem = if (resultsShown) RESULTS_HUD.filter { !scope.device.hasObject(By.res(it)) }.takeIf { it.isNotEmpty() }?.let { "turn results HUD missing: $it" }
                else BenchmarkUi.hudVisible(scope.device, unitShown)
            if (problem == null || SystemClock.uptimeMillis() - start > NODE_WAIT_MS) break
            Thread.sleep(OVERLAY_POLL_MS)
        }
        hudLog.put(
            JSONObject().put("at", at).put("hudVisible", problem == null).put("problem", problem ?: JSONObject.NULL)
                .put("waitedMs", SystemClock.uptimeMillis() - start)
                .apply { if (arcOpen) put("arcUnitOnScreen", unitShown) },
        )
        if (problem != null) failWithDump("hud", "$at: $problem")
    }

    /** True while the arc unit's token lies fully inside the map area: the app shows the arc then. */
    private fun MacrobenchmarkScope.arcUnitShown(): Boolean {
        val area = mapBounds()
        return device.findObject(By.res(variant.arcUnit))?.visibleBounds?.let { r ->
            r.left > area.left && r.top > area.top && r.right < area.right && r.bottom < area.bottom
        } == true
    }

    /** `dumpsys meminfo` of the app into the additional test output dir (copied to the host by Gradle). */
    private fun saveMeminfo(file: String) {
        val dir = outputDir() ?: return
        val text = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).executeShellCommand("dumpsys meminfo $TARGET_PACKAGE")
        File(dir, file).writeText(text)
    }

    /**
     * Starts the app afresh and opens a game of [variant] (classical England or wwii Britain) in Game
     * mode: the first time through New game, later through Continue (the same game, still in its
     * first Spring, so the owner's saved
     * games get one new entry per run). Then zoom 1, centred, and in the arc run the London arc.
     */
    private fun MacrobenchmarkScope.openMapAt1x() {
        // A misspelt value must not fall back to New game: that writes a save on the phone.
        val args = InstrumentationRegistry.getArguments()
        check(args.getString("entry") in setOf(null, "fixture")) { "entry must be fixture or absent: ${args.getString("entry")}" }
        check(args.getString("results") in setOf(null, "true", "false")) { "results must be true or false: ${args.getString("results")}" }
        // Every iteration starts from the same fresh process (tile caches empty, memory not grown).
        killProcess()
        if (fixture) {
            check(variant.id == BenchVariant.CLASSICAL.id) { "entry fixture: the F-PERF position is classical" }
            check(!(resultsShown && arcOpen)) { "results true has no order arc: the results replace the orders" }
            startActivityAndWait(Intent().setClassName(TARGET_PACKAGE, "${BenchmarkUi.NAMESPACE}.AnimationBenchmarkActivity"))
            BenchmarkUi.dismissImmersiveNotice(device)
            BenchmarkUi.waitGame(device)
        } else {
            check(!resultsShown) { "results true needs entry fixture" }
            // wwii is hidden from the New game sheet without the extra.
            startActivityAndWait { if (variant.id != BenchVariant.CLASSICAL.id) it.putExtra(BenchmarkUi.ALL_MAPS_EXTRA, "true") }
            BenchmarkUi.dismissImmersiveNotice(device)
            BenchmarkUi.waitFor(device, HOME_CARD, "Home card")
            val resume = if (gameOpened) device.findObject(By.res(CONTINUE)) else null
            if (resume != null) {
                val label = resume.text ?: resume.contentDescription ?: resume.children.joinToString(" ") { it.text ?: "" }
                Log.i(TAG, "Continue: $label")
                resume.click()
            } else {
                BenchmarkUi.startNewGame(device, variant.id, variant.power, LEVEL)
            }
            gameOpened = true
            BenchmarkUi.waitGame(device)
        }
        val phase = device.findObject(By.res("phase-label"))?.text.orEmpty()
        check(phase.contains(variant.year)) { "the game is not in ${variant.year}: $phase" }
        if (resultsShown) playTurn()
        // A game opens at cover-width; the action sets the farthest zoom with the map centred.
        BenchmarkUi.fitWhole(device)
        // Level-0 tiles of both styles decode in the background after the map appears.
        settle()
        currentZoom = farZoom
        readProvincesAtFar()
        if (arcOpen) {
            val unit = checkNotNull(device.findObject(By.res(variant.arcUnit))) { "${variant.arcUnit} not on screen" }
            BenchmarkUi.tap(unit.visibleBounds)
            BenchmarkUi.waitFor(device, BenchmarkUi.ORDER_ARC, "order arc")
            // The selection camera zooms in on London and its targets; back to the farthest zoom (the arc
            // stays open), the start of every script.
            settle()
            BenchmarkUi.fitWhole(device)
            settle()
            snap("arc-open")
        }
        overlays = BenchmarkUi.overlayRects(device, BenchmarkUi.HUD_TAGS + RESULTS_TAGS)
    }

    /**
     * Ready on the fixture (every order is entered, so the turn starts at once), then waits until the
     * animation is over and the turn results show.
     */
    private fun MacrobenchmarkScope.playTurn() {
        BenchmarkUi.tap(checkNotNull(device.findObject(By.res("btn:ready"))) { "Ready not on screen" }.visibleBounds)
        // A short animation can end between two polls; the results then show at once.
        BenchmarkUi.await("animation start") { device.hasObject(By.res("btn:skip-anim")) || device.hasObject(By.res(RESULTS_PANEL)) }
        BenchmarkUi.await("animation end") { !device.hasObject(By.res("btn:skip-anim")) }
        BenchmarkUi.await("turn results") { device.hasObject(By.res(RESULTS_PANEL)) }
        settle()
    }

    /** HUD bounds of this iteration plus the arc chips' current bounds (they move with their unit). */
    private fun MacrobenchmarkScope.currentOverlays(): List<Pair<String, Rect>> =
        if (arcOpen) overlays + BenchmarkUi.overlayRects(device, BenchmarkUi.ARC_CHIPS) else overlays

    /**
     * Waits until tile decoding and overlay baking are over. On the OPPO a trace that starts while
     * the app is still busy after a gesture often lacks the RenderThread name, and FrameTimingMetric
     * then fails with "no renderthread slices" although the app draws frames.
     */
    private fun MacrobenchmarkScope.settle() {
        Thread.sleep(SETTLE_MS)
        device.waitForIdle()
    }

    private fun MacrobenchmarkScope.mapBounds(): Rect =
        checkNotNull(device.findObject(By.res(MAP))) { "map not on screen" }.visibleBounds

    /** The map area and the size of the map in it at 1× (fit-screen), from the app's map.json of the variant. */
    private fun MacrobenchmarkScope.geometry(): Geometry {
        val area = mapBounds()
        val (w, h) = mapSize(variant.id)
        val fit = min(area.width().toFloat() / w, area.height().toFloat() / h)
        return Geometry(area, w * fit, h * fit)
    }

    /**
     * Two-finger gestures that change the zoom by [ratio] around the map centre, so the map stays
     * centred. The fingers move on opposite sides of the centre along one line of [PINCH_ANGLES],
     * inside the band of that line that is clear of the overlays (top bar, side rail, arc chips)
     * and at least [MIN_PINCH_SPAN] / 2 from the centre: the arc chips can cover the centre itself.
     * When the band is too short for [ratio] in one gesture, the zoom change is split into equal
     * pinches, and the overlays are read again before each one (the arc chips move with London).
     */
    private fun MacrobenchmarkScope.pinch(ratio: Float) {
        var left = ratio
        var parts = 0
        while (!PinchGeometry.done(left)) {
            val b = mapBounds()
            val cx = b.exactCenterX()
            val cy = b.exactCenterY()
            val covers = stableOverlays().map { it.second.box() }
            val band = checkNotNull(PinchGeometry.band(b.box(), cx, cy, covers, PINCH_ANGLES, REACH_STEP, EDGE_MARGIN, MIN_PINCH_SPAN)) {
                "no pinch line through the map centre has a band clear of the overlays: $covers"
            }
            val part = checkNotNull(PinchGeometry.nextPart(left, band)) { "band $band allows no pinch" }
            check(++parts <= MAX_PINCH_PARTS) {
                "a pinch by $ratio needs more than $MAX_PINCH_PARTS parts: clear band ${band.inner.roundToInt()}-${band.outer.roundToInt()} px at ${band.angle} deg"
            }
            if (parts > 1 || part != left) Log.i(TAG, "pinch by $ratio: part $parts by $part in band ${band.inner.roundToInt()}-${band.outer.roundToInt()} px at ${band.angle} deg")
            val (d0, d1) = PinchGeometry.spans(part, band)
            fun finger(sign: Float) = List(GESTURE_STEPS + 1) { i ->
                val r = sign * (d0 + (d1 - d0) * i / GESTURE_STEPS) / 2
                PointF(cx + r * band.ux, cy + r * band.uy)
            }
            BenchmarkUi.inject(listOf(finger(-1f), finger(1f)))
            left /= part
        }
    }

    /**
     * [currentOverlays] once two reads in a row agree: after a pinch or a drag the arc chips' bounds follow London
     * with a delay. Reads without chips while London's token is on screen do not count: the arc shows again a
     * moment after the token comes back. Without the arc the overlays do not move.
     */
    private fun MacrobenchmarkScope.stableOverlays(): List<Pair<String, Rect>> {
        if (!arcOpen) return overlays
        device.waitForIdle()
        val end = SystemClock.uptimeMillis() + NODE_WAIT_MS
        var last = currentOverlays()
        while (true) {
            Thread.sleep(OVERLAY_POLL_MS)
            val now = currentOverlays()
            if (now == last && (now.size > overlays.size || !arcUnitShown())) return now
            if (SystemClock.uptimeMillis() > end) {
                Log.w(TAG, "arc chips still moving or missing after $NODE_WAIT_MS ms; using the last read: $now")
                return now
            }
            last = now
        }
    }

    /**
     * Pinches by [ratio] from the farthest zoom and checks that the map zoomed by that much: the
     * distance between two whole province nodes scales with the zoom.
     */
    private fun MacrobenchmarkScope.checkPinch(ratio: Float) {
        pinch(ratio)
        // Compose sends accessibility bounds with a delay; read them after the last frame.
        settle()
        val got = awaitZoom(farZoom * ratio, "a pinch by $ratio", CHECK_TOLERANCE)
        check(abs(got / farZoom - ratio) < ratio * CHECK_TOLERANCE) { "pinch by $ratio zoomed the map by ${got / farZoom} (${got}x)" }
    }

    /**
     * Reads the zoom from the screen until a reading is within [tolerance] of [expected] or
     * [NODE_WAIT_MS] pass (one more read after the deadline: a freeze can outlast it). The last
     * reading becomes [currentZoom] and is returned; a zoom from before the gesture is never
     * returned. Fails with "zoom not readable", and saves a screenshot and a UI dump, when no
     * reading succeeds.
     */
    private fun MacrobenchmarkScope.awaitZoom(expected: Float, after: String, tolerance: Float = ZOOM_TOLERANCE): Float {
        val end = SystemClock.uptimeMillis() + NODE_WAIT_MS
        var last: ZoomRead? = null
        while (true) {
            val late = SystemClock.uptimeMillis() > end
            zoomNow()?.let { last = it }
            val read = last
            if (read != null && abs(read.zoom - expected) < expected * tolerance || late) break
            Thread.sleep(POLL_MS)
        }
        val read = last ?: zoomNotReadable(after)
        zoomReads.put(JSONObject().put("after", after).put("expected", expected.toDouble()).put("zoom", read.zoom.toDouble()).put("pair", read.pair))
        Log.i(TAG, "after $after: zoom ${read.zoom}x from ${read.pair} (expected ${expected}x)")
        currentZoom = read.zoom
        return read.zoom
    }

    private class ZoomRead(val zoom: Float, val pair: String)

    private fun MacrobenchmarkScope.zoomNotReadable(after: String): Nothing =
        failWithDump("zoom-not-readable", "zoom not readable after $after: no two whole province nodes known at the farthest zoom are on screen")

    /** Saves a screenshot and a UI dump of the moment to the test output, then fails with [message] and their names. */
    private fun failWithDump(what: String, message: String): Nothing {
        val name = "$prefix$what-${++failures}"
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        outputDir()?.let { runCatching { device.takeScreenshot(File(it, "$name.png")) } }
        BenchmarkUi.dumpUi(device, name)
        error("$message (saved $name.png, ui-$name.xml)")
    }

    /**
     * Centres of the whole province nodes at the farthest zoom, read before anything opens over the map;
     * [zoomNow] compares node distances with them.
     */
    private fun MacrobenchmarkScope.readProvincesAtFar() {
        // Every later reading divides by these distances: refresh every node, not only the containers.
        val whole = PinchGeometry.wholeBoxes(mapNodes(refreshMarkers = true).mapValues { it.value.box() }, mapBounds().box())
        provincesAtFar = whole.mapValues { (_, r) -> Pt((r.left + r.right) / 2f, (r.top + r.bottom) / 2f) }
        nodeSideAtFar = (PinchGeometry.nodeSide(whole) ?: 2) - 1
        if (PinchGeometry.zoomPairs(provincesAtFar, provincesAtFar, MIN_PROBE_PX).isEmpty()) zoomNotReadable("Show the whole map")
    }

    /**
     * The zoom from the two whole province nodes farthest apart that were whole at the farthest zoom too, or
     * null if no pair is. The tree walk can return cached bounds; the chosen pair is read again, and only a pair
     * whose fresh bounds match is used. When no cached pair works, the walk refreshes every node.
     */
    private fun MacrobenchmarkScope.zoomNow(): ZoomRead? {
        val area = mapBounds().box()
        for (refresh in listOf(false, true)) {
            val nodes = mapNodes(refreshMarkers = refresh).mapValues { it.value.box() }
            val whole = PinchGeometry.wholeNodes(nodes, area, minSide = nodeSideAtFar)
            for (pair in PinchGeometry.zoomPairs(provincesAtFar, whole, MIN_PROBE_PX).take(ZOOM_PAIR_TRIES)) {
                val fresh = pair.toList().map { tag ->
                    runCatching { device.findObject(By.res(tag))?.visibleBounds?.box() }.getOrNull()
                }
                val now = pair.toList().zip(fresh).mapNotNull { (tag, r) ->
                    r?.takeIf { it == nodes[tag] }?.let { tag to Pt((it.left + it.right) / 2f, (it.top + it.bottom) / 2f) }
                }.toMap()
                if (now.size == 2) return ZoomRead(PinchGeometry.zoom(provincesAtFar, now, pair, farZoom), "${pair.first}-${pair.second}")
            }
        }
        return null
    }

    /**
     * At 2× uses the vertical axis; at 4× uses each axis with at least [MIN_RANGE] free range.
     * The map starts centred (in the middle of its free range r);
     * one cycle drags by +a, −a, −a, +a with a ≤ 0.45·r, so the map never reaches an edge and
     * ends in the middle again. Cycles repeat until the axis has 2 map-area lengths of movement.
     */
    private fun MacrobenchmarkScope.panTour(rec: PanRecord) {
        val g = rec.geometry
        val level = rec.level(currentZoom)
        val areaW = g.area.width().toFloat()
        val areaH = g.area.height().toFloat()
        val rangeX = g.fitWidth * currentZoom - areaW
        val rangeY = g.fitHeight * currentZoom - areaH
        val horizontal = currentZoom > 3f && rangeX >= areaW * MIN_RANGE
        val vertical = rangeY >= areaH * MIN_RANGE
        check(horizontal || vertical) { "at ${currentZoom}x the map is not larger than the map area on any axis" }
        level.put("rangePx", JSONObject().put("x", rangeX.roundToInt()).put("y", rangeY.roundToInt()))
        if (horizontal) sweep(rec, level, true, rangeX, areaW)
        if (vertical) sweep(rec, level, false, rangeY, areaH)
    }

    private fun MacrobenchmarkScope.sweep(rec: PanRecord, level: JSONObject, horizontal: Boolean, range: Float, area: Float) {
        // The finger path runs through the map centre and stays inside the map area, with room
        // left for a node edge that is in view before and after the drag.
        val a = min(range * 0.45f, area * 0.65f)
        val cycles = ceil(2f * area / (4f * a)).toInt()
        var moved = 0
        repeat(cycles) {
            for (sign in intArrayOf(1, -1, -1, 1)) moved += abs(dragChecked(rec, level, horizontal, sign * a, area))
        }
        check(moved >= 2 * area) { "only $moved px of map movement along ${axis(horizontal)} (map area $area px)" }
        level.put(if (horizontal) "movedXPx" else "movedYPx", moved)
    }

    /**
     * A drag by [d] whose move a map node can check. When no node clear of the HUD stays in view
     * for the whole move (the OPPO map area is 720 px tall), it makes two drags of half the
     * distance instead, so the total movement and the end position stay the same.
     */
    private fun MacrobenchmarkScope.dragChecked(rec: PanRecord, level: JSONObject, horizontal: Boolean, d: Float, area: Float): Int =
        drag(rec, level, horizontal, d, mustProbe = abs(d) / 2 < area * MIN_SPLIT)
            ?: (dragChecked(rec, level, horizontal, d / 2, area) + dragChecked(rec, level, horizontal, d / 2, area))

    /**
     * One-finger drag by [d] pixels along one axis, centred on the map area on that axis. Across
     * the axis it takes the line nearest the area centre whose whole finger path misses the HUD.
     * Checks that a map node moved by the same amount, and returns that move; returns null
     * without a drag when no clear line or no map node can check it, unless [mustProbe].
     */
    private fun MacrobenchmarkScope.drag(rec: PanRecord, level: JSONObject, horizontal: Boolean, d: Float, mustProbe: Boolean): Int? {
        val b = rec.geometry.area
        fun fail(why: String): Int? = if (mustProbe) failWithDump("drag", why) else null
        val half = d / 2
        val along = if (horizontal) b.exactCenterX() else b.exactCenterY()
        val acrossLo = if (horizontal) b.top else b.left
        val acrossHi = if (horizontal) b.bottom else b.right
        val acrossMid = if (horizontal) b.exactCenterY() else b.exactCenterX()
        fun pathAt(across: Float) = List(DRAG_STEPS + 1) { i ->
            val p = along - half + d * i / DRAG_STEPS.toFloat()
            if (horizontal) PointF(p.roundToInt().toFloat(), across) else PointF(across, p.roundToInt().toFloat())
        }
        // The arc chips move with London after the preceding drag; a finger that lands on a chip drags the chip.
        val covers = stableOverlays().map { it.second }
        val path = (0..((acrossHi - acrossLo) / LINE_STEP_PX))
            .flatMap { k -> listOf(acrossMid + k * LINE_STEP_PX, acrossMid - k * LINE_STEP_PX) }
            .filter { it > acrossLo + NODE_MARGIN && it < acrossHi - NODE_MARGIN }
            .map(::pathAt)
            .firstOrNull { p -> p.none { pt -> covers.any { it.contains(pt.x.roundToInt(), pt.y.roundToInt()) } } }
            ?: return fail("no line across the map area is clear of the HUD for a drag by $d px along ${axis(horizontal)}")
        val start = path.first()
        val end = path.last()
        val want = (if (horizontal) end.x - start.x else end.y - start.y).roundToInt()
        val edge = Edge(horizontal, want > 0)
        val (tag, before) = probeNode(b, edge, want, covers)
            ?: return fail("no map node edge stays in view for a drag by $want px along ${axis(horizontal)}")
        BenchmarkUi.inject(listOf(path))
        // Drain accessibility events before querying the refreshed marker.
        device.waitForIdle()
        // Read the node again after the deadline too: a freeze of this process can outlast it.
        var after: Int?
        val until = SystemClock.uptimeMillis() + NODE_WAIT_MS
        while (true) {
            after = device.findObject(By.res(tag))?.visibleBounds?.let(edge::of)
            if (after != null && abs(after - before - want) <= NODE_TOLERANCE_PX) {
                // Accessibility bounds may lag a frame behind; take the next reading.
                Thread.sleep(POLL_MS)
                after = device.findObject(By.res(tag))?.visibleBounds?.let(edge::of)
                break
            }
            if (SystemClock.uptimeMillis() > until) break
            Thread.sleep(POLL_MS)
        }
        val got = after?.minus(before)
        if (got == null || abs(got - want) > NODE_TOLERANCE_PX) {
            failWithDump("drag", "drag by $want px along ${axis(horizontal)} from ${start.x.roundToInt()},${start.y.roundToInt()} moved $tag by ${got ?: "nothing (node gone)"}")
        }
        rec.drag(level, horizontal, want, got, tag)
        return got
    }

    /**
     * The edge of a node that leads a drag (the left edge for a drag to the right, and so on).
     * Nodes scale with the map (a province node is 160 px at 4× on the OPPO) and the area edge
     * cuts them, so the test follows one edge that is in view both before and after the drag.
     */
    private class Edge(val horizontal: Boolean, val positive: Boolean) {
        fun of(r: Rect): Int = if (horizontal) (if (positive) r.left else r.right) else (if (positive) r.top else r.bottom)
    }

    /**
     * A map node whose [edge] is inside [area] now and after a move by [shift]; its tag and edge
     * position. The node stays clear of [covers] (the overlays) before and after the move:
     * Compose leaves a node that a control covers out of the accessibility tree.
     */
    private fun probeNode(area: Rect, edge: Edge, shift: Int, covers: List<Rect>): Pair<String, Int>? {
        val lo = (if (edge.horizontal) area.left else area.top) + NODE_MARGIN
        val hi = (if (edge.horizontal) area.right else area.bottom) - NODE_MARGIN
        val mid = (lo + hi - shift) / 2
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        return mapNodes()
            .map { (tag, r) -> tag to edge.of(r) }
            // Province nodes first: a unit node (unit:stp at 2×) once moved 36 px more than the drag.
            .toList().sortedWith(compareBy({ (tag, _) -> !tag.startsWith("province:") }, { (_, e) -> abs(e - mid) }))
            .firstNotNullOfOrNull { (tag, _) ->
                // Refresh only the candidate, not all 100 nodes. Layer-only motion can leave
                // rootInActiveWindow's cached child bounds unchanged after the idle event.
                device.findObject(By.res(tag))?.visibleBounds?.let { r ->
                    val moved = Rect(r).apply { if (edge.horizontal) offset(shift, 0) else offset(0, shift) }
                    val clear = covers.none { Rect.intersects(it, r) || Rect.intersects(it, moved) }
                    edge.of(r).takeIf { clear && it in lo..hi && it + shift in lo..hi }?.let { tag to it }
                }
            }
    }

    /**
     * Screen bounds of every `province:` and `unit:` node, read from one accessibility tree walk.
     * UiObject2 refreshes its node over IPC on every getter, which takes seconds for 100 nodes on the OPPO.
     */
    private fun mapNodes(refreshMarkers: Boolean = false): Map<String, Rect> {
        val out = HashMap<String, Rect>()
        fun walk(node: AccessibilityNodeInfo) {
            // Refresh container child lists too: a cached root can omit markers that entered
            // the viewport after the preceding drag. Refresh only containers, not every marker,
            // unless [refreshMarkers].
            val tag = node.viewIdResourceName
            if (refreshMarkers || tag == null || (!tag.startsWith("province:") && !tag.startsWith("unit:"))) node.refresh()
            node.viewIdResourceName?.takeIf { it.startsWith("province:") || it.startsWith("unit:") }?.let { tag ->
                out[tag] = Rect().also(node::getBoundsInScreen)
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let(::walk)
        }
        InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow?.let(::walk)
        return out
    }
    private fun axis(horizontal: Boolean) = if (horizontal) "x" else "y"
    private fun near(zoom: Float, expected: Float) = abs(zoom - expected) < expected * ZOOM_TOLERANCE
    private fun Rect.box() = Box(left, top, right, bottom)

    private class Geometry(val area: Rect, val fitWidth: Float, val fitHeight: Float)

    /** Pan geometry and drags of one iteration; drag details only for the first iteration. */
    private class PanRecord(val geometry: Geometry, private val keepDrags: Boolean, val overlays: List<Pair<String, Rect>>) {
        private val levels = JSONArray()
        private var dragCount = 0
        private var movedX = 0
        private var movedY = 0

        fun level(zoom: Float): JSONObject {
            val l = JSONObject().put("zoom", (zoom * 100).roundToInt() / 100.0)
                .put("mapSizePx", JSONObject().put("width", (geometry.fitWidth * zoom).roundToInt()).put("height", (geometry.fitHeight * zoom).roundToInt()))
                .put("dragCount", 0)
                .put("drags", JSONArray())
            levels.put(l)
            return l
        }

        fun drag(level: JSONObject, horizontal: Boolean, want: Int, got: Int, node: String) {
            dragCount++
            if (horizontal) movedX += abs(got) else movedY += abs(got)
            level.put("dragCount", level.getInt("dragCount") + 1)
            val axis = if (horizontal) "x" else "y"
            Log.i(TAG, "drag $want px along $axis moved $node by $got px")
            if (keepDrags) level.getJSONArray("drags").put(JSONObject().put("axis", axis).put("dragPx", want).put("mapMovedPx", got).put("node", node))
        }

        fun totals(): JSONObject = JSONObject().put("drags", dragCount).put("mapMovedXPx", movedX).put("mapMovedYPx", movedY)
            .put("levels", JSONArray().apply {
                for (i in 0 until levels.length()) {
                    val l = levels.getJSONObject(i)
                    put(JSONObject().put("zoom", l.get("zoom")).put("drags", l.getInt("dragCount"))
                        .put("movedXPx", l.optInt("movedXPx")).put("movedYPx", l.optInt("movedYPx")))
                }
            })

        fun toJson(iterations: JSONArray): JSONObject = JSONObject()
            .put("mapAreaPx", JSONObject().put("left", geometry.area.left).put("top", geometry.area.top).put("width", geometry.area.width()).put("height", geometry.area.height()))
            .put("fitMapSizePx", JSONObject().put("width", geometry.fitWidth.roundToInt()).put("height", geometry.fitHeight.roundToInt()))
            .put("overlaysPx", JSONArray().apply {
                overlays.forEach { (tag, r) -> put(JSONObject().put("tag", tag).put("left", r.left).put("top", r.top).put("right", r.right).put("bottom", r.bottom)) }
            })
            .put("firstIteration", levels)
            .put("iterations", iterations)
    }

    companion object {
        const val TARGET_PACKAGE = BenchmarkUi.PACKAGE
        private const val TAG = "MapZoomPanBenchmark"
        private const val MAP = "map"
        private const val HOME_CARD = "home-card"
        private const val CONTINUE = "btn:continue"

        /** The turn results panel (a strip at the bottom since the results moved onto the map) and its cards. */
        private const val RESULTS_PANEL = "results-panel"
        private val RESULTS_TAGS = listOf(RESULTS_PANEL, "results-conflict", "results-legend")
        private val RESULTS_HUD = listOf("phase-label", "btn:menu", RESULTS_PANEL)
        private const val LEVEL = "normal"
        private const val ITERATIONS = 5

        /** True once this instrumentation run has started its game; later iterations continue it. */
        private var gameOpened = false
        private const val SETTLE_MS = 2_000L
        private const val MAX_ZOOM = 4f

        /** MapViewport.TABLE_MIN_ZOOM: the farthest zoom of the game map. */
        private const val FAR_ZOOM = 0.9f

        /** An axis is panned when the map is larger than the map area by this share of the area. */
        private const val MIN_RANGE = 0.1f

        /** A drag is not split below this share of the map area. */
        private const val MIN_SPLIT = 0.15f

        /** A zoom reading this close (share of the expected zoom) counts as reached. */
        private const val ZOOM_TOLERANCE = 0.05f

        /** [checkPinch] allows more: touch slop takes a bit of every pinch. */
        private const val CHECK_TOLERANCE = 0.1f

        /** Province nodes nearer than this at the farthest zoom do not measure the zoom (1 px would be 2.5 %). */
        private const val MIN_PROBE_PX = 40f

        /** Node pairs [zoomNow] reads again before it gives up on one tree walk. */
        private const val ZOOM_PAIR_TRIES = 4

        /** A pinch is split into at most this many parts. */
        private const val MAX_PINCH_PARTS = 4

        /** Between two reads of the overlays that must agree after a pinch part. */
        private const val OVERLAY_POLL_MS = 250L

        /** Pinch line angles in degrees, tried in this order. */
        private val PINCH_ANGLES = listOf(0, 20, -20, 40, -40, 60, -60, 90)
        /** Step of the clear-reach search along a pinch line, px. */
        private const val REACH_STEP = 8f
        /** Distance a finger keeps from the map area edge, px. */
        private const val EDGE_MARGIN = 24
        /** The shortest finger distance a pinch may use; touch slop is about 20 px. */
        private const val MIN_PINCH_SPAN = 120f

        /** Step between candidate drag lines across the map area. */
        private const val LINE_STEP_PX = 16

        /** Compose sends accessibility bounds with a delay after a gesture. */
        private const val NODE_WAIT_MS = 3_000L
        private const val POLL_MS = 50L
        private const val NODE_MARGIN = 2
        private const val NODE_TOLERANCE_PX = 2

        /** 120 steps ≈ 1.9 s per pinch. */
        private const val GESTURE_STEPS = 120

        /** Gesture events every 16 ms, as from a 60 Hz touch screen. */
        private const val STEP_MS = 16L

        /** 40 steps ≈ 0.65 s per drag. */
        private const val DRAG_STEPS = 40

        /** Width and height in map pixels of [variant]'s map, from the app's map.json. */
        fun mapSize(variant: String): Pair<Int, Int> {
            val app = InstrumentationRegistry.getInstrumentation().context.createPackageContext(TARGET_PACKAGE, 0)
            val path = "composeResources/io.github.ray.greatpowers.shared.resources/files/maps/$variant/map.json"
            val json = JSONObject(app.assets.open(path).bufferedReader().use { it.readText() })
            return json.getInt("width") to json.getInt("height")
        }
    }
}

/**
 * A map the benchmark plays (instrumentation argument `variant`): the New game card [id], the
 * [power] it plays, the [year] a new game starts in and the unit whose arc the arc run opens.
 */
internal class BenchVariant(val id: String, val power: String, val year: String, val arcUnit: String) {
    companion object {
        val CLASSICAL = BenchVariant("classical", "England", "1901", "unit:lon")

        /** World War II: 166 provinces, the most border length of the shipped maps. */
        val WWII = BenchVariant("wwii", "Britain", "1938", "unit:lon")

        fun of(id: String?): BenchVariant = when (id ?: CLASSICAL.id) {
            CLASSICAL.id -> CLASSICAL
            WWII.id -> WWII
            else -> error("variant $id: MapZoomPanBenchmark plays classical or wwii")
        }
    }
}
