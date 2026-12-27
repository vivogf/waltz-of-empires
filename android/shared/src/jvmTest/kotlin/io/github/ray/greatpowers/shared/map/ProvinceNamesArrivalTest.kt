package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The province names take up to a second on a slow phone. A user who zooms in before they are
 * ready keeps a live map, and the names then fade in all together, not pop in or come in parts.
 */
@OptIn(ExperimentalTestApi::class)
class ProvinceNamesArrivalTest {
    private val blankTiles: suspend (TileKey) -> ImageBitmap = { ImageBitmap(512, 512) }

    @AfterTest
    fun openGate() {
        ProvinceNamesGate.before = null
    }

    private fun channels(p: androidx.compose.ui.graphics.PixelMap): FloatArray {
        val out = FloatArray(p.width * p.height * 3)
        for (y in 0 until p.height) for (x in 0 until p.width) {
            val c = p[x, y]
            val i = (y * p.width + x) * 3
            out[i] = c.red
            out[i + 1] = c.green
            out[i + 2] = c.blue
        }
        return out
    }

    @Test
    fun namesThatArriveAfterAPinchFadeInWhole() = checkNamesArrivalAt(4f)

    @Test
    fun namesThatArriveAtMaximumManualZoomFadeInWhole() = checkNamesArrivalAt(MapViewport.MAX_MANUAL_ZOOM)

    private fun checkNamesArrivalAt(expectedZoom: Float) = runComposeUiTest {
        NameLayoutCache.clear()
        val gate = CountDownLatch(1)
        val held = CountDownLatch(1)
        ProvinceNamesGate.before = {
            held.countDown()
            gate.await(30, TimeUnit.SECONDS)
        }
        setContent { MapView(ShippedMap.model, ShippedMap.start, Modifier.size(900.dp, 450.dp), tileLoader = blankTiles) }
        // waitUntil runs frames: the names start only once a layout pass has given the map its size.
        waitUntil(timeoutMillis = 30_000) { held.count == 0L }
        val map = onNodeWithTag(MAP_TAG)
        fun pending() = map.fetchSemanticsNode().config[MapTilesPendingKey]
        // Everything but the held province names is in; the map still answers a pinch.
        waitUntil(timeoutMillis = 30_000) { pending() == 1 }
        map.performTouchInput {
            val c = center
            val start = Offset(30f, 0f)
            val end = start * expectedZoom
            pinch(c - start, c - end, c + start, c + end, 300)
        }
        waitForIdle()
        val zoom = map.fetchSemanticsNode().config[MapViewStateKey].zoom
        assertEquals(expectedZoom, zoom, 0.1f, "the pinch zoomed while the names were on the way")
        assertEquals(1, pending())
        val before = map.captureToImage().toPixelMap()

        mainClock.autoAdvance = false
        gate.countDown()
        // Step frames until the names are in, then through their fade.
        val frames = mutableListOf<FloatArray>()
        val deadline = System.currentTimeMillis() + 30_000
        while (pending() != 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(5)
            mainClock.advanceTimeByFrame()
        }
        assertEquals(0, pending(), "the names never arrived")
        repeat(20) {
            val p = map.captureToImage().toPixelMap()
            frames += channels(p)
            mainClock.advanceTimeByFrame()
        }
        val first = channels(before)
        val last = frames.last()
        // Summed colour change: a name at half alpha counts half.
        fun changed(a: FloatArray, b: FloatArray): Float {
            var sum = 0f
            for (i in a.indices) sum += abs(a[i] - b[i])
            return sum
        }
        val total = changed(first, last)
        assertTrue(total > 1000f, "no names drawn at ${expectedZoom}×: colour change $total")
        // Share of the final change still to come, per frame: from about 1 down to 0, step by step.
        val left = frames.map { changed(it, last).toFloat() / total }
        println("names fade, share left per frame: ${left.joinToString { "%.2f".format(it) }}")
        val steps = left.zipWithNext().count { (a, b) -> b < a - 0.01f }
        assertTrue(steps >= 5, "the names popped in: $left")
        assertTrue(left.first() > 0.5f, "the first frame with names already shows most of them: $left")
        assertTrue(left.zipWithNext().all { (a, b) -> b <= a + 0.01f }, "the fade went back: $left")
        assertEquals(0f, left.last())
    }
}
