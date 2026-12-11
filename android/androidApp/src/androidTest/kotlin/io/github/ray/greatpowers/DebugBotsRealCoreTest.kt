package io.github.ray.greatpowers

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.ray.greatpowers.bridge.GoCoreEngine
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.model.NewGameConfig
import io.github.ray.greatpowers.shared.ui.DebugBotsStateHolder
import io.github.ray.greatpowers.shared.ui.DebugBotsUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The debug bots-only game driven through the UI with the real Go core. */
@RunWith(AndroidJUnit4::class)
class DebugBotsRealCoreTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    /** The navigator lives in the Application, so later tests would start on this screen. */
    @After
    fun backToHome() {
        rule.runOnUiThread { (rule.activity.application as GreatPowersApplication).navigator.back() }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun botGameReaches1905FromHome() {
        rule.onNodeWithTag("btn:debug-bots").performClick()
        rule.onNodeWithTag("btn:debug-run").performClick()
        rule.waitUntilAtLeastOneExists(hasTestTag("debug-status") and hasText("done 1905"), 300_000)
        rule.onNodeWithTag("phase-label").assertTextEquals("Fall 1905 Adjustment")
    }

    @Test
    fun realCoreErrorEndsAsFailedStateAndCoreKeepsWorking() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repo = GameRepository(GoCoreEngine())
        val bad = DebugBotsStateHolder(repo, scope, NewGameConfig(variant = "no-such-variant", seed = 1))
        bad.run()
        val failed = withTimeout(30_000) { bad.state.first { it is DebugBotsUiState.Failed } } as DebugBotsUiState.Failed
        assertTrue(failed.message, failed.message.startsWith("unknown_variant: "))
        assertEquals("cd24442", repo.version().godip)

        val good = DebugBotsStateHolder(repo, scope, untilYear = 1901)
        good.run()
        val done = withTimeout(120_000) { good.state.first { it is DebugBotsUiState.Done } } as DebugBotsUiState.Done
        assertEquals(1901, done.year)
        scope.cancel()
    }
}
