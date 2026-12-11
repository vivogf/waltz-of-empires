package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The stroke widths in map pixels that show each border kind at its on-screen width (sea 0.8 dp,
 * province 1 dp, power 3 dp) and the live selection outline at 3 dp, at every zoom from the table
 * view (0.9×) to 4×. The border tiles ([BorderTiles]) bake each level with them at its level zoom.
 */
class BorderStrokeTest {
    private val zooms = listOf(0.9f, 1f, 1.5f, 2.2f, 2.65f, 3.1f, 4f)

    // The OPPO (map area 720 px tall, density 2.0) and the emulators (1080 px, density 2.625), classical map.
    private val screens = listOf(720f / 3835f to 2f, 1080f / 3835f to 2.625f)

    private val wantDp = mapOf(BorderKind.Sea to 0.8f, BorderKind.Province to 1f, BorderKind.Power to 3f)

    @Test
    fun everyKindKeepsItsScreenWidthAtEveryZoom() {
        for ((fit, density) in screens) for (zoom in zooms) {
            for ((kind, dp) in wantDp) {
                val screen = BorderStrokes.mapPx(BorderStrokes.width(kind), fit, zoom, density) * fit * zoom
                assertEquals(dp * density, screen, 0.01f, "$kind at ${zoom}x, density $density")
            }
            val outline = BorderStrokes.mapPx(BorderStrokes.SELECTION, fit, zoom, density) * fit * zoom
            assertEquals(3f * density, outline, 0.01f, "selection outline at ${zoom}x, density $density")
        }
    }

    @Test
    fun widthsAreTheOnesTheTilesUsedToBake() {
        assertEquals(0.8.dp, BorderStrokes.width(BorderKind.Sea))
        assertEquals(1.dp, BorderStrokes.width(BorderKind.Province))
        assertEquals(3.dp, BorderStrokes.width(BorderKind.Power))
    }

    @Test
    fun strokeFollowsTheLiveZoomBeforeTheGestureSettles() {
        val vp = MapViewport(4096, 3835, table = true).apply { resize(1612f, 720f) }
        val density = 2f
        // A pinch in three steps, the fingers never lifted: 0.9 -> 1.35 -> 2.43 -> 3.57.
        for (step in listOf(1.5f, 1.8f, 1.47f)) {
            vp.gesture(Offset(800f, 360f), Offset.Zero, step)
            assertNotEquals(vp.settled.zoom, vp.zoom, "the gesture has not settled")
            for (w in listOf(BorderStrokes.SEA, BorderStrokes.PROVINCE, BorderStrokes.POWER, BorderStrokes.SELECTION)) {
                val live = BorderStrokes.mapPx(w, vp, density) * vp.fitScale * vp.zoom
                assertEquals(w.value * density, live, 0.01f, "$w at live zoom ${vp.zoom} (settled ${vp.settled.zoom})")
            }
        }
        assertTrue(vp.zoom > 3.5f, "the pinch reached ${vp.zoom}")
    }

    @Test
    fun bucketsGoFromCoarseToFineAcrossTheZoomRange() {
        assertEquals(0, BorderBuckets.bucketFor(MapViewport.TABLE_MIN_ZOOM))
        assertEquals(0, BorderBuckets.bucketFor(1.6f))
        assertEquals(1, BorderBuckets.bucketFor(1.61f))
        assertEquals(1, BorderBuckets.bucketFor(2.6f))
        assertEquals(2, BorderBuckets.bucketFor(2.61f))
        assertEquals(2, BorderBuckets.bucketFor(MapViewport.MAX_ZOOM))
        assertEquals(MapViewport.TABLE_MIN_ZOOM, BorderBuckets.lowestZoom(0))
        val fit = 720f / 3835f
        for (b in BorderBuckets.UPPER.indices) {
            // Within half a screen pixel at the bucket's highest zoom, so at every zoom it serves.
            assertEquals(0.5f, BorderBuckets.tolerance(b, fit) * fit * BorderBuckets.UPPER[b], 1e-4f)
            if (b > 0) {
                assertEquals(BorderBuckets.UPPER[b - 1], BorderBuckets.lowestZoom(b))
                assertTrue(BorderBuckets.tolerance(b, fit) < BorderBuckets.tolerance(b - 1, fit))
            }
        }
    }
}
