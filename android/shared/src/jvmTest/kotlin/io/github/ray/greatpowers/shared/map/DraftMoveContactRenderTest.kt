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
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pixel contacts in a real MapView while the movement order is still pending. */
@OptIn(ExperimentalTestApi::class)
class DraftMoveContactRenderTest {
    @Test fun armyMovesTowardsAnEmptyCentre() =
        checkMove(UnitDto("bre", "France", "Army"), "par")

    @Test fun fleetMovesTowardsAnOccupiedCentre() =
        checkMove(UnitDto("nth", "England", "Fleet"), "edi", UnitDto("edi", "Germany", "Army"))

    @Test fun bothArcsMeetBothTokens() =
        checkMove(UnitDto("par", "France", "Army"), "bur", UnitDto("bur", "Germany", "Army"), reciprocal = true)

    @Test fun arrivesAtTheChosenCoast() =
        checkMove(UnitDto("por", "England", "Fleet"), "spa/sc", UnitDto("spa/sc", "France", "Fleet"))

    @Test fun shortGapAtFitZoom() =
        checkMove(UnitDto("lvp", "England", "Army"), "cly", UnitDto("cly", "Russia", "Army"), zoom = 1f)

    @Test fun dottedRouteHasTheSameContacts() =
        checkMove(UnitDto("lon", "England", "Army"), "bel", UnitDto("bel", "France", "Army"), type = "MoveViaConvoy")

    @Test fun approachingTheBadgeKeepsItVisible() =
        checkMove(UnitDto("pic", "France", "Army"), "bel", UnitDto("bel", "Germany", "Army"), towardBadge = true)

    @Test fun crowdedMasToNycStillPointsToNycAtEightTimesZoom() =
        checkMove(UnitDto("mas", "Confederacy", "Army"), "nyc", UnitDto("nyc", "Union", "Army"),
            zoom = 8f, mapId = "civilwar", narrowPreview = true)

    private fun checkMove(
        source: UnitDto, to: String, target: UnitDto? = null, zoom: Float = 4f,
        type: String = "Move", towardBadge: Boolean = false, reciprocal: Boolean = false,
        mapId: String = "classical", narrowPreview: Boolean = false,
    ) {
        val model = runBlocking { MapAssets.load(mapId) }
        val from = source.province
        val a = checkNotNull(model.unitAnchor(from))
        val b = checkNotNull(model.unitAnchor(to))
        val fromBase = from.substringBefore('/')
        val toBase = to.substringBefore('/')
        val owners = if (target == null)
            mapOf(toBase to source.nation) +
                if (fromBase in model.scAnchors()) mapOf(fromBase to source.nation) else emptyMap()
        else mapOf(fromBase to source.nation, toBase to target.nation)
        val units = listOfNotNull(source, target)
        val board = StateDto(
            gameId = "draft-contact", variant = mapId, seed = 0, human = source.nation,
            phase = PhaseDto(1904, "Spring", "Movement"), units = units, dislodged = emptyList(),
            supplyCenters = owners, control = owners, scCounts = owners.values.groupingBy { it }.eachCount(),
            adjustments = emptyMap(), pendingOrders = emptyMap(), winner = "", finished = false, draw = false,
        )
        val anchors = model.json.anchors
        // Hide both centre signs only in the reference captures. Keep the actual unit anchors.
        val noSigns = MapModel(model.json.copy(anchors = anchors.copy(
            sc = anchors.sc - setOf(fromBase, toBase),
            unit = anchors.unit + mapOf(from to listOf(a.x, a.y), to to listOf(b.x, b.y)),
        )), model.mapId)
        val order = if (reciprocal)
            listOf(listOf(from, type, to), listOf(to, type, from))
        else listOf(listOf(from, type, to))
        val scene = "$from->$to"
        val hold = CountDownLatch(1)
        val previous = ProvinceNamesGate.before
        ProvinceNamesGate.before = { check(hold.await(90, TimeUnit.SECONDS)) }
        try {
            val size = if (narrowPreview) Size(1280f, 600f) else Size(1600f, 720f)
            val centre = Offset(size.width, size.height) * 0.5f
            runSkikoComposeUiTest(size, Density(2f)) {
                val viewport = MapViewport(model.width, model.height)
                var shown by mutableStateOf(board)
                var map by mutableStateOf(model)
                var orders by mutableStateOf(emptyList<List<String>>())
                setContent { MapView(map, shown, Modifier.fillMaxSize(), viewport = viewport, orders = orders) }
                waitUntil(timeoutMillis = 30_000) { viewport.viewWidth > 0f }
                val middle = (a + b) / 2f
                runOnIdle {
                    if (narrowPreview) {
                        viewport.gesture(centre, Offset.Zero, zoom / viewport.zoom)
                        viewport.settle()
                    }
                    val s = zoom * viewport.fitScale
                    viewport.moveTo(zoom, centre.x - s * middle.x, centre.y - s * middle.y, margin = 0f)
                    viewport.settle()
                }
                val view = viewport.current()
                assertEquals(zoom, view.zoom)
                val start = view.mapToView(a.x, a.y)
                val end = view.mapToView(b.x, b.y)
                fun capture(show: StateDto, withMap: MapModel, withOrders: List<List<String>>): PixelMap {
                    runOnIdle { shown = show; map = withMap; orders = withOrders }
                    waitUntil(timeoutMillis = 30_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 1 }
                    mainClock.advanceTimeBy(600)
                    waitForIdle()
                    assertEquals(view, viewport.current(), scene)
                    return onRoot().captureToImage().toPixelMap()
                }

                val plain = capture(board, model, emptyList())
                val draft = capture(board, model, order)
                val plainAgain = capture(board, model, emptyList())
                val axis = (end - start) / (end - start).getDistance()
                val mid = (start + end) / 2f
                val width = ((end - start).getDistance() / 2f).toInt() + 36
                val colour = model.powerColors.getValue(source.nation).toArgb()
                val threshold = 20
                val shaftRegion = region(mid, width).filter { p ->
                    val d = p.offset - mid
                    abs(d.x * axis.y - d.y * axis.x) <= 24f
                }.toList()
                assertTrue(shaftRegion.none { plain.changed(plainAgain, it, threshold) }, "$scene unstable no-order frame")
                val ink = shaftRegion.filter { draft.changed(plain, it, threshold) }
                val solid = ink.filter { difference(draft[it.x, it.y].toArgb(), colour) <= 8 }
                assertTrue(solid.size >= 30, "$scene missing arrow ink (${solid.size})")
                if (narrowPreview) {
                    assertVisibleHeading(scene, solid, ink, plain, draft, start, axis, colour)
                    return@runSkikoComposeUiTest
                }
                val noBadges = capture(board, noSigns, emptyList())
                val terrain = capture(board.copy(units = emptyList()), noSigns, emptyList())
                val startOnly = capture(board.copy(units = listOf(source)), noSigns, emptyList())
                val endOnly = if (target == null) terrain
                    else capture(board.copy(units = listOf(target)), noSigns, emptyList())
                val tail = ink.filter { p -> (p.offset - mid).let { it.x * axis.x + it.y * axis.y } < 0f }
                val head = ink.filter { p -> (p.offset - mid).let { it.x * axis.x + it.y * axis.y } >= 0f }
                val sourceBadge = region(start, 38).filter { plain.changed(noBadges, it, threshold) }.toSet()
                val targetSign = region(end, 38).filter { plain.changed(noBadges, it, threshold) }.toSet()
                // Fixed noSigns background: each token isolated against the same terrain capture.
                val sourceBody = region(start, 38).filter { startOnly.changed(terrain, it, threshold) }.toSet() - sourceBadge
                val targetBody = if (target == null) targetSign else
                    region(end, 38).filter { endOnly.changed(terrain, it, threshold) }.toSet() - targetSign
                assertTrue(sourceBody.size >= (if (zoom >= 4f) 700 else 250) && targetBody.size >= (if (zoom >= 4f) 250 else 150), "$scene missing token reference")
                fun gaps(ink: List<Pixel>, piece: Set<Pixel>): Float {
                    if (!reciprocal) return gap(ink, piece)
                    val bySide = ink.groupBy { p -> (p.offset - start).let { axis.x * it.y - axis.y * it.x > 0f } }
                    assertEquals(setOf(true, false), bySide.keys, "$scene one side of the pair is absent")
                    return bySide.values.maxOf { gap(it, piece) }
                }
                val startGap = gaps(tail, sourceBody + sourceBadge)
                val endGap = gaps(head, targetBody + targetSign)
                if (towardBadge) {
                    assertTrue(gap(head, targetSign) <= 1f, "$scene misses the reachable face of the badge")
                    assertTrue(gap(head, targetBody) > 1f, "$scene has no badge in its approach lane")
                }
                val paintedInside = listOf(sourceBody, targetBody, sourceBadge, targetSign).sumOf { piece ->
                    piece.count { p -> p.neighbours().all { it in piece } && draft.changed(plain, p, threshold) }
                }
                assertTrue(startGap <= 1f && endGap <= 1f && paintedInside == 0,
                    "$scene ΔRGB=$threshold start=$startGap end=$endGap paintedInside=$paintedInside")
            }
        } finally {
            ProvinceNamesGate.before = previous
            hold.countDown()
        }
    }

    private fun assertVisibleHeading(
        scene: String, solid: List<Pixel>, ink: List<Pixel>, plain: PixelMap, draft: PixelMap,
        start: Offset, axis: Offset, colour: Int,
    ) {
        fun along(p: Pixel) = (p.offset - start).let { it.x * axis.x + it.y * axis.y }
        fun across(p: Pixel) = (p.offset - start).let { -it.x * axis.y + it.y * axis.x }
        fun section(at: Float) = solid.filter { abs(along(it) - at) <= 1f }
        fun width(pixels: List<Pixel>) = if (pixels.isEmpty()) 0f else pixels.maxOf(::across) - pixels.minOf(::across)
        val first = solid.minOf(::along)
        val last = solid.maxOf(::along)
        val shoulder = (first.toInt()..last.toInt()).maxBy { width(section(it.toFloat())) }.toFloat()
        val broad = section(shoulder)
        val shaft = section((first + shoulder) * 0.5f)
        val point = section(last - 1f)
        assertTrue(shaft.size >= 3 && point.size >= 2 &&
            width(broad) > maxOf(width(shaft), width(point)) + 2f &&
            shoulder - first > last - shoulder + 2f,
            "$scene arrowhead must narrow towards its destination")

        // An alpha blend of the power colour and the old map pixel cannot be darker than both.
        fun luma(c: Int) = ((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) / 10
        val dark = ink.filter { p ->
            abs(along(p) - shoulder) <= 4f &&
                luma(draft[p.x, p.y].toArgb()) + 12 < minOf(luma(colour), luma(plain[p.x, p.y].toArgb()))
        }
        val low = broad.minOf(::across)
        val high = broad.maxOf(::across)
        assertTrue(dark.count { across(it) < low || across(it) > high } >= 2,
            "$scene arrowhead is missing its visible dark edge")
    }

    private data class Pixel(val x: Int, val y: Int) {
        val offset get() = Offset(x + .5f, y + .5f)
        fun neighbours() = listOf(Pixel(x - 1, y), Pixel(x + 1, y), Pixel(x, y - 1), Pixel(x, y + 1))
    }

    private fun region(at: Offset, r: Int) = sequence {
        val x = at.x.toInt()
        val y = at.y.toInt()
        for (yy in y - r..y + r) for (xx in x - r..x + r) yield(Pixel(xx, yy))
    }

    private fun difference(a: Int, b: Int) =
        maxOf(abs((a and 255) - (b and 255)), abs(((a shr 8) and 255) - ((b shr 8) and 255)),
            abs(((a shr 16) and 255) - ((b shr 16) and 255)))

    private fun PixelMap.changed(other: PixelMap, p: Pixel, min: Int): Boolean =
        p.x in 0..<width && p.y in 0..<height && difference(this[p.x, p.y].toArgb(), other[p.x, p.y].toArgb()) >= min

    // Pixel cells can meet at an edge or a corner. The distance counts only undrawn pixels.
    private fun gap(ink: List<Pixel>, piece: Set<Pixel>): Float {
        assertTrue(ink.isNotEmpty())
        return sqrt(ink.minOf { a -> piece.minOf { b ->
            val x = (abs(a.x - b.x) - 1).coerceAtLeast(0)
            val y = (abs(a.y - b.y) - 1).coerceAtLeast(0)
            x * x + y * y
        } }.toFloat())
    }
}
