package io.github.ray.greatpowers.shared

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.testing.BotGameFakeEngine
import io.github.ray.greatpowers.shared.testing.FakeCoreEngine
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.DebugBotsStateHolder
import io.github.ray.greatpowers.shared.ui.DebugBotsScreen
import io.github.ray.greatpowers.shared.ui.DebugBotsUiState
import io.github.ray.greatpowers.shared.ui.GreatPowersApp
import io.github.ray.greatpowers.shared.ui.HomeStateHolder
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.Overlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalTestApi::class)
class DebugBotsScreenTest {
    @Test
    fun russianResultUsesLocalizedPhaseWords() = runAt(locale = "ru") {
        setContent {
            DebugBotsScreen(
                DebugBotsUiState.Done(
                    PhaseDto(1905, "Fall", "Adjustment"), 1905, "",
                ),
                onRun = {},
            )
        }
        onNodeWithTag("phase-label").assertTextEquals("Осень 1905 Строительство")
        onNodeWithTag("debug-status").assertTextEquals("done 1905")
    }

    @Test
    fun homeHasNoDebugEntryWithoutDebugHolder() = runComposeUiTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        setContent { GreatPowersApp(HomeStateHolder(GameRepository(FakeCoreEngine()), scope)) }
        onNodeWithTag("home-title").assertExists()
        onNodeWithTag("btn:debug-bots").assertDoesNotExist()
        scope.cancel()
    }

    @Test
    fun runsTheBotGameFromHomeAndShowsTheResult() = runComposeUiTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repo = GameRepository(BotGameFakeEngine())
        val navigator = AppNavigator()
        setContent {
            GreatPowersApp(HomeStateHolder(repo, scope), navigator, DebugBotsStateHolder(repo, scope))
        }
        onNodeWithTag("btn:debug-bots").performClick()
        onNodeWithTag("debug-status").assertTextEquals("idle")
        onNodeWithTag("btn:debug-run").performClick()
        waitUntilAtLeastOneExists(hasTestTag("debug-status") and hasText("done 1905"), 10_000)
        onNodeWithTag("phase-label").assertTextEquals("Fall 1905 Adjustment")
        assertEquals(true, navigator.back())
        assertEquals(AppMode.Home, navigator.shown)
        assertFalse(navigator.back())
        scope.cancel()
    }

    @Test
    fun showsCoreErrorInsteadOfCrashing() = runComposeUiTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repo = GameRepository(BotGameFakeEngine(failAt = 2, error = "unknown_game: g1"))
        setContent {
            GreatPowersApp(HomeStateHolder(repo, scope), AppNavigator(AppMode.DebugBots), DebugBotsStateHolder(repo, scope))
        }
        onNodeWithTag("btn:debug-run").performClick()
        waitUntilAtLeastOneExists(hasTestTag("debug-status") and hasText("error: unknown_game: g1"), 10_000)
        onNodeWithTag("phase-label").assertTextEquals("Spring 1901 Movement")
        onNodeWithTag("btn:debug-run").assertExists()
        scope.cancel()
    }
}
