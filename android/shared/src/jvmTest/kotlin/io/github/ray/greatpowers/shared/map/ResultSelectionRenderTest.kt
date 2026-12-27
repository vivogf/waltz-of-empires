package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.geometry.Rect
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import org.jetbrains.compose.resources.decodeToImageBitmap
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.orders.baseOf
import io.github.ray.greatpowers.shared.ui.resultFocus
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A picked order on the rendered turn results (android.md §3): the test game's Fall 1904 over
 * Venice and the Balkans with real tiles. With Tyrolia's move into Venice picked, its line and
 * Trieste's support keep their full ink and every other line fades towards the bare map; with no
 * pick every line is drawn in full. Sampled on the lines' quiet stretches, away from any other
 * line, against the same view without results. The PNGs go to `build/result-selection/`.
 */
@OptIn(ExperimentalTestApi::class)
class ResultSelectionRenderTest {
    private val model = ShippedMap.model
    private val out = File("build/result-selection").apply { mkdirs() }

    private val tiles: suspend (TileKey) -> ImageBitmap = { key ->
        File("src/commonMain/composeResources/" + TilePlanner.tilePath(model.mapId, key)).readBytes().decodeToImageBitmap()
    }

    private fun ComposeUiTest.waitDrawn() {
        waitUntil(timeoutMillis = 30_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitForIdle()
        Thread.sleep(300)
        waitUntil(timeoutMillis = 30_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitForIdle()
    }

    private fun PixelMap.diff(a: PixelMap, at: Offset): Float {
        val p = this[at.x.toInt(), at.y.toInt()]
        val q = a[at.x.toInt(), at.y.toInt()]
        return abs(p.red - q.red) + abs(p.green - q.green) + abs(p.blue - q.blue)
    }

    // At the largest text size, the Caribbean Sea fits on one line in the band
    // between the score button and the report. West Belgica needs the narrow
    // column next to the Channel. Measure the actual translated text in both.
    @Test
    fun caribbeanSeaFitsBetweenTheScoreAndReport() = runAt(TestScreen.SHORT, "ru", 1.3f) {
        val pill = resultNameSize("southamerica4", "cse")
        val band = 178f - 96f
        assertTrue(pill.height <= band, "The name crosses the Caracas move: $pill")
    }

    @Test
    fun westBelgicaLeavesRoomForTheChannel() = runAt(TestScreen.SHORT, "ru", 1.3f) {
        val pill = resultNameSize("northseawars", "wbe")
        val column = TestScreen.SHORT.size.width - 1051f
        assertTrue(pill.width <= column, "The name crosses the supported move: $pill")
    }

    private fun ComposeUiTest.resultNameSize(variant: String, province: String): Size {
        val map = ShippedMap.modelOf(MapAssets.mapIdFor(variant))
        val screen = TestScreen.SHORT.size
        val vp = MapViewport(map.width, map.height).apply { resize(screen.width, screen.height) }
        setContent {
            ResultEndNames(
                map, ResultFocus(0, setOf(0), province, province), emptyList(),
                rememberMapLabels(map), vp, PieceSizes.TOKEN_DP * density.density,
            )
        }
        return onNodeWithTag("result-name:$province", useUnmergedTree = true).fetchSemanticsNode().size.toSize()
    }

    @Test
    fun aVisibleAncientMediterraneanProvinceKeepsItsPillInsideTheViewport() = runAt(TestScreen.SHORT) {
        val model = AmBotGame.model
        val province = "sah"
        val anchor = model.unitAnchor(province)!!
        val screen = TestScreen.SHORT.size
        val zoom = 2.5f
        val vp = MapViewport(model.width, model.height).apply {
            resize(screen.width, screen.height)
            val scale = fitScale * zoom
            moveTo(zoom, 15f - anchor.x * scale, screen.height / 2 - anchor.y * scale)
        }
        val at = vp.current().mapToView(anchor.x, anchor.y)
        assertTrue(at.x in 0f..20f, "the selected province should be near the left edge: $at")
        setContent {
            ResultEndNames(
                model, ResultFocus(0, setOf(0), province, province), emptyList(),
                MapLabelTexts(mapOf(province to "Sahara"), emptyMap()), vp,
                PieceSizes.TOKEN_DP * density.density,
            )
        }
        val node = onNodeWithTag("result-name:$province", useUnmergedTree = true).fetchSemanticsNode()
        val pill = Rect(node.positionInRoot, node.size.toSize())
        assertTrue(pill.left >= 0f && pill.right <= screen.width, "the name is cut at the map edge: $pill")
    }

    @Test
    fun aPickKeepsItsLinesAndDimsTheRest() = runAt(TestScreen.PHONE) {
        val layer = F1904.layer
        val tyr = layer.marks.indexOfFirst { it.order == listOf("tyr", "Move", "ven") }
        assertTrue(tyr >= 0)
        val picked = ResultFocus(tyr, linkedResults(layer.marks, tyr), "tyr", "ven")
        assertTrue(picked.linked.size == 2, "Tyrolia's move and Trieste's support: ${picked.linked}")
        var shown by mutableStateOf<ResultsLayer?>(null)
        var focus by mutableStateOf<ResultFocus?>(null)
        val vp = MapViewport(model.width, model.height)
        setContent { MapView(model, F1904.state, Modifier.fillMaxSize(), viewport = vp, tileLoader = tiles, results = shown, resultFocus = focus) }
        waitDrawn()
        val scale = 0.62f
        runOnIdle {
            vp.moveTo(scale / vp.fitScale, 800f - 1950f * scale, 360f - 2850f * scale)
            vp.settle()
        }
        waitDrawn()
        fun shot(name: String): PixelMap {
            waitDrawn()
            val image = onRoot().captureToImage()
            ImageIO.write(image.toAwtImage(), "png", File(out, "$name.png"))
            return image.toPixelMap()
        }
        val bare = shot("bare")
        runOnIdle { shown = layer }
        val all = shot("no-pick")
        runOnIdle { focus = picked }
        val dimmed = shot("tyr-ven-picked")

        // Each line's quiet stretch: a point at a quarter to two thirds of it, far from every other line.
        val view = vp.current()
        val density = TestScreen.PHONE.density.density
        val shapes = plannedResults(model, layer, view.fitScale, view.zoom, PieceSizes.TOKEN_DP * density, RESULT_LINE_WIDTH.value * density, F1904.state.human)
        val token = tokenContentPx(PieceSizes.TOKEN_DP * density, view.zoom)
        fun screen(p: Offset) = Offset(view.offsetX, view.offsetY) + p * view.zoom
        var kept = 0
        var faded = 0
        for (s in shapes) {
            val pts = s.points
            if (pts.size < 2) continue
            for (share in listOf(0.35f, 0.5f, 0.25f, 0.65f)) {
                val p = along(pts, share)
                val clear = shapes.filter { it !== s }.all { o -> distanceToLine(p, o.points) > token * 1.2f } &&
                    layer.units.none { u -> model.unitAnchor(u.province)?.let { (it * view.fitScale - p).getDistance() < token } == true } &&
                    shapes.all { o -> listOfNotNull(o.cross, o.head?.tip).all { (it - p).getDistance() > token * 1.5f } }
                val at = screen(p)
                // The name pills under the picked order's ends cover what lies there.
                val nearName = listOf("tyr", "ven").any { n -> model.unitAnchor(n)!!.let { (view.mapToView(it.x, it.y) - at).getDistance() < 90f } }
                if (!clear || nearName || at.x !in 4f..1596f || at.y !in 4f..716f) continue
                val ink = all.diff(bare, at)
                if (ink < 0.3f) continue // the sample missed the line's ink (a dash gap)
                val left = dimmed.diff(bare, at)
                if (s.index in picked.linked) {
                    assertTrue(abs(left - ink) < 0.1f, "picked line ${layer.marks[s.index].order} changed at $at: $ink -> $left")
                    kept++
                } else {
                    assertTrue(left < ink * 0.45f, "other line ${layer.marks[s.index].order} not dimmed at $at: $ink -> $left")
                    faded++
                }
                break
            }
        }
        assertTrue(kept >= 1 && faded >= 3, "samples: kept $kept, faded $faded")
    }

    /**
     * The name pills of a pick give way to the map's own names: drawn in full below the zoom where
     * the map's names start to fade in, gone once they are fully in. Over Venice, the pills'
     * pixels against the same view with no pick.
     */
    @Test
    fun thePillsFadeAsTheMapNamesFadeIn() = runAt(TestScreen.PHONE) {
        val picked = ResultFocus(0, setOf(0), "tyr", "ven")
        var focus by mutableStateOf<ResultFocus?>(null)
        val vp = MapViewport(model.width, model.height)
        setContent { MapView(model, F1904.state, Modifier.fillMaxSize(), viewport = vp, tileLoader = tiles, resultFocus = focus) }
        waitDrawn()
        val ven = model.unitAnchor("ven")!!
        fun inkAt(zoom: Float): Float {
            runOnIdle {
                vp.moveTo(zoom, 800f - ven.x * vp.fitScale * zoom, 360f - ven.y * vp.fitScale * zoom)
                vp.settle()
                focus = null
            }
            waitDrawn()
            val bare = onRoot().captureToImage().toPixelMap()
            runOnIdle { focus = picked }
            waitDrawn()
            val shot = onRoot().captureToImage()
            ImageIO.write(shot.toAwtImage(), "png", File(out, "pills-at-$zoom.png"))
            val px = shot.toPixelMap()
            val pill = onNodeWithTag("result-name:ven", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            var sum = 0f
            var n = 0
            for (y in pill.top.toInt() + 2 until pill.bottom.toInt() - 2) for (x in pill.left.toInt() + 2 until pill.right.toInt() - 2) {
                if (x !in 0 until px.width || y !in 0 until px.height) continue
                sum += px.diff(bare, Offset(x.toFloat(), y.toFloat()))
                n++
            }
            assertTrue(n > 100, "the pill is off screen at $zoom: $pill")
            return sum / n
        }
        val full = inkAt(3f)
        val gone = inkAt(4f)
        assertTrue(full > 0.5f, "no pill at 3×: $full")
        assertTrue(gone < 0.02f, "the pill still shows at 4×: $gone")
    }

    /**
     * A pick dims the signs of the other orders as it dims their lines: the change rings (around
     * a dot or a badge), the destroyed units and the built units' silhouettes. Each sign's ink
     * against the same board without the results, in a box around it clear of every line and of
     * the pick's name pills: under the pick an unlinked sign keeps under 60 % of it, a linked one
     * all of it. Fall 1904 (Greece destroyed; its Retreat part rings the centres under units) and
     * Winter 1901 (the builds).
     */
    @Test
    fun aPickDimsTheOtherSignsToo() = runAt(TestScreen.PHONE) {
        data class Case(val turn: HistoryTurn, val pick: (ResultsLayer) -> Int)
        val cases = listOf(
            Case(F1904) { l -> l.marks.indexOfFirst { it.order == listOf("tyr", "Move", "ven") } },
            Case(HistoryTurn(PhaseDto(1904, "Fall", "Movement"), part = 1)) { 0 },
            Case(HistoryTurn(PhaseDto(1901, "Fall", "Movement"), part = 2)) { l -> l.marks.indexOfFirst { it.order.getOrNull(1) == "Build" } },
        )
        var board by mutableStateOf(F1904.state)
        var shown by mutableStateOf<ResultsLayer?>(null)
        var focus by mutableStateOf<ResultFocus?>(null)
        val vp = MapViewport(model.width, model.height)
        setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = { ImageBitmap(512, 512) }, results = shown, resultFocus = focus) }
        waitDrawn()
        val density = TestScreen.PHONE.density.density
        val checked = mutableMapOf("ring" to 0, "destroyed" to 0, "build" to 0)
        val off = mutableListOf<String>()
        for ((turn, pickOf) in cases) {
            val layer = turn.layer
            val pick = pickOf(layer)
            assertTrue(pick >= 0)
            val marks = layer.marks
            val linked = linkedResults(marks, pick)
            val ends = resultTarget(marks[pick].order).let { listOf(baseOf(marks[pick].order[0]), it) }
            val named = linked.flatMapTo(HashSet()) { resultFocus(marks[it].order) }
            val picked = ResultFocus(pick, linked, marks[pick].order[0], ends[1])
            runOnIdle {
                board = turn.state.copy(units = layer.units, dislodged = layer.retreating, supplyCenters = layer.centres)
                shown = null
                focus = null
                vp.moveTo(1.4f, 800f - model.width * vp.fitScale * 1.4f * 0.62f, 360f - model.height * vp.fitScale * 1.4f * 0.6f)
                vp.settle()
            }
            waitDrawn()
            val bare = onRoot().captureToImage().toPixelMap()
            runOnIdle { shown = layer }
            waitDrawn()
            val all = onRoot().captureToImage().toPixelMap()
            runOnIdle { focus = picked }
            waitDrawn()
            val image = onRoot().captureToImage()
            ImageIO.write(image.toAwtImage(), "png", File(out, "signs-${turn.view.report.phase.type}-picked.png"))
            val dimmed = image.toPixelMap()
            val view = vp.current()
            val token = PieceSizes.TOKEN_DP * density * view.zoom.pow(PieceSizes.GROWTH)
            val shapes = plannedResults(model, layer, view.fitScale, view.zoom, PieceSizes.TOKEN_DP * density, RESULT_LINE_WIDTH.value * density, turn.state.human)
            fun screen(p: Offset) = Offset(view.offsetX, view.offsetY) + p * view.zoom
            // Each sign: its kind, its province, its middle on screen.
            val signs = mutableListOf<Triple<String, String, Offset>>()
            for (c in layer.centreChanges) {
                val at = layer.units.firstOrNull { baseOf(it.province) == c.province }?.let { model.unitAnchor(it.province) } ?: model.scAnchors()[c.province] ?: continue
                signs += Triple("ring", c.province, view.mapToView(at.x, at.y))
            }
            plannedDestroyed(model, layer, view.fitScale, view.zoom, PieceSizes.TOKEN_DP * density, RESULT_LINE_WIDTH.value * density, turn.state.human)
                .forEach { (u, at) -> signs += Triple("destroyed", baseOf(u.province), screen(at)) }
            marks.filter { it.order.getOrNull(1) == "Build" && !it.failed }.forEach { m ->
                val at = model.unitAnchor(m.order[0])!!
                signs += Triple("build", baseOf(m.order[0]), view.mapToView(at.x, at.y))
            }
            val r = token * 1.1f
            for ((kind, province, at) in signs) {
                if (at.x - r < 0f || at.y - r < 0f || at.x + r >= 1600f || at.y + r >= 720f) continue
                val nearLine = shapes.any { s -> distanceToLine((at - Offset(view.offsetX, view.offsetY)) / view.zoom, s.points) * view.zoom < r + token * 0.3f }
                val nearPill = ends.any { e -> model.unitAnchor(e)?.let { (view.mapToView(it.x, it.y) - at).getDistance() < 150f } == true }
                if (nearLine || nearPill) continue
                var ink = 0f
                var left = 0f
                for (y in (at.y - r).toInt()..(at.y + r).toInt()) for (x in (at.x - r).toInt()..(at.x + r).toInt()) {
                    val p = Offset(x.toFloat(), y.toFloat())
                    ink += all.diff(bare, p)
                    left += dimmed.diff(bare, p)
                }
                if (ink < 5f) continue
                checked[kind] = checked.getValue(kind) + 1
                if (province in named) {
                    if (abs(left - ink) > ink * 0.1f) off += "linked $kind in $province changed: $ink -> $left"
                } else if (left > ink * 0.6f) off += "$kind in $province not dimmed: $ink -> $left"
            }
        }
        assertTrue(off.isEmpty(), off.joinToString("\n"))
        assertTrue(checked.values.all { it >= 1 }, "signs checked: $checked")
    }

    /**
     * At 1× (the whole map), for every order of the busy Fall 1904: the two name pills of the
     * pick lie at least [PILLS_APART] apart.
     */
    @Test
    fun thePillsOfEveryPickLieApartAtTheWholeMap() = runAt(TestScreen.PHONE, "ru") {
        val layer = F1904.layer
        val marks = layer.marks
        var focus by mutableStateOf<ResultFocus?>(null)
        val vp = MapViewport(model.width, model.height)
        setContent { MapView(model, F1904.state, Modifier.fillMaxSize(), viewport = vp, tileLoader = { ImageBitmap(512, 512) }, results = layer, resultFocus = focus) }
        waitDrawn()
        runOnIdle { vp.moveTo(1f, 800f - model.width * vp.fitScale / 2f, 360f - model.height * vp.fitScale / 2f); vp.settle() }
        waitDrawn()
        val gap = PILLS_APART * TestScreen.PHONE.density.density
        val close = ArrayList<String>()
        for (i in marks.indices) {
            val f = ResultFocus(i, linkedResults(marks, i), marks[i].order[0], resultTarget(marks[i].order))
            runOnIdle { focus = f }
            waitForIdle()
            val ends = listOf(f.start, f.target).map { baseOf(it) }.distinct()
            if (ends.size < 2) continue
            val (a, b) = ends.map { onNodeWithTag("result-name:$it", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot }
            if (a.inflate(gap).overlaps(b)) close += "${marks[i].order}: $a and $b"
        }
        assertTrue(close.isEmpty(), "${close.size} of ${marks.size} picks with pills closer than $gap px at 1×:\n" + close.joinToString("\n"))
    }

    /**
     * The open ring that ends a failed support or convoy on the line it served fades with its
     * order: with Tyrolia's move picked, each such ring of another order keeps a dimmed share of
     * its ink, neither full nor gone. Sampled on the ring's band, off every line and cross, against
     * the same view without results.
     */
    @Test
    fun aCutSupportsRingFadesWithItsOrder() = runAt(TestScreen.PHONE) {
        val layer = F1904.layer
        val marks = layer.marks
        val tyr = marks.indexOfFirst { it.order == listOf("tyr", "Move", "ven") }
        val picked = ResultFocus(tyr, linkedResults(marks, tyr), "tyr", "ven")
        var shown by mutableStateOf<ResultsLayer?>(null)
        var focus by mutableStateOf<ResultFocus?>(null)
        val vp = MapViewport(model.width, model.height)
        setContent { MapView(model, F1904.state, Modifier.fillMaxSize(), viewport = vp, tileLoader = { ImageBitmap(512, 512) }, results = shown, resultFocus = focus) }
        waitDrawn()
        val density = TestScreen.PHONE.density.density
        val w = RESULT_LINE_WIDTH.value * density
        val edge = 0.75f * density
        val zoom = 2.5f
        val rings = plannedResults(model, layer, vp.fitScale, zoom, PieceSizes.TOKEN_DP * density, w, F1904.state.human)
            .filter { it.failed && !it.unused && it.join != null && it.index !in picked.linked && it.kind in setOf(ResultKind.SupportMove, ResultKind.Convoy) }
        assertTrue(rings.isNotEmpty())
        val weighed = mutableListOf<String>()
        val off = mutableListOf<String>()
        for (ring in rings) {
            val join0 = ring.join!!
            runOnIdle {
                shown = null
                focus = null
                vp.moveTo(zoom, 800f - join0.x * zoom, 360f - join0.y * zoom)
                vp.settle()
            }
            waitDrawn()
            val bare = onRoot().captureToImage().toPixelMap()
            runOnIdle { shown = layer }
            waitDrawn()
            val all = onRoot().captureToImage().toPixelMap()
            runOnIdle { focus = picked }
            waitDrawn()
            val dimmed = onRoot().captureToImage().toPixelMap()
            val view = vp.current()
            val shapes = plannedResults(model, layer, view.fitScale, view.zoom, PieceSizes.TOKEN_DP * density, w, F1904.state.human)
            fun screen(p: Offset) = Offset(view.offsetX, view.offsetY) + p * view.zoom
            val join = screen(shapes.single { it.index == ring.index }.join!!)
            val lines = shapes.map { s -> s.points.map(::screen) }
            val crosses = shapes.mapNotNull { s -> s.cross?.let(::screen) }
            // The ring: radius 1.1 line widths (an own order's line is 1.4 wide), its stroke 0.7
            // wide with an edge each side.
            val lw = if (marks[ring.index].own) w * 1.4f else w
            val band = lw * 0.35f + edge
            var ink = 0f
            var left = 0f
            for (y in (join.y - 2f * lw).toInt()..(join.y + 2f * lw).toInt()) for (x in (join.x - 2f * lw).toInt()..(join.x + 2f * lw).toInt()) {
                val p = Offset(x + 0.5f, y + 0.5f)
                if (p.x !in 0f..1599f || p.y !in 0f..719f) continue
                if (abs((p - join).getDistance() - lw * 1.1f) > band) continue
                if (lines.any { distanceToLine(p, it) < w * 1.4f * 0.5f + edge + 1f }) continue
                if (crosses.any { (it - p).getDistance() < w * (CROSS_ARM + 1.5f) }) continue
                ink += all.diff(bare, p)
                left += dimmed.diff(bare, p)
            }
            val name = "${marks[ring.index].order}"
            println("RING $name at $join: ink $ink, left $left, share ${left / ink}")
            // A ring under a cross or a piece leaves too little to weigh.
            if (ink < 3f) continue
            weighed += name
            val share = left / ink
            if (share !in 0.1f..0.6f) off += "the ring of $name under the pick keeps $share of its ink"
        }
        assertTrue(off.isEmpty(), off.joinToString("\n"))
        assertTrue(weighed.isNotEmpty(), "no ring weighed")
    }

    private fun along(pts: List<Offset>, share: Float): Offset {
        var left = pts.zipWithNext { a, b -> (b - a).getDistance() }.sum() * share
        for ((a, b) in pts.zipWithNext()) {
            val l = (b - a).getDistance()
            if (l >= left && l > 0f) return a + (b - a) * (left / l)
            left -= l
        }
        return pts.last()
    }
}
