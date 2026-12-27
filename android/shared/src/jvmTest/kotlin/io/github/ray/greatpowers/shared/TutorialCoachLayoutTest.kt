package io.github.ray.greatpowers.shared

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.unit.Density
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapViewStateKey
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.ClassicalTutorialFakeEngine
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.tutorial.TutorialScenarios
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.COACH_MARK_TAG
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GreatPowersApp
import io.github.ray.greatpowers.shared.ui.HomeStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.TutorialStateHolder
import io.github.ray.greatpowers.shared.ui.coachCardLayouts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * VAL-TUT-001: map gestures in the Brest tutorial lesson lay out the coach-mark card's texts a constant
 * number of times, not once (or many times) per gesture frame. On the real-Europe `classical`
 * tutorial the Glass lesson card is docked clear of the gesture band (TopStart in landscape,
 * TopCenter in portrait); dragging and pinching the free map area must move/zoom the map while
 * keeping the card fixed and avoiding per-frame text layout. The gestures copy OwnerFeelTest's
 * step 1 (a level drag, the drag back, a pinch out and back) on a phone-sized screen.
 */
@OptIn(ExperimentalTestApi::class)
class TutorialCoachLayoutTest {
    private fun ComposeUiTest.bounds(tag: String): Rect = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    @Test
    fun mapGesturesInBrestDoNotLayOutTheCardTextsPerFrame() = runAt(TestScreen.PHONE) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repo = GameRepository(ClassicalTutorialFakeEngine())
        val home = HomeStateHolder(repo, scope)
        val settings = MemoryAppSettings(false)
        val tutorial = TutorialStateHolder(repo, scope, settings)
        val game = GameStateHolder(repo, scope, settings = settings)
        val navigator = AppNavigator()
        setContent { GreatPowersApp(home, navigator, game = game, settings = settings, tutorial = tutorial) }
        home.load()
        waitUntilAtLeastOneExists(hasTestTag("btn:tutorial"), 5_000)
        runOnIdle {
            tutorial.start(TutorialScenarios.LESSON_LANDING)
            navigator.setMode(AppMode.Tutorial)
        }
        waitUntilAtLeastOneExists(hasTestTag("tutorial:step-${TutorialScenarios.LESSON_LANDING}"), 10_000)
        waitUntilAtLeastOneExists(hasTestTag("unit:lon"), 10_000)
        waitUntilAtLeastOneExists(hasTestTag("unit:bre"), 10_000)
        mainClock.advanceTimeBy(2_000)
        waitForIdle()

        val map = bounds(MAP_TAG)
        val card = bounds(COACH_MARK_TAG)
        val rail = bounds("rail")
        // The gestures run in the largest free band clear of the docked lesson card and right rail.
        val band = listOf(
            Rect(map.left, card.bottom, rail.left, map.bottom),
            Rect(map.left, map.top, minOf(card.left, rail.left), map.bottom),
            Rect(card.right, map.top, rail.left, map.bottom),
        ).filter { it.width > 0f && it.height > 0f }.maxBy { it.width * it.height }
        val cx = band.center.x - map.left
        val cy = band.center.y - map.top
        val reach = band.width * 0.4f
        val d = minOf(band.height, band.width) * 0.08f
        val g = minOf(band.height * 0.45f, band.width * 0.45f)
        fun view() = onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapViewStateKey]
        val before = coachCardLayouts
        val lon0 = bounds("unit:lon")
        val zoom0 = view().zoom
        var frames = 0

        onNodeWithTag(MAP_TAG).performTouchInput { swipe(Offset(cx + reach, cy), Offset(cx - reach, cy), 500) }
        frames += 500 / 16
        waitForIdle()
        val lon1 = bounds("unit:lon")
        assertTrue(lon1.left != lon0.left, "the level drag did not move the map: London $lon0 -> $lon1")
        assertEquals(card, bounds(COACH_MARK_TAG), "the docked lesson card moved during map drag")
        onNodeWithTag(MAP_TAG).performTouchInput { swipe(Offset(cx - reach, cy), Offset(cx + reach, cy), 500) }
        frames += 500 / 16
        waitForIdle()
        onNodeWithTag(MAP_TAG).performTouchInput { pinch(Offset(cx - d, cy), Offset(cx - g, cy), Offset(cx + d, cy), Offset(cx + g, cy), 400) }
        frames += 400 / 16
        waitForIdle()
        val zoomed = view().zoom / zoom0
        assertTrue(zoomed > 2f, "the pinch zoomed the map only ${zoomed}x")
        onNodeWithTag(MAP_TAG).performTouchInput { pinch(Offset(cx - g, cy), Offset(cx - d, cy), Offset(cx + g, cy), Offset(cx + d, cy), 400) }
        frames += 400 / 16
        waitForIdle()
        mainClock.advanceTimeBy(1_000)
        waitForIdle()

        val layouts = coachCardLayouts - before
        println("coach card layouts during $frames gesture frames: $layouts")
        assertTrue(layouts <= 2, "the coach card laid out its texts $layouts times during $frames gesture frames (allowed: 2)")
        scope.cancel()
    }

    @Test
    fun firstLessonCardSitsBelowTheRussianPortraitTopBar() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("ru"))
        try {
            runSkikoComposeUiTest(Size(768f, 1708f), Density(2f, 1f)) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                try {
                    val repo = GameRepository(ClassicalTutorialFakeEngine())
                    val home = HomeStateHolder(repo, scope)
                    val settings = MemoryAppSettings(false)
                    val tutorial = TutorialStateHolder(repo, scope, settings)
                    val game = GameStateHolder(repo, scope, settings = settings)
                    val navigator = AppNavigator()
                    setContent {
                        GreatPowersApp(home, navigator, game = game, settings = settings, tutorial = tutorial)
                    }
                    home.load()
                    waitUntilAtLeastOneExists(hasTestTag("btn:tutorial"), 5_000)
                    onNodeWithTag("btn:tutorial").performClick()
                    waitUntilAtLeastOneExists(hasTestTag("tutorial:step-1"), 10_000)
                    waitUntilAtLeastOneExists(hasTestTag("top-bar"), 10_000)
                    val card = bounds(COACH_MARK_TAG)
                    val bar = bounds("top-bar")
                    assertTrue(card.top >= bar.bottom - 0.5f, "lesson card $card overlaps top bar $bar")

                    onNodeWithTag("btn:menu").performClick()
                    waitUntilAtLeastOneExists(hasTestTag("sheet:menu"), 5_000)
                    onNodeWithTag(COACH_MARK_TAG).assertDoesNotExist()
                    runOnIdle { assertTrue(navigator.back()) }
                    waitUntilAtLeastOneExists(hasTestTag(COACH_MARK_TAG), 5_000)
                    assertEquals(card, bounds(COACH_MARK_TAG))
                } finally {
                    scope.cancel()
                }
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
