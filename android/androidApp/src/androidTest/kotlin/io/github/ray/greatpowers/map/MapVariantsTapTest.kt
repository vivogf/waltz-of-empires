package io.github.ray.greatpowers.map

import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.ray.greatpowers.GreatPowersApplication
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapAssets
import io.github.ray.greatpowers.shared.map.MapModel
import io.github.ray.greatpowers.shared.map.MapViewState
import io.github.ray.greatpowers.shared.map.PieceSizes
import io.github.ray.greatpowers.shared.model.NewGameConfig
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.ui.GameUiState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.math.pow

/**
 * VAL-VAR-032: on every map, a real tap on the unit anchor of each province in map.json at
 * fit-screen selects that province. For anchors under a control or a fleet badge, first
 * uncover that same anchor with real map gestures. No province may be skipped. Logs
 * `tap-<map>-1x.txt` with N/N go to the additional test output dir.
 */
@RunWith(AndroidJUnit4::class)
class MapVariantsTapTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private fun selectedProvinces(): List<String> =
        rule.onAllNodes(SemanticsMatcher("province tag") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("province:") == true })
            .fetchSemanticsNodes()
            .filter { it.config.getOrNull(SemanticsProperties.Selected) == true }
            .map { it.config[SemanticsProperties.TestTag].removePrefix("province:") }

    /** A visible fleet badge may extend over an empty province on a small-scale map. */
    private fun coveringBadge(model: MapModel, state: StateDto, id: String, v: MapViewState, density: Float): String? {
        val centres = model.scAnchors()
        val units = state.units.associateBy { it.province.substringBefore('/') }
        if (id in centres || id in units) return null
        val scale = density * v.zoom.pow(PieceSizes.GROWTH)
        val token = PieceSizes.TOKEN_DP * scale
        val dot = PieceSizes.MARK_DP * scale
        val shift = Offset(PieceSizes.BADGE_DX, PieceSizes.BADGE_DY) * token
        fun screen(at: Offset) = v.mapToView(at.x, at.y)
        fun own(base: String) = state.supplyCenters[base] == state.human
        val point = screen(model.unitAnchor(id)!!)

        // A shared hit on two badges, a free centre or another unit stays a province tap.
        val base = centres.keys.singleOrNull { key ->
            val unit = units[key] ?: return@singleOrNull false
            val badge = screen(model.unitAnchor(unit.province)!!) + shift
            val rim = if (own(key)) PieceSizes.BADGE_MARK * (PieceSizes.MARK_OWN - 1f) else 0f
            (point - badge).getDistance() <= dot * (PieceSizes.BADGE_OUTER + rim)
        } ?: return null
        val fleet = units.getValue(base)
        if (!own(base) || fleet.nation != state.human || fleet.type != "Fleet") return null
        for ((key, pos) in centres) {
            val radius = if (own(key)) dot * PieceSizes.MARK_OWN else dot
            if (key !in units && (point - screen(pos)).getDistance() <= radius) return null
        }
        for ((key, unit) in units) {
            if (key != base && (point - screen(model.unitAnchor(unit.province)!!)).getDistance() <= token / 2f) return null
        }
        return base
    }

    private fun tapEveryAnchor(variant: String, expected: Int) {
        val app = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as GreatPowersApplication
        val human = runBlocking { app.repository.variants() }.first { it.id == variant }.nations.first()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { app.startGame(NewGameConfig(variant, seed = 1, human = human, botLevel = "easy")) }
            try {
                val d = MapTestDriver(rule)
                d.waitReady(fitWhole = true)
                val model = runBlocking { MapAssets.load(variant) }
                val state = (app.game.state.value as GameUiState.Ready).game
                val density = app.resources.displayMetrics.density
                val v = d.viewState()
                assertEquals(MapTestDriver.FAR_ZOOM, v.zoom, 0.001f)
                val (w, h) = d.viewportSize()
                d.assertWholeMapVisibleAtFitScreen(model.width, model.height)
                val provinces = model.json.provinces.map { it.id }
                assertEquals(expected, provinces.size)
                val lines = StringBuilder("$variant zoom=${v.zoom} fit=${v.fitScale} viewport=${w}x$h\n")
                val wrong = mutableListOf<String>()
                val covered = mutableListOf<String>()
                val zoomed = mutableListOf<String>()
                var resets = 0
                for (id in provinces) {
                    val a = model.unitAnchor(id)!!
                    // A tap that opened an order arc moved the view (the selection camera): back to 1x.
                    val now = d.viewState()
                    if (abs(now.zoom - v.zoom) > 0.001f || abs(now.offsetX - v.offsetX) > 0.5f || abs(now.offsetY - v.offsetY) > 0.5f) {
                        d.fitWhole()
                        resets++
                    }
                    val fitPoint = v.mapToView(a.x, a.y)
                    val free = d.reachesMapClosingArc(fitPoint)
                    val badge = if (free) coveringBadge(model, state, id, v, density) else null
                    if (badge != null) {
                        // The visible fleet badge must actually own this tap. Then test the province
                        // under it at the same map coordinate, with the pieces spread out by zoom.
                        rule.onNodeWithTag(MAP_TAG).performTouchInput { click(fitPoint) }
                        rule.waitForIdle()
                        assertEquals("$variant $id covered by $badge", listOf(badge), selectedProvinces())
                        Log.i("MapVariantsTapTest", "$variant $id covered by fleet badge $badge")
                        // Close the order fan before the pinch. Its buttons can take the first finger.
                        scenario.onActivity { app.navigator.back() }
                        rule.waitForIdle()
                        assertTrue("$variant $badge order fan still open", app.game.orders.value.draft == null)
                        d.fitWhole()
                    }
                    val at = if (free && badge == null) fitPoint else d.uncover(a)
                    if (at == null) {
                        d.fitWhole()
                        covered += id
                        lines.append("$id -> under the HUD, not tapped\n")
                        continue
                    }
                    val atZoom = at != v.mapToView(a.x, a.y)
                    if (badge != null) {
                        assertTrue("$variant $id still at fit below $badge", atZoom && d.viewState().zoom > v.zoom)
                    }
                    if (atZoom) zoomed += id
                    rule.onNodeWithTag(MAP_TAG).performTouchInput { click(at) }
                    rule.waitForIdle()
                    val got = selectedProvinces()
                    val ok = got == listOf(id)
                    lines.append("$id -> ${got.joinToString(",").ifEmpty { "-" }} ${if (ok) "OK" else "WRONG"}${if (atZoom) " (zoomed in)" else ""}\n")
                    if (!ok) wrong += "$id -> $got"
                    if (atZoom) {
                        d.fitWhole()
                        val back = d.viewState()
                        assertEquals(v.zoom, back.zoom, 0.001f)
                        assertEquals(v.offsetX, back.offsetX, 0.5f)
                        assertEquals(v.offsetY, back.offsetY, 0.5f)
                    }
                }
                val tapped = provinces.size - covered.size
                lines.append("$variant passed ${tapped - wrong.size}/$tapped, zoomed in after a drag ${zoomed.size}: $zoomed, under the HUD ${covered.size}: $covered, view reset with fitWhole after a selection camera move $resets\n")
                TestOutput.write("tap-$variant-1x.txt", lines.toString())
                Log.i("MapVariantsTapTest", lines.toString())
                assertTrue("$variant wrong selections: $wrong", wrong.isEmpty())
                assertTrue("$variant anchors not tapped: $covered", covered.isEmpty())
            } finally {
                scenario.backToHome()
            }
        }
    }

    @Test fun classical() = tapEveryAnchor("classical", 75)
    @Test fun classicalFva() = tapEveryAnchor("classical-fva", 75)
    @Test fun classicalGvi() = tapEveryAnchor("classical-gvi", 75)
    @Test fun ancientmediterranean() = tapEveryAnchor("ancientmediterranean", 79)
    @Test fun atlanticcolonies() = tapEveryAnchor("atlanticcolonies", 119)
    @Test fun civilwar() = tapEveryAnchor("civilwar", 161)
    @Test fun coldwar() = tapEveryAnchor("coldwar", 90)
    @Test fun hundred() = tapEveryAnchor("hundred", 41)
    @Test fun northseawars() = tapEveryAnchor("northseawars", 31)
    @Test fun pure() = tapEveryAnchor("pure", 7)
    @Test fun southamerica4() = tapEveryAnchor("southamerica4", 48)
    @Test fun treatyofverdun() = tapEveryAnchor("treatyofverdun", 32)
    @Test fun wwii() = tapEveryAnchor("wwii", 166)
}
