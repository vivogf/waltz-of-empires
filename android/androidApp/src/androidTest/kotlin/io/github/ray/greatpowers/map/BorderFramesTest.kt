package io.github.ray.greatpowers.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.GreatPowersApplication
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapAssets
import io.github.ray.greatpowers.shared.map.MapModel
import io.github.ray.greatpowers.shared.model.NewGameConfig
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.math.pow

/**
 * Frames of the border tiles (four baked levels crossfaded by the live zoom) for pixel
 * measurement on the host (the widths are measured there, from the screenshots; this test only
 * drives and records). A classical England game,
 * selection camera off. Each frame `<name>.png` goes with a line in `<test>.json`: the live
 * transform at that frame (screen = origin + scale × map point), worked out from the on-screen
 * centres of all province nodes, so it holds while the fingers are still down. `borders.json`
 * holds the shared segments (map pixels) of the measured borders.
 *
 * - [pinchFramesWithFingersDown]: 0.9× → 4× → 0.9× in one gesture, a frame at each of 24 steps
 *   each way.
 * - [framesHeldMidPinch]: one pinch from 0.9× held at the crossfade midpoints (1.26×, 2×, 3.16×),
 *   at 1.5×, 2.2×, 2.7×, 3.9× and just below and above each level and bucket boundary.
 * - [framesAroundTheLift]: pinches held at about 2.5× and 2×, a frame just before the fingers
 *   lift and one 500 ms after (no snap on finger-up).
 * - [framesAtRest]: settled views at the levels 1×, 1.6×, 2.5×, 4× and at 0.9×, 1.3×, 2×, 2.2×, 3.1×.
 * - [selectionOutlineWhilePinching]: London selected at the farthest zoom, then pinched to 3×
 *   with frames mid-pinch and after the fingers lift.
 */
@RunWith(AndroidJUnit4::class)
class BorderFramesTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as GreatPowersApplication

    private fun open(variant: String = "classical", human: String = "England", block: (MapTestDriver, MapModel) -> Unit) {
        launchMain(selectionCamera = false).use { scenario ->
            scenario.onActivity { app.startGame(NewGameConfig(variant, seed = 1, human = human, botLevel = "random")) }
            try {
                val d = MapTestDriver(rule)
                d.waitReady(fitWhole = true)
                val model = runBlocking { MapAssets.load(variant) }
                if (variant == "classical") writeBorders(model)
                block(d, model)
            } finally {
                scenario.backToHome()
            }
        }
    }

    private fun writeBorders(model: MapModel) {
        val out = JSONObject()
        for ((a, b) in BORDERS) {
            val segs = JSONArray()
            model.geometry.sharedBorder(a, b).forEach { s -> segs.put(JSONArray(s.toList())) }
            out.put("$a|$b", JSONObject().put("kind", model.geometry.borderKind(a, b, startControl())?.name).put("segments", segs))
        }
        TestOutput.write("borders.json", out.toString(1))
    }

    private fun startControl(): Map<String, String> =
        (app.game.state.value as? io.github.ray.greatpowers.shared.ui.GameUiState.Ready)?.game?.control.orEmpty()

    /**
     * The live transform from the screen centres of the province nodes (they sit on the unit
     * anchors and move with the map layer): least squares for screen = (x0 + s·x, y0 + s·y).
     */
    private fun live(model: MapModel): JSONObject {
        val pairs = model.json.provinces.mapNotNull { p ->
            val a = model.unitAnchor(p.id) ?: return@mapNotNull null
            val n = rule.onAllNodesWithTag("province:${p.id}", useUnmergedTree = true).fetchSemanticsNodes().firstOrNull() ?: return@mapNotNull null
            a to n.layoutInfo.coordinates.localToScreen(Offset(n.size.width / 2f, n.size.height / 2f))
        }
        val ax = pairs.map { it.first.x.toDouble() }.average()
        val ay = pairs.map { it.first.y.toDouble() }.average()
        val cx = pairs.map { it.second.x.toDouble() }.average()
        val cy = pairs.map { it.second.y.toDouble() }.average()
        var num = 0.0
        var den = 0.0
        for ((a, c) in pairs) {
            num += (a.x - ax) * (c.x - cx) + (a.y - ay) * (c.y - cy)
            den += (a.x - ax) * (a.x - ax) + (a.y - ay) * (a.y - ay)
        }
        val s = num / den
        val x0 = cx - s * ax
        val y0 = cy - s * ay
        val worst = pairs.maxOf { (a, c) -> maxOf(abs(x0 + s * a.x - c.x), abs(y0 + s * a.y - c.y)) }
        val fit = rule.onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[io.github.ray.greatpowers.shared.map.MapViewStateKey].fitScale
        return JSONObject().put("scale", s).put("x0", x0).put("y0", y0).put("zoom", s / fit).put("nodes", pairs.size).put("worstResidualPx", worst)
    }

    private fun frame(model: MapModel, log: JSONArray, name: String, fingersDown: Boolean) {
        rule.waitForIdle()
        val t = live(model)
        TestOutput.capture(name)
        log.put(t.put("frame", name).put("fingersDown", fingersDown))
    }

    /** Two fingers on a horizontal line through [c] (map node coordinates), [span] px apart. */
    private fun fingers(c: Offset, span: Float, first: Boolean = false) {
        rule.onNodeWithTag(MAP_TAG).performTouchInput {
            if (first) {
                down(0, c - Offset(span / 2f, 0f))
                down(1, c + Offset(span / 2f, 0f))
            } else {
                updatePointerTo(0, c - Offset(span / 2f, 0f))
                updatePointerTo(1, c + Offset(span / 2f, 0f))
                move()
            }
        }
    }

    /**
     * Moves the held fingers (now [span] apart around [c]) until the live zoom is within 0.5 % of
     * [zoom], in small steps (one large jump is not one gesture step); returns the span.
     */
    private fun holdAt(model: MapModel, c: Offset, span: Float, zoom: Float): Float {
        var s = span
        repeat(4) {
            rule.waitForIdle()
            val now = live(model).getDouble("zoom").toFloat()
            if (abs(now - zoom) < zoom * 0.005f) return s
            val target = s * zoom / now
            for (k in 1..4) fingers(c, s * (target / s).pow(k / 4f))
            s = target
        }
        return s
    }

    private fun lift() {
        rule.onNodeWithTag(MAP_TAG).performTouchInput {
            up(0)
            up(1)
        }
    }

    /** A pinch centre near map point [p] with room for a finger span growing by [ratio]: centre and start span. */
    private fun pinchLine(d: MapTestDriver, p: Offset, ratio: Float): Pair<Offset, Float> {
        val (_, h) = d.viewportSize()
        val free = d.freeRange()
        val v = d.viewState()
        val at = v.mapToView(p.x, p.y)
        val room = 0.9f * (free.endInclusive - free.start)
        val x = at.x.coerceIn(free.start + room / 2f, free.endInclusive - room / 2f)
        return Offset(x, at.y.coerceIn(h * 0.25f, h * 0.75f)) to room / ratio
    }

    @Test
    fun pinchFramesWithFingersDown() = open { d, model ->
        val log = JSONArray()
        val ratio = 4.6f
        val (c, d0) = pinchLine(d, FOCUS, ratio)
        frame(model, log, "frame-rest-start", false)
        fingers(c, d0, first = true)
        var lifted = false
        try {
            for (i in 1..STEPS) {
                fingers(c, d0 * ratio.pow(i / STEPS.toFloat()))
                frame(model, log, "frame-up-%02d".format(i), true)
            }
            for (i in STEPS - 1 downTo 0) {
                fingers(c, d0 * ratio.pow(i / STEPS.toFloat()))
                frame(model, log, "frame-down-%02d".format(i), true)
            }
            lift()
            lifted = true
        } finally {
            if (!lifted) lift()
            TestOutput.write("pinch-frames.json", log.toString(1))
        }
        val zooms = (0 until log.length()).map { log.getJSONObject(it).getDouble("zoom") }
        assertTrue("the pinch did not reach 4x: max ${zooms.max()}", zooms.max() > 3.9)
        assertTrue("the pinch did not return to the farthest zoom: ${zooms[2 * STEPS]}", zooms[2 * STEPS] < 0.95)
        assertTrue("transform fit off: ${(0 until log.length()).maxOf { log.getJSONObject(it).getDouble("worstResidualPx") }} px", (0 until log.length()).all { log.getJSONObject(it).getDouble("worstResidualPx") < 3.0 })
    }

    /**
     * VAL-BORD-002, VAL-BORD-005: one pinch from the farthest zoom, the fingers held down, with a
     * frame at each zoom of [HELD] (the span set from the zoom read before each step).
     */
    @Test
    fun framesHeldMidPinch() = open { d, model ->
        val log = JSONArray()
        val top = HELD.last() / MapTestDriver.FAR_ZOOM
        val (c, d0) = pinchLine(d, FOCUS, top * 1.05f)
        fingers(c, d0, first = true)
        try {
            var span = d0
            for (z in HELD) {
                span = holdAt(model, c, span, z)
                frame(model, log, "held-%.3fx".format(z), true)
            }
        } finally {
            lift()
            TestOutput.write("held-frames.json", log.toString(1))
        }
        val zooms = (0 until log.length()).map { log.getJSONObject(it).getDouble("zoom") }
        assertTrue("held zooms off: $zooms", zooms.zip(HELD).all { (got, want) -> abs(got - want) < want * 0.03 })
    }

    /** VAL-BORD-004: a pinch held at about [LIFTS] each, a frame just before the fingers lift and one 500 ms after. */
    @Test
    fun framesAroundTheLift() = open { d, model ->
        val log = JSONArray()
        try {
            for (z in LIFTS) {
                d.fitWhole()
                d.waitReady()
                val ratio = z / d.viewState().zoom
                val (c, d0) = pinchLine(d, FOCUS, ratio * 1.05f)
                fingers(c, d0, first = true)
                var lifted = false
                try {
                    holdAt(model, c, d0, z)
                    frame(model, log, "lift-%.1fx-before".format(z), true)
                    lift()
                    lifted = true
                    Thread.sleep(500)
                    d.waitReady()
                    frame(model, log, "lift-%.1fx-after".format(z), false)
                } finally {
                    if (!lifted) lift()
                }
            }
        } finally {
            TestOutput.write("lift-frames.json", log.toString(1))
        }
    }

    /** VAL-BORD-001: frames at rest at the contract zooms, each settled and centred between the measured borders. */
    @Test
    fun framesAtRest() = open { d, model ->
        val log = JSONArray()
        try {
            for (z in REST) {
                if (z <= MapTestDriver.FAR_ZOOM) d.fitWhole() else d.zoomTo(z)
                d.centerOn(FOCUS)
                d.waitReady()
                frame(model, log, "rest-%.2fx".format(z), false)
            }
        } finally {
            TestOutput.write("rest-frames.json", log.toString(1))
        }
        val zooms = (0 until log.length()).map { log.getJSONObject(it).getDouble("zoom") }
        assertTrue("rest zooms off: $zooms", zooms.zip(REST).all { (got, want) -> abs(got - want) < want * 0.02 })
    }

    @Test
    fun selectionOutlineWhilePinching() = open { d, model ->
        val log = JSONArray()
        d.tapNode("province:lon")
        rule.waitForIdle()
        frame(model, log, "select-rest-start", false)
        val ratio = 3.4f
        val (c, d0) = pinchLine(d, model.unitAnchor("lon")!!, ratio)
        fingers(c, d0, first = true)
        var lifted = false
        try {
            for (i in 1..12) {
                fingers(c, d0 * ratio.pow(i / 12f))
                if (i % 3 == 0) frame(model, log, "select-up-%02d".format(i), true)
            }
            lift()
            lifted = true
            Thread.sleep(500)
            d.waitReady()
            frame(model, log, "select-lift-after", false)
        } finally {
            if (!lifted) lift()
            TestOutput.write("selection-frames.json", log.toString(1))
        }
        val zooms = (0 until log.length()).map { log.getJSONObject(it).getDouble("zoom") }
        assertTrue("the pinch did not reach 2.9x: ${zooms.max()}", zooms.max() > 2.9)
    }

    /**
     * VAL-CROSS-006: civilwar and wwii at the level zooms 1× and 4×. Per map the longest border run
     * of each kind is measured (`borders-<map>.json`); at 4× the view is centred on each run.
     * VAL-CROSS-002: classical at 3×, centred between the measured borders.
     */
    @Test
    fun otherMapsAtLevels() {
        for ((variant, human) in listOf("civilwar" to "Union", "wwii" to "Germany")) open(variant, human) { d, model ->
            val log = JSONArray()
            val runs = model.geometry.borderRuns(startControl())
            val out = JSONObject()
            val centres = mutableListOf<Pair<String, Offset>>()
            for ((kind, lines) in runs) {
                val longest = lines.sortedByDescending { l -> (2 until l.size step 2).sumOf { i -> kotlin.math.hypot((l[i] - l[i - 2]).toDouble(), (l[i + 1] - l[i - 1]).toDouble()) } }
                longest.take(5).forEachIndexed { k, line ->
                    val segs = JSONArray()
                    for (i in 2 until line.size step 2) segs.put(JSONArray(listOf(line[i - 2], line[i - 1], line[i], line[i + 1])))
                    val name = "${kind.name.lowercase()}-$k"
                    out.put(name, JSONObject().put("kind", kind.name).put("segments", segs))
                    // Open-sea borders are faint on deep water: three sea runs, one run of the others.
                    if (k == 0 || (kind == io.github.ray.greatpowers.shared.map.BorderKind.Sea && k < 3)) {
                        val mid = (line.size / 4) * 2
                        centres += name to Offset(line[mid].toFloat(), line[mid + 1].toFloat())
                    }
                }
            }
            TestOutput.write("borders-$variant.json", out.toString(1))
            try {
                d.fitWhole()
                d.zoomTo(1f)
                d.waitReady()
                frame(model, log, "$variant-1.00x", false)
                for ((name, at) in centres) {
                    d.zoomTo(4f)
                    centreWithoutTap(d, at)
                    d.waitReady()
                    frame(model, log, "$variant-4.00x-$name", false)
                }
            } finally {
                TestOutput.write("$variant-frames.json", log.toString(1))
            }
        }
        open { d, model ->
            val log = JSONArray()
            try {
                d.zoomTo(3f)
                d.centerOn(FOCUS)
                d.waitReady()
                frame(model, log, "cross-classical-3.00x", false)
            } finally {
                TestOutput.write("cross-frames.json", log.toString(1))
            }
        }
    }

    /** [MapTestDriver.centerOn], but a drag shorter than the touch slop would land as a tap and select a province: stop short of it. */
    private fun centreWithoutTap(d: MapTestDriver, p: Offset) {
        val (w, h) = d.viewportSize()
        repeat(8) {
            val delta = Offset(w / 2f, h / 2f) - d.viewState().mapToView(p.x, p.y)
            if (delta.getDistance() < 60f) return
            d.drag(Offset(delta.x.coerceIn(-w * 0.4f, w * 0.4f), delta.y.coerceIn(-h * 0.4f, h * 0.4f)))
        }
    }

    private companion object {
        const val STEPS = 24

        val REST = listOf(0.9f, 1f, 1.3f, 1.6f, 2f, 2.2f, 2.5f, 3.1f, 4f)

        /** Crossfade midpoints sqrt(1·1.6), sqrt(1.6·2.5), sqrt(2.5·4), the contract's held zooms, and both sides of 1.6, 2.5 and the bucket edge 2.6. */
        val HELD = listOf(1.265f, 1.5f, 1.58f, 1.62f, 2f, 2.2f, 2.47f, 2.53f, 2.58f, 2.62f, 2.7f, 3.1f, 3.162f, 3.9f)

        val LIFTS = listOf(2.5f, 2f)

        /** Between the measured borders: they stay in view up to 4x. */
        val FOCUS = Offset(1800f, 1900f)

        /** Power (pru|war, mun|boh), province (kie|ber, sil|boh), sea (nth|hel, bal|bot) borders and London's for the outline. */
        val BORDERS = listOf("pru" to "war", "mun" to "boh", "kie" to "ber", "sil" to "boh", "nth" to "hel", "bal" to "bot", "lon" to "yor", "lon" to "wal")
    }
}
