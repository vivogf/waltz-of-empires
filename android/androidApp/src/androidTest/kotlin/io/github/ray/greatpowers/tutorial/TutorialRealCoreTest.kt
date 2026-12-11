package io.github.ray.greatpowers.tutorial

import android.util.Log
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.pinch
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
import io.github.ray.greatpowers.shared.tutorial.TutorialLessons
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.COACH_MARK_TAG
import io.github.ray.greatpowers.shared.ui.COACH_SPOTLIGHT_TAG
import io.github.ray.greatpowers.shared.ui.ORDERS_HANDLE_TAG
import io.github.ray.greatpowers.shared.ui.ORDERS_SHEET_TAG
import io.github.ray.greatpowers.shared.ui.Overlay
import kotlinx.coroutines.runBlocking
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

    /** Clicks [tag]; a target dot gets a real touch on the map (or its accessibility click when covered). */
    private fun ComposeTestRule.click(tag: String) {
        if (tag.startsWith("target:")) return MapTestDriver(this).tapNode(tag)
        val n = onNodeWithTag(tag)
        runCatching { n.performScrollTo() }
        n.performClick()
        waitForIdle()
    }

    private fun ComposeTestRule.tapMap(tag: String) = MapTestDriver(this).tapNode(tag)

    /** The text of [tag]; an order row is read from the orders sheet, opened for it. */
    private fun ComposeTestRule.text(tag: String): String {
        if (tag.startsWith("order-row:") && !has(ORDERS_SHEET_TAG)) click(ORDERS_HANDLE_TAG)
        return onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString(" ").orEmpty()
    }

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

    /**
     * VAL-UI-019 b, c: the spotlight cut-out holds the whole element [tag] within [ms] ms, at most
     * 32 dp beyond each side, and the coach-mark card lies off it, inside the window.
     */
    private fun ComposeTestRule.spot(tag: String, log: StringBuilder, ms: Long = 5_000) {
        val t0 = System.nanoTime()
        waitUntil(ms) { has(COACH_SPOTLIGHT_TAG) && has(tag) && bounds(COACH_SPOTLIGHT_TAG).holds(bounds(tag)) }
        val took = (System.nanoTime() - t0) / 1_000_000
        val spot = bounds(COACH_SPOTLIGHT_TAG)
        val el = bounds(tag)
        val card = bounds(COACH_MARK_TAG)
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        val limit = 32f * density.density + 1f
        val margins = listOf(el.left - spot.left, el.top - spot.top, spot.right - el.right, spot.bottom - el.bottom)
        log.append("spot $tag after $took ms: element $el spot $spot margins $margins (limit $limit) card $card\n")
        margins.forEach { assertTrue("spotlight $spot reaches $it px beyond $tag $el", it <= limit) }
        assertTrue("card $card over the spotlight $spot", !card.overlaps(spot))
        assertTrue("card $card outside $root", root.holds(card))
        cardClear("spot $tag", log)
    }

    @Test
    fun completeTutorialFinishAndRestart() = withApp("tutorial-$name") { app, _, log ->
        TestOutput.screenshot("tutorial-$name-home")
        // VAL-UI-034 b: the selection camera never starts in Tutorial mode.
        val cameraStarts = io.github.ray.greatpowers.shared.ui.SelectionCameraLog.starts
        log.append("btn:tutorial '${rule.text("btn:tutorial")}'\n")
        val t0 = System.nanoTime()
        rule.click("btn:tutorial")
        rule.waitTag("tutorial:step-1", 3_000)
        log.append("tutorial step 1 after ${(System.nanoTime() - t0) / 1_000_000} ms\n")
        rule.waitUntil(20_000) { app.tutorial.game.orders.value.entry != null }
        MapTestDriver(rule).waitReady(fitWhole = true)
        rule.step(1, log)
        assertTrue("a spotlight on step 1", !rule.has(COACH_SPOTLIGHT_TAG))
        log.append("step 1 progress '${rule.text("tutorial:progress")}' title '${rule.text("tutorial:title")}'\n")

        // VAL-TUT-002: the map is pure, with exactly its 7 provinces and 7 start units.
        val graph = runBlocking { app.repository.graph("pure") }
        val provinces = graph.nodes.map { it.province }.toSet()
        val units = graph.startUnits.map { it.province }.toSet()
        log.append("graph provinces ${provinces.sorted()} units ${units.sorted()}\n")
        log.append("province nodes ${rule.tags("province:").sorted()} unit nodes ${rule.tags("unit:").sorted()}\n")
        assertEquals(provinces, rule.tags("province:"))
        assertEquals(units, rule.tags("unit:"))
        assertEquals("pure", (app.tutorial.game.state.value as GameUiState.Ready).game.variant)
        rule.onNodeWithTag("btn:ready").assertIsNotEnabled()
        rule.click("tutorial:next")

        rule.step(2, log)
        rule.spot("unit:lon", log)
        // VAL-UI-019 e: zoom in around London; the spotlight follows within 500 ms.
        val map = rule.bounds(MAP_TAG)
        val lon = rule.bounds("unit:lon").center - map.topLeft
        rule.onNodeWithTag(MAP_TAG).performTouchInput {
            pinch(Offset(lon.x - 60, lon.y), Offset(lon.x - 120, lon.y), Offset(lon.x + 60, lon.y), Offset(lon.x + 120, lon.y), 300)
        }
        rule.spot("unit:lon", log, 500)
        TestOutput.screenshot("tutorial-$name-step-2-zoomed")
        rule.tapMap("unit:lon")
        rule.spot("order-type:Move", log)
        TestOutput.screenshot("tutorial-$name-step-2-arc")
        rule.click("order-type:Move")
        rule.spot("target:par", log)
        TestOutput.screenshot("tutorial-$name-step-2-target")
        rule.click("target:par")
        rule.waitUntil(5_000) { "lon" in app.tutorial.game.orders.value.orders }
        log.append("Move row '${rule.text("order-row:lon")}'\n")
        assertEquals(TutorialLessons.MOVE_ORDER, app.tutorial.game.orders.value.orders["lon"])
        rule.step(3, log)

        rule.spot("unit:lon", log); rule.tapMap("unit:lon")
        rule.spot("order-type:Hold", log); rule.click("order-type:Hold")
        log.append("Hold row '${rule.text("order-row:lon")}'\n")
        assertEquals(TutorialLessons.HOLD_ORDER, app.tutorial.game.orders.value.orders["lon"])
        rule.step(4, log)

        rule.spot("unit:lon", log); rule.tapMap("unit:lon")
        rule.spot("order-type:Support", log); rule.click("order-type:Support")
        rule.spot("target:par", log); rule.click("target:par")
        rule.spot("target:ber", log); rule.click("target:ber")
        log.append("Support row '${rule.text("order-row:lon")}'\n")
        assertEquals(TutorialLessons.SUPPORT_ORDER, app.tutorial.game.orders.value.orders["lon"])
        rule.step(5, log)

        rule.spot("btn:ready", log)
        val before = rule.text("phase-label")
        rule.onNodeWithTag("btn:ready").assertIsEnabled()
        rule.click("btn:ready")
        // The tutorial's single order is complete: Ready never asks (no Ready confirmation card).
        assertEquals(null, app.tutorial.game.readyConfirm.value)
        rule.waitTag("tutorial:step-6", 60_000)
        val after = rule.text("phase-label")
        log.append("phase-label before '$before' after '$after'; submit ${app.tutorial.game.lastSubmit}\n")
        assertNotEquals(before, after)
        assertEquals(TutorialLessons.START_PHASE, app.tutorial.game.lastAdvance!!.phases.first().phase)
        assertTrue(app.tutorial.game.lastSubmit!!.results.all { it.ok })
        rule.step(6, log)
        assertTrue("a spotlight on step 6", !rule.has(COACH_SPOTLIGHT_TAG))
        val tutorialStarts = io.github.ray.greatpowers.shared.ui.SelectionCameraLog.starts - cameraStarts
        log.append("selection camera starts over the 6 steps: $tutorialStarts\n")
        assertEquals(0, tutorialStarts)

        rule.click("tutorial:exit")
        rule.waitTag("btn:new-game")
        assertEquals(AppMode.Home, app.navigator.shown)
        TestOutput.screenshot("tutorial-$name-home-after")

        rule.click("btn:tutorial")
        rule.waitTag("tutorial:step-1")
        rule.waitUntil(20_000) { (app.tutorial.game.state.value as? GameUiState.Ready)?.game?.phase == TutorialLessons.START_PHASE }
        log.append("second run: step 1 '${rule.text("tutorial:step-1")}', phase '${rule.text("phase-label")}'\n")
        assertTrue(app.tutorial.game.orders.value.orders.isEmpty())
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
        rule.tapMap("unit:lon")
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
