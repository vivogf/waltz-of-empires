package io.github.ray.greatpowers.map

import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.ray.greatpowers.GreatPowersApplication
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.orders.OrderTestDriver
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapAssets
import io.github.ray.greatpowers.shared.map.MapViewport
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * VAL-UI-002 on the device: the map node is the whole window; zoom 1 fits the whole classical
 * map into it; a new game (through the New game sheet) and Continue both open at cover-width
 * centred on the human's home supply centres, clamped to the pan bounds. Evidence:
 * `default-view.txt` and `default-view-*.png` in the additional test output dir.
 */
@RunWith(AndroidJUnit4::class)
class DefaultViewTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    @Test
    fun newGameAndContinueOpenAtCoverWidthOnTheHomeCentres() {
        val log = StringBuilder()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val d = OrderTestDriver(rule, scenario)
            val m = MapTestDriver(rule)
            var window = Offset.Zero
            try {
                scenario.backToHome()
                scenario.onActivity { a ->
                    a.application.let { (it as GreatPowersApplication).game.pickGuardMs = 0 }
                    window = Offset(a.window.decorView.width.toFloat(), a.window.decorView.height.toFloat())
                }
                rule.waitUntil(10_000) { d.tags("btn:new-game").isNotEmpty() }
                d.click("btn:new-game")
                d.pickMap()
                d.click("power:France")
                d.click("level:easy")
                d.click("btn:start")
                rule.waitUntil(30_000) { d.tags("btn:ready").isNotEmpty() }
                m.waitReady()
                check("new-game", "classical", m, window, log)
                TestOutput.screenshot("default-view-new-game")

                // Leave for Home (the game is saved), then Continue.
                scenario.backToHome()
                rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag("btn:continue")).fetchSemanticsNodes().isNotEmpty() }
                d.click("btn:continue")
                rule.waitUntil(30_000) { d.tags("btn:ready").isNotEmpty() }
                m.waitReady()
                check("continue", "classical", m, window, log)
                TestOutput.screenshot("default-view-continue")
            } finally {
                TestOutput.write("default-view.txt", log.toString())
                Log.i("DefaultViewTest", log.toString())
                scenario.backToHome()
            }
        }
    }

    /**
     * VAL-CROSS-023 (instrumented part): a new World War II game for the first offered power
     * opens at cover-width on that power's home centres; the arc of the own unit nearest a
     * screen edge lies inside the safe rectangle; a Move entered by a real touch on a target dot
     * lands in the core state after Ready (the unit at the target, or still at home on a bounce).
     * Evidence: `large-map-wwii.txt` and `large-map-wwii-*.png`.
     */
    @Test
    fun largeMapOpensOnTheHomeCentresAndKeepsTheArcInside() {
        val log = StringBuilder()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val d = OrderTestDriver(rule, scenario)
            val m = MapTestDriver(rule)
            var window = Offset.Zero
            var safe = Rect.Zero
            val holder: GameStateHolder = (androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as GreatPowersApplication).game
            try {
                scenario.backToHome()
                scenario.onActivity { a ->
                    a.application.let { (it as GreatPowersApplication).game.pickGuardMs = 0 }
                    window = Offset(a.window.decorView.width.toFloat(), a.window.decorView.height.toFloat())
                    safe = io.github.ray.greatpowers.overlaySafeComposeRect(a)
                }
                rule.waitUntil(10_000) { d.tags("btn:new-game").isNotEmpty() }
                d.click("btn:new-game")
                d.pickMap("wwii")
                rule.waitUntil(10_000) { d.tags("power:").isNotEmpty() }
                val first = d.tags("power:").minBy { d.bounds("power:$it").let { b -> b.top * 10_000 + b.left } }
                log.append("first offered power: $first\n")
                d.click("power:$first")
                d.click("level:easy")
                d.click("btn:start")
                rule.waitUntil(30_000) { d.tags("btn:ready").isNotEmpty() }
                m.waitReady()
                check("wwii", "wwii", m, window, log)
                TestOutput.screenshot("large-map-wwii-default-view")

                // The own unit nearest a screen edge, among those the default view shows.
                val start = (holder.state.value as GameUiState.Ready).game
                val own = start.units.filter { it.nation == start.human }.map { it.province.substringBefore('/') }
                val shown = own.filter { d.tags("unit:$it").isNotEmpty() }.associateWith { d.bounds("unit:$it") }
                    .filterValues { b -> b.left >= safe.left && b.top >= safe.top && b.right <= safe.right && b.bottom <= safe.bottom && !m.coveredByHudOnly(b.center) }
                assertTrue("no own unit on screen: $own", shown.isNotEmpty())
                val (edge, edgeBounds) = shown.minBy { (_, b) ->
                    minOf(b.center.x - safe.left, safe.right - b.center.x, b.center.y - safe.top, safe.bottom - b.center.y)
                }
                log.append("own units $own, shown ${shown.keys}, nearest an edge: $edge at $edgeBounds; safe=$safe\n")
                d.tapMap("unit:$edge")
                rule.waitUntil(5_000) { d.tags("order-arc").isNotEmpty() }
                rule.waitForIdle()
                val chips = d.tags("order-type:")
                assertTrue("no chips for $edge", chips.isNotEmpty())
                for (c in chips) {
                    val b = d.bounds("order-type:$c")
                    log.append("chip $c: $b\n")
                    assertTrue("chip $c at $b outside the safe rectangle $safe", b.left >= safe.left - 0.5f && b.top >= safe.top - 0.5f && b.right <= safe.right + 0.5f && b.bottom <= safe.bottom + 0.5f)
                }
                TestOutput.screenshot("large-map-wwii-edge-arc")

                // A Move: the first target dot gets a real touch on the map.
                assertTrue("$edge has no Move", "Move" in chips)
                d.click("order-type:Move")
                rule.waitUntil(5_000) { d.tags("target:").isNotEmpty() }
                val target = d.tags("target:").sorted().first()
                d.click("target:$target")
                rule.waitUntil(5_000) { d.tags("order-row:").contains(edge) }
                log.append("move $edge -> $target; rows ${d.tags("order-row:")}\n")
                d.closeSheet()
                d.readyAndWait(120_000)
                rule.waitUntil(120_000) { (holder.state.value as? GameUiState.Ready)?.game?.phase != start.phase }
                val after = (holder.state.value as GameUiState.Ready).game
                val atTarget = after.units.any { it.nation == start.human && it.province.substringBefore('/') == target.substringBefore('/') }
                val stayed = after.units.any { it.nation == start.human && it.province.substringBefore('/') == edge }
                log.append("after Ready: phase ${after.phase}; at target $atTarget; still at $edge $stayed\n")
                assertTrue("the Move $edge -> $target left no trace in the core state", atTarget || stayed)
                TestOutput.screenshot("large-map-wwii-after-ready")
            } finally {
                TestOutput.write("large-map-wwii.txt", log.toString())
                Log.i("DefaultViewTest", log.toString())
                scenario.backToHome()
            }
        }
    }

    private fun check(what: String, variant: String, m: MapTestDriver, window: Offset, log: StringBuilder) {
        val bounds = rule.onAllNodes(hasTestTag(MAP_TAG)).fetchSemanticsNodes().single().boundsInWindow
        val v = m.viewState()
        val (w, h) = m.viewportSize()
        val model = runBlocking { MapAssets.load(variant) }
        val app = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as GreatPowersApplication
        val human = (app.game.state.value as GameUiState.Ready).game.human
        val focus = model.defaultFocus(human)
        val fit = minOf(w / model.width, h / model.height)
        val cover = MapViewport.coverWidthZoom(model.width, model.height, w, h)
        val s = v.fitScale * v.zoom
        // At cover width the map is as wide as the view; float rounding can put the low end a hair above 0.
        val wantX = (w / 2f - focus.x * s).coerceIn(minOf(w - model.width * s, 0f), 0f)
        val wantY = (h / 2f - focus.y * s).coerceIn(minOf(h - model.height * s, 0f), 0f)
        log.append(
            "$what: window=$window map=$bounds viewport=${w}x$h human=$human focus=$focus fit=${v.fitScale} (want $fit) " +
                "zoom=${v.zoom} (cover $cover) offset=(${v.offsetX}, ${v.offsetY}) want=($wantX, $wantY)\n",
        )
        assertEquals("$what: map width is not the window's", window.x, bounds.width, 1f)
        assertEquals("$what: map height is not the window's", window.y, bounds.height, 1f)
        assertEquals("$what: fit", fit, v.fitScale, fit * 0.01f)
        assertEquals("$what: cover-width zoom", cover, v.zoom, cover * 0.01f)
        assertTrue("$what: the map is not as wide as the screen", abs(model.width * s - w) <= 2f)
        assertEquals("$what: x centred on the home centres", wantX, v.offsetX, 2f)
        assertEquals("$what: y centred on the home centres", wantY, v.offsetY, 2f)
    }
}
