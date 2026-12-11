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
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * Taps the unit anchor of every province through real touch input on the Game screen (start
 * position, real core) and reads the selection from the `selected` semantics of the
 * `province:<id>` nodes. An order arc left open by the previous tap (an own unit) is closed with
 * Back when one of its chips covers the next anchor. Anchors under a fixed HUD part (the corner
 * pills, the orders handle, the Ready button) are logged and not tapped (a touch there belongs to
 * that control). A tap that opens an order arc moves the view (the selection camera); the next
 * tap point is then read from the moved view or the view is reset first (see [tapAll]), and the
 * log counts both. Logs go to the additional test output dir (`tap-*.txt`) and logcat
 * (tag `MapTapTest`).
 */
@RunWith(AndroidJUnit4::class)
class MapTapTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private fun withMap(block: (MapTestDriver, MapModel) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { (it.application as GreatPowersApplication).startGame() }
            try {
                val d = MapTestDriver(rule)
                d.waitReady(fitWhole = true)
                block(d, runBlocking { MapAssets.load("classical") })
            } finally {
                scenario.backToHome()
            }
        }
    }

    private fun selectedProvinces(): List<String> =
        rule.onAllNodes(SemanticsMatcher("province tag") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("province:") == true })
            .fetchSemanticsNodes()
            .filter { it.config.getOrNull(SemanticsProperties.Selected) == true }
            .map { it.config[SemanticsProperties.TestTag].removePrefix("province:") }

    /** Taps the view position of [node]'s unit anchor and returns the selected provinces. */
    private fun tapAnchor(d: MapTestDriver, model: MapModel, node: String): List<String> {
        val a = model.unitAnchor(node)!!
        val at = d.viewState().mapToView(a.x, a.y)
        rule.onNodeWithTag(MAP_TAG).performTouchInput { click(at) }
        rule.waitForIdle()
        return selectedProvinces()
    }

    /**
     * Taps each of [nodes], logs `node -> selected`, and fails listing every wrong result. With
     * [decoy], each tap is preceded by a tap that must select another province, so a tap that
     * does nothing cannot pass on the previous selection. With [uncover] an anchor under the
     * orders handle or Ready is tapped zoomed in after a drag that brings it to the centre
     * ([MapTestDriver.uncover]); the view then returns to 1×.
     */
    private fun tapAll(
        d: MapTestDriver,
        model: MapModel,
        nodes: List<String>,
        log: String,
        header: String,
        uncover: Boolean = false,
        base: MapViewState = d.viewState(),
        strict: Boolean = true,
        resetLabel: String = "fitWhole",
        restore: () -> Unit = { d.fitWhole() },
        decoy: ((String) -> String)? = null,
    ) {
        val lines = StringBuilder(header).append('\n')
        val wrong = mutableListOf<String>()
        val covered = mutableListOf<String>()
        val zoomed = mutableListOf<String>()
        var zoomUsed = 1f
        var resets = 0
        var fromCurrent = 0
        // A tap that opens an order arc starts the selection camera, which moves the view. Before
        // each tap the view returns to [base] through [restore] (always with [strict]); without
        // [strict] a target that the moved view still shows is tapped there, at the current transform.
        fun realign(n: String) {
            if (sameView(d.viewState(), base)) return
            if (!strict && reachable(d, model, n)) {
                fromCurrent++
                return
            }
            restore()
            resets++
        }
        for (n in nodes) {
            val want = n.substringBefore('/')
            var atZoom = false
            realign(n)
            if (!reachable(d, model, n)) {
                if (uncover && d.uncover(model.unitAnchor(n)!!) != null) {
                    atZoom = true
                    zoomUsed = d.viewState().zoom
                    zoomed += "$n@${"%.2f".format(zoomUsed)}x"
                } else {
                    if (uncover) d.fitWhole()
                    covered += n
                    lines.append("$n -> under the HUD, not tapped\n")
                    continue
                }
            }
            // Zoomed in, the decoy may lie off screen; then the previous selection must differ instead.
            val other = decoy?.invoke(want)?.takeIf { !atZoom || reachable(d, model, it) }
            if (decoy != null && other == null && selectedProvinces() == listOf(want)) {
                d.tapNode("province:" + decoy(want))
            }
            val before = other?.let {
                check(it != want) { "decoy $it equals the target $want" }
                if (!reachable(d, model, it)) {
                    covered += n
                    lines.append("$n -> decoy $it under the HUD, not tapped\n")
                    if (atZoom) d.fitWhole()
                    continue
                }
                val got = tapAnchor(d, model, it)
                if (got != listOf(it)) wrong += "decoy $it before $n -> $got"
                "after $it=${got.joinToString(",").ifEmpty { "-" }}: "
            }.orEmpty()
            if (!atZoom) realign(n)
            else if (!reachable(d, model, n)) {
                // The decoy's camera moved the uncovered view: uncover the target again.
                if (d.uncover(model.unitAnchor(n)!!) == null) {
                    d.fitWhole()
                    covered += n
                    lines.append("$n -> under the HUD after the decoy, not tapped\n")
                    continue
                }
                zoomUsed = d.viewState().zoom
            }
            val got = tapAnchor(d, model, n)
            val ok = got == listOf(want)
            lines.append("$before$n -> ${got.joinToString(",").ifEmpty { "-" }} ${if (ok) "OK" else "WRONG"}${if (atZoom) " (at ${"%.2f".format(zoomUsed)}x after a pan)" else ""}\n")
            if (!ok) wrong += "$n -> $got"
            if (atZoom) d.fitWhole()
        }
        val tapped = nodes.size - covered.size
        lines.append("passed ${tapped - wrong.size}/$tapped, tapped after a zoom-in and pan (under the HUD at 1x) ${zoomed.size}: $zoomed, under the HUD ${covered.size}: $covered\n")
        lines.append("selection camera: view reset ($resetLabel) before $resets taps, tap point from the current transform for $fromCurrent taps after a camera move\n")
        TestOutput.write(log, lines.toString())
        Log.i(TAG, lines.toString())
        assertTrue("wrong selections: $wrong", wrong.isEmpty())
        if (uncover) assertTrue("anchors not tapped: $covered", covered.isEmpty())
        assertTrue("too few anchors outside the HUD: $tapped of ${nodes.size}", tapped * 2 >= nodes.size || nodes.size < 20)
    }

    private fun sameView(a: MapViewState, b: MapViewState): Boolean =
        abs(a.zoom - b.zoom) <= 0.01f * b.zoom && abs(a.offsetX - b.offsetX) <= 2f && abs(a.offsetY - b.offsetY) <= 2f

    private fun reachable(d: MapTestDriver, model: MapModel, node: String): Boolean {
        val a = model.unitAnchor(node)!!
        return d.reachesMapClosingArc(d.viewState().mapToView(a.x, a.y))
    }

    @Test
    fun tapOnEveryUnitAnchorAtFitScreenSelectsThatProvince() = withMap { d, model ->
        val v = d.viewState()
        assertEquals(MapTestDriver.FAR_ZOOM, v.zoom, 0.001f)
        val (w, h) = d.viewportSize()
        assertTrue("map area is landscape: ${w}x$h", w > h)
        d.assertWholeMapVisibleAtFitScreen(model.width, model.height)
        val provinces = model.json.provinces.map { it.id }
        assertEquals(75, provinces.size)
        tapAll(d, model, provinces, "tap-1x.txt", "zoom=${v.zoom} fit=${v.fitScale} offset=(${v.offsetX}, ${v.offsetY}) viewport=${w}x$h", uncover = true)
        val coasts = model.json.anchors.unit.keys.filter { '/' in it }.sorted()
        assertEquals(6, coasts.size)
        tapAll(d, model, coasts, "tap-coasts-1x.txt", "coast anchors at zoom=${v.zoom}, each after a tap on another province", uncover = true) { parent ->
            if (parent == "par") "mos" else "par"
        }
    }

    @Test
    fun tapSelectsTheRightProvinceAt4xAroundBelgium() = withMap { d, model ->
        d.zoomTo(4f)
        d.centerOn(model.unitAnchor("bel")!!)
        d.waitReady()
        val v = d.viewState()
        assertTrue("zoom ${v.zoom}", v.zoom in 3.8f..4.0f)
        val (w, h) = d.viewportSize()
        val positions = model.json.provinces.associate { p -> p.id to model.unitAnchor(p.id)!!.let { v.mapToView(it.x, it.y) } }
        // Every anchor whose centre lies in the viewport, edges included.
        val inView = positions.filterValues { p -> p.x >= 0f && p.x < w && p.y >= 0f && p.y < h }.keys.toList()
        val nearEdge = inView.filter { id ->
            val p = positions.getValue(id)
            p.x < EDGE || p.x > w - EDGE || p.y < EDGE || p.y > h - EDGE
        }
        assertTrue("bel" in inView && inView.size >= 3)
        TestOutput.screenshot("tap-4x-belgium")
        // VAL-MAP-024: the camera may pan at 4x; a target still in the moved view is tapped at the
        // current transform, any other after fitWhole and the same zoom and pan again.
        tapAll(
            d, model, inView, "tap-4x.txt",
            "zoom=${v.zoom} offset=(${v.offsetX}, ${v.offsetY}) fit=${v.fitScale} viewport=${w}x$h " +
                "inView=${inView.size} withinEdge${EDGE.toInt()}px=$nearEdge",
            base = v,
            strict = false,
            resetLabel = "fitWhole, 4x, Belgium centred",
            restore = {
                d.fitWhole()
                d.zoomTo(4f)
                d.centerOn(model.unitAnchor("bel")!!)
                d.waitReady()
            },
        )
        TestOutput.screenshot("tap-4x-belgium-last-selected")
    }

    private companion object {
        const val TAG = "MapTapTest"

        /** Width of the viewport border strip reported in the log (anchors there are tapped too). */
        const val EDGE = 24f
    }
}

