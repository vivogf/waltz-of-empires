package io.github.ray.greatpowers.shared.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import io.github.ray.greatpowers.shared.map.mapFontFamily

/**
 * Palette of the paper map (architecture §13): ink navy glass, parchment text, muted gold
 * accent. Every overlay is dark glass over the map, so the scheme is a dark one.
 */
object Palette {
    val Ink = Color(0xFF121A27)
    val Ink2 = Color(0xFF1B2536)
    val Ink3 = Color(0xFF26324A)
    val Text = Color(0xFFF4EBD8)
    val Text2 = Color(0xFFCFC4AB)
    val Paper = Color(0xFFF1E6CC)
    val Gold = Color(0xFFD9B868)
    val Gold2 = Color(0xFFEBCD84)
    val GoldInk = Color(0xFF1D1708)

    /** Outlines and icons: 3:1 or more on glass over any map colour (see [Glass.worstBackground]). */
    val Line = Color(0xFF9C927C)
    val Error = Color(0xFFFFB4A6)
}

/**
 * Glass surfaces. No backdrop blur ships: the glass is a solid translucent ink fill whose alpha
 * keeps text readable over the brightest map region (the white of a label halo is the worst case).
 */
object Glass {
    val Fill = Color(0xFF0F1622).copy(alpha = 0.88f)
    val FillHigh = Color(0xFF161F2F).copy(alpha = 0.93f)

    /** The lightest colour the map can show behind a panel. */
    val BrightestMap = Color.White

    /** The glass as seen over the brightest map region: contrast checks use this colour. */
    val worstBackground: Color get() = Fill.compositeOver(BrightestMap)
}

val AppColorScheme: ColorScheme = darkColorScheme(
    primary = Palette.Gold,
    onPrimary = Palette.GoldInk,
    primaryContainer = Palette.Ink3,
    onPrimaryContainer = Palette.Text,
    inversePrimary = Palette.GoldInk,
    secondary = Palette.Gold2,
    onSecondary = Palette.GoldInk,
    secondaryContainer = Color(0xFF3A4864),
    onSecondaryContainer = Palette.Text,
    tertiary = Palette.Paper,
    onTertiary = Palette.Ink,
    tertiaryContainer = Palette.Ink3,
    onTertiaryContainer = Palette.Text,
    background = Palette.Ink,
    onBackground = Palette.Text,
    surface = Palette.Ink,
    onSurface = Palette.Text,
    surfaceVariant = Palette.Ink2,
    onSurfaceVariant = Palette.Text2,
    surfaceTint = Palette.Gold,
    inverseSurface = Palette.Paper,
    inverseOnSurface = Palette.Ink,
    error = Palette.Error,
    onError = Color(0xFF3B0A04),
    errorContainer = Color(0xFF5C1A12),
    onErrorContainer = Color(0xFFFFDAD3),
    outline = Palette.Line,
    outlineVariant = Palette.Line,
    scrim = Color.Black,
    surfaceBright = Palette.Ink3,
    surfaceDim = Palette.Ink,
    surfaceContainerLowest = Color(0xFF0D141F),
    surfaceContainerLow = Color(0xFF151E2C),
    surfaceContainer = Palette.Ink2,
    surfaceContainerHigh = Color(0xFF212C40),
    surfaceContainerHighest = Palette.Ink3,
)

/**
 * EB Garamond (OFL, already shipped for map labels) for display, headline and titleLarge (the
 * Home title, sheet headers, the game-over title); system sans for the rest, titleMedium and
 * titleSmall included, since buttons, chips, pills and row titles use them (Variant A mockup).
 */
@Composable
fun appTypography(): Typography {
    val serif = mapFontFamily()
    return remember(serif) {
        val base = Typography()
        fun TextStyle.serif() = copy(fontFamily = serif)
        fun TextStyle.sans() = copy(fontFamily = FontFamily.Default)
        base.copy(
            displayLarge = base.displayLarge.serif(),
            displayMedium = base.displayMedium.serif(),
            displaySmall = base.displaySmall.serif(),
            headlineLarge = base.headlineLarge.serif(),
            headlineMedium = base.headlineMedium.serif(),
            headlineSmall = base.headlineSmall.serif(),
            titleLarge = base.titleLarge.serif(),
            titleMedium = base.titleMedium.sans(),
            titleSmall = base.titleSmall.sans(),
            bodyLarge = base.bodyLarge.sans(),
            bodyMedium = base.bodyMedium.sans(),
            bodySmall = base.bodySmall.sans(),
            labelLarge = base.labelLarge.sans(),
            labelMedium = base.labelMedium.sans(),
            labelSmall = base.labelSmall.sans(),
        )
    }
}

/** Material theme of every overlay. */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = AppColorScheme, typography = appTypography(), content = content)
}
