package io.github.ray.greatpowers.shared

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.AppTheme
import io.github.ray.greatpowers.shared.ui.HOME_DIM
import io.github.ray.greatpowers.shared.ui.HomeBackdrop
import io.github.ray.greatpowers.shared.ui.Palette
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * VAL-UI-004(c): the Home map is dimmed. The Home backdrop is rendered twice at the same map,
 * viewport and zoom (the drift does not run in tests), once with the dim layer and once
 * without. The dimmed frame is the undimmed one under the ink scrim, pixel by pixel, and its mean
 * luminance is lower.
 */
@OptIn(ExperimentalTestApi::class)
class HomeDimTest {
    private fun render(dimmed: Boolean): IntArray {
        var pixels = IntArray(0)
        runAt {
            setContent { AppTheme { HomeBackdrop("classical", null, dimmed = dimmed) } }
            // The backdrop map has no semantics (it takes no input), so tile loading is awaited
            // by the frame itself: three equal frames in a row with map content in them.
            var last = IntArray(0)
            var same = 0
            val deadline = System.currentTimeMillis() + 20_000
            while (same < 3) {
                check(System.currentTimeMillis() < deadline) { "the Home map did not settle" }
                waitForIdle()
                Thread.sleep(250)
                val now = onRoot().captureToImage().toPixelMap().buffer.copyOf()
                same = if (now.contentEquals(last) && now.toSet().size > 500) same + 1 else 0
                last = now
            }
            pixels = last
        }
        return pixels
    }

    private fun meanLuminance(px: IntArray): Double = px.sumOf { Color(it).luminance().toDouble() } / px.size

    @Test
    fun homeMapIsDimmedAgainstTheSameViewWithoutTheScrim() {
        val plain = render(dimmed = false)
        val dimmed = render(dimmed = true)
        assertEquals(plain.size, dimmed.size)
        // The map must have content (not a blank frame), or the comparison proves nothing.
        assertTrue(plain.toSet().size > 500, "undimmed map has ${plain.toSet().size} colours")
        val scrim = Palette.Ink.copy(alpha = HOME_DIM)
        var off = 0
        for (i in plain.indices) {
            val want = scrim.compositeOver(Color(plain[i]))
            val got = Color(dimmed[i])
            val d = maxOf(abs(want.red - got.red), abs(want.green - got.green), abs(want.blue - got.blue))
            if (d > 3f / 255f) off++
        }
        assertTrue(off <= plain.size / 1000, "$off of ${plain.size} pixels are not the undimmed map under the scrim")
        val lumPlain = meanLuminance(plain)
        val lumDimmed = meanLuminance(dimmed)
        println("Home dim: mean luminance $lumPlain without the scrim, $lumDimmed with it")
        assertTrue(lumDimmed < lumPlain * 0.7, "dimmed $lumDimmed vs plain $lumPlain")
    }
}
