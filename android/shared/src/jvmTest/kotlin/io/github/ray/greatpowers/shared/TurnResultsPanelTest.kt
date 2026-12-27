package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.data.parseSaveJson
import io.github.ray.greatpowers.shared.engine.CoreEngine
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapResultsKey
import io.github.ray.greatpowers.shared.map.MapTargetsKey
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.testing.FakeCoreEngine
import io.github.ray.greatpowers.shared.testing.FakeSaveStore
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.endTurnAnywayIfAsked
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.testing.tapMapNode
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.RESULTS_NEXT_TAG
import io.github.ray.greatpowers.shared.ui.RESULTS_PANEL_TAG
import io.github.ray.greatpowers.shared.ui.ResultsChipsFadeKey
import io.github.ray.greatpowers.shared.ui.ResultsFilter
import io.github.ray.greatpowers.shared.ui.StripChip
import io.github.ray.greatpowers.shared.ui.TutorialStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The turn results on the map (architecture §4.6, VAL-RES-001…011): the orders of the resolved
 * phase drawn over the board it started on and the strip with its phases, filters and «Дальше»,
 * on the Game screen against
 * [ScenarioFakeEngine]: the Advance outputs are the real core's for F-SUPPORT-CUT, F-MULTI,
 * F-RETREAT and F-SOLO.
 */
@OptIn(ExperimentalTestApi::class)
class TurnResultsPanelTest {
    private class Opened(val game: GameStateHolder, val engine: ScenarioFakeEngine, val scope: CoroutineScope) {
        val state: StateDto get() = (game.state.value as GameUiState.Ready).game
    }

    /** Opens [scenario]'s save; null opens a new game (F-START, whose next phase has a real order tree). */
    private fun ComposeUiTest.open(scenario: String?, animation: Boolean = false): Opened {
        val engine = ScenarioFakeEngine()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = GameStateHolder(GameRepository(engine), scope, settings = MemoryAppSettings(animation)).apply {
            pickGuardMs = 0
            if (animation) manualAnimTime = 0
        }
        if (scenario == null) game.newGame() else game.load(Scenarios.save(scenario))
        setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        waitUntil(timeoutMillis = 10_000) { game.orders.value.entry != null }
        waitForIdle()
        return Opened(game, engine, scope)
    }

    private fun ComposeUiTest.ready(o: Opened) {
        onNodeWithTag("btn:ready").performClick()
        endTurnAnywayIfAsked()
        waitUntil(timeoutMillis = 10_000) { o.engine.advanceCalls == 1 && !o.game.orders.value.busy }
        waitForIdle()
    }

    private fun ComposeUiTest.tags(prefix: String): List<String> =
        onAllNodes(SemanticsMatcher("tag starts with $prefix") { n -> n.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true }, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.TestTag] }

    /** The node's text, or its merged children's (a chip's label). */
    private fun ComposeUiTest.text(tag: String): String =
        (onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)
            ?: onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text))?.joinToString(" ").orEmpty()

    private fun ComposeUiTest.exists(tag: String) = onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    /** The orders the map draws as results: their tokens and the result shown. */
    private fun ComposeUiTest.drawn(): List<List<String>>? =
        onNodeWithTag(MAP_TAG).fetchSemanticsNode().config.getOrNull(MapResultsKey)

    private fun ComposeUiTest.click(tag: String) {
        onNodeWithTag(tag).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.selected(tag: String) =
        onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected) == true

    private fun ComposeUiTest.next() {
        onNodeWithTag(RESULTS_NEXT_TAG).performClick()
        waitForIdle()
    }

    // VAL-RES-001 (animation off) and 002: right after the Advance, the player's orders on the map
    // with their outcomes, over the board the phase started on; the strip under the map.
    @Test
    fun resultsOpenRightAfterTheAdvanceWithThePlayersOrdersOnTheMap() = runAt {
        val o = open("f-support-cut")
        ready(o)
        waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
        val report = o.game.lastAdvance!!.phases[0]
        assertTrue(selected("results-filter:all"))
        assertEquals(report.orders.map { it.order + it.result }.toSet(), drawn()!!.toSet(), "«Все» shows every order at first")
        click("results-filter:mine")
        assertTrue(selected("results-filter:mine"))
        val drawn = drawn()!!
        assertTrue(listOf("eng", "Move", "bel", "bounce") in drawn, "$drawn")
        assertTrue(listOf("nth", "Support", "eng", "bel", "supportCut") in drawn, "$drawn")
        // Every English order, and only orders of the report.
        val all = report.orders.map { it.order + it.result }
        assertTrue(report.orders.filter { it.nation == "England" }.all { it.order + it.result in drawn })
        assertTrue(drawn.all { it in all }, "$drawn")
        assertTrue(drawn.size < all.size, "«Мои» hides the other orders")
        // The map keeps the units where the phase left them: a unit that moved stands at its end.
        val moved = report.orders.first { it.order[1] == "Move" && it.result == "success" && '/' !in it.order[0] && '/' !in it.order[2] }
        assertTrue(exists("unit:${moved.order[2]}"), "the moved unit is not at its end")
        assertFalse(exists("unit:${moved.order[0]}"), "the moved unit is still at its start")
        assertTrue(text("results-shown").startsWith("Turn results. Spring 1901 Movement. "), text("results-shown"))
        assertTrue("English Channel: Move to Belgium — bounced" in text("results-shown"), text("results-shown"))
        // One phase: no phase chips.
        assertEquals(emptyList(), tags("results-part:"))
        next()
        assertNull(drawn())
        assertTrue(exists("unit:${moved.order[2]}"))
        o.scope.cancel()
    }

    // VAL-RES-001 (animation on): nothing during the animation, the results when it ends or is skipped.
    @Test
    fun resultsOpenWhenTheAnimationIsSkipped() = runAt {
        val o = open("f-support-cut", animation = true)
        onNodeWithTag("btn:ready").performClick()
        endTurnAnywayIfAsked()
        waitUntil(timeoutMillis = 10_000) { o.game.playback.value != null }
        waitForIdle()
        assertNull(o.game.results.value)
        assertFalse(exists(RESULTS_PANEL_TAG))
        assertNull(drawn())
        onNodeWithTag("btn:skip-anim").performClick()
        waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
        assertTrue(listOf("eng", "Move", "bel", "bounce") in drawn()!!)
        o.scope.cancel()
    }

    // VAL-RES-004: a Fall turn with Movement, Retreat and Adjustment: one chip per phase, each
    // drawn on its own board; the dislodged unit and the builds.
    @Test
    fun fallTurnHasAChipPerPhaseEn() = runAt {
        val o = open("f-multi")
        ready(o)
        waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
        val phases = o.game.lastAdvance!!.phases
        assertEquals(listOf("Movement", "Retreat", "Adjustment"), (0..2).map { text("results-part:$it") })
        assertTrue(selected("results-part:0"))
        click("results-filter:all")
        assertEquals(phases[0].orders.map { it.order + it.result }.toSet(), drawn()!!.toSet())
        assertEquals(setOf("den"), o.game.resultsView.value!!.dislodged)
        // The centre changes come with the Retreat phase.
        click("results-part:1")
        assertTrue("Denmark: no one → England" in text("results-shown"), text("results-shown"))
        click("results-part:2")
        assertTrue(selected("results-part:2"))
        assertTrue(listOf("ber", "Build", "Fleet", "success") in drawn()!!, "${drawn()}")
        // The filter stays when the phase changes.
        assertTrue(selected("results-filter:all"))
        // The map shows the board after each part: the army from Sweden is in Denmark from the Movement on,
        // the fleet built in Berlin appears with the Adjustment.
        assertFalse(exists("unit:swe"))
        assertTrue(exists("unit:den"))
        assertTrue(exists("unit:ber"))
        click("results-part:0")
        assertFalse(exists("unit:swe"))
        assertTrue(exists("unit:den"))
        assertFalse(exists("unit:ber"))
        o.scope.cancel()
    }

    @Test
    fun fallTurnStripRu() = runAt(locale = "ru") {
        val o = open("f-multi")
        ready(o)
        waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
        assertEquals("Дальше", onNodeWithTag(RESULTS_NEXT_TAG).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString(" ") { it.text })
        assertEquals(listOf("Ходы", "Отступления", "Строительство"), (0..2).map { text("results-part:$it") })
        assertEquals(listOf("Мои", "Все", "Спорные"), listOf("mine", "all", "contested").map { text("results-filter:$it") })
        assertTrue(text("results-shown").startsWith("Итоги хода. Осень 1901 Ходы. "), text("results-shown"))
        assertTrue("Швеция: ход → Дания — выполнен" in text("results-shown"), text("results-shown"))
        click("results-filter:all")
        click("results-part:1")
        assertTrue("Дания: ничья → Англия" in text("results-shown"), text("results-shown"))
        click("btn:results-legend")
        assertEquals("Цвет — держава. Форма — приказ. Отступление розовое.", text("results-legend-rule"))
        o.scope.cancel()
    }
    // VAL-RES-005: no order entry while the results are open; Next and Back close it and entry works.
    @Test
    fun orderEntryWaitsForNextAndBackClosesThePanel() = runAt {
        val o = open(null)
        ready(o)
        waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
        waitUntil(timeoutMillis = 5_000) { o.game.orders.value.entry != null }
        assertFalse(exists("btn:ready"))
        assertFalse(exists("orders-handle"))
        val unit = o.state.units.first { it.nation == o.state.human }.province
        runOnIdle {
            o.game.select(unit)
            o.game.selectUnit(unit)
            o.game.openSheet()
            o.game.requestReady()
        }
        waitForIdle()
        assertNull(o.game.orders.value.draft)
        assertFalse(o.game.sheetOpen.value)
        assertEquals(1, o.engine.advanceCalls)
        assertEquals(emptyList(), tags("order-type:"))
        // Back closes the results and stays in the game.
        assertTrue(runOnIdle { o.game.back() })
        waitForIdle()
        assertFalse(exists(RESULTS_PANEL_TAG))
        assertTrue(exists("btn:ready"))
        runOnIdle { o.game.selectUnit(unit) }
        waitForIdle()
        assertNotNull(o.game.orders.value.draft)
        o.scope.cancel()
    }

    // VAL-RES-006: a phase, a filter or a conflict chosen: the camera frames what is drawn;
    // «Спорные» steps through the conflicts, the player's first; Next clears it all.
    @Test
    fun contestedStepsThroughConflictsAndTheCameraFramesThem() = runAt {
        val o = open("f-multi")
        ready(o)
        waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
        assertNull(o.game.resultsFocus.value, "the camera moved before a choice")
        click("results-filter:contested")
        val v = o.game.resultsView.value!!
        assertEquals(ResultsFilter.Contested, v.filter)
        assertTrue(v.conflicts.size >= 2, "${v.conflicts.map { it.province }}")
        assertEquals(v.focus, o.game.resultsFocus.value)
        val first = text("conflict-title")
        assertTrue(first.endsWith("· 1 of ${v.conflicts.size}"), first)
        assertEquals(v.marks.map { it.order + it.result }, drawn())
        assertEquals(v.marks.map { "conflict-order:" + it.order[0] }, tags("conflict-order:"))
        click("btn:conflict-next")
        assertTrue(text("conflict-title").endsWith("· 2 of ${v.conflicts.size}"), text("conflict-title"))
        assertEquals(o.game.resultsView.value!!.focus, o.game.resultsFocus.value)
        click("btn:conflict-prev")
        click("btn:conflict-prev")
        assertTrue(text("conflict-title").endsWith("· ${v.conflicts.size} of ${v.conflicts.size}"), text("conflict-title"))
        // Nothing is selected on the map while the results show.
        assertEquals(emptySet(), onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTargetsKey])
        // The Adjustment has no conflicts.
        click("results-part:2")
        assertEquals("No contested provinces in this phase.", text("results-conflict"))
        next()
        assertNull(o.game.resultsFocus.value)
        assertNull(o.game.resultsView.value)
        assertNull(o.game.results.value)
        o.scope.cancel()
    }

    // VAL-RES-007: at 720 px and large text the strip and «Дальше» are whole on screen, 48 dp high;
    // the filters scroll to the last power.
    private fun fits(locale: String, fontScale: Float, screen: TestScreen = TestScreen.PHONE) = runAt(screen, locale, fontScale) {
        val o = open("f-multi")
        ready(o)
        waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        // Review fix: at open the current phase chip is whole, not pushed out by the chosen filter.
        wholeInRow("results-part:0", fontScale, locale)
        // Each phase chip says its phase in full.
        for (t in tags("results-part:") + listOf("results-filter:mine", "results-filter:all", "results-filter:contested")) fullLabel(t, fontScale, locale)
        fun whole(tag: String) {
            val n = onNodeWithTag(tag).fetchSemanticsNode()
            val b = n.boundsInRoot
            assertTrue(b.top >= root.top && b.bottom <= root.bottom && b.left >= root.left && b.right <= root.right, "$tag off screen: $b in $root")
            assertEquals(n.size.height.toFloat(), b.height, 0.5f, "$tag is cut: $b of ${n.size} at $fontScale $locale")
            assertEquals(n.size.width.toFloat(), b.width, 0.5f, "$tag is cut: $b of ${n.size} at $fontScale $locale")
        }
        whole(RESULTS_NEXT_TAG)
        whole(RESULTS_PANEL_TAG)
        whole("btn:results-legend")
        whole("btn:results-orders")
        val next = onNodeWithTag(RESULTS_NEXT_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue(next.height >= 48f * 2f - 0.5f, "Next under 48 dp: $next")
        val panel = onNodeWithTag(RESULTS_PANEL_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue(next.bottom <= panel.bottom + 0.5f && next.top >= panel.top, "Next outside the strip: $next $panel")
        val last = tags("results-filter:").last()
        // On wide screens only the trailing padding may be clipped, not the dot itself.
        onNodeWithTag("results-filters").performTouchInput { swipeLeft() }
        waitForIdle()
        onNodeWithTag(last).performScrollTo()
        whole(last)
        // Every filter is a whole touch target (review fix: the power dots were 32 dp wide).
        for (t in tags("results-filter:")) {
            val size = onNodeWithTag(t).fetchSemanticsNode().size
            assertTrue(size.width >= 48 * 2 && size.height >= 48 * 2, "$t is $size")
        }
        // The row's cut edges fade: the start once it is scrolled, the end while more is to come.
        val filters = onNodeWithTag("results-filters").fetchSemanticsNode()
        val range = filters.config[SemanticsProperties.HorizontalScrollAxisRange]
        assertEquals(range.maxValue() > 0f, filters.config[ResultsChipsFadeKey][0], "filter fade at the last power at $fontScale $locale")
        // Review fix: tapping the last dot on and off again leaves the row where the finger is.
        val dot = onNodeWithTag(last).fetchSemanticsNode().boundsInRoot
        click(last)
        click(last)
        assertEquals(ResultsFilter.All, o.game.resultsView.value!!.filter)
        assertEquals(dot, onNodeWithTag(last).fetchSemanticsNode().boundsInRoot, "the row moved under the dot at $fontScale $locale")
        // Review fix (emulator shots): the chosen phase chip is whole in the row, clear of the
        // fades, even when the row was scrolled away from it.
        runOnUiThread { o.game.chooseResultsPart(2) }
        waitForIdle()
        wholeInRow("results-part:2", fontScale, locale)
        // Back to the row's start.
        onNodeWithTag("results-chips").performTouchInput { swipeRight() }
        waitForIdle()
        click("results-part:0")
        wholeInRow("results-part:0", fontScale, locale)
        assertEquals(false, chipsFade()[0], "a start fade at the row's start at $fontScale $locale")
        onNodeWithTag("results-filter:contested").performScrollTo()
        click("results-filter:contested")
        whole("results-conflict")
        // The card keeps clear of the top bar (it scrolls instead).
        val top = onNodeWithTag("top-bar").fetchSemanticsNode().boundsInRoot
        val cardBox = onNodeWithTag("results-conflict").fetchSemanticsNode().boundsInRoot
        assertTrue(cardBox.top >= top.bottom, "the card $cardBox covers the top bar $top at $fontScale $locale")
        // ‹ › stay on the card when its lines scroll.
        val nextBefore = onNodeWithTag("btn:conflict-next").fetchSemanticsNode().boundsInRoot
        onNodeWithTag("conflict-order:" + o.game.resultsView.value!!.marks.last().order.first()).performScrollTo()
        waitForIdle()
        assertEquals(nextBefore, onNodeWithTag("btn:conflict-next").fetchSemanticsNode().boundsInRoot, "› moved at $fontScale $locale")
        // With the card open the chips stay whole touch targets.
        for (t in tags("results-filter:") + tags("results-part:")) {
            val size = onNodeWithTag(t).fetchSemanticsNode().size
            assertTrue(size.height >= 48 * 2, "$t is $size under «Спорные» at $fontScale $locale")
        }
        // Review fix: a phase chosen under «Спорные» stays whole too (the card resizes the chips).
        onNodeWithTag("results-part:2").performScrollTo()
        click("results-part:2")
        wholeInRow("results-part:2", fontScale, locale)
        click("results-part:0")
        onNodeWithTag("results-filter:contested").performScrollTo()
        click("results-filter:contested")
        click("btn:results-legend")
        whole("results-legend")
        val legendBox = onNodeWithTag("results-legend").fetchSemanticsNode().boundsInRoot
        assertTrue(legendBox.top >= top.bottom, "the legend $legendBox covers the top bar $top at $fontScale $locale")
        o.scope.cancel()
    }

    /**
     * The chip [tag] shows its whole label: no "…" (the owner's rule; the row scrolls instead), no
     * line past the chip, and a second line only at a space, never inside a word.
     */
    private fun ComposeUiTest.fullLabel(tag: String, fontScale: Float, locale: String) {
        val text = onAllNodes(hasAnyAncestor(hasTestTag(tag)) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes().single()
        val layouts = mutableListOf<TextLayoutResult>()
        text.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        val l = layouts.single()
        val t = l.layoutInput.text.text
        val wide = (0 until l.lineCount).maxOf { l.getLineRight(it) - l.getLineLeft(it) }
        val cut = (0 until l.lineCount).any { l.isLineEllipsized(it) } || l.didOverflowHeight || wide > l.size.width + 1f ||
            (0 until l.lineCount - 1).any { t[l.getLineEnd(it) - 1] != ' ' }
        assertFalse(cut, "$tag '$t' is cut (${l.lineCount} lines, widest $wide of ${l.size.width} px) at $fontScale $locale")
    }

    /** Whether the chip row fades at its start and at its end. */
    private fun ComposeUiTest.chipsFade(): List<Boolean> =
        onNodeWithTag("results-chips").fetchSemanticsNode().config[ResultsChipsFadeKey]

    /** [tag] lies whole in the chip row, clear of its 24 dp fades when the row has room for both. */
    private fun ComposeUiTest.wholeInRow(tag: String, fontScale: Float, locale: String) {
        val row = onNodeWithTag("results-chips").fetchSemanticsNode().boundsInRoot
        // Unclipped: boundsInRoot is cut to the row and would hide a chip wider than it.
        val n = onNodeWithTag(tag).fetchSemanticsNode()
        val b = Rect(n.positionInRoot, n.size.toSize())
        val fade = 24f * density.density
        val fades = chipsFade()
        val room = b.width + 2 * fade <= row.width
        val left = row.left + if (fades[0] && room) fade else 0f
        val right = row.right - if (fades[1] && room) fade else 0f
        assertTrue(b.left >= left - 0.5f && b.right <= right + 0.5f, "$tag not whole in the row: $b in $row (fades $fades) at $fontScale $locale")
    }

    @Test fun fitsPhoneEn10() = fits("en", 1f)
    @Test fun fitsPhoneEn13() = fits("en", 1.3f)
    @Test fun fitsPhoneEn20() = fits("en", 2f)
    @Test fun fitsPhoneRu10() = fits("ru", 1f)
    @Test fun fitsPhoneRu13() = fits("ru", 1.3f)
    @Test fun fitsPhoneRu20() = fits("ru", 2f)
    @Test fun fitsSmallEn10() = fits("en", 1f, TestScreen.SMALL)
    @Test fun fitsSmallRu20() = fits("ru", 2f, TestScreen.SMALL)
    @Test fun fitsOppoEn20() = fits("en", 2f, TestScreen.OPPO_SAFE)
    @Test fun fitsShortRu20() = fits("ru", 2f, TestScreen.SHORT)

    @Test
    fun shortScreenShowsPrimaryFiltersAndNextWithoutScrollingPastThePhases() = runAt(TestScreen.SHORT, "ru", 1.3f) {
        val o = open("f-multi")
        try {
            ready(o)
            waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
            val tags = listOf("results-filter:mine", "results-filter:all", "results-filter:contested", RESULTS_NEXT_TAG)
            fun whole() {
                for (tag in tags) {
                    val n = onNodeWithTag(tag).fetchSemanticsNode()
                    assertEquals(n.size.width.toFloat(), n.boundsInRoot.width, 0.5f, "$tag is clipped")
                    assertEquals(n.size.height.toFloat(), n.boundsInRoot.height, 0.5f, "$tag is clipped")
                }
            }
            whole()
            click("results-filter:contested")
            assertEquals(ResultsFilter.Contested, o.game.resultsView.value!!.filter)
            whole()
            click("btn:results-forward")
            assertEquals(1, o.game.resultsView.value!!.part)
            whole()
            next()
            assertFalse(exists(RESULTS_PANEL_TAG))
        } finally {
            o.scope.cancel()
        }
    }

    private fun ComposeUiTest.cardScroll(card: String) = onNode(
        hasAnyAncestor(hasTestTag(card)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
        useUnmergedTree = true,
    ).fetchSemanticsNode().config

    private fun ComposeUiTest.scrollCard(card: String) {
        val action = cardScroll(card)[SemanticsActions.ScrollBy].action!!
        runOnIdle { action(0f, 120f) }
        waitForIdle()
        assertTrue(cardScroll(card)[SemanticsProperties.VerticalScrollAxisRange].value() > 0f, "$card did not scroll")
    }

    @Test
    fun nextOrderStartsAtTheTitleOnAShortScreen() = runAt(TestScreen.SHORT, "ru", 2f) {
        val o = open("f-multi")
        try {
            ready(o)
            waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
            click("results-filter:all")
            click("btn:order-next")
            assertTrue(o.game.resultsView.value!!.marks.size > 1)
            scrollCard("results-order")
            click("btn:order-next")
            assertEquals(1, o.game.resultsView.value!!.selected)
            assertEquals(0f, cardScroll("results-order")[SemanticsProperties.VerticalScrollAxisRange].value())
        } finally {
            o.scope.cancel()
        }
    }

    @Test
    fun nextConflictStartsAtTheFirstOrderOnAShortScreen() = runAt(TestScreen.SHORT, "ru", 2f) {
        val o = open("f-multi")
        try {
            ready(o)
            waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
            click("results-filter:contested")
            assertTrue(o.game.resultsView.value!!.conflicts.size > 1)
            scrollCard("results-conflict")
            click("btn:conflict-next")
            assertEquals(1, o.game.resultsView.value!!.conflict)
            assertEquals(0f, cardScroll("results-conflict")[SemanticsProperties.VerticalScrollAxisRange].value())
        } finally {
            o.scope.cancel()
        }
    }

    @Test fun fitsEmulatorRu13() = fits("ru", 1.3f, TestScreen.EMULATOR)
    @Test fun fitsEmulatorRu20() = fits("ru", 2f, TestScreen.EMULATOR)
    @Test fun fitsEmulatorEn20() = fits("en", 2f, TestScreen.EMULATOR)
    // Review fix: a label wider than the row (an Advance across a year: "Весна 1901 Строительство"
    // at 2.0 on a narrow phone) gets smaller letters and stays whole; a short one keeps its size.
    @Test fun longChipLabelShrinksWholeRu() = chipLabel("ru", "Весна 1901 Строительство")
    @Test fun longChipLabelShrinksWholeEn() = chipLabel("en", "Spring 1901 Adjustment")
    // Review fix: at a fractional density (the emulator's 2.75) the label is measured at the width
    // the chip really draws it at, so no row width loses a letter to a hidden third line.
    @Test
    fun longChipLabelWholeAtEveryWidth() = runAt(TestScreen.EMULATOR, "ru", 2f) {
        var fit by mutableStateOf(100.dp)
        setContent { Row { StripChip("Весна 1901 Строительство", on = true, tag = "chip:long", fit = fit) {} } }
        var w = 100f
        while (w <= 250f) {
            fit = w.dp
            waitForIdle()
            fullLabel("chip:long", 2f, "ru at fit $w dp")
            w += 0.37f
        }
    }

    private fun chipLabel(locale: String, long: String) = runAt(TestScreen.SMALL, locale, 2f) {
        setContent {
            Row {
                StripChip(long, on = true, tag = "chip:long", fit = 150.dp) {}
                StripChip("Ходы", on = false, tag = "chip:short", fit = 150.dp) {}
            }
        }
        fullLabel("chip:long", 2f, locale)
        fullLabel("chip:short", 2f, locale)
        assertTrue(chipFont("chip:long") < 15.sp.value, "the long label kept its size")
        // Whole in the row means no wider than the row's room.
        val chip = onNodeWithTag("chip:long").fetchSemanticsNode().size.width
        assertTrue(chip <= 150 * TestScreen.SMALL.density.density + 1f, "chip:long is $chip px, wider than 150dp")
        assertEquals(15.sp.value, chipFont("chip:short"), "a label that fits got smaller letters")
    }

    private fun ComposeUiTest.chipFont(tag: String): Float {
        val node = onAllNodes(hasAnyAncestor(hasTestTag(tag)) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes().single()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        return layouts.single().layoutInput.style.fontSize.value
    }

    // VAL-RES-008: a heading that reads the drawn orders, labelled filters with their state, Next a button.
    @Test
    fun talkBackSeesHeadingFiltersAndButton() = runAt {
        val o = open("f-support-cut")
        ready(o)
        waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
        val shown = onNodeWithTag("results-shown", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(SemanticsProperties.Heading in shown.config)
        assertTrue("English Channel: Move to Belgium — bounced" in text("results-shown"))
        for (f in listOf("mine", "all", "contested")) {
            assertEquals(Role.Button, onNodeWithTag("results-filter:$f").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
        }
        val france = onNodeWithTag("results-filter:France").fetchSemanticsNode()
        assertEquals(listOf("France"), france.config[SemanticsProperties.ContentDescription])
        assertEquals("Legend", onNodeWithTag("btn:results-legend").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single())
        click("btn:results-legend")
        assertEquals("Colour shows the power. Shape shows the order. Retreats are pink.", text("results-legend-rule"))
        onNodeWithText("A failed move has an open arrowhead.", substring = true).assertExists()
        val next = onNodeWithTag(RESULTS_NEXT_TAG).fetchSemanticsNode()
        assertEquals(Role.Button, next.config.getOrNull(SemanticsProperties.Role))
        assertEquals("Next", next.config[SemanticsProperties.Text].joinToString(" ") { it.text })
        o.scope.cancel()
    }
    // VAL-RES-009: the game ends: the panel first, the game-over card after Next.
    @Test
    fun gameEndShowsThePanelBeforeTheBanner() = runAt {
        val o = open("f-solo")
        tapMapNode("unit:ukr")
        onNodeWithTag("order-type:Move").performClick()
        waitForIdle()
        onNodeWithTag("target:rum").performClick()
        waitForIdle()
        ready(o)
        waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
        assertTrue(o.state.finished)
        assertFalse(exists("game-over"))
        next()
        waitUntilAtLeastOneExists(hasTestTag("game-over"), 5_000)
        o.scope.cancel()
    }

    // VAL-RES-009: the tutorial never opens the panel.
    @Test
    fun tutorialHasNoResultsPanel() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val tutorial = TutorialStateHolder(GameRepository(ScenarioFakeEngine()), scope)
        assertFalse(tutorial.game.turnResults)
        scope.cancel()
    }

    // VAL-RES-011: the player's retreat: its Ready shows the Retreat results, the retreat drawn
    // from the dislodged unit's province; the unit stands in Belgium on the board it leaves.
    @Test
    fun retreatReadyShowsTheRetreatResults() = runAt {
        val o = open("f-retreat")
        tapMapNode("unit-dislodged:hol")
        onNodeWithTag("order-type:Retreat").performClick()
        waitForIdle()
        onNodeWithTag("target:bel").performClick()
        waitForIdle()
        ready(o)
        waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
        assertTrue(listOf("hol", "Move", "bel", "success") in drawn()!!, "${drawn()}")
        assertFalse(exists("unit-dislodged:hol"), "the retreated unit still waits beside Holland")
        assertTrue(exists("unit:bel"), "the retreated unit is not in Belgium")
        assertEquals(emptyList(), o.game.resultsView.value!!.retreating)
        assertEquals(setOf("hol"), o.game.resultsView.value!!.retreatStarts)
        assertTrue("Holland: Retreat to Belgium — succeeded" in text("results-shown"), text("results-shown"))
        assertTrue("Belgium: no one → England" in text("results-shown"), text("results-shown"))
        next()
        assertFalse(exists("unit-dislodged:hol"))
        o.scope.cancel()
    }

    // VAL-RES-011: the Movement dislodges the player's own unit: its Hold drawn as dislodged with
    // the red ring; after «Дальше» the player orders the retreat; its Ready shows the Retreat results.
    @Test
    fun ownDislodgementThenRetreatShowsBothResults() = runAt {
        val o = open("f-own-dislodge")
        ready(o)
        waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
        val movement = o.game.lastAdvance!!.phases.single()
        assertTrue(listOf("hol", "Hold", "dislodged") in drawn()!!, "${drawn()}")
        assertEquals(setOf("hol"), o.game.resultsView.value!!.dislodged)
        assertTrue(movement.orders.filter { it.nation == "England" }.all { it.order + it.result in drawn()!! })
        assertTrue("Holland: Hold — dislodged" in text("results-shown"), text("results-shown"))
        next()
        assertFalse(exists(RESULTS_PANEL_TAG))
        assertEquals("Fall 1901 Retreat", o.state.phase.let { "${it.season} ${it.year} ${it.type}" })
        assertEquals(listOf("hol"), o.state.dislodged.filter { it.nation == "England" }.map { it.province })
        tapMapNode("unit-dislodged:hol")
        onNodeWithTag("order-type:Retreat").performClick()
        waitForIdle()
        onNodeWithTag("target:bel").performClick()
        waitForIdle()
        onNodeWithTag("btn:ready").performClick()
        endTurnAnywayIfAsked()
        waitUntil(timeoutMillis = 10_000) { o.engine.advanceCalls == 2 && !o.game.orders.value.busy }
        waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
        val retreat = o.game.lastAdvance!!.phases
        assertEquals(listOf("Retreat"), retreat.map { it.phase.type })
        assertTrue(listOf("hol", "Move", "bel", "success") in drawn()!!, "${drawn()}")
        assertEquals(retreat[0].scChanges, o.game.resultsView.value!!.centreChanges, "«Все» draws every centre change")
        click("results-filter:mine")
        assertEquals(retreat[0].scChanges.filter { it.from == "England" || it.to == "England" }, o.game.resultsView.value!!.centreChanges)
        assertTrue("Belgium: no one → England" in text("results-shown"), text("results-shown"))
        assertEquals("Fall 1901 Adjustment", o.state.phase.let { "${it.season} ${it.year} ${it.type}" })
        o.scope.cancel()
    }

    // The same results in Russian use the classical province names of the map and the orders sheet.
    @Test
    fun ownDislodgementResultsUseRussianProvinceNames() = runAt(locale = "ru") {
        val o = open("f-own-dislodge")
        ready(o)
        waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
        assertTrue("Голландия: стоять — выбит" in text("results-shown"), text("results-shown"))
        next()
        tapMapNode("unit-dislodged:hol")
        onNodeWithTag("order-type:Retreat").performClick()
        waitForIdle()
        onNodeWithTag("target:bel").performClick()
        waitForIdle()
        onNodeWithTag("btn:ready").performClick()
        endTurnAnywayIfAsked()
        waitUntil(timeoutMillis = 10_000) { o.engine.advanceCalls == 2 && !o.game.orders.value.busy }
        waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
        assertTrue("Голландия: отступить → Бельгия — выполнен" in text("results-shown"), text("results-shown"))
        assertTrue("Бельгия: ничья → Англия" in text("results-shown"), text("results-shown"))
        o.scope.cancel()
    }
    // VAL-RES-010: the resolved state is on disk before the panel opens; a game reopened at
    // another phase than the one its results were open at has no panel (HistoryTest: same phase).
    @Test
    fun savedBeforeThePanelAndNotRestoredAfterAReload() {
        val engine = FakeCoreEngine()
        val clean = object : CoreEngine by engine {
            override suspend fun submit(gameId: String, nation: String, orders: String): String {
                engine.submit(gameId, nation, orders)
                val n = Json.parseToJsonElement(orders).jsonObject.getValue("orders").jsonArray.size
                return """{"accepted":$n,"results":[${(0 until n).joinToString(",") { """{"order":["x"],"ok":true}""" }}]}"""
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        lateinit var h: GameStateHolder
        val panelAtWrite = mutableListOf<Boolean>()
        val files = FakeSaveStore()
        val recording = object : io.github.ray.greatpowers.shared.data.SaveStore by files {
            override suspend fun write(saveId: String, saveJson: String) {
                panelAtWrite += h.results.value != null
                files.write(saveId, saveJson)
            }
        }
        h = GameStateHolder(GameRepository(clean), scope, settings = MemoryAppSettings(false), store = recording)
        h.newGame()
        await { (h.state.value as? GameUiState.Ready) != null }
        // The fake engine replays its scripted turn for this order.
        h.select("lon")
        h.chooseType("Move")
        h.pick("nth")
        h.ready()
        await { h.results.value != null && !h.orders.value.busy }
        assertEquals(listOf(false, false, false), panelAtWrite, "open, submit, advance saves")
        assertEquals("Fall", parseSaveJson(files.files.getValue("s1"))!!.phase.season)
        // A restarted app reopens its save at another phase: no panel. (The fake engine loads only its F1901 Adjustment save.)
        files.files["s1"] = io.github.ray.greatpowers.shared.testing.Fixtures.read("save_classical_england_f1901a.json")
        val again = GameStateHolder(GameRepository(clean), scope, settings = MemoryAppSettings(false), store = files)
        again.loadFromStore("s1")
        await { (again.state.value as? GameUiState.Ready) != null }
        assertNull(again.results.value)
        scope.cancel()
    }

    // Review fix: a phase where only others acted is not "Nothing changed" under «Мои».
    @Test
    fun aFilterThatHidesEverythingSaysSo() = runAt {
        val o = open("f-multi")
        ready(o)
        waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
        click("results-filter:mine")
        click("results-part:2")
        assertTrue(o.game.lastAdvance!!.phases[2].orders.isNotEmpty())
        assertEquals(emptyList(), drawn())
        assertFalse(exists("results-nothing"))
        assertEquals("Nothing of yours to show in this phase.", text("results-filtered"))
        o.scope.cancel()
    }

    // The conflict card with the core's numbers: the score in the title, "attack (prevent)" when
    // they differ, a hold, a support's failed cut; in Russian too.
    @Test
    fun conflictCardShowsTheNumbers() = runAt {
        val o = open("f-multi")
        ready(o)
        waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
        click("results-filter:contested")
        val v = o.game.resultsView.value!!
        while (o.game.resultsView.value!!.shownConflict!!.province != "bre") click("btn:conflict-next")
        assertTrue(text("conflict-title").startsWith("Brest 0 (1) : 1 · "), text("conflict-title"))
        assertEquals("Paris: Move to Brest — bounced · strength 0 (1)", text("conflict-order:par"))
        assertEquals("Brest: Support Paris to Picardy — no effect · hold 1 · the supported unit did something else · not cut by Paris (same power)", text("conflict-order:bre"))
        while (o.game.resultsView.value!!.shownConflict!!.province != "den") click("btn:conflict-next")
        assertTrue(text("conflict-title").startsWith("Denmark 2 : 1 · "), text("conflict-title"))
        assertEquals("Sweden: Move to Denmark — succeeded · strength 2", text("conflict-order:swe"))
        assertEquals("Denmark: Hold — dislodged · hold 1", text("conflict-order:den"))
        assertTrue(v.conflicts.size >= 2)
        o.scope.cancel()
    }

    @Test
    fun conflictCardShowsTheNumbersRu() = runAt(locale = "ru") {
        val o = open("f-multi")
        ready(o)
        waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
        onNodeWithTag("results-filter:contested").performScrollTo()
        click("results-filter:contested")
        while (o.game.resultsView.value!!.shownConflict!!.province != "bre") click("btn:conflict-next")
        assertTrue(text("conflict-title").startsWith("Брест 0 (1) : 1 · "), text("conflict-title"))
        assertEquals("Париж: ход → Брест — отскок · сила 0 (1)", text("conflict-order:par"))
        o.scope.cancel()
    }

    // A power's dot shows only its orders; a second tap goes back to «Все».
    @Test
    fun aPowerDotShowsOnlyItsOrders() = runAt {
        val o = open("f-multi")
        ready(o)
        waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
        val report = o.game.lastAdvance!!.phases[0]
        onNodeWithTag("results-filter:France").performScrollTo()
        click("results-filter:France")
        assertTrue(selected("results-filter:France"))
        assertFalse(selected("results-filter:mine"))
        assertEquals(report.orders.filter { it.nation == "France" }.map { it.order + it.result }, drawn())
        onNodeWithTag("results-filter:France").performScrollTo()
        click("results-filter:France")
        assertTrue(selected("results-filter:all"))
        assertEquals(report.orders.size, drawn()!!.size)
        o.scope.cancel()
    }
    // Review fix: the second tap of a double tap on «Дальше» does not reach the map under it; Back sets no guard.
    @Test
    fun aDoubleTapOnNextDoesNotSelectOnTheMap() = runAt {
        val o = open(null)
        ready(o)
        waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
        waitUntil(timeoutMillis = 5_000) { o.game.orders.value.entry != null }
        val unit = o.state.units.first { it.nation == o.state.human }.province
        o.game.pickGuardMs = 60_000
        next()
        runOnIdle { o.game.select(unit) }
        waitForIdle()
        assertNull(o.game.orders.value.selected, "the map tap right after Next went through")
        o.game.pickGuardMs = 0
        runOnIdle { o.game.select(unit) }
        waitForIdle()
        assertEquals(unit, o.game.orders.value.selected)
        o.scope.cancel()
    }

    // Review fix: with the animation off the panel opens together with the new phase, not over the old board.
    @Test
    fun theStateIsNewWhenThePanelOpensWithoutAnimation() {
        val fake = ScenarioFakeEngine()
        lateinit var h: GameStateHolder
        val panelDuringLegal = mutableListOf<Boolean>()
        val engine = object : CoreEngine by fake {
            override suspend fun legalOrders(gameId: String, nation: String): String {
                panelDuringLegal += h.results.value != null
                return fake.legalOrders(gameId, nation)
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        h = GameStateHolder(GameRepository(engine), scope, settings = MemoryAppSettings(false)).apply { pickGuardMs = 0 }
        h.load(Scenarios.save("f-support-cut"))
        await { h.orders.value.entry != null }
        val before = (h.state.value as GameUiState.Ready).game.phase
        h.ready()
        await { h.results.value != null && !h.orders.value.busy }
        assertEquals(listOf(false, false), panelDuringLegal, "the panel was open during a LegalOrders call")
        assertTrue((h.state.value as GameUiState.Ready).game.phase != before)
        scope.cancel()
    }
    private fun await(timeoutMs: Long = 5_000, cond: () -> Boolean) {
        val start = System.nanoTime()
        while (!cond()) {
            if ((System.nanoTime() - start) / 1_000_000 > timeoutMs) throw AssertionError("condition not met in ${timeoutMs}ms")
            Thread.sleep(10)
        }
    }
}
