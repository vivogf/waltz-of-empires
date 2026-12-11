package io.github.ray.greatpowers.shared.testing

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import java.util.Locale

/**
 * Landscape screen sizes for UI tests, in pixels with their density. [EMULATOR] is the
 * emulator-5580 landscape safe area (866 × 363 dp, here at density 2.75); [PHONE] is a
 * 1600 × 720 px phone at density 2.0 (close to the OPPO's 1612 × 720).
 */
enum class TestScreen(val size: Size, val density: Density) {
    EMULATOR(Size(866f * 2.75f, 363f * 2.75f), Density(2.75f)),
    PHONE(Size(1600f, 720f), Density(2f)),

    /** A small landscape phone: 640 × 360 dp at density 2.0. */
    SMALL(Size(1280f, 720f), Density(2f)),

    /**
     * The OPPO's landscape safe area (774 × 312 dp at density 2.0): its 1612 × 720 px screen less
     * the cutout side and the bars, so the HUD has the room it has there.
     */
    OPPO_SAFE(Size(1548f, 624f), Density(2f)),

    /**
     * The OPPO's landscape screen with the system bars hidden, less the cutout side: 774 × 360 dp
     * at density 2.0. At text ×1 the menus show here whole, with no cut and (but for long lists)
     * no scroll.
     */
    OPPO_IMMERSIVE(Size(1548f, 720f), Density(2f)),

    /** A short landscape safe area, 640 × 300 dp at density 2.0: at the largest text the fan is taller than the free band. */
    SHORT(Size(1280f, 600f), Density(2f)),

    /** A common FHD+ landscape phone: 2400 × 1080 px at density 2.625. */
    LARGE(Size(2400f, 1080f), Density(2.625f)),
}

/**
 * Runs a Compose UI test in a window of [screen]'s size and density (system font scale
 * [fontScale]) with the JVM default
 * locale set to [locale] (Compose resources follow it), restoring the locale afterwards.
 */
@OptIn(ExperimentalTestApi::class)
fun runAt(screen: TestScreen = TestScreen.EMULATOR, locale: String = "en", fontScale: Float = 1f, block: ComposeUiTest.() -> Unit) {
    val previous = Locale.getDefault()
    Locale.setDefault(Locale.forLanguageTag(locale))
    try {
        runSkikoComposeUiTest(screen.size, Density(screen.density.density, fontScale)) { block() }
    } finally {
        Locale.setDefault(previous)
    }
}
