package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.orders.baseOf
import io.github.ray.greatpowers.shared.testing.Fixtures
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.ResultMark
import org.jetbrains.compose.resources.decodeToImageBitmap
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The paper casing of a failed move's open chevron on a dark political border (Task 13), on the
 * real classical board and real tiles. The Burgundy Spring 1901 bounce (Paris and Munich into
 * Burgundy, neither army moved) is captured at the normal phone framing and at 4× centred from
 * the province anchors, with results and the identical board without them. All PNGs go to
 * `build/task13-frames/` before any assertion, for an independent pixel diff.
 *
 * The test does not call any Task 13 production API: it plans the order poses with the existing
 * [plannedResults], builds the same [BorderPaths] the border layer uses, and samples the result
 * against the bare board. Real control captures show an open failed move away from a power border
 * and a successful move with no casing added anywhere.
 */
@OptIn(ExperimentalTestApi::class)
class FailedMoveOutlineRenderTest {
    private val model = ShippedMap.model
    private val out = File("build/task13-frames").apply { mkdirs() }
    private val density = TestScreen.SHORT.density.density
    private val viewW = TestScreen.SHORT.size.width
    private val viewH = TestScreen.SHORT.size.height

    private val tiles: suspend (TileKey) -> ImageBitmap = { key ->
        File("src/commonMain/composeResources/" + TilePlanner.tilePath(model.mapId, key)).readBytes().decodeToImageBitmap()
    }

    private fun ComposeUiTest.waitDrawn() {
        waitUntil(timeoutMillis = 30_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 1 }
        waitForIdle()
        Thread.sleep(300)
        waitUntil(timeoutMillis = 30_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 1 }
        waitForIdle()
    }

    private fun ComposeUiTest.shot(name: String): PixelMap {
        val image = onRoot().captureToImage()
        ImageIO.write(image.toAwtImage(), "png", File(out, "$name.png"))
        return image.toPixelMap()
    }

    private data class Captured(val name: String, val view: MapViewState, val with: PixelMap, val bare: PixelMap)

    private data class Ink(val bucket: Int, val radius: Float)

    private data class ScreenSizes(val headHalf: Float, val extra: Float)

    private class Analysis(
        val shapes: List<ResultShape>,
        val arms: List<Pair<Offset, Offset>>,
        val crosses: List<CrossMask>,
        val sizes: ScreenSizes,
        val expectedOverlap: Boolean,
        val addedPaper: Int,
        val casingHits: Int,
        val outside: Int,
    )

    private data class CrossMask(val at: Offset, val reach: Float, val radius: Float)

    private fun viewportAt(focus: Offset, zoom: Float? = null): MapViewport =
        MapViewport(model.width, model.height, focus, table = true).apply {
            resize(viewW, viewH)
            if (zoom != null) {
                val s = fitScale * zoom
                moveTo(zoom, viewW / 2f - focus.x * s, viewH / 2f - focus.y * s)
            }
            settle()
        }

    private fun ComposeUiTest.captureBothScales(
        prefix: String,
        board: StateDto,
        layer: ResultsLayer,
        human: String,
        normalFocus: Offset,
        zoomCentre: Offset,
    ): List<Captured> {
        // Province labels reflow around result lines. Hold their bake in both frames so that
        // pixels from moved labels cannot be mistaken for the chevrons' paper casing.
        val namesHeld = CountDownLatch(1)
        val releaseNames = CountDownLatch(1)
        val previousGate = ProvinceNamesGate.before
        ProvinceNamesGate.before = {
            namesHeld.countDown()
            check(releaseNames.await(90, TimeUnit.SECONDS))
        }
        return try {
            val vp = MapViewport(model.width, model.height, normalFocus, table = true)
            var results by mutableStateOf<ResultsLayer?>(null)
            setContent {
                MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = tiles, results = results)
            }
            waitUntil(timeoutMillis = 30_000) { namesHeld.count == 0L }
            waitDrawn()
            runOnIdle { results = layer }
            waitDrawn()
            val normalView = vp.current()
            val normalWith = shot("$prefix-framed-results")
            runOnIdle { results = null }
            waitDrawn()
            val normalBare = shot("$prefix-framed-bare")
            runOnIdle {
                val zoom = 4f
                val s = vp.fitScale * zoom
                vp.moveTo(zoom, viewW / 2f - zoomCentre.x * s, viewH / 2f - zoomCentre.y * s)
                vp.settle()
            }
            waitDrawn()
            runOnIdle { results = layer }
            waitDrawn()
            val zoomView = vp.current()
            val zoomWith = shot("$prefix-zoom4-results")
            runOnIdle { results = null }
            waitDrawn()
            val zoomBare = shot("$prefix-zoom4-bare")
            listOf(
                Captured("framed", normalView, normalWith, normalBare),
                Captured("zoom4", zoomView, zoomWith, zoomBare),
            )
        } finally {
            ProvinceNamesGate.before = previousGate
            releaseNames.countDown()
        }
    }

    private fun contentToScreen(view: MapViewState, p: Offset): Offset =
        Offset(view.offsetX, view.offsetY) + p * view.zoom

    private fun screenToMap(view: MapViewState, p: Offset): Offset {
        val s = view.fitScale * view.zoom
        return Offset((p.x - view.offsetX) / s, (p.y - view.offsetY) / s)
    }

    private fun headArms(shape: ResultShape): List<Pair<Offset, Offset>> {
        val h = shape.head ?: return emptyList()
        val back = h.tip - h.direction * h.length
        val n = Offset(-h.direction.y, h.direction.x) * (h.length * 0.6f)
        return listOf((back + n) to h.tip, (back - n) to h.tip)
    }

    private fun screenArms(view: MapViewState, shape: ResultShape): List<Pair<Offset, Offset>> =
        headArms(shape).map { (a, b) -> contentToScreen(view, a) to contentToScreen(view, b) }

    private fun screenSizes(view: MapViewState): ScreenSizes {
        val ratio = view.zoom / planZoom(view.zoom)
        val w = RESULT_LINE_WIDTH.value * density * ratio
        val edge = 0.75f * density * ratio
        return ScreenSizes(w / 2f + edge, 1.5f * density * ratio)
    }

    private fun activeInks(view: MapViewState): List<Ink> =
        BorderTiles.shares(view.zoom).map { share ->
            Ink(BorderTiles.bucket(share.index), BorderTiles.strokeMapPx(BorderKind.Power, view.fitScale, share.index, density) / 2f)
        }.distinctBy { it.bucket to it.radius }

    private fun distanceToSegment(p: Offset, a: Offset, b: Offset): Float {
        val ab = b - a
        val l2 = ab.x * ab.x + ab.y * ab.y
        if (l2 <= 1e-12f) return (p - a).getDistance()
        val t = (((p.x - a.x) * ab.x + (p.y - a.y) * ab.y) / l2).coerceIn(0f, 1f)
        return (p - (a + ab * t)).getDistance()
    }

    private fun nearPower(point: Offset, paths: BorderPaths, inks: List<Ink>, headRadius: Float, extraRadius: Float): Boolean {
        for (ink in inks) {
            val reach = headRadius + ink.radius + extraRadius
            val reach2 = reach * reach
            for (chunk in paths.chunks(BorderKind.Power, ink.bucket)) {
                val b = chunk.bounds
                val dx = maxOf(0f, maxOf(b.left - point.x, point.x - b.right))
                val dy = maxOf(0f, maxOf(b.top - point.y, point.y - b.bottom))
                if (dx * dx + dy * dy > reach2) continue
                for (line in chunk.lines) {
                    val n = line.size / 2
                    if (n <= 0) continue
                    if (n == 1) {
                        val q = Offset(line[0].toFloat(), line[1].toFloat())
                        if ((point - q).getDistance() <= reach) return true
                        continue
                    }
                    for (i in 0 until n - 1) {
                        val a = Offset(line[2 * i].toFloat(), line[2 * i + 1].toFloat())
                        val c = Offset(line[2 * i + 2].toFloat(), line[2 * i + 3].toFloat())
                        if (distanceToSegment(point, a, c) <= reach) return true
                    }
                }
            }
        }
        return false
    }

    private fun armMeetsPower(
        shape: ResultShape,
        view: MapViewState,
        paths: BorderPaths,
        inks: List<Ink>,
        marginScreen: Float,
    ): Boolean {
        if (shape.head?.open != true) return false
        val sizes = screenSizes(view)
        val scale = view.fitScale * view.zoom
        val headRadius = sizes.headHalf / scale
        val extra = marginScreen / scale
        for ((ca, cb) in headArms(shape)) {
            val a = screenToMap(view, contentToScreen(view, ca))
            val b = screenToMap(view, contentToScreen(view, cb))
            val len = (contentToScreen(view, cb) - contentToScreen(view, ca)).getDistance()
            val steps = max(2, ceil(len / 0.2f).toInt())
            for (i in 0..steps) {
                val t = i.toFloat() / steps
                val p = a + (b - a) * t
                if (nearPower(p, paths, inks, headRadius, extra)) return true
            }
        }
        return false
    }

    private fun close(a: Color, b: Color, tol: Float): Boolean =
        abs(a.red - b.red) <= tol && abs(a.green - b.green) <= tol && abs(a.blue - b.blue) <= tol

    private fun colorDiff(a: Color, b: Color): Float =
        abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue)

    private fun addedPaper(with: PixelMap, bare: PixelMap): List<Offset> {
        val out = ArrayList<Offset>()
        val w = minOf(with.width, bare.width)
        val h = minOf(with.height, bare.height)
        for (y in 0 until h) for (x in 0 until w) {
            val a = with[x, y]
            val b = bare[x, y]
            if (close(a, MapPaper, 0.06f) && !close(b, MapPaper, 0.07f) && colorDiff(a, b) > 0.12f) {
                out += Offset(x + 0.5f, y + 0.5f)
            }
        }
        return out
    }

    private fun crossMask(view: MapViewState, shape: ResultShape): CrossMask? {
        val cross = shape.cross ?: return null
        val ratio = view.zoom / planZoom(view.zoom)
        val wScreen = RESULT_LINE_WIDTH.value * density * ratio
        // The two diagonals of the cross: arm reach plus half the ink rim's round width.
        return CrossMask(contentToScreen(view, cross), 1.8f * wScreen * shape.crossSize, 1.45f * wScreen * shape.crossSize + 2f)
    }

    private fun onCross(p: Offset, m: CrossMask): Boolean {
        val at = m.at
        if (distanceToSegment(p, at + Offset(-m.reach, -m.reach), at + Offset(m.reach, m.reach)) <= m.radius) return true
        return distanceToSegment(p, at + Offset(-m.reach, m.reach), at + Offset(m.reach, -m.reach)) <= m.radius
    }

    private fun analyse(probe: Captured, layer: ResultsLayer, human: String, paths: BorderPaths): Analysis {
        val view = probe.view
        val shapes = plannedResults(
            model, layer, view.fitScale, view.zoom,
            PieceSizes.TOKEN_DP * density, RESULT_LINE_WIDTH.value * density, human,
        )
        val open = shapes.filter { it.head?.open == true }
        val arms = open.flatMap { screenArms(view, it) }
        val sizes = screenSizes(view)
        val crosses = shapes.mapNotNull { crossMask(view, it) }
        val inks = activeInks(view)
        val expected = open.any { armMeetsPower(it, view, paths, inks, 0f) }
        val added = addedPaper(probe.with, probe.bare)
        var hits = 0
        var outside = 0
        for (p in added) {
            if (crosses.any { onCross(p, it) }) continue
            val d = arms.minOfOrNull { distanceToSegment(p, it.first, it.second) } ?: Float.MAX_VALUE
            val inCasingBand = arms.isNotEmpty() && d >= sizes.headHalf - 2.5f && d <= sizes.headHalf + sizes.extra + 2.5f
            if (inCasingBand) hits++ else outside++
        }
        return Analysis(shapes, arms, crosses, sizes, expected, added.size, hits, outside)
    }

    private fun redCount(px: PixelMap, at: Offset, radius: Int, colour: Color, tol: Float): Int {
        var n = 0
        val cx = at.x.toInt()
        val cy = at.y.toInt()
        for (dy in -radius..radius) for (dx in -radius..radius) {
            val x = cx + dx
            val y = cy + dy
            if (x !in 0 until px.width || y !in 0 until px.height) continue
            if (close(px[x, y], colour, tol)) n++
        }
        return n
    }

    private fun onScreen(at: Offset, margin: Float = 0f): Boolean =
        at.x >= margin && at.y >= margin && at.x <= viewW - margin && at.y <= viewH - margin

    private fun logProbe(prefix: String, probe: Captured, a: Analysis) {
        val v = probe.view
        println(
            "TASK13 $prefix ${probe.name}: zoom=${v.zoom} fitScale=${v.fitScale} offset=(${v.offsetX},${v.offsetY}) " +
                "headHalf=${a.sizes.headHalf} casingExtra=${a.sizes.extra} expectedOverlap=${a.expectedOverlap} " +
                "addedPaper=${a.addedPaper} casingHits=${a.casingHits} outside=${a.outside}",
        )
        for (s in a.shapes) {
            val h = s.head ?: continue
            val tip = contentToScreen(v, h.tip)
            val back = contentToScreen(v, h.tip - h.direction * h.length)
            val c = s.cross?.let { contentToScreen(v, it) }
            println("  order=${s.index} open=${h.open} tip=$tip back=$back lengthScreen=${(tip - back).getDistance()} cross=$c")
        }
    }

    private fun startState(): StateDto =
        CoreJson.decodeFromString<StateDto>(Fixtures.read("state_classical_england_s1901m.json"))

    private fun setupBoard(state: StateDto, layer: ResultsLayer): StateDto =
        state.copy(units = layer.units, dislodged = layer.retreating, supplyCenters = layer.centres)

    /**
     * Spring 1901 Burgundy bounce: Paris's own move and Munich's failed move, both with open heads
     * and crosses, over the real classical board and real tiles. The casing is asserted only where
     * the planned chevron arms actually meet a power border's ink, and the crosses must keep their red.
     */
    @Test
    fun failedMoveOutlineShowsOnBurgundyAndKeepsCrosses() = runAt(TestScreen.SHORT, "ru", 1.3f) {
        val state = startState().copy(human = "France")
        val marks = listOf(
            ResultMark(listOf("par", "Move", "bur"), "France", "bounce", true),
            ResultMark(listOf("mun", "Move", "bur"), "Germany", "bounce", false),
        )
        val layer = ResultsLayer(state.units, emptyList(), state.supplyCenters, marks, emptyList())
        val board = setupBoard(state, layer)
        val par = model.unitAnchor("par")!!
        val mun = model.unitAnchor("mun")!!
        val bur = model.unitAnchor("bur")!!
        val centre = (par + mun + bur) / 3f
        val normalFocus = model.defaultFocus(state.human)

        val probes = captureBothScales("burgundy", board, layer, state.human, normalFocus, centre)
        val fit = probes.first().view.fitScale
        val paths = BorderPaths.build(model.geometry, board.control, fit)
        val analyses = probes.map { analyse(it, layer, state.human, paths) }
        probes.zip(analyses).forEach { (p, a) -> logProbe("burgundy", p, a) }

        var totalHits = 0
        for ((probe, a) in probes.zip(analyses)) {
            totalHits += a.casingHits
            val open = a.shapes.filter { it.head?.open == true }
            assertTrue(open.size == 2, "${probe.name}: the Burgundy bounce should draw two open heads: ${a.shapes.size} shapes")
            assertTrue(a.outside == 0, "${probe.name}: MapPaper appeared outside the chevron casing band and crosses: ${a.outside} px")
            if (a.expectedOverlap) {
                assertTrue(a.casingHits >= 1, "${probe.name}: the arms meet a power border but no light casing was drawn on the chevron")
            } else {
                assertTrue(a.casingHits == 0, "${probe.name}: casing drawn although no arm meets a power border")
            }
            if (probe.name == "framed") {
                for (s in a.shapes) assertTrue(onScreen(contentToScreen(probe.view, s.head!!.tip), 4f), "framed: a head is off screen")
            }
            // Crosses stay red and each failed head keeps its power colour.
            for (s in a.shapes) {
                val cross = s.cross ?: error("${probe.name}: a failed move has no cross")
                val at = contentToScreen(probe.view, cross)
                assertTrue(onScreen(at, 4f), "${probe.name}: cross off screen at $at")
                val red = redCount(probe.with, at, 2, ResultColors.Cross, 0.14f)
                assertTrue(red >= 1, "${probe.name}: the cross at $at is not red ($red px): ${probe.with[at.x.toInt(), at.y.toInt()]}")
            }
            for (s in open) {
                val mark = layer.marks[s.index]
                val colour = model.powerColors.getValue(mark.nation)
                val tint = colour.copy(alpha = 0.6f)
                val under = model.markUnderlay(colour).let { it.copy(alpha = it.alpha * tint.alpha) }
                var headColourSamples = 0
                for ((ca, cb) in headArms(s)) {
                    for (t in listOf(0.35f, 0.5f, 0.65f, 0.8f)) {
                        val p = contentToScreen(probe.view, ca + (cb - ca) * t)
                        if (!onScreen(p, 4f)) continue
                        val actual = probe.with[p.x.toInt(), p.y.toInt()]
                        val background = probe.bare[p.x.toInt(), p.y.toInt()]
                        val expected = tint.compositeOver(under.compositeOver(background))
                        if (colorDiff(actual, background) > 0.08f && close(actual, expected, 0.10f)) headColourSamples++
                    }
                }
                assertTrue(headColourSamples >= 2, "${probe.name}: ${mark.nation} colour missing from its open head ($headColourSamples samples)")
            }
        }
        val expectedAny = analyses.any { it.expectedOverlap }
        assertTrue(expectedAny, "the Burgundy chevron arms do not meet any power border at either captured scale")
        assertTrue(totalHits >= 3, "no light MapPaper casing was drawn around the overlapping chevron arms: $totalHits px")
    }

    private class AwayCase(
        val mark: ResultMark,
        val layer: ResultsLayer,
        val board: StateDto,
        val centre: Offset,
    )

    private fun findAwayFailedMove(state: StateDto, human: String): AwayCase? {
        val occupied = state.units.mapTo(HashSet()) { baseOf(it.province) }
        val focus = model.defaultFocus(human)
        val normalView = viewportAt(focus).current()
        val fit = normalView.fitScale
        val paths = BorderPaths.build(model.geometry, state.control, fit)
        val candidates = ArrayList<AwayCase>()
        for (u in state.units.sortedBy { it.province }) {
            val src = baseOf(u.province)
            val owner = state.control[src] ?: continue
            if (model.unitAnchor(src) == null) continue
            for (dst in model.geometry.provinceRings.keys.sorted()) {
                if (dst == src || dst in occupied || dst.contains('/')) continue
                if (state.control[dst] != owner) continue
                if (model.unitAnchor(dst) == null) continue
                if (model.geometry.borderKind(src, dst, state.control) != BorderKind.Province) continue
                val mark = ResultMark(listOf(src, "Move", dst), u.nation, "bounce", u.nation == human)
                val layer = ResultsLayer(state.units, emptyList(), state.supplyCenters, listOf(mark), emptyList())
                val board = setupBoard(state, layer)
                val mid = (model.unitAnchor(src)!! + model.unitAnchor(dst)!!) / 2f
                candidates += AwayCase(mark, layer, board, mid)
            }
        }
        candidates.sortBy { (it.centre - focus).getDistance() }
        for (c in candidates) {
            val views = listOf(normalView, viewportAt(c.centre, 4f).current())
            var ok = true
            for (v in views) {
                val shape = plannedResults(
                    model, c.layer, v.fitScale, v.zoom,
                    PieceSizes.TOKEN_DP * density, RESULT_LINE_WIDTH.value * density, human,
                ).singleOrNull { it.index == 0 }
                val h = shape?.head
                val cross = shape?.cross
                if (shape == null || h == null || !h.open || cross == null) {
                    ok = false; break
                }
                if (!onScreen(contentToScreen(v, h.tip), 24f) || !onScreen(contentToScreen(v, cross), 24f)) {
                    ok = false; break
                }
                val inks = activeInks(v)
                if (armMeetsPower(shape, v, paths, inks, 6f)) {
                    ok = false; break
                }
            }
            if (ok) return c
        }
        return null
    }

    /** A failed open move between same-owner neighbouring provinces, chosen by geometry to stay clear of power borders. */
    @Test
    fun failedMoveAwayFromPowerBorderHasNoCasing() = runAt(TestScreen.SHORT, "ru", 1.3f) {
        val state = startState().copy(human = "France")
        val case = findAwayFailedMove(state, state.human) ?: error("no failed move away from a power border was found on the real board")
        val normalFocus = model.defaultFocus(state.human)
        val probes = captureBothScales("control-failed-away", case.board, case.layer, state.human, normalFocus, case.centre)
        val fit = probes.first().view.fitScale
        val paths = BorderPaths.build(model.geometry, case.board.control, fit)
        val analyses = probes.map { analyse(it, case.layer, state.human, paths) }
        probes.zip(analyses).forEach { (p, a) -> logProbe("control-failed-away", p, a) }

        for ((probe, a) in probes.zip(analyses)) {
            val shape = a.shapes.singleOrNull { it.index == 0 } ?: error("${probe.name}: the control failed move has no shape")
            val h = shape.head ?: error("${probe.name}: the control failed move has no head")
            assertTrue(h.open, "${probe.name}: the control failed move head is not open")
            assertTrue(!a.expectedOverlap, "${probe.name}: the control head is not away from power borders")
            assertTrue(a.casingHits == 0 && a.outside == 0, "${probe.name}: MapPaper casing appeared on a move away from power borders: hits=${a.casingHits} outside=${a.outside}")
            val cross = shape.cross ?: error("${probe.name}: the control failed move has no cross")
            val at = contentToScreen(probe.view, cross)
            assertTrue(onScreen(at, 4f), "${probe.name}: control cross off screen at $at")
            val red = redCount(probe.with, at, 2, ResultColors.Cross, 0.14f)
            assertTrue(red >= 1, "${probe.name}: control cross is not red at $at")
        }
    }

    /** A controlled successful replay on the real board: the filled head uses the order's power colour and no casing is added. */
    @Test
    fun successfulMoveHasNoCasing() = runAt(TestScreen.SHORT, "ru", 1.3f) {
        val state = startState().copy(human = "France")
        val unitsAfter = state.units.filter { baseOf(it.province) != "par" } + UnitDto("bur", "France", "Army")
        val mark = ResultMark(listOf("par", "Move", "bur"), "France", "success", true)
        val layer = ResultsLayer(unitsAfter, emptyList(), state.supplyCenters, listOf(mark), emptyList())
        val board = setupBoard(state, layer)
        val centre = (model.unitAnchor("par")!! + model.unitAnchor("mun")!! + model.unitAnchor("bur")!!) / 3f
        val probes = captureBothScales("control-success", board, layer, state.human, model.defaultFocus(state.human), centre)
        val fit = probes.first().view.fitScale
        val paths = BorderPaths.build(model.geometry, board.control, fit)
        val analyses = probes.map { analyse(it, layer, state.human, paths) }
        probes.zip(analyses).forEach { (p, a) -> logProbe("control-success", p, a) }

        for ((probe, a) in probes.zip(analyses)) {
            val shape = a.shapes.singleOrNull { it.index == 0 } ?: error("${probe.name}: the control successful move has no shape")
            val h = shape.head ?: error("${probe.name}: the control successful move has no head")
            assertTrue(!h.open, "${probe.name}: a successful move head should be filled")
            assertTrue(a.addedPaper == 0, "${probe.name}: MapPaper was added around a successful move: ${a.addedPaper} px")
            assertTrue(a.casingHits == 0 && a.outside == 0, "${probe.name}: unexpected casing pixels on a successful move")
            val fill = contentToScreen(probe.view, h.tip - h.direction * (h.length * 0.35f))
            assertTrue(onScreen(fill, 4f), "${probe.name}: the filled head is off screen")
            val c = probe.with[fill.x.toInt(), fill.y.toInt()]
            val colour = model.powerColors.getValue(mark.nation)
            assertTrue(close(c, colour, 0.12f), "${probe.name}: expected ${mark.nation} colour at $fill, got $c")
        }
    }
}
