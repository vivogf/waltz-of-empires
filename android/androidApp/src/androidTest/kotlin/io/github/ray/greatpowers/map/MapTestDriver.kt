package io.github.ray.greatpowers.map

import android.app.LocaleManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.os.Build
import android.os.LocaleList
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.GreatPowersApplication
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapInk
import io.github.ray.greatpowers.shared.map.MapModel
import io.github.ray.greatpowers.shared.map.NeutralCentre
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.map.MapViewState
import io.github.ray.greatpowers.shared.map.MapViewStateKey
import io.github.ray.greatpowers.shared.map.MapViewport
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.ui.ORDERS_HANDLE_TAG
import io.github.ray.greatpowers.shared.ui.ORDERS_SHEET_TAG
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Launches the app. [selectionCamera] false passes the debug launch extra that keeps the map
 * still on a selection (MainActivity reads it in debuggable builds only), for tests that bring a
 * unit to a fixed screen position first and then select it.
 */
fun launchMain(selectionCamera: Boolean = true): ActivityScenario<MainActivity> {
    if (selectionCamera) return ActivityScenario.launch(MainActivity::class.java)
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    return ActivityScenario.launch(Intent(context, MainActivity::class.java).putExtra("selectionCamera", "false"))
}

/** The navigator lives in the Application, so a test that opened the Game screen must leave it. */
fun ActivityScenario<MainActivity>.backToHome() {
    onActivity { (it.application as GreatPowersApplication).navigator.back() }
}

/** Drives the map with real touch input (Compose `performTouchInput`) and reads its settled transform. */
class MapTestDriver(private val rule: ComposeTestRule) {
    private fun map() = rule.onNodeWithTag(MAP_TAG)

    fun viewState(): MapViewState = map().fetchSemanticsNode().config[MapViewStateKey]

    fun viewportSize(): Pair<Float, Float> = map().fetchSemanticsNode().size.let { it.width.toFloat() to it.height.toFloat() }

    /**
     * At the farthest zoom ([FAR_ZOOM]: fit-screen less the table margin) the whole map of
     * [mapW] × [mapH] map pixels is inside the map area, centred, with its frame and a strip of
     * table around it: the margin on the tighter axis is the map's table margin.
     */
    fun assertWholeMapVisibleAtFitScreen(mapW: Int, mapH: Int) {
        val v = viewState()
        val (w, h) = viewportSize()
        check(abs(v.zoom - FAR_ZOOM) < 0.001f) { "zoom ${v.zoom}" }
        check(abs(v.fitScale - minOf(w / mapW, h / mapH)) < 1e-4f) { "fitScale ${v.fitScale} for ${w}x$h" }
        val s = v.fitScale * v.zoom
        val left = v.offsetX
        val top = v.offsetY
        val right = v.offsetX + mapW * s
        val bottom = v.offsetY + mapH * s
        check(left >= -0.5f && top >= -0.5f && right <= w + 0.5f && bottom <= h + 0.5f) { "map clipped: ($left, $top, $right, $bottom) in ${w}x$h" }
        check(abs(left - (w - right)) < 1f && abs(top - (h - bottom)) < 1f) { "map not centred: ($left, $top, $right, $bottom) in ${w}x$h" }
        val margin = MapViewport.TABLE_MARGIN_SHARE * min(mapW, mapH) * s
        check(min(left, top) >= margin - 1f) { "less than the table margin $margin around the map: ($left, $top)" }
        check(min(left, top) < margin + (1f - FAR_ZOOM) * max(w, h)) { "the map does not fill the area: ($left, $top)" }
    }

    /**
     * Waits until the map exists and every visible tile is decoded, then for one more frame.
     * With [fitWhole] the map is then set to its farthest zoom through its accessibility action, so taps
     * by anchor reach the whole map: a game itself opens at cover-width on the human's home
     * centres (DefaultViewTest checks that view).
     */
    fun waitReady(timeoutMs: Long = 30_000, fitWhole: Boolean = false) {
        waitTiles(timeoutMs)
        if (fitWhole && abs(viewState().zoom - FAR_ZOOM) > 0.001f) {
            fitWhole()
            waitTiles(timeoutMs)
        }
    }

    private fun waitTiles(timeoutMs: Long) {
        rule.waitUntil(timeoutMs) {
            runCatching { map().fetchSemanticsNode().config[MapTilesPendingKey] == 0 }.getOrDefault(false)
        }
        rule.waitForIdle()
    }

    /** The farthest zoom ([FAR_ZOOM]) through the map's "Show the whole map" accessibility action. */
    fun fitWhole() {
        val actions = map().fetchSemanticsNode().config[SemanticsActions.CustomActions]
        rule.runOnIdle { actions.single().action() }
        rule.waitForIdle()
    }

    /**
     * Taps the map node [tag] (`unit:`, `province:`, `unit-dislodged:`, a target dot
     * `target:`): a real touch at its centre when that point shows the map, else (off screen or
     * under the HUD) the accessibility click (a unit's goes to its province node). An open orders
     * sheet is closed first: a map tap only closes it.
     */
    fun tapNode(tag: String) {
        if (rule.onAllNodesWithTag(ORDERS_SHEET_TAG, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) {
            rule.onNodeWithTag(ORDERS_HANDLE_TAG).performClick()
            rule.waitForIdle()
        }
        val node = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        val c = node.layoutInfo.coordinates.localToRoot(Offset(node.size.width / 2f, node.size.height / 2f))
        val mapBounds = map().fetchSemanticsNode().boundsInRoot
        val covered = !mapBounds.contains(c) || coveredByHud(c)
        if (!covered) {
            map().performTouchInput { click(c - mapBounds.topLeft) }
        } else {
            val target = if (tag.startsWith("unit:")) "province:" + tag.removePrefix("unit:") else tag
            rule.onNodeWithTag(target).performSemanticsAction(SemanticsActions.OnClick)
        }
        rule.waitForIdle()
    }

    /** True when a real touch at map-local point [p] reaches the map: inside it and not under a HUD part. */
    fun reachesMap(p: Offset): Boolean {
        val bounds = map().fetchSemanticsNode().boundsInRoot
        val root = p + bounds.topLeft
        return bounds.contains(root) && !coveredByHud(root)
    }

    /**
     * Like [reachesMap], but a chip of the order arc over [p] (the arc of an own unit selected by
     * the previous tap) is first closed with the system Back, as a player would.
     */
    fun reachesMapClosingArc(p: Offset): Boolean {
        val root = p + map().fetchSemanticsNode().boundsInRoot.topLeft
        if (coveredByArc(root)) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as GreatPowersApplication).navigator.back()
            }
            rule.waitForIdle()
        }
        return reachesMap(p)
    }

    /** True when a HUD part over the map (or a chip of the order arc) covers root point [p]. */
    fun coveredByHud(p: Offset): Boolean = coveredByHudOnly(p) || coveredByArc(p)

    /**
     * True when a fixed HUD part (pills, buttons, sheets) covers root point [p]. A tagged part
     * near a screen edge stands for its frame panel, whose glass reaches that edge through the
     * system-bar and cutout insets, so its rect is grown to that edge.
     */
    fun coveredByHudOnly(p: Offset): Boolean {
        val screen = map().fetchSemanticsNode().boundsInRoot
        val nearX = screen.width * 0.2f
        val nearY = screen.height * 0.2f
        return HUD_TAGS.any { t ->
            rule.onAllNodesWithTag(t, useUnmergedTree = true).fetchSemanticsNodes().any { n ->
                val b = n.boundsInRoot
                androidx.compose.ui.geometry.Rect(
                    if (b.left - screen.left < nearX) screen.left else b.left,
                    if (b.top - screen.top < nearY) screen.top else b.top,
                    if (screen.right - b.right < nearX) screen.right else b.right,
                    if (screen.bottom - b.bottom < nearY) screen.bottom else b.bottom,
                ).contains(p)
            }
        }
    }

    /** True when a chip of the order arc around the selected unit covers root point [p]. */
    fun coveredByArc(p: Offset): Boolean =
        rule.onAllNodes(
            SemanticsMatcher("arc chip") { n ->
                n.config.getOrNull(SemanticsProperties.TestTag)?.let { t -> ARC_PREFIXES.any { t.startsWith(it) } } == true
            },
            useUnmergedTree = true,
        ).fetchSemanticsNodes().any { it.boundsInRoot.contains(p) }

    companion object {
        /** The farthest zoom of the game map, where "Show the whole map" leaves it. */
        const val FAR_ZOOM = MapViewport.TABLE_MIN_ZOOM

        private val UNCOVER_ZOOMS = listOf(2f, 3f, 4f)

        /** HUD parts over the map that take the touches inside their bounds. */
        private val HUD_TAGS = listOf("top-bar", "top-bar-glass", "rail", "restore-glass", "unit-column", "phase-pill", "btn:menu", "sheet:menu", "btn:skip-anim", "prompt-pill", "hint-pill", "btn:hide-hud", "btn:show-hud", ORDERS_HANDLE_TAG, ORDERS_SHEET_TAG, "btn:ready", "start-card", "coach-mark")
        private val ARC_PREFIXES = listOf("order-type:", "choice:", "toggle:via-convoy")
    }

    /**
     * The map's node-local x range for gestures at the map's vertical centre: the widest span
     * there that no HUD part ([HUD_TAGS]) covers, so both fingers
     * of a pinch or a drag land on the map and not on a side panel.
     */
    fun freeRange(): ClosedFloatingPointRange<Float> {
        val m = map().fetchSemanticsNode().boundsInRoot
        val y = m.center.y
        val cuts = HUD_TAGS.flatMap { t -> rule.onAllNodesWithTag(t, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot } }
            .filter { it.top <= y && it.bottom >= y && it.right > m.left && it.left < m.right }
            .map { (it.left - m.left).coerceAtLeast(0f) to (it.right - m.left).coerceAtMost(m.width) }
            .sortedBy { it.first }
        var best = 0f..0f
        var from = 0f
        for ((l, r) in cuts + (m.width to m.width)) {
            if (l - from > best.endInclusive - best.start) best = from..l
            from = maxOf(from, r)
        }
        return best
    }

    /** One two-finger pinch around the centre of the free map area; the zoom changes by [ratio] (finger span end / start). */
    fun pinchBy(ratio: Float) {
        val free = freeRange()
        map().performTouchInput {
            // Wide spans: a small zoom step must still move the fingers past the touch slop.
            val maxSpan = (free.endInclusive - free.start) * 0.85f
            val (d0, d1) = if (ratio >= 1f) minOf(maxSpan * 0.45f, maxSpan / ratio).let { it to it * ratio } else maxSpan to maxSpan * ratio
            val c = Offset((free.start + free.endInclusive) / 2f, center.y)
            pinch(Offset(c.x - d0 / 2, c.y), Offset(c.x - d1 / 2, c.y), Offset(c.x + d0 / 2, c.y), Offset(c.x + d1 / 2, c.y), 500)
        }
        rule.waitForIdle()
    }

    fun zoomTo(target: Float) {
        repeat(4) {
            val ratio = (target / viewState().zoom).coerceIn(0.25f, 4f)
            if (abs(ratio - 1f) < 0.002f) return
            pinchBy(ratio)
        }
    }

    /**
     * One drag of the map by [delta] viewport pixels in the free map area. The horizontal part is
     * capped at 0.8 of that area and the vertical part at 0.6 of the height, and the finger starts
     * below the top HUD row (phase pill, menu button), so it lands on the map.
     */
    fun drag(delta: Offset) {
        val free = freeRange()
        val fw = free.endInclusive - free.start
        map().performTouchInput {
            val d = Offset(delta.x.coerceIn(-fw * 0.8f, fw * 0.8f), delta.y.coerceIn(-height * 0.6f, height * 0.6f))
            val c = Offset((free.start + free.endInclusive) / 2f, center.y + d.y * 0.2f)
            swipe(c - d / 2f, c + d / 2f, 400)
        }
        rule.waitForIdle()
    }

    /**
     * For map point [p] (map pixels) under a fixed HUD part at fit-screen (the orders handle,
     * Ready): pinches in and drags [p] towards the viewport centre, as a player would. Near the
     * map edge the pan bound stops the drag short, so a sideways drag follows and the zoom steps
     * up (2×, 3×, 4×) until a real touch reaches [p]. Returns that view point, or null if [p] stays covered. [fitWhole] restores 1×.
     */
    fun uncover(p: Offset): Offset? {
        val (w, _) = viewportSize()
        for (z in UNCOVER_ZOOMS) {
            zoomTo(z)
            centerOn(p)
            waitTiles(30_000)
            viewState().mapToView(p.x, p.y).takeIf { reachesMapClosingArc(it) }?.let { return it }
            // At the bottom pan bound the point stays in the column of the bottom-centre handle:
            // a sideways drag moves it out of that column.
            for (dx in listOf(-w * 0.3f, w * 0.6f)) {
                drag(Offset(dx, 0f))
                waitTiles(30_000)
                viewState().mapToView(p.x, p.y).takeIf { reachesMapClosingArc(it) }?.let { return it }
            }
        }
        return null
    }

    /** Drags until map point [p] (map pixels) is at the viewport centre, or the pan bound stops it. */
    fun centerOn(p: Offset) {
        val (w, h) = viewportSize()
        val target = Offset(w / 2f, h / 2f)
        repeat(8) {
            val before = viewState()
            val delta = target - before.mapToView(p.x, p.y)
            if (delta.getDistance() < 2f) return
            drag(Offset(delta.x.coerceIn(-w * 0.4f, w * 0.4f), delta.y.coerceIn(-h * 0.4f, h * 0.4f)))
            val after = viewState()
            if (abs(after.offsetX - before.offsetX) < 0.5f && abs(after.offsetY - before.offsetY) < 0.5f) return
        }
    }
}

/** Screenshots go to the additional test output dir, which the Gradle connected task copies to the host. */
object TestOutput {
    val dir: File by lazy {
        val args = InstrumentationRegistry.getArguments()
        val path = args.getString("additionalTestOutputDir")
        val d = if (path != null) File(path) else File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "additional_test_output")
        d.mkdirs()
        d
    }

    /** Full-screen screenshot, like `adb exec-out screencap -p`. */
    fun screenshot(name: String): File = File(dir, "$name.png").also { capture(name) }

    /** Saves a full-screen screenshot as `<name>.png` and returns its bitmap (screen pixels). */
    fun capture(name: String): Bitmap {
        Thread.sleep(600)
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            ?: error("takeScreenshot returned null")
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bitmap
    }

    fun write(name: String, text: String): File = File(dir, name).also { it.writeText(text) }
}

/** Runs [block] with the per-app locale [tag] (API 33+), then restores the previous app locales. */
fun <T> withAppLocale(tag: String?, block: () -> T): T {
    if (tag.isNullOrEmpty()) return block()
    check(Build.VERSION.SDK_INT >= 33) { "the locale argument needs API 33+" }
    val lm = InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(LocaleManager::class.java)
    val previous = lm.applicationLocales
    lm.applicationLocales = LocaleList.forLanguageTags(tag)
    try {
        return block()
    } finally {
        lm.applicationLocales = previous
    }
}

/** True when the pixel at [p] (screen pixels) is within 48 per channel of [c]. */
fun Bitmap.near(p: Offset, c: Color): Boolean {
    val x = p.x.roundToInt()
    val y = p.y.roundToInt()
    if (x !in 0 until width || y !in 0 until height) return false
    val px = getPixel(x, y)
    val want = c.toArgb()
    return abs(AColor.red(px) - AColor.red(want)) <= 48 &&
        abs(AColor.green(px) - AColor.green(want)) <= 48 &&
        abs(AColor.blue(px) - AColor.blue(want)) <= 48
}

/** A supply centre as the pixel check [centreSeen] found it. */
data class CentreSeen(val id: String, val ring: Boolean, val at: Offset, val visible: Boolean, val detail: String)

/**
 * Looks at the supply centre [id] (K3) in this screenshot. [at] maps a map point to screen pixels;
 * [markPx] and [tokenPx] are the drawn mark radius and token width on screen. A unit of [units] on
 * the centre (coasts count for the base province) has a ring around its token: the band in the
 * owner's colour of [owners] (neutral cream when unowned) shows on at least 3 of 4 sides, with the
 * ink edge outside it. An empty centre has a mark at its SC anchor: the centre dot (ink when
 * neutral, white when owned) and the fill around it on at least 3 of 4 sides. The sample radii
 * sit inside the bands of `drawCentreRing` and `drawScMark` (MapDrawing.kt); move them with those.
 */
fun Bitmap.centreSeen(
    model: MapModel,
    id: String,
    units: List<UnitDto>,
    owners: Map<String, String>,
    at: (Offset) -> Offset,
    markPx: Float,
    tokenPx: Float,
): CentreSeen {
    val fill = owners[id]?.let { model.powerColors[it] }
    val unit = units.firstOrNull { it.province.substringBefore('/') == id }
    val sides = listOf(Offset(-1f, 0f), Offset(1f, 0f), Offset(0f, -1f), Offset(0f, 1f))
    if (unit != null) {
        val p = at(model.unitAnchor(unit.province)!!)
        val r = tokenPx / 2f
        val band = sides.count { near(p + it * (1.24f * r), fill ?: NeutralCentre) }
        // The ink edge is 2-3 px wide near 1x: the darkest of three samples across it.
        val edge = sides.count { s -> listOf(1.36f, 1.39f, 1.42f).any { near(p + s * (it * r), MapInk) } }
        return CentreSeen(id, true, p, band >= 3 && edge >= 3, "ring band=$band/4 edge=$edge/4")
    }
    val p = at(model.scAnchors().getValue(id))
    val dot = near(p, if (fill == null) MapInk else Color.White)
    val band = sides.count { near(p + it * (0.5f * markPx), fill ?: NeutralCentre) }
    return CentreSeen(id, false, p, dot && band >= 3, "mark dot=$dot band=$band/4")
}
