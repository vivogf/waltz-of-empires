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
import io.github.ray.greatpowers.shared.model.MoveDto
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.ui.ResultMark
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** The published Civil War movement frame at the player's camera, captured entirely in memory. */
@OptIn(ExperimentalTestApi::class)
class CivilWarResultContactRenderTest {
    @Test fun successfulMovesMeetVisiblePiecesWithoutPaintingOverThem() {
        val human = "Confederacy"
        val union = "Union"
        val moves = listOf(
            MoveDto("geo", "eco", human, "Fleet"), MoveDto("nca", "ric", human, "Army"),
            MoveDto("ten", "mis", human, "Army"), MoveDto("nyc", "cma", union, "Fleet"),
            MoveDto("nje", "wdc", union, "Army"), MoveDto("ohi", "mic", union, "Army"),
        )
        val centres = moves.associate { it.from to it.nation }
        val marks = moves.map { ResultMark(listOf(it.from, "Move", it.to), it.nation, "success", it.nation == human) }
        val layer = ResultsLayer(moves.map { UnitDto(it.to, it.nation, it.type) }, emptyList(), centres, marks, emptyList())
        val board = StateDto(
            gameId = "civil-result-contact", variant = "civilwar", seed = 0, human = human,
            phase = PhaseDto(1860, "Fall", "Movement"), units = layer.units, dislodged = emptyList(),
            supplyCenters = centres, control = centres, scCounts = mapOf(human to 3, union to 3),
            adjustments = emptyMap(), pendingOrders = emptyMap(), winner = "", finished = false, draw = false,
        )
        val model = runBlocking { MapAssets.load("civilwar") }
        val anchors = model.json.anchors
        val centresInFrame = moves.flatMap { listOf(it.from, it.to) }.toSet()
        // Hide the centre marks in two reference captures and hold all unit positions fixed.
        val modelWithoutMarks = MapModel(model.json.copy(anchors = anchors.copy(
            sc = anchors.sc - centresInFrame,
            unit = anchors.unit.mapValues { (id, at) ->
                if (id in centresInFrame) model.unitAnchor(id)?.let { listOf(it.x, it.y) } ?: at else at
            },
        )), model.mapId)
        val density = 1.5f
        runSkikoComposeUiTest(Size(1850f, 1143f), Density(density)) {
            val viewport = MapViewport(model.width, model.height)
            val noArrows = layer.copy(marks = emptyList())
            var current by mutableStateOf(layer to model)
            setContent { MapView(current.second, board, Modifier.fillMaxSize(), viewport = viewport, results = current.first) }
            waitUntil(timeoutMillis = 30_000) { viewport.viewWidth > 0f }
            runOnIdle {
                viewport.moveTo(0.98f / viewport.fitScale, 759f - 2940.3f * .98f, 740f - 1993.8f * .98f, margin = 0f)
                viewport.settle()
            }
            val view = viewport.current()
            fun capture(result: ResultsLayer, map: MapModel): PixelMap {
                runOnIdle { current = result to map }
                waitUntil(timeoutMillis = 30_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
                mainClock.advanceTimeBy(600)
                waitForIdle()
                assertEquals(view, viewport.current())
                return onRoot().captureToImage().toPixelMap()
            }
            val full = capture(layer, model)
            val noLines = capture(noArrows, model)
            val noCentres = capture(noArrows, modelWithoutMarks)
            val terrain = capture(noArrows.copy(units = emptyList()), modelWithoutMarks)

            val shapes = plannedResults(model, layer, view.fitScale, view.zoom,
                PieceSizes.TOKEN_DP * density, RESULT_LINE_WIDTH.value * density, human).associateBy { it.index }
            fun screen(at: Offset) = at * view.zoom + Offset(view.offsetX, view.offsetY)
            fun project(at: Offset) = view.mapToView(at.x, at.y)
            for ((i, move) in moves.withIndex()) {
                val label = "${move.from}->${move.to}"
                val destination = project(checkNotNull(model.unitAnchor(move.to)))
                val source = project(model.scAnchors().getValue(move.from))
                val shape = shapes.getValue(i)
                val dot = changed(noLines, noCentres, source, 21)
                val badge = changed(noLines, noCentres, destination, 29)
                val body = changed(noCentres, terrain, destination, 22) - badge
                assertTrue(dot.size >= 350 && body.size >= 450, "$label missing dot or token")

                val headInk = changed(full, noLines, screen(checkNotNull(shape.head).tip), 12)
                val tailInk = changed(full, noLines, screen(shape.points.first()), 12)
                assertTrue(touching(headInk, body), "$label head leaves a visible gap")
                assertTrue(touching(tailInk, dot), "$label start leaves a visible gap")
                val colour = model.powerColors.getValue(move.nation).toArgb()
                for (ink in listOf(headInk, tailInk)) {
                    assertTrue(ink.count { difference(full[it.x, it.y].toArgb(), colour) <= 8 } >= 5,
                        "$label arrow must use the moving power's colour")
                }
                for (piece in listOf(dot, body, badge)) for (p in piece) {
                    if (p.neighbours().all { it in piece }) {
                        assertTrue(difference(full[p.x, p.y].toArgb(), noLines[p.x, p.y].toArgb()) < 20,
                            "$label arrow painted inside a piece at $p")
                    }
                }
            }
        }
    }

    private data class Pixel(val x: Int, val y: Int) {
        fun neighbours() = listOf(Pixel(x - 1, y), Pixel(x + 1, y), Pixel(x, y - 1), Pixel(x, y + 1))
    }

    private fun difference(a: Int, b: Int): Int =
        maxOf(abs((a and 255) - (b and 255)), abs(((a shr 8) and 255) - ((b shr 8) and 255)),
            abs(((a shr 16) and 255) - ((b shr 16) and 255)))

    private fun changed(a: PixelMap, b: PixelMap, centre: Offset, radius: Int): Set<Pixel> = buildSet {
        val xx = centre.x.toInt()
        val yy = centre.y.toInt()
        for (y in yy - radius..yy + radius) for (x in xx - radius..xx + radius) {
            if ((Offset(x + .5f, y + .5f) - centre).getDistance() <= radius &&
                difference(a[x, y].toArgb(), b[x, y].toArgb()) >= 20) add(Pixel(x, y))
        }
    }

    // Pixel footprints at most one empty pixel apart, allowing Skia edge smoothing at contact.
    private fun touching(ink: Set<Pixel>, piece: Set<Pixel>): Boolean = ink.any { a ->
        piece.any { b ->
            val x = (abs(a.x - b.x) - 1).coerceAtLeast(0)
            val y = (abs(a.y - b.y) - 1).coerceAtLeast(0)
            x * x + y * y <= 1
        }
    }
}
