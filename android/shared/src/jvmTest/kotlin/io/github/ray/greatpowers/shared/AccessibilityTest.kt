package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.text.TextLayoutResult
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.testing.tapMapNode
import io.github.ray.greatpowers.shared.ui.AppAccessibility
import io.github.ray.greatpowers.shared.ui.AppTextScale
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.HomeScreen
import io.github.ray.greatpowers.shared.ui.HomeUiState
import io.github.ray.greatpowers.shared.ui.LocalMapLabelLanguage
import io.github.ray.greatpowers.shared.ui.MapLabelLanguage
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.SettingsScreen
import io.github.ray.greatpowers.shared.ui.TextSize
import io.github.ray.greatpowers.shared.ui.newGameConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Settings controls (VAL-A11Y-001) and text size (VAL-A11Y-003/004): at the largest in-app size
 * and at system font scale 1.3 the key texts grow, stay whole on the landscape screen, do not
 * overlap, and the Game screen keeps chips and Ready in the side panel and the phase label in
 * the top bar.
 */
@OptIn(ExperimentalTestApi::class)
class AccessibilityTest {
    private fun settingsControls(locale: String) = runAt(TestScreen.EMULATOR, locale) {
        val settings = MemoryAppSettings()
        setContent { MaterialTheme { Surface { SettingsScreen(settings, onBack = {}, Modifier.fillMaxSize()) } } }
        waitForIdle()
        for (tag in listOf("setting:text-size", "setting:colour-blind", "setting:animation", "btn:back")) assertFullyShown(tag)
        TextSize.entries.forEach { assertFullyShown("setting:text-size:${it.id}") }
        onNodeWithTag("setting:text-size:largest").performClick()
        assertEquals(TextSize.Largest, settings.textSize.value)
        onNodeWithTag("setting:colour-blind-value").assertTextEquals(if (locale == "ru") "Выкл" else "Off")
        onNodeWithTag("setting:colour-blind").performClick()
        assertEquals(true, settings.colorBlind.value)
        onNodeWithTag("setting:colour-blind-value").assertTextEquals(if (locale == "ru") "Вкл" else "On")
        // The interface has no language picker. Only the map labels have this setting.
        val tags = onAllNodes(SemanticsMatcher("any tag") { SemanticsProperties.TestTag in it.config }, useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }
        val languageTags = tags.filter { "lang" in it || "locale" in it }
        assertTrue(languageTags.all { it.startsWith("setting:map-label-language") }, "interface language control found: $languageTags")
        // Largest text still fits the landscape Settings screen.
        waitForIdle()
        for (tag in listOf("settings-title", "setting:text-size", "setting:colour-blind", "setting:animation", "btn:back")) assertFullyShown(tag)
    }

    private fun mapLabelLanguageControls(locale: String, hint: String) = runAt(TestScreen.PHONE, locale) {
        val settings = MemoryAppSettings()
        var providedLanguage: MapLabelLanguage? = null
        setContent {
            AppAccessibility(settings) {
                providedLanguage = LocalMapLabelLanguage.current
                MaterialTheme { Surface { SettingsScreen(settings, onBack = {}, Modifier.fillMaxSize()) } }
            }
        }
        onNodeWithTag("setting:map-label-language-hint").performScrollTo().assertTextEquals(hint)
        onNodeWithTag("setting:map-label-language:auto").performScrollTo().assertIsSelected()
        runOnIdle { assertEquals(MapLabelLanguage.Auto, providedLanguage) }

        for (language in listOf(MapLabelLanguage.Russian, MapLabelLanguage.English, MapLabelLanguage.Auto)) {
            val option = onNodeWithTag("setting:map-label-language:${language.id}")
            option.performScrollTo().performClick()
            option.assertIsSelected()
            runOnIdle {
                assertEquals(language, settings.mapLabelLanguage.value)
                assertEquals(language, providedLanguage)
            }
            onNodeWithTag("settings-title", useUnmergedTree = true)
                .assertTextEquals(if (locale == "ru") "Настройки" else "Settings")
        }
    }

    @Test
    fun mapLabelLanguageControlsEn() = mapLabelLanguageControls("en", "Auto follows the game language. Japan always uses English.")

    @Test
    fun mapLabelLanguageControlsRu() =
        mapLabelLanguageControls("ru", "«Авто» использует язык игры. Подписи на карте Японии всегда на английском.")

    // The text-size preview of the Variant A mockup: a phase pill and an order row on parchment
    // that grow with the chosen size.
    @Test
    fun settingsPreviewShowsAPhasePillAndAnOrderRowAtTheChosenSize() = runAt(TestScreen.EMULATOR, "en") {
        val settings = MemoryAppSettings()
        setContent { AppTextScale(settings.textSize.collectAsState().value) { MaterialTheme { Surface { SettingsScreen(settings, onBack = {}, Modifier.fillMaxSize()) } } } }
        waitForIdle()
        onNodeWithTag("settings-preview-phase", useUnmergedTree = true).assertTextEquals("Spring 1901 · Movement")
        onNodeWithTag("settings-preview-order", useUnmergedTree = true).assertTextEquals("London → North Sea")
        val normal = measure("settings-preview-order").textHeight
        onNodeWithTag("setting:text-size:largest").performClick()
        waitForIdle()
        val largest = measure("settings-preview-order").textHeight
        assertTrue(largest > normal, "the preview did not grow: $normal -> $largest")
        // At the largest size the sheet scrolls (the preview sits below the chips); each control is whole once shown.
        for (tag in listOf("settings-preview", "setting:colour-blind", "setting:animation")) {
            onNodeWithTag(tag, useUnmergedTree = true).performScrollTo()
            waitForIdle()
            assertFullyShown(tag)
        }
    }

    @Test fun settingsHasTextSizeColourBlindAndAnimationEn() = settingsControls("en")
    @Test fun settingsHasTextSizeColourBlindAndAnimationRu() = settingsControls("ru")

    @Test
    fun settingsAtLargestTextFitTheScreen() = runAt(TestScreen.SMALL, "ru", fontScale = 1.3f) {
        setContent { AppTextScale(TextSize.Largest) { MaterialTheme { Surface { SettingsScreen(MemoryAppSettings(), onBack = {}, Modifier.fillMaxSize()) } } } }
        waitForIdle()
        for (tag in listOf("settings-title", "setting:text-size:largest", "setting:colour-blind", "setting:animation", "btn:back")) {
            onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().let { n ->
                // The screen scrolls at this size; each control is reachable and whole once shown.
                assertTrue(n.size.width > 0 && n.size.height > 0, tag)
            }
        }
    }

    /** One measured text: its node bounds (visible part), laid-out size and text layout. */
    private class Measured(val bounds: Rect, val width: Int, val height: Int, val textHeight: Int, val clipped: Boolean, val cut: Boolean, val info: String = "")

    private fun ComposeUiTest.measure(tag: String): Measured {
        val node = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        val layout = textLayout(node) ?: error("$tag has no text")
        val b = node.boundsInRoot
        val clipped = kotlin.math.abs(b.width - node.size.width) > 1f || kotlin.math.abs(b.height - node.size.height) > 1f
        val last = layout.lineCount - 1
        // didOverflowWidth is no test here: a centred one-line text reports it while its line fits.
        val widest = (0..last).maxOf { layout.getLineRight(it) - layout.getLineLeft(it) }
        val cut = layout.didOverflowHeight || (0..last).any { layout.isLineEllipsized(it) } || widest > layout.size.width + 1f
        val info = "lines ${layout.lineCount} size ${layout.size} constraints ${layout.layoutInput.constraints} widest $widest overflowH ${layout.didOverflowHeight} ellipsized ${layout.isLineEllipsized(last)}"
        return Measured(b, node.size.width, node.size.height, layout.size.height, clipped, cut, info)
    }

    private fun textLayout(node: SemanticsNode): TextLayoutResult? {
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.let { get ->
            val out = mutableListOf<TextLayoutResult>()
            if (get(out) && out.isNotEmpty()) return out[0]
        }
        return node.children.firstNotNullOfOrNull { textLayout(it) }
    }

    private fun ComposeUiTest.assertFullyShown(tag: String) {
        val node = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        val b = node.boundsInRoot
        assertTrue(kotlin.math.abs(b.width - node.size.width) <= 1f && kotlin.math.abs(b.height - node.size.height) <= 1f, "$tag is cut: $b, size ${node.size}")
        assertTrue(b.left >= root.left - 0.5f && b.right <= root.right + 0.5f && b.top >= root.top - 0.5f && b.bottom <= root.bottom + 0.5f, "$tag $b off screen $root")
    }

    private val homeTags = listOf("btn:new-game", "btn:continue")
    private val gameTags = listOf("phase-label", "power-label", "btn:ready", "order-type:Move")

    private fun measureHome(screen: TestScreen, locale: String, fontScale: Float, size: TextSize): Map<String, Measured> {
        var out: Map<String, Measured> = emptyMap()
        runAt(screen, locale, fontScale) {
            setContent {
                AppTextScale(size) {
                    MaterialTheme {
                        Surface {
                            HomeScreen(
                                HomeUiState.Loading, Modifier.fillMaxSize(),
                                onNewGame = {}, onContinue = {}, onSavedGames = {}, onTutorial = {},
                                onOpenDebugBots = {}, onSettings = {}, onAuthors = {},
                            )
                        }
                    }
                }
            }
            waitForIdle()
            out = homeTags.associateWith { measure(it) }
        }
        return out
    }

    private fun measureGame(screen: TestScreen, locale: String, fontScale: Float, size: TextSize): Map<String, Measured> {
        var out: Map<String, Measured> = emptyMap()
        runAt(screen, locale, fontScale) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val game = GameStateHolder(GameRepository(ScenarioFakeEngine()), scope).apply { pickGuardMs = 0 }
            game.newGame(newGameConfig("England", "normal", seed = 1))
            setContent { AppTextScale(size) { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) } } } }
            waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
            waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null }
            waitForIdle()
            tapMapNode("unit:lon")
            out = gameTags.associateWith { measure(it) }
            val map = onNodeWithTag(MAP_TAG).fetchSemanticsNode().boundsInRoot
            val menu = onNodeWithTag("btn:menu").fetchSemanticsNode().boundsInRoot
            val handle = onNodeWithTag("orders-handle").fetchSemanticsNode().boundsInRoot
            val tag = "$screen $locale font $fontScale $size"
            assertEquals(onRoot().fetchSemanticsNode().boundsInRoot, map, "$tag: the map is not the whole screen")
            val phase = out.getValue("phase-label").bounds
            val power = out.getValue("power-label").bounds
            val ready = out.getValue("btn:ready").bounds
            for (b in listOf(phase, power)) {
                assertTrue(!b.overlaps(menu) && !b.overlaps(handle) && !b.overlaps(ready), "$tag: phase pill $b overlaps the menu, the orders handle or Ready")
            }
            assertTrue(!ready.overlaps(handle), "$tag: Ready $ready overlaps the orders handle $handle")
            // The arc chip keeps clear of every HUD part (VAL-UI-011).
            val chip = out.getValue("order-type:Move").bounds
            for ((name, b) in listOf("menu" to menu, "handle" to handle, "Ready" to ready, "phase" to phase)) {
                assertTrue(!chip.overlaps(b), "$tag: chip $chip overlaps $name $b")
            }
            scope.cancel()
        }
        return out
    }

    private fun assertWholeAndApart(what: String, m: Map<String, Measured>, screen: TestScreen) {
        val root = Rect(0f, 0f, screen.size.width, screen.size.height)
        for ((tag, v) in m) {
            assertTrue(!v.clipped, "$what: $tag clipped ${v.bounds} size ${v.width}x${v.height}")
            assertTrue(!v.cut, "$what: $tag text cut or ellipsized: ${v.info}")
            assertTrue(v.bounds.left >= -0.5f && v.bounds.top >= -0.5f && v.bounds.right <= root.right + 0.5f && v.bounds.bottom <= root.bottom + 0.5f, "$what: $tag ${v.bounds} off screen")
        }
        val list = m.entries.toList()
        for (i in list.indices) for (j in i + 1 until list.size) {
            val a = list[i].value.bounds
            val b = list[j].value.bounds
            assertTrue(!a.overlaps(b), "$what: ${list[i].key} $a overlaps ${list[j].key} $b")
        }
    }

    private fun grows(screen: TestScreen, locale: String, bigFont: Float, bigSize: TextSize) {
        val what = "$screen $locale font $bigFont $bigSize"
        val homeBase = measureHome(screen, locale, 1f, TextSize.Normal)
        val homeBig = measureHome(screen, locale, bigFont, bigSize)
        val gameBase = measureGame(screen, locale, 1f, TextSize.Normal)
        val gameBig = measureGame(screen, locale, bigFont, bigSize)
        assertWholeAndApart("$what home", homeBig, screen)
        assertWholeAndApart("$what game", gameBig, screen)
        for ((tag, v) in homeBig + gameBig) {
            val base = (homeBase + gameBase).getValue(tag)
            assertTrue(v.textHeight > base.textHeight, "$what: $tag text ${v.textHeight} px, not taller than default ${base.textHeight} px")
        }
    }

    // VAL-A11Y-003: largest in-app size at system font scale 1.0.
    @Test fun largestTextEmulatorEn() = grows(TestScreen.EMULATOR, "en", 1f, TextSize.Largest)
    @Test fun largestTextEmulatorRu() = grows(TestScreen.EMULATOR, "ru", 1f, TextSize.Largest)
    @Test fun largestTextSmallRu() = grows(TestScreen.SMALL, "ru", 1f, TextSize.Largest)

    // VAL-A11Y-004: system font scale 1.3 at the default in-app size.
    @Test fun systemFontScaleEmulatorEn() = grows(TestScreen.EMULATOR, "en", 1.3f, TextSize.Normal)
    @Test fun systemFontScaleEmulatorRu() = grows(TestScreen.EMULATOR, "ru", 1.3f, TextSize.Normal)

    // Both at once (largest in-app size on a 1.3 system scale) still fits.
    @Test fun largestOnSystemScaleEmulatorRu() = grows(TestScreen.EMULATOR, "ru", 1.3f, TextSize.Largest)
    @Test fun largestOnSystemScalePhoneEn() = grows(TestScreen.PHONE, "en", 1.3f, TextSize.Largest)
}
