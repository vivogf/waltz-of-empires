package io.github.ray.greatpowers.shared

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.menu
import io.github.ray.greatpowers.shared.resources.ready_desc
import io.github.ray.greatpowers.shared.resources.tutorial_lesson_of
import io.github.ray.greatpowers.shared.resources.tutorial_title
import io.github.ray.greatpowers.shared.testing.ClassicalTutorialFakeEngine
import io.github.ray.greatpowers.shared.testing.FakeCoreEngine
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.tutorial.TutorialScenarios
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.COACH_MARK_TAG
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.GreatPowersApp
import io.github.ray.greatpowers.shared.ui.HomeStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.TutorialStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TutorialExitAndAccessibilityTest {
    @Test
    fun backFromLessonTwoClearsTheCoachAndStartsANewGame() = visitLessonTwo { navigator, game ->
        runOnIdle { assertTrue(navigator.back()) }
        waitUntilAtLeastOneExists(hasTestTag("home-title"), 10_000)
        assertEquals(AppMode.Home, navigator.mode)
        assertCoachGone()

        tap("btn:new-game")
        tap("variant:classical")
        tap("power:England")
        tap("btn:power-continue")
        tap("level:normal")
        tap("btn:start")
        waitUntil(timeoutMillis = 10_000) { game.state.value is GameUiState.Ready }
        waitUntilAtLeastOneExists(hasTestTag("unit:stp"), 10_000)
        assertEquals(AppMode.Game, navigator.mode)
        val state = assertIs<GameUiState.Ready>(game.state.value).game
        assertEquals("England", state.human)
        assertEquals(TutorialScenarios.SPRING_1901, state.phase)
        assertCoachGone()
    }

    @Test
    fun lessonTwoExposesEnglishSpokenLabels() = checkSpokenLabels("en")

    @Test
    fun lessonTwoExposesRussianSpokenLabels() = checkSpokenLabels("ru")

    private fun checkSpokenLabels(locale: String) = visitLessonTwo(locale) { _, _ ->
        val pane = onNodeWithTag(COACH_MARK_TAG, useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsProperties.PaneTitle]
        val (title, progress, ready, menu) = runBlocking {
            listOf(
                getString(Res.string.tutorial_title),
                getString(Res.string.tutorial_lesson_of, TutorialScenarios.LESSON_SUPPORT_HOLD, TutorialScenarios.TOTAL),
                getString(Res.string.ready_desc, 0, 2),
                getString(Res.string.menu),
            )
        }
        assertEquals("$title, $progress", pane)
        onNodeWithTag("btn:ready").assertContentDescriptionEquals(ready)
        onNodeWithTag("btn:menu").assertContentDescriptionEquals(menu)
        for (label in listOf(pane, ready, menu)) {
            assertEquals(locale == "ru", label.any { it in '\u0400'..'\u04ff' }, label)
        }
    }

    private fun visitLessonTwo(
        locale: String = "en",
        check: ComposeUiTest.(AppNavigator, GameStateHolder) -> Unit,
    ) = runAt(locale = locale) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = GameRepository(FakeCoreEngine())
            val home = HomeStateHolder(repo, scope)
            val game = GameStateHolder(repo, scope)
            val tutorialRepo = GameRepository(ClassicalTutorialFakeEngine())
            val settings = MemoryAppSettings(false)
            val tutorial = TutorialStateHolder(tutorialRepo, scope, settings)
            val navigator = AppNavigator()
            setContent { GreatPowersApp(home, navigator, game = game, settings = settings, tutorial = tutorial) }

            tap("btn:tutorial")
            waitUntilAtLeastOneExists(hasTestTag("tutorial:step-1"), 10_000)
            waitUntil(timeoutMillis = 10_000) { tutorial.game.orders.value.entry != null }
            tap("tutorial:next")
            waitUntilAtLeastOneExists(hasTestTag("tutorial:step-2"), 10_000)
            waitUntil(timeoutMillis = 10_000) { tutorial.game.orders.value.entry?.sources?.size == 2 }
            waitForIdle()
            check(navigator, game)
        } finally {
            scope.cancel()
        }
    }

    private fun ComposeUiTest.tap(tag: String) {
        waitUntilAtLeastOneExists(hasTestTag(tag), 10_000)
        onNodeWithTag(tag).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.assertCoachGone() {
        onNodeWithTag("screen:tutorial", useUnmergedTree = true).assertDoesNotExist()
        onNodeWithTag(COACH_MARK_TAG, useUnmergedTree = true).assertDoesNotExist()
    }
}
