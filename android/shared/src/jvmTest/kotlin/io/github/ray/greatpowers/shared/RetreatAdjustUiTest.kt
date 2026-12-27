package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapOrdersKey
import io.github.ray.greatpowers.shared.map.MapTargetsKey
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.OrderTreeDto
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.testing.FakeCoreEngine
import io.github.ray.greatpowers.shared.testing.Fixtures
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.testing.fitWholeMap
import io.github.ray.greatpowers.shared.testing.isMapNodeTag
import io.github.ray.greatpowers.shared.testing.tapMapNode
import io.github.ray.greatpowers.shared.testing.endTurnAnywayIfAsked
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.GameResultKey
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GreatPowersApp
import io.github.ray.greatpowers.shared.ui.HomeStateHolder
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.NewGameStep
import io.github.ray.greatpowers.shared.ui.Overlay
import io.github.ray.greatpowers.shared.ui.RemoteTurn
import io.github.ray.greatpowers.shared.ui.RESULTS_NEXT_TAG
import io.github.ray.greatpowers.shared.ui.RESULTS_PANEL_TAG
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Retreat and Adjustment order entry and the game-over banner on the Game screen (validation
 * contract VAL-ORD-010…018, 034), driven like a player against [ScenarioFakeEngine]: the trees
 * and the Ready results are the real core's answers for F-RETREAT, F-BUILD, F-DISBAND, F-SOLO,
 * F-CAP and F-ELIM (exported by the Go test TestScenarioFixtures, checked by TestScenarioAdvances).
 */
@OptIn(ExperimentalTestApi::class)
class RetreatAdjustUiTest {
    private class Opened(val game: GameStateHolder, val engine: ScenarioFakeEngine, val scope: CoroutineScope) {
        val state: StateDto get() = (game.state.value as GameUiState.Ready).game
    }

    private fun ComposeUiTest.open(scenario: String, onNewGame: () -> Unit = {}): Opened {
        val engine = ScenarioFakeEngine()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = GameStateHolder(GameRepository(engine), scope).apply { pickGuardMs = 0 }
        game.load(Scenarios.save(scenario))
        setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}, onNewGame = onNewGame) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        fitWholeMap()
        waitUntil(timeoutMillis = 10_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null }
        waitForIdle()
        return Opened(game, engine, scope)
    }

    /** A real touch on the centre of a node (map nodes, panel items). */
    private fun ComposeUiTest.tap(tag: String) {
        if (isMapNodeTag(tag)) return tapMapNode(tag)
        onNodeWithTag(tag).performTouchInput { click() }
        waitForIdle()
    }

    private fun ComposeUiTest.click(tag: String) {
        val node = onNodeWithTag(tag)
        runCatching { node.performScrollTo() }
        node.performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.tags(prefix: String): Set<String> =
        onAllNodes(SemanticsMatcher("tag starts with $prefix") { n -> n.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true }, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.TestTag].removePrefix(prefix) }
            .toSet()

    private fun ComposeUiTest.text(tag: String): String =
        onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString(" ").orEmpty()

    private fun ComposeUiTest.openSheet() {
        if (onAllNodes(hasTestTag("sheet:orders")).fetchSemanticsNodes().isEmpty()) click("orders-handle")
    }

    /** The text of [tag] in the orders sheet (the phase prompt and rule, the rows). */
    private fun ComposeUiTest.sheetText(tag: String): String {
        openSheet()
        return text(tag)
    }

    private fun ComposeUiTest.rows(): Set<String> {
        openSheet()
        return tags("order-row:")
    }

    /** The order text of a row (its first text; the delete control follows). */
    private fun ComposeUiTest.rowText(src: String): String {
        openSheet()
        return onNodeWithTag("order-row:$src").fetchSemanticsNode().config[SemanticsProperties.Text].first().text
    }

    private fun ComposeUiTest.mapConfig() = onNodeWithTag(MAP_TAG).fetchSemanticsNode().config

    private fun ComposeUiTest.readyAndWait(o: Opened) {
        click("btn:ready")
        endTurnAnywayIfAsked()
        waitUntil(timeoutMillis = 10_000) { !o.game.orders.value.busy && o.engine.advanceCalls == 1 }
        waitForIdle()
    }

    private fun StateDto.unitsOf(nation: String): List<String> = units.filter { it.nation == nation }.map { it.type.take(1) + " " + it.province }.sorted()

    // VAL-ORD-010: in a Retreat phase only the dislodged unit is ordered, as Retreat or Disband.
    @Test
    fun retreatPhaseOrdersOnlyTheDislodgedUnit() = runAt {
        val o = open("f-retreat")
        assertEquals("Fall 1901 Retreat", text("phase-label"))
        assertEquals("Tap a dislodged unit (on a pink disc) on the map.", sheetText("order-prompt"))
        assertEquals("A dislodged unit without an order is disbanded.", sheetText("phase-hint"))
        assertEquals("No orders yet.", sheetText("orders-empty"))
        // The English army and the German army that took its place both have their own node.
        assertEquals(setOf("hol"), tags("unit-dislodged:"))
        assertTrue("hol" in tags("unit:"))
        val dislodged = onNodeWithTag("unit-dislodged:hol", useUnmergedTree = true).fetchSemanticsNode()
        val attacker = onNodeWithTag("unit:hol", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(dislodged.boundsInRoot.center != attacker.boundsInRoot.center, "dislodged token drawn on top of the attacker")
        assertTrue(dislodged.config[SemanticsProperties.ContentDescription].joinToString().contains("dislodged"))
        for (unit in listOf("nth", "lon")) {
            tap("unit:$unit")
            assertEquals(emptySet(), tags("order-type:"), unit)
            assertTrue(o.game.orders.value.orders.isEmpty())
        }
        // The German attacker in hol (a touch on its token, or the province node) is not the
        // unit to order: only selects the province and points at the dislodged unit.
        tap("unit:hol")
        assertEquals(emptySet(), tags("order-type:"))
        assertEquals("Holland: tap the dislodged unit on the pink disc to order it.", sheetText("order-prompt"))
        tap("province:hol")
        assertEquals(emptySet(), tags("order-type:"))
        assertTrue(o.game.orders.value.orders.isEmpty())
        tap("unit-dislodged:hol")
        val tree = Scenarios.tree("f-retreat").tree
        assertEquals(setOf("Move", "Disband"), tree["hol"]!!.children.keys)
        assertEquals(setOf("Retreat", "Disband"), tags("order-type:"))
        // During the target pick a touch on the attacker keeps the pick; the dislodged unit's
        // own action (TalkBack) goes back to its order types. (A touch on its token picks the
        // province under the finger: RetreatAdjustSizesTest.touchThroughTheDislodgedBox*.)
        click("order-type:Retreat")
        tap("unit:hol")
        assertEquals(setOf("bel", "kie"), tags("target:"))
        onNodeWithTag("unit-dislodged:hol").performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        assertEquals(emptySet(), tags("target:"))
        assertEquals(setOf("Retreat", "Disband"), tags("order-type:"))
        o.scope.cancel()
    }

    // VAL-ORD-011: the retreat targets are the tree keys; the row names the retreat; Ready moves the army to bel.
    @Test
    fun retreatTargetsAreTheTreeKeysAndReadyRetreats() = runAt {
        val o = open("f-retreat")
        tap("unit-dislodged:hol")
        click("order-type:Retreat")
        val want = Scenarios.tree("f-retreat").tree["hol"]!!["Move"]!!.children.keys
        assertEquals(setOf("bel", "kie"), want)
        assertEquals(want, tags("target:"))
        assertEquals("Choose where to retreat.", text("order-prompt"))
        assertEquals(want, mapConfig()[MapTargetsKey])
        assertFalse("ruh" in tags("target:") || "hel" in tags("target:"))
        // The via-convoy switch belongs to a Movement phase's Move pick: none in a Retreat pick.
        assertEquals(emptySet(), tags("toggle:"))
        // The attacker's origin and the German fleet's sea add nothing.
        tap("province:ruh")
        tap("province:hel")
        assertTrue(o.game.orders.value.orders.isEmpty())
        click("target:bel")
        assertEquals("Holland: Retreat to Belgium", rowText("hol"))
        assertEquals(listOf(listOf("hol", "Move", "bel")), mapConfig()[MapOrdersKey])
        readyAndWait(o)
        assertEquals(listOf(listOf(listOf("hol", "Move", "bel"))), o.engine.submitted)
        assertTrue("A bel" in o.state.unitsOf("England"), o.state.unitsOf("England").toString())
        assertTrue(o.state.dislodged.isEmpty())
        // The turn results show the board the Retreat left: the unit already stands in Belgium,
        // no dislodged token waits in Holland; «Дальше» keeps that board.
        assertEquals(emptySet(), tags("unit-dislodged:"))
        assertTrue("bel" in tags("unit:"), tags("unit:").toString())
        click(RESULTS_NEXT_TAG)
        assertEquals(emptySet(), tags("unit-dislodged:"))
        assertTrue("bel" in tags("unit:"), tags("unit:").toString())
        o.scope.cancel()
    }

    // VAL-ORD-012: Disband in the Retreat phase.
    @Test
    fun retreatPhaseDisband() = runAt {
        val o = open("f-retreat")
        tap("unit-dislodged:hol")
        click("order-type:Disband")
        assertEquals("Holland: Disband", rowText("hol"))
        readyAndWait(o)
        assertEquals(listOf(listOf(listOf("hol", "Disband"))), o.engine.submitted)
        val english = o.state.units.filter { it.nation == "England" }.map { it.province.substringBefore('/') }
        assertTrue(english.none { it in setOf("hol", "bel", "kie") }, english.toString())
        assertTrue(o.state.dislodged.isEmpty())
        o.scope.cancel()
    }

    // VAL-ORD-013: an army build on an inland home SC offers no Fleet.
    @Test
    fun buildArmyOnInlandHomeCentre() = runAt {
        val o = open("f-build")
        assertEquals("Winter 1901 Adjustment", text("phase-label"))
        assertEquals("Builds: 0 of 2. Unused builds are waived.", sheetText("phase-hint"))
        for (inland in listOf("war", "mos")) {
            tap("province:$inland")
            assertEquals(setOf("Build"), tags("order-type:"))
            click("order-type:Build")
            assertEquals(setOf("Army"), tags("choice:"), inland)
            assertEquals(emptySet(), tags("target:"))
            if (inland == "war") click("btn:cancel-order")
        }
        click("choice:Army")
        assertEquals("Moscow: Build Army", rowText("mos"))
        assertEquals(listOf(listOf("mos", "Build", "Army")), mapConfig()[MapOrdersKey])
        assertEquals("Builds: 1 of 2. Unused builds are waived.", sheetText("phase-hint"))
        o.scope.cancel()
    }

    // VAL-ORD-014: a fleet at stp asks for the coast; the row names the south coast; Ready builds F stp/sc.
    @Test
    fun buildFleetWithACoastChoiceAtStPetersburg() = runAt {
        val o = open("f-build")
        tap("province:stp")
        click("order-type:Build")
        assertEquals(setOf("Army", "Fleet"), tags("choice:"))
        click("choice:Fleet")
        val tree = Scenarios.tree("f-build").tree
        val coasts = tree.children.keys.filter { it.startsWith("stp/") && "Fleet" in tree[it]!!["Build"]!!.children }.toSet()
        assertEquals(setOf("stp/nc", "stp/sc"), coasts)
        // The coasts are chips of the arc at stp, not targets on the map.
        assertEquals(coasts, tags("choice:"))
        assertEquals(emptySet(), tags("target:"))
        assertEquals("Fleet: choose the coast.", text("order-prompt"))
        click("choice:stp/sc")
        assertEquals("St. Petersburg (south coast): Build Fleet", rowText("stp"))
        readyAndWait(o)
        assertEquals(listOf(listOf(listOf("stp/sc", "Build", "Fleet"))), o.engine.submitted)
        assertTrue("F stp/sc" in o.state.unitsOf("Russia"), o.state.unitsOf("Russia").toString())
        o.scope.cancel()
    }

    // VAL-ORD-015: builds stop at maxOrders; deleting one makes Build available again.
    @Test
    fun buildsStopAtMaxOrders() = runAt {
        val o = open("f-build")
        assertEquals(2, Scenarios.tree("f-build").maxOrders)
        tap("province:mos"); click("order-type:Build"); click("choice:Army")
        tap("province:sev"); click("order-type:Build"); click("choice:Fleet")
        assertEquals(setOf("mos", "sev"), rows())
        assertEquals("Builds: 2 of 2. Unused builds are waived.", sheetText("phase-hint"))
        for (p in listOf("war", "stp")) {
            tap("province:$p")
            assertEquals(emptySet(), tags("order-type:"), p)
            // The first tap on a free root at the limit reports the full limit (VAL-BUILD-005);
            // the next tap clears the hint, and no order appears either way.
            assertTrue(sheetText("order-prompt").contains("All builds used"), text("order-prompt"))
            tap("province:$p")
            assertFalse(onAllNodes(hasTestTag("order-prompt")).fetchSemanticsNodes().isNotEmpty(), "the limit hint stayed after the next tap")
            assertEquals(setOf("mos", "sev"), rows())
        }
        openSheet()
        click("order-delete:mos")
        tap("province:war")
        assertEquals(setOf("Build"), tags("order-type:"))
        o.scope.cancel()
    }

    // VAL-ORD-016: one build and Ready; the other build is waived. Also no build at all.
    @Test
    fun remainingBuildsCanBeWaived() = runAt {
        val o = open("f-build")
        tap("province:mos"); click("order-type:Build"); click("choice:Army")
        readyAndWait(o)
        assertEquals(listOf(listOf(listOf("mos", "Build", "Army"))), o.engine.submitted)
        val russia = o.state.unitsOf("Russia")
        assertEquals(5, russia.size, russia.toString())
        assertTrue("A mos" in russia)
        assertTrue(russia.none { it.substringAfter(' ').substringBefore('/') in setOf("stp", "war", "sev") }, russia.toString())
        click(RESULTS_NEXT_TAG)
        assertEquals("Spring 1902", text("phase-label"))
        o.scope.cancel()
    }

    @Test
    fun noBuildsAtAllKeepsFourUnits() = runAt {
        val o = open("f-build")
        readyAndWait(o)
        assertEquals(listOf(emptyList<List<String>>()), o.engine.submitted)
        assertEquals(4, o.state.unitsOf("Russia").size)
        click(RESULTS_NEXT_TAG)
        assertEquals("Spring 1902", text("phase-label"))
        o.scope.cancel()
    }

    // VAL-ORD-017: disbands stop at mustDisband; Ready leaves vie and bud.
    @Test
    fun disbandsAreCappedAtMustDisband() = runAt {
        val o = open("f-disband")
        assertEquals("Winter 1901 Adjustment", text("phase-label"))
        assertEquals(2, Scenarios.tree("f-disband").mustDisband)
        assertEquals("Disbands: 0 of 2. Missing disbands are chosen by the rules.", sheetText("phase-hint"))
        tap("unit:gal"); click("order-type:Disband")
        tap("unit:alb"); click("order-type:Disband")
        assertEquals(setOf("gal", "alb"), rows())
        assertEquals("Galicia: Disband", rowText("gal"))
        tap("unit:vie")
        assertEquals(emptySet(), tags("order-type:"))
        assertEquals(setOf("gal", "alb"), rows())
        readyAndWait(o)
        assertEquals(listOf(listOf(listOf("gal", "Disband"), listOf("alb", "Disband"))), o.engine.submitted)
        assertEquals(listOf("A bud", "A vie"), o.state.unitsOf("Austria"))
        o.scope.cancel()
    }

    // VAL-ORD-018: no disband entered; the core disbands by its rules, no error is shown.
    @Test
    fun tooFewDisbandsAreCompletedByTheCore() = runAt {
        val o = open("f-disband")
        readyAndWait(o)
        assertEquals(listOf(emptyList<List<String>>()), o.engine.submitted)
        assertEquals(emptySet(), tags("order-panel-error"))
        assertEquals(2, o.state.unitsOf("Austria").size)
        assertEquals(2, o.state.scCounts["Austria"])
        o.scope.cancel()
    }

    // VAL-ORD-034: each game-over save, Ready once → banner with the result, no Ready, New game opens the New game screen.
    private fun gameOver(scenario: String, result: String, text: String, enter: ComposeUiTest.() -> Unit = {}) = runAt {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = ScenarioFakeEngine()
        val repo = GameRepository(engine)
        val game = GameStateHolder(repo, scope).apply { pickGuardMs = 0 }
        val navigator = AppNavigator(AppMode.Game)
        game.load(Scenarios.save(scenario))
        setContent { GreatPowersApp(HomeStateHolder(repo, scope), navigator, game = game) }
        waitUntil(timeoutMillis = 10_000) { game.orders.value.entry != null }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        waitForIdle()
        assertEquals(emptySet(), tags("game-over"))
        enter()
        click("btn:ready")
        endTurnAnywayIfAsked()
        // The turn results panel comes first (VAL-RES-009); the banner after «Дальше».
        waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 10_000)
        assertEquals(emptySet(), tags("game-over"))
        click(RESULTS_NEXT_TAG)
        waitUntilAtLeastOneExists(hasTestTag("game-over"), 10_000)
        val banner = onNodeWithTag("game-over").fetchSemanticsNode()
        assertEquals(result, banner.config[GameResultKey])
        val shown = banner.config[SemanticsProperties.Text].joinToString(" ")
        assertTrue(shown.contains("Game over") && shown.contains(text), shown)
        assertEquals(emptySet(), tags("btn:ready"))
        assertEquals(emptySet(), tags("order-type:"))
        // The top bar does not name the phase after the end (never played).
        assertEquals("Game over", text("phase-label"))
        // Every power with supply centres is in the bar's legend, with its count.
        val withCentres = game.state.value.let { it as GameUiState.Ready }.game.scCounts.filterValues { it > 0 }
        assertEquals(withCentres.keys, tags("game-over-sc:"))
        withCentres.forEach { (nation, n) -> assertTrue(text("game-over-sc:$nation").endsWith(": $n"), nation) }
        onNodeWithTag("btn:home").assertExists()
        click("btn:new-game")
        assertEquals(Overlay.NewGame, navigator.shown)
        assertEquals(NewGameStep.Map, navigator.newGame.value.step)
        // The New game sheet opens over the finished game.
        waitUntilAtLeastOneExists(hasTestTag("sheet:newgame"), 5_000)
        waitUntilAtLeastOneExists(hasTestTag("variant:classical"), 5_000)
        scope.cancel()
    }

    @Test
    fun gameOverHomeShowsTheHomeCard() = runAt {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repo = GameRepository(ScenarioFakeEngine())
        val game = GameStateHolder(repo, scope).apply { pickGuardMs = 0 }
        val navigator = AppNavigator(AppMode.Game)
        game.load(Scenarios.save("f-cap"))
        setContent { GreatPowersApp(HomeStateHolder(repo, scope), navigator, game = game) }
        waitUntil(timeoutMillis = 10_000) { game.orders.value.entry != null }
        click("btn:ready")
        click("btn:ready-confirm")
        waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 10_000)
        click(RESULTS_NEXT_TAG)
        waitUntilAtLeastOneExists(hasTestTag("btn:home"), 10_000)
        click("btn:home")
        waitUntilAtLeastOneExists(hasTestTag("home-card"), 5_000)
        assertEquals(AppMode.Home, navigator.shown)
        scope.cancel()
    }

    @Test
    fun gameOverSoloWinner() = gameOver("f-solo", "winner:England", "England wins with 18 supply centres.") {
        tap("unit:ukr")
        click("order-type:Move")
        click("target:rum")
        assertEquals("Ukraine: Move to Rumania", rowText("ukr"))
    }

    @Test
    fun gameOverYearCapDraw() = gameOver("f-cap", "draw", "Draw: the last year of the game has been played.")

    @Test
    fun onlineDrawIn1901ShowsNeutralResult() = runAt {
        val state = CoreJson.decodeFromString<StateDto>(Fixtures.read("state_classical_england_s1901m.json"))
            .copy(finished = true, draw = true)
        val legal = CoreJson.decodeFromString<OrderTreeDto>(Fixtures.read("legal_orders_classical_england_s1901m.json"))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val game = GameStateHolder(
                GameRepository(FakeCoreEngine()), scope,
                remote = RemoteTurn(state, legal, last = null, editable = false) {},
            )
            setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}, onNewGame = {}) } } }
            waitUntilAtLeastOneExists(hasTestTag("game-over"), 10_000)
            val banner = onNodeWithTag("game-over").fetchSemanticsNode()
            assertEquals("draw", banner.config[GameResultKey])
            assertEquals(listOf("Game over · 1901", "Draw"), banner.config[SemanticsProperties.Text].map { it.text })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun gameOverHumanEliminated() = gameOver("f-elim", "eliminated:Austria", "Austria is eliminated")

    @Test
    fun activeConstructionShowsWinterWithoutChangingTheOrderPhase() = runAt(locale = "ru") {
        val o = open("f-build")
        try {
            assertEquals("Зима 1901 Строительство", text("phase-label"))
            val adjustment = PhaseDto(1901, "Fall", "Adjustment")
            assertEquals(adjustment, o.state.phase)
            assertEquals(adjustment, o.game.orders.value.entry?.tree?.phase)
        } finally {
            o.scope.cancel()
        }
    }

    // The HUD labels the same adjustment phase in winter for builds and disbands.
    @Test
    fun adjustmentPhaseLabelIsTheSameInEveryAdjustmentPhase() = runAt {
        val o = open("f-build")
        assertEquals("Winter 1901 Adjustment", text("phase-label"))
        o.game.load(Scenarios.save("f-disband"))
        waitUntil(timeoutMillis = 5_000) { o.game.orders.value.entry?.tree?.nation == "Austria" }
        waitForIdle()
        assertEquals("Winter 1901 Adjustment", text("phase-label"))
        o.game.load(Scenarios.save("f-elim"))
        waitUntil(timeoutMillis = 5_000) { o.game.orders.value.entry?.tree?.mustDisband == 1 }
        waitForIdle()
        assertEquals("Winter 1901 Adjustment", text("phase-label"))
        o.scope.cancel()
    }
}
