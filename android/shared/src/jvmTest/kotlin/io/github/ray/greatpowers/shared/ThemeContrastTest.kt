package io.github.ray.greatpowers.shared

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.ExperimentalTestApi
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.AppTheme
import io.github.ray.greatpowers.shared.ui.Glass
import io.github.ray.greatpowers.shared.ui.Palette
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * WCAG contrast of the app theme (VAL-A11Y-005): outlined-button and outlined-card borders and
 * switch outlines reach 3:1, and text colours reach 4.5:1, against every background the
 * screens draw them on.
 */
@OptIn(ExperimentalTestApi::class)
class ThemeContrastTest {
    private class Captured(val scheme: ColorScheme, val buttonBorder: BorderStroke, val cardBorder: BorderStroke)

    private fun captureTheme(): Captured {
        var captured: Captured? = null
        runAt {
            setContent {
                AppTheme {
                    captured = Captured(
                        MaterialTheme.colorScheme,
                        ButtonDefaults.outlinedButtonBorder(enabled = true),
                        CardDefaults.outlinedCardBorder(enabled = true),
                    )
                }
            }
            waitForIdle()
        }
        return checkNotNull(captured)
    }

    private fun ratio(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private fun BorderStroke.color(): Color = (brush as SolidColor).value

    private fun ColorScheme.screenBackgrounds() = mapOf(
        "background" to background,
        "surface" to surface,
        "surfaceContainerLow" to surfaceContainerLow,
        "surfaceContainer" to surfaceContainer,
    )

    private fun assertAtLeast(min: Double, fg: Color, bgs: Map<String, Color>, what: String) {
        for ((name, bg) in bgs) {
            val r = ratio(fg, bg)
            assertTrue(r >= min, "$what on $name: ${"%.2f".format(r)}:1 < $min:1")
        }
    }

    @Test
    fun ratioMatchesWcagReference() {
        assertEquals(21.0, ratio(Color.Black, Color.White), 1e-6)
        assertEquals(1.62, ratio(Color(0xFFCBC4D0), Color(0xFFFEF7FF)), 0.01)
    }

    @Test
    fun outlinedBordersReachThreeToOne() {
        val t = captureTheme()
        val bgs = t.scheme.screenBackgrounds()
        assertAtLeast(3.0, t.buttonBorder.color(), bgs, "outlined button border")
        assertAtLeast(3.0, t.cardBorder.color(), bgs, "outlined card border")
        assertAtLeast(3.0, t.scheme.outline, bgs, "outline (switch track)")
        assertAtLeast(3.0, t.scheme.outlineVariant, bgs, "outlineVariant")
    }

    @Test
    fun textColoursReachFourAndHalfToOne() {
        val s = captureTheme().scheme
        val bgs = s.screenBackgrounds()
        assertAtLeast(4.5, s.onSurface, bgs, "onSurface text")
        assertAtLeast(4.5, s.onSurfaceVariant, bgs, "onSurfaceVariant text")
        assertAtLeast(4.5, s.primary, bgs, "primary text")
        assertAtLeast(4.5, s.error, bgs, "error text")
        assertAtLeast(4.5, s.onPrimary, mapOf("primary" to s.primary), "onPrimary text")
        assertAtLeast(4.5, s.onSecondaryContainer, mapOf("secondaryContainer" to s.secondaryContainer), "chip text")
        assertAtLeast(4.5, s.onPrimaryContainer, mapOf("primaryContainer" to s.primaryContainer), "game-over text")
    }

    /** Glass over the brightest map pixel (white label halo), and over the darkest (black). */
    private fun glassBackgrounds() = mapOf(
        "glass over white" to Glass.Fill.compositeOver(Color.White),
        "high glass over white" to Glass.FillHigh.compositeOver(Color.White),
        "glass over black" to Glass.Fill.compositeOver(Color.Black),
        "high glass over black" to Glass.FillHigh.compositeOver(Color.Black),
    )

    // Architecture §13: text 4.5:1 and outlines 3:1 on glass over the brightest map region.
    @Test
    fun glassKeepsTextAndOutlinesReadableOverAnyMapColour() {
        val s = captureTheme().scheme
        val bgs = glassBackgrounds()
        assertEquals(Glass.Fill.compositeOver(Glass.BrightestMap), Glass.worstBackground)
        for ((name, c) in mapOf("Text" to Palette.Text, "Text2" to Palette.Text2, "Paper" to Palette.Paper, "Gold" to Palette.Gold, "Gold2" to Palette.Gold2, "Error" to Palette.Error)) {
            assertAtLeast(4.5, c, bgs, "$name text")
        }
        assertAtLeast(4.5, s.onSurface, bgs, "onSurface text")
        assertAtLeast(4.5, s.onSurfaceVariant, bgs, "onSurfaceVariant text")
        assertAtLeast(3.0, Palette.Line, bgs, "glass outline")
        assertAtLeast(3.0, s.outline, bgs, "outline")
        assertAtLeast(4.5, Palette.GoldInk, mapOf("gold button" to Palette.Gold), "text on gold")
    }
}
