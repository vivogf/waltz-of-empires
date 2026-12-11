package io.github.ray.greatpowers

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.map.MapTestDriver
import io.github.ray.greatpowers.map.TestOutput
import io.github.ray.greatpowers.map.launchMain
import io.github.ray.greatpowers.overlaySafeComposeRect
import io.github.ray.greatpowers.hudSafe
import io.github.ray.greatpowers.orders.OrderTestDriver
import io.github.ray.greatpowers.shared.model.NewGameConfig
import io.github.ray.greatpowers.shared.ui.AppMapCovers
import io.github.ray.greatpowers.shared.ui.GameUiState
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The compact HUD on the device, in the device's locale: the idle frame, a selected unit's order
 * fan with the labels on and off, right- and left-handed, the hidden frame, and a unit at the
 * screen edge (selection camera off) and at the map edge (camera on, which pans past the map edge
 * for the fan), both hands. Each case saves a screenshot `hud-<case>.png` and `hud-<case>.txt`
 * with the panel bounds and two shares of the screen that is map: clear of the frame's glass
 * (which reaches the screen edges, insets included) and clear of its controls' bands (the glass
 * inside the overlay-safe area). It checks that the glass touches the screen edges, every control
 * is inside the overlay-safe area, the fan is there and no fan button is under a HUD panel, and
 * the control-band share: 85 % idle, 75 % with a unit selected, 99 % hidden with nothing selected
 * (`hud-hidden-bare.txt`).
 */
@RunWith(AndroidJUnit4::class)
class HudScreenshotsTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app: GreatPowersApplication
        get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as GreatPowersApplication

    private fun bounds(tag: String): Rect? = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.boundsInRoot

    private fun tags(prefix: String): List<String> =
        rule.onAllNodes(SemanticsMatcher("tag $prefix") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true }, useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }

    /** Share of the window (0..1) under none of [rects]. */
    private fun freeShare(root: Rect, rects: List<Rect>): Float {
        var free = 0
        var all = 0
        var y = root.top + 2f
        while (y < root.bottom) {
            var x = root.left + 2f
            while (x < root.right) {
                all++
                if (rects.none { it.contains(Offset(x, y)) }) free++
                x += 6f
            }
            y += 6f
        }
        return free.toFloat() / all
    }

    private fun pct(f: Float) = "%.1f".format(java.util.Locale.ROOT, f * 100)

    private fun near(a: Float, b: Float) = kotlin.math.abs(a - b) <= 1.5f

    private fun shot(
        name: String,
        human: String,
        unit: String?,
        labels: Boolean = true,
        leftHanded: Boolean = false,
        camera: Boolean = true,
        fit: Boolean = false,
        hidden: Boolean = false,
    ) {
        val s = app.settings
        val before = s.orderLabels.value to s.leftHanded.value
        s.setOrderLabels(labels)
        s.setLeftHanded(leftHanded)
        try {
            launchMain(selectionCamera = camera).use { scenario ->
                val d = OrderTestDriver(rule, scenario)
                try {
                    scenario.onActivity { app.game.pickGuardMs = 0; app.startGame(NewGameConfig(variant = "classical", seed = 1, human = human, botLevel = "random")) }
                    rule.waitUntil(30_000) { (app.game.state.value as? GameUiState.Ready)?.game?.human == human && app.game.orders.value.entry != null }
                    MapTestDriver(rule).waitReady(fitWhole = fit)
                    var safe = Rect.Zero
                    var ok: (String, Rect) -> Boolean = { _, _ -> false }
                    scenario.onActivity { safe = overlaySafeComposeRect(it); ok = hudSafe(it) }
                    val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
                    val inSafe = { rs: List<Rect> -> rs.mapNotNull { r -> r.intersect(safe).takeIf { it.width > 0f && it.height > 0f } } }
                    if (hidden) {
                        rule.onNodeWithTag("btn:hide-hud").performClick()
                        rule.waitUntil(5_000) { bounds("btn:show-hud") != null }
                        rule.waitForIdle()
                        // Hidden with nothing selected, only the restore button covers the map.
                        val covers = AppMapCovers.rects.toList()
                        val glass = freeShare(root, covers)
                        val bare = freeShare(root, inSafe(covers))
                        TestOutput.write("hud-$name-bare.txt", "free map glass ${pct(glass)} % controls ${pct(bare)} %\nsafe $safe\ncovers $covers\n")
                        assertTrue("$name: hidden free map $bare < 0.99", bare >= 0.99f)
                    }
                    if (unit != null) {
                        // Hidden, the rail is gone: the unit is selected as a map tap would.
                        if (hidden) scenario.onActivity { app.game.selectUnit(unit) } else d.click("unit-tile:$unit")
                        rule.waitUntil(5_000) { (tags("order-type:") + tags("order-off:")).isNotEmpty() }
                    }
                    rule.mainClock.advanceTimeBy(1_500)
                    rule.waitForIdle()
                    TestOutput.screenshot("hud-$name")
                    val buttons = tags("order-type:") + tags("order-off:")
                    val hud = listOf("top-bar-glass", "top-bar", "btn:hide-hud", "btn:show-hud", "restore-glass", "rail", "menu-glass", "btn:menu", "unit-column", "ready-glass", "btn:ready", "prompt-pill", "hint-pill")
                        .mapNotNull { t -> bounds(t)?.let { t to it } }
                    val panels = hud.filter { (t, _) -> t != "top-bar-glass" && t != "rail" && t != "restore-glass" && t != "menu-glass" && t != "ready-glass" }
                    val under = buttons.flatMap { b ->
                        val r = bounds(b)!!
                        val disc = if (leftHanded) Rect(r.right - r.height, r.top, r.right, r.bottom) else Rect(r.left, r.top, r.left + r.height, r.bottom)
                        panels.filter { (_, h) -> h.overlaps(disc) }.map { (t, h) -> "$b $disc under $t $h" }
                    }
                    val covers = AppMapCovers.rects.toList()
                    val glass = freeShare(root, covers)
                    val controls = freeShare(root, inSafe(covers))
                    // The frame's glass on the screen edges (left-handed: mirrored).
                    val edges = mutableListOf<String>()
                    fun edge(tag: String, side: String) {
                        val r = bounds(tag) ?: return
                        val v = when (side) { "top" -> r.top; "bottom" -> r.bottom; "left" -> r.left; else -> r.right }
                        val want = when (side) { "top", "left" -> 0f; "bottom" -> root.bottom; else -> root.right }
                        if (!near(v, want)) edges += "$tag $side $v != $want ($r)"
                    }
                    val near = if (leftHanded) "right" else "left"
                    val far = if (leftHanded) "left" else "right"
                    if (hidden) {
                        edge("restore-glass", "top"); edge("restore-glass", far)
                    } else {
                        edge("top-bar-glass", "top"); edge("top-bar-glass", near)
                        edge("rail", "top"); edge("rail", "bottom"); edge("rail", far)
                        edge("menu-glass", "top"); edge("menu-glass", far)
                        edge("ready-glass", "bottom"); edge("ready-glass", far)
                    }
                    for (line in listOf("prompt-pill", "hint-pill")) if (bounds(line) != null) { edge(line, "bottom"); if (!hidden) edge(line, near) }
                    // Every control inside the overlay-safe area.
                    val controlTags = listOf("btn:menu", "btn:hide-hud", "btn:show-hud", "btn:ready", "orders-handle", "btn:cancel-order", "btn:back-to-types") + tags("unit-tile:")
                    val outside = controlTags.mapNotNull { t ->
                        bounds(t)?.takeIf { !ok(t, it) }?.let { "$t $it" }
                    }
                    TestOutput.write(
                        "hud-$name.txt",
                        "free map glass ${pct(glass)} % controls ${pct(controls)} %\nroot $root\nsafe $safe\nedges $edges\noutside safe $outside\n" +
                            "covers $covers\nbuttons ${buttons.map { it to bounds(it) }}\nhud $hud\nunder $under\n",
                    )
                    val least = if (unit != null) 0.75f else 0.85f
                    assertTrue("$name: free map $controls < $least", controls >= least)
                    assertTrue("$name: glass off the screen edges $edges", edges.isEmpty())
                    assertTrue("$name: controls outside the safe area $outside", outside.isEmpty())
                    if (unit != null) {
                        assertTrue("$name: no fan", buttons.isNotEmpty())
                        // The setting reaches the fan: a labelled button is its 48 dp disc area plus the
                        // label plate, an unlabelled one is the disc area alone.
                        val dp = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
                        val widest = buttons.maxOf { bounds(it)!!.width } / dp
                        if (labels) assertTrue("$name: labelled fan button only $widest dp wide", widest > 80f)
                        else assertTrue("$name: unlabelled fan button $widest dp wide", widest <= 49f)
                    }
                    assertTrue("$name: $under", under.isEmpty())
                } finally {
                    scenario.onActivity {
                        app.game.setHudHidden(false)
                        do { } while (app.navigator.back())
                    }
                }
            }
        } finally {
            s.setOrderLabels(before.first)
            s.setLeftHanded(before.second)
        }
    }

    @Test fun idle() = shot("idle", "England", null)

    @Test fun idleLeftHanded() = shot("idle-left-handed", "England", null, leftHanded = true)

    @Test fun selected() = shot("selected", "England", "lon")

    @Test fun labelsOff() = shot("labels-off", "England", "lon", labels = false)

    @Test fun leftHanded() = shot("left-handed", "England", "lon", leftHanded = true)

    /** The hidden frame: only the restore button; a unit still gets its fan and its order line. */
    @Test fun hidden() = shot("hidden", "England", "lon", hidden = true)

    @Test fun hiddenLeftHanded() = shot("hidden-left-handed", "England", "lon", leftHanded = true, hidden = true)

    /** Camera off at the whole-map view: Russia's units stand near the screen's right edge. */
    @Test fun screenEdge() = shot("screen-edge-stp", "Russia", "stp", camera = false, fit = true)

    @Test fun screenEdgeLeftHanded() = shot("screen-edge-lvp-left-handed", "England", "lvp", leftHanded = true, camera = false, fit = true)

    /** Camera on: units at the map's edge on the fan's side; the camera pans past the edge for the fan. */
    @Test fun mapEdge() = shot("map-edge-sev", "Russia", "sev")

    @Test fun mapEdgeLeftHanded() = shot("map-edge-lvp-left-handed", "England", "lvp", leftHanded = true)
}
