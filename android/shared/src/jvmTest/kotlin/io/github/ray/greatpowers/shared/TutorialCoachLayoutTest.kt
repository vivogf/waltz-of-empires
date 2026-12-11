package io.github.ray.greatpowers.shared

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.TutorialFakeEngine
import io.github.ray.greatpowers.shared.testing.runAt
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
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * VAL-TUT-001: map gestures in tutorial step 1 lay out the coach-mark card's texts a constant
 * number of times, not once (or many times) per gesture frame. The card follows the moving map
 * (it keeps clear of London), so every gesture frame places it again; its texts must not be
 * measured again for that. The gestures copy OwnerFeelTest's step 1 (a level drag, the drag back,
 * a pinch out by 3.75× and back) on a phone-sized screen.
 */
@OptIn(ExperimentalTestApi::class)
class TutorialCoachLayoutTest {
    private fun ComposeUiTest.bounds(tag: String): Rect = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    @Test
    fun mapGesturesInStepOneDoNotLayOutTheCardTextsPerFrame() = runAt(TestScreen.PHONE) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repo = GameRepository(TutorialFakeEngine())
        val home = HomeStateHolder(repo, scope)
        val settings = MemoryAppSettings(false)
        val tutorial = TutorialStateHolder(repo, scope, settings)
        val game = GameStateHolder(repo, scope, settings = settings)
        setContent { GreatPowersApp(home, AppNavigator(), game = game, settings = settings, tutorial = tutorial) }
        home.load()
        waitUntilAtLeastOneExists(hasTestTag("btn:tutorial"), 5_000)
        onNodeWithTag("btn:tutorial").performClick()
        waitUntilAtLeastOneExists(hasTestTag("tutorial:step-1"), 10_000)
        waitUntilAtLeastOneExists(hasTestTag("unit:lon"), 10_000)
        mainClock.advanceTimeBy(2_000)
        waitForIdle()

        val map = bounds(MAP_TAG)
        val card = bounds(COACH_MARK_TAG)
        // The gestures run in the widest free band beside the card: a touch on the card is the card's.
        val band = if (card.left - map.left >= map.right - card.right) Rect(map.left, map.top, card.left, map.bottom) else Rect(card.right, map.top, map.right, map.bottom)
        val cx = band.center.x - map.left
        val cy = map.height * 0.5f
        val reach = band.width * 0.4f
        val d = map.height * 0.08f
        val g = minOf(map.height * 0.30f, band.width * 0.45f)
        fun spread() = (bounds("unit:par").center - bounds("unit:lon").center).getDistance()
        val before = coachCardLayouts
        val lon0 = bounds("unit:lon")
        val spread0 = spread()
        var frames = 0

        onNodeWithTag(MAP_TAG).performTouchInput { swipe(Offset(cx + reach, cy), Offset(cx - reach, cy), 500) }
        frames += 500 / 16
        waitForIdle()
        val lon1 = bounds("unit:lon")
        assertTrue(lon1.left != lon0.left, "the level drag did not move the map: London $lon0 -> $lon1")
        assertTrue(!bounds(COACH_MARK_TAG).overlaps(lon1), "after the drag the card ${bounds(COACH_MARK_TAG)} covers London $lon1")
        onNodeWithTag(MAP_TAG).performTouchInput { swipe(Offset(cx - reach, cy), Offset(cx + reach, cy), 500) }
        frames += 500 / 16
        waitForIdle()
        onNodeWithTag(MAP_TAG).performTouchInput { pinch(Offset(cx - d, cy), Offset(cx - g, cy), Offset(cx + d, cy), Offset(cx + g, cy), 400) }
        frames += 400 / 16
        waitForIdle()
        val zoomed = spread() / spread0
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
}
