package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MapStampsTest {
    private val red = Color(0xFFD03030)
    private val keys = listOf(
        StampKey(StampKind.Mark),
        StampKey(StampKind.Mark, red),
        StampKey(StampKind.Mark, red, own = true),
        StampKey(StampKind.Badge),
        StampKey(StampKind.Badge, red),
        StampKey(StampKind.Badge, red, own = true),
        StampKey(StampKind.Token, red),
        StampKey(StampKind.Token, red, fleet = true),
        StampKey(StampKind.Token, red, mark = "cross"),
    )

    private fun draw(block: DrawScope.() -> Unit): ImageBitmap {
        val image = ImageBitmap(120, 120)
        CanvasDrawScope().draw(UNIT_DENSITY, LayoutDirection.Ltr, Canvas(image), Size(120f, 120f)) {
            drawRect(Color.White)
            block()
        }
        return image
    }

    /** The vector piece of [k] with a unit radius of [unit] at the middle of the 120 px image. */
    private fun DrawScope.vector(k: StampKey, unit: Float) {
        val c = Offset(60f, 60f)
        when (k.kind) {
            StampKind.Token -> drawUnitToken(if (k.fleet) "Fleet" else "Army", c, 2f * unit, k.fill!!, k.mark)
            StampKind.Mark -> drawScMark(c, unit, k.fill, k.own)
            StampKind.Badge -> drawScBadge(c, unit, k.fill, k.own)
        }
    }

    private fun assertLooksLikeVector(stamps: MapStamps, k: StampKey, unit: Float) {
        val stamp = draw { assertTrue(stamps.draw(this, k, Offset(60f, 60f), unit)) }.toPixelMap()
        val vector = draw { vector(k, unit) }.toPixelMap()
        var differ = 0
        var inked = 0
        for (y in 0 until 120) for (x in 0 until 120) {
            val a = stamp[x, y]
            val b = vector[x, y]
            if (b != Color.White) inked++
            if (abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue) > 0.3f) differ++
        }
        assertTrue(inked > 50, "$k: the vector piece draws nothing")
        // Only antialiased edge pixels may differ.
        assertTrue(differ < 120 * 120 / 50, "$k: $differ pixels differ")
    }

    @Test
    fun aStampLooksLikeTheVectorPiece() {
        val stamps = MapStamps.bake(keys, 40f)
        // Drawn half the baked size, as at a lower zoom; compare with the vector piece of that size.
        for (k in keys) assertLooksLikeVector(stamps, k, 20f)
    }

    @Test
    fun theOwnRingFitsInItsStampCell() {
        // Drawn at the baked size: an own centre's ring (the widest piece, on a badge) cut by its cell would lose its outer edge.
        val stamps = MapStamps.bake(keys, 30f)
        for (k in keys.filter { it.own }) assertLooksLikeVector(stamps, k, 30f)
    }

    @Test
    fun everyStampOfAMapLooksLikeItsVectorPiece() {
        // More stamps than one row holds: every cell of the grid is found again.
        val all = stampKeys(ShippedMap.model, emptyMap())
        assertTrue(all.size > MapStamps.COLUMNS, "${all.size} stamps")
        val stamps = MapStamps.bake(all, 20f)
        for (k in all) assertLooksLikeVector(stamps, k, 20f)
    }

    @Test
    fun aMapBakesADotAndABadgeForEveryOwnerWithAndWithoutTheOwnRing() {
        val all = stampKeys(ShippedMap.model, emptyMap()).toSet()
        for (c in ShippedMap.model.powerColors.values) for (own in listOf(false, true)) {
            assertTrue(StampKey(StampKind.Mark, c, own = own) in all)
            assertTrue(StampKey(StampKind.Badge, c, own = own) in all)
        }
        assertTrue(StampKey(StampKind.Mark) in all)
        assertTrue(StampKey(StampKind.Badge) in all)
    }

    @Test
    fun aKeyThatWasNotBakedIsNotDrawn() {
        val stamps = MapStamps.bake(keys, 40f)
        val other = StampKey(StampKind.Token, Color.Blue, fleet = true)
        assertFalse(stamps.has(other))
        val image = draw { assertFalse(stamps.draw(this, other, Offset(60f, 60f), 20f)) }.toPixelMap()
        assertEquals(Color.White, image[60, 60])
    }
}
