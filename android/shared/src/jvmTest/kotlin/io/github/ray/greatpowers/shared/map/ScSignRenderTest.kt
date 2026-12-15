package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.LayoutDirection
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** One supply-centre sign per centre, as drawn: no ring around a token on a centre (K3 is gone), a badge at its bottom-left. */
@OptIn(ExperimentalTestApi::class)
class ScSignRenderTest {
    private val model = ShippedMap.model
    private val start = ShippedMap.start
    private val blankTiles: suspend (TileKey) -> ImageBitmap = { ImageBitmap(512, 512) }

    private fun near(a: Color, b: Color, tol: Float = 0.08f) =
        abs(a.red - b.red) < tol && abs(a.green - b.green) < tol && abs(a.blue - b.blue) < tol

    /**
     * Around every token of the 1901 start, a circle 0.625 token widths from its centre (where the
     * old ring had its band in the centre owner's colour) is not in that colour. The badge's
     * bottom-left quadrant is left out.
     */
    @Test
    fun theClassicStartDrawsNoRingAroundAnyToken() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        setContent { MapView(model, start, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles) }
        waitUntil(timeoutMillis = 20_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitForIdle()
        val shot = onRoot().captureToImage().toPixelMap()
        val view = vp.current()
        val token = PieceSizes.TOKEN_DP * TestScreen.PHONE.density.density
        val ringed = mutableListOf<String>()
        var checked = 0
        for (u in start.units) {
            val a = model.unitAnchor(u.province)!!
            val c = view.mapToView(a.x, a.y)
            val owner = model.powerColors.getValue(start.supplyCenters.getValue(u.province.substringBefore('/')))
            var hits = 0
            var samples = 0
            for (k in 0 until 32) {
                val t = 2.0 * PI * k / 32
                val dx = cos(t).toFloat()
                val dy = sin(t).toFloat()
                if (dx < 0f && dy > 0f) continue
                val x = (c.x + dx * token * 0.625f).toInt()
                val y = (c.y + dy * token * 0.625f).toInt()
                if (x !in 0 until shot.width || y !in 0 until shot.height) continue
                samples++
                if (near(shot[x, y], owner)) hits++
            }
            if (samples < 16) continue
            checked++
            if (hits > samples * 0.6f) ringed += "${u.province} $hits/$samples"
        }
        assertEquals(22, checked, "every start unit is on screen")
        assertTrue(ringed.isEmpty(), "rings around tokens: $ringed")
    }

    private fun draw(block: DrawScope.() -> Unit): PixelMap {
        val image = ImageBitmap(400, 400)
        CanvasDrawScope().draw(UNIT_DENSITY, LayoutDirection.Ltr, Canvas(image), Size(400f, 400f)) {
            drawRect(Color.White)
            block()
        }
        return image.toPixelMap()
    }

    private fun PixelMap.where(test: (Color) -> Boolean): List<Pair<Int, Int>> {
        val out = mutableListOf<Pair<Int, Int>>()
        for (y in 0 until height) for (x in 0 until width) if (test(this[x, y])) out += x to y
        return out
    }

    /**
     * The badge of a token is the centre's mark in the owner's colour, centred (-0.43, +0.37) token
     * widths from the token centre (y down), on a paper disc of 1.28 radii of the 4-dp mark
     * ([PieceSizes.BADGE_BASE_DP]: the empty dots grew, the badges did not), drawn over the token's
     * bottom-left corner, clear of the colour-blind power mark at the top right.
     */
    @Test
    fun theBadgeIsDrawnAtTheTokensBottomLeftWith128BaseRadii() {
        val owner = Color(0xFFD03030)
        val tokenAt = Offset(200f, 200f)
        val token = 120f
        val r = 14f
        val shot = draw {
            drawUnitToken("Army", tokenAt, token, Color(0xFF2050A0), mark = "cross")
            drawScBadge(scBadgeCentre(tokenAt, token), r, owner)
        }
        val red = shot.where { near(it, owner, 0.03f) }
        assertTrue(red.size > 100, "badge not drawn: ${red.size} px")
        val c = Offset(red.map { it.first }.average().toFloat(), red.map { it.second }.average().toFloat())
        assertEquals(-0.43f, (c.x - tokenAt.x) / token, 0.01f)
        assertEquals(0.37f, (c.y - tokenAt.y) / token, 0.01f)
        // The paper edge reaches 1.28 radii of the 4-dp mark: measured along the row through the badge centre, on white.
        val alone = draw { drawScBadge(Offset(200f, 200f), r, owner) }
        val row = (0 until 400).filter { alone[it, 200] != Color.White }
        assertEquals(2f * 1.28f * r * PieceSizes.BADGE_BASE_DP / PieceSizes.MARK_DP, (row.last() - row.first() + 1).toFloat(), 2f)
        // Clear of the power mark: the badge disc and the mark's disc (top right, 0.3 token widths) do not meet.
        val badge = scBadgeCentre(tokenAt, token)
        val mark = tokenAt + Offset(0.4f * token, -0.4f * token)
        assertTrue((badge - mark).getDistance() > scBadgeRadius(r, own = true) + 0.3f * token)
    }

    /** The human's own centre: a white ring in a dark frame around its mark, no gold anywhere. */
    @Test
    fun theHumansOwnCentreIsAWhiteRingInADarkFrameNotGold() {
        val r = 40f
        val gold = Color(0xFFD9B868)
        for (own in listOf(true, false)) {
            val shot = draw { drawScMark(Offset(200f, 200f), r, Color(0xFFD03030), own) }
            assertTrue(shot.where { near(it, gold, 0.05f) }.isEmpty(), "gold pixels, own = $own")
            if (own) {
                assertTrue(near(shot[(200 + 1.1f * r).toInt(), 200], Color.White, 0.02f), "white ring at 1.1 R")
                assertTrue(near(shot[(200 + 1.29f * r).toInt(), 200], MapInk, 0.05f), "dark frame at 1.29 R")
                assertTrue(near(shot[200, (200 - 1.29f * r).toInt()], MapInk, 0.05f), "dark frame at 1.29 R, top")
            } else {
                assertEquals(Color.White, shot[(200 + 1.1f * r).toInt(), 200], "nothing outside a plain dot")
            }
        }
        // The badge of an own centre carries the same ring.
        val badge = draw { drawScBadge(Offset(200f, 200f), r, Color(0xFFD03030), own = true) }
        assertTrue(near(badge[(200 + 1.1f * PieceSizes.BADGE_MARK * r).toInt(), 200], Color.White, 0.02f))
    }
}
