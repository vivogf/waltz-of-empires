package io.github.ray.greatpowers.shared

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.TutorialFakeEngine
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.testing.isMapNodeTag
import io.github.ray.greatpowers.shared.testing.tapMapNode
import io.github.ray.greatpowers.shared.tutorial.TutorialLessons
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.COACH_MARK_TAG
import io.github.ray.greatpowers.shared.ui.COACH_SPOTLIGHT_TAG
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GreatPowersApp
import io.github.ray.greatpowers.shared.ui.HomeStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.Overlay
import io.github.ray.greatpowers.shared.ui.TutorialStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The tutorial on the landscape app (VAL-TUT-001…009) against [TutorialFakeEngine]: Home →
 * Tutorial, the lessons Move, Hold and Support with the normal order entry, one Ready turn, the
 * result step, Finish back to Home and a second run from step 1; Back mid-way; en and ru texts.
 */
@OptIn(ExperimentalTestApi::class)
class TutorialScreenTest {
    private class App(val scope: CoroutineScope, val navigator: AppNavigator, val tutorial: TutorialStateHolder)

    private fun ComposeUiTest.openApp(): App {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repo = GameRepository(TutorialFakeEngine())
        val home = HomeStateHolder(repo, scope)
        val navigator = AppNavigator()
        // The animation is off so Ready shows the new phase at once; playback is covered by the anim tests.
        val settings = MemoryAppSettings(false)
        val tutorial = TutorialStateHolder(repo, scope, settings).apply { game.pickGuardMs = 0 }
        val game = GameStateHolder(repo, scope, settings = settings)
        setContent { GreatPowersApp(home, navigator, game = game, settings = settings, tutorial = tutorial) }
        home.load()
        waitUntilAtLeastOneExists(hasTestTag("btn:tutorial"), 5_000)
        return App(scope, navigator, tutorial)
    }

    private fun ComposeUiTest.click(tag: String) {
        if (isMapNodeTag(tag) || tag.startsWith("target:")) return tapMapNode(tag)
        val n = onNodeWithTag(tag)
        runCatching { n.performScrollTo() }
        n.performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.text(tag: String): String =
        onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString(" ").orEmpty()

    private fun ComposeUiTest.waitStep(n: Int) {
        waitUntilAtLeastOneExists(hasTestTag("tutorial:step-$n"), 10_000)
        waitForIdle()
    }

    private fun ComposeUiTest.waitTag(tag: String) = waitUntilAtLeastOneExists(hasTestTag(tag), 10_000)

    private fun ComposeUiTest.bounds(tag: String): Rect = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    /** Every tagged tutorial control, Ready and the orders handle lie fully inside the window. */
    private fun ComposeUiTest.assertControlsVisible(step: Int) {
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        val tags = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.TestTag), useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }
            .filter { it.startsWith("tutorial:") || it == "btn:ready" || it == "phase-label" || it == "orders-handle" || it == COACH_MARK_TAG }
        assertTrue(tags.contains("tutorial:step-$step"), "step $step: $tags")
        for (t in tags) {
            val b = bounds(t)
            assertTrue(b.left >= root.left - 0.5f && b.top >= root.top - 0.5f && b.right <= root.right + 0.5f && b.bottom <= root.bottom + 0.5f, "$t $b outside $root")
        }
    }

    private fun ComposeUiTest.has(tag: String) = onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun Rect.holds(r: Rect) = left <= r.left + 0.5f && top <= r.top + 0.5f && right >= r.right - 0.5f && bottom >= r.bottom - 0.5f

    /**
     * VAL-UI-019 b, c: the spotlight cut-out holds the whole element [tag], reaches at most
     * 32 dp beyond it on each side, and the coach-mark card lies inside the window, off it.
     */
    private fun ComposeUiTest.assertSpotOn(tag: String) {
        runCatching { waitUntil(timeoutMillis = 5_000) { has(COACH_SPOTLIGHT_TAG) && has(tag) && bounds(COACH_SPOTLIGHT_TAG).holds(bounds(tag)) } }
        assertTrue(has(COACH_SPOTLIGHT_TAG), "no spotlight for $tag; hint '${if (has("tutorial:hint")) text("tutorial:hint") else ""}'")
        assertTrue(bounds(COACH_SPOTLIGHT_TAG).holds(bounds(tag)), "spotlight ${bounds(COACH_SPOTLIGHT_TAG)} misses $tag ${bounds(tag)}; hint '${text("tutorial:hint")}'")
        val spot = bounds(COACH_SPOTLIGHT_TAG)
        val el = bounds(tag)
        val card = bounds(COACH_MARK_TAG)
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        val limit = with(density) { 32.dp.toPx() } + 1f
        for ((side, d) in listOf("left" to el.left - spot.left, "top" to el.top - spot.top, "right" to spot.right - el.right, "bottom" to spot.bottom - el.bottom)) {
            assertTrue(d <= limit, "spotlight $spot reaches $d px beyond $tag $el at the $side")
        }
        assertTrue(!card.overlaps(spot), "card $card over the spotlight $spot on $tag")
        assertTrue(root.holds(card), "card $card outside $root")
    }

    private fun ComposeUiTest.assertNoSpot() {
        waitForIdle()
        assertTrue(!has(COACH_SPOTLIGHT_TAG), "a spotlight on a text-only step")
        assertTrue(has(COACH_MARK_TAG))
    }

    /** `<string name="tutorial_…">` texts of a strings file, unescaped like Compose resources. */
    private fun tutorialStrings(dir: String): Map<String, String> {
        val xml = File("src/commonMain/composeResources/$dir/strings.xml").readText()
        return Regex("""<string name="(tutorial_[^"]+)">(.*?)</string>""").findAll(xml)
            .associate { it.groupValues[1] to it.groupValues[2].replace("\\\"", "\"").replace("\\'", "'") }
    }

    private fun stepText(strings: Map<String, String>, n: Int) = strings.getValue("tutorial_step_$n")

    private fun runAll(screen: TestScreen, locale: String) = runAt(screen, locale) {
        val strings = tutorialStrings(if (locale == "ru") "values-ru" else "values")
        val app = openApp()
        assertEquals(strings.getValue("tutorial_title"), text("btn:tutorial").trim())
        click("btn:tutorial")
        waitStep(1)
        waitTag(MAP_TAG)
        assertEquals(AppMode.Tutorial, app.navigator.shown)
        assertEquals(stepText(strings, 1), text("tutorial:step-1"))
        assertEquals(strings.getValue("tutorial_head_1"), text("tutorial:title"))
        assertEquals(strings.getValue("tutorial_step_of").replace("%1\$d", "1").replace("%2\$d", "6"), text("tutorial:progress"))
        assertControlsVisible(1)
        assertNoSpot()
        assertTrue(!bounds(COACH_MARK_TAG).overlaps(bounds("unit:lon")), "the welcome card ${bounds(COACH_MARK_TAG)} hides London ${bounds("unit:lon")}")
        // pure: exactly the 7 capitals and their 7 armies.
        val capitals = setOf("ber", "con", "lon", "mos", "par", "rom", "vie")
        assertEquals(capitals, tagsWith("province:"))
        assertEquals(capitals, tagsWith("unit:"))
        onNodeWithTag("btn:ready").assertIsNotEnabled()
        click("tutorial:next")

        waitStep(2)
        assertEquals(stepText(strings, 2), text("tutorial:step-2"))
        assertControlsVisible(2)
        assertSpotOn("unit:lon")
        click("unit:lon")
        assertSpotOn("order-type:Move")
        click("order-type:Move")
        assertSpotOn("target:par")
        click("target:par")
        waitStep(3)
        waitUntil(timeoutMillis = 10_000) { app.tutorial.game.orders.value.orders.containsKey("lon") }
        assertEquals(TutorialLessons.MOVE_ORDER, app.tutorial.game.orders.value.orders["lon"])
        assertEquals(stepText(strings, 3), text("tutorial:step-3"))
        assertControlsVisible(3)

        assertSpotOn("unit:lon")
        click("unit:lon")
        assertSpotOn("order-type:Hold")
        click("order-type:Hold")
        waitStep(4)
        assertEquals(TutorialLessons.HOLD_ORDER, app.tutorial.game.orders.value.orders["lon"])
        assertEquals(stepText(strings, 4), text("tutorial:step-4"))
        assertSpotOn("unit:lon")
        click("unit:lon")
        assertSpotOn("order-type:Support")
        click("order-type:Support")
        assertControlsVisible(4)
        assertSpotOn("target:par")
        click("target:par")
        assertSpotOn("target:ber")
        click("target:ber")
        waitStep(5)
        assertEquals(TutorialLessons.SUPPORT_ORDER, app.tutorial.game.orders.value.orders["lon"])
        assertEquals(stepText(strings, 5), text("tutorial:step-5"))
        assertControlsVisible(5)
        assertSpotOn("btn:ready")
        val before = text("phase-label")
        onNodeWithTag("btn:ready").assertIsEnabled()
        click("btn:ready")

        waitStep(6)
        val after = text("phase-label")
        assertTrue(before != after && after.contains("1901"), "phase $before -> $after")
        assertEquals(stepText(strings, 6), text("tutorial:step-6"))
        assertControlsVisible(6)
        assertNoSpot()
        onNodeWithTag("btn:ready").assertIsNotEnabled()
        assertEquals(strings.getValue("tutorial_finish"), text("tutorial:exit").trim())
        click("tutorial:exit")
        waitTag("home-title")
        assertEquals(AppMode.Home, app.navigator.shown)

        // A second run starts again at step 1 with a fresh game.
        click("btn:tutorial")
        waitStep(1)
        waitUntil(timeoutMillis = 10_000) { app.tutorial.game.orders.value.entry != null }
        assertEquals(TutorialLessons.START_PHASE, (app.tutorial.game.state.value as io.github.ray.greatpowers.shared.ui.GameUiState.Ready).game.phase)
        assertTrue(app.tutorial.game.orders.value.orders.isEmpty())
        app.scope.cancel()
    }

    private fun ComposeUiTest.tagsWith(prefix: String): Set<String> =
        onAllNodes(SemanticsMatcher("tag starts with $prefix") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true }, useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag].removePrefix(prefix) }.toSet()

    @Test
    fun completeRunInEnglishOnTheEmulatorScreen() = runAll(TestScreen.EMULATOR, "en")

    @Test
    fun completeRunInRussianOnASmallPhone() = runAll(TestScreen.SMALL, "ru")

    @Test
    fun completeRunInRussianOnThePhone() = runAll(TestScreen.PHONE, "ru")

    /** The tutorial has no hide button: its lesson card and coach marks point at the frame. */
    @Test
    fun theTutorialHasNoHideButton() = runAt(TestScreen.EMULATOR) {
        val app = openApp()
        // Hidden in a game before: the tutorial still shows its whole frame.
        app.tutorial.game.setHudHidden(true)
        click("btn:tutorial")
        waitStep(1)
        waitTag("btn:ready")
        assertTrue(!has("btn:hide-hud") && !has("btn:show-hud"), "hide or restore button in the tutorial")
        assertTrue(has("top-bar"), "no top bar in the tutorial")
        app.scope.cancel()
    }

    @Test
    fun coachMarkCardStaysClearOfTheHud() = runAt(TestScreen.EMULATOR) {
        val app = openApp()
        click("btn:tutorial")
        waitStep(1)
        waitTag(MAP_TAG)
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        assertEquals(root, bounds(MAP_TAG), "the map is not the whole screen")
        for (step in 1..2) {
            if (step == 2) { click("tutorial:next"); waitStep(2) }
            val card = bounds(COACH_MARK_TAG)
            assertTrue(root.holds(card), "card $card outside $root")
            for (other in listOf("btn:ready", "orders-handle", "btn:menu", "phase-pill", "unit:lon")) {
                assertTrue(!card.overlaps(bounds(other)), "step $step: card $card overlaps $other ${bounds(other)}")
            }
        }
        app.scope.cancel()
    }

    // VAL-UI-019 e: the spotlight stays on its element while the map moves under it.
    @Test
    fun spotlightFollowsThePannedMap() = runAt(TestScreen.EMULATOR) {
        val app = openApp()
        click("btn:tutorial"); waitStep(1); waitTag(MAP_TAG); click("tutorial:next"); waitStep(2)
        assertSpotOn("unit:lon")
        val map = bounds(MAP_TAG)
        // Touch the map away from the card, which keeps its touches.
        val card = bounds(COACH_MARK_TAG)
        val c = Offset(if (card.center.x < map.center.x) map.width * 0.8f else map.width * 0.2f, map.height * 0.5f)
        // Zoom in first, around London so it stays in view: at the opening zoom the map may
        // have no room to move.
        val lon = bounds("unit:lon").center - map.topLeft
        onNodeWithTag(MAP_TAG).performTouchInput {
            pinch(Offset(lon.x - 40, lon.y), Offset(lon.x - 80, lon.y), Offset(lon.x + 40, lon.y), Offset(lon.x + 80, lon.y), 300)
        }
        waitForIdle()
        assertSpotOn("unit:lon")
        val before = bounds("unit:lon")
        onNodeWithTag(MAP_TAG).performTouchInput {
            swipe(c, c - Offset(160f, 90f), 300)
        }
        waitForIdle()
        assertTrue(bounds("unit:lon") != before, "the map did not move")
        assertSpotOn("unit:lon")
        app.scope.cancel()
    }

    // VAL-TUT-008: with the arc or the orders sheet open, Back closes only that layer first.
    @Test
    fun backClosesTheArcAndTheSheetBeforeLeaving() = runAt(TestScreen.EMULATOR) {
        val app = openApp()
        click("btn:tutorial"); waitStep(1); click("tutorial:next"); waitStep(2)
        click("unit:lon")
        waitTag("order-type:Move")
        runOnIdle { assertTrue(app.navigator.back()) }
        waitForIdle()
        assertTrue(!has("order-type:Move"), "the arc is still open")
        assertEquals(AppMode.Tutorial, app.navigator.shown)
        assertTrue(has("tutorial:step-2"))
        click("orders-handle")
        waitTag("sheet:orders")
        runOnIdle { assertTrue(app.navigator.back()) }
        waitForIdle()
        assertTrue(!has("sheet:orders"), "the sheet is still open")
        assertTrue(has("tutorial:step-2"))
        click("btn:menu")
        waitTag("sheet:menu")
        runOnIdle { assertTrue(app.navigator.back()) }
        waitForIdle()
        assertTrue(!has("sheet:menu"), "the menu is still open")
        assertTrue(has("tutorial:step-2"))
        runOnIdle { assertTrue(app.navigator.back()) }
        waitTag("home-title")
        assertEquals(AppMode.Home, app.navigator.shown)
        app.scope.cancel()
    }

    private fun ComposeUiTest.desc(tag: String): String =
        onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()

    // VAL-UI-020 (tutorial part): spoken labels in the UI language, a pane title on the coach mark.
    private fun labels(locale: String) = runAt(TestScreen.EMULATOR, locale) {
        val strings = tutorialStrings(if (locale == "ru") "values-ru" else "values")
        val all = File(if (locale == "ru") "src/commonMain/composeResources/values-ru/strings.xml" else "src/commonMain/composeResources/values/strings.xml").readText()
        fun res(key: String) = Regex("""<string name="$key">(.*?)</string>""").find(all)!!.groupValues[1]
        val app = openApp()
        click("btn:tutorial"); waitStep(1)
        val pane = onNodeWithTag(COACH_MARK_TAG).fetchSemanticsNode().config.getOrNull(SemanticsProperties.PaneTitle).orEmpty()
        assertTrue(pane.startsWith(strings.getValue("tutorial_title")), "coach-mark pane title '$pane'")
        assertEquals(strings.getValue("tutorial_next"), text("tutorial:next").trim())
        assertEquals(strings.getValue("tutorial_close"), text("tutorial:exit").trim())
        click("tutorial:next"); waitStep(2)
        assertEquals(res("ready_desc").replace("%1\$d", "0").replace("%2\$d", "1"), desc("btn:ready"))
        assertTrue(text("orders-handle").contains("0"), "orders-handle '${text("orders-handle")}'")
        assertTrue(desc("btn:menu").isNotBlank())
        click("unit:lon")
        assertTrue(text("order-type:Move").isNotBlank())
        click("order-type:Move")
        assertTrue(desc("prompt-pill").length > 3, "prompt-pill '${desc("prompt-pill")}'")
        assertTrue(desc("btn:back-to-types").isNotBlank())
        assertEquals(res("tutorial_hint_target").replace("%1\$s", text("target:par").trim()), text("tutorial:hint"))
        app.scope.cancel()
    }

    @Test
    fun spokenLabelsInEnglish() = labels("en")

    @Test
    fun spokenLabelsInRussian() = labels("ru")

    // VAL-UI-021 (tutorial part): every clickable overlay node is at least 48 dp both ways.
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
        check("home")
        click("btn:tutorial"); waitStep(1); check("coach mark")
        click("tutorial:next"); waitStep(2)
        click("unit:lon"); check("arc")
        click("order-type:Move"); check("prompt pill")
        click("orders-handle"); waitTag("sheet:orders"); check("orders sheet with targets")
        app.scope.cancel()
    }

    // The spotlighted Berlin dot of the Support step lies clear of the order line at the bottom and
    // takes a real touch (that the line lets touches through is OneScreenStateTest's).
    @Test
    fun theSpotlightedTargetDotTakesARealTouch() = runAt(TestScreen.EMULATOR) {
        val app = openApp()
        click("btn:tutorial"); waitStep(1); click("tutorial:next"); waitStep(2)
        click("unit:lon"); click("order-type:Move"); click("target:par"); waitStep(3)
        click("unit:lon"); click("order-type:Hold"); waitStep(4)
        click("unit:lon"); click("order-type:Support"); click("target:par")
        assertSpotOn("target:ber")
        val ber = bounds("target:ber")
        assertTrue(!ber.overlaps(bounds("prompt-pill")), "the spotlighted Berlin dot $ber is under the order line")
        onRoot().performTouchInput { click(ber.center) }
        waitForIdle()
        waitStep(5)
        assertEquals(TutorialLessons.SUPPORT_ORDER, app.tutorial.game.orders.value.orders["lon"])
        app.scope.cancel()
    }

    @Test
    fun backAtStepTwoReturnsHomeAndNewGameStillWorks() = runAt(TestScreen.EMULATOR) {        val app = openApp()
        click("btn:tutorial")
        waitStep(1)
        click("tutorial:next")
        waitStep(2)
        runOnIdle { assertTrue(app.navigator.back()) }
        waitTag("home-title")
        assertEquals(AppMode.Home, app.navigator.shown)
        click("btn:new-game")
        assertEquals(Overlay.NewGame, app.navigator.shown)
        app.scope.cancel()
    }

    @Test
    fun closeControlLeavesMidWay() = runAt(TestScreen.EMULATOR) {
        val app = openApp()
        click("btn:tutorial")
        waitStep(1)
        click("tutorial:next")
        waitStep(2)
        click("tutorial:exit")
        waitTag("home-title")
        assertEquals(AppMode.Home, app.navigator.shown)
        click("btn:tutorial")
        waitStep(1)
        app.scope.cancel()
    }

    @Test
    fun everyTutorialKeyHasARussianText() {
        val en = tutorialStrings("values")
        val ru = tutorialStrings("values-ru")
        assertTrue(en.size >= TutorialLessons.RESULT + 4, "en keys ${en.keys}")
        assertEquals(en.keys, ru.keys)
        for ((k, v) in ru) {
            assertTrue(v.isNotBlank(), k)
            if (k.startsWith("tutorial_step_") && k != "tutorial_step_of") {
                assertTrue(v.any { it in 'а'..'я' || it in 'А'..'Я' }, "$k is not Russian: $v")
                assertTrue(v != en[k], "$k is the English text")
            }
        }
        for (n in TutorialLessons.INTRO..TutorialLessons.RESULT) assertTrue("tutorial_step_$n" in en, "missing step $n")
    }

}
