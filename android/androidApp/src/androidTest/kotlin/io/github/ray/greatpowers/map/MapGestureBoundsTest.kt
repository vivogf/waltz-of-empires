package io.github.ray.greatpowers.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.ray.greatpowers.GreatPowersApplication
import io.github.ray.greatpowers.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Zoom stays in 1×–4× and the map never leaves the viewport, under real pinch and drag input
 * (VAL-MAP-025/026). The pan bounds are the map itself: the HUD over the map does not pad them.
 */
@RunWith(AndroidJUnit4::class)
class MapGestureBoundsTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private fun withMap(block: (MapTestDriver) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { (it.application as GreatPowersApplication).startGame() }
            try {
                val d = MapTestDriver(rule)
                d.waitReady(fitWhole = true)
                block(d)
            } finally {
                scenario.backToHome()
            }
        }
    }

    @Test
    fun zoomIsLimitedTo1And4() = withMap { d ->
        repeat(3) { d.pinchBy(4f) }
        assertEquals(4f, d.viewState().zoom, 0.001f)
        TestOutput.screenshot("bounds-zoom-max")
        // Leave the map panned towards a corner: the pinch back to the farthest zoom must re-centre it.
        repeat(3) { d.drag(Offset(800f, 600f)) }
        repeat(3) { d.pinchBy(0.25f) }
        assertEquals(MapTestDriver.FAR_ZOOM, d.viewState().zoom, 0.001f)
        d.assertWholeMapVisibleAtFitScreen(MAP_WIDTH_PX.toInt(), MAP_HEIGHT_PX.toInt())
        TestOutput.screenshot("bounds-zoom-min")
    }

    @Test
    fun panIsBoundedAt2x() = withMap { d ->
        d.zoomTo(2f)
        assertEquals(2f, d.viewState().zoom, 0.02f)
        val (w, h) = d.viewportSize()
        val log = StringBuilder()
        val dirs = listOf("left" to Offset(-1f, 0f), "right" to Offset(1f, 0f), "up" to Offset(0f, -1f), "down" to Offset(0f, 1f))
        for ((name, dir) in dirs) {
            // Thirteen 0.8-viewport drags cover 10.4 viewport widths/heights per direction.
            repeat(13) { d.drag(Offset(dir.x * w * 0.8f, dir.y * h * 0.8f)) }
            val v = d.viewState()
            val contentW = v.fitScale * v.zoom * MAP_WIDTH_PX
            val contentH = v.fitScale * v.zoom * MAP_HEIGHT_PX
            // Each axis on its own, the map with its table margin: cover the screen with no band
            // wider than 8 px when larger, stay centred within 8 px when smaller.
            val m = io.github.ray.greatpowers.shared.map.MapViewport.TABLE_MARGIN_SHARE * MAP_HEIGHT_PX * v.fitScale * v.zoom
            val bands = "left ${v.offsetX} right ${w - v.offsetX - contentW} top ${v.offsetY} bottom ${h - v.offsetY - contentH}"
            log.append("pan $name at zoom ${v.zoom}: map ${contentW}x$contentH in ${w}x$h, bands $bands\n")
            if (contentW + 2 * m > w) {
                assertTrue("left/right band after $name: $bands", v.offsetX <= m + BAND && v.offsetX + contentW >= w - m - BAND)
            } else {
                assertEquals("narrow map not centred after $name", (w - contentW) / 2f, v.offsetX, BAND)
            }
            if (contentH + 2 * m > h) {
                assertTrue("top/bottom band after $name: $bands", v.offsetY <= m + BAND && v.offsetY + contentH >= h - m - BAND)
            } else {
                assertEquals("short map not centred after $name", (h - contentH) / 2f, v.offsetY, BAND)
            }
            TestOutput.screenshot("bounds-pan-$name")
            TestOutput.write("bounds-pan.txt", log.toString())
        }
    }

    private companion object {
        /** Size of the classical map.json in map pixels. */
        const val MAP_WIDTH_PX = 4096f
        const val MAP_HEIGHT_PX = 3835f

        /** The widest band past the table margin VAL-MAP-026 allows, in pixels. */
        const val BAND = 8f
    }
}
