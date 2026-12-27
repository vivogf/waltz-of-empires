package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.AdvanceDto
import io.github.ray.greatpowers.shared.model.DislodgedDto
import io.github.ray.greatpowers.shared.model.GameHandleDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.ResultMark
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * VAL-BUILD-001/002 on the rendered map. The order marks (a build silhouette, a move arrow) keep
 * their screen size relative to the unit tokens while a pinch runs, and do not snap on finger-up:
 * they read the live zoom, not the settled one. A pending build is the army/fleet silhouette in
 * one build green with a paper halo, on the build anchor (the chosen coast for a fleet); the old
 * ring-with-cross is gone. Disband keeps its cross. A hold draws nothing.
 */
@OptIn(ExperimentalTestApi::class)
class OrderMarksRenderTest {
    private val blankTiles: suspend (TileKey) -> ImageBitmap = { ImageBitmap(512, 512) }
    private val model = ShippedMap.model

    /** England's colour: the move arrow below is England's order. */
    private val england = model.powerColors.getValue("England")

    /** The support green of the old ring-with-cross build mark, which must not come back. */
    private val OLD_SUPPORT_GREEN = Color(0xFF1E6B2E)

    /** A map point between the marks: they all stay in view up to 4x on this screen. */
    private val focus = Offset(1800f, 1900f)

    /** Zoom steps of one pinch (false: fingers still down) and the settle after it. */
    private val steps = listOf(1f to true, 1.6f to false, 3f to false, 3f to true)

    private fun ComposeUiTest.waitDrawn() {
        waitUntil(timeoutMillis = 20_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitForIdle()
    }

    private fun ComposeUiTest.pinchTo(vp: MapViewport, zoom: Float, rest: Boolean, at: Offset = focus) {
        runOnIdle {
            val c = vp.current().mapToView(at.x, at.y)
            if (abs(zoom - vp.zoom) > 1e-4f) vp.gesture(c, Offset.Zero, zoom / vp.zoom)
            if (rest) vp.settle()
        }
        waitDrawn()
        assertEquals(zoom, vp.zoom, 0.01f)
        if (!rest) assertNotEquals(vp.settled.zoom, vp.zoom, "the pinch at ${zoom}x has settled")
    }

    /** The screen centre of a node's unit anchor for [view], in root pixels. */
    private fun anchorOnScreen(node: String, view: MapViewState): Offset {
        val a = model.unitAnchor(node) ?: error("no anchor $node")
        return view.mapToView(a.x, a.y)
    }

    /** Pixels of [shot] within [reach] px of [c] whose colour is close to [colour]. */
    private fun coloured(shot: PixelMap, c: Offset, reach: Float, colour: Color, tol: Float = 0.06f): List<Pair<Int, Int>> {
        val x0 = (c.x - reach).toInt().coerceAtLeast(0)
        val x1 = (c.x + reach).toInt().coerceAtMost(shot.width - 1)
        val y0 = (c.y - reach).toInt().coerceAtLeast(0)
        val y1 = (c.y + reach).toInt().coerceAtMost(shot.height - 1)
        val out = mutableListOf<Pair<Int, Int>>()
        for (y in y0..y1) for (x in x0..x1) {
            val p = shot[x, y]
            if (abs(p.red - colour.red) < tol && abs(p.green - colour.green) < tol && abs(p.blue - colour.blue) < tol) out += x to y
        }
        return out
    }

    /** Width and height (px) of the bounding box of [pts]; 0 when empty. */
    private fun box(pts: List<Pair<Int, Int>>): Pair<Int, Int> {
        if (pts.isEmpty()) return 0 to 0
        val xs = pts.map { it.first }
        val ys = pts.map { it.second }
        return (xs.max() - xs.min() + 1) to (ys.max() - ys.min() + 1)
    }

    private fun centre(pts: List<Pair<Int, Int>>): Offset {
        if (pts.isEmpty()) return Offset.Zero
        return Offset(pts.map { it.first }.average().toFloat(), pts.map { it.second }.average().toFloat())
    }

    /**
     * The build mark / unit token size ratio at rest and mid-pinch at two zooms (>= 0.5x apart),
     * and the finger-up snap of the build mark. The marks read the live zoom; the settled-zoom
     * code grew them with the map during the pinch and snapped on release. The width is the
     * bounding box of the solid colour mask (tight tolerance, so anti-aliased edges and the fill
     * under the mark do not count); build and token are the same army shape, so the ratio is 1.
     */
    @Test
    fun marksKeepTheirScreenSizeRelativeToTokensMidPinch() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        // A bare board: only the reference Russian army at war stands. mos (build) and war (token)
        // are close together, so both stay on screen at every zoom of the pinch.
        // Keep the badge neutral so the colour mask measures the unit silhouette.
        val board = ShippedMap.start.copy(
            units = listOf(UnitDto("war", "Russia", "Army")),
            supplyCenters = ShippedMap.start.supplyCenters - "war",
        )
        val orders = listOf(listOf("mos", "Build", "Army"))
        val near = Offset((model.unitAnchor("mos")!!.x + model.unitAnchor("war")!!.x) / 2f, (model.unitAnchor("mos")!!.y + model.unitAnchor("war")!!.y) / 2f)
        setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles, orders = orders) }
        waitDrawn()
        val density = TestScreen.PHONE.density.density
        val log = StringBuilder()
        val misses = mutableListOf<String>()
        var restRatio = 0f
        for ((zoom, rest) in steps) {
            pinchTo(vp, zoom, rest, near)
            val shot = onRoot().captureToImage().toPixelMap()
            val view = vp.current()
            val tokenScreen = PieceSizes.TOKEN_DP * density * zoom.pow(PieceSizes.GROWTH)
            val reach = tokenScreen * 1.6f
            val (bw, _) = box(coloured(shot, anchorOnScreen("mos", view), reach, BuildColor, tol = 0.04f))
            val (tw, _) = box(coloured(shot, anchorOnScreen("war", view), reach, model.powerColors.getValue("Russia"), tol = 0.04f))
            assertTrue(bw > 0 && tw > 0, "build $bw or token $tw not drawn at ${zoom}x")
            val ratio = bw.toFloat() / tw
            log.append("${zoom}x ${if (rest) "rest" else "mid-pinch"}: build $bw token $tw ratio ${"%.3f".format(ratio)}\n")
            if (rest && zoom == 1f) {
                restRatio = ratio
            } else if (rest) {
                if (abs(ratio - restRatio) > 0.05f * restRatio) misses += "rest ratio at ${zoom}x $ratio vs $restRatio"
            } else {
                if (abs(ratio - restRatio) > 0.05f * restRatio) misses += "mid-pinch ratio at ${zoom}x $ratio vs rest $restRatio"
            }
            if (!rest && zoom == 3f) {
                // The last mid-pinch frame; the next step settles at the same zoom.
                pinchTo(vp, 3f, rest = true, near)
                val after = onRoot().captureToImage().toPixelMap()
                val (aw, _) = box(coloured(after, anchorOnScreen("mos", vp.current()), reach, BuildColor, tol = 0.04f))
                log.append("finger-up build width $bw -> $aw px\n")
                if (abs(aw - bw) > 1) misses += "build snapped on finger-up: $bw -> $aw"
            }
        }
        println(log)
        assertTrue(misses.isEmpty(), "mark sizes off: $misses")
    }

    /**
     * The hold order («Стоять») draws no ring, in order entry and in the turn results: the map
     * with a hold looks the same as the map without it. The order list still names the hold.
     */
    @Test
    fun aHoldOrderDrawsNothing() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        val board = ShippedMap.start.copy(units = listOf(UnitDto("swe", "England", "Army")))
        val hold = listOf("swe", "Hold")
        fun results(marks: List<ResultMark>) = ResultsLayer(board.units, emptyList(), board.supplyCenters, marks, emptyList())
        var orders by mutableStateOf(emptyList<List<String>>())
        var layer by mutableStateOf<ResultsLayer?>(null)
        setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles, orders = orders, results = layer) }
        waitDrawn()
        runOnIdle { vp.gesture(vp.current().mapToView(model.unitAnchor("swe")!!.x, model.unitAnchor("swe")!!.y), Offset.Zero, 3f); vp.settle() }
        waitDrawn()
        fun shot() = onRoot().captureToImage().toPixelMap().let { p -> IntArray(p.width * p.height) { i -> p[i % p.width, i / p.width].hashCode() } }
        val bare = shot()
        orders = listOf(hold)
        waitDrawn()
        assertTrue(bare.contentEquals(shot()), "order entry: a hold changed the map")
        orders = emptyList()
        layer = results(emptyList())
        waitDrawn()
        val resultsBare = shot()
        for (result in listOf("success", "dislodged")) {
            layer = results(listOf(ResultMark(hold, "England", result, own = true)))
            waitDrawn()
            assertTrue(resultsBare.contentEquals(shot()), "results ($result): a hold changed the map")
        }
        // A support to hold keeps its ring: only «Стоять» lost it.
        orders = listOf(listOf("swe", "Support", "swe", "swe"))
        layer = null
        waitDrawn()
        assertTrue(!bare.contentEquals(shot()), "a support to hold draws its mark")
    }

    /**
     * VAL-BUILD-001 (move arrow): the stroke width of a move arrow keeps its screen size mid-pinch
     * and does not snap on finger-up. Measured perpendicular to the shaft at its middle, away
     * from the head and the trims.
     */
    @Test
    fun theMoveArrowKeepsItsScreenWidthMidPinch() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        val board = ShippedMap.start.copy(units = listOf(UnitDto("edi", "England", "Fleet")))
        val orders = listOf(listOf("edi", "Move", "nrg"))
        val mid = (model.unitAnchor("edi")!! + model.unitAnchor("nrg")!!) / 2f
        setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles, orders = orders) }
        waitDrawn()
        val density = TestScreen.PHONE.density.density
        val log = StringBuilder()
        val misses = mutableListOf<String>()
        var rest = 0f
        for ((zoom, isRest) in steps) {
            pinchTo(vp, zoom, isRest, mid)
            val shot = onRoot().captureToImage().toPixelMap()
            val view = vp.current()
            val tokenScreen = PieceSizes.TOKEN_DP * density * zoom.pow(PieceSizes.GROWTH)
            val w = arrowStrokeWidth(shot, anchorOnScreen("edi", view), anchorOnScreen("nrg", view), tokenScreen)
            assertTrue(w > 0f, "move arrow not drawn at ${zoom}x")
            log.append("${zoom}x ${if (isRest) "rest" else "mid-pinch"}: arrow ${"%.2f".format(w)} px\n")
            if (isRest && zoom == 1f) rest = w
            else if (!isRest && abs(w - rest) > 0.05f * rest + 1f) misses += "mid-pinch arrow at ${zoom}x $w vs rest $rest"
            if (!isRest && zoom == 3f) {
                pinchTo(vp, 3f, rest = true, mid)
                val after = onRoot().captureToImage().toPixelMap()
                val av = vp.current()
                val aw = arrowStrokeWidth(after, anchorOnScreen("edi", av), anchorOnScreen("nrg", av), tokenScreen)
                log.append("finger-up arrow ${"%.2f".format(w)} -> ${"%.2f".format(aw)} px\n")
                if (abs(aw - w) > 1f) misses += "arrow snapped on finger-up: $w -> $aw"
            }
        }
        println(log)
        assertTrue(misses.isEmpty(), "move arrow widths off: $misses")
    }

    /**
     * VAL-BUILD-001 (target outline): the gold outline of an order target keeps a constant screen
     * width mid-pinch (it reads the live zoom). The highlight is drawn alone, in the map's content
     * box (the zoom graphicsLayer) over white, with the pulse fixed at 0: no supply-centre mark,
     * token or faint fill contaminates the gold, so the outline thickness is measured cleanly. The
     * settled-zoom code would draw the outline 1.6×/3× too wide mid-pinch (the content box scales
     * by the live zoom, but the stroke would still divide by the settled zoom).
     */
    @Test
    fun theTargetOutlineKeepsItsScreenWidthMidPinch() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        runOnIdle { vp.resize(1600f, 720f) }
        setContent {
            val density = LocalDensity.current
            val cw = with(density) { (model.width * vp.fitScale).roundToInt().toDp() }
            val ch = with(density) { (model.height * vp.fitScale).roundToInt().toDp() }
            Box(Modifier.fillMaxSize().background(Color.White)) {
                Box(
                    Modifier.size(cw, ch).graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = vp.zoom; scaleY = vp.zoom
                        translationX = vp.offsetX; translationY = vp.offsetY
                    },
                ) {
                    TargetHighlight(model, setOf("mos"), vp, Modifier.fillMaxSize()) { 0f }
                }
            }
        }
        waitForIdle()
        val log = StringBuilder()
        val misses = mutableListOf<String>()
        var rest = 0f
        for ((zoom, isRest) in steps) {
            runOnIdle {
                val c = vp.current().mapToView(model.unitAnchor("mos")!!.x, model.unitAnchor("mos")!!.y)
                if (abs(zoom - vp.zoom) > 1e-4f) vp.gesture(c, Offset.Zero, zoom / vp.zoom)
                if (isRest) vp.settle()
            }
            waitForIdle()
            val shot = onRoot().captureToImage().toPixelMap()
            val w = outlineThickness(shot)
            assertTrue(w > 0f, "target outline not drawn at ${zoom}x")
            log.append("${zoom}x ${if (isRest) "rest" else "mid-pinch"}: outline ${"%.1f".format(w)} px\n")
            if (isRest && zoom == 1f) rest = w
            else if (!isRest && abs(w - rest) > 0.05f * rest + 1f) misses += "mid-pinch outline at ${zoom}x $w vs rest $rest"
            if (!isRest && zoom == 3f) {
                runOnIdle { vp.settle() }
                waitForIdle()
                val aw = outlineThickness(onRoot().captureToImage().toPixelMap())
                log.append("finger-up outline ${"%.1f".format(w)} -> ${"%.1f".format(aw)} px\n")
                if (abs(aw - w) > 1f) misses += "outline snapped on finger-up: $w -> $aw"
            }
        }
        println(log)
        assertTrue(misses.isEmpty(), "target outline widths off: $misses")
    }

    /**
     * The mean outline stroke width: twice the gold area divided by the gold perimeter. Over white
     * the faint pulse fill is near-white and only the near-opaque outline reads as gold
     * ([TargetColor], tight tolerance). Area / perimeter is the stroke width averaged over the
     * whole border, independent of the local border angle (a single scanline run is not). The
     * settled-zoom code would multiply this by the live/settled zoom ratio mid-pinch.
     */
    private fun outlineThickness(shot: PixelMap): Float {
        fun gold(x: Int, y: Int): Boolean {
            val p = shot[x.coerceIn(0, shot.width - 1), y.coerceIn(0, shot.height - 1)]
            return abs(p.red - TargetColor.red) + abs(p.green - TargetColor.green) + abs(p.blue - TargetColor.blue) < 0.35f
        }
        var minX = Int.MAX_VALUE; var maxX = -1; var minY = Int.MAX_VALUE; var maxY = -1
        for (y in 0 until shot.height) for (x in 0 until shot.width) if (gold(x, y)) {
            if (x < minX) minX = x; if (x > maxX) maxX = x; if (y < minY) minY = y; if (y > maxY) maxY = y
        }
        if (maxX < 0) return 0f
        var area = 0; var perim = 0
        for (y in minY..maxY) for (x in minX..maxX) if (gold(x, y)) {
            area++
            if (!gold(x - 1, y) || !gold(x + 1, y) || !gold(x, y - 1) || !gold(x, y + 1)) perim++
        }
        return if (perim > 0) 2f * area / perim else 0f
    }

    /**
     * The stroke width of England's move arrow [a]->[b]: the ink extent of England's colour across
     * a perpendicular profile at the middle of the shaft, away from the arrow head and the trims.
     */
    private fun arrowStrokeWidth(shot: PixelMap, a: Offset, b: Offset, tokenScreen: Float): Float {
        val mid = (a + b) / 2f
        val dir = (b - a).let { it / it.getDistance() }
        val perp = Offset(-dir.y, dir.x)
        val reach = tokenScreen * 1.5f
        var sum = 0f
        var t = -reach
        while (t <= reach) {
            val p = mid + perp * t
            val x = p.x.roundToInt().coerceIn(0, shot.width - 1)
            val y = p.y.roundToInt().coerceIn(0, shot.height - 1)
            val c = shot[x, y]
            val d = abs(c.red - england.red) + abs(c.green - england.green) + abs(c.blue - england.blue)
            sum += (1f - d / 0.6f).coerceIn(0f, 1f) * 0.5f
            t += 0.5f
        }
        return sum
    }

    /**
     * Queue 1 item 2: an order mark takes the colour of its unit's power (the order type is told
     * apart by the line style), over a dark underlay that keeps a light colour such as Turkey's
     * yellow readable on paper. Measured across each move shaft at 1x, 65% of the way to the
     * destination: past the ring around the unit's token, before the arrow head.
     */
    @Test
    fun aMoveArrowTakesItsPowerColourOverADarkUnderlay() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        val board = ShippedMap.start.copy(units = listOf(UnitDto("edi", "England", "Fleet"), UnitDto("ank", "Turkey", "Fleet")))
        val orders = listOf(listOf("edi", "Move", "nrg"), listOf("ank", "Move", "bla"))
        setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles, orders = orders) }
        waitDrawn()
        val shot = onRoot().captureToImage().toPixelMap()
        val view = vp.current()
        val density = TestScreen.PHONE.density.density
        val reach = PieceSizes.TOKEN_DP * density
        for ((from, to, nation) in listOf(Triple("edi", "nrg", "England"), Triple("ank", "bla", "Turkey"))) {
            val colour = model.powerColors.getValue(nation)
            val profile = shaftProfile(shot, anchorOnScreen(from, view), anchorOnScreen(to, view), reach)
            val nearest = profile.minOf { abs(it.red - colour.red) + abs(it.green - colour.green) + abs(it.blue - colour.blue) }
            assertTrue(nearest < 0.15f, "$nation arrow is not in $nation colour: nearest distance $nearest")
            val darkest = profile.minOf { 0.2126f * it.red + 0.7152f * it.green + 0.0722f * it.blue }
            assertTrue(darkest < 0.3f, "$nation arrow has no dark underlay: darkest luminance $darkest")
        }
    }

    /** The pixels across the shaft [a]->[b] at 65% of the way, [reach] px to each side, every half px. */
    private fun shaftProfile(shot: PixelMap, a: Offset, b: Offset, reach: Float): List<Color> {
        val mid = a + (b - a) * 0.65f
        val dir = (b - a).let { it / it.getDistance() }
        val perp = Offset(-dir.y, dir.x)
        val out = mutableListOf<Color>()
        var t = -reach
        while (t <= reach) {
            val p = mid + perp * t
            out += shot[p.x.roundToInt().coerceIn(0, shot.width - 1), p.y.roundToInt().coerceIn(0, shot.height - 1)]
            t += 0.5f
        }
        return out
    }

    /**
     * VAL-BUILD-002: an army build is the army silhouette and a fleet build the fleet silhouette,
     * in one build green with a paper halo, at the token size on the build anchor. The old
     * ring-with-cross (support green) is gone; disband keeps its cross.
     */
    @Test
    fun aBuildIsTheUnitSilhouetteInBuildGreenWithAPaperHalo() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        val board = ShippedMap.start.copy(units = emptyList())
        val orders = listOf(listOf("mos", "Build", "Army"), listOf("sev", "Build", "Fleet"), listOf("war", "Disband"))
        // Centre on the three marks so all stay on screen at 3x.
        val pts = listOf("mos", "sev", "war").map { model.unitAnchor(it)!! }
        val centre = Offset(pts.map { it.x }.average().toFloat(), pts.map { it.y }.average().toFloat())
        setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles, orders = orders) }
        waitDrawn()
        pinchTo(vp, 3f, rest = true, centre)
        val shot = onRoot().captureToImage().toPixelMap()
        val view = vp.current()
        val density = TestScreen.PHONE.density.density
        val tokenScreen = PieceSizes.TOKEN_DP * density * 3f.pow(PieceSizes.GROWTH)
        val reach = tokenScreen * 1.6f
        val log = StringBuilder()
        for ((node, type) in listOf("mos" to "Army", "sev" to "Fleet")) {
            val c = anchorOnScreen(node, view)
            val green = coloured(shot, c, reach, BuildColor)
            assertTrue(green.size > 50, "$node build draws no build green: ${green.size} px")
            val (w, h) = box(green)
            // The silhouette is the token size (its ink box is a little under the full token width).
            assertTrue(w in (tokenScreen * 0.6f).toInt()..(tokenScreen * 1.05f).toInt(), "$node build width $w vs token $tokenScreen")
            log.append("$node $type build: ${green.size} green px, box ${w}x$h, centre ${centre(green)} vs anchor $c\n")
            assertTrue((centre(green) - c).getDistance() < tokenScreen * 0.2f, "$node build not on its anchor")
            // No support-green ring-with-cross remains on the build (tight tolerance: the build
            // green's own anti-aliased edge must not read as the old support green).
            val old = coloured(shot, c, reach, OLD_SUPPORT_GREEN, tol = 0.03f)
            assertTrue(old.isEmpty(), "$node build still draws the old ring-with-cross: ${old.size} px")
            // A paper halo surrounds the silhouette: paper pixels just outside the green box.
            val halo = coloured(shot, c, reach, MapPaper, tol = 0.06f)
            assertTrue(halo.size > 20, "$node build has no paper halo: ${halo.size} px")
        }
        // The army and fleet silhouettes differ in shape (their green masks are not the same).
        val army = coloured(shot, anchorOnScreen("mos", view), reach, BuildColor).toSet()
        val fleet = coloured(shot, anchorOnScreen("sev", view), reach, BuildColor).toSet()
        val armyC = centre(army.toList()); val fleetC = centre(fleet.toList())
        val armyNorm = army.map { (it.first - armyC.x).roundToInt() to (it.second - armyC.y).roundToInt() }.toSet()
        val fleetNorm = fleet.map { (it.first - fleetC.x).roundToInt() to (it.second - fleetC.y).roundToInt() }.toSet()
        val overlap = armyNorm.intersect(fleetNorm).size.toFloat() / armyNorm.union(fleetNorm).size
        log.append("army vs fleet silhouette overlap ${"%.2f".format(overlap)}\n")
        assertTrue(overlap < 0.8f, "army and fleet builds look the same: overlap $overlap")
        // Disband keeps its cross: with no unit on this board at war, in the fallback ink.
        val disband = coloured(shot, anchorOnScreen("war", view), reach, MarkFallbackInk)
        assertTrue(disband.size > 20, "disband cross missing: ${disband.size} px")
        println(log)
    }

    /** The build green is visibly different from every power colour of classical and ancientmediterranean. */
    @Test
    fun buildGreenDiffersFromEveryPowerColour() {
        val ancient = ShippedMap.modelOf("ancientmediterranean")
        val colours = (model.powerColors.values + ancient.powerColors.values).distinct()
        for (c in colours) {
            val d = kotlin.math.sqrt(((c.red - BuildColor.red) * (c.red - BuildColor.red) + (c.green - BuildColor.green) * (c.green - BuildColor.green) + (c.blue - BuildColor.blue) * (c.blue - BuildColor.blue)).toDouble())
            assertTrue(d > 0.25f, "build green too close to a power colour $c: distance $d")
        }
    }

    /** A fleet build on a split coast is drawn on the chosen coast's anchor, not the base province's. */
    @Test
    fun aFleetBuildStandsOnTheChosenCoast() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        val board = ShippedMap.start.copy(units = emptyList())
        val orders = listOf(listOf("stp/sc", "Build", "Fleet"))
        setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles, orders = orders) }
        waitDrawn()
        // Pinched at the coast, so the whole silhouette stays on screen beside its centre's badge.
        pinchTo(vp, 3f, rest = true, at = model.unitAnchor("stp/sc")!!)
        val shot = onRoot().captureToImage().toPixelMap()
        val view = vp.current()
        val coast = anchorOnScreen("stp/sc", view)
        val base = anchorOnScreen("stp", view)
        val green = coloured(shot, coast, PieceSizes.TOKEN_DP * TestScreen.PHONE.density.density * 3f.pow(PieceSizes.GROWTH) * 1.6f, BuildColor)
        assertTrue(green.size > 30, "no fleet build at stp/sc: ${green.size} px")
        val c = centre(green)
        assertTrue((c - coast).getDistance() < (c - base).getDistance(), "fleet build at $c nearer the base $base than the coast $coast")
    }

    @Test
    fun aShortMoveArrowReachesAnEmptyDestinationAtFitZoom() = runAt(TestScreen.SHORT) {
        val vp = MapViewport(model.width, model.height)
        val army = UnitDto("lvp", "England", "Army")
        var board by mutableStateOf(ShippedMap.start.copy(units = listOf(army)))
        val orders = listOf(listOf("lvp", "Move", "cly"))
        setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles, orders = orders) }
        waitDrawn()
        assertEquals(1f, vp.zoom)
        val destination = anchorOnScreen("cly", vp.current())
        val empty = onRoot().captureToImage().toPixelMap()
        assertTrue(coloured(empty, destination, 4f, england).isNotEmpty(), "the arrow stops before Clyde")

        runOnIdle { board = board.copy(units = listOf(army, UnitDto("cly", "Russia", "Army"))) }
        waitDrawn()
        val occupied = onRoot().captureToImage().toPixelMap()
        assertTrue(coloured(occupied, destination, 4f, england).isEmpty(), "the arrow covers the destination token")
    }

    @Test
    fun reciprocalPreviewsSeparateAndTheirHelpersMeetTheCorrectArcs() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        val board = ShippedMap.start.copy(units = listOf(
            UnitDto("lon", "England", "Army"), UnitDto("bel", "France", "Army"),
            UnitDto("pic", "Germany", "Army"), UnitDto("eng", "Italy", "Fleet"),
        ))
        val outward = listOf("lon", "MoveViaConvoy", "bel")
        val inward = listOf("bel", "MoveViaConvoy", "lon")
        var orders by mutableStateOf(listOf(outward))
        setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles, orders = orders) }
        waitDrawn()
        val focus = (model.unitAnchor("lon")!! + model.unitAnchor("bel")!!) / 2f
        pinchTo(vp, 3f, rest = true, at = focus)
        val view = vp.current()
        val a = anchorOnScreen("lon", view)
        val b = anchorOnScreen("bel", view)
        val chord = (a + b) / 2f
        val outbound = arcMiddle(a, b)
        val inbound = arcMiddle(b, a)
        val france = model.powerColors.getValue("France")
        val solo = onRoot().captureToImage().toPixelMap()
        assertTrue(coloured(solo, chord, 9f, england).isNotEmpty(), "the lone arrow does not follow its straight axis")
        assertTrue(coloured(solo, outbound, 9f, england).isEmpty(), "the lone arrow bends")

        runOnIdle { orders = listOf(outward, inward) }
        waitDrawn()
        val pair = onRoot().captureToImage().toPixelMap()
        val axis = (b - a) / (b - a).getDistance()
        val normal = Offset(-axis.y, axis.x)
        for ((at, colour) in listOf(outbound to england, inbound to france)) {
            val ink = coloured(pair, at, 9f, colour)
            assertTrue(ink.isNotEmpty(), "no arrow of colour $colour on the arc at $at")
            val spans = ink.map { (x, y) -> (x + 0.5f - at.x) * normal.x + (y + 0.5f - at.y) * normal.y }
            val width = spans.max() - spans.min() + 1f
            assertTrue(width in 3f..6.5f, "the curved shaft has width $width px instead of 5 px")
        }
        assertTrue(coloured(pair, chord, 9f, england).isEmpty(), "the two arrows share the chord")

        runOnIdle {
            orders = listOf(listOf("pic", "Support", "lon", "bel"), listOf("eng", "Convoy", "bel", "lon"), outward, inward)
        }
        waitDrawn()
        val linked = onRoot().captureToImage().toPixelMap()
        val germany = model.powerColors.getValue("Germany")
        val italy = model.powerColors.getValue("Italy")
        assertTrue(coloured(linked, outbound, 7f, germany).size > 40, "support misses the English shaft")
        assertTrue(coloured(linked, inbound, 7f, italy).size > 40, "convoy misses the French shaft")
    }

    @Test
    fun reciprocalPreviewsUseProvincePairsAndKeepTheChosenCoasts() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        val board = ShippedMap.start.copy(units = listOf(UnitDto("spa/nc", "France", "Fleet"), UnitDto("por", "England", "Fleet")))
        val orders = listOf(listOf("spa/nc", "Move", "por"), listOf("por", "Move", "spa/sc"))
        setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles, orders = orders) }
        waitDrawn()
        pinchTo(vp, 3f, rest = true, at = model.unitAnchor("por")!!)
        val view = vp.current()
        val port = anchorOnScreen("por", view)
        val north = anchorOnScreen("spa/nc", view)
        val south = anchorOnScreen("spa/sc", view)
        val image = onRoot().captureToImage().toPixelMap()
        assertTrue(coloured(image, arcMiddle(north, port), 7f, model.powerColors.getValue("France")).isNotEmpty(), "missing arc from the north coast")
        assertTrue(coloured(image, arcMiddle(port, south), 7f, england).isNotEmpty(), "missing arc to the south coast")
    }

    private fun arcMiddle(a: Offset, b: Offset): Offset = (a + headOnControl(a, b) * 2f + b) / 4f

    @Test
    fun supportMarksUseTheFleetAndItsEnteredMovesCoasts() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        val units = listOf(
            UnitDto("bar", "England", "Fleet"),
            UnitDto("nwy", "England", "Fleet"),
            UnitDto("stp/nc", "Russia", "Fleet"),
        )
        val board = ShippedMap.start.copy(units = units)
        var orders by mutableStateOf<List<List<String>>>(emptyList())
        setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles, orders = orders) }
        waitDrawn()
        val coast = model.unitAnchor("stp/nc")!!
        pinchTo(vp, 3f, rest = true, at = coast)

        // LegalOrders sends base provinces for support. Explicit coast tokens define the same
        // preview positions as the fleet and the entered move.
        fun paint(shown: List<List<String>>): Set<Pair<Int, Int>> {
            runOnIdle { orders = shown }
            waitDrawn()
            val image = onRoot().captureToImage().toPixelMap()
            return coloured(image, Offset(image.width / 2f, image.height / 2f), image.width / 2f, england).toSet()
        }
        val hold = listOf("bar", "Support", "stp", "stp")
        val start = listOf("bar", "Support", "stp", "nwy")
        val arrive = listOf("bar", "Support", "nwy", "stp")
        val arrivedMove = listOf(listOf("nwy", "Move", "stp/nc"))
        val cases = listOf(
            Triple(hold, listOf("bar", "Support", "stp/nc", "stp/nc"), emptyList()),
            Triple(start, listOf("bar", "Support", "stp/nc", "nwy"), emptyList()),
            Triple(arrive, listOf("bar", "Support", "nwy", "stp/nc"), arrivedMove),
        )
        val misses = cases.mapNotNull { (actual, expected, moves) ->
            val rendered = paint(moves + listOf(actual))
            val coastRender = paint(moves + listOf(expected))
            assertTrue((coastRender - paint(moves)).size > 30, "missing reference mark for $expected")
            val difference = (rendered - coastRender).size + (coastRender - rendered).size
            "${actual.joinToString(" ")} differs at $difference pixels".takeIf { difference != 0 }
        }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    /**
     * VAL-BUILD-001 (dislodged disc): the pink disc beside the attacker keeps its screen offset
     * relative to the token mid-pinch and does not snap on finger-up.
     */
    @Test
    fun theDislodgedDiscKeepsItsScreenOffsetMidPinch() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        // Only the attacker (England at den) and the dislodged German army on its pink disc: no
        // other piece or mark is near, so the red pixels belong to the disc alone.
        val board = ShippedMap.start.copy(
            units = listOf(UnitDto("den", "England", "Army")),
            dislodged = listOf(DislodgedDto("den", "Germany", "Army", "swe")),
        )
        setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles) }
        waitDrawn()
        val density = TestScreen.PHONE.density.density
        val dir = model.dislodgedDirection("den")
        val log = StringBuilder()
        val misses = mutableListOf<String>()
        for ((zoom, rest) in steps) {
            pinchTo(vp, zoom, rest)
            val shot = onRoot().captureToImage().toPixelMap()
            val view = vp.current()
            val tokenScreen = PieceSizes.TOKEN_DP * density * zoom.pow(PieceSizes.GROWTH)
            val attacker = anchorOnScreen("den", view)
            val disc = coloured(shot, attacker, tokenScreen * 2.5f, DislodgedColor)
            assertTrue(disc.size > 30, "no dislodged disc at ${zoom}x: ${disc.size} px")
            // The offset along the dislodged direction (the disc's ink edge is symmetric, so the
            // red centre sits at the shift; a perpendicular error would mean a wrong place).
            val v = centre(disc) - attacker
            val offset = v.x * dir.x + v.y * dir.y
            val want = tokenScreen * PieceSizes.DISLODGED_SHIFT
            log.append("${zoom}x ${if (rest) "rest" else "mid-pinch"}: disc offset ${"%.1f".format(offset)} px, want ${"%.1f".format(want)}\n")
            if (abs(offset - want) > 0.05f * want + 1f) misses += "disc offset at ${zoom}x ${if (rest) "rest" else "mid-pinch"}: $offset want $want"
        }
        println(log)
        assertTrue(misses.isEmpty(), "dislodged disc offsets off: $misses")
    }

    /**
     * VAL-BUILD-001 (dislodged touch node): the accessibility box of the dislodged unit follows
     * the drawn disc mid-pinch (its placement reads the live zoom), so a tap lands on the disc
     * the player sees, not on the settled-zoom place.
     */
    @Test
    fun theDislodgedTouchNodeFollowsTheLiveZoom() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        val board = ShippedMap.start.copy(
            units = listOf(UnitDto("den", "England", "Army")),
            dislodged = listOf(DislodgedDto("den", "Germany", "Army", "swe")),
        )
        setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles) }
        waitDrawn()
        val density = TestScreen.PHONE.density.density
        val log = StringBuilder()
        val misses = mutableListOf<String>()
        for ((zoom, rest) in steps) {
            pinchTo(vp, zoom, rest)
            val view = vp.current()
            val token = tokenContentPx(PieceSizes.TOKEN_DP * density, zoom)
            // dislodgedCenter is in content pixels; the content box scales by zoom and shifts by
            // the offset, and the map sits at the root origin in this test.
            val want = view.mapToView(0f, 0f) + dislodgedCenter(model, "den", view.fitScale, token)!! * zoom
            val node = onNodeWithTag("unit-dislodged:den", useUnmergedTree = true).fetchSemanticsNode()
            val got = node.boundsInRoot.center
            log.append("${zoom}x ${if (rest) "rest" else "mid-pinch"}: node centre $got want $want\n")
            if ((got - want).getDistance() > 2f) misses += "touch node at ${zoom}x ${if (rest) "rest" else "mid-pinch"}: $got want $want"
        }
        println(log)
        assertTrue(misses.isEmpty(), "dislodged touch node off: $misses")
    }

    /**
     * VAL-BUILD-001 (turn layer): a pinch while a turn animation plays keeps the dislodged disc's
     * screen offset beside the attacker. The timeline caches its boards, so the disc position must
     * not bake the zoom: the shift is applied with the live zoom while drawing. The f-dislodge
     * fixture dislodges the German army at den (attacker swe); after the dislodge step the disc is
     * parked, and a pinch must not move it off the 0.72-token offset (the regression baked the
     * first-sampled zoom into the cached board, leaving the disc ~1.5 tokens away after a pinch).
     */
    @Test
    fun theTurnLayerDislodgedDiscKeepsItsScreenOffsetMidPinch() = runAt(TestScreen.PHONE) {
        val before = CoreJson.decodeFromString(GameHandleDto.serializer(), Scenarios.read("f-dislodge.load.json")).state
        val advance = CoreJson.decodeFromString(AdvanceDto.serializer(), Scenarios.advance("f-dislodge"))
        val vp = MapViewport(model.width, model.height)
        // Parked after the dislodge step (motion 2000 ms + dislodge 450 ms), at full alpha before
        // the force-disband fade begins.
        val frozen = 2450
        setContent {
            MapView(model, before, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles, animReports = advance.phases, animFrozenMs = frozen)
        }
        waitDrawn()
        val density = TestScreen.PHONE.density.density
        val dir = model.dislodgedDirection("den")
        val log = StringBuilder()
        val misses = mutableListOf<String>()
        for ((zoom, rest) in steps) {
            pinchTo(vp, zoom, rest, model.unitAnchor("den")!!)
            val shot = onRoot().captureToImage().toPixelMap()
            val view = vp.current()
            val tokenScreen = PieceSizes.TOKEN_DP * density * zoom.pow(PieceSizes.GROWTH)
            val attacker = anchorOnScreen("den", view)
            // Tight tolerance so the attacker's blue token (which carries a red component) is not
            // counted. The disc's bounding-box centre is the disc centre even where the attacker
            // token overlaps one side (a pixel centroid would be biased toward the free side).
            val disc = coloured(shot, attacker, tokenScreen * 2.5f, DislodgedColor, tol = 0.06f)
            assertTrue(disc.size > 30, "no dislodged disc in the turn layer at ${zoom}x: ${disc.size} px")
            val (dw, dh) = box(disc)
            val minX = disc.minOf { it.first }; val minY = disc.minOf { it.second }
            val discCentre = Offset(minX + dw / 2f, minY + dh / 2f)
            val v = discCentre - attacker
            val offset = v.x * dir.x + v.y * dir.y
            val want = tokenScreen * PieceSizes.DISLODGED_SHIFT
            log.append("${zoom}x ${if (rest) "rest" else "mid-pinch"}: turn disc offset ${"%.1f".format(offset)} px, want ${"%.1f".format(want)}\n")
            if (abs(offset - want) > 0.05f * want + 1f) misses += "turn disc offset at ${zoom}x ${if (rest) "rest" else "mid-pinch"}: $offset want $want"
        }
        println(log)
        assertTrue(misses.isEmpty(), "turn-layer dislodged disc offsets off: $misses")
    }
}
