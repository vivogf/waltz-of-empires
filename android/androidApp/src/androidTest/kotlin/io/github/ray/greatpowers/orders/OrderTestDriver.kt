package io.github.ray.greatpowers.orders

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.GreatPowersApplication
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.map.MapTestDriver
import io.github.ray.greatpowers.map.backToHome
import io.github.ray.greatpowers.shared.model.NewGameConfig
import io.github.ray.greatpowers.shared.model.OrderTreeDto
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.ORDERS_HANDLE_TAG
import io.github.ray.greatpowers.shared.ui.ORDERS_SHEET_TAG
import io.github.ray.greatpowers.shared.ui.PROMPT_PILL_TAG
import io.github.ray.greatpowers.shared.ui.READY_CONFIRM_BUTTON_TAG
import io.github.ray.greatpowers.shared.ui.READY_CONFIRM_TAG
import io.github.ray.greatpowers.shared.ui.RESULTS_NEXT_TAG
import kotlinx.coroutines.runBlocking

/** F-START of the validation contract: NewGame classical, seed 1, human England, random bots. */
val F_START = NewGameConfig(variant = "classical", seed = 1, human = "England", botLevel = "random")

/** Reads a scenario save committed under androidTest/assets/scenarios/ (copied there by the Go test TestScenarioFixtures). */
fun scenarioSave(name: String): String =
    InstrumentationRegistry.getInstrumentation().context.assets.open("scenarios/$name.json").bufferedReader().use { it.readText() }

/**
 * Drives order entry on the Game screen of the real app (real Go core): taps unit/province nodes
 * on the map with real touch input, clicks the order arc's chips, the target dots and the orders
 * sheet, and reads the tree from the core. Reads and clicks of sheet parts (rows, prompt, hints)
 * open the sheet first; the sheet closes again on the next map tap.
 */
class OrderTestDriver(private val rule: ComposeTestRule, private val scenario: ActivityScenario<MainActivity>) {
    // The application object, also for tests that start a game through the UI instead of open().
    val app: GreatPowersApplication
        get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as GreatPowersApplication

    val game: GameStateHolder get() = app.game

    /** Opens F-START ("f-start") or a scenario save and waits for the map and the tree. */
    fun open(name: String) {
        scenario.onActivity { _ ->
            // Test clicks follow each other faster than a person taps; the double-tap guard
            // (covered by OrderPanelUiTest.doubleTapDoesNotPickTheNextStepsItem) would drop them.
            app.game.pickGuardMs = 0
            if (name == "f-start") app.startGame(F_START) else app.loadGame(scenarioSave(name))
        }
        rule.waitUntil(20_000) { (game.state.value as? GameUiState.Ready) != null && game.orders.value.entry != null }
        MapTestDriver(rule).waitReady(fitWhole = true)
    }

    fun close() = scenario.backToHome()

    val ready: GameUiState.Ready get() = game.state.value as GameUiState.Ready

    /** The human's LegalOrders tree straight from the core (not the UI's copy). */
    fun coreTree(): OrderTreeDto = runBlocking { app.repository.legalOrders(ready.gameId, ready.game.human) }

    /**
     * A real touch on the centre of a map node (`unit:<id>` or `province:<id>`); a node under
     * a HUD part or off screen gets the accessibility click instead.
     */
    fun tapMap(tag: String) = MapTestDriver(rule).tapNode(tag)

    /** An accessibility click on a province node: the same call as a tap, without touch injection. */
    fun clickProvince(id: String) {
        rule.onNodeWithTag("province:$id").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
    }

    /** An accessibility click on the dislodged unit drawn in province [id] (Retreat phase). */
    fun clickDislodged(id: String) {
        rule.onNodeWithTag("unit-dislodged:$id").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
    }

    /** Taps the map [id] on the New game map list once the core's map list is shown. */
    fun pickMap(id: String = "classical") {
        rule.waitUntil(20_000) { tags("variant:$id").isNotEmpty() }
        click("variant:$id")
    }

    /**
     * Clicks a control by test tag. Sheet parts open the sheet and are scrolled into view. A
     * target with no `target:` node but a `choice:` chip of the same token (a build's coast)
     * clicks the chip. A target dot on the map gets a real touch when the map shows its centre.
     * `btn:cancel-order` without the prompt pill (no pick yet) is the system Back, which closes
     * the arc.
     */
    fun click(tag: String) {
        when {
            tag == "btn:cancel-order" && !has(tag) -> {
                closeSheet()
                InstrumentationRegistry.getInstrumentation().runOnMainSync { app.navigator.back() }
                rule.waitForIdle()
                return
            }
            tag.startsWith("target:") && !has(tag) && has("choice:" + tag.removePrefix("target:")) ->
                return click("choice:" + tag.removePrefix("target:"))
            tag.startsWith("target:") && !has(ORDERS_SHEET_TAG) -> return MapTestDriver(rule).tapNode(tag)
            inSheet(tag) -> openSheet()
        }
        val node = rule.onNodeWithTag(tag)
        runCatching { node.performScrollTo() }
        node.performClick()
        rule.waitForIdle()
    }

    private fun has(tag: String): Boolean = rule.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** True for the parts that only the orders sheet shows. */
    private fun inSheet(tag: String): Boolean =
        SHEET_PREFIXES.any { tag.startsWith(it) } || (tag == "order-prompt" && !has(PROMPT_PILL_TAG))

    /** Opens the orders sheet; without the handle (turn animation, game over) there is no sheet to open. */
    fun openSheet() {
        if (has(ORDERS_SHEET_TAG) || !has(ORDERS_HANDLE_TAG)) return
        rule.onNodeWithTag(ORDERS_HANDLE_TAG).performClick()
        rule.waitForIdle()
    }

    fun closeSheet() {
        if (!has(ORDERS_SHEET_TAG)) return
        rule.onNodeWithTag(ORDERS_HANDLE_TAG).performClick()
        rule.waitForIdle()
    }

    /** Test tags with [prefix] present in the semantics tree, without the prefix (rows and errors: in the opened sheet). */
    fun tags(prefix: String): Set<String> {
        if (inSheet(prefix)) openSheet()
        return rule.onAllNodes(SemanticsMatcher("tag starts with $prefix") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true }, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.TestTag].removePrefix(prefix) }
            .toSet()
    }

    fun text(tag: String): String {
        if (inSheet(tag)) openSheet()
        return rule.onAllNodesWithTag(tag).fetchSemanticsNodes().first().config.getOrNull(SemanticsProperties.Text)?.joinToString(" ").orEmpty()
    }

    fun bounds(tag: String): Rect = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInWindow

    /**
     * Taps Ready; with orders missing Ready opens the confirmation card and this taps End turn
     * anyway (`btn:ready-confirm`), so the core defaults fill the rest.
     */
    fun ready() {
        click("btn:ready")
        endTurnAnywayIfAsked()
    }

    /** Taps End turn anyway when the Ready confirmation card is open. */
    fun endTurnAnywayIfAsked() {
        if (!has(READY_CONFIRM_TAG)) return
        rule.onNodeWithTag(READY_CONFIRM_BUTTON_TAG).performClick()
        rule.waitForIdle()
    }

    /** Taps Ready (and End turn anyway when asked), waits until Submit and Advance are done, then closes the results panel. */
    fun readyAndWait(timeoutMs: Long = 60_000) {
        ready()
        rule.waitUntil(timeoutMs) { !game.orders.value.busy }
        rule.waitForIdle()
        nextIfResults()
    }

    /** Taps «Дальше» when the turn results panel is open. */
    fun nextIfResults() {
        if (game.results.value == null) return
        rule.onNodeWithTag(RESULTS_NEXT_TAG).performClick()
        rule.waitForIdle()
    }

    private companion object {
        val SHEET_PREFIXES = listOf("order-row:", "order-delete:", "order-error:", "order-panel-error", "phase-hint", "orders-empty", "orders-none", "orders-title")
    }

    /** Enters one order with map taps (unit) and clicks (arc chip, target dots). */
    fun enter(src: String, chip: String, vararg picks: String) {
        tapMap("unit:$src")
        click("order-type:$chip")
        picks.forEach { click("target:$it") }
    }
}
