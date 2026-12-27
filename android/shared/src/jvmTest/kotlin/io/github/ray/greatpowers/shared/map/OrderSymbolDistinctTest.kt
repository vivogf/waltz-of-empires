package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.ray.greatpowers.shared.model.DislodgedDto
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.ui.ResultMark
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The signs that tell orders apart must be visible, at their planned places, in the real
 * pixels: a retreat's extra mark behind its arrowhead versus an ordinary move, and a convoy
 * anchor at its planned icon position versus a support of a move at its join. Crops are sized
 * from the planned arrowhead length on screen, not from any one sign's drawing details, and
 * each sign is compared against the other order rendered over the same board.
 */
@OptIn(ExperimentalTestApi::class)
class OrderSymbolDistinctTest {
    private val testDensity = 2f

    private fun mark(nation: String, vararg order: String) =
        ResultMark(order.toList(), nation, "success", own = false)

    private fun board(units: List<UnitDto>, phase: String) = StateDto(
        gameId = "order-symbols", variant = "classical", seed = 0, human = "",
        phase = PhaseDto(1904, "Fall", phase),
        units = units, dislodged = emptyList(), supplyCenters = emptyMap(), control = emptyMap(),
        scCounts = emptyMap(), adjustments = emptyMap(), pendingOrders = emptyMap(),
        winner = "", finished = false, draw = false,
    )

    private fun delta(a: Int, b: Int) =
        maxOf(abs((a and 255) - (b and 255)), abs(((a shr 8) and 255) - ((b shr 8) and 255)),
            abs(((a shr 16) and 255) - ((b shr 16) and 255)))

    /** Pixels changed between two captures inside a disc of [radius] around [centre]. */
    private fun changedIn(a: PixelMap, b: PixelMap, centre: Offset, radius: Int): Pair<Int, Int> {
        var changed = 0
        var area = 0
        val cx = centre.x.toInt()
        val cy = centre.y.toInt()
        for (dy in -radius..radius) for (dx in -radius..radius) {
            if (dx * dx + dy * dy > radius * radius) continue
            val x = cx + dx
            val y = cy + dy
            if (x !in 0..<a.width || y !in 0..<a.height) continue
            area++
            if (x in 0..<b.width && y in 0..<b.height &&
                delta(a[x, y].toArgb(), b[x, y].toArgb()) >= 20) changed++
        }
        return changed to area
    }

    private fun assertDistinct(what: String, a: PixelMap, b: PixelMap, centre: Offset, radius: Float) {
        val r = radius.toInt().coerceAtLeast(4)
        assertTrue(centre.x.toInt() in 0..<a.width && centre.y.toInt() in 0..<a.height,
            "$what: planned place $centre is off screen")
        val (changed, area) = changedIn(a, b, centre, r)
        assertTrue(changed >= max(12, (area * 0.04f).toInt()),
            "$what: only $changed of $area pixels differ, signs are not clearly distinct")
    }

    @Test fun retreatArrowheadDiffersFromOrdinaryMoveAtZoom2And4() {
        // Give the ordinary arrow the same pink so the test isolates the second head.
        val original = runBlocking { MapAssets.load("classical") }.json
        val pink = original.powers.getValue("Austria").copy(color = "#C6279F")
        val model = MapModel(original.copy(powers = original.powers + ("Austria" to pink)))
        val units = listOf(UnitDto("mos", "Italy", "Army"), UnitDto("ukr", "Austria", "Army"))
        val marks = listOf(mark("Austria", "mos", "Move", "ukr"))
        // A synthetic control keeps the displaced origin identical. Only startBeside selects the retreat symbol.
        val displaced = listOf(DislodgedDto("mos", "Austria", "Army", "war"))
        val retreatLayer = ResultsLayer(units, displaced, emptyMap(), marks, emptyList(), startBeside = setOf("mos"))
        val ordinaryLayer = retreatLayer.copy(startBeside = emptySet())
        val retreatBoard = board(units, "Retreat")
        val ordinaryBoard = board(units, "Movement")
        val focus = Offset(
            listOf("mos", "ukr").map { assertNotNull(model.unitAnchor(it)).x }.average().toFloat(),
            listOf("mos", "ukr").map { assertNotNull(model.unitAnchor(it)).y }.average().toFloat(),
        )
        runSkikoComposeUiTest(Size(1280f, 600f), Density(testDensity)) {
            val viewport = MapViewport(model.width, model.height)
            var shownBoard by mutableStateOf(retreatBoard)
            var displayed by mutableStateOf(retreatLayer.copy(marks = emptyList()))
            setContent { MapView(model, shownBoard, Modifier.fillMaxSize(), viewport = viewport, results = displayed) }
            waitUntil(timeoutMillis = 30_000) { viewport.viewWidth > 0f }

            fun capture(b: StateDto, layer: ResultsLayer): PixelMap {
                val view = viewport.current()
                runOnIdle { shownBoard = b; displayed = layer }
                waitUntil(timeoutMillis = 30_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
                mainClock.advanceTimeBy(600)
                waitForIdle()
                assertTrue(view == viewport.current(), "viewport moved during capture")
                return onRoot().captureToImage().toPixelMap()
            }

            for (zoom in listOf(2f, 4f)) {
                runOnIdle {
                    val scale = viewport.fitScale * zoom
                    viewport.moveTo(zoom, 640f - focus.x * scale, 300f - focus.y * scale, margin = 0f)
                    viewport.settle()
                }
                val view = viewport.current()
                fun screen(at: Offset) = at * view.zoom + Offset(view.offsetX, view.offsetY)
                fun planned(layer: ResultsLayer) = plannedResults(
                    model, layer, view.fitScale, view.zoom,
                    PieceSizes.TOKEN_DP * testDensity, RESULT_LINE_WIDTH.value * testDensity, "",
                )
                val retreat = capture(retreatBoard, retreatLayer)
                val ordinary = capture(ordinaryBoard, ordinaryLayer)

                val retreatShape = planned(retreatLayer).single { it.index == 0 }
                val ordinaryShape = planned(ordinaryLayer).single { it.index == 0 }
                val retreatHead = assertNotNull(retreatShape.head, "retreat must have an arrowhead at zoom $zoom")
                val ordinaryHead = assertNotNull(ordinaryShape.head, "ordinary move must have an arrowhead at zoom $zoom")
                // Same planned head: only the sign behind it may differ, so a pixel
                // difference in its neighbourhood is the retreat mark, not a moved line.
                assertTrue((retreatHead.tip - ordinaryHead.tip).getDistance() < 1f,
                    "retreat and ordinary heads must share their planned tip at zoom $zoom")
                val headScreen = retreatHead.length * view.zoom
                val behindHead = screen(retreatHead.tip - retreatHead.direction * (retreatHead.length * 1.55f))
                assertDistinct("zoom $zoom retreat vs ordinary move, behind the head",
                    retreat, ordinary, behindHead, headScreen * 1.12f)

                // Control: the same shaft, away from the head, renders identically.
                val shaft = screen(pointAt(retreatShape.points, 0.35f))
                val (shaftChanged, shaftArea) = changedIn(retreat, ordinary, shaft, (headScreen * 0.35f).toInt().coerceAtLeast(4))
                assertTrue(shaftChanged <= max(5, (shaftArea * 0.02f).toInt()),
                    "zoom $zoom: shaft differs by $shaftChanged pixels, fixture lines are not the same line")
            }
        }
    }

    @Test fun convoyAnchorDiffersFromMovementSupportAtZoom2And4() {
        val model = runBlocking { MapAssets.load("classical") }
        val units = listOf(UnitDto("bel", "France", "Army"), UnitDto("eng", "England", "Fleet"))
        val board = board(units, "Movement")
        val convoyLayer = ResultsLayer(units, emptyList(), emptyMap(), listOf(
            mark("France", "lon", "MoveViaConvoy", "bel"),
            mark("England", "eng", "Convoy", "lon", "bel"),
        ), emptyList())
        val supportLayer = ResultsLayer(units, emptyList(), emptyMap(), listOf(
            mark("France", "lon", "Move", "bel"),
            mark("England", "eng", "Support", "lon", "bel"),
        ), emptyList())
        val anchors = listOf("lon", "eng", "bel").map { assertNotNull(model.unitAnchor(it)) }
        val focus = Offset(anchors.map { it.x }.average().toFloat(), anchors.map { it.y }.average().toFloat())
        runSkikoComposeUiTest(Size(1280f, 600f), Density(testDensity)) {
            val viewport = MapViewport(model.width, model.height)
            var displayed by mutableStateOf(convoyLayer.copy(marks = emptyList()))
            setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = viewport, results = displayed) }
            waitUntil(timeoutMillis = 30_000) { viewport.viewWidth > 0f }

            fun capture(layer: ResultsLayer): PixelMap {
                val view = viewport.current()
                runOnIdle { displayed = layer }
                waitUntil(timeoutMillis = 30_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
                mainClock.advanceTimeBy(600)
                waitForIdle()
                assertTrue(view == viewport.current(), "viewport moved during capture")
                return onRoot().captureToImage().toPixelMap()
            }

            for (zoom in listOf(2f, 4f)) {
                runOnIdle {
                    val scale = viewport.fitScale * zoom
                    viewport.moveTo(zoom, 640f - focus.x * scale, 300f - focus.y * scale, margin = 0f)
                    viewport.settle()
                }
                val view = viewport.current()
                fun screen(at: Offset) = at * view.zoom + Offset(view.offsetX, view.offsetY)
                fun planned(layer: ResultsLayer) = plannedResults(
                    model, layer, view.fitScale, view.zoom,
                    PieceSizes.TOKEN_DP * testDensity, RESULT_LINE_WIDTH.value * testDensity, "",
                )
                val background = capture(convoyLayer.copy(marks = emptyList()))
                val convoy = capture(convoyLayer)
                val support = capture(supportLayer)

                val convoyShapes = planned(convoyLayer)
                val supportShapes = planned(supportLayer)
                val convoyShape = convoyShapes.single { it.index == 1 }
                val supportShape = supportShapes.single { it.index == 1 }
                // The real places the signs are painted, from the planned shapes: the
                // convoy anchor on its link and the support's join on the carried move.
                val iconAt = screen(assertNotNull(convoyShape.convoyIcon,
                    "convoy must plan its icon place at zoom $zoom"))
                val joinAt = screen(assertNotNull(supportShape.join,
                    "support of a move must plan its join at zoom $zoom"))
                val carriedHead = assertNotNull(convoyShapes.single { it.index == 0 }.head)
                val headScreen = carriedHead.length * view.zoom
                val iconRadius = headScreen * 0.85f
                val joinRadius = headScreen * 0.5f

                // Each sign is really painted at its planned place (versus no orders),
                // and the two signs read differently there (versus each other).
                assertDistinct("zoom $zoom convoy icon vs empty board", convoy, background, iconAt, iconRadius)
                assertDistinct("zoom $zoom convoy icon vs movement support", convoy, support, iconAt, iconRadius)
                assertDistinct("zoom $zoom movement-support join vs empty board", support, background, joinAt, joinRadius)
                assertDistinct("zoom $zoom movement-support join vs convoy", support, convoy, joinAt, joinRadius)
            }
        }
    }
}
