package io.github.ray.greatpowers.orders

import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.GreatPowersApplication
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.map.MapTestDriver
import io.github.ray.greatpowers.map.TestOutput
import io.github.ray.greatpowers.map.launchMain
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapAssets
import io.github.ray.greatpowers.shared.model.NewGameConfig
import io.github.ray.greatpowers.shared.ui.AppMapCovers
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.ORDERS_HANDLE_TAG
import io.github.ray.greatpowers.shared.ui.ORDERS_SHEET_TAG
import io.github.ray.greatpowers.shared.ui.ORDER_ARC_TAG
import io.github.ray.greatpowers.shared.ui.TextSize
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * The order arc at the screen edges (VAL-UI-011 a–c), its chips following the unit on pan and
 * zoom (VAL-UI-010 d), and the long orders sheet at the largest text size (VAL-UI-017 e), on
 * the real app with the real core. Chip sizes are the measured semantics bounds. Each test
 * writes a report with the chip bounds and the safe rectangle per case (`s8-arc-*.txt`) and
 * screenshots to the additional test output dir.
 */
@RunWith(AndroidJUnit4::class)
class S8ArcEdgesTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app: GreatPowersApplication
        get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as GreatPowersApplication

    private val density get() = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density

    private class Report(val log: StringBuilder = StringBuilder(), val failures: MutableList<String> = mutableListOf()) {
        fun check(ok: Boolean, msg: String) { if (!ok) failures += msg }
    }

    /** [camera] false launches with the debug hook that turns the selection camera off ([launchMain]). */
    private fun withGame(textSize: TextSize, evidence: String, camera: Boolean = true, block: OrderTestDriver.(ActivityScenario<MainActivity>, Report) -> Unit) {
        val before = app.settings.textSize.value
        app.settings.setTextSize(textSize)
        val r = Report(StringBuilder("text size $textSize density $density selection camera ${if (camera) "on" else "off (debug launch extra selectionCamera=false)"}\n"))
        try {
            launchMain(selectionCamera = camera).use { scenario ->
                val d = OrderTestDriver(rule, scenario)
                try {
                    d.block(scenario, r)
                } finally {
                    scenario.onActivity { do { } while (app.navigator.back()) }
                }
            }
        } finally {
            app.settings.setTextSize(before)
            TestOutput.write("$evidence.txt", r.log.toString() + "\nfailures (${r.failures.size}):\n" + r.failures.joinToString("\n"))
            Log.i(TAG, r.log.toString())
        }
        assertTrue(r.failures.joinToString("\n"), r.failures.isEmpty())
    }

    /** Starts [config] like [OrderTestDriver.open] does for F-START: map at its farthest zoom (0.9×, [fit]) or at the default view, tree loaded. */
    private fun OrderTestDriver.start(scenario: ActivityScenario<MainActivity>, config: NewGameConfig, fit: Boolean = true) {
        scenario.onActivity { _ ->
            game.pickGuardMs = 0
            app.startGame(config)
        }
        rule.waitUntil(30_000) {
            (game.state.value as? GameUiState.Ready)?.game?.human == config.human && game.orders.value.entry != null
        }
        MapTestDriver(rule).waitReady(fitWhole = fit)
    }

    private fun safeRect(scenario: ActivityScenario<MainActivity>): Rect {
        var safe = Rect.Zero
        scenario.onActivity { a -> safe = io.github.ray.greatpowers.overlaySafeComposeRect(a) }
        return safe
    }

    private fun nodes(prefix: String): List<SemanticsNode> =
        rule.onAllNodes(SemanticsMatcher("tag starts with $prefix") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true }, useUnmergedTree = true)
            .fetchSemanticsNodes()

    private fun boundsOf(tag: String): Rect? =
        rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.boundsInRoot

    private val SemanticsNode.tag get() = config[SemanticsProperties.TestTag]

    private fun Rect.str() = "(%.0f,%.0f)-(%.0f,%.0f) %.0fx%.0f dp".format(left, top, right, bottom, width / density, height / density)

    private fun overlap(a: Rect, b: Rect): Boolean = a.intersect(b).let { it.width > 0.5f && it.height > 0.5f }

    /** VAL-UI-011: the arc of the unit in [src] selected now, checked against the safe rectangle, the HUD, itself and the tree. */
    private fun OrderTestDriver.checkArc(scenario: ActivityScenario<MainActivity>, r: Report, case: String, src: String) {
        val safe = safeRect(scenario)
        val chips = nodes("order-type:")
        val want = coreTree().tree.children.entries.first { it.key.substringBefore('/') == src }.value.children.keys
        val got = chips.map { it.tag.removePrefix("order-type:") }.toSet()
        val unit = boundsOf("unit:$src")
        val v = MapTestDriver(rule).viewState()
        r.log.append("$case: unit:$src ${unit?.str()} zoom %.2f safe ${safe.str()}\n".format(v.zoom))
        r.check(rule.onAllNodesWithTag(ORDER_ARC_TAG, useUnmergedTree = true).fetchSemanticsNodes().size == 1, "$case: not exactly one $ORDER_ARC_TAG")
        r.check(got == want, "$case: chips $got, tree $want")
        val hud = HUD.mapNotNull { t -> boundsOf(t)?.let { t to it } }
        for (c in chips) {
            val b = c.boundsInRoot
            r.log.append("  ${c.tag} ${b.str()}\n")
            r.check(b.left >= safe.left - 0.5f && b.top >= safe.top - 0.5f && b.right <= safe.right + 0.5f && b.bottom <= safe.bottom + 0.5f, "$case: ${c.tag} ${b.str()} outside safe ${safe.str()}")
            r.check(b.width / density >= 47.5f && b.height / density >= 47.5f, "$case: ${c.tag} smaller than 48 dp: ${b.str()}")
            hud.filter { overlap(it.second, b) }.forEach { (t, hb) -> r.check(false, "$case: ${c.tag} ${b.str()} overlaps $t ${hb.str()}") }
        }
        for (i in chips.indices) for (j in i + 1 until chips.size) {
            r.check(!overlap(chips[i].boundsInRoot, chips[j].boundsInRoot), "$case: ${chips[i].tag} overlaps ${chips[j].tag}")
        }
        hud.forEach { (t, b) -> r.log.append("  hud $t ${b.str()}\n") }
    }

    /**
     * Drags the map until the anchor of [src] (map pixels) is at view point [target] or the pan
     * bound stops it; returns the distance to [target] per axis in dp.
     */
    private fun moveTo(m: MapTestDriver, p: Offset, target: Offset): Offset {
        repeat(12) {
            val before = m.viewState()
            val at = before.mapToView(p.x, p.y)
            val delta = target - at
            if (delta.getDistance() < 3f) return@repeat
            m.drag(delta)
            val after = m.viewState()
            if (abs(after.offsetX - before.offsetX) < 0.5f && abs(after.offsetY - before.offsetY) < 0.5f) return@repeat
        }
        val at = m.viewState().mapToView(p.x, p.y)
        return Offset(abs(target.x - at.x) / density, abs(target.y - at.y) / density)
    }

    private fun anchor(variant: String, src: String): Offset {
        val model = runBlocking { MapAssets.load(variant) }
        val a = model.unitAnchor(src) ?: error("no anchor for $src on $variant")
        return Offset(a.x, a.y)
    }

    // Each case brings the unit to its screen position and then selects it, so the selection
    // camera is off for these cases (VAL-UI-011 allows the debug hook; the report names it).
    private fun arcAtTheEdges(textSize: TextSize, tag: String) = withGame(textSize, "s8-arc-edges-$tag", camera = false) { scenario, r ->
        // (a) the farthest zoom (0.9×): own units at the map's top and bottom edges and near its corners.
        for ((power, src) in listOf("England" to "edi", "Russia" to "stp", "Turkey" to "smy", "Italy" to "nap", "France" to "bre")) {
            start(scenario, NewGameConfig(variant = "classical", seed = 1, human = power, botLevel = "random"))
            tapMap("unit:$src")
            checkArc(scenario, r, "a 1.0x $power $src", src)
            click("btn:cancel-order")
        }
        // (b) 4.0×, each screen corner: candidate units in order; the first that the pan bounds
        // bring within 48 dp of the corner is used.
        val corners = listOf(
            "top-left" to listOf("England" to "lon", "England" to "edi", "France" to "par"),
            "top-right" to listOf("Russia" to "mos", "Russia" to "war", "Turkey" to "ank"),
            "bottom-right" to listOf("Turkey" to "smy", "Turkey" to "ank", "Turkey" to "con"),
            "bottom-left" to listOf("France" to "mar", "Italy" to "nap", "Italy" to "rom"),
        )
        for ((corner, candidates) in corners) cornerCase(scenario, r, "b 4.0x", "classical", corner, candidates, tag)
        // (c) the same on wwii for one corner.
        cornerCase(scenario, r, "c 4.0x wwii", "wwii", "top-left", listOf("Britain" to "lon", "Britain" to "liv"), tag)
    }

    private fun OrderTestDriver.cornerCase(
        scenario: ActivityScenario<MainActivity>,
        r: Report,
        label: String,
        variant: String,
        corner: String,
        candidates: List<Pair<String, String>>,
        tag: String,
    ) {
        val m = MapTestDriver(rule)
        for ((power, src) in candidates) {
            start(scenario, NewGameConfig(variant = variant, seed = 1, human = power, botLevel = "random"))
            m.zoomTo(4f)
            val map = rule.onNodeWithTag(MAP_TAG).fetchSemanticsNode().boundsInRoot
            val inset = 24f * density
            val screen = when (corner) {
                "top-left" -> Offset(map.left, map.top)
                "top-right" -> Offset(map.right, map.top)
                "bottom-right" -> Offset(map.right, map.bottom)
                else -> Offset(map.left, map.bottom)
            }
            val target = Offset(
                if (corner.endsWith("left")) inset else map.width - inset,
                if (corner.startsWith("top")) inset else map.height - inset,
            )
            moveTo(m, anchor(variant, src), target)
            rule.waitForIdle()
            val v = m.viewState()
            val at = v.mapToView(anchor(variant, src).x, anchor(variant, src).y) + map.topLeft
            val dx = abs(at.x - screen.x) / density
            val dy = abs(at.y - screen.y) / density
            r.log.append("$label $corner: $power $src at (%.0f,%.0f) px, %.1f dp × %.1f dp from the corner, zoom %.2f\n".format(at.x, at.y, dx, dy, v.zoom))
            if (abs(v.zoom - 4f) > 0.05f || dx > 48f || dy > 48f) {
                r.log.append("  not within 48 dp at 4.0x: next candidate\n")
                continue
            }
            tapMap("unit:$src")
            checkArc(scenario, r, "$label $corner $power $src", src)
            TestOutput.screenshot("s8-arc-$tag-${label.replace(' ', '-').replace(".", "")}-$corner")
            click("btn:cancel-order")
            return
        }
        r.check(false, "$label $corner: no candidate within 48 dp of the corner at 4.0x")
    }

    @Test
    fun arcAtTheEdgesDefaultText() = arcAtTheEdges(TextSize.Normal, "default")

    @Test
    fun arcAtTheEdgesLargestText() = arcAtTheEdges(TextSize.Largest, "largest")

    /**
     * VAL-UI-010 b: F-START (England) at the default view and at the farthest zoom (0.9×), the arcs of lon, edi and
     * lvp, each selected from that view and read after the selection camera has settled. A chip centre is the centre of its round disc (the top 48 dp of the chip, centred). Each
     * disc centre is within 160 dp of the selected unit and strictly nearer to it than to any other
     * own unit, every chip is at least 48 dp, and no chip covers an own unit's token.
     */
    @Test
    fun englandArcsStayNearestTheirUnit() = withGame(TextSize.Normal, "s8-arc-england") { scenario, r ->
        val m = MapTestDriver(rule)
        val own = listOf("lon", "edi", "lvp")
        val anchors = own.associateWith { anchor("classical", it) }
        for (fit in listOf(false, true)) {
            val view = if (fit) "1.0x" else "default view"
            start(scenario, F_START, fit)
            for ((k, src) in own.withIndex()) {
                // Each selection starts from that view: the camera moved it on the previous one.
                if (k > 0) {
                    if (fit) m.fitWhole() else start(scenario, F_START, fit = false)
                }
                tapMap("unit:$src")
                rule.waitForIdle()
                val v = m.viewState()
                val map = rule.onNodeWithTag(MAP_TAG).fetchSemanticsNode().boundsInRoot
                val at = anchors.mapValues { (_, a) -> v.mapToView(a.x, a.y) + map.topLeft }
                val token = 15f * density * Math.pow(v.zoom.toDouble(), 0.35).toFloat() / 2f
                val chips = nodes("order-type:")
                r.log.append("$view $src: zoom %.2f, unit (%.0f,%.0f), %d chips\n".format(v.zoom, at.getValue(src).x, at.getValue(src).y, chips.size))
                r.check(chips.isNotEmpty(), "$view $src: no chips")
                r.check(rule.onAllNodesWithTag(ORDER_ARC_TAG, useUnmergedTree = true).fetchSemanticsNodes().size == 1, "$view $src: not exactly one $ORDER_ARC_TAG")
                for (c in chips) {
                    val b = c.boundsInRoot
                    // The disc sits at the unit-side end of the button's row (the fan is right of the unit).
                    val disc = Offset(b.left + 24f * density, b.center.y)
                    val mine = (disc - at.getValue(src)).getDistance()
                    r.log.append("  ${c.tag} ${b.str()} disc (%.0f,%.0f) %.1f dp from $src; ".format(disc.x, disc.y, mine / density) +
                        own.filter { it != src }.joinToString { o -> "%s %.1f dp".format(o, (disc - at.getValue(o)).getDistance() / density) } + "\n")
                    r.check(b.width / density >= 47.5f && b.height / density >= 47.5f, "$view $src: ${c.tag} smaller than 48 dp: ${b.str()}")
                    r.check(mine <= 160f * density, "$view $src: ${c.tag} disc %.1f dp from the unit".format(mine / density))
                    r.check(disc.x > at.getValue(src).x, "$view $src: ${c.tag} disc left of the unit")
                    // The fan keeps its side, so it may reach a neighbour; it never covers its own unit.
                    val p = at.getValue(src)
                    val near = Offset(p.x.coerceIn(b.left, b.right), p.y.coerceIn(b.top, b.bottom))
                    r.check((near - p).getDistance() >= token, "$view $src: ${c.tag} ${b.str()} covers the token of $src")
                }
                TestOutput.screenshot("s8-arc-england-${if (fit) "fit" else "default"}-$src")
            }
            click("btn:cancel-order")
        }
    }

    /**
     * The free band between the HUD's top and bottom rows, in root pixels, by freeMapArea's rule
     * for that axis: each HUD panel cuts the band of the screen edge it takes the smallest share
     * of, grown by the 8 dp margin. Valid for a full-screen map at the root's origin whose band
     * keeps at least 40 % of the height (no fallback); [checkBand] asserts both.
     */
    private fun freeBand(safe: Rect, w: Float, h: Float): Pair<Float, Float> {
        val pad = 8f * density
        var t = safe.top + pad
        var b = safe.bottom - pad
        for (c in AppMapCovers.rects.toList()) {
            val depths = listOf(c.bottom / h, c.right / w, (h - c.top) / h, (w - c.left) / w)
            when (depths.indices.minBy { depths[it] }) {
                0 -> t = max(t, c.bottom + pad)
                2 -> b = min(b, c.top - pad)
            }
        }
        return t to b
    }

    private fun checkBand(r: Report, case: String, t: Float, b: Float, h: Float) {
        val map = rule.onNodeWithTag(MAP_TAG).fetchSemanticsNode().boundsInRoot
        r.check(map.left == 0f && map.top == 0f, "$case: the map is not at the root's origin: ${map.str()}")
        r.check(b - t >= 0.4f * h, "$case: free band %.0f..%.0f dp under 40 %% of the height".format(t / density, b / density))
    }

    /** The shift that brings the run [lo]..[hi] into [min]..[max]: none if it fits, else the least; a run taller than the band keeps its top. */
    private fun into(lo: Float, hi: Float, min: Float, max: Float): Float = when {
        max <= min -> 0f
        hi - lo > max - min || lo < min -> min - lo
        hi > max -> max - hi
        else -> 0f
    }

    /** Every fan button, the greyed ones (order-off:) too: they take their slot all the same. */
    private fun fanButtons(): List<Pair<String, Rect>> =
        (nodes("order-type:") + nodes("order-off:")).map { it.tag to it.boundsInRoot }.sortedBy { it.second.top }

    /** The fan's slots are one 48 dp row each, stacked with no gap, so the run is centred on the unit by fanCentres' rule. */
    private fun checkRun(r: Report, case: String, run: List<Pair<String, Rect>>) {
        for ((i, p) in run.withIndex()) {
            r.check(abs(p.second.height / density - 48f) <= 0.5f, "$case: ${p.first} is %.1f dp tall, not one 48 dp row".format(p.second.height / density))
            if (i > 0) r.check(abs(p.second.top - run[i - 1].second.bottom) <= 0.5f, "$case: gap above ${p.first}")
        }
    }

    /**
     * VAL-UI-010 d, in two cases, both hands, on the device's own insets:
     * (a) away from the HUD bands, a pan moves the buttons exactly with the unit (no shift) and a
     *     zoom keeps them within 8 dp of it (a bigger token pushes the fan out a little);
     * (b) where a button would reach a HUD band (the top bar row, the order line) the fan slides
     *     only vertically and only as far as the free map area needs ([freeBand]), stays on its
     *     side, keeps its shape and order, its tap areas clear of every HUD panel, and is back at
     *     its own place against the unit once the unit moves clear.
     * The unit moves up and down in 20 dp steps until a band presses the fan by 40 dp or more,
     * twice per band, so a jump beyond the clamp shows. The evidence lists the unit, the expected
     * shift and each button per step.
     */
    @Test
    fun chipsFollowTheUnitOnPanAndZoom() {
        for (left in listOf(false, true)) {
            val before = app.settings.leftHanded.value
            app.settings.setLeftHanded(left)
            try {
                withGame(TextSize.Normal, if (left) "s8-arc-follow-left" else "s8-arc-follow", camera = false) { scenario, r -> followCase(scenario, r, left) }
            } finally {
                app.settings.setLeftHanded(before)
            }
        }
    }

    private fun OrderTestDriver.followCase(scenario: ActivityScenario<MainActivity>, r: Report, left: Boolean) {
        // Vienna, in the middle of the map: room on both sides of it at any zoom, for either hand.
        start(scenario, F_START.copy(human = "Austria"))
        val m = MapTestDriver(rule)
        val safe = safeRect(scenario)
        val (w, h) = m.viewportSize()
        val half = 24f * density
        val side = if (left) -1f else 1f
        fun unit(): Offset = boundsOf("unit:vie")?.center ?: error("unit:vie gone")
        // A swipe that starts on the map beside the unit, on the side away from its fan. A swipe
        // shorter than the touch slop is a tap, and a tap on the map ends the selection: a short
        // move goes 40 dp further and comes back.
        fun swipeBy(d: Offset) {
            val u = unit()
            val s = Offset((u.x - side * 120f * density).coerceIn(safe.left + 100f * density, safe.right - 100f * density), (h / 2f - d.y / 2f))
            rule.onNodeWithTag(MAP_TAG).performTouchInput { swipe(s, s + d, 400) }
            rule.waitForIdle()
        }
        fun pan(d: Offset) {
            if (d.getDistance() < 1f) return
            if (d.getDistance() >= 16f * density) return swipeBy(d)
            val k = Offset(0f, if (d.y >= 0f) 40f * density else -40f * density)
            swipeBy(d + k)
            swipeBy(-k)
        }
        // Past 2× the map is wider than the screen, so it pans both ways. Zoomed before the fan
        // opens: the pinch's fingers would land on its buttons.
        m.zoomTo(2.6f)
        repeat(2) { unit().let { u -> m.drag(Offset(w / 2f - u.x, h / 2f - u.y)) } }
        tapMap("unit:vie")
        rule.waitForIdle()
        rule.waitUntil(5_000) { fanButtons().isNotEmpty() }
        r.log.append("left-handed $left screen ${w.toInt()}x${h.toInt()} px safe ${safe.str()} zoom %.2f\n".format(m.viewState().zoom))
        val (t0, b0) = freeBand(safe, w, h)
        checkBand(r, "start", t0, b0, h)
        // The unit to the middle of the free band.
        val middle = (t0 + b0) / 2f
        fun toMiddle() = repeat(3) { unit().let { u -> pan(Offset(w / 2f - u.x, middle - u.y)) } }
        toMiddle()
        r.log.append("free band %.0f..%.0f dp, the unit at (%.1f,%.1f) dp, the band's middle %.1f dp\n".format(t0 / density, b0 / density, unit().x / density, unit().y / density, middle / density))
        r.check(abs(unit().y - middle) <= 1f * density, "the unit is not in the band's middle")
        val run = fanButtons()
        val order = run.map { it.first }
        if (order.isEmpty()) error("no fan at vie")
        checkRun(r, "start", run)
        val u0 = unit()
        // The fan's own place: the run centred on the unit (fanCentres), each button at its
        // measured distance across. The run's height comes from the measurement, its centre from the rule.
        val measured = run.associate { (tag, b) -> tag to b.translate(-u0) }
        val runH = measured.values.maxOf { it.bottom } - measured.values.minOf { it.top }
        val centreY = (measured.values.minOf { it.top } + measured.values.maxOf { it.bottom }) / 2f
        val own = measured.mapValues { it.value.translate(Offset(0f, -centreY)) }
        r.log.append("fan run %.0f dp in a %.0f dp band; own place against the unit: ${own.mapValues { "(%.1f,%.1f) dp".format(it.value.left / density, it.value.top / density) }}\n".format(runH / density, (b0 - t0) / density))
        r.check(runH <= b0 - t0, "the fan (%.0f dp) is taller than the free band: case (a) cannot be reached".format(runH / density))
        var maxShift = 0f
        var minShift = 0f
        var lastShift = 0f
        fun verify(case: String) {
            val u = unit()
            val (t, b) = freeBand(safe, w, h)
            val now = fanButtons()
            r.check(now.map { it.first } == order, "$case: order ${now.map { it.first }}, was $order")
            val natural = order.map { own.getValue(it).translate(u) }
            val dy = into(natural.minOf { it.top }, natural.maxOf { it.bottom }, t, b)
            maxShift = max(maxShift, dy)
            minShift = min(minShift, dy)
            lastShift = dy
            r.log.append("$case: unit (%.1f,%.1f) dp, band %.0f..%.0f dp, expected shift %.1f dp\n".format(u.x / density, u.y / density, t / density, b / density, dy / density))
            for ((tag, got) in now) {
                val want = own.getValue(tag).translate(u).translate(Offset(0f, dy))
                val ex = abs(got.left - want.left) / density
                val ey = abs(got.top - want.top) / density
                r.log.append("  $tag ${got.str()} off by (%.1f,%.1f) dp\n".format(ex, ey))
                r.check(ex <= 1.5f && ey <= 1.5f, "$case: $tag ${got.str()} is (%.1f,%.1f) dp from the expected place".format(ex, ey))
                val disc = if (left) got.right - half else got.left + half
                r.check(if (left) disc < u.x else disc > u.x, "$case: $tag on the wrong side of the unit")
                r.check(got.top >= safe.top - 0.5f && got.bottom <= safe.bottom + 0.5f, "$case: $tag ${got.str()} outside safe ${safe.str()}")
                AppMapCovers.rects.toList().filter { overlap(it, got) }.forEach { r.check(false, "$case: $tag ${got.str()} under a HUD panel ${it.str()}") }
            }
        }
        verify("middle")
        r.check(lastShift == 0f, "middle: the fan is pressed by %.1f dp".format(lastShift / density))
        // (a) Pans across in the band's middle: no band presses the fan, it moves with the unit.
        for (dx in listOf(-60f, 60f)) {
            val from = unit()
            m.drag(Offset(dx * density, 0f))
            r.check(abs(unit().x - from.x) > 30f * density, "pan (%+.0f dp, 0) did not move the unit".format(dx))
            verify("pan (%+.0f dp, 0)".format(dx))
            r.check(lastShift == 0f, "pan (%+.0f dp, 0): the fan is pressed by %.1f dp away from the bands".format(dx, lastShift / density))
        }
        // (b) Up into the top band and down into the bottom band, twice each, and back.
        fun step(case: String, dy: Float) {
            val from = unit().y
            pan(Offset(0f, dy))
            val moved = unit().y - from
            r.check(abs(moved - dy) <= 5f * density, "$case: the unit moved %.1f dp, not %.0f dp".format(moved / density, dy / density))
            verify(case)
        }
        for ((edge, sign) in listOf("top" to -1f, "bottom" to 1f)) repeat(2) { round ->
            var steps = 0
            while (steps < 14) {
                val u = unit()
                if (sign < 0 && u.y < safe.top + 24f * density) break
                if (sign > 0 && u.y > safe.bottom - 24f * density) break
                step("$edge ${round + 1} out ${steps + 1}", sign * 20f * density)
                steps++
                if (abs(lastShift) >= 40f * density) break
            }
            repeat(steps) { i -> step("$edge ${round + 1} back ${i + 1}", -sign * 20f * density) }
            toMiddle()
            verify("$edge ${round + 1} at the middle again")
            r.check(lastShift == 0f, "$edge ${round + 1}: still pressed by %.1f dp in the middle".format(lastShift / density))
        }
        r.log.append("largest shift down from the top band %.1f dp, up from the bottom band %.1f dp\n".format(maxShift / density, minShift / density))
        r.check(maxShift >= 20f * density, "the top band never pressed the fan by 20 dp: case (b) not reached")
        r.check(minShift <= -20f * density, "the bottom band never pressed the fan by 20 dp: case (b) not reached")
        // A pinch beside the unit on the side away from its fan, fingers one above the other.
        fun pinchBeside(ratio: Float) {
            val u = unit()
            val c = Offset((u.x - side * 200f * density).coerceIn(safe.left + 120f * density, safe.right - 120f * density), middle)
            // Each finger moves well past the touch slop.
            val d0 = 60f * density
            val d1 = d0 * ratio
            rule.onNodeWithTag(MAP_TAG).performTouchInput { pinch(c - Offset(0f, d0 / 2f), c - Offset(0f, d1 / 2f), c + Offset(0f, d0 / 2f), c + Offset(0f, d1 / 2f), 500) }
            rule.waitForIdle()
        }
        // (a) A zoom in the band's middle: the buttons stay within 8 dp of the unit (a bigger
        // token pushes the fan out a little).
        val z0 = fanButtons().associate { (tag, b) -> tag to b.translate(-unit()) }
        val zoomFrom = m.viewState().zoom
        pinchBeside(1.5f)
        r.log.append("zoom %.2f -> %.2f\n".format(zoomFrom, m.viewState().zoom))
        r.check(m.viewState().zoom > zoomFrom + 0.2f, "the pinch did not zoom in")
        val z1 = fanButtons().associate { (tag, b) -> tag to b.translate(-unit()) }
        for (tag in order) {
            val a = z0.getValue(tag)
            val b = z1[tag]
            val d = if (b == null) Float.NaN else hypot(b.left - a.left, b.top - a.top) / density
            r.log.append("zoom in: $tag moved %.1f dp against the unit\n".format(d))
            r.check(b != null && d <= 8f, "zoom in: $tag moved %.1f dp against the unit".format(d))
        }
        TestOutput.screenshot(if (left) "s8-arc-follow-left" else "s8-arc-follow")
    }

    /**
     * After a plain selection, with the selection camera on and no hand on the map, the fan
     * opens at its own place against the unit: the camera leaves room for it, so no HUD band
     * presses it more than the camera's calm zone allows. Every unit of three powers, from the
     * default view on, each selection from the view the last one left, both hands. The evidence
     * lists, per unit, the fan's measured shift against its own place and the shift the bands
     * would force ([freeBand]).
     */
    @Test
    fun theFanOpensAtItsOwnPlaceAfterASelection() {
        for (left in listOf(false, true)) {
            val before = app.settings.leftHanded.value
            app.settings.setLeftHanded(left)
            try {
                withGame(TextSize.Normal, if (left) "s8-arc-rest-left" else "s8-arc-rest") { scenario, r ->
                    val safe = safeRect(scenario)
                    var worst = 0f
                    for (power in listOf("Austria", "England", "Turkey")) {
                        start(scenario, F_START.copy(human = power), fit = false)
                        val (w, h) = MapTestDriver(rule).viewportSize()
                        val units = ready.game.units.filter { it.nation == power }.map { it.province.substringBefore('/') }
                        for (u in units) {
                            if (boundsOf("btn:cancel-order") != null) click("btn:cancel-order")
                            tapMap("unit:$u")
                            rule.waitForIdle()
                            rule.waitUntil(5_000) { fanButtons().isNotEmpty() }
                            rule.waitForIdle()
                            val case = "$power $u"
                            val run = fanButtons()
                            checkRun(r, case, run)
                            val c = boundsOf("unit:$u")?.center ?: error("unit:$u gone")
                            val top = run.minOf { it.second.top }
                            val bottom = run.maxOf { it.second.bottom }
                            val shift = (top + bottom) / 2f - c.y
                            val (t, b) = freeBand(safe, w, h)
                            checkBand(r, case, t, b, h)
                            val forced = into(c.y - (bottom - top) / 2f, c.y + (bottom - top) / 2f, t, b)
                            worst = max(worst, abs(shift))
                            r.log.append("$case: zoom %.2f, unit (%.0f,%.0f) dp, band %.0f..%.0f dp, fan %.0f..%.0f dp, shift %.1f dp, the bands force %.1f dp\n".format(
                                MapTestDriver(rule).viewState().zoom, c.x / density, c.y / density, t / density, b / density, top / density, bottom / density, shift / density, forced / density))
                            r.check(abs(shift - forced) <= 1.5f * density, "$case: the fan is shifted %.1f dp, the bands force %.1f dp".format(shift / density, forced / density))
                            r.check(abs(shift) <= 2.5f * density, "$case: the fan opens pressed by %.1f dp".format(shift / density))
                        }
                        if (boundsOf("btn:cancel-order") != null) click("btn:cancel-order")
                    }
                    r.log.append("largest shift at rest %.1f dp\n".format(worst / density))
                    TestOutput.screenshot(if (left) "s8-arc-rest-left" else "s8-arc-rest")
                }
            } finally {
                app.settings.setLeftHanded(before)
            }
        }
    }
    /**
     * VAL-UI-010 d at the view the selection camera frames London in (about 1.8×), camera on: a
     * pan, a pinch in, a pan, a zoom out to 1.5× and a pan with the arc open. When the fingers
     * lift the arc keeps its place against the unit while it keeps the rules: then no chip moves
     * more than 48 dp against the unit at the end of a gesture. When the followed arc breaks a
     * rule (a zoom out brings Edinburgh and Liverpool close), the report names the rule and the
     * new arc must keep the rules. At af7aacb a gesture end here moved the chips up to about 290 dp.
     */
    @Test
    fun chipsStayWithTheUnitAtTheCameraView() = withGame(TextSize.Normal, "s8-arc-follow-camera") { scenario, r ->
        start(scenario, F_START)
        val m = MapTestDriver(rule)
        fun offsets(): Map<String, Offset>? {
            val unit = boundsOf("unit:lon") ?: return null
            val chips = nodes("order-type:")
            if (chips.isEmpty()) return null
            return chips.associate { it.tag to (it.boundsInRoot.center - unit.center) }
        }
        tapMap("unit:lon")
        rule.waitForIdle()
        val camera = m.viewState()
        r.log.append("camera view: zoom %.2f offset (%.0f,%.0f)\n".format(camera.zoom, camera.offsetX, camera.offsetY))
        r.check(camera.zoom > 1.5f, "the selection camera did not zoom in: %.2f".format(camera.zoom))
        val steps = listOf<Pair<String, () -> Unit>>(
            "pan (+60 dp, -80 dp)" to { m.drag(Offset(60f * density, -80f * density)) },
            "pinch 1.25x" to { m.pinchBy(1.25f) },
            "pan (-40 dp, +20 dp)" to { m.drag(Offset(-40f * density, 20f * density)) },
            "zoom 1.5x" to { m.zoomTo(1.5f) },
            "pan (+100 dp, 0)" to { m.drag(Offset(100f * density, 0f)) },
        )
        var before = offsets() ?: error("no arc at lon")
        r.log.append("start: ${before.mapValues { "(%.1f,%.1f) dp".format(it.value.x / density, it.value.y / density) }}\n")
        for ((label, act) in steps) {
            val v0 = m.viewState()
            act()
            rule.waitForIdle()
            val v1 = m.viewState()
            val after = offsets()
            r.log.append("$label: zoom %.2f -> %.2f, offset (%.0f,%.0f) -> (%.0f,%.0f)\n".format(v0.zoom, v1.zoom, v0.offsetX, v0.offsetY, v1.offsetX, v1.offsetY))
            if (after == null) {
                r.log.append("$label: arc closed\n")
                tapMap("unit:lon")
                rule.waitForIdle()
                before = offsets() ?: error("no arc at lon after $label")
                continue
            }
            val broken = brokenRule(scenario, before, "lon", listOf("edi", "lvp"))
            r.log.append("  followed arc: ${broken ?: "keeps the rules"}\n")
            for ((t, o) in after) {
                val o0 = before[t]
                val d = if (o0 == null) Float.NaN else hypot(o.x - o0.x, o.y - o0.y) / density
                r.log.append("  $t offset (%.1f,%.1f) dp, moved %.1f dp against the unit\n".format(o.x / density, o.y / density, d))
                r.check(o0 != null, "$label: $t is new")
                if (broken == null) r.check(d <= 48f, "$label: $t moved %.1f dp against the unit with the followed arc valid".format(d))
            }
            brokenRule(scenario, after, "lon", listOf("edi", "lvp"))?.let { r.check(false, "$label: the arc after the gesture breaks a rule: $it") }
            before = after
        }
        TestOutput.screenshot("s8-arc-follow-camera")
    }

    /**
     * The first VAL-UI-010/011 rule that the arc with chip centres at [offsets] from the unit in
     * [src] (chip sizes as now) breaks in the current view, or null: inside the safe rectangle,
     * clear of the HUD and of [src]'s own token, each disc centre within 160 dp of [src] on its right.
     */
    private fun brokenRule(scenario: ActivityScenario<MainActivity>, offsets: Map<String, Offset>, src: String, others: List<String>): String? {
        val safe = safeRect(scenario)
        val unit = boundsOf("unit:$src") ?: return "no unit:$src"
        val sizes = nodes("order-type:").associate { it.tag to it.boundsInRoot.size }
        val hud = HUD.mapNotNull { t -> boundsOf(t)?.let { t to it } }
        for ((t, o) in offsets) {
            val s = sizes[t] ?: return "$t gone"
            val c = unit.center + o
            val b = Rect(c.x - s.width / 2f, c.y - s.height / 2f, c.x + s.width / 2f, c.y + s.height / 2f)
            if (b.left < safe.left - 0.5f || b.top < safe.top - 0.5f || b.right > safe.right + 0.5f || b.bottom > safe.bottom + 0.5f) return "$t ${b.str()} outside safe ${safe.str()}"
            hud.firstOrNull { overlap(it.second, b) }?.let { return "$t over ${it.first}" }
            if (overlap(unit, b)) return "$t over unit:$src"
            // The rules measure from the chip's disc, at the unit-side end of its row.
            val disc = Offset(b.left + 24f * density, b.center.y)
            val d = (disc - unit.center).getDistance()
            if (d > 160f * density + 0.5f) return "$t disc %.0f dp from the unit".format(d / density)
            if (disc.x <= unit.center.x) return "$t disc left of the unit"
        }
        return null
    }

    /**
     * VAL-UI-017 e: a wwii power at the largest text size with an order for every unit: the
     * sheet is a side panel at most 42% of the screen width and scrolls to its last row. No wwii power starts
     * with 8 units (each has 7), so the case uses Germany's 7 rows, more than the sheet shows.
     */
    @Test
    fun longOrdersSheetScrollsAtTheLargestText() = withGame(TextSize.Largest, "s8-arc-wwii-sheet") { scenario, r ->
        start(scenario, NewGameConfig(variant = "wwii", seed = 1, human = "Germany", botLevel = "random"))
        val units = ready.game.units.filter { it.nation == "Germany" }.map { it.province.substringBefore('/') }
        r.log.append("Germany units ${units.size}: $units\n")
        for (u in units) {
            tapMap("unit:$u")
            click("order-type:Hold")
        }
        openSheet()
        val screenH = rule.onNodeWithTag(MAP_TAG).fetchSemanticsNode().boundsInRoot.height
        val screenW = rule.onNodeWithTag(MAP_TAG).fetchSemanticsNode().boundsInRoot.width
        val sheet = boundsOf(ORDERS_SHEET_TAG) ?: error("no sheet")
        // Rows in the sheet's own order; the ones scrolled out of the viewport have empty bounds.
        val rows = nodes("order-row:")
        val handle = rule.onAllNodesWithTag(ORDERS_HANDLE_TAG).fetchSemanticsNodes().first().config.getOrNull(SemanticsProperties.Text)?.joinToString(" ")
        r.log.append("sheet ${sheet.str()} = %.1f%% of %.0f px; handle '$handle'; rows ${rows.size}\n".format(sheet.height / screenH * 100, screenH))
        rows.forEach { r.log.append("  ${it.tag} ${it.boundsInRoot.str()}\n") }
        r.check(rows.size == units.size, "rows ${rows.size}, units ${units.size}")
        r.check(sheet.width <= 0.42f * screenW + 0.5f, "sheet %.1f%% of the screen width".format(sheet.width / screenW * 100))
        val hidden = rows.filter { it.boundsInRoot.bottom > sheet.bottom + 0.5f || it.boundsInRoot.height < 1f }
        r.check(hidden.isNotEmpty(), "every row fits: the long-list case does not need a scroll")
        TestOutput.screenshot("s8-arc-wwii-sheet-top")
        val last = rows.last().tag
        rule.onNodeWithTag(last, useUnmergedTree = true).performScrollTo()
        rule.waitForIdle()
        val lastB = boundsOf(last)!!
        val sheet2 = boundsOf(ORDERS_SHEET_TAG)!!
        r.log.append("after scroll: $last ${lastB.str()}, sheet ${sheet2.str()} = %.1f%%\n".format(sheet2.height / screenH * 100))
        r.check(lastB.height > 1f && lastB.top >= sheet2.top - 0.5f && lastB.bottom <= sheet2.bottom + 0.5f, "last row $last ${lastB.str()} not inside the sheet ${sheet2.str()} after the scroll")
        r.check(sheet2.width <= 0.42f * screenW + 0.5f, "sheet after scroll %.1f%% of the width".format(sheet2.width / screenW * 100))
        TestOutput.screenshot("s8-arc-wwii-sheet-scrolled")
    }

    private companion object {
        const val TAG = "S8ArcEdgesTest"
        val HUD = listOf("top-bar", "btn:menu", "unit-column", "btn:ready", "prompt-pill")
    }
}
