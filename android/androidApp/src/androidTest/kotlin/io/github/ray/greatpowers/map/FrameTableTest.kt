package io.github.ray.greatpowers.map

import android.util.Log
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.orders.OrderTestDriver
import io.github.ray.greatpowers.orders.scenarioSave
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapAssets
import io.github.ray.greatpowers.shared.map.MapViewState
import io.github.ray.greatpowers.shared.map.MapViewport
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.SelectionCameraLog
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.math.min

/**
 * The game map on its table (frame A2) on the device: the default view of a new game on three
 * maps and of a loaded save shows no table; «Show the whole map» sets 0.9x with the map centred
 * and the frame on every side after a pinch, with a unit selected and during a camera move; the
 * Home backdrop and the map picker are shown for the record. Evidence: `frame-a2.txt` and
 * `val-frame-*.png` in the additional test output dir.
 */
@RunWith(AndroidJUnit4::class)
class FrameTableTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val log = StringBuilder()
    private val failures = mutableListOf<String>()

    private fun check(ok: Boolean, msg: String) {
        if (!ok) failures += msg
    }

    private fun finish(name: String) {
        TestOutput.write(name, log.toString() + "\nfailures (${failures.size}):\n" + failures.joinToString("\n"))
        Log.i("FrameTableTest", log.toString())
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    /** The widest strip past any edge of a [mapW] × [mapH] map that [v] shows in the map area. */
    private fun tableShown(v: MapViewState, w: Float, h: Float, mapW: Int, mapH: Int): Float {
        val s = v.fitScale * v.zoom
        return maxOf(0f, v.offsetX, v.offsetY, maxOf(w - (v.offsetX + mapW * s), h - (v.offsetY + mapH * s)))
    }

    private fun MapViewState.str() = "%.3fx (%.1f, %.1f)".format(java.util.Locale.US, zoom, offsetX, offsetY)

    /** VAL-FRAME-005 and VAL-FRAME-014. */
    @Test
    fun theDefaultViewShowsNoTable() {
        launchMain().use { scenario ->
            val d = OrderTestDriver(rule, scenario)
            val m = MapTestDriver(rule)
            try {
                scenario.backToHome()
                scenario.onActivity { d.app.game.pickGuardMs = 0 }
                rule.waitUntil(10_000) { d.tags("btn:new-game").isNotEmpty() }
                rule.waitForIdle()
                TestOutput.screenshot("val-frame-014-home")
                for (variant in listOf("classical", "civilwar", "wwii")) {
                    d.click("btn:new-game")
                    rule.waitUntil(20_000) { d.tags("variant:$variant").isNotEmpty() }
                    if (variant == "classical") TestOutput.screenshot("val-frame-014-picker")
                    d.pickMap(variant)
                    rule.waitUntil(10_000) { d.tags("power:").isNotEmpty() }
                    d.click("power:" + d.tags("power:").sorted().first())
                    d.click("level:easy")
                    d.click("btn:start")
                    rule.waitUntil(30_000) { d.tags("btn:ready").isNotEmpty() }
                    m.waitReady()
                    opened(variant, variant, m)
                    scenario.backToHome()
                    rule.waitUntil(10_000) { d.tags("btn:new-game").isNotEmpty() }
                }
                scenario.onActivity { d.app.loadGame(scenarioSave("f-convoy")) }
                rule.waitUntil(30_000) { (d.game.state.value as? GameUiState.Ready) != null && d.tags("btn:ready").isNotEmpty() }
                m.waitReady()
                opened("load", "classical", m)
            } finally {
                scenario.backToHome()
                finish("frame-a2-default-view.txt")
            }
        }
    }

    private fun opened(name: String, variant: String, m: MapTestDriver) {
        val model = runBlocking { MapAssets.load(variant) }
        val (w, h) = m.viewportSize()
        val v = m.viewState()
        val shown = tableShown(v, w, h, model.width, model.height)
        log.append("$name: ${v.str()} in %.0fx%.0f, table strip %.1f px\n".format(java.util.Locale.US, w, h, shown))
        check(shown <= 1f, "$name: the default view shows %.1f px of table".format(java.util.Locale.US, shown))
        TestOutput.screenshot("val-frame-005-$name")
    }

    /** VAL-FRAME-008: «Show the whole map» after a pinch, with a unit selected and during a camera move. */
    @Test
    fun showTheWholeMapCentresTheMapAtItsFarthestZoom() {
        launchMain().use { scenario ->
            val d = OrderTestDriver(rule, scenario)
            val m = MapTestDriver(rule)
            try {
                scenario.onActivity { _ ->
                    d.app.game.pickGuardMs = 0
                    d.app.startGame(io.github.ray.greatpowers.orders.F_START)
                }
                rule.waitUntil(30_000) { (d.game.state.value as? GameUiState.Ready) != null && d.game.orders.value.entry != null }
                m.waitReady()
                val model = runBlocking { MapAssets.load("classical") }

                m.zoomTo(3f)
                log.append("a: pinched to ${m.viewState().str()}\n")
                m.fitWhole()
                fitted("a", m, model.width, model.height)

                d.tapMap("unit:lon")
                rule.waitForIdle()
                log.append("b: lon selected at ${m.viewState().str()}\n")
                m.fitWhole()
                fitted("b", m, model.width, model.height)
                d.click("btn:cancel-order")

                val starts = SelectionCameraLog.starts
                val trace = java.util.Collections.synchronizedList(mutableListOf<Pair<Long, MapViewState>>())
                SelectionCameraLog.trace = trace
                rule.mainClock.autoAdvance = false
                var moving = false
                try {
                    rule.onNodeWithTag("province:edi").performSemanticsAction(SemanticsActions.OnClick)
                    repeat(6) { rule.mainClock.advanceTimeByFrame() }
                    moving = SelectionCameraLog.starts > starts && trace.isNotEmpty()
                    log.append("c: edi selected, camera started ${SelectionCameraLog.starts > starts}, ${trace.size} frames before the fit\n")
                    val actions = rule.onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[SemanticsActions.CustomActions]
                    InstrumentationRegistry.getInstrumentation().runOnMainSync { actions.single().action() }
                    repeat(40) { rule.mainClock.advanceTimeByFrame() }
                } finally {
                    rule.mainClock.autoAdvance = true
                    SelectionCameraLog.trace = null
                }
                rule.waitForIdle()
                check(moving, "c: the camera move had not started before the fit")
                fitted("c", m, model.width, model.height)
            } finally {
                scenario.backToHome()
                finish("frame-a2-fit-whole.txt")
            }
        }
    }

    private fun fitted(case: String, m: MapTestDriver, mapW: Int, mapH: Int) {
        val v = m.viewState()
        val (w, h) = m.viewportSize()
        val s = v.fitScale * v.zoom
        val dx = v.offsetX - (w - mapW * s) / 2f
        val dy = v.offsetY - (h - mapH * s) / 2f
        val margin = MapViewport.TABLE_MARGIN_SHARE * min(mapW, mapH) * s
        val strips = listOf(v.offsetX, v.offsetY, w - (v.offsetX + mapW * s), h - (v.offsetY + mapH * s))
        log.append("$case: fit ${v.str()}, off centre (%.1f, %.1f) px, strips %s, margin %.1f px\n".format(java.util.Locale.US, dx, dy, strips.map { "%.1f".format(java.util.Locale.US, it) }, margin))
        check(abs(v.zoom - MapTestDriver.FAR_ZOOM) <= 0.01f, "$case: zoom ${v.zoom}")
        check(abs(dx) <= 2f && abs(dy) <= 2f, "$case: off centre by (%.1f, %.1f) px".format(java.util.Locale.US, dx, dy))
        check(strips.all { it >= margin - 1f }, "$case: a strip under the table margin $margin: $strips")
        TestOutput.screenshot("val-frame-008-$case")
    }
}
