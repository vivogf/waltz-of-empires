package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OverlayTilesTest {
    // OPPO A17 in landscape: fit-screen content 769 × 720 content pixels.
    private val w = 769
    private val h = 720

    @Test
    fun gridGrowsWithZoomAndNoTileExceeds512() {
        assertEquals(2 to 2, OverlayTiles.grid(w, h, OverlayTiles.BASE_LEVEL))
        val l4 = OverlayTiles.level(4f)
        assertEquals(4000, l4)
        assertEquals(7 to 6, OverlayTiles.grid(w, h, l4))
        for (level in listOf(1000, 1300, 1650, 2000, 2730, 4000)) {
            val (cols, rows) = OverlayTiles.grid(w, h, level)
            var area = 0L
            for (y in 0 until rows) for (x in 0 until cols) {
                val (tw, th) = OverlayTiles.tileSize(w, h, level, x, y)
                assertTrue(tw in 1..512 && th in 1..512, "level $level tile $x,$y is ${tw}x$th")
                area += tw.toLong() * th
            }
            val z = OverlayTiles.zoomOf(level)
            assertEquals(kotlin.math.ceil(w * z).toLong() * kotlin.math.ceil(h * z).toLong(), area, "level $level covers the content exactly")
        }
    }

    @Test
    fun windowCoversTheVisibleRectOnly() {
        // At 4× the 1612 × 720 screen shows 403 × 180 content pixels; one tile spans 128 content pixels.
        val win = OverlayTiles.window(Rect(300f, 200f, 703f, 380f), w, h, 4000)
        assertEquals(TileWindow(OverlayTiles.STYLE, 4000, 2, 1, 5, 2), win)
        assertEquals(OverlayTiles.baseKeys(w, h).size, 4)
        // A rect ending on a tile edge does not pull in the next column.
        assertEquals(0, OverlayTiles.window(Rect(0f, 0f, 256f, 10f), w, h, 2000).x1)
    }

    @Test
    fun bakePutsContentAtItsZoomedPixel() {
        val key = TileKey(OverlayTiles.STYLE, 2000, 1, 0)
        // Content point (300, 100) at 2× is pixel (600, 200), i.e. (88, 200) in column 1.
        val image = OverlayTiles.bake(key, w, h, Density(1f)) { zoom ->
            assertEquals(2f, zoom)
            drawRect(Color.Red, topLeft = Offset(300f, 100f), size = Size(1f, 1f))
        }
        assertEquals(512 to 512, image.width to image.height)
        val px = image.toPixelMap()
        assertEquals(Color.Red, px[88, 200])
        assertEquals(Color.Red, px[89, 201])
        assertEquals(0f, px[90, 200].alpha)
        assertEquals(0f, px[87, 200].alpha)
        // Bottom edge tile of the 2× grid is shorter: 1440 − 2 × 512 = 416 px; right edge: 1538 − 3 × 512 = 2 px.
        assertEquals(512 to 416, OverlayTiles.tileSize(w, h, 2000, 0, 2))
        assertEquals(2 to 512, OverlayTiles.tileSize(w, h, 2000, 3, 0))
    }

    /**
     * VAL-BORD-008: the overlay tiles carry the fills and the colour-blind patterns but no border
     * ink; the border tiles ([BorderTiles]) carry the borders. (Coast lines are in the A/B map tiles.)
     */
    @Test
    fun bakedTilesCarryFillsAndPatternsButNoBorders() {
        val model = ShippedMap.model
        val fit = h.toFloat() / model.height
        val cw = (model.width * fit).roundToInt()
        val density = Density(2f)
        fun bake(c: OverlayContent, key: TileKey) = OverlayTiles.bake(key, cw, h, density) { z -> drawOverlay(c, fit, z) }.toPixelMap()

        /** The base-level pixel of map point [p]. */
        fun pixel(c: OverlayContent, p: Offset): Color {
            val x = p.x * fit
            val y = p.y * fit
            val key = TileKey(OverlayTiles.STYLE, OverlayTiles.BASE_LEVEL, (x / OverlayTiles.TILE).toInt(), (y / OverlayTiles.TILE).toInt())
            return bake(c, key)[(x - key.x * OverlayTiles.TILE).toInt(), (y - key.y * OverlayTiles.TILE).toInt()]
        }

        // No territory control means no fills: any pixel drawn would be border ink.
        val bare = overlayContent(model, emptyMap(), emptyMap())
        for (key in OverlayTiles.baseKeys(cw, h)) {
            val px = bake(bare, key)
            var inked = 0
            for (y in 0 until px.height) for (x in 0 until px.width) if (px[x, y].alpha > 0f) inked++
            assertEquals(0, inked, "tile $key has $inked pixels of border ink")
        }
        // At the start, water has no fill: the middle of a sea border shows nothing.
        val start = overlayContent(model, ShippedMap.start.control, emptyMap())
        for ((a, b) in listOf("bal" to "bot", "nth" to "hel", "adr" to "ion")) {
            val s = model.geometry.sharedBorder(a, b).maxBy { kotlin.math.hypot((it[2] - it[0]).toFloat(), (it[3] - it[1]).toFloat()) }
            val mid = Offset((s[0] + s[2]) / 2f, (s[1] + s[3]) / 2f)
            assertEquals(0f, pixel(start, mid).alpha, "sea border $a|$b is inked in the tile")
        }
        // The fills stay: Berlin in the German colour at the fill alpha.
        val ber = pixel(start, model.unitAnchor("ber")!!)
        val german = model.powerColors.getValue("Germany")
        assertEquals(0.35f, ber.alpha, 0.02f)
        assertEquals(german.red, ber.red, 0.03f)
        assertEquals(german.green, ber.green, 0.03f)
        assertEquals(german.blue, ber.blue, 0.03f)
        // So do the colour-blind patterns: their lines change pixels inside German land.
        val patterned = overlayContent(model, ShippedMap.start.control, model.powerPatterns)
        val around = (-12..12 step 3).flatMap { dx -> (-12..12 step 3).map { dy -> model.unitAnchor("mun")!! + Offset(dx / fit, dy / fit) } }
        val changed = around.count { pixel(patterned, it) != pixel(start, it) }
        assertTrue(changed >= 5, "colour-blind pattern lines changed only $changed of ${around.size} pixels in Munich")
    }
}
