package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TileSeamCheckTest {
    private fun casing(x: Float, borderX: Float, armOnLeft: Boolean, detail: Boolean = false): Path? {
        val fit = 0.5f
        val density = 3f
        val zoom = 4f
        val size = 1024
        val radius = (RESULT_LINE_WIDTH.value / 2f + 0.75f) * density / zoom
        assertEquals(1.5f, radius)
        assertEquals(4.5f, BorderTiles.strokeMapPx(BorderKind.Power, fit, 0, density) * fit / 2f)
        assertEquals(1.125f, BorderTiles.strokeMapPx(BorderKind.Power, fit, 3, density) * fit / 2f)
        val tile = BorderTiles.window(Rect(400f, 270f, 401f, 271f), size, size, 3).keys().single()
        assertEquals(384f, OverlayTiles.contentRect(tile).left)
        val full = BorderTiles.baseKeys(size, size).toSet() +
            BorderTiles.window(Rect(0f, 0f, 1024f, 1024f), size, size, 3).keys()
        val ready = if (detail) full else full - tile
        val shares = BorderTiles.shares(zoom)
        val plan = BorderTiles.plan(ready, shares, Rect(374f, 280f, 400f, 300f), size, size)
        assertTrue(plan.any { BorderTiles.indexOf(it.key.level) == 3 })
        if (!detail) assertTrue(plan.any { BorderTiles.indexOf(it.key.level) == 0 && it.clip?.left == 384f })
        // One arm is vertical. Place the other arm away from the tested boundary.
        val dir = Offset(if (armOnLeft) 0.6f else -0.6f, 1f) / sqrt(1.36f)
        val head = ResultHead(Offset(x, 296f), dir, 7.5f, open = true)
        val sx = borderX / fit
        val line = intArrayOf(sx.toInt(), 530, sx.toInt(), 630)
        val chunk = BorderChunk(Rect(sx, 530f, sx, 630f), listOf(line), Path())
        val border = BorderPaths(mapOf(BorderKind.Power to List(BorderBuckets.UPPER.size) { listOf(chunk) }))
        return failedMoveCasingPathForTiles(head, fit, border, ready, shares, size, size, density, radius)
    }

    @Test fun inkReachesTheVisibleFallback() {
        assertNotNull(casing(383.5f, 388f, true), "Arm ends at 385. Visible fallback starts at 384.")
    }

    @Test fun fallbackEndsOutsideItsClip() {
        assertNull(casing(384.25f, 378.5f, false), "Fallback ink ends at 383, clip starts at 384.")
    }

    @Test fun armExtendsBeyondOnePixelOfTilePadding() {
        // The centreline is farther than 1 px from the tile, but the arm reaches 384.25.
        assertNotNull(casing(382.75f, 388f, true))
        assertNull(casing(382.25f, 388f, true))
    }

    @Test fun fullyLoadedDetailIsClear() {
        assertNull(casing(383.5f, 388f, true, true))
        assertNull(casing(384.25f, 378.5f, false, true))
    }

    @Test fun aVisibleWideBorderInsideTheFallbackGetsCasing() {
        assertNotNull(casing(385f, 388f, false))
    }
}
