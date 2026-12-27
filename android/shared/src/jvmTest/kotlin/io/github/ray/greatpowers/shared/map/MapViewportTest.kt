package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MapViewportTest {
    // Classical map (4096 × 3835) in the landscape map area of emulator-5580 (2400 × 1080):
    // fit-screen is fit-height, the map is ≈ 1153 × 1080 px at zoom 1.
    private fun viewport() = MapViewport(4096, 3835).apply { resize(2400f, 1080f) }

    @Test
    fun fitScreenIsTheSmallerOfTheAxisScales() {
        assertEquals(1080f / 3835f, MapViewport.fitScale(4096, 3835, 2400f, 1080f), 1e-6f)
        // OPPO A17 in landscape: 720 px high, the map is ≈ 769 px wide.
        assertEquals(769f, 4096 * MapViewport.fitScale(4096, 3835, 1612f, 720f), 0.5f)
        // A tall area (or a narrow one left beside a side panel) fits the width instead.
        assertEquals(800f / 4096f, MapViewport.fitScale(4096, 3835, 800f, 1080f), 1e-6f)
        assertEquals(0f, MapViewport.fitScale(4096, 3835, 0f, 1080f))
    }

    @Test
    fun startsAtFitScreenWithTheWholeMapVisibleAndCentred() {
        val v = viewport()
        assertEquals(1f, v.zoom)
        assertEquals(1080f, v.fitHeight, 0.01f)
        assertEquals(1153.5f, v.fitWidth, 0.5f)
        assertEquals((2400f - v.fitWidth) / 2f, v.offsetX, 0.01f)
        assertEquals(0f, v.offsetY, 0.01f)
        val r = v.visibleMapRect()
        assertTrue(r.left <= 0f && r.top <= 0.01f && r.right >= 4096f && r.bottom >= 3834.99f, "whole map visible: $r")
        assertEquals(1f, v.settled.zoom)
    }

    @Test
    fun manualZoomIsClampedTo1And8() {
        val v = viewport()
        repeat(3) { v.gesture(Offset(1200f, 540f), Offset.Zero, 3f) }
        assertEquals(8f, v.zoom)
        repeat(3) { v.gesture(Offset(1200f, 540f), Offset.Zero, 0.2f) }
        assertEquals(1f, v.zoom)
        assertEquals((2400f - v.fitWidth) / 2f, v.offsetX, 0.01f)
        assertEquals(0f, v.offsetY, 0.01f)
    }

    @Test
    fun cameraKeepsExtraZoomOnlyWhenThePlayerChoseIt() {
        val v = viewport()
        val centre = Offset(1200f, 540f)
        v.moveTo(8f, -1500f, -800f)
        assertEquals(4f, v.zoom)
        val at = v.current().viewToMap(centre)
        v.gesture(centre, Offset.Zero, 2f)
        v.settle()
        assertEquals(8f, v.userZoom)
        assertEquals(at, v.current().viewToMap(centre))

        v.glide(9f, v.offsetX, v.offsetY)
        assertEquals(8f, v.zoom)
        v.fitWhole()
        assertEquals(1f, v.userZoom)
        v.moveTo(8f, -1500f, -800f)
        assertEquals(4f, v.zoom)
    }

    @Test
    fun pinchKeepsTheCentroidFixed() {
        val v = viewport()
        v.gesture(Offset(1200f, 540f), Offset.Zero, 3f)
        val c = Offset(1000f, 400f)
        val before = v.current().viewToMap(c)
        v.gesture(c, Offset.Zero, 1.2f)
        val after = v.current().viewToMap(c)
        assertEquals(before.x, after.x, 0.01f)
        assertEquals(before.y, after.y, 0.01f)
    }

    @Test
    fun panIsBoundedPerAxis() {
        for (zoom in listOf(2f, 2.5f, 4f)) {
            val v = viewport()
            v.gesture(Offset(1200f, 540f), Offset.Zero, zoom)
            val drags = listOf(Offset(-20000f, 0f), Offset(20000f, 0f), Offset(0f, -20000f), Offset(0f, 20000f))
            for (d in drags) {
                v.gesture(Offset(1200f, 540f), d, 1f)
                val w = v.fitWidth * v.zoom
                val h = v.fitHeight * v.zoom
                if (w >= 2400f) {
                    assertTrue(v.offsetX <= 0.01f && v.offsetX + w >= 2399.99f, "x band at $zoom after $d: ${v.current()}")
                } else {
                    assertEquals((2400f - w) / 2f, v.offsetX, 0.01f, "narrow map not centred at $zoom after $d")
                }
                // The height already fills the area at zoom 1, so it always covers it.
                assertTrue(v.offsetY <= 0.01f && v.offsetY + h >= 1079.99f, "y band at $zoom after $d: ${v.current()}")
            }
        }
    }

    @Test
    fun narrowMapStaysCentredHorizontally() {
        val v = viewport()
        // At 2× the map is ≈ 2307 px wide, still narrower than 2400.
        v.gesture(Offset(1200f, 540f), Offset(5000f, 0f), 2f)
        assertEquals((2400f - v.fitWidth * 2f) / 2f, v.offsetX, 0.01f)
    }

    @Test
    fun tallAreaFitsTheWidthAndCentresVertically() {
        val v = MapViewport(4096, 3835).apply { resize(800f, 1080f) }
        assertEquals(800f, v.fitWidth, 0.01f)
        assertEquals(0f, v.offsetX, 0.01f)
        assertEquals((1080f - v.fitHeight) / 2f, v.offsetY, 0.01f)
    }

    @Test
    fun resizeKeepsTheMapInsideTheNewArea() {
        val v = viewport()
        v.gesture(Offset(1200f, 540f), Offset(-300f, -200f), 3f)
        // A side panel takes 40% of the width: fit-screen is recomputed for the remaining area.
        v.resize(1440f, 1080f)
        assertEquals(MapViewport.fitScale(4096, 3835, 1440f, 1080f), v.fitScale, 1e-6f)
        val w = v.fitWidth * v.zoom
        assertTrue(v.offsetX <= 0.01f && v.offsetX + w >= 1439.99f, "x band after resize: ${v.current()}")
    }

    @Test
    fun mapToViewMatchesVisibleRect() {
        val v = viewport()
        v.gesture(Offset(900f, 300f), Offset(-100f, 50f), 2.5f)
        v.settle()
        val r = v.visibleMapRect()
        val topLeft = v.settled.mapToView(r.left, r.top)
        assertEquals(0f, topLeft.x, 0.01f)
        assertEquals(0f, topLeft.y, 0.01f)
    }

    // VAL-UI-002: the default view of a game is cover-width (≈ 2.08 × fit on 2400 × 1080)
    // centred on the focus, clamped to the pan bounds; fitWhole returns to zoom 1.
    @Test
    fun defaultViewIsCoverWidthOnTheFocus() {
        assertEquals(0.2816f, MapViewport.fitScale(4096, 3835, 2400f, 1080f), 0.0001f)
        val cover = MapViewport.coverWidthZoom(4096, 3835, 2400f, 1080f)
        assertEquals(2400f / (4096f * 1080f / 3835f), cover, 1e-4f)
        assertEquals(2.08f, cover, 0.01f)
        val focus = Offset(1900f, 1700f)
        val v = MapViewport(4096, 3835, focus).apply { resize(2400f, 1080f) }
        assertEquals(cover, v.zoom, 1e-4f)
        assertEquals(cover, v.settled.zoom, 1e-4f)
        assertEquals(0f, v.offsetX, 0.01f)
        val s = v.fitScale * v.zoom
        assertEquals(540f, v.offsetY + focus.y * s, 0.5f)
        // A focus at the top edge is clamped: the map's top stays at the screen's top.
        val top = MapViewport(4096, 3835, Offset(2000f, 10f)).apply { resize(2400f, 1080f) }
        assertEquals(0f, top.offsetY, 0.01f)
        val bottom = MapViewport(4096, 3835, Offset(2000f, 3830f)).apply { resize(2400f, 1080f) }
        assertEquals(1080f - 3835f * bottom.fitScale * bottom.zoom, bottom.offsetY, 0.5f)
        // A second size (rotation, insets) keeps the zoom; the fit action goes back to zoom 1.
        v.resize(2300f, 1080f)
        assertEquals(cover, v.zoom, 1e-4f)
        v.fitWhole()
        assertEquals(1f, v.zoom)
        assertEquals(1f, v.settled.zoom)
        assertEquals((2300f - v.fitWidth) / 2f, v.offsetX, 0.01f)
    }

    @Test
    fun coverWidthIsWithinTheZoomRange() {
        // A map wider than the screen's aspect: fit is the width already.
        assertEquals(1f, MapViewport.coverWidthZoom(4000, 1000, 2400f, 1080f))
        // A very tall map would need more than 4×: capped.
        assertEquals(4f, MapViewport.coverWidthZoom(100, 4000, 2400f, 1080f))
    }

    // VAL-MAP-025/026 (architecture §13, ruling 2026-11-07): the pan bounds are the map itself.
    // At 2× long drags leave no exposed band; a pinch back to zoom 1 from a panned view re-centres
    // the whole map.
    @Test
    fun pinchBackToFitRecentresAfterAPan() {
        val v = viewport()
        v.gesture(Offset(1200f, 540f), Offset.Zero, 2f)
        v.gesture(Offset(1200f, 540f), Offset(0f, 20000f), 1f)
        assertEquals(0f, v.offsetY, 0.01f)
        v.gesture(Offset(1200f, 540f), Offset(0f, -20000f), 1f)
        assertEquals(1080f - v.fitHeight * 2f, v.offsetY, 0.01f)
        // Pinch in around a point near the top: zoom 1 must not keep the panned offset.
        v.gesture(Offset(900f, 100f), Offset.Zero, 0.4f)
        assertEquals(1f, v.zoom)
        assertEquals((2400f - v.fitWidth) / 2f, v.offsetX, 0.01f)
        assertEquals(0f, v.offsetY, 0.01f)
        // A drag at zoom 1 moves nothing.
        v.gesture(Offset(1200f, 540f), Offset(300f, -300f), 1f)
        assertEquals((2400f - v.fitWidth) / 2f, v.offsetX, 0.01f)
        assertEquals(0f, v.offsetY, 0.01f)
    }

    @Test
    fun slackLetsTheMapPanPastItsEdgesUntilCleared() {
        val vp = MapViewport(1000, 500)
        vp.resize(1000f, 1000f)
        // Zoom 1: the map is 1000 × 500 in a 1000 × 1000 view, centred vertically at y 250.
        vp.slack = PanSlack(left = 100f, top = 50f)
        vp.moveTo(1f, 300f, 400f)
        assertEquals(100f, vp.offsetX)
        assertEquals(300f, vp.offsetY)
        vp.moveTo(1f, -300f, 0f)
        assertEquals(0f, vp.offsetX)
        assertEquals(250f, vp.offsetY)
        vp.moveTo(1f, 80f, 290f)
        val past = vp.current()
        vp.slack = PanSlack.None
        // Clearing the slack does not move the map; clamped() gives where it goes back to.
        assertEquals(80f, vp.offsetX)
        assertEquals(MapViewState(1f, 0f, 250f, vp.fitScale), vp.clamped(past))
        vp.gesture(Offset(500f, 500f), Offset.Zero, 1f)
        assertEquals(0f, vp.offsetX)
        assertEquals(250f, vp.offsetY)
    }

    @Test
    fun settlingShrinksTheSlackToWhatTheViewUses() {
        val vp = MapViewport(1000, 500)
        vp.resize(1000f, 1000f)
        vp.slack = PanSlack(left = 100f, top = 80f, bottom = 30f)
        vp.moveTo(1f, 60f, 300f)
        vp.settle()
        // The view uses 60 px on the left and 50 px on the top; the bottom room is not used.
        assertEquals(PanSlack(left = 60f, top = 50f), vp.slack)
        // The player pans back inside the bounds: the room goes, and panning out stops at the edge.
        vp.gesture(Offset(500f, 500f), Offset(-200f, -200f), 1f)
        vp.settle()
        assertEquals(PanSlack.None, vp.slack)
        vp.gesture(Offset(500f, 500f), Offset(500f, 500f), 1f)
        assertEquals(0f, vp.offsetX)
        assertEquals(250f, vp.offsetY)
    }

    @Test
    fun clampOffsetWithSlack() {
        assertEquals(40f, MapViewport.clampOffset(150f, 2000f, 1080f, before = 40f))
        assertEquals(1080f - 2000f - 30f, MapViewport.clampOffset(-5000f, 2000f, 1080f, after = 30f))
        assertEquals((2400f - 1153f) / 2f + 10f, MapViewport.clampOffset(5000f, 1153f, 2400f, before = 10f))
        assertEquals((2400f - 1153f) / 2f - 20f, MapViewport.clampOffset(-5000f, 1153f, 2400f, after = 20f))
    }

    @Test
    fun clampOffsetBoundsLargeContentAndCentresSmallContent() {
        assertEquals(0f, MapViewport.clampOffset(150f, 2000f, 1080f))
        assertEquals(1080f - 2000f, MapViewport.clampOffset(-5000f, 2000f, 1080f))
        assertEquals(-300f, MapViewport.clampOffset(-300f, 2000f, 1080f))
        assertEquals((2400f - 1153f) / 2f, MapViewport.clampOffset(-170f, 1153f, 2400f))
        assertEquals(0f, MapViewport.clampOffset(150f, 1080f, 1080f))
    }
    @Test
    fun userZoomFollowsPinchesAndFitWholeButNotCameraMovesOrPans() {
        val v = viewport()
        assertEquals(1f, v.userZoom)
        v.gesture(Offset(1200f, 540f), Offset.Zero, 2.5f)
        assertEquals(2.5f, v.userZoom, 1e-4f)
        v.gesture(Offset(1200f, 540f), Offset(100f, 50f), 1f)
        v.moveTo(3.5f, 0f, 0f)
        v.glide(3.2f, 0f, 0f)
        assertEquals(2.5f, v.userZoom, 1e-4f)
        v.fitWhole()
        assertEquals(1f, v.userZoom)
        // A two-finger pan drifts the zoom a little: not a choice. A slow pinch in small steps is.
        v.moveTo(2f, 0f, 0f)
        v.touch()
        repeat(10) { v.gesture(Offset(1200f, 540f), Offset(5f, 0f), if (it % 2 == 0) 1.01f else 0.995f) }
        v.settle()
        assertEquals(1f, v.userZoom)
        v.touch()
        repeat(10) { v.gesture(Offset(1200f, 540f), Offset.Zero, 1.02f) }
        v.settle()
        assertEquals(v.zoom, v.userZoom)
        assertTrue(v.zoom > 2.3f)
        // A pinch that goes past its end and back: the zoom it ends at counts, not its peak.
        v.moveTo(2f, 0f, 0f)
        v.touch()
        v.gesture(Offset(1200f, 540f), Offset.Zero, 1.1f)
        v.gesture(Offset(1200f, 540f), Offset.Zero, 2.05f / 2.2f)
        v.settle()
        assertEquals(2.05f, v.userZoom, 1e-3f)
        // The default view opens at cover-width: that is the app's choice, not the player's.
        val d = MapViewport(4096, 3835, focus = Offset(2000f, 1500f)).apply { resize(2400f, 1080f) }
        assertTrue(d.zoom > 1.5f)
        assertEquals(1f, d.userZoom)
    }

    @Test
    fun defaultFocusIsTheCentroidOfTheHomeCentres() {
        val model = ShippedMap.model
        val england = model.defaultFocus("England")
        val homes = model.json.powers.getValue("England").home.mapNotNull { model.scAnchors()[it] }
        assertTrue(homes.isNotEmpty())
        assertEquals(homes.map { it.x }.average().toFloat(), england.x, 0.5f)
        assertEquals(homes.map { it.y }.average().toFloat(), england.y, 0.5f)
        val none = model.defaultFocus("")
        assertEquals(model.width / 2f, none.x, 0.5f)
        assertEquals(model.height / 2f, none.y, 0.5f)
    }

    // A map on a table (the game map): the classical map in 2400 × 1080.
    private fun onTable(focus: Offset? = null) = MapViewport(4096, 3835, focus, table = true).apply { resize(2400f, 1080f) }

    @Test
    fun aMapOnATableOpensAtItsFarthestZoomWithTheFrameAroundIt() {
        val v = onTable()
        assertEquals(MapViewport.TABLE_MIN_ZOOM, v.zoom)
        assertEquals(MapViewport.TABLE_MIN_ZOOM, v.userZoom)
        assertEquals(MapViewport.TABLE_MIN_ZOOM, v.settled.zoom)
        val h = v.fitHeight * v.zoom
        // About 10% smaller than fit-screen, centred: 5% of the height free above and below.
        assertEquals(972f, h, 0.01f)
        assertEquals(54f, v.offsetY, 0.01f)
        assertEquals((2400f - v.fitWidth * v.zoom) / 2f, v.offsetX, 0.01f)
        // The margin is exactly that free strip, so nothing pans at the farthest zoom.
        assertEquals(54f, v.tableMargin(), 0.01f)
        for (d in listOf(Offset(0f, 500f), Offset(0f, -500f), Offset(500f, 0f), Offset(-500f, 0f))) {
            v.gesture(Offset(1200f, 540f), d, 1f)
            assertEquals(54f, v.offsetY, 0.01f, "after $d")
            assertEquals((2400f - v.fitWidth * v.zoom) / 2f, v.offsetX, 0.01f, "after $d")
        }
        // A pinch in stops at the farthest zoom; the fit action returns to it.
        v.gesture(Offset(1200f, 540f), Offset.Zero, 3f)
        repeat(3) { v.gesture(Offset(700f, 200f), Offset.Zero, 0.2f) }
        assertEquals(MapViewport.TABLE_MIN_ZOOM, v.zoom)
        assertEquals(54f, v.offsetY, 0.01f)
        v.gesture(Offset(1200f, 540f), Offset.Zero, 2f)
        v.fitWhole()
        assertEquals(MapViewport.TABLE_MIN_ZOOM, v.zoom)
        assertEquals(MapViewport.TABLE_MIN_ZOOM, v.userZoom)
        // Slack of a selected unit must not pull the fitted map off centre.
        v.slack = PanSlack(top = 80f, bottom = 80f, left = 80f, right = 80f)
        v.selectionSlack = v.slack
        v.gesture(Offset(1200f, 540f), Offset(0f, -60f), 1f)
        v.fitWhole()
        assertEquals(54f, v.offsetY, 0.01f)
        assertEquals((2400f - v.fitWidth * v.zoom) / 2f, v.offsetX, 0.01f)
    }

    @Test
    fun theTableMarginIsReachablePastEveryEdgeAtEveryZoom() {
        for (zoom in listOf(1f, 1.5f, 2.2f, 3f, 4f)) {
            val v = onTable()
            v.gesture(Offset(1200f, 540f), Offset.Zero, zoom / v.zoom)
            assertEquals(zoom, v.zoom, 1e-4f)
            val m = v.tableMargin()
            assertEquals(MapViewport.TABLE_MARGIN_SHARE * 3835f * v.fitScale * zoom, m, 0.01f)
            val w = v.fitWidth * zoom
            val h = v.fitHeight * zoom
            v.gesture(Offset(1200f, 540f), Offset(0f, 20000f), 1f)
            assertEquals(m, v.offsetY, 0.01f, "top margin at $zoom")
            v.gesture(Offset(1200f, 540f), Offset(0f, -20000f), 1f)
            assertEquals(1080f - h - m, v.offsetY, 0.01f, "bottom margin at $zoom")
            v.gesture(Offset(1200f, 540f), Offset(20000f, 0f), 1f)
            // Where the map with its margins is narrower than the view it stays centred: both sides show already.
            val left = if (w + 2 * m <= 2400f) (2400f - w) / 2f else m
            assertEquals(left, v.offsetX, 0.01f, "left margin at $zoom")
            v.gesture(Offset(1200f, 540f), Offset(-20000f, 0f), 1f)
            assertEquals(if (w + 2 * m <= 2400f) left else 2400f - w - m, v.offsetX, 0.01f, "right margin at $zoom")
            assertEquals(v.current(), v.clamped(v.current()))
        }
    }

    @Test
    fun theDefaultViewOfAMapOnATableShowsNoTable() {
        val top = onTable(Offset(2000f, 10f))
        assertTrue(top.zoom > 2f)
        assertEquals(0f, top.offsetX, 0.01f)
        assertEquals(0f, top.offsetY, 0.01f)
        assertEquals(MapViewport.TABLE_MIN_ZOOM, top.userZoom)
        val bottom = onTable(Offset(2000f, 3830f))
        assertEquals(1080f - 3835f * bottom.fitScale * bottom.zoom, bottom.offsetY, 0.5f)
    }

    /** A map wider than the view (Cold War, 4096 × 1651) opens covering the view on both axes: no table above or below. */
    @Test
    fun theDefaultViewOfAWideMapOnATableShowsNoTable() {
        for (size in listOf(2400f to 1080f, 2000f to 1500f, 2560f to 1600f)) for (focus in listOf(Offset(10f, 10f), Offset(2048f, 825f), Offset(4090f, 1640f))) {
            val v = MapViewport(4096, 1651, focus, table = true).apply { resize(size.first, size.second) }
            val s = v.fitScale * v.zoom
            val left = v.offsetX
            val top = v.offsetY
            val right = size.first - (v.offsetX + 4096 * s)
            val bottom = size.second - (v.offsetY + 1651 * s)
            assertTrue(maxOf(left, top, right, bottom) <= 0.5f, "$size focus $focus: table strips ($left, $top, $right, $bottom) at ${v.zoom}x")
        }
    }

    @Test
    fun tableMarginAndSlackDoNotAddUp() {
        val v = onTable()
        v.gesture(Offset(1200f, 540f), Offset.Zero, 2f / v.zoom)
        val m = v.tableMargin()
        // Slack is measured from the map's edge: less than the margin changes nothing, more wins.
        v.slack = PanSlack(top = m / 2f)
        v.moveTo(2f, v.offsetX, 5000f)
        assertEquals(m, v.offsetY, 0.01f)
        v.slack = PanSlack(top = m + 100f)
        v.moveTo(2f, v.offsetX, 5000f)
        assertEquals(m + 100f, v.offsetY, 0.01f)
        assertEquals(m + 100f, v.slackUsed(v.current()).top, 0.01f)
        // Without slack the view goes back to the margin, not to the map's edge.
        assertEquals(m, v.clamped(v.current()).offsetY, 0.01f)
    }

    @Test
    fun aCameraFrameShowsOnlyTheShareOfTheMarginItIsGiven() {
        val v = onTable()
        v.gesture(Offset(1200f, 540f), Offset.Zero, 2f / v.zoom)
        val m = v.tableMargin()
        assertEquals(0f, v.marginUsed(v.current()))
        v.moveTo(2f, v.offsetX, 5000f, margin = 0f)
        assertEquals(0f, v.offsetY, 0.01f)
        v.moveTo(2f, v.offsetX, 5000f, margin = 0.5f)
        assertEquals(m / 2f, v.offsetY, 0.01f)
        assertEquals(0.5f, v.marginUsed(v.current()), 0.001f)
        v.moveTo(2f, v.offsetX, 5000f)
        assertEquals(m, v.offsetY, 0.01f)
        assertEquals(1f, v.marginUsed(v.current()), 0.001f)
        // At the farthest zoom the map is centred: the strip around it is not a pan past its edge.
        v.fitWhole()
        assertEquals(0f, v.marginUsed(v.current()))
        assertEquals(0f, MapViewport(5000, 3835).also { it.resize(2400f, 1080f) }.let { it.marginUsed(it.current()) })
    }

    @Test
    fun clampOffsetWithMargin() {
        // Content plus margins larger than the view: the margin is reachable on both sides.
        assertEquals(50f, MapViewport.clampOffset(5000f, 2000f, 1080f, margin = 50f))
        assertEquals(1080f - 2000f - 50f, MapViewport.clampOffset(-5000f, 2000f, 1080f, margin = 50f))
        // Content plus margins fits the view: centred, as without a margin.
        assertEquals(40f, MapViewport.clampOffset(5000f, 1000f, 1080f, margin = 40f))
        assertEquals(40f, MapViewport.clampOffset(-5000f, 1000f, 1080f, margin = 30f))
        // Content fits but its margins do not: free between the two margins.
        assertEquals(60f, MapViewport.clampOffset(5000f, 1000f, 1080f, margin = 60f))
        assertEquals(20f, MapViewport.clampOffset(-5000f, 1000f, 1080f, margin = 60f))
        // No margin: the old bounds.
        assertEquals(0f, MapViewport.clampOffset(150f, 2000f, 1080f, margin = 0f))
    }
}
