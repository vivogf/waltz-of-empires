package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every visible part of the map must get overlay pixels (fill, borders, markers, labels, tokens)
 * on every gesture frame: from a ready detail tile, or else from the zoom-1 base tiles.
 */
class OverlayCoverageTest {
    // Classical map on the OPPO A17 in landscape (1612 × 720): fit-screen content 769 × 720 content pixels.
    private fun viewport() = MapViewport(4096, 3835).apply { resize(1612f, 720f) }

    private fun MapViewport.contentSize() = fitWidth.roundToInt() to fitHeight.roundToInt()

    /** The tiles a settled view has in its cache: the base tiles and its detail window. */
    private fun cachedAfterSettle(vp: MapViewport): Set<TileKey> {
        val (w, h) = vp.contentSize()
        return (OverlayTiles.baseKeys(w, h) + OverlayTiles.window(vp, w, h)?.keys().orEmpty()).toSet()
    }

    /** Sample points (content pixels) of the visible map that no drawn tile covers. */
    private fun uncovered(vp: MapViewport, ready: Set<TileKey>): List<Offset> {
        val (w, h) = vp.contentSize()
        val bounds = Rect(0f, 0f, w.toFloat(), h.toFloat())
        val plan = OverlayTiles.plan(ready, OverlayTiles.baseKeys(w, h), OverlayTiles.window(vp, w, h)?.keys().orEmpty())
        assertTrue(plan.all { it.key in ready }, "only ready tiles are drawn")
        val fit = vp.fitScale
        val m = vp.visibleMapRect()
        val visible = Rect(m.left * fit, m.top * fit, m.right * fit, m.bottom * fit).intersect(bounds)
        val n = 48
        val missing = mutableListOf<Offset>()
        for (i in 0 until n) for (j in 0 until n) {
            val p = Offset(visible.left + visible.width * (i + 0.5f) / n, visible.top + visible.height * (j + 0.5f) / n)
            val covered = plan.any { d ->
                OverlayTiles.contentRect(d.key).intersect(bounds).contains(p) && (d.clip?.contains(p) ?: true)
            }
            if (!covered) missing += p
        }
        return missing
    }

    private fun settledAt(zoom: Float): MapViewport = viewport().apply {
        gesture(Offset(560f, 260f), Offset.Zero, zoom)
        settle()
    }

    @Test
    fun zoomOutInProgressFromSettled4xCoversEveryVisibleArea() = checkZoomOutCoverage(4f)

    @Test
    fun zoomOutInProgressFromMaximumManualZoomCoversEveryVisibleArea() =
        checkZoomOutCoverage(MapViewport.MAX_MANUAL_ZOOM)

    private fun checkZoomOutCoverage(zoom: Float) {
        val vp = settledAt(zoom)
        assertEquals(zoom, vp.settled.zoom)
        val ready = cachedAfterSettle(vp)
        // The pinch toward 1× goes on; the fingers have not lifted, so nothing settles.
        for (step in listOf(0.9f, 0.8f, 0.7f, 0.6f, 0.75f, 0.8f, 0.85f, 0.8f)) {
            vp.gesture(Offset(900f, 400f), Offset.Zero, step)
            val (w, h) = vp.contentSize()
            // The detail window stays the one of the settled view during the gesture.
            assertEquals(OverlayTiles.level(zoom), OverlayTiles.window(vp, w, h)?.level)
            val missing = uncovered(vp, ready)
            assertTrue(missing.isEmpty(), "zoom ${vp.zoom}: ${missing.size} visible points without overlay, e.g. ${missing.take(3)}")
        }
        assertTrue(vp.zoom < 1.2f, "the pinch reached ${vp.zoom}")
    }

    @Test
    fun zoomOutWithDetailTilesStillBakingIsCoveredByTheBase() {
        val vp = settledAt(4f)
        val (w, h) = vp.contentSize()
        val ready = OverlayTiles.baseKeys(w, h).toSet()
        vp.gesture(Offset(900f, 400f), Offset.Zero, 0.5f)
        assertTrue(uncovered(vp, ready).isEmpty())
    }

    @Test
    fun panAt4xBeyondTheBakedTilesIsCoveredByTheBase() = checkPanCoverage(4f)

    @Test
    fun panAtMaximumManualZoomBeyondTheBakedTilesIsCoveredByTheBase() =
        checkPanCoverage(MapViewport.MAX_MANUAL_ZOOM)

    private fun checkPanCoverage(zoom: Float) {
        val vp = settledAt(zoom)
        val ready = cachedAfterSettle(vp)
        repeat(4) {
            vp.gesture(Offset(900f, 400f), Offset(-300f, -250f), 1f)
            assertTrue(uncovered(vp, ready).isEmpty(), "pan step $it")
        }
    }

    @Test
    fun zoomInFromSettled1xIsCovered() {
        val vp = viewport()
        val ready = cachedAfterSettle(vp)
        for (step in listOf(1.3f, 1.5f, 1.6f)) {
            vp.gesture(Offset(900f, 400f), Offset.Zero, step)
            assertTrue(uncovered(vp, ready).isEmpty(), "zoom ${vp.zoom}")
        }
    }

    @Test
    fun readyDetailTilesAreNotDrawnOverByTheBase() {
        val vp = settledAt(4f)
        val (w, h) = vp.contentSize()
        val ready = cachedAfterSettle(vp)
        val detail = OverlayTiles.window(vp, w, h)!!.keys()
        val plan = OverlayTiles.plan(ready, OverlayTiles.baseKeys(w, h), detail)
        val baseDraws = plan.filter { it.key.level == OverlayTiles.BASE_LEVEL }
        // No base pixel lands inside a ready detail tile, so no label is drawn twice there.
        for (d in baseDraws) {
            val clip = checkNotNull(d.clip)
            for (k in detail) {
                val r = OverlayTiles.contentRect(k).intersect(clip)
                assertTrue(r.width <= 0f || r.height <= 0f, "base ${d.key} clip $clip overlaps detail $k")
            }
        }
    }
}
