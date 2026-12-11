package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.text.TextLayoutResult
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.orders.Chips
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.fitWholeMap
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.testing.tapMapNode
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.ORDER_ARC_TAG
import io.github.ray.greatpowers.shared.ui.PROMPT_PILL_TAG
import io.github.ray.greatpowers.shared.ui.newGameConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The via-convoy switch of an army's Move pick lives in the bottom order line, not in the fan
 * (VAL-CHIP-007): in F-CONVOY (England's A yor, F nth, F lon) after `unit:yor` → Move the line
 * holds `toggle:via-convoy` (a switch, off, "Via convoy"); it toggles the targets between the
 * plain Move and the MoveViaConvoy lists. A fleet's Move and an army without a convoy option
 * show no switch, nor does another pick of the army (Support). A double tap toggles it once. On three screens, English and Russian, text ×1 and ×1.3, the switch fits the
 * line beside the prompt and its buttons, before the cancel button, whole, with a tap area at least 48 dp high.
 */
@OptIn(ExperimentalTestApi::class)
class ViaConvoyLineUiTest {
    /** A yor's plain Move targets and its MoveViaConvoy targets in F-CONVOY. */
    private val plain = setOf("bel", "den", "edi", "hol", "lon", "lvp", "nwy", "wal")
    private val convoyed = setOf("bel", "den", "edi", "hol", "lon", "nwy")

    private val switchTag = "toggle:via-convoy"

    /** Opens [scenario]; the double-tap guard is off ([guardMs] 0) unless a test sets it with its own [clock]. */
    private fun ComposeUiTest.open(scenario: String = "f-convoy", guardMs: Long = 0, clock: () -> Long = { 0L }): Pair<GameStateHolder, CoroutineScope> {
        val engine = ScenarioFakeEngine(graph = true)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = GameStateHolder(GameRepository(engine), scope, clock, settings = MemoryAppSettings(false)).apply { pickGuardMs = guardMs }
        if (scenario == "f-start") game.newGame(newGameConfig("England", "normal", seed = 1)) else game.load(Scenarios.save(scenario))
        setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        fitWholeMap()
        waitUntil(timeoutMillis = 10_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null && engine.graphCalls == 1 && game.graph.value != null }
        waitForIdle()
        return game to scope
    }

    private fun ComposeUiTest.has(tag: String): Boolean = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.bounds(tag: String): Rect = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.targets(): Set<String> =
        onAllNodes(SemanticsMatcher("target dot") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("target:") == true })
            .fetchSemanticsNodes().mapTo(sortedSetOf()) { it.config[SemanticsProperties.TestTag].removePrefix("target:") }

    private fun ComposeUiTest.state(): ToggleableState? = onNodeWithTag(switchTag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState)

    /** `unit:<src>` then the fan's Move button. */
    private fun ComposeUiTest.moveOf(src: String) {
        tapMapNode("unit:$src")
        waitUntilAtLeastOneExists(hasTestTag("order-type:Move"), 5_000)
        onNodeWithTag("order-type:Move").performClick()
        waitForIdle()
    }

    private fun switchInTheLine(locale: String, text: String) = runAt(locale = locale) {
        val (game, scope) = open()
        tapMapNode("unit:yor")
        waitUntilAtLeastOneExists(hasTestTag("order-type:Move"), 5_000)
        assertTrue(!has(switchTag), "$locale: a switch before Move")
        onNodeWithTag("order-type:Move").performClick()
        waitForIdle()
        // In the order line, not in the fan: the fan has no buttons during the pick.
        onNode(hasTestTag(switchTag) and hasAnyAncestor(hasTestTag(PROMPT_PILL_TAG))).assertExists("$locale: no switch in the order line")
        assertTrue(!has(ORDER_ARC_TAG), "$locale: the fan stays open during the Move pick")
        val node = onNodeWithTag(switchTag).fetchSemanticsNode()
        assertEquals(Role.Switch, node.config.getOrNull(SemanticsProperties.Role), "$locale: role")
        assertEquals(ToggleableState.Off, state(), "$locale: state")
        assertEquals(listOf(text), node.config.getOrNull(SemanticsProperties.Text)?.map { it.text }, "$locale: text")
        assertEquals(plain, targets(), "$locale: plain Move targets")
        onNodeWithTag(switchTag).performClick()
        waitForIdle()
        assertEquals(ToggleableState.On, state(), "$locale: state after a tap")
        assertTrue(game.orders.value.draft?.viaConvoy == true, "$locale: the draft is not via convoy")
        assertEquals(convoyed, targets(), "$locale: MoveViaConvoy targets")
        onNodeWithTag(switchTag).performClick()
        waitForIdle()
        assertEquals(ToggleableState.Off, state(), "$locale: state after a second tap")
        assertEquals(plain, targets(), "$locale: plain Move targets again")
        scope.cancel()
    }

    @Test fun switchInTheOrderLine() = switchInTheLine("en", "Via convoy")

    @Test fun switchInTheOrderLineInRussian() = switchInTheLine("ru", "Через конвой")

    @Test
    fun noSwitchForAFleet() = runAt {
        val (_, scope) = open()
        moveOf("nth")
        assertTrue(targets().isNotEmpty(), "no targets for F nth")
        assertTrue(!has(switchTag), "a switch for F nth")
        scope.cancel()
    }

    /** The switch belongs to the Move pick only: A yor's Support pick (its army has a convoy option) shows none. */
    @Test
    fun noSwitchInASupportPick() = runAt {
        val (game, scope) = open()
        tapMapNode("unit:yor")
        waitUntilAtLeastOneExists(hasTestTag("order-type:Support"), 5_000)
        onNodeWithTag("order-type:Support").performClick()
        waitForIdle()
        assertEquals(Chips.SUPPORT, game.orders.value.draft?.chip)
        assertTrue(targets().isNotEmpty(), "no targets for the Support of A yor")
        assertTrue(!has(switchTag), "a switch in the Support pick of A yor")
        scope.cancel()
    }

    /**
     * The switch keeps the double-tap guard (shipped window, 300 ms): a second tap on the same
     * spot 120 ms after the one that turned it on is dropped, so it stays on with the
     * MoveViaConvoy targets; a tap 500 ms after that one turns it off.
     */
    @Test
    fun doubleTapOnTheSwitchTogglesOnce() = runAt {
        var now = 0L
        val (game, scope) = open(guardMs = GameStateHolder.PICK_GUARD_MS, clock = { now })
        tapMapNode("unit:yor")
        waitUntilAtLeastOneExists(hasTestTag("order-type:Move"), 5_000)
        now = 1_000
        onNodeWithTag("order-type:Move").performTouchInput { click() }
        waitForIdle()
        now = 2_000
        onNodeWithTag(switchTag).performTouchInput { click() }
        waitForIdle()
        assertEquals(ToggleableState.On, state(), "the first tap")
        now = 2_120
        onNodeWithTag(switchTag).performTouchInput { click() }
        waitForIdle()
        assertEquals(ToggleableState.On, state(), "the second tap of a double tap toggled the switch back")
        assertTrue(game.orders.value.draft?.viaConvoy == true, "the draft is not via convoy")
        assertEquals(convoyed, targets(), "MoveViaConvoy targets")
        now = 2_500
        onNodeWithTag(switchTag).performTouchInput { click() }
        waitForIdle()
        assertEquals(ToggleableState.Off, state(), "a deliberate tap after the window")
        assertEquals(plain, targets(), "plain Move targets again")
        scope.cancel()
    }

    @Test
    fun noSwitchForAnArmyWithoutAConvoyOption() = runAt {
        val (_, scope) = open("f-start")
        moveOf("lvp")
        assertTrue(targets().isNotEmpty(), "no targets for A lvp")
        assertTrue(!has(switchTag), "a switch for A lvp")
        scope.cancel()
    }

    /** Text ×1 and ×1.3 on [screen] in [locale]: the switch fits the line, whole, beside the prompt and the line's buttons. */
    private fun fits(screen: TestScreen, locale: String) {
        val dp = screen.density.density
        val failures = mutableListOf<String>()
        for (font in listOf(1f, 1.3f)) runAt(screen, locale, fontScale = font) {
            val case = "$screen $locale x$font"
            val (_, scope) = open()
            moveOf("yor")
            if (!has(switchTag)) {
                failures += "$case: no switch"
            } else {
                val switch = bounds(switchTag)
                val root = onRoot().fetchSemanticsNode().boundsInRoot
                if (switch.height < 48f * dp - 0.5f) failures += "$case: switch $switch under 48 dp high"
                if (switch.left < root.left - 0.5f || switch.right > root.right + 0.5f || switch.bottom > root.bottom + 0.5f) failures += "$case: switch $switch off screen $root"
                for (other in listOf("order-unit", "order-prompt", "btn:back-to-types", "btn:cancel-order")) {
                    if (!has(other)) {
                        failures += "$case: no $other"
                        continue
                    }
                    val b = bounds(other)
                    val x = switch.intersect(b)
                    if (x.width > 0.5f && x.height > 0.5f) failures += "$case: switch $switch overlaps $other $b"
                }
                // The switch stands before the cancel button, which keeps the line's end.
                if (has("btn:cancel-order") && switch.right > bounds("btn:cancel-order").left + 0.5f) failures += "$case: switch $switch not before btn:cancel-order ${bounds("btn:cancel-order")}"
                val line = bounds(PROMPT_PILL_TAG)
                for (other in listOf("unit-column", "btn:ready")) {
                    if (line.overlaps(bounds(other))) failures += "$case: line $line overlaps $other ${bounds(other)}"
                }
                // The switch's label shows whole: one line, no ellipsis, not clipped.
                val text = onNodeWithTag("via-convoy-text", useUnmergedTree = true).fetchSemanticsNode()
                val results = mutableListOf<TextLayoutResult>()
                text.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
                val layout = results.single()
                if (layout.lineCount != 1 || layout.isLineEllipsized(0)) failures += "$case: switch label '${layout.layoutInput.text}' cut: lines ${layout.lineCount}"
                if (text.boundsInRoot.width < text.size.width - 1f || text.boundsInRoot.height < text.size.height - 1f) failures += "$case: switch label clipped ${text.boundsInRoot} of ${text.size}"
                if (!switch.contains(text.boundsInRoot.center)) failures += "$case: label ${text.boundsInRoot} outside the switch $switch"
            }
            scope.cancel()
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test fun fitsOnPhone() = fits(TestScreen.PHONE, "en")

    @Test fun fitsOnPhoneInRussian() = fits(TestScreen.PHONE, "ru")

    @Test fun fitsOnOppoSafeArea() = fits(TestScreen.OPPO_SAFE, "en")

    @Test fun fitsOnOppoSafeAreaInRussian() = fits(TestScreen.OPPO_SAFE, "ru")

    @Test fun fitsOnEmulator() = fits(TestScreen.EMULATOR, "en")

    @Test fun fitsOnEmulatorInRussian() = fits(TestScreen.EMULATOR, "ru")
}
