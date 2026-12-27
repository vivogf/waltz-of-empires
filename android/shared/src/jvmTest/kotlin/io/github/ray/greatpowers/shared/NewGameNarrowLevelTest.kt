package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.ray.greatpowers.shared.model.NewGameConfig
import io.github.ray.greatpowers.shared.testing.fixtureVariants
import io.github.ray.greatpowers.shared.ui.AppTheme
import io.github.ray.greatpowers.shared.ui.LocalOverlayBounds
import io.github.ray.greatpowers.shared.ui.MenuSheet
import io.github.ray.greatpowers.shared.ui.NewGameDraft
import io.github.ray.greatpowers.shared.ui.NewGameScreen
import io.github.ray.greatpowers.shared.ui.Overlay
import io.github.ray.greatpowers.shared.ui.OverlayBounds
import io.github.ray.greatpowers.shared.ui.SheetContent
import io.github.ray.greatpowers.shared.ui.SheetSide
import io.github.ray.greatpowers.shared.ui.VariantsLoad
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class NewGameNarrowLevelTest {
    @Test
    fun difficultyAndStartAreReachableInA400DpWindow() = runSkikoComposeUiTest(Size(600f, 1200f), Density(1.5f)) {
        val variants = VariantsLoad.Loaded(fixtureVariants())
        var started: NewGameConfig? = null
        setContent {
            var draft by remember { mutableStateOf(NewGameDraft(variant = "classical", power = "England")) }
            AppTheme {
                CompositionLocalProvider(LocalOverlayBounds provides remember { OverlayBounds() }) {
                    Box(Modifier.fillMaxSize()) {
                        MenuSheet(Overlay.NewGame, SheetSide.Bottom, onClose = {}) {
                            NewGameScreen(variants, draft, { draft = it }, SheetContent, seed = 1, onStart = { started = it })
                        }
                    }
                }
            }
        }
        val hard = onNodeWithTag("level:hard")
        hard.assertIsDisplayed()
        assertTrue(hard.fetchSemanticsNode().boundsInRoot.width >= 48f * 1.5f)
        hard.performTouchInput { click() }
        hard.assertIsSelected()
        onNodeWithTag("btn:start").performScrollTo().assertIsDisplayed().performTouchInput { click() }
        assertEquals("hard", started?.botLevel)
    }
}
