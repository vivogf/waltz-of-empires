package io.github.ray.greatpowers.benchmark

import android.graphics.PointF
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import java.util.regex.Pattern

/** UI steps shared by the OPPO frame benchmarks; every step works on release, benchmark and debug builds. */
internal object BenchmarkUi {
    /** The applicationId of the app under test. */
    const val PACKAGE = "com.waltzofempires"

    /** The Kotlin namespace: activity class names start with it, not with [PACKAGE]. */
    const val NAMESPACE = "io.github.ray.greatpowers"
    private const val TAG = "BenchmarkUi"
    const val TIMEOUT_MS = 20_000L

    /**
     * Launch extra that makes the benchmark build offer every map for a new game; without it the
     * New game sheet shows only the classic maps (RELEASE_MAPS). Release builds ignore it.
     */
    const val ALL_MAPS_EXTRA = "allMaps"

    /** The same extra for `am start`. */
    const val ALL_MAPS_AM_ARG = "--es $ALL_MAPS_EXTRA true"

    /**
     * HUD elements of Game mode (architecture §13). Gestures start outside their bounds. The frame's
     * glass panels ("…-glass", "rail") reach the screen edges and cover more than their controls,
     * so they come first; the controls' tags and the older HUDs' ("order-pill", "power-label") stay
     * so one harness measures builds on both sides of a HUD change. A tag not on screen adds nothing.
     */
    val HUD_TAGS = listOf(
        "top-bar-glass", "rail", "menu-glass", "ready-glass", "restore-glass", "order-line-glass",
        "top-bar", "phase-pill", "phase-label", "power-label", "btn:hide-hud", "btn:show-hud", "btn:menu",
        "unit-column", "orders-handle", "btn:ready", "prompt-pill", "hint-pill", "order-pill", "btn:skip-anim",
        "sheet:orders", "sheet:menu",
    )
    const val ORDER_ARC = "order-arc"

    /** The round chips of the order arc, the disabled ones too: the parts of the arc that take touches. */
    val ARC_CHIPS: Pattern = Pattern.compile("order-(type|off):.*")

    /** Extra margin around overlay bounds that a gesture start point keeps clear of. */
    private const val OVERLAY_MARGIN = 24

    /** The confirm button of Android's one-time immersive notice ("Viewing full screen"). */
    private val CONFIRM = Pattern.compile("(?i)(got it|понятно|ок|ok|ясно)")

    fun outputDir(): File? {
        val dir = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let(::File)
            ?: InstrumentationRegistry.getInstrumentation().context.getExternalFilesDir(null)
            ?: return null
        dir.mkdirs()
        return dir
    }

    /**
     * Taps the confirm button of the system "Viewing full screen" notice if it shows. The app hides
     * the system bars, and Android shows this notice once per app; the tap only answers that notice.
     */
    fun dismissImmersiveNotice(device: UiDevice, waitMs: Long = 1_500): Boolean {
        val button = device.wait(Until.findObject(By.pkg("com.android.systemui").text(CONFIRM)), waitMs) ?: return false
        Log.i(TAG, "system notice: tapping '${button.text}'")
        button.click()
        device.waitForIdle()
        return true
    }

    /** Writes the window hierarchy to the test output, for a step that did not find its element. */
    fun dumpUi(device: UiDevice, name: String) {
        runCatching { outputDir()?.let { device.dumpWindowHierarchy(File(it, "ui-$name.xml")) } }
    }

    fun waitFor(device: UiDevice, tag: String, what: String = tag) {
        if (device.wait(Until.hasObject(By.res(tag)), TIMEOUT_MS) != true) {
            dumpUi(device, tag.replace(':', '_'))
            error("$what did not appear")
        }
    }

    /** The map rows scroll down with the sheet; swipes the list up until the row shows, then taps it. */
    fun pickMap(device: UiDevice, map: String) {
        waitFor(device, "map-cards")
        repeat(40) {
            val card = device.findObject(By.res("variant:$map"))?.visibleBounds
            if (card != null && card.height() > 0 && card.width() > 0) {
                tap(card)
                return
            }
            mapListSwipe(device)
            Thread.sleep(400)
        }
        dumpUi(device, "map-cards")
        error("map card $map not reachable")
    }

    /**
     * One short upward swipe on the shown part of the map list: about a quarter of it, so it
     * cannot carry a row past the window.
     */
    fun mapListSwipe(device: UiDevice) {
        val list = device.findObject(By.res("map-cards")).visibleBounds
        val x = list.exactCenterX()
        inject(listOf((0..10).map { PointF(x, list.bottom - list.height() * (0.15f + 0.025f * it)) }))
    }

    /** New game sheet: map, power and level steps, then Start (`btn:start`). */
    fun startNewGame(device: UiDevice, variant: String, power: String, level: String) {
        waitFor(device, "btn:new-game", "Home card")
        device.findObject(By.res("btn:new-game")).click()
        pickMap(device, variant)
        for (tag in listOf("power:$power", "level:$level")) {
            waitFor(device, tag)
            device.findObject(By.res(tag)).click()
        }
        if (device.wait(Until.hasObject(By.res("btn:start").enabled(true)), TIMEOUT_MS) != true) {
            dumpUi(device, "btn_start")
            error("Start did not become enabled")
        }
        device.findObject(By.res("btn:start")).click()
    }

    /** Waits for Game mode: the Ready button enabled. */
    fun waitGame(device: UiDevice) {
        if (device.wait(Until.hasObject(By.res("btn:ready").enabled(true)), 60_000) != true) {
            dumpUi(device, "game")
            error("Game HUD with an enabled Ready did not appear")
        }
    }

    /** Screen bounds of every shown overlay among [tags], grown by a margin. */
    fun overlayRects(device: UiDevice, tags: List<String>): List<Pair<String, Rect>> =
        tags.flatMap { tag -> overlayRects(device, Pattern.compile(Pattern.quote(tag))) }

    /** Screen bounds of every shown node whose tag matches [tags], grown by a margin. */
    fun overlayRects(device: UiDevice, tags: Pattern): List<Pair<String, Rect>> =
        device.findObjects(By.res(tags)).mapNotNull { o ->
            runCatching { (o.resourceName ?: tags.pattern()) to o.visibleBounds }.getOrNull()?.let { (tag, r) ->
                tag to Rect(r).apply { inset(-OVERLAY_MARGIN, -OVERLAY_MARGIN) }
            }
        }

    /** Checks that every Game HUD element is on screen and the orders sheet is closed. */
    fun hudVisible(device: UiDevice, arc: Boolean): String? {
        val missing = listOf("phase-label", "btn:menu", "orders-handle", "btn:ready").filter { !device.hasObject(By.res(it)) }
        return when {
            missing.isNotEmpty() -> "HUD elements missing: $missing"
            device.hasObject(By.res("sheet:orders")) -> "the orders sheet is open"
            arc && !device.hasObject(By.res(ORDER_ARC)) -> "the order arc is closed"
            else -> null
        }
    }

    /**
     * Zoom 1 through the map's only custom accessibility action ("Show the whole map"); the map
     * is then centred, so later pinches around the screen centre keep it centred.
     */
    fun fitWhole(device: UiDevice) {
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        var node: AccessibilityNodeInfo? = null
        fun find(n: AccessibilityNodeInfo) {
            if (node != null) return
            if (n.viewIdResourceName == "map") { node = n; return }
            for (i in 0 until n.childCount) n.getChild(i)?.let(::find)
        }
        ui.rootInActiveWindow?.let(::find)
        val map = checkNotNull(node) { "map node not found" }
        // Compose gives custom actions app resource ids (0x7f......); standard actions are below.
        val action = map.actionList.filter { it.id >= 0x7f000000 || it.id < 0 }.singleOrNull()
            ?: error("map has no single custom action: ${map.actionList.map { "${it.id}:${it.label}" }}")
        check(map.performAction(action.id)) { "fit-whole action failed" }
        device.waitForIdle()
    }

    /** Taps the centre of [r] with a fresh synchronous touch (see [inject]). */
    fun tap(r: Rect) {
        val p = PointF(r.exactCenterX(), r.exactCenterY())
        inject(listOf(listOf(p, p)), stepMs = 0)
    }

    /**
     * Injects a touch gesture: each path is one finger, all paths have the same number of points,
     * one point per [stepMs]; the last points are reached by a move before the fingers lift.
     *
     * Not UiAutomator: ColorOS (OplusHansManager) freezes the benchmark process for 1 s every
     * ~11 s, and sometimes for 30 s. UiAutomator builds each event and then waits for a VSync
     * before it injects it, so a long freeze in that wait makes the event stale; the input
     * dispatcher drops it and cancels the gesture. Here an event is injected right after it is
     * built, so a freeze only pauses the fingers. UiAutomator also lifts the fingers one step
     * before the end of the path, which loses the last step of a drag.
     */
    fun inject(paths: List<List<PointF>>, stepMs: Long = 16) {
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        val props = Array(paths.size) { id -> MotionEvent.PointerProperties().apply { this.id = id; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val downTime = SystemClock.uptimeMillis()
        fun send(action: Int, step: Int, fingers: Int) {
            val coords = Array(fingers) { f -> MotionEvent.PointerCoords().apply { x = paths[f][step].x; y = paths[f][step].y; pressure = 1f; size = 1f } }
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, fingers, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            try {
                check(ui.injectInputEvent(event, true)) { "input event not injected: $event" }
            } finally {
                event.recycle()
            }
        }
        fun pointer(action: Int, index: Int) = action or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        val last = paths[0].lastIndex
        send(MotionEvent.ACTION_DOWN, 0, 1)
        for (f in 1 until paths.size) send(pointer(MotionEvent.ACTION_POINTER_DOWN, f), 0, f + 1)
        for (step in 1..last) {
            if (stepMs > 0) Thread.sleep(stepMs)
            send(MotionEvent.ACTION_MOVE, step, paths.size)
        }
        for (f in paths.lastIndex downTo 1) send(pointer(MotionEvent.ACTION_POINTER_UP, f), last, f + 1)
        send(MotionEvent.ACTION_UP, last, 1)
    }

    /**
     * Polls [condition] every 25 ms up to [timeoutMs]; reads once more after the deadline (a freeze
     * can outlast it). A node that goes stale while it is read counts as "not yet".
     */
    fun await(description: String, timeoutMs: Long = 120_000, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            if (runCatching(condition).getOrDefault(false)) return
            check(SystemClock.uptimeMillis() < deadline) { "Timed out waiting for $description" }
            Thread.sleep(25)
        }
    }
}
