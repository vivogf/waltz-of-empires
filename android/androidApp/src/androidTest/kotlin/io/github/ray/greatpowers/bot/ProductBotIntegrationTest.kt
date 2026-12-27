package io.github.ray.greatpowers.bot

import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.GreatPowersApplication
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.map.MapTestDriver
import io.github.ray.greatpowers.map.TestOutput
import io.github.ray.greatpowers.map.backToHome
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.RESULTS_NEXT_TAG
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ProductBotIntegrationTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun allPickerLevelsReachTheRealCoreSave() {
        launchSeeded().use { scenario ->
            try {
                for (level in listOf("easy", "normal", "hard")) {
                    scenario.backToHome()
                    rule.onNodeWithTag("btn:new-game").performClick()
                    rule.waitUntilAtLeastOneExists(hasTestTag("variant:classical"), 20_000)
                    rule.onNodeWithTag("variant:classical").performClick()
                    rule.onNodeWithTag("power:Italy").performClick()
                    rule.onNodeWithTag("btn:power-continue").performClick()
                    rule.onNodeWithTag("level:$level").performClick()
                    rule.onNodeWithTag("btn:start").performClick()
                    lateinit var app: GreatPowersApplication
                    scenario.onActivity { app = it.application as GreatPowersApplication }
                    rule.waitUntil(20_000) { app.game.state.value is GameUiState.Ready }
                    val ready = app.game.state.value as GameUiState.Ready
                    val levels = JSONObject(runBlocking { app.repository.save(ready.gameId) }).getJSONObject("botLevels")
                    assertEquals("Italy", ready.game.human)
                    for (nation in listOf("Austria", "England", "France", "Germany", "Russia", "Turkey")) {
                        assertEquals("$nation core save", level, levels.getString(nation))
                    }
                }
            } finally {
                scenario.backToHome()
            }
        }
    }

    @Test
    fun hardReadyKeepsMapInteractiveAndReachesSpring1902() {
        launchSeeded().use { scenario ->
            lateinit var app: GreatPowersApplication
            scenario.onActivity { app = it.application as GreatPowersApplication }
            try {
                scenario.backToHome()
                rule.onNodeWithTag("btn:new-game").performClick()
                rule.waitUntilAtLeastOneExists(hasTestTag("variant:classical"), 20_000)
                rule.onNodeWithTag("variant:classical").performClick()
                rule.onNodeWithTag("power:Italy").performClick()
                rule.onNodeWithTag("btn:power-continue").performClick()
                listOf("easy", "normal", "hard").forEach { rule.onNodeWithTag("level:$it").assertIsDisplayed() }
                TestOutput.screenshot("01-levels")
                rule.onNodeWithTag("level:hard").performClick()
                rule.onNodeWithTag("btn:start").performClick()
                val map = MapTestDriver(rule)
                map.waitReady()
                rule.waitUntil(20_000) { app.game.orders.value.entry != null }
                val before = (app.game.state.value as GameUiState.Ready).game
                map.zoomTo(2f) // At fit-screen there is intentionally no pan range.
                val start = map.viewState()
                // The spinner and the shimmer are endless animations: with the test clock advancing
                // on its own, the first idle sync after the tap returns only once they are gone,
                // i.e. after Advance (about 0.3 s on the emulator at animator scale 1). Step the
                // clock by hand until the busy frame is composed and captured.
                val tappedAt: Long
                val progress: Bitmap
                // No order is entered: Ready asks first, and End turn anyway starts the turn.
                rule.onNodeWithTag("btn:ready").performClick()
                rule.waitUntil(5_000) { app.game.readyConfirm.value != null }
                rule.waitForIdle()
                rule.mainClock.autoAdvance = false
                try {
                    tappedAt = SystemClock.elapsedRealtime()
                    rule.onNodeWithTag("btn:ready-confirm").performClick()
                    while (!app.game.orders.value.busy) {
                        assertTrue("Ready did not start", SystemClock.elapsedRealtime() - tappedAt < 1_000)
                        Thread.sleep(2)
                    }
                    rule.mainClock.advanceTimeByFrame()
                    rule.onNodeWithTag("ready-progress").assertIsDisplayed()
                    rule.onNodeWithTag("ready-badge").assertDoesNotExist()
                    Thread.sleep(50) // let the composed frame reach the screen
                    // Capture now, encode later: PNG compression can outlast the entire bot turn.
                    progress = screenshotNow()
                } finally {
                    rule.mainClock.autoAdvance = true
                }
                val progressMs = SystemClock.elapsedRealtime() - tappedAt
                assertTrue("progress screenshot took $progressMs ms", progressMs <= 1000)
                assertTrue("real hard Advance must still be running", app.game.orders.value.busy)
                map.drag(Offset(0f, 100f))
                val panned = map.viewState()
                assertTrue("map must move while hard bots think", abs(panned.offsetY - start.offsetY) > 30f)
                val pan = screenshotNow()
                saveScreenshot("02-progress", progress)
                saveScreenshot("03-panned", pan)
                rule.waitUntil(180_000) { !app.game.orders.value.busy }
                rule.waitForIdle()
                if (app.game.results.value != null) rule.onNodeWithTag(RESULTS_NEXT_TAG).performClick()
                val after = (app.game.state.value as GameUiState.Ready).game
                val moved = before.units.filter { it.nation != "Italy" }.map { it.nation }.distinct().filter { nation ->
                    before.units.filter { it.nation == nation }.map { it.province }.toSet() !=
                        after.units.filter { it.nation == nation }.map { it.province }.toSet()
                }
                assertTrue("at least three other nations moved: $moved", moved.size >= 3)
                assertEquals("Fall", after.phase.season)
                assertEquals(1901, after.phase.year)
                TestOutput.write("hard-ui-units.json", JSONObject()
                    .put("before", before.units.toString()).put("after", after.units.toString())
                    .put("movedNations", moved).put("progressScreenshotMs", progressMs)
                    .put("panStartedWhileBusy", true)
                    .put("panBefore", start.toString()).put("panAfter", panned.toString()).toString(2))
                repeat(6) {
                    val state = (app.game.state.value as GameUiState.Ready).game
                    if (state.phase.year >= 1902) return@repeat
                    rule.onNodeWithTag("btn:ready").performClick()
                    rule.waitForIdle()
                    if (app.game.readyConfirm.value != null) rule.onNodeWithTag("btn:ready-confirm").performClick()
                    rule.waitUntil(180_000) { !app.game.orders.value.busy }
                    rule.waitForIdle()
                    if (app.game.results.value != null) rule.onNodeWithTag(RESULTS_NEXT_TAG).performClick()
                }
                val final = (app.game.state.value as GameUiState.Ready).game
                assertEquals(1902, final.phase.year)
                assertEquals("Spring", final.phase.season)
                assertEquals("Movement", final.phase.type)
                rule.waitForIdle()
                rule.onNodeWithTag("phase-label").assertTextEquals("Spring 1902")
                TestOutput.screenshot("04-spring1902")
            } finally {
                scenario.backToHome()
            }
        }
    }

    private fun launchSeeded(): ActivityScenario<MainActivity> = ActivityScenario.launch(
        Intent(InstrumentationRegistry.getInstrumentation().targetContext, MainActivity::class.java).putExtra("seed", 1L),
    )

    /** The shared screenshot helper waits 600 ms; a fast host can finish Advance in that time. */
    private fun screenshotNow(): Bitmap =
        checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())

    private fun saveScreenshot(name: String, bitmap: Bitmap) {
        TestOutput.dir.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
