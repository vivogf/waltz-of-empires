package io.github.ray.greatpowers.map

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.GreatPowersApplication
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.shared.map.MapAssets
import io.github.ray.greatpowers.shared.map.MapViewState
import io.github.ray.greatpowers.shared.map.MapViewport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * Two minutes of continuous pinch and drag with real touch input: zoom 0.9×–4× and all four map
 * corners, where the view stops one table margin past the map's edges. The app must stay alive; the host checks logcat for OutOfMemoryError, "too large
 * bitmap", ANR and crashes. `dumpsys meminfo` before and after goes to `stress-meminfo-*.txt`,
 * the visited zooms and corners to `stress-2min.txt` in the additional test output dir.
 */
@RunWith(AndroidJUnit4::class)
class MapStressTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    @Test
    fun twoMinutesOfPinchAndPan() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { (it.application as GreatPowersApplication).startGame() }
            try {
                val d = MapTestDriver(rule)
                d.waitReady(fitWhole = true)
                val model = runBlocking { MapAssets.load("classical") }
                val before = meminfo("before")
                val (w, h) = d.viewportSize()
                val report = StringBuilder()
                val reached = sortedSetOf<String>()
                var minZoom = Float.MAX_VALUE
                var maxZoom = 0f
                fun note(what: String) {
                    val v = d.viewState()
                    minZoom = minOf(minZoom, v.zoom)
                    maxZoom = maxOf(maxZoom, v.zoom)
                    report.append("t=${(SystemClock.elapsedRealtime() - started) / 1000}s $what zoom=${"%.3f".format(v.zoom)} offset=(${v.offsetX}, ${v.offsetY})\n")
                }
                var round = 0
                started = SystemClock.elapsedRealtime()
                while (SystemClock.elapsedRealtime() - started < DURATION_MS) {
                    val (name, dir) = CORNERS[round % CORNERS.size]
                    d.zoomTo(4f)
                    note("zoom 4")
                    // A finger drag towards (+x, +y) moves the content that way and reveals the top-left corner.
                    // Five drags: the driver shortens a horizontal drag to the map part left of the order panel.
                    repeat(5) { d.drag(Offset(dir.x * w * 0.8f, dir.y * h * 0.8f)) }
                    val v = d.viewState()
                    val strip = strips(v, w, h, model.width.toFloat(), model.height.toFloat())
                    if (atCorner(v, dir, w, h, model.width.toFloat(), model.height.toFloat())) reached += name
                    note("corner $name strips left=%.1f top=%.1f right=%.1f bottom=%.1f margin=%.1f".format(strip[0], strip[1], strip[2], strip[3], margin(v, model.width.toFloat(), model.height.toFloat())))
                    d.zoomTo(MID_ZOOMS[round % MID_ZOOMS.size])
                    note("zoom mid")
                    d.drag(Offset(-dir.x * w * 0.6f, -dir.y * h * 0.6f))
                    d.zoomTo(MapTestDriver.FAR_ZOOM)
                    note("zoom far")
                    round++
                }
                val after = meminfo("after")
                report.append("rounds=$round minZoom=$minZoom maxZoom=$maxZoom corners=$reached\n")
                report.append("TOTAL PSS before: $before\nTOTAL PSS after: $after\n")
                TestOutput.write("stress-2min.txt", report.toString())
                assertEquals(MapTestDriver.FAR_ZOOM, minZoom, 0.01f)
                assertEquals(4f, maxZoom, 0.01f)
                assertEquals(CORNERS.map { it.first }.toSortedSet(), reached)
                assertTrue("map still shown", runCatching { d.viewState() }.isSuccess)
            } finally {
                scenario.backToHome()
            }
        }
    }

    private var started = 0L

    /** The table margin (view pixels) the map may pan past each of its edges at [v]. */
    private fun margin(v: MapViewState, mapWidth: Float, mapHeight: Float): Float =
        MapViewport.TABLE_MARGIN_SHARE * minOf(mapWidth, mapHeight) * v.fitScale * v.zoom

    /** The strips of table (view pixels) left, top, right and bottom of the map at [v]. */
    private fun strips(v: MapViewState, w: Float, h: Float, mapWidth: Float, mapHeight: Float): FloatArray {
        val cw = v.fitScale * v.zoom * mapWidth
        val ch = v.fitScale * v.zoom * mapHeight
        return floatArrayOf(v.offsetX, v.offsetY, w - (v.offsetX + cw), h - (v.offsetY + ch))
    }

    /**
     * True when the view has stopped one table margin past the map's edges on the side of [dir],
     * within [CORNER_TOLERANCE]; an axis where the map with its margins is smaller than the view
     * is centred and counts.
     */
    private fun atCorner(v: MapViewState, dir: Offset, w: Float, h: Float, mapWidth: Float, mapHeight: Float): Boolean {
        val cw = v.fitScale * v.zoom * mapWidth
        val ch = v.fitScale * v.zoom * mapHeight
        val m = margin(v, mapWidth, mapHeight)
        val xOk = cw + 2 * m <= w || (if (dir.x > 0) abs(v.offsetX - m) <= CORNER_TOLERANCE else abs(w - (v.offsetX + cw) - m) <= CORNER_TOLERANCE)
        val yOk = ch + 2 * m <= h || (if (dir.y > 0) abs(v.offsetY - m) <= CORNER_TOLERANCE else abs(h - (v.offsetY + ch) - m) <= CORNER_TOLERANCE)
        return xOk && yOk
    }

    /** Writes `dumpsys meminfo` of the app to the test output and returns its TOTAL PSS line. */
    private fun meminfo(tag: String): String {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val pkg = instrumentation.targetContext.packageName
        val pfd = instrumentation.uiAutomation.executeShellCommand("dumpsys meminfo $pkg")
        val text = ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
        TestOutput.write("stress-meminfo-$tag.txt", text)
        return text.lineSequence().firstOrNull { "TOTAL PSS" in it }?.trim()
            ?: text.lineSequence().firstOrNull { it.trim().startsWith("TOTAL") }?.trim().orEmpty()
    }

    private companion object {
        const val DURATION_MS = 120_000L

        /** How far (view pixels) a corner stop may be from exactly one table margin past the edges. */
        const val CORNER_TOLERANCE = 8f
        val CORNERS = listOf(
            "top-left" to Offset(1f, 1f),
            "top-right" to Offset(-1f, 1f),
            "bottom-right" to Offset(-1f, -1f),
            "bottom-left" to Offset(1f, -1f),
        )
        val MID_ZOOMS = listOf(1.5f, 2.5f, 1.7f, 3f)
    }
}
