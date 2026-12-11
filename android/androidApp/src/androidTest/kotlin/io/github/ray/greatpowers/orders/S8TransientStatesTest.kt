package io.github.ray.greatpowers.orders

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.map.TestOutput
import io.github.ray.greatpowers.map.withAppLocale
import io.github.ray.greatpowers.shared.model.NewGameConfig
import io.github.ray.greatpowers.shared.ui.READY_BADGE_TAG
import io.github.ray.greatpowers.shared.ui.READY_PROGRESS_TAG
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The two transient states of the mockup (VAL-UI-025 "ordered" and "ready"): the order pill
 * after an order is entered, and Ready's progress while the bots think. Screenshots
 * `s8-state-<locale>-ordered.png` and `s8-state-<locale>-ready.png` go to the additional test
 * output dir. Run with `-e locale en` or `-e locale ru`.
 */
@RunWith(AndroidJUnit4::class)
class S8TransientStatesTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val locale: String? = InstrumentationRegistry.getArguments().getString("locale")
    private val name = locale ?: "default"

    private fun text(tag: String): String =
        rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes()
            .mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") }.joinToString(" ")

    @Test
    fun orderedPillThenReadyProgress() = withAppLocale(locale) {
        val log = StringBuilder("locale $name\n")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val d = OrderTestDriver(rule, scenario)
            try {
                scenario.onActivity { _ ->
                    d.game.pickGuardMs = 0
                    // Hard bots: their Advance is long enough to see the progress.
                    d.app.startGame(NewGameConfig(variant = "classical", seed = 1, human = "England", botLevel = "hard"))
                }
                rule.waitUntil(30_000) { d.game.orders.value.entry != null && runCatching { d.ready }.isSuccess }
                io.github.ray.greatpowers.map.MapTestDriver(rule).waitReady(fitWhole = true)
                d.enter("lon", "Move", "nth")
                rule.waitUntil(5_000) { d.game.orders.value.lastOrder?.firstOrNull() == "lon" }
                rule.waitForIdle()
                // The entered order shows on the map and in the count; the order line is gone with the selection.
                val badge = text(READY_BADGE_TAG)
                log.append("ordered: ready badge '$badge'\n")
                assertTrue("badge after entry: '$badge'", badge.startsWith("1/"))
                assertTrue("order line after entry", rule.onAllNodesWithTag("prompt-pill").fetchSemanticsNodes().isEmpty())
                TestOutput.screenshot("s8-state-$name-ordered")

                // One order of three: Ready asks first; the progress state follows End turn anyway.
                rule.onNodeWithTag("btn:ready").performClick()
                rule.waitUntil(5_000) { d.game.readyConfirm.value != null }
                rule.waitForIdle()
                log.append("ready-confirm: '${text("ready-confirm-text")}'\n")
                TestOutput.screenshot("s8-state-$name-ready-confirm")
                val shot: Bitmap
                rule.mainClock.autoAdvance = false
                try {
                    val tappedAt = SystemClock.elapsedRealtime()
                    rule.onNodeWithTag("btn:ready-confirm").performClick()
                    while (!d.game.orders.value.busy) {
                        assertTrue("Ready did not start", SystemClock.elapsedRealtime() - tappedAt < 1_000)
                        Thread.sleep(2)
                    }
                    rule.mainClock.advanceTimeByFrame()
                    rule.onNodeWithTag(READY_PROGRESS_TAG).assertIsDisplayed()
                    log.append("ready: progress '${text(READY_PROGRESS_TAG)}' button '${text("btn:ready")}', busy ${d.game.orders.value.busy}\n")
                    Thread.sleep(50)
                    shot = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
                } finally {
                    rule.mainClock.autoAdvance = true
                }
                TestOutput.dir.resolve("s8-state-$name-ready.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
                rule.waitUntil(180_000) { !d.game.orders.value.busy }
                rule.waitForIdle()
                d.nextIfResults()
            } finally {
                TestOutput.write("s8-state-$name.txt", log.toString())
                Log.i("S8TransientStatesTest", log.toString())
                d.close()
            }
        }
    }
}
