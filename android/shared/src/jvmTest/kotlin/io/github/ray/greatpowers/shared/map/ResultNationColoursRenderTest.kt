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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The pixels of each result line use the power that gave that order, except retreats, which are all hot pink. */
@OptIn(ExperimentalTestApi::class)
class ResultNationColoursRenderTest {
    @Test fun move() = checkColour(ResultKind.Move,
        listOf(UnitDto("mun", "France", "Army")),
        listOf(mark("France", "bur", "Move", "mun")))

    @Test fun retreat() = checkColour(ResultKind.Retreat,
        listOf(UnitDto("ser", "Italy", "Army"), UnitDto("alb", "Austria", "Army")),
        listOf(mark("Austria", "ser", "Move", "alb")), retreat = setOf("ser"))

    @Test fun supportMoveAndItsJoin() = checkColour(ResultKind.SupportMove,
        listOf(UnitDto("mun", "France", "Army"), UnitDto("ruh", "Germany", "Army")),
        listOf(mark("France", "bur", "Move", "mun"), mark("Germany", "ruh", "Support", "bur", "mun")),
        checkJoin = true)

    @Test fun supportHold() = checkColour(ResultKind.SupportHold,
        listOf(UnitDto("war", "Russia", "Army"), UnitDto("ukr", "Turkey", "Army")),
        listOf(mark("Russia", "war", "Support", "ukr", "ukr")))

    @Test fun supportHoldLeavesHeldSupplyBadgeAlone() = checkColour(ResultKind.SupportHold,
        listOf(UnitDto("mun", "Italy", "Army"), UnitDto("ruh", "Austria", "Army")),
        listOf(mark("Austria", "ruh", "Support", "mun", "mun")), checkHeldBadge = true)

    @Test fun convoy() = checkColour(ResultKind.Convoy,
        listOf(UnitDto("bel", "France", "Army"), UnitDto("eng", "England", "Fleet")),
        listOf(mark("France", "lon", "MoveViaConvoy", "bel"), mark("England", "eng", "Convoy", "lon", "bel")))

    private fun mark(nation: String, vararg order: String) = ResultMark(order.toList(), nation, "success", own = false)

    private fun checkColour(
        kind: ResultKind, units: List<UnitDto>, marks: List<ResultMark>,
        retreat: Set<String> = emptySet(), checkJoin: Boolean = false, checkHeldBadge: Boolean = false,
    ) {
        val model = runBlocking { MapAssets.load("classical") }
        val board = StateDto(
            gameId = "result-colour", variant = "classical", seed = 0, human = "",
            phase = PhaseDto(1904, "Fall", if (retreat.isEmpty()) "Movement" else "Retreat"),
            units = units, dislodged = emptyList(), supplyCenters = emptyMap(), control = emptyMap(),
            scCounts = emptyMap(), adjustments = emptyMap(), pendingOrders = emptyMap(),
            winner = "", finished = false, draw = false,
        )
        val layer = ResultsLayer(units, emptyList(), emptyMap(), marks, emptyList(), startBeside = retreat)
        val nation = marks.last().nation
        // Every retreat is hot pink whatever its power; all other orders keep their power's colour.
        val expected = if (kind == ResultKind.Retreat) ResultColors.Retreat.toArgb()
            else model.powerColors.getValue(nation).toArgb()
        val anchors = marks.flatMap { mark -> (listOf(mark.order.first()) + mark.order.drop(2)).map {
            assertNotNull(model.unitAnchor(it))
        } }
        val focus = Offset(anchors.map { it.x }.average().toFloat(), anchors.map { it.y }.average().toFloat())
        val density = 2f
        runSkikoComposeUiTest(Size(1280f, 600f), Density(density)) {
            val viewport = MapViewport(model.width, model.height)
            var displayed by mutableStateOf(layer.copy(marks = emptyList()))
            setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = viewport, results = displayed) }
            waitUntil(timeoutMillis = 30_000) { viewport.viewWidth > 0f }
            val zoom = 3f
            runOnIdle {
                val scale = viewport.fitScale * zoom
                viewport.moveTo(zoom, 640f - focus.x * scale, 300f - focus.y * scale, margin = 0f)
                viewport.settle()
            }
            val view = viewport.current()
            fun capture(orders: List<ResultMark>): PixelMap {
                runOnIdle { displayed = layer.copy(marks = orders) }
                waitUntil(timeoutMillis = 30_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
                mainClock.advanceTimeBy(600)
                waitForIdle()
                assertEquals(view, viewport.current())
                return onRoot().captureToImage().toPixelMap()
            }
            val background = capture(emptyList())
            val moveOnly = if (checkJoin) capture(marks.dropLast(1)) else null
            val full = capture(marks)
            val shapes = plannedResults(model, layer, view.fitScale, view.zoom,
                PieceSizes.TOKEN_DP * density, RESULT_LINE_WIDTH.value * density, board.human)
            val shape = shapes.single { it.index == marks.lastIndex }
            assertEquals(kind, shape.kind)
            fun screen(at: Offset) = at * view.zoom + Offset(view.offsetX, view.offsetY)
            val line = (4..13).flatMap { i -> pixels(screen(pointAt(shape.points, i / 20f)), 4) }.toSet()
            val failures = mutableListOf<String>()
            fun checkInk(part: String, points: Set<Pair<Int, Int>>, min: Int) {
                val found = points.count { (x, y) ->
                    x in 0..<full.width && y in 0..<full.height &&
                        delta(full[x, y].toArgb(), background[x, y].toArgb()) >= 20 &&
                        delta(full[x, y].toArgb(), expected) <= 8
                }
                println("$kind $part $nation: $found pixels")
                if (found < min) failures += "$part has only $found pixels in the expected colour"
            }
            checkInk("shaft", line, 12)
            if (kind == ResultKind.SupportHold) {
                val center = screen(assertNotNull(shape.held))
                val radius = PieceSizes.TOKEN_DP * density * PieceSizes.screenScale(view.zoom) * HOLD_RING_RADIUS
                for (side in listOf(-1f, 1f)) {
                    checkInk("hold ring", pixels(center + Offset(side * radius, 0f), 3).toSet(), 3)
                }
                if (checkHeldBadge) {
                    assertTrue(shape.heldBadgeRadius > 0f, "Munich hold must carry a supply badge")
                    val tokenPx = tokenContentPx(PieceSizes.TOKEN_DP * density, planZoom(view.zoom))
                    val badgeCenter = screen(scBadgeCentre(assertNotNull(shape.held), tokenPx))
                    val badgeRadius = shape.heldBadgeRadius * view.zoom
                    val cx = badgeCenter.x.toInt()
                    val cy = badgeCenter.y.toInt()
                    assertTrue(cx in 0..<full.width && cy in 0..<full.height, "supply badge centre off screen")
                    assertEquals(background[cx, cy].toArgb(), full[cx, cy].toArgb(),
                        "hold ring repainted the supply badge centre")
                    val interior = pixels(badgeCenter, (badgeRadius * 0.6f).toInt().coerceAtLeast(1))
                    val repainted = interior.count { (x, y) ->
                        x in 0..<full.width && y in 0..<full.height &&
                            full[x, y].toArgb() != background[x, y].toArgb()
                    }
                    assertTrue(repainted == 0, "hold ring repainted $repainted supply badge pixels")
                }
            }
            shape.head?.let { h ->
                val front = screen(h.tip - h.direction * (h.length * .35f))
                checkInk("head", pixels(front, 2).toSet(), 3)
            }
            if (kind == ResultKind.Retreat) {
                // Both rear wings of the extra chevron carry the same hot pink.
                val wings = shape.retreatWings()
                assertEquals(3, wings.size, "retreat chevron must plan apex and both rear wings")
                checkInk("rear wing", pixels(screen(wings.first()), 3).toSet(), 3)
                checkInk("rear wing", pixels(screen(wings.last()), 3).toSet(), 3)
            }
            if (moveOnly != null) {
                val join = screen(assertNotNull(shape.join))
                val x = join.x.toInt()
                val y = join.y.toInt()
                val moving = model.powerColors.getValue(marks.first().nation).toArgb()
                assertTrue(delta(moving, expected) >= 30, "fixture powers must use distinct colours")
                assertTrue(delta(moveOnly[x, y].toArgb(), moving) <= 8, "fixture join must fall on the other power's arrow")
                if (delta(full[x, y].toArgb(), expected) > 8) failures += "join centre is not in $nation's colour over the other move"
            }
            assertTrue(failures.isEmpty(), "$kind $failures")
        }
    }

    private fun pixels(at: Offset, radius: Int) = buildList {
        val x = at.x.toInt()
        val y = at.y.toInt()
        for (dy in -radius..radius) for (dx in -radius..radius)
            if (dx * dx + dy * dy <= radius * radius) add((x + dx) to (y + dy))
    }

    private fun delta(a: Int, b: Int) =
        maxOf(abs((a and 255) - (b and 255)), abs(((a shr 8) and 255) - ((b shr 8) and 255)),
            abs(((a shr 16) and 255) - ((b shr 16) and 255)))
}
