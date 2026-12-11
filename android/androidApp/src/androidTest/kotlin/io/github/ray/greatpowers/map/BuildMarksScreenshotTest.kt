package io.github.ray.greatpowers.map

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.orders.OrderTestDriver
import io.github.ray.greatpowers.shared.map.BuildColor
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapAssets
import io.github.ray.greatpowers.shared.map.MapModel
import io.github.ray.greatpowers.shared.map.MapViewState
import io.github.ray.greatpowers.shared.map.PieceSizes
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Owner items 1 and 2 (VAL-BUILD-001/002) on the real landscape Game screen: a pending Build is
 * the army/fleet silhouette in build green, and the build mark keeps its screen size relative to
 * the unit tokens mid-pinch (no snap on finger-up). Opens the F-BUILD save (Russia, Fall 1901
 * Adjustment), builds an Army at mos and a Fleet at sev, then screenshots at the farthest zoom
 * and about 3× — settled and mid-pinch — and measures the build-green/token ink-width ratio.
 * Files `build-marks-*.png` and `build-marks.txt` go to the additional test output dir.
 */
@RunWith(AndroidJUnit4::class)
class BuildMarksScreenshotTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    @Test
    fun buildSilhouettesKeepTheirScreenSizeMidPinch() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val d = OrderTestDriver(rule, scenario)
            val log = StringBuilder("F-BUILD build marks\n")
            var fingersDown = false
            try {
                d.open("f-build")
                val m = MapTestDriver(rule)
                val model = runBlocking { MapAssets.load("classical") }
                d.tapMap("province:mos"); d.click("order-type:Build"); d.click("choice:Army")
                d.tapMap("province:sev"); d.click("order-type:Build"); d.click("choice:Fleet")
                log.append("orders ${d.game.orders.value.orders}\n")
                val density = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
                val russia = model.powerColors.getValue("Russia")

                // Farthest zoom: the whole map, both builds on their anchors.
                m.fitWhole(); m.waitReady()
                val far = m.viewState()
                val farShot = TestOutput.capture("build-marks-farthest-settled")
                log.append("farthest settled zoom=${"%.3f".format(far.zoom)} ${measure(farShot, model, far, density, russia)}\n")

                // About 3× around the two builds; the reference token (ukr, the Russian army south
                // of mos) stays on screen and clear of the HUD at every zoom of the pinch.
                val centre = Offset(
                    (model.unitAnchor("mos")!!.x + model.unitAnchor("sev")!!.x) / 2f,
                    (model.unitAnchor("mos")!!.y + model.unitAnchor("sev")!!.y) / 2f,
                )
                m.zoomTo(3f); m.centerOn(centre); m.waitReady()
                val settled = m.viewState()
                val settledShot = TestOutput.capture("build-marks-3x-settled")
                val restRatio = measure(settledShot, model, settled, density, russia)
                log.append("3x settled zoom=${"%.3f".format(settled.zoom)} $restRatio\n")

                // A pinch-out by 1.3×, screenshotted while both fingers are still down.
                val (_, h) = m.viewportSize()
                val free = m.freeRange()
                val c = Offset((free.start + free.endInclusive) / 2f, h / 2f)
                val d0 = (free.endInclusive - free.start) * 0.5f
                val ratio = 1.3f
                rule.onNodeWithTag(MAP_TAG).performTouchInput {
                    down(0, Offset(c.x - d0 / 2f, c.y))
                    down(1, Offset(c.x + d0 / 2f, c.y))
                    for (i in 1..24) {
                        val span = d0 * (1f + (ratio - 1f) * i / 24f)
                        updatePointerTo(0, Offset(c.x - span / 2f, c.y))
                        updatePointerTo(1, Offset(c.x + span / 2f, c.y))
                        move()
                    }
                }
                fingersDown = true
                rule.waitForIdle()
                val midShot = TestOutput.capture("build-marks-3x-midpinch")
                // The settled transform is unchanged while the fingers are down; the live view is
                // the gesture's own computation (zoom × ratio, offset about the pinch centroid).
                val liveZoom = (settled.zoom * ratio).coerceAtMost(4f)
                val k = liveZoom / settled.zoom
                val live = MapViewState(
                    liveZoom,
                    c.x - (c.x - settled.offsetX) * k,
                    c.y - (c.y - settled.offsetY) * k,
                    settled.fitScale,
                )
                val midRatio = measure(midShot, model, live, density, russia)
                log.append("3x mid-pinch live zoom=${"%.3f".format(live.zoom)} $midRatio\n")
                rule.onNodeWithTag(MAP_TAG).performTouchInput { up(0); up(1) }
                fingersDown = false
                rule.waitForIdle(); m.waitReady()
                val afterShot = TestOutput.capture("build-marks-3x-fingerup")
                val after = m.viewState()
                val afterRatio = measure(afterShot, model, after, density, russia)
                log.append("finger-up zoom=${"%.3f".format(after.zoom)} $afterRatio\n")

                // The build/token ratio mid-pinch equals the at-rest ratio within 5%.
                val rest = restRatio.ratio; val mid = midRatio.ratio
                assertTrue("no build/token ink at rest or mid-pinch: rest=$rest mid=$mid", rest > 0f && mid > 0f)
                assertTrue("mid-pinch ratio $mid vs rest $rest (>5%)", abs(mid - rest) <= 0.05f * rest)
                // The build mark does not snap on finger-up (same live zoom before and after settle).
                assertTrue(
                    "build snapped on finger-up: ${midRatio.buildW} -> ${afterRatio.buildW} px",
                    abs(afterRatio.buildW - midRatio.buildW) <= 1,
                )
                log.append("PASS: mid-pinch build/token ratio ${"%.3f".format(mid)} vs rest ${"%.3f".format(rest)}; finger-up ${midRatio.buildW}->${afterRatio.buildW} px\n")
            } finally {
                if (fingersDown) rule.onNodeWithTag(MAP_TAG).performTouchInput { up(0); up(1) }
                TestOutput.write("build-marks.txt", log.toString())
                Log.i(TAG, log.toString())
                d.close()
            }
        }
    }

    private data class Measured(val buildW: Int, val tokenW: Int, val ratio: Float) {
        override fun toString() = "build $buildW px, token $tokenW px, ratio ${"%.3f".format(ratio)}"
    }

    /** The build-green ink width at mos and the Russia-token ink width at ukr, in screen pixels. */
    private fun measure(shot: Bitmap, model: MapModel, v: MapViewState, density: Float, russia: Color): Measured {
        val origin = rule.onNodeWithTag(MAP_TAG).fetchSemanticsNode().positionOnScreen
        val grow = v.zoom.pow(PieceSizes.GROWTH)
        val tokenPx = PieceSizes.TOKEN_DP * density * grow
        val reach = (tokenPx * 1.8f).roundToInt()
        fun at(id: String): Offset = origin + v.mapToView(model.unitAnchor(id)!!.x, model.unitAnchor(id)!!.y)
        val bw = inkWidth(shot, at("mos"), reach, BuildColor, tol = 0.05f)
        val tw = inkWidth(shot, at("ukr"), reach, russia, tol = 0.05f)
        return Measured(bw, tw, if (tw > 0) bw.toFloat() / tw else 0f)
    }

    /** The horizontal extent (max x - min x) of the pixels near [c] within [tol] of [colour]. */
    private fun inkWidth(shot: Bitmap, c: Offset, reach: Int, colour: Color, tol: Float = 0.08f): Int {
        val r = (colour.red * 255).roundToInt(); val g = (colour.green * 255).roundToInt(); val b = (colour.blue * 255).roundToInt()
        val x0 = (c.x - reach).roundToInt().coerceAtLeast(0); val x1 = (c.x + reach).roundToInt().coerceAtMost(shot.width - 1)
        val y0 = (c.y - reach).roundToInt().coerceAtLeast(0); val y1 = (c.y + reach).roundToInt().coerceAtMost(shot.height - 1)
        var minX = Int.MAX_VALUE; var maxX = Int.MIN_VALUE
        for (y in y0..y1) for (x in x0..x1) {
            val p = shot.getPixel(x, y)
            val dr = abs(((p shr 16) and 0xFF) - r); val dg = abs(((p shr 8) and 0xFF) - g); val db = abs((p and 0xFF) - b)
            if (dr + dg + db <= tol * 255 * 3) { if (x < minX) minX = x; if (x > maxX) maxX = x }
        }
        return if (maxX >= minX) maxX - minX + 1 else 0
    }

    private companion object {
        const val TAG = "BuildMarksScreenshot"
    }
}
