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
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.ui.ResultMark
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Same lon→nwy route as ordinary Move and as MoveViaConvoy: same head, solid ordinary
 * shaft, convoyed shaft broken by at least two real gaps, with enough national colour. */
@OptIn(ExperimentalTestApi::class)
class ConvoyedRouteRenderTest {
    private fun mark(vararg order: String) = ResultMark(order.toList(), "France", "success", own = false)
    private fun delta(a: Int, b: Int) = maxOf(abs((a and 255) - (b and 255)), abs(((a shr 8) and 255) - ((b shr 8) and 255)), abs(((a shr 16) and 255) - ((b shr 16) and 255)))
    @Test fun convoyedShaftDiffersFromOrdinaryMoveShaft() {
        val model = runBlocking { MapAssets.load("classical") }
        // Only the arrived army stands on the shown board: no escort fleet anywhere.
        val units = listOf(UnitDto("nwy", "France", "Army"))
        val board = StateDto(gameId = "convoyed-route", variant = "classical", seed = 0, human = "",
            phase = PhaseDto(1904, "Fall", "Movement"), units = units, dislodged = emptyList(),
            supplyCenters = emptyMap(), control = emptyMap(), scCounts = emptyMap(),
            adjustments = emptyMap(), pendingOrders = emptyMap(), winner = "", finished = false, draw = false)
        val ordinaryLayer = ResultsLayer(units, emptyList(), emptyMap(), listOf(mark("lon", "Move", "nwy")), emptyList())
        val convoyedLayer = ResultsLayer(units, emptyList(), emptyMap(), listOf(mark("lon", "MoveViaConvoy", "nwy")), emptyList())
        val anchors = listOf("lon", "nwy").map { assertNotNull(model.unitAnchor(it)) }
        val focus = Offset(anchors.map { it.x }.average().toFloat(), anchors.map { it.y }.average().toFloat())
        runSkikoComposeUiTest(Size(1280f, 600f), Density(2f)) {
            val viewport = MapViewport(model.width, model.height)
            var displayed by mutableStateOf(ordinaryLayer.copy(marks = emptyList()))
            setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = viewport, results = displayed) }
            waitUntil(timeoutMillis = 30_000) { viewport.viewWidth > 0f }
            runOnIdle {
                val zoom = 3f
                val scale = viewport.fitScale * zoom
                viewport.moveTo(zoom, 640f - focus.x * scale, 300f - focus.y * scale, margin = 0f)
                viewport.settle()
            }
            val view = viewport.current()
            assertTrue(view.zoom == 3f)
            fun capture(layer: ResultsLayer): PixelMap {
                runOnIdle { displayed = layer }
                waitUntil(timeoutMillis = 30_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
                mainClock.advanceTimeBy(600); waitForIdle()
                assertTrue(view == viewport.current(), "viewport moved during capture")
                return onRoot().captureToImage().toPixelMap()
            }
            val background = capture(ordinaryLayer.copy(marks = emptyList()))
            val ordinary = capture(ordinaryLayer)
            val convoyed = capture(convoyedLayer)
            val sailed = capture(ordinaryLayer.copy(marks = ordinaryLayer.marks.map { it.copy(sailed = true) }))
            fun screen(at: Offset) = at * view.zoom + Offset(view.offsetX, view.offsetY)
            fun planned(layer: ResultsLayer) = plannedResults(model, layer, view.fitScale, view.zoom, PieceSizes.TOKEN_DP * 2f, RESULT_LINE_WIDTH.value * 2f, "")
            val ordinaryShape = planned(ordinaryLayer).single()
            val convoyedShape = planned(convoyedLayer).single()
            val ordinaryHead = assertNotNull(ordinaryShape.head)
            val convoyedHead = assertNotNull(convoyedShape.head)
            assertTrue((convoyedHead.tip - ordinaryHead.tip).getDistance() < 1f, "head tips differ")
            assertTrue((convoyedHead.direction - ordinaryHead.direction).getDistance() < 0.01f, "head directions differ")
            assertTrue(abs(convoyedHead.length - ordinaryHead.length) < 1f, "head lengths differ")
            val screenLength = (convoyedShape.points.last() - convoyedShape.points.first()).getDistance() * view.zoom
            assertTrue(screenLength > convoyedHead.length * view.zoom * 10f, "route too short on screen: $screenLength px")
            // Real paint: the convoyed head carries the national colour.
            val expected = model.powerColors.getValue("France").toArgb()
            val front = screen(convoyedHead.tip - convoyedHead.direction * (convoyedHead.length * 0.35f))
            var headPixels = 0
            for (dy in -2..2) for (dx in -2..2) {
                val x = front.x.toInt() + dx; val y = front.y.toInt() + dy
                if (x in 0..<convoyed.width && y in 0..<convoyed.height && delta(convoyed[x, y].toArgb(), expected) <= 10) headPixels++
            }
            assertTrue(headPixels >= 3, "convoyed head has only $headPixels colour pixels")
            // Sample both shafts every half screen pixel, away from tokens/head. Painted =
            // differs from the bare board; in a real gap the board shows through.
            val dir = (convoyedShape.points.last() - convoyedShape.points.first()).let { it / it.getDistance() }
            val perp = Offset(-dir.y, dir.x)
            val stepPx = 0.5f; val stepFrac = stepPx / screenLength
            val ordinaryPainted = mutableListOf<Boolean>(); val convoyedPainted = mutableListOf<Boolean>()
            var colourSamples = 0
            var f = 0.18f
            while (f <= 0.80f) {
                val at = screen(pointAt(convoyedShape.points, f))
                var ordinaryHit = false; var convoyedHit = false; var colourHit = false
                for (t in listOf(-1f, 0f, 1f)) {
                    val c = at + perp * t; val x = c.x.roundToInt(); val y = c.y.roundToInt()
                    if (x !in 0..<convoyed.width || y !in 0..<convoyed.height) continue
                    if (delta(ordinary[x, y].toArgb(), background[x, y].toArgb()) >= 20) ordinaryHit = true
                    if (delta(convoyed[x, y].toArgb(), background[x, y].toArgb()) >= 20) convoyedHit = true
                    if (delta(convoyed[x, y].toArgb(), expected) <= 25) colourHit = true
                    assertTrue(delta(sailed[x, y].toArgb(), convoyed[x, y].toArgb()) <= 2, "filtered crossing at $x, $y")
                }
                ordinaryPainted += ordinaryHit; convoyedPainted += convoyedHit
                if (colourHit) colourSamples++
                f += stepFrac
            }
            fun gaps(flags: List<Boolean>): List<Int> {
                val runs = mutableListOf<Int>(); var run = 0
                for (i in flags.indices) if (!flags[i]) run++ else { if (run > 0 && i - run > 0) runs += run; run = 0 }
                return runs.filter { it * stepPx >= 3f }
            }
            assertTrue(gaps(ordinaryPainted).isEmpty(), "ordinary shaft is not unbroken: ${gaps(ordinaryPainted)}")
            assertTrue(gaps(convoyedPainted).size >= 2, "convoyed shaft has <2 gaps: ${gaps(convoyedPainted)}")
            assertTrue(colourSamples >= 20, "convoyed shaft has only $colourSamples colour samples")
        }
    }
}
