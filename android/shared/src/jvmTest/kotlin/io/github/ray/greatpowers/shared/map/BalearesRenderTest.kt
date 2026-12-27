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
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import org.jetbrains.compose.resources.decodeToImageBitmap
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Baleares (Ancient Mediterranean) and the Canary Islands (WWII) on the shipped tiles at high
 * zoom: each owned empty dot, the fleet's badge at the token's bottom-left, no duplicate free dot
 * once that dot is clear of the token and badge, and the centre inside the painted island selected
 * from the raw source anchor ([MapModel.paintOutline], not the hit outline). The real screenshots go
 * to `build/baleares/` before the assertions: empty.png/occupied.png and
 * wwii-empty.png/wwii-occupied.png.
 */
@OptIn(ExperimentalTestApi::class)
class BalearesRenderTest {
    private val model = AmBotGame.model
    private val owner = "Carthage"
    private val human = "Rome"
    private val mallorca = Offset(895f, 960f)
    private val canaries = Offset(296.6f, 2891.5f)
    private val out = File("build/baleares").apply { mkdirs() }
    private val pxPerDp = TestScreen.PHONE.density.density
    private val tiles: suspend (TileKey) -> ImageBitmap = { key ->
        File("src/commonMain/composeResources/" + TilePlanner.tilePath(model.mapId, key)).readBytes().decodeToImageBitmap()
    }

    private fun ComposeUiTest.waitDrawn() {
        waitUntil(timeoutMillis = 30_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitForIdle()
    }

    /** A settled frame with the map drawn and the names faded in, as both images and pixels. */
    private fun ComposeUiTest.settledShot(): Pair<ImageBitmap, PixelMap> {
        waitForIdle()
        waitDrawn()
        Thread.sleep(300)
        waitDrawn()
        val image = onRoot().captureToImage()
        return image to image.toPixelMap()
    }

    private fun near(a: Color, b: Color, tol: Float = 0.08f) =
        abs(a.red - b.red) < tol && abs(a.green - b.green) < tol && abs(a.blue - b.blue) < tol

    private fun PixelMap.at(p: Offset): Color = this[p.x.toInt().coerceIn(0, width - 1), p.y.toInt().coerceIn(0, height - 1)]

    private fun around(c: Offset, r: Float, n: Int = 8) = (0 until n).map { k ->
        val t = 2.0 * PI * k / n
        c + Offset(cos(t).toFloat() * r, sin(t).toFloat() * r)
    }

    /** An empty centre's dot as drawScMark draws it: white centre (0.26 R), owner fill (0.76 R), ink edge (R). */
    private fun PixelMap.emptyDotAt(c: Offset, dot: Float, owner: Color): Boolean {
        val centre = near(at(c), Color.White)
        val fill = around(c, 0.5f * dot).count { near(at(it), owner) } >= 6
        val ink = around(c, 0.88f * dot).count { near(at(it), MapInk) } >= 6
        return centre && fill && ink
    }

    /** The badge on a token at a centre (as ScSignMapTest): white centre, owner fill (0.76 m), paper/own edge outside m. */
    private fun PixelMap.badgeAt(c: Offset, dot: Float, owner: Color, own: Boolean): Boolean {
        val m = dot * PieceSizes.BADGE_MARK
        val centre = near(at(c), Color.White)
        val fill = around(c, 0.5f * m).count { near(at(it), owner) } >= 6
        val edge = around(c, 1.1f * m).count { near(at(it), if (own) Color.White else MapPaper, 0.06f) } >= 6
        return centre && fill && edge
    }

    private fun IntArray.containsPoint(p: Offset): Boolean {
        val n = size / 2
        var inside = false
        for (i in 0 until n) {
            val j = (i + 1) % n
            val x1 = this[2 * i].toFloat(); val y1 = this[2 * i + 1].toFloat()
            val x2 = this[2 * j].toFloat(); val y2 = this[2 * j + 1].toFloat()
            if ((y1 > p.y) != (y2 > p.y) && p.x < x1 + (p.y - y1) * (x2 - x1) / (y2 - y1)) inside = !inside
        }
        return inside
    }

    private fun rawSc(mapId: String, province: String): Offset {
        val raw = MapJsonCodec.decode(File(ShippedMap.dir, "$mapId/map.json").readText(), placement = null)
        return raw.anchors.sc.getValue(province).let { Offset(it[0], it[1]) }
    }

    private fun IntArray.boundaryDistance(p: Offset): Float {
        var best = Float.MAX_VALUE
        val n = size / 2
        for (i in 0 until n) {
            val j = (i + 1) % n
            val ax = this[2 * i].toFloat(); val ay = this[2 * i + 1].toFloat()
            val bx = this[2 * j].toFloat(); val by = this[2 * j + 1].toFloat()
            val dx = bx - ax; val dy = by - ay
            val len = dx * dx + dy * dy
            val t = if (len == 0f) 0f else (((p.x - ax) * dx + (p.y - ay) * dy) / len).coerceIn(0f, 1f)
            best = minOf(best, hypot(p.x - ax - t * dx, p.y - ay - t * dy))
        }
        return best
    }

    private fun List<IntArray>.islandFor(source: Offset): IntArray? =
        firstOrNull { it.containsPoint(source) } ?: minByOrNull { it.boundaryDistance(source) }

    @Test
    fun balearesCentreAndFleetBadgeAreOnMallorca() = runAt(TestScreen.PHONE) {
        val emptyBoard = AmBotGame.start.copy(
            human = human,
            units = emptyList(),
            dislodged = emptyList(),
            supplyCenters = mapOf("bal" to owner),
            control = mapOf("bal" to owner),
        )
        val occupiedBoard = emptyBoard.copy(units = listOf(UnitDto("bal", owner, "Fleet")))
        var board by mutableStateOf<StateDto>(emptyBoard)
        val vp = MapViewport(model.width, model.height)
        setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = tiles) }
        waitDrawn()
        // The viewport caps zoom at MapViewport.MAX_ZOOM; use that fixed farthest zoom.
        val zoom = MapViewport.MAX_ZOOM
        runOnIdle {
            val s = vp.fitScale * zoom
            vp.moveTo(zoom, TestScreen.PHONE.size.width / 2f - mallorca.x * s, TestScreen.PHONE.size.height / 2f - mallorca.y * s)
            vp.settle()
        }
        val (emptyImage, emptyShot) = settledShot()
        ImageIO.write(emptyImage.toAwtImage(), "png", File(out, "empty.png"))
        board = occupiedBoard
        val (occupiedImage, occupiedShot) = settledShot()
        ImageIO.write(occupiedImage.toAwtImage(), "png", File(out, "occupied.png"))

        val view = vp.current()
        val grow = view.zoom.pow(PieceSizes.GROWTH)
        val token = PieceSizes.TOKEN_DP * pxPerDp * grow
        val dot = PieceSizes.MARK_DP * pxPerDp * grow
        val ownerColour = model.powerColors.getValue(owner)
        val own = owner == human
        val centre = model.scAnchors().getValue("bal")
        val centreScreen = view.mapToView(centre.x, centre.y)
        val tokenScreen = model.unitAnchor("bal")!!.let { view.mapToView(it.x, it.y) }
        val badgeScreen = scBadgeCentre(tokenScreen, token)

        assertTrue(emptyShot.emptyDotAt(centreScreen, dot, ownerColour), "no empty bal centre dot at $centreScreen")
        assertTrue(occupiedShot.badgeAt(badgeScreen, dot, ownerColour, own), "no occupied bal fleet badge at $badgeScreen")
        val badgeOuter = scBadgeRadius(dot, own)
        val distinct = (centreScreen - tokenScreen).getDistance() > token * 0.56f + 1f &&
            (centreScreen - badgeScreen).getDistance() > badgeOuter + 1f
        if (distinct) {
            assertFalse(occupiedShot.emptyDotAt(centreScreen, dot, ownerColour), "occupied bal still draws a free dot at $centreScreen")
        }

        val islands = assertNotNull(model.paintOutline("bal"), "bal has no paintPath")
        val source = rawSc("ancientmediterranean", "bal")
        val island = assertNotNull(islands.islandFor(source), "bal paintPath has no island near its source $source")
        val xs = (0 until island.size / 2).map { island[2 * it].toFloat() }
        val ys = (0 until island.size / 2).map { island[2 * it + 1].toFloat() }
        val mid = Offset((xs.min() + xs.max()) / 2f, (ys.min() + ys.max()) / 2f)
        assertTrue(hypot(mid.x - source.x, mid.y - source.y) < 100f, "selected painted bal island is not near its source: $mid vs $source")
        assertTrue(island.containsPoint(centre), "empty bal centre $centre is outside the painted island selected for $source")
    }

    @Test
    fun canariesCentreAndFleetBadgeAreOnTheCanaries() = runAt(TestScreen.PHONE) {
        val wwii = ShippedMap.modelOf("wwii")
        val wwiiOwner = "France"
        val wwiiHuman = "Britain"
        val emptyBoard = ShippedMap.start.copy(
            variant = wwii.mapId,
            human = wwiiHuman,
            units = emptyList(),
            dislodged = emptyList(),
            supplyCenters = mapOf("cis" to wwiiOwner),
            control = mapOf("cis" to wwiiOwner),
        )
        val occupiedBoard = emptyBoard.copy(units = listOf(UnitDto("cis", wwiiOwner, "Fleet")))
        var board by mutableStateOf<StateDto>(emptyBoard)
        val vp = MapViewport(wwii.width, wwii.height)
        val wwiiTiles: suspend (TileKey) -> ImageBitmap = { key ->
            File("src/commonMain/composeResources/" + TilePlanner.tilePath(wwii.mapId, key)).readBytes().decodeToImageBitmap()
        }
        setContent { MapView(wwii, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = wwiiTiles) }
        waitDrawn()
        val zoom = MapViewport.MAX_ZOOM
        runOnIdle {
            val s = vp.fitScale * zoom
            vp.moveTo(zoom, TestScreen.PHONE.size.width / 2f - canaries.x * s, TestScreen.PHONE.size.height / 2f - canaries.y * s)
            vp.settle()
        }
        val (emptyImage, emptyShot) = settledShot()
        ImageIO.write(emptyImage.toAwtImage(), "png", File(out, "wwii-empty.png"))
        board = occupiedBoard
        val (occupiedImage, occupiedShot) = settledShot()
        ImageIO.write(occupiedImage.toAwtImage(), "png", File(out, "wwii-occupied.png"))

        val view = vp.current()
        val grow = view.zoom.pow(PieceSizes.GROWTH)
        val token = PieceSizes.TOKEN_DP * pxPerDp * grow
        val dot = PieceSizes.MARK_DP * pxPerDp * grow
        val ownerColour = wwii.powerColors.getValue(wwiiOwner)
        val own = wwiiOwner == wwiiHuman
        val centre = wwii.scAnchors().getValue("cis")
        val centreScreen = view.mapToView(centre.x, centre.y)
        val tokenScreen = wwii.unitAnchor("cis")!!.let { view.mapToView(it.x, it.y) }
        val badgeScreen = scBadgeCentre(tokenScreen, token)

        assertTrue(emptyShot.emptyDotAt(centreScreen, dot, ownerColour), "no empty cis centre dot at $centreScreen")
        assertTrue(occupiedShot.badgeAt(badgeScreen, dot, ownerColour, own), "no occupied cis fleet badge at $badgeScreen")
        val badgeOuter = scBadgeRadius(dot, own)
        val distinct = (centreScreen - tokenScreen).getDistance() > token * 0.56f + 1f &&
            (centreScreen - badgeScreen).getDistance() > badgeOuter + 1f
        if (distinct) {
            assertFalse(occupiedShot.emptyDotAt(centreScreen, dot, ownerColour), "occupied cis still draws a free dot at $centreScreen")
        }

        val islands = assertNotNull(wwii.paintOutline("cis"), "cis has no paintPath")
        val source = rawSc("wwii", "cis")
        val island = assertNotNull(islands.islandFor(source), "cis paintPath has no island near its source $source")
        assertFalse(island.containsPoint(source), "original cis source $source is inside the selected painted island")
        assertTrue(island.containsPoint(centre), "empty cis centre $centre is outside the Canary Island painted fill selected for $source")
        assertTrue(island.boundaryDistance(centre) > 0f, "empty cis centre $centre has no clearance inside the selected painted island")
    }
}
