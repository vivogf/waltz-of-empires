package io.github.ray.greatpowers.shared

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.text.font.FontFamily
import io.github.ray.greatpowers.shared.map.mapFontFamily
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/** VAL-UI-025 fonts: EB Garamond for display, headline and titleLarge; system sans for body controls. */
@OptIn(ExperimentalTestApi::class)
class AppTypographyTest {
    @Test
    fun serifOnlyForDisplayHeadlineAndTitleLarge() {
        var typography: Typography? = null
        var serif: FontFamily? = null
        runAt {
            setContent {
                AppTheme {
                    typography = MaterialTheme.typography
                    serif = mapFontFamily()
                }
            }
            waitForIdle()
        }
        val t = checkNotNull(typography)
        val garamond = checkNotNull(serif)
        val serifStyles = mapOf(
            "displayLarge" to t.displayLarge, "displayMedium" to t.displayMedium, "displaySmall" to t.displaySmall,
            "headlineLarge" to t.headlineLarge, "headlineMedium" to t.headlineMedium, "headlineSmall" to t.headlineSmall,
            "titleLarge" to t.titleLarge,
        )
        val sansStyles = mapOf(
            "titleMedium" to t.titleMedium, "titleSmall" to t.titleSmall,
            "bodyLarge" to t.bodyLarge, "bodyMedium" to t.bodyMedium, "bodySmall" to t.bodySmall,
            "labelLarge" to t.labelLarge, "labelMedium" to t.labelMedium, "labelSmall" to t.labelSmall,
        )
        serifStyles.forEach { (name, style) -> assertEquals(garamond, style.fontFamily, name) }
        sansStyles.forEach { (name, style) -> assertEquals(FontFamily.Default, style.fontFamily, name) }
    }
}
