package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import org.jetbrains.compose.resources.decodeToImageBitmap
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The turn results of the test game's Fall 1904 on the rendered classic map, with its real
 * tiles: the Balkans and Venice at one scale on the phone screen. The PNGs go to
 * `build/result-arrows/` for review. The destroyed Turkish army of Greece is a grey token with a
 * diagonal stroke; a cut support has its red cross; a bounced move's head is open.
 */
@OptIn(ExperimentalTestApi::class)
class ResultArrowsRenderTest {
    private val model = ShippedMap.model
    private val out = File("build/result-arrows").apply { mkdirs() }

    private val tiles: suspend (TileKey) -> ImageBitmap = { key ->
        File("src/commonMain/composeResources/" + TilePlanner.tilePath(model.mapId, key)).readBytes().decodeToImageBitmap()
    }

    private fun ComposeUiTest.waitDrawn() {
        waitUntil(timeoutMillis = 30_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitForIdle()
    }

    /** Screen pixels per map pixel of the shots, and the map point at the screen centre. */
    private val scale = 0.62f
    private val centre = Offset(2120f, 2880f)

    @Test
    fun balkansFall1904() = runAt(TestScreen.PHONE) {
        val f = F1904.view
        val layer = F1904.layer
        var results by mutableStateOf(layer)
        val vp = MapViewport(model.width, model.height)
        setContent { MapView(model, F1904.state, Modifier.fillMaxSize(), viewport = vp, tileLoader = tiles, results = results) }
        waitDrawn()
        runOnIdle {
            val zoom = scale / vp.fitScale
            vp.moveTo(zoom, 800f - centre.x * scale, 360f - centre.y * scale)
            vp.settle()
        }
        waitDrawn()
        Thread.sleep(300)
        waitDrawn()
        val shot = onRoot().captureToImage()
        ImageIO.write(shot.toAwtImage(), "png", File(out, "balkans-f1904.png"))
        assertTrue(f.report.phase.season == "Fall")

        // The Turkish army of Greece, dislodged by Albania and disbanded: grey, struck through, clear of Albania's army in Greece.
        val px = shot.toPixelMap()
        val view = vp.current()
        val density = TestScreen.PHONE.density.density
        val token = PieceSizes.TOKEN_DP * density * view.zoom.pow(PieceSizes.GROWTH)
        val planned = tokenContentPx(PieceSizes.TOKEN_DP * density, planZoom(view.zoom)) / view.fitScale
        val plannedW = 2.5f * density / planZoom(view.zoom) / view.fitScale
        val gre = destroyedPlaces(model, layer, 1f, planned, plannedW).single().second
        val at = view.mapToView(gre.x, gre.y)
        var grey = 0
        val r = (token * 0.45f).toInt()
        for (y in -r..r) for (x in -r..r) {
            val p = px[(at.x + x).toInt(), (at.y + y).toInt()]
            if (abs(p.red - DestroyedGrey.red) < 0.05f && abs(p.green - DestroyedGrey.green) < 0.05f && abs(p.blue - DestroyedGrey.blue) < 0.05f) grey++
        }
        assertTrue(grey > token * token * 0.06f, "no grey token at Greece: $grey px")
        // The stroke runs from the top right to the bottom left over the token, in ink.
        val ink = listOf(-0.3f, -0.15f, 0.15f, 0.3f).count { t ->
            val p = px[(at.x - t * token).toInt(), (at.y + t * token).toInt()]
            p.red + p.green + p.blue < 1.0f
        }
        assertTrue(ink >= 3, "no diagonal stroke over the grey token: $ink of 4 samples dark")

        // The lines as drawn: planned at the view's zoom step, in map pixels.
        val zq = planZoom(view.zoom)
        val k0 = 1f / view.fitScale
        val shapes = planResults(model, layer, 1f, tokenContentPx(PieceSizes.TOKEN_DP * density, zq) * k0, 2.5f * density / zq * k0)
        fun shape(vararg o: String) = shapes.single { layer.marks[it.index].order == o.toList() }
        fun screen(p: Offset) = view.mapToView(p.x, p.y)
        // Sample the map under the marks for the failed moves and the hollow support ring.
        runOnIdle { results = layer.copy(marks = emptyList()) }
        waitDrawn()
        val bare = onRoot().captureToImage().toPixelMap()
        runOnIdle { results = layer }
        waitDrawn()
        fun reddish(p: Offset): Boolean = px[p.x.toInt(), p.y.toInt()].let { c -> c.red - maxOf(c.green, c.blue) > 0.25f }
        // Bulgaria's cut support: its red cross on the dashed line.
        val cut = screen(shape("bul", "Support", "gre", "ser").cross!!)
        assertTrue(reddish(cut), "no red cross at the cut support: ${px[cut.x.toInt(), cut.y.toInt()]}")
        // The hollow ring blends the supporter's colour over the served move.
        val support = shape("bul", "Support", "gre", "ser")
        val joinAt = support.join!!
        val servedShape = shape("gre", "Move", "ser")
        val served = servedShape.points
        val supportColour = resultLineColour(model, layer.marks[support.index], support.kind)
        val supportFaded = supportColour.copy(alpha = if (support.failed) 0.6f else supportColour.alpha)
        val supportUnder = model.markUnderlay(supportColour).let { it.copy(alpha = it.alpha * supportFaded.alpha) }
        val servedColour = resultLineColour(model, layer.marks[servedShape.index], servedShape.kind)
        val servedFaded = servedColour.copy(alpha = if (servedShape.failed) 0.6f else servedColour.alpha)
        val servedUnder = model.markUnderlay(servedColour).let { it.copy(alpha = it.alpha * servedFaded.alpha) }
        fun isRingInk(p: Offset): Boolean {
            val x = p.x.toInt()
            val y = p.y.toInt()
            val background = bare[x, y]
            val actual = px[x, y]
            val servedInk = servedFaded.compositeOver(servedUnder.compositeOver(background))
            val expected = supportFaded.compositeOver(supportUnder.compositeOver(servedInk))
            val distance = abs(actual.red - expected.red) + abs(actual.green - expected.green) + abs(actual.blue - expected.blue)
            val fromMap = abs(actual.red - background.red) + abs(actual.green - background.green) + abs(actual.blue - background.blue)
            return distance < 0.24f && distance < fromMap && fromMap > 0.12f
        }
        val near = served.indices.minBy { (served[it] - joinAt).getDistance() }
        val along = (served[minOf(near + 1, served.lastIndex)] - served[maxOf(near - 1, 0)]).let { it / it.getDistance() }
        for (side in listOf(1f, -1f)) {
            val p = screen(joinAt + along * (2.5f * density / zq * k0 * 1.1f * side))
            assertTrue(isRingInk(p), "no hollow ring of the supporter's power colour ($supportColour) over the move at the cut support's join: ${px[p.x.toInt(), p.y.toInt()]}")
        }
        // Apulia's bounce into Venice: an open head, the map showing inside the chevron beside its line.
        val apulia = shape("apu", "Move", "ven")
        val head = apulia.head!!
        assertTrue(head.open)
        val tip = screen(head.tip)
        val back = screen(head.tip - head.direction * head.length)
        val dir = (tip - back) / (tip - back).getDistance()
        val n = Offset(-dir.y, dir.x)
        val length = (tip - back).getDistance()
        // Nine tenths of the head back from its tip, halfway between the line's edge and an arm's.
        val half = (2.5f / 2f + 0.75f) * density
        val inner = (length * 0.6f * 0.9f - half / 0.857f + half) / 2f
        val probe = tip - dir * (length * 0.9f)
        // bare was captured above, before the ring checks, at this same view.
        val colour = resultLineColour(model, layer.marks[apulia.index], apulia.kind)
        val fadedColour = colour.copy(alpha = 0.6f)
        val darkEdge = model.markUnderlay(colour).let { it.copy(alpha = it.alpha * fadedColour.alpha) }
        fun isMoveInk(p: Offset): Boolean {
            val x = p.x.toInt()
            val y = p.y.toInt()
            val background = bare[x, y]
            val actual = px[x, y]
            // A failed move's centre pixel carries more of the power colour than its edge or the map.
            val expected = fadedColour.compositeOver(darkEdge.compositeOver(background))
            val distance = abs(actual.red - expected.red) + abs(actual.green - expected.green) + abs(actual.blue - expected.blue)
            val fromMap = abs(actual.red - background.red) + abs(actual.green - background.green) + abs(actual.blue - background.blue)
            return distance < 0.24f && distance < fromMap && fromMap > 0.12f
        }
        assertTrue(isMoveInk(probe), "the sample misses the power colour of Apulia's move")
        for (side in listOf(1f, -1f)) {
            val p = probe + n * (inner * side)
            assertFalse(isMoveInk(p), "the head of Apulia's move is filled at $p: ${px[p.x.toInt(), p.y.toInt()]}")
        }
        runOnIdle { results = layer }

        // Venice close up, at the closest zoom.
        runOnIdle {
            val s = vp.fitScale * MapViewport.MAX_ZOOM
            vp.moveTo(MapViewport.MAX_ZOOM, 800f - 1700f * s, 360f - 2820f * s)
            vp.settle()
        }
        waitDrawn()
        Thread.sleep(300)
        waitDrawn()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, "venice-f1904.png"))
    }

    /**
     * A short failed move gets a smaller cross ([ResultShape.crossSize]), and the map draws it
     * that small: Constantinople's bounce into Bulgaria in Fall 1901 at the phone's farthest zoom.
     * Sampled against the same board without the results, on the cross's diagonal that runs
     * farthest from its line: the results change the map inside the small cross's reach and
     * leave it as it was out to where a full cross would reach.
     */
    @Test
    fun aSmallCrossIsDrawnSmall() = runAt(TestScreen.PHONE) {
        val layer = HistoryTurn(PhaseDto(1901, "Fall", "Movement"), 0).layer
        val board = HistoryTurn(PhaseDto(1901, "Fall", "Movement"), 0).state
        var results by mutableStateOf<ResultsLayer?>(layer)
        val vp = MapViewport(model.width, model.height)
        val blank: suspend (TileKey) -> ImageBitmap = { ImageBitmap(512, 512) }
        setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blank, results = results) }
        waitDrawn()
        val density = TestScreen.PHONE.density.density
        val zoom = MapViewport.MIN_ZOOM
        val zq = planZoom(zoom)
        val k = 1f / vp.fitScale
        val shape = planResults(model, layer, 1f, tokenContentPx(PieceSizes.TOKEN_DP * density, zq) * k, 2.5f * density / zq * k)
            .single { layer.marks[it.index].order == listOf("con", "Move", "bul") }
        val cross = assertNotNull(shape.cross)
        assertTrue(shape.crossSize <= 0.6f, "con-bul has a full cross at zoom $zoom: ${shape.crossSize}")
        runOnIdle {
            val s = vp.fitScale * zoom
            vp.moveTo(zoom, 800f - cross.x * s, 360f - cross.y * s)
            vp.settle()
        }
        waitDrawn()
        val with = onRoot().captureToImage().toPixelMap()
        val view = vp.current()
        results = null
        waitDrawn()
        val without = onRoot().captureToImage().toPixelMap()
        fun changed(p: Offset): Boolean {
            val a = with[p.x.toInt(), p.y.toInt()]
            val b = without[p.x.toInt(), p.y.toInt()]
            return abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue) > 0.1f
        }
        val c = view.mapToView(cross.x, cross.y)
        // The line's direction at the cross, and the diagonal of the cross most across it.
        val pts = shape.points
        val i = pts.indices.minBy { (pts[it] - cross).getDistance() }
        val along = pts[minOf(i + 1, pts.lastIndex)] - pts[maxOf(i - 1, 0)]
        val diagonals = listOf(Offset(1f, 1f), Offset(1f, -1f)).map { it / sqrt(2f) }
        val across = diagonals.minBy { abs(it.x * along.x + it.y * along.y) / along.getDistance() }
        // The cross's reach on screen: the arm and half the ink rim (2.1 line widths and 2 edges of 0.3).
        val w = 2.5f * density * zoom / zq
        fun reach(size: Float) = (1.8f * w + 1.35f * w) * size
        val small = reach(shape.crossSize)
        val full = reach(1f)
        assertTrue(full - small > 6f, "the full and the small cross differ by ${full - small} px")
        for (side in listOf(1f, -1f)) {
            assertTrue(changed(c + across * (small * 0.6f * side)), "no cross inside its reach")
            // Antialiasing and whole pixels: 3 px of slack.
            var d = small + 3f
            while (d < full - 1f) {
                assertFalse(changed(c + across * (d * side)), "the cross of con-bul reaches $d px, past its ${small} px at size ${shape.crossSize}")
                d += 1f
            }
        }
    }

    /**
     * The Ancient Mediterranean bot game ([AmBotGame]), the Movement part of every season, with its
     * real tiles: each destroyed unit and each cross in the middle of the phone at the scale of the
     * Balkans shot. A destroyed unit is a grey token with a diagonal stroke, a cross is red. A shot
     * of each season's whole map goes to `build/result-arrows/` for review.
     */
    @Test
    fun ancientMediterraneanDestroyedUnitsAndCrossesAreDrawn() = runAt(TestScreen.PHONE) {
        val model = AmBotGame.model
        val amTiles: suspend (TileKey) -> ImageBitmap = { key ->
            File("src/commonMain/composeResources/" + TilePlanner.tilePath(model.mapId, key)).readBytes().decodeToImageBitmap()
        }
        val vp = MapViewport(model.width, model.height)
        var turn by mutableStateOf(AmBotGame.Turn(AmBotGame.seasons.first()))
        setContent { MapView(model, turn.state, Modifier.fillMaxSize(), viewport = vp, tileLoader = amTiles, results = turn.layer) }
        waitDrawn()
        val density = TestScreen.PHONE.density.density
        val tokenPx = PieceSizes.TOKEN_DP * density
        val widthPx = RESULT_LINE_WIDTH.value * density
        fun look(zoom: Float, at: Offset) {
            runOnIdle {
                val s = vp.fitScale * zoom
                vp.moveTo(zoom, 800f - at.x * s, 360f - at.y * s)
                vp.settle()
            }
            waitDrawn()
            Thread.sleep(300)
            waitDrawn()
        }
        val problems = mutableListOf<String>()
        var destroyed = 0
        var crosses = 0
        for (name in AmBotGame.seasons) {
            turn = AmBotGame.Turn(name)
            look(1f, Offset(model.width / 2f, model.height / 2f))
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, "am-${name.replace(' ', '-')}.png"))
            val zoom = scale / vp.fitScale
            // Where each piece lies, planned at the zoom it is checked at.
            look(zoom, Offset(model.width / 2f, model.height / 2f))
            val first = vp.current()
            val graves = plannedDestroyed(model, turn.layer, first.fitScale, first.zoom, tokenPx, widthPx, AmBotGame.PLAYER).indices
            val crossed = plannedResults(model, turn.layer, first.fitScale, first.zoom, tokenPx, widthPx, AmBotGame.PLAYER).filter { it.cross != null }.map { it.index }
            for (i in graves) {
                val at = plannedDestroyed(model, turn.layer, first.fitScale, first.zoom, tokenPx, widthPx, AmBotGame.PLAYER)[i].second / first.fitScale
                look(zoom, at)
                val view = vp.current()
                val (unit, place) = plannedDestroyed(model, turn.layer, view.fitScale, view.zoom, tokenPx, widthPx, AmBotGame.PLAYER)[i]
                val c = Offset(view.offsetX, view.offsetY) + place * view.zoom
                val px = onRoot().captureToImage().toPixelMap()
                val token = tokenPx * view.zoom.pow(PieceSizes.GROWTH)
                val r = (token * 0.45f).toInt()
                var grey = 0
                for (y in -r..r) for (x in -r..r) {
                    val p = px[(c.x + x).toInt(), (c.y + y).toInt()]
                    if (abs(p.red - DestroyedGrey.red) < 0.05f && abs(p.green - DestroyedGrey.green) < 0.05f && abs(p.blue - DestroyedGrey.blue) < 0.05f) grey++
                }
                val ink = listOf(-0.3f, -0.15f, 0.15f, 0.3f).count { t ->
                    val p = px[(c.x - t * token).toInt(), (c.y + t * token).toInt()]
                    p.red + p.green + p.blue < 1.0f
                }
                destroyed++
                if (grey <= token * token * 0.06f || ink < 3) problems += "$name: destroyed ${unit.province}: $grey grey px, $ink of 4 stroke samples dark"
            }
            for (index in crossed) {
                val at = plannedResults(model, turn.layer, first.fitScale, first.zoom, tokenPx, widthPx, AmBotGame.PLAYER).single { it.index == index }.cross!! / first.fitScale
                look(zoom, at)
                val view = vp.current()
                val cross = plannedResults(model, turn.layer, view.fitScale, view.zoom, tokenPx, widthPx, AmBotGame.PLAYER).single { it.index == index }.cross!!
                val c = Offset(view.offsetX, view.offsetY) + cross * view.zoom
                val p = onRoot().captureToImage().toPixelMap()[c.x.toInt(), c.y.toInt()]
                crosses++
                if (p.red - maxOf(p.green, p.blue) <= 0.25f) problems += "$name: the cross of ${turn.layer.marks[index].order} is not red at $c: $p"
            }
        }
        println("AM ARROWS: $destroyed destroyed units, $crosses crosses, ${problems.size} problems")
        assertTrue(destroyed >= 3 && crosses >= 10, "checked $destroyed destroyed units and $crosses crosses")
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }
}
