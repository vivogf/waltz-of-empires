package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.test.waitUntilExactlyOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.AnimSampleKey
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GreatPowersApp
import io.github.ray.greatpowers.shared.ui.HomeStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.RESULTS_NEXT_TAG
import io.github.ray.greatpowers.shared.ui.RESULTS_PANEL_TAG
import io.github.ray.greatpowers.shared.ui.SettingsScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Turn animation on the landscape Game screen, driven by the compose test clock.
 * VAL-ANIM-002, VAL-ANIM-015, VAL-ANIM-018, VAL-ANIM-019 (a, d).
 */
@OptIn(ExperimentalTestApi::class)
class AnimationPlaybackTest {
    /** No hide button while a turn plays: hidden, the skip button would be gone with the frame. */
    @Test
    fun noHideButtonDuringATurnAnimation() = runAt {
        val o = open("f-move")
        mainClock.autoAdvance = false
        onNodeWithTag("btn:hide-hud").assertExists()
        onNodeWithTag("btn:ready").performClick()
        waitUntil(timeoutMillis = 10_000) { o.game.playback.value != null }
        mainClock.advanceTimeByFrame()
        onNodeWithTag("btn:skip-anim").assertExists()
        onNodeWithTag("btn:hide-hud").assertDoesNotExist()
    }

    /** A hide tapped while the turn is computed (before it plays) leaves Skip on screen. */
    @Test
    fun skipShowsWhenTheFrameWasHiddenDuringTheAdvance() = runAt {
        val o = open("f-move")
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        o.engine.advanceGate = gate
        onNodeWithTag("btn:ready").performClick()
        waitUntil(timeoutMillis = 10_000) { o.game.orders.value.busy }
        waitForIdle()
        onNodeWithTag("btn:hide-hud").performClick()
        waitForIdle()
        assertTrue(o.game.hudHidden.value, "the hide tap did not hide")
        mainClock.autoAdvance = false
        gate.complete(Unit)
        waitUntil(timeoutMillis = 10_000) { o.game.playback.value != null }
        mainClock.advanceTimeByFrame()
        onNodeWithTag("btn:skip-anim").assertExists()
        onNodeWithTag("btn:skip-anim").performClick()
        o.scope.cancel()
    }

    @Test
    fun skipStaysUntilTheMotionEndsThenReadyEnables() = runAt {
        val o = open("f-move")
        mainClock.autoAdvance = false
        onNodeWithTag("btn:ready").performClick()
        waitUntil(timeoutMillis = 10_000) { o.game.playback.value != null }
        // autoAdvance is off, so the StateFlow update is invisible until a frame runs.
        mainClock.advanceTimeByFrame()
        onNodeWithTag("btn:skip-anim").assertExists()
        mainClock.advanceTimeBy(800)
        onNodeWithTag("btn:skip-anim").assertExists()
        // The product clock is frozen by manualAnimTime. Past the motion step, Skip goes away.
        o.game.manualAnimTime = 2_000
        // With autoAdvance off, the effect that ends a frozen animation runs only on a frame.
        waitUntil(timeoutMillis = 5_000) {
            mainClock.advanceTimeByFrame()
            o.game.playback.value == null
        }
        mainClock.advanceTimeByFrame()
        onNodeWithTag("btn:skip-anim").assertDoesNotExist()
        waitUntil(timeoutMillis = 5_000) { !o.game.orders.value.busy }
        // The turn results panel comes first; Ready returns after «Дальше».
        mainClock.advanceTimeByFrame()
        onNodeWithTag(RESULTS_PANEL_TAG).assertExists()
        onNodeWithTag("btn:ready").assertDoesNotExist()
        onNodeWithTag(RESULTS_NEXT_TAG).performClick()
        mainClock.advanceTimeByFrame()
        onNodeWithTag("btn:ready").assertExists()
        onNodeWithTag("phase-label").assertTextEquals("Fall 1901")
        o.scope.cancel()
    }

    @Test
    fun skipJumpsToTheConvoyResultWithinOneStep() = runAt {
        val o = open("f-convoy-sc")
        mainClock.autoAdvance = false
        onNodeWithTag("btn:ready").performClick()
        waitUntil(timeoutMillis = 10_000) { o.game.playback.value != null }
        mainClock.advanceTimeByFrame()
        val legal = o.engine.legalCalls
        val states = o.engine.stateCalls
        val saves = o.engine.saveCalls
        mainClock.advanceTimeBy(200)
        onNodeWithTag("btn:skip-anim").assertExists()
        assertEquals(legal, o.engine.legalCalls)
        assertEquals(states, o.engine.stateCalls)
        assertEquals(saves, o.engine.saveCalls)
        onNodeWithTag("btn:skip-anim").performClick()
        mainClock.advanceTimeBy(100)
        waitUntilDoesNotExist(hasTestTag("btn:skip-anim"), 5_000)
        waitUntil(timeoutMillis = 5_000) { !o.game.orders.value.busy }
        // The next order tree is loaded only after the animation ends.
        assertEquals(legal + 1, o.engine.legalCalls)
        assertEquals(states, o.engine.stateCalls)
        assertEquals(saves, o.engine.saveCalls)
        onNodeWithTag("phase-label").assertTextEquals("Fall 1901")
        // The turn results draw on the board the phase started on; «Дальше» shows the new one.
        onNodeWithTag(io.github.ray.greatpowers.shared.ui.RESULTS_NEXT_TAG).performClick()
        mainClock.advanceTimeBy(100)
        onNodeWithTag("phase-label").assertTextEquals("Winter 1901 Adjustment")
        onNodeWithTag("unit:nwy").assertExists()
        val after = (o.game.state.value as io.github.ray.greatpowers.shared.ui.GameUiState.Ready).game
        assertEquals("England", after.control["nwy"])
        o.scope.cancel()
    }

    @Test
    fun playingTheAnimationDoesNotCallStateLegalOrSave() = runAt {
        val o = open("f-convoy-sc")
        mainClock.autoAdvance = false
        onNodeWithTag("btn:ready").performClick()
        waitUntil(timeoutMillis = 10_000) { o.game.playback.value != null }
        mainClock.advanceTimeByFrame()
        val legal = o.engine.legalCalls
        mainClock.advanceTimeBy(400)
        onNodeWithTag("btn:skip-anim").assertExists()
        assertEquals(legal, o.engine.legalCalls)
        assertEquals(0, o.engine.stateCalls)
        assertEquals(0, o.engine.saveCalls)
        assertTrue(o.game.playback.value != null)
        o.scope.cancel()
    }

    /** A running animation must not rewrite the semantics tree on every frame. */
    @Test
    fun runningSampleStaysOutOfSemantics() = runAt {
        val o = open("f-convoy-sc")
        onNodeWithTag("btn:ready").performClick()
        waitUntil(timeoutMillis = 10_000) { o.game.playback.value != null }
        waitForIdle()
        assertTrue(onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[AnimSampleKey] != null, "frozen sample missing")
        mainClock.autoAdvance = false
        o.game.manualAnimTime = null
        mainClock.advanceTimeBy(100)
        assertTrue(o.game.playback.value != null, "animation ended before the check")
        assertNull(onNodeWithTag(MAP_TAG).fetchSemanticsNode().config.getOrElseNullable(AnimSampleKey) { null })
        o.scope.cancel()
    }

    @Test
    fun animationOffShowsTheFinalPhaseAndNoSkip() = runAt {
        val o = open("f-move", animation = false)
        mainClock.autoAdvance = false
        onNodeWithTag("btn:ready").performClick()
        mainClock.advanceTimeBy(500)
        waitUntil(timeoutMillis = 10_000) { (o.game.state.value as? io.github.ray.greatpowers.shared.ui.GameUiState.Ready)?.game?.phase?.type == "Movement" && (o.game.state.value as io.github.ray.greatpowers.shared.ui.GameUiState.Ready).game.phase.season == "Fall" }
        onNodeWithTag("btn:skip-anim").assertDoesNotExist()
        assertNull(o.game.playback.value)
        onNodeWithTag("phase-label").assertTextEquals("Spring 1901")
        // The turn results draw on the board the phase started on; «Дальше» shows the new one.
        onNodeWithTag(io.github.ray.greatpowers.shared.ui.RESULTS_NEXT_TAG).performClick()
        mainClock.advanceTimeBy(100)
        onNodeWithTag("phase-label").assertTextEquals("Fall 1901")
        onNodeWithTag("unit:wal").assertExists()
        o.scope.cancel()
    }

    @Test
    fun settingsSwitchDefaultsOnAndTurnsAnimationOff() = runAt {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = ScenarioFakeEngine()
        val repo = GameRepository(engine)
        val settings = MemoryAppSettings()
        val game = GameStateHolder(repo, scope, settings = settings)
        val home = HomeStateHolder(repo, scope)
        setContent { GreatPowersApp(home, AppNavigator(), game = game, settings = settings) }
        home.load()
        waitUntilExactlyOneExists(hasTestTag("btn:settings"), 10_000)
        onNodeWithTag("btn:settings").performClick()
        onNodeWithTag("setting:animation-value").assertTextEquals("On")
        onNodeWithTag("setting:animation").performScrollTo().performClick()
        onNodeWithTag("setting:animation-value").assertTextEquals("Off")
        assertEquals(false, settings.animation.value)
        onNodeWithTag("btn:back").performClick()
        onNodeWithTag("btn:settings").assertExists()
        scope.cancel()
    }

    @Test
    fun audioSwitchesAreIndependent() = runAt {
        val settings = MemoryAppSettings()
        setContent { MaterialTheme { Surface { SettingsScreen(settings, onBack = {}, Modifier.fillMaxSize()) } } }
        onNodeWithTag("setting:music").performScrollTo().performClick()
        assertEquals(false, settings.music.value)
        assertEquals(true, settings.soundEffects.value)
        onNodeWithTag("setting:sound-effects").performScrollTo().performClick()
        onNodeWithTag("setting:music").performScrollTo().performClick()
        assertEquals(true, settings.music.value)
        assertEquals(false, settings.soundEffects.value)
    }

    /** The landscape Settings screen keeps its title on one line beside the switch. */
    @Test
    fun settingsScreenLaysOutInLandscape() = runAt {
        setContent { MaterialTheme { Surface { SettingsScreen(MemoryAppSettings(), onBack = {}, Modifier.fillMaxSize()) } } }
        val title = onNodeWithTag("settings-title").fetchSemanticsNode().boundsInRoot
        val label = onNodeWithTag("settings-animation-label").fetchSemanticsNode().boundsInRoot
        val switch = onNodeWithTag("setting:animation").fetchSemanticsNode().boundsInRoot
        assertTrue(title.width > title.height * 2, "title wraps: $title")
        assertTrue(label.width > label.height, "label squeezed: $label")
        assertTrue(label.right <= switch.left, "label overlaps the switch: $label $switch")
    }
    private class Opened(val game: GameStateHolder, val engine: ScenarioFakeEngine, val scope: CoroutineScope)

    private fun androidx.compose.ui.test.ComposeUiTest.open(scenario: String, animation: Boolean = true): Opened {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = ScenarioFakeEngine()
        val game = GameStateHolder(GameRepository(engine), scope, settings = MemoryAppSettings(animation)).apply {
            pickGuardMs = 0
            // Freeze the product clock. These tests step time themselves.
            manualAnimTime = 0
        }
        game.load(Scenarios.save(scenario))
        setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize()) } } }
        waitUntilExactlyOneExists(hasTestTag("btn:ready"), 10_000)
        return Opened(game, engine, scope)
    }
}
