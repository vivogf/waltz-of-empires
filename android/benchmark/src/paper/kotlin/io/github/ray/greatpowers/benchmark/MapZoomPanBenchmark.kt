package io.github.ray.greatpowers.benchmark

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

/** The paper-only build runs in .measure; it never starts or injects input into the owner app. */
@RunWith(AndroidJUnit4::class)
class MapZoomPanBenchmark {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private val args = InstrumentationRegistry.getArguments()
    private val farZoom = 0.9f

    init {
        check(args.getString("app") == MEASURE && app.packageName == MEASURE &&
            Process.myUid() == app.applicationInfo.uid) { "PAPER_TARGET: runner must be in $MEASURE" }
    }

    @Test
    fun zoom() {
        check(args.getString("entry") == "fixture" && args.getString("variant") == "classical" &&
            args.getString("gfxinfo") == "true" && args.getString("iterations") == "1")
        val results = when (args.getString("results")) {
            "true" -> true
            "false" -> false
            else -> error("pass results true or false")
        }
        val label = requireNotNull(args.getString("paperLabel"))
        require(label.matches(Regex("paper-[A-Za-z0-9_-]+")))
        val output = File(checkNotNull(app.getExternalFilesDir(null)), label)
        check(output.mkdir()) { "cannot create new output directory $output" }
        val acks = LinkedBlockingQueue<String>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.getStringExtra("label") == label) intent.getStringExtra("phase")?.let(acks::add)
            }
        }
        val filter = IntentFilter(ACK)
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, "android.permission.DUMP", null, Context.RECEIVER_EXPORTED)
        else app.registerReceiver(receiver, filter, "android.permission.DUMP", null)
        try {
            startFixture()
            if (args.getString("expectReliefOff") == "true") {
                // Read the same preference and default as B's PrefAppSettings. A has no relief setting.
                check(!app.getSharedPreferences("greatpowers", Context.MODE_PRIVATE).getBoolean("relief_near", false)) {
                    "PAPER_RELIEF: map relief is on"
                }
                Log.i(TAG, "PAPER_RELIEF: map relief is off")
            }
            waitFor("map") { exists("map") }
            check(exists("phase-label")) { "fixture has no phase label" }
            if (results) {
                tap(box(node("btn:ready")))
                waitFor("turn results") { exists("results-panel") && !exists("btn:skip-anim") }
            }
            requireFocus()
            val map = node("map")
            val fit = map.config.getOrNull(SemanticsActions.CustomActions)?.singleOrNull()
                ?: error("map has no single Fit action")
            requireFocus()
            check(compose.runOnUiThread { fit.action() }) { "Fit action failed" }
            Thread.sleep(2_000)
            val base = provinces()
            check(PinchGeometry.zoomPairs(base, base, 40f).isNotEmpty()) { "no far-zoom province pair" }
            val overlays = tagged { it in COVER_TAGS }.map(::box)
            val area = box(node("map"))
            var current = farZoom
            val readings = JSONArray()
            fun change(expected: Float) {
                pinch(area, overlays, expected / current)
                waitFor("zoom $expected") {
                    val now = provinces()
                    val pair = PinchGeometry.zoomPairs(base, now, 40f).firstOrNull() ?: return@waitFor false
                    val zoom = PinchGeometry.zoom(base, now, pair, farZoom)
                    if (abs(zoom - expected) >= expected * 0.05f) return@waitFor false
                    current = zoom
                    readings.put(JSONObject().put("expected", expected).put("zoom", zoom))
                    true
                }
            }
            change(4f)
            change(farZoom)
            val hud = JSONArray()
            fun checkHud(at: String) {
                val tags = listOf("phase-label", "btn:menu", if (results) "results-panel" else "btn:ready")
                val missing = tags.filterNot(::exists)
                check(missing.isEmpty()) { "$at: missing HUD tags $missing" }
                hud.put(JSONObject().put("at", at).put("hudVisible", true))
            }
            val prefix = if (results) "fixture-results-zoom" else "fixture-zoom"
            checkHud("setup")
            handshake(output, acks, "ready")
            repeat(2) { change(4f); change(farZoom) }
            handshake(output, acks, "finished")
            checkHud("end")
            File(output, "$prefix-hud.json").writeText(hud.toString(1))
            File(output, "$prefix-zoom-reads.json").writeText(readings.toString(1))
        } finally {
            app.unregisterReceiver(receiver)
        }
    }

    @Test
    fun guardRejectsForeignWindow() {
        assumeTrue("emulator only", Build.HARDWARE in setOf("ranchu", "goldfish"))
        startFixture()
        waitFor("measurement focus") { hasFocus() }
        app.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitFor("foreign Settings window") { !hasFocus() }
        val blocked = runCatching { tap(Box(0, 0, 10, 10)) }.exceptionOrNull()
        check(blocked is IllegalStateException && blocked.message?.startsWith("PAPER_FOREGROUND:") == true)
        Log.i(TAG, "PAPER_TEST: foreign window blocked before gesture")

        // Exercise platform enforcement, even if focus changes after our check.
        val now = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 320f, 340f, 0)
        val rejected = try {
            runCatching { instrumentation.sendPointerSync(down) }.exceptionOrNull()
        } finally {
            down.recycle()
        }
        check(rejected is SecurityException || rejected is IllegalArgumentException &&
            rejected.message?.contains("was not directed at a window owned by uid") == true) {
            "PAPER_UID_TEST: unexpected input result $rejected"
        }
        check(!hasFocus()) { "foreign window is no longer in front" }
        Log.i(TAG, "PAPER_UID_TEST: foreign window rejected ACTION_DOWN: $rejected")
    }

    private fun startFixture() {
        app.startActivity(Intent().setClassName(MEASURE, "$NAMESPACE.AnimationBenchmarkActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitFor("fixture window focus") { hasFocus() }
    }

    private fun handshake(out: File, acks: LinkedBlockingQueue<String>, phase: String) {
        requireFocus()
        File(out, "$phase.marker").writeText("$phase\n")
        check(acks.poll(15, TimeUnit.SECONDS) == phase) { "no host gfxinfo acknowledgement for $phase" }
    }

    private fun waitFor(name: String, condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 15_000
        while (!condition()) {
            check(SystemClock.uptimeMillis() < until) { "timed out waiting for $name" }
            Thread.sleep(40)
        }
    }

    private fun node(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
    private fun exists(tag: String) = tagged { it == tag }.isNotEmpty()
    private fun tagged(predicate: (String) -> Boolean): List<SemanticsNode> =
        compose.onAllNodes(SemanticsMatcher("paper tag") { it.config.getOrNull(SemanticsProperties.TestTag)?.let(predicate) == true },
            useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)

    private fun box(node: SemanticsNode): Box {
        val r = node.boundsInWindow
        val onScreen = IntArray(2)
        val inWindow = IntArray(2)
        compose.runOnUiThread {
            val decor = checkNotNull(resumedGame()?.window?.decorView) { "no resumed game" }
            decor.getLocationOnScreen(onScreen)
            decor.getLocationInWindow(inWindow)
        }
        val x = onScreen[0] - inWindow[0]
        val y = onScreen[1] - inWindow[1]
        return Box(x + r.left.roundToInt(), y + r.top.roundToInt(), x + r.right.roundToInt(), y + r.bottom.roundToInt())
    }

    private fun provinces(): Map<String, Pt> = PinchGeometry.wholeNodes(
        tagged { it.startsWith("province:") }.associate { it.config[SemanticsProperties.TestTag] to box(it) }, box(node("map")),
    )

    private fun resumedGame(): Activity? = ActivityLifecycleMonitorRegistry.getInstance()
        .getActivitiesInStage(Stage.RESUMED).lastOrNull { it.javaClass.name == "$NAMESPACE.MainActivity" }

    private fun hasFocus() = compose.runOnUiThread { resumedGame()?.hasWindowFocus() == true }
    private fun requireFocus() = check(hasFocus()) { "PAPER_FOREGROUND: $MEASURE has no focused window" }

    private fun tap(box: Box) {
        val point = Pt((box.left + box.right) / 2f, (box.top + box.bottom) / 2f)
        inject(listOf(listOf(point, point)), 0)
    }

    private fun pinch(area: Box, covers: List<Box>, ratio: Float) {
        val cx = (area.left + area.right) / 2f
        val cy = (area.top + area.bottom) / 2f
        val band = checkNotNull(PinchGeometry.band(area, cx, cy, covers, ANGLES, 4f, 24, 120f))
        var left = ratio
        var parts = 0
        while (!PinchGeometry.done(left)) {
            val part = checkNotNull(PinchGeometry.nextPart(left, band))
            check(++parts <= 12) { "cannot fit pinch" }
            val (a, b) = PinchGeometry.spans(part, band)
            fun finger(sign: Int) = List(121) { i ->
                val r = sign * (a + (b - a) * i / 120) / 2
                Pt(cx + r * band.ux, cy + r * band.uy)
            }
            inject(listOf(finger(-1), finger(1)), 16)
            left /= part
        }
    }

    private fun inject(paths: List<List<Pt>>, stepMs: Long) {
        requireFocus()
        Log.i(TAG, "PAPER_GESTURE_BEGIN")
        val props = Array(paths.size) { id -> MotionEvent.PointerProperties().apply { this.id = id; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val downTime = SystemClock.uptimeMillis()
        fun send(action: Int, step: Int, count: Int) {
            val coords = Array(count) { n -> MotionEvent.PointerCoords().apply {
                x = paths[n][step].x; y = paths[n][step].y; pressure = 1f; size = 1f
            } }
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, count, props, coords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            try {
                // A rejected event propagates to JUnit immediately. Do not send another event.
                instrumentation.sendPointerSync(event)
            } finally {
                event.recycle()
            }
        }
        val last = paths.first().lastIndex
        fun pointer(action: Int, index: Int) = action or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        send(MotionEvent.ACTION_DOWN, 0, 1)
        for (id in 1 until paths.size) send(pointer(MotionEvent.ACTION_POINTER_DOWN, id), 0, id + 1)
        for (step in 1..last) {
            if (stepMs > 0) Thread.sleep(stepMs)
            send(MotionEvent.ACTION_MOVE, step, paths.size)
        }
        for (id in paths.lastIndex downTo 1) send(pointer(MotionEvent.ACTION_POINTER_UP, id), last, id + 1)
        send(MotionEvent.ACTION_UP, last, 1)
    }

    companion object {
        // The app id names the installed package; activity classes keep the Kotlin namespace.
        private const val APP_ID = "com.waltzofempires"
        private const val NAMESPACE = "io.github.ray.greatpowers"
        private const val MEASURE = "$APP_ID.measure"
        private const val ACK = "$MEASURE.PAPER_ACK"
        private const val TAG = "MapZoomPanBenchmark"
        private val ANGLES = listOf(0, 20, -20, 40, -40, 60, -60, 90)
        private val COVER_TAGS = setOf("top-bar-glass", "rail", "menu-glass", "ready-glass", "restore-glass",
            "order-line-glass", "top-bar", "phase-pill", "phase-label", "power-label", "btn:hide-hud",
            "btn:show-hud", "btn:menu", "unit-column", "orders-handle", "btn:ready", "prompt-pill",
            "hint-pill", "order-pill", "btn:skip-anim", "sheet:orders", "sheet:menu",
            "results-panel", "results-conflict", "results-legend")
    }
}
