package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapOrdersKey
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.fitWholeMap
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.testing.tapMapNode
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.READY_BADGE_TAG
import io.github.ray.greatpowers.shared.ui.newGameConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Owner item 3 on the Game screen (architecture §4.3, VAL-BUILD-003…006, VAL-OWN-003): the cancel
 * chip of a source that already has an Adjustment order, the unit-type replace, the full-limit
 * hint in the hint place (ru and en) and its clearing, and pending builds of a save. Driven like
 * a player against [ScenarioFakeEngine].
 */
@OptIn(ExperimentalTestApi::class)
class BuildCancelMoveUiTest {
    private class Opened(val game: GameStateHolder, val scope: CoroutineScope)

    private fun ComposeUiTest.open(scenario: String): Opened {
        val engine = ScenarioFakeEngine()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = GameStateHolder(GameRepository(engine), scope, settings = MemoryAppSettings(false)).apply { pickGuardMs = 0 }
        // F-START is a new game (it has no save file); the others load their crafted save.
        if (scenario == "f-start") game.newGame(newGameConfig("England", "normal", seed = 1)) else game.load(Scenarios.save(scenario))
        setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}, selectionCamera = false) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        fitWholeMap()
        waitUntil(timeoutMillis = 10_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null }
        waitForIdle()
        return Opened(game, scope)
    }

    private fun ComposeUiTest.click(tag: String) {
        onNodeWithTag(tag).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.has(tag: String) = onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.tags(prefix: String): Set<String> =
        onAllNodes(SemanticsMatcher("tag starts with $prefix") { n -> n.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true }, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.TestTag].removePrefix(prefix) }
            .toSet()

    private fun ComposeUiTest.text(tag: String): String =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString(" ").orEmpty()

    /** The label of a fan chip (its row merges the label text into itself). */
    private fun ComposeUiTest.chipText(tag: String): String =
        onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString(" ").orEmpty()

    private fun ComposeUiTest.mapConfig() = onNodeWithTag(MAP_TAG).fetchSemanticsNode().config

    private fun ComposeUiTest.openSheet() {
        if (!has("sheet:orders")) click("orders-handle")
    }

    private fun ComposeUiTest.closeSheet() {
        if (has("sheet:orders")) click("orders-handle")
    }

    /** Enters one build by map taps and arc clicks. */
    private fun ComposeUiTest.build(base: String, type: String, coast: String? = null) {
        tapMapNode("province:$base")
        click("order-type:Build")
        click("choice:$type")
        if (coast != null) click("choice:$coast")
    }

    // VAL-BUILD-003: the choice of a centre with a pending build offers the types and the cancel;
    // cancel removes the mark, the badge drops by 1, the shortfall grows by 1, the row leaves.
    @Test
    fun cancelChipRemovesTheBuildFromTheMap() = runAt {
        val o = open("f-build")
        build("mos", "Army")
        assertEquals("1/2", text(READY_BADGE_TAG))
        assertEquals(listOf(listOf("mos", "Build", "Army")), mapConfig()[MapOrdersKey])
        openSheet()
        assertTrue(has("order-row:mos"))
        closeSheet()
        // A tap on the centre with the pending build reopens its choice with the cancel chip.
        tapMapNode("province:mos")
        assertEquals(setOf("Build"), tags("order-type:"))
        assertTrue(has("order-cancel:mos"), "no cancel chip in the choice of a pending build")
        click("order-cancel:mos")
        assertTrue(o.game.orders.value.orders.isEmpty())
        assertEquals(emptyList<List<String>>(), mapConfig()[MapOrdersKey])
        assertEquals("0/2", text(READY_BADGE_TAG))
        openSheet()
        assertTrue(!has("order-row:mos"), "the row stayed in the sheet")
        assertEquals("2 builds unused — they will be lost", text("order-missing:builds"))
        o.scope.cancel()
    }

    // VAL-BUILD-003: deleting from the orders sheet still works next to the map cancel.
    @Test
    fun sheetDeleteStillWorks() = runAt {
        val o = open("f-build")
        build("mos", "Army")
        openSheet()
        click("order-delete:mos")
        assertTrue(o.game.orders.value.orders.isEmpty())
        assertTrue(!has("order-row:mos"))
        assertEquals("0/2", text(READY_BADGE_TAG))
        o.scope.cancel()
    }

    // VAL-BUILD-004: the other unit type replaces the order; one row, same count, new mark.
    @Test
    fun theOtherTypeReplacesTheBuildOnScreen() = runAt {
        val o = open("f-build-a")
        build("edi", "Army")
        assertEquals("1/1", text(READY_BADGE_TAG))
        tapMapNode("province:edi")
        assertEquals(setOf("Build"), tags("order-type:"))
        assertTrue(has("order-cancel:edi"))
        click("order-type:Build")
        assertEquals(setOf("Army", "Fleet"), tags("choice:"))
        click("choice:Fleet")
        assertEquals(mapOf("edi" to listOf("edi", "Build", "Fleet")), o.game.orders.value.orders)
        assertEquals(listOf(listOf("edi", "Build", "Fleet")), mapConfig()[MapOrdersKey])
        assertEquals("1/1", text(READY_BADGE_TAG))
        openSheet()
        assertEquals(setOf("edi"), tags("order-row:"))
        o.scope.cancel()
    }

    // VAL-BUILD-005: after a cancel the build goes to another free centre; at the limit a tap on
    // another free centre shows the hint and creates no order; the next tap clears the hint.
    @Test
    fun fullLimitShowsTheHintAndTheNextTapClearsIt() = runAt {
        val o = open("f-build")
        build("mos", "Army")
        build("sev", "Fleet")
        assertEquals("2/2", text(READY_BADGE_TAG))
        // At the limit: a tap on another free home centre shows the hint, no order, no arc.
        tapMapNode("province:war")
        assertTrue(has("hint-pill"), "no hint pill at the full limit")
        assertEquals(
            "All builds used. Tap a build to cancel it.",
            text("hint-pill-text"),
        )
        assertEquals(emptySet<String>(), tags("order-type:"))
        assertEquals(setOf("mos", "sev"), o.game.orders.value.orders.keys)
        // The sheet shows the same hint in its prompt place.
        openSheet()
        assertEquals("All builds used. Tap a build to cancel it.", text("order-prompt"))
        closeSheet()
        // The next tap clears the hint (a plain selection with its own prompt).
        tapMapNode("province:war")
        val lingering = onAllNodes(hasTestTag("hint-pill"), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(lingering.isEmpty(), "the limit hint stayed after the next tap; limitFull=${o.game.orders.value.limitFull} selected=${o.game.orders.value.selected} nodes=${lingering.map { it.config.getOrNull(SemanticsProperties.Text)?.joinToString() }}")
        // An order change clears it too: cancel one build from the map, then the limit is free.
        tapMapNode("province:war") // hint again
        assertTrue(has("hint-pill"))
        tapMapNode("province:mos")
        click("order-cancel:mos")
        assertEquals(setOf("sev"), o.game.orders.value.orders.keys)
        assertTrue(!has("hint-pill"))
        // After the cancel the build goes to the other free centre.
        build("war", "Army")
        assertEquals(setOf("sev", "war"), o.game.orders.value.orders.keys)
        assertEquals("2/2", text(READY_BADGE_TAG))
        o.scope.cancel()
    }

    // VAL-BUILD-005: the hint in Russian.
    @Test
    fun fullLimitHintInRussian() = runAt(locale = "ru") {
        val o = open("f-build")
        build("mos", "Army")
        build("sev", "Fleet")
        tapMapNode("province:war")
        assertTrue(has("hint-pill"))
        assertEquals(
            "Все постройки использованы. Отмените постройку касанием.",
            text("hint-pill-text"),
        )
        assertEquals(setOf("mos", "sev"), o.game.orders.value.orders.keys)
        o.scope.cancel()
    }

    // VAL-BUILD-005: a unit tile of a free root at the limit shows the same hint (no silent
    // selection); a tap on another free root while a pick is open explains the limit in the
    // prompt pill and keeps the pick.
    @Test
    fun fullLimitReportsFromTheUnitTileAndDuringAPick() = runAt {
        val o = open("f-build")
        build("mos", "Army")
        build("sev", "Fleet")
        // The unit tile of the free war centre reports the full limit.
        click("unit-tile:war")
        assertTrue(has("hint-pill"), "no hint for a unit tile at the full limit")
        assertEquals("All builds used. Tap a build to cancel it.", text("hint-pill-text"))
        assertEquals(setOf("mos", "sev"), o.game.orders.value.orders.keys)
        // A tap on a free root while a type pick is open explains the limit over the open pick.
        tapMapNode("province:sev")
        click("order-type:Build")
        assertEquals(setOf("Army", "Fleet"), tags("choice:"))
        tapMapNode("province:war")
        assertTrue(has("prompt-pill"), "no prompt pill for an at-limit tap during an open pick")
        assertEquals("All builds used. Tap a build to cancel it.", text("order-prompt"))
        assertEquals(setOf("Army", "Fleet"), tags("choice:"))
        assertEquals(setOf("mos", "sev"), o.game.orders.value.orders.keys)
        // Closing the pick with the pill's X clears the report: the next at-limit tap reports
        // again instead of being silent (the stale report would swallow it).
        click("btn:cancel-order")
        assertTrue(!has("prompt-pill"))
        tapMapNode("province:stp")
        assertTrue(has("hint-pill"), "the next at-limit tap after the X went silent")
        assertEquals("All builds used. Tap a build to cancel it.", text("hint-pill-text"))
        o.scope.cancel()
    }

    // VAL-BUILD-006: a pending disband is cancelled from the map the same way (en and ru labels).
    private fun disbandCancel(locale: String, chipText: String) = runAt(locale = locale) {
        val o = open("f-disband")
        tapMapNode("unit:gal")
        click("order-type:Disband")
        assertEquals("1/2", text(READY_BADGE_TAG))
        tapMapNode("unit:gal")
        assertTrue(has("order-cancel:gal"), "no cancel chip for a pending disband")
        assertEquals(chipText, chipText("order-cancel:gal"))
        click("order-cancel:gal")
        assertTrue(o.game.orders.value.orders.isEmpty())
        assertEquals("0/2", text(READY_BADGE_TAG))
        openSheet()
        assertTrue(!has("order-row:gal"))
        assertEquals(
            if (locale == "ru") "2 роспуска не выбраны — их выберет игра" else "2 disbands missing — the game will choose",
            text("order-missing:disbands"),
        )
        o.scope.cancel()
    }

    @Test
    fun cancelChipRemovesTheDisbandEn() = disbandCancel("en", "Cancel disband")

    @Test
    fun cancelChipRemovesTheDisbandRu() = disbandCancel("ru", "Отменить роспуск")

    // The cancel chip's build label in both languages.
    private fun buildCancelLabel(locale: String, chipText: String) = runAt(locale = locale) {
        val o = open("f-build")
        build("mos", "Army")
        tapMapNode("province:mos")
        assertEquals(chipText, chipText("order-cancel:mos"))
        o.scope.cancel()
    }

    @Test
    fun cancelChipBuildLabelEn() = buildCancelLabel("en", "Cancel build")

    @Test
    fun cancelChipBuildLabelRu() = buildCancelLabel("ru", "Отменить постройку")

    // VAL-OWN-003: a save with a pending build (F-BUILD-A) reopens with the silhouette and the
    // row, and the build can be cancelled from the map.
    @Test
    fun pendingBuildOfASaveReopensAndCancels() = runAt {
        val o = open("f-build-a")
        // The pending order of the save is already entered: mark on the map, row in the sheet.
        assertEquals(mapOf("edi" to listOf("edi", "Build", "Army")), o.game.orders.value.orders)
        assertEquals(listOf(listOf("edi", "Build", "Army")), mapConfig()[MapOrdersKey])
        assertEquals("1/1", text(READY_BADGE_TAG))
        openSheet()
        assertTrue(has("order-row:edi"))
        closeSheet()
        tapMapNode("province:edi")
        assertTrue(has("order-cancel:edi"))
        click("order-cancel:edi")
        assertTrue(o.game.orders.value.orders.isEmpty())
        assertEquals(emptyList<List<String>>(), mapConfig()[MapOrdersKey])
        assertEquals("0/1", text(READY_BADGE_TAG))
        o.scope.cancel()
    }

    // Movement and Retreat entry does not change: no cancel chip, no limit hint.
    @Test
    fun movementAndRetreatEntryHasNoCancelChip() = runAt {
        val o = open("f-start")
        tapMapNode("unit:lon")
        click("order-type:Move")
        click("target:nth")
        tapMapNode("unit:lon")
        // The London fleet's own types (a fleet never convoys).
        assertEquals(setOf("Hold", "Move", "Support"), tags("order-type:"))
        assertTrue(!has("order-cancel:lon"), "a cancel chip in a Movement choice")
        o.scope.cancel()
    }

    @Test
    fun retreatEntryHasNoCancelChip() = runAt {
        val o = open("f-retreat")
        tapMapNode("unit-dislodged:hol")
        click("order-type:Disband")
        tapMapNode("unit-dislodged:hol")
        assertEquals(setOf("Retreat", "Disband"), tags("order-type:"))
        assertTrue(!has("order-cancel:hol"), "a cancel chip in a Retreat choice")
        o.scope.cancel()
    }

    // Ready clears the full-limit report with the rest of the entry state (no hint survives into
    // the busy window or the next phase). F-BUILD-A: one pending build (edi), limit 1, so a tap
    // on the free lon reports the limit; Ready is complete and advances to Movement.
    @Test
    fun readyClearsTheFullLimitReport() {
        val gate = CompletableDeferred<Unit>()
        val engine = ScenarioFakeEngine(advanceGate = gate)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = GameStateHolder(GameRepository(engine), scope, settings = MemoryAppSettings(false)).apply { pickGuardMs = 0 }
        game.load(Scenarios.save("f-build-a"))
        await { game.orders.value.entry != null }
        game.select("lon")
        assertEquals("lon", game.orders.value.limitFull)
        game.requestReady()
        await { game.orders.value.busy }
        assertNull(game.orders.value.limitFull)
        gate.complete(Unit)
        await { !game.orders.value.busy }
        assertNull(game.orders.value.limitFull)
        scope.cancel()
    }

    private fun await(timeoutMs: Long = 10_000, cond: () -> Boolean) {
        val start = System.nanoTime()
        while (!cond()) {
            if ((System.nanoTime() - start) / 1_000_000 > timeoutMs) throw AssertionError("condition not met in ${timeoutMs}ms")
            Thread.sleep(10)
        }
    }
}
