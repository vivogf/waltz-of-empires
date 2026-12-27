package io.github.ray.greatpowers.tutorial

import android.util.Log
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.GreatPowersApplication
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.map.MapTestDriver
import io.github.ray.greatpowers.map.TestOutput
import io.github.ray.greatpowers.map.withAppLocale
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.tutorial.TutorialScenarios
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.COACH_MARK_TAG
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.ORDERS_HANDLE_TAG
import io.github.ray.greatpowers.shared.ui.ORDERS_SHEET_TAG
import io.github.ray.greatpowers.shared.ui.Overlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The tutorial with the real Go core on the landscape app (VAL-TUT-001…008). The optional
 * instrumentation argument `locale` (e.g. `ru`) sets the app locale; screenshots of Home and of
 * every step go to `tutorial-<locale>-*.png` and the checked values to `tutorial-<locale>.txt`
 * in the additional test output dir.
 */
@RunWith(AndroidJUnit4::class)
class TutorialRealCoreTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val locale: String? = InstrumentationRegistry.getArguments().getString("locale")
    private val name = locale ?: "default"

    private fun ComposeTestRule.has(tag: String) = onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeTestRule.waitTag(tag: String, ms: Long = 20_000) {
        waitUntil(ms) { has(tag) }
        waitForIdle()
    }

    private fun ComposeTestRule.click(tag: String) {
        val n = onNodeWithTag(tag)
        runCatching { n.performScrollTo() }
        n.performClick()
        waitForIdle()
    }

    private fun ComposeTestRule.tapMap(tag: String) = MapTestDriver(this).tapNode(tag)

    private fun ComposeTestRule.text(tag: String): String =
        onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString(" ").orEmpty()

    private fun ComposeTestRule.tags(prefix: String): Set<String> =
        onAllNodes(SemanticsMatcher("tag starts with $prefix") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true }, useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag].removePrefix(prefix) }.toSet()

    private fun withApp(evidence: String, block: (GreatPowersApplication, ActivityScenario<MainActivity>, StringBuilder) -> Unit) = withAppLocale(locale) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var app: GreatPowersApplication
            scenario.onActivity { app = it.application as GreatPowersApplication }
            app.tutorial.game.pickGuardMs = 0
            scenario.onActivity { safe = io.github.ray.greatpowers.overlaySafeComposeRect(it) }
            this.scenario = scenario
            val log = StringBuilder("locale $name\n")
            // The navigator lives in the application and outlives activities: a class run before
            // this one in the same process can leave a game, overlay or Ready card on top of Home.
            scenario.onActivity { do { } while (app.navigator.back()) }
            log.append("start: ${app.navigator.shown}\n")
            try {
                rule.waitTag("btn:tutorial")
                block(app, scenario, log)
            } finally {
                TestOutput.write("$evidence.txt", log.toString())
                Log.i(TAG, log.toString())
                scenario.onActivity { do { } while (app.navigator.back()) }
            }
        }
    }

    private fun ComposeTestRule.step(n: Int, log: StringBuilder) {
        waitTag("tutorial:step-$n")
        val t = text("tutorial:step-$n")
        log.append("step $n: '$t'\n")
        assertTrue("step $n text is empty", t.isNotBlank())
        assertTrue("step $n shows a resource key: $t", !t.startsWith("tutorial_"))
        TestOutput.screenshot("tutorial-$name-step-$n")
        fillsWindow("step $n", log)
        cardClear("step $n", log)
    }

    private var scenario: ActivityScenario<MainActivity>? = null

    /**
     * The app's content fills the window, under the cutout too (architecture §13), so root and
     * window pixels agree. A relaunch that kept the window (a new app language) once left it
     * offset by the cutout inset: the map stopped at the cutout and [cardClear] compared shifted
     * card bounds with the window's safe rectangle.
     */
    private fun fillsWindow(where: String, log: StringBuilder) {
        scenario!!.onActivity { a ->
            val content = a.findViewById<android.view.View>(android.R.id.content)
            val at = IntArray(2).also { content.getLocationInWindow(it) }
            val window = a.window.decorView
            log.append("$where: content at ${at.toList()} size ${content.width}x${content.height} window ${window.width}x${window.height}\n")
            assertTrue("$where: content at ${at.toList()} size ${content.width}x${content.height} does not fill the ${window.width}x${window.height} window", at[0] == 0 && at[1] == 0 && content.width == window.width && content.height == window.height)
        }
    }

    /** The overlay-safe rectangle (visible bars and cutout insets), in root pixels. */
    private var safe: Rect? = null

    /**
     * VAL-UI-019 a: the coach-mark card lies inside the safe rectangle and covers no HUD control
     * (phase pill, menu, prompt pill, orders handle or sheet, Ready).
     */
    private fun ComposeTestRule.cardClear(where: String, log: StringBuilder) {
        waitForIdle()
        val card = bounds(COACH_MARK_TAG)
        val s = safe!!
        log.append("$where: card $card safe $s\n")
        assertTrue("$where: card $card outside the safe rectangle $s", s.holds(card))
        for (tag in HUD_CONTROLS) {
            if (!has(tag)) continue
            val b = bounds(tag)
            val i = card.intersect(b)
            assertTrue("$where: card $card covers $tag $b", i.width <= 0.5f || i.height <= 0.5f)
        }
    }

    private fun ComposeTestRule.bounds(tag: String) = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun Rect.holds(r: Rect) = left <= r.left + 0.5f && top <= r.top + 0.5f && right >= r.right - 0.5f && bottom >= r.bottom - 0.5f

    private fun ComposeTestRule.touchMap(tag: String) {
        waitTag(tag)
        val mapBounds = bounds(MAP_TAG)
        val point = bounds(tag).center - mapBounds.topLeft
        assertTrue("$tag is covered at $point", MapTestDriver(this).reachesMap(point))
        onNodeWithTag(MAP_TAG).performTouchInput { click(point) }
        waitForIdle()
    }

    @Test
    fun completeTutorialFinishAndRestart() = withApp("tutorial-$name") { app, _, log ->
        val cameraStarts = io.github.ray.greatpowers.shared.ui.SelectionCameraLog.starts
        val tutorial = app.tutorial
        val game = tutorial.game

        fun waitForOrders() {
            rule.waitUntil(20_000) { game.orders.value.entry != null && !tutorial.resolved.value }
            MapTestDriver(rule).waitReady()
        }

        fun order(province: String, type: String, vararg targets: String) {
            rule.touchMap("unit:$province")
            rule.waitTag("order-type:$type")
            rule.onNodeWithTag("order-type:$type").performTouchInput { click() }
            for (target in targets) rule.touchMap("target:$target")
            val expected = listOf(province, type) + targets
            rule.waitUntil(5_000) { game.orders.value.orders[province] == expected }
        }

        fun resolve(expected: String) {
            rule.onNodeWithTag("btn:ready").assertIsEnabled().performClick()
            rule.waitTag("tutorial:retry", 60_000)
            assertEquals(null, game.readyConfirm.value)
            assertTrue(game.lastSubmit!!.results.all { it.ok })
            assertEquals(expected, tutorial.attempts.value[tutorial.step.value]!!.last().summaryKey)
        }

        rule.click("btn:tutorial")
        rule.step(TutorialScenarios.LESSON_MOVE_HOLD, log)
        waitForOrders()
        assertEquals("classical", (game.state.value as GameUiState.Ready).game.variant)
        rule.onNodeWithTag("btn:ready").assertIsNotEnabled()
        assertTrue(game.orders.value.orders.isEmpty())
        order("lon", "Move", "wal")
        resolve("tutorial_move_hold_arrived")
        assertTrue(game.lastAdvance!!.phases.first().moves.any { it.from == "lon" && it.to == "wal" })

        rule.click("tutorial:retry")
        waitForOrders()
        order("lon", "Hold")
        resolve("tutorial_move_hold_stayed")

        rule.click("tutorial:next")
        rule.step(TutorialScenarios.LESSON_SUPPORT_HOLD, log)
        waitForOrders()
        order("bel", "Hold")
        rule.onNodeWithTag("btn:ready").assertIsNotEnabled()
        order("eng", "Hold")
        resolve("tutorial_support_hold_lost")
        assertTrue(game.lastAdvance!!.phases.first().dislodged.any { it.province == "bel" && it.nation == "England" })

        rule.click("tutorial:retry")
        waitForOrders()
        assertEquals(TutorialScenarios.SPRING_1901, (game.state.value as GameUiState.Ready).game.phase)
        rule.click("tutorial:plan-2")
        order("bel", "Hold")
        order("eng", "Support", "bel", "bel")
        resolve("tutorial_support_hold_defended")
        assertTrue(game.lastAdvance!!.state.units.any { it.province == "bel" && it.nation == "England" })

        for (lesson in TutorialScenarios.LESSON_LANDING..TutorialScenarios.LESSON_BUILD) {
            rule.click("tutorial:next")
            rule.step(lesson, log)
            waitForOrders()
            rule.click("tutorial:plan-2")
            rule.click("tutorial:run")
            rule.waitTag("tutorial:retry", 60_000)
            assertTrue(tutorial.attempts.value[lesson]!!.single().succeeded)
        }
        assertNotEquals(TutorialScenarios.FALL_1901_ADJ, game.lastAdvance!!.state.phase)
        assertEquals(cameraStarts, io.github.ray.greatpowers.shared.ui.SelectionCameraLog.starts)

        rule.click("tutorial:exit")
        rule.waitTag("btn:new-game")
        assertEquals(AppMode.Home, app.navigator.shown)

        rule.click("btn:tutorial")
        rule.waitTag("tutorial:step-1")
        waitForOrders()
        assertTrue(game.orders.value.orders.isEmpty())
        assertTrue(tutorial.attempts.value.isEmpty())
    }

    /** With the Tutorial button, every Home button of the debug build is fully visible without scrolling. */
    @Test
    fun homeButtonsAreFullyVisible() = withApp("tutorial-$name-home-buttons") { _, scenario, log ->
        var safe = android.graphics.Rect()
        scenario.onActivity { a -> safe = io.github.ray.greatpowers.overlaySafeRect(a) }
        log.append("safe $safe\n")
        val buttons = listOf("btn:new-game", "btn:saved-games", "btn:tutorial", "btn:debug-bots", "btn:settings", "btn:authors")
        for (t in buttons) {
            val n = rule.onNodeWithTag(t).fetchSemanticsNode()
            val b = n.boundsInWindow
            log.append("$t visible $b laid out ${n.size}\n")
            // Bounds are clipped by the scrolling column: a cut button is shorter than its laid-out size.
            assertTrue("$t is cut: $b vs ${n.size}", b.height >= n.size.height - 1f)
            assertTrue("$t $b outside $safe", b.top >= safe.top - 1f && b.bottom <= safe.bottom + 1f)
        }
        TestOutput.screenshot("tutorial-$name-home-buttons")
    }

    @Test
    fun backAtStepTwoThenNewGame() = withApp("tutorial-$name-back") { app, scenario, log ->
        rule.click("btn:tutorial")
        rule.waitTag("tutorial:step-1")
        rule.click("tutorial:next")
        rule.waitTag("tutorial:step-2")
        // The first Back closes the open arc only; the second one leaves the tutorial.
        rule.waitTag("unit:bel")
        rule.tapMap("unit:bel")
        rule.waitTag("order-type:Move")
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        rule.waitUntil(3_000) { !rule.has("order-type:Move") }
        log.append("after the first Back: ${app.navigator.shown}, step 2 shown ${rule.has("tutorial:step-2")}\n")
        assertEquals(AppMode.Tutorial, app.navigator.shown)
        assertTrue(rule.has("tutorial:step-2"))
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        rule.waitTag("btn:new-game")
        log.append("after Back: ${app.navigator.shown}\n")
        assertEquals(AppMode.Home, app.navigator.shown)
        TestOutput.screenshot("tutorial-$name-back-home")
        rule.click("btn:new-game")
        rule.waitTag("variant:classical")
        log.append("New game shows the map list: ${rule.tags("variant:").sorted()}\n")
        assertEquals(Overlay.NewGame, app.navigator.shown)
        assertTrue("pure is not in the picker", "pure" !in rule.tags("variant:"))
    }

    private companion object {
        const val TAG = "TutorialRealCoreTest"
        val HUD_CONTROLS = listOf("top-bar", "unit-column", "phase-pill", "btn:menu", "prompt-pill", "btn:hide-hud", ORDERS_HANDLE_TAG, ORDERS_SHEET_TAG, "btn:ready")
    }
}
