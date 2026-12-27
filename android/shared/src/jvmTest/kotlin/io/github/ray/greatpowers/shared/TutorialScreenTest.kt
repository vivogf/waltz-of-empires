package io.github.ray.greatpowers.shared

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.testing.ClassicalTutorialFakeEngine
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.isMapNodeTag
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
import io.github.ray.greatpowers.shared.ui.Overlay
import io.github.ray.greatpowers.shared.ui.PROMPT_PILL_TAG
import io.github.ray.greatpowers.shared.ui.TutorialStateHolder
import io.github.ray.greatpowers.shared.ui.landscapeLessonMaxHeight
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Interactive real-Europe tutorial tests against [ClassicalTutorialFakeEngine]:
 * - Lessons 1 and 2: give Move, Hold and Support orders by hand
 * - Lesson 3 (Landing in Brest): compare Plan A (1v1 bounce) vs Plan B (2v1 convoy + support)
 * - Lesson 4 (Cutting Support in Paris): compare Plan A (2v2 bounce) vs Plan B (cut Paris, 2v1 capture)
 * - Lesson 5 (Winter Build): build Fleet in London → Spring 1902 with the new fleet on the spring board
 * - Preserved tags, `hideable = false`, back navigation layers, 48dp touch targets, EN/RU parity.
 */
@OptIn(ExperimentalTestApi::class)
class TutorialScreenTest {
    private class App(
        val scope: CoroutineScope,
        val navigator: AppNavigator,
        val tutorial: TutorialStateHolder,
        val engine: ClassicalTutorialFakeEngine,
    )

    private fun ComposeUiTest.openApp(): App {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = ClassicalTutorialFakeEngine()
        val repo = GameRepository(engine)
        val home = HomeStateHolder(repo, scope)
        val navigator = AppNavigator()
        val settings = MemoryAppSettings(false)
        val tutorial = TutorialStateHolder(repo, scope, settings).apply { game.pickGuardMs = 0 }
        val game = GameStateHolder(repo, scope, settings = settings)
        setContent { GreatPowersApp(home, navigator, game = game, settings = settings, tutorial = tutorial) }
        home.load()
        waitUntilAtLeastOneExists(hasTestTag("btn:tutorial"), 5_000)
        return App(scope, navigator, tutorial, engine)
    }

    private fun ComposeUiTest.click(tag: String) {
        val n = onNodeWithTag(tag)
        runCatching { n.performScrollTo() }
        n.performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.has(tag: String) =
        onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.text(tag: String): String =
        onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString(" ").orEmpty()

    private fun ComposeUiTest.waitStep(n: Int) {
        waitUntilAtLeastOneExists(hasTestTag("tutorial:step-$n"), 10_000)
        waitForIdle()
    }

    private fun ComposeUiTest.waitTag(tag: String) = waitUntilAtLeastOneExists(hasTestTag(tag), 10_000)

    private fun tutorialStrings(dir: String): Map<String, String> {
        val xml = File("src/commonMain/composeResources/$dir/strings.xml").readText()
        return Regex("""<string name="(tutorial_[^"]+)">(.*?)</string>""").findAll(xml)
            .associate { it.groupValues[1] to it.groupValues[2].replace("\\\"", "\"").replace("\\'", "'") }
    }

    @Test
    fun landscapeLessonKeepsItsMinimumHeightWhenTheOrderRowLeavesTooLittleSpace() {
        assertEquals(220.dp, landscapeLessonMaxHeight(280.dp, null))
        assertEquals(220.dp, landscapeLessonMaxHeight(350.dp, (-10).dp))
        assertEquals(220.dp, landscapeLessonMaxHeight(350.dp, 200.dp))
        assertEquals(240.dp, landscapeLessonMaxHeight(350.dp, 240.dp))
    }

    @Test
    fun landscapeLessonCardLeavesTheOrderRowAndCancelReachableOnS21() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("ru"))
        try {
            runSkikoComposeUiTest(Size(2400f, 1080f), Density(2.8125f, 1.15f)) { checkLandscapeOrderClearance() }
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun landscapeLessonCardLeavesTheOrderRowReachableAtLargeText() = runAt(TestScreen.LARGE, "ru", 2f) {
        checkLandscapeOrderClearance()
    }

    private fun ComposeUiTest.checkLandscapeOrderClearance() {
        val app = openApp()
        try {
            click("btn:tutorial")
            waitStep(1)
            waitUntil(timeoutMillis = 10_000) { app.tutorial.game.orders.value.entry != null }
            click("tutorial:plan-2")
            click("province:lon")
            waitTag("order-type:Move")
            val overlaps = mutableListOf<String>()
            fun check(stage: String) {
                fun bounds(tag: String) = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                val card = bounds(COACH_MARK_TAG)
                for (tag in listOf(PROMPT_PILL_TAG, "order-prompt", "btn:cancel-order")) {
                    val control = bounds(tag)
                    assertTrue(control.width > 0 && control.height > 0, "$stage: $tag has no usable area")
                    if (card.overlaps(control)) overlaps += "$stage: lesson $card overlaps $tag $control"
                }
                for (tag in listOf("tutorial:exit", "tutorial:next")) {
                    val button = bounds(tag)
                    assertTrue(button.width > 0 && button.height > 0 && button.bottom <= card.bottom + 1f,
                        "$stage: $tag is clipped by the lesson card")
                }
            }
            check("choose order")
            click("order-type:Move")
            waitTag("target:wal")
            check("choose destination")
            assertTrue(overlaps.isEmpty(), overlaps.joinToString("\n"))
            onNodeWithTag("btn:cancel-order", useUnmergedTree = true).performTouchInput { click() }
            waitUntil(timeoutMillis = 5_000) { app.tutorial.game.orders.value.draft == null }
        } finally {
            app.scope.cancel()
        }
    }

    private fun runInteractiveFlow(screen: TestScreen, locale: String) = runAt(screen, locale) {
        val strings = tutorialStrings(if (locale == "ru") "values-ru" else "values")
        val app = openApp()
        assertEquals(strings.getValue("tutorial_title"), text("btn:tutorial").trim())

        click("btn:tutorial")
        waitStep(1)
        waitTag(MAP_TAG)
        waitTag("tutorial:plan-1")
        assertEquals(AppMode.Tutorial, app.navigator.shown)
        assertEquals(strings.getValue("tutorial_lesson_head_1"), text("tutorial:title"))
        assertEquals(strings.getValue("tutorial_lesson_body_1"), text("tutorial:step-1"))
        assertEquals(strings.getValue("tutorial_lesson_of").replace("%1\$d", "1").replace("%2\$d", "5"), text("tutorial:progress"))
        val card = onNodeWithTag(COACH_MARK_TAG).fetchSemanticsNode().boundsInRoot
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue(card.width > 0 && card.height > 0 && card.right <= root.right + 1f && card.bottom <= root.bottom + 1f, "card $card outside $root")

        fun waitForOrders() = waitUntil(timeoutMillis = 10_000) {
            app.tutorial.game.orders.value.entry != null && !app.tutorial.resolved.value
        }
        fun order(province: String, type: String, vararg targets: String) {
            click("province:$province")
            waitTag("order-type:$type")
            click("order-type:$type")
            for (target in targets) {
                waitTag("target:$target")
                click("target:$target")
            }
        }

        waitForOrders()
        onNodeWithTag("btn:ready").assertIsNotEnabled()
        assertTrue(app.tutorial.game.orders.value.orders.isEmpty())
        assertEquals(strings.getValue("tutorial_move_hold_steps_2"), text("tutorial:instructions"))
        order("lon", "Move", "yor")
        waitForIdle()
        assertEquals(strings.getValue("tutorial_manual_ready_custom"), text("tutorial:ready-hint"))
        onNodeWithTag("tutorial:instructions").assertDoesNotExist()
        order("lon", "Move", "wal")
        waitForIdle()
        onNodeWithTag("tutorial:plan-1").assertIsNotEnabled()
        onNodeWithTag("tutorial:plan-2").assertIsNotEnabled()
        assertEquals(
            strings.getValue("tutorial_manual_ready").replace("%1\$s", strings.getValue("tutorial_move_hold_plan_2")),
            text("tutorial:ready-hint"),
        )
        click("btn:ready")
        waitTag("tutorial:retry")
        assertEquals("tutorial_move_hold_arrived", app.tutorial.attempts.value[1]!!.single().summaryKey)
        click("tutorial:retry")
        waitForOrders()
        order("lon", "Hold")
        waitUntil(timeoutMillis = 5_000) { app.tutorial.selectedPlan.value == TutorialScenarios.PLAN_1 }
        assertEquals(strings.getValue("tutorial_move_hold_steps_1"), text("tutorial:instructions"))
        click("btn:ready")
        waitTag("tutorial:retry")
        assertEquals("tutorial_move_hold_stayed", app.tutorial.attempts.value[1]!!.last().summaryKey)

        click("tutorial:next")
        waitStep(2)
        waitForOrders()
        order("bel", "Hold")
        onNodeWithTag("btn:ready").assertIsNotEnabled()
        order("eng", "Hold")
        click("btn:ready")
        waitTag("tutorial:retry")
        assertEquals("tutorial_support_hold_lost", app.tutorial.attempts.value[2]!!.single().summaryKey)
        click("tutorial:retry")
        waitForOrders()
        assertEquals(strings.getValue("tutorial_support_hold_steps_2"), text("tutorial:instructions"))
        click("tutorial:plan-1")
        assertTrue(app.tutorial.game.orders.value.orders.isEmpty())
        assertEquals(strings.getValue("tutorial_support_hold_steps_1"), text("tutorial:instructions"))
        order("bel", "Hold")
        order("eng", "Support", "bel", "bel")
        waitUntil(timeoutMillis = 5_000) { app.tutorial.selectedPlan.value == TutorialScenarios.PLAN_2 }
        assertEquals(strings.getValue("tutorial_support_hold_steps_2"), text("tutorial:instructions"))
        click("btn:ready")
        waitTag("tutorial:retry")
        assertEquals("tutorial_support_hold_defended", app.tutorial.attempts.value[2]!!.last().summaryKey)

        click("tutorial:next")
        waitStep(3)
        // Lesson 3: try Plan A (1v1 bounce), retry, then Plan B (2v1 convoy + support) and compare both.
        waitUntil(timeoutMillis = 10_000) { app.tutorial.game.orders.value.entry != null }
        click("tutorial:plan-1")
        waitUntil(timeoutMillis = 5_000) { app.tutorial.game.orders.value.orders.containsKey("eng") }
        click("tutorial:run")
        waitTag("tutorial:compare")
        waitTag("tutorial:retry")
        assertEquals(1, app.tutorial.attempts.value[3]?.size)
        assertFalse(app.tutorial.attempts.value[3]!!.first().succeeded)

        click("tutorial:retry")
        waitTag("tutorial:run")
        waitUntil(timeoutMillis = 10_000) { app.tutorial.game.orders.value.entry != null && !app.tutorial.resolved.value }
        click("tutorial:plan-2")
        waitUntil(timeoutMillis = 5_000) { app.tutorial.game.orders.value.orders.size == 3 }
        click("tutorial:run")
        waitTag("tutorial:compare")
        waitTag("tutorial:retry")
        assertEquals(2, app.tutorial.attempts.value[3]?.size)
        assertTrue(app.tutorial.attempts.value[3]!!.last().succeeded)

        // Lesson 4: Cutting Support in Paris (2v2 bounce vs cutting support → capture).
        click("tutorial:next")
        waitStep(4)
        waitUntil(timeoutMillis = 10_000) { app.tutorial.game.orders.value.entry != null && app.tutorial.currentScenario.lesson == 4 }
        click("tutorial:plan-1")
        waitUntil(timeoutMillis = 5_000) { app.tutorial.game.orders.value.orders.containsKey("bel") }
        click("tutorial:run")
        waitTag("tutorial:compare")
        assertFalse(app.tutorial.attempts.value[4]!!.first().succeeded)

        click("tutorial:retry")
        waitTag("tutorial:run")
        waitUntil(timeoutMillis = 10_000) { app.tutorial.game.orders.value.entry != null && !app.tutorial.resolved.value }
        click("tutorial:plan-2")
        waitUntil(timeoutMillis = 5_000) { app.tutorial.game.orders.value.orders.containsKey("bre") }
        click("tutorial:run")
        waitTag("tutorial:compare")
        assertEquals(2, app.tutorial.attempts.value[4]?.size)
        assertTrue(app.tutorial.attempts.value[4]!!.last().succeeded)

        // Lesson 5: Winter Build in London → Spring 1902 with the new fleet on the spring board.
        click("tutorial:next")
        waitStep(5)
        waitUntil(timeoutMillis = 10_000) { app.tutorial.game.orders.value.entry != null && app.tutorial.currentScenario.lesson == 5 }
        click("tutorial:plan-1")
        waitUntil(timeoutMillis = 5_000) { app.tutorial.game.orders.value.orders["lon"] == listOf("lon", "Build", "Fleet") }
        click("tutorial:run")
        waitTag("tutorial:compare")
        val spring = (app.tutorial.game.state.value as GameUiState.Ready).game
        assertEquals(PhaseDto(1902, "Spring", "Movement"), spring.phase)
        assertTrue(UnitDto("lon", "England", "Fleet") in spring.units)
        assertNull(app.tutorial.game.resultsView.value)
        assertTrue(app.tutorial.attempts.value[5]!!.single().succeeded)

        assertEquals(strings.getValue("tutorial_finish"), text("tutorial:exit").trim())
        click("tutorial:exit")
        waitTag("home-title")
        assertEquals(AppMode.Home, app.navigator.shown)
        app.scope.cancel()
    }

    @Test
    fun completeInteractiveRunInEnglishOnEmulator() = runInteractiveFlow(TestScreen.EMULATOR, "en")

    @Test
    fun completeInteractiveRunInRussianOnSmallPhone() = runInteractiveFlow(TestScreen.SMALL, "ru")

    @Test
    fun theTutorialHasNoHideButton() = runAt(TestScreen.EMULATOR) {
        val app = openApp()
        app.tutorial.game.setHudHidden(true)
        click("btn:tutorial")
        waitStep(1)
        waitTag("btn:ready")
        assertTrue(!has("btn:hide-hud") && !has("btn:show-hud"), "hide or restore button in the tutorial")
        assertTrue(has("top-bar"), "no top bar in the tutorial")
        app.scope.cancel()
    }

    @Test
    fun backClosesTheArcAndSheetAndMenuBeforeLeaving() = runAt(TestScreen.EMULATOR) {
        val app = openApp()
        click("btn:tutorial")
        waitStep(1)
        waitUntil(timeoutMillis = 10_000) { app.tutorial.game.orders.value.entry != null }
        app.tutorial.game.selectUnit("lon")
        waitTag("order-type:Move")
        runOnIdle { assertTrue(app.navigator.back()) }
        waitForIdle()
        assertTrue(!has("order-type:Move"), "arc is still open")
        assertEquals(AppMode.Tutorial, app.navigator.shown)
        assertTrue(has("tutorial:step-1"))

        click("orders-handle")
        waitTag("sheet:orders")
        runOnIdle { assertTrue(app.navigator.back()) }
        waitForIdle()
        assertTrue(!has("sheet:orders"), "sheet is still open")
        assertTrue(has("tutorial:step-1"))

        click("btn:menu")
        waitTag("sheet:menu")
        runOnIdle { assertTrue(app.navigator.back()) }
        waitForIdle()
        assertTrue(!has("sheet:menu"), "menu is still open")
        assertTrue(has("tutorial:step-1"))

        runOnIdle { assertTrue(app.navigator.back()) }
        waitTag("home-title")
        assertEquals(AppMode.Home, app.navigator.shown)
        click("btn:new-game")
        assertEquals(Overlay.NewGame, app.navigator.shown)
        app.scope.cancel()
    }

    @Test
    fun startAtSpecificLessonOpensDirectly() = runAt(TestScreen.EMULATOR) {
        val app = openApp()
        runOnIdle {
            app.tutorial.start(TutorialScenarios.LESSON_BUILD)
            app.navigator.setMode(AppMode.Tutorial)
        }
        waitStep(5)
        assertEquals(TutorialScenarios.LESSON_BUILD, app.tutorial.step.value)
        assertEquals(AppMode.Tutorial, app.navigator.shown)
        app.scope.cancel()
    }

    @Test
    fun overlayTouchTargetsAreAtLeast48dp() = runAt(TestScreen.EMULATOR) {
        val app = openApp()
        val min = with(density) { 48.dp.toPx() } - 0.5f
        fun check(state: String) {
            waitForIdle()
            val small = onAllNodes(hasClickAction()).fetchSemanticsNodes().filter { n ->
                val tag = n.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
                !isMapNodeTag(tag) && !(tag.startsWith("target:") && !has("sheet:orders")) && (n.size.width < min || n.size.height < min)
            }.map { "${it.config.getOrNull(SemanticsProperties.TestTag)} ${it.size}" }
            assertTrue(small.isEmpty(), "$state: clickable nodes under 48 dp: $small")
        }
        click("btn:tutorial")
        waitStep(1)
        check("lesson 1")
        waitUntil(timeoutMillis = 10_000) { app.tutorial.game.orders.value.entry != null }
        click("province:lon")
        click("order-type:Hold")
        click("btn:ready")
        waitTag("tutorial:retry")
        check("lesson 1 resolved")
        app.scope.cancel()
    }

    @Test
    fun everyTutorialKeyHasARussianText() {
        val en = tutorialStrings("values")
        val ru = tutorialStrings("values-ru")
        assertTrue(en.size >= 20, "en keys ${en.keys}")
        assertEquals(en.keys, ru.keys)
        for ((k, v) in ru) {
            assertTrue(v.isNotBlank(), k)
            if (k.startsWith("tutorial_step_") && k != "tutorial_step_of") {
                assertTrue(v.any { it in 'а'..'я' || it in 'А'..'Я' }, "$k is not Russian: $v")
                assertTrue(v != en[k], "$k is the English text")
            }
            if (k.startsWith("tutorial_lesson_") || k.startsWith("tutorial_l1_") || k.startsWith("tutorial_l2_") || k.startsWith("tutorial_l3_")) {
                assertTrue(v != en[k], "$k is still English: $v")
            }
        }
        for (n in 1..TutorialScenarios.TOTAL) {
            assertTrue("tutorial_lesson_head_$n" in en, "missing head $n")
            assertTrue("tutorial_lesson_body_$n" in en, "missing body $n")
        }
    }
}
