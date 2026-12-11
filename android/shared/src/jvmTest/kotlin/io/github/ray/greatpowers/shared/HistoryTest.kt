package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.engine.CoreEngine
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.testing.FakeCoreEngine
import io.github.ray.greatpowers.shared.testing.FakeSaveStore
import io.github.ray.greatpowers.shared.testing.Fixtures
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.RESULTS_NEXT_TAG
import io.github.ray.greatpowers.shared.ui.RESULTS_PANEL_TAG
import io.github.ray.greatpowers.shared.ui.ResultsFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The game's history in the turn results strip: the menu opens the last turn, ◀ ▶ step through
 * the parts and on through earlier turns, «Сейчас ▸» returns, orders wait meanwhile; a game
 * closed on its results opens on them again; a turn the core could not rebuild says so. Against
 * [FakeCoreEngine], whose two scripted Advances are the real core's (Spring and Fall 1901).
 */
@OptIn(ExperimentalTestApi::class)
class HistoryTest {
    /** [FakeCoreEngine] accepting every submitted order, as its scripted turns need. */
    private fun engine(base: FakeCoreEngine = FakeCoreEngine()) = object : CoreEngine by base {
        override suspend fun submit(gameId: String, nation: String, orders: String): String {
            base.submit(gameId, nation, orders)
            val n = Json.parseToJsonElement(orders).jsonObject.getValue("orders").jsonArray.size
            return """{"accepted":$n,"results":[${(0 until n).joinToString(",") { """{"order":["x"],"ok":true}""" }}]}"""
        }
    }

    private fun await(timeoutMs: Long = 5_000, cond: () -> Boolean) {
        val start = System.nanoTime()
        while (!cond()) {
            if ((System.nanoTime() - start) / 1_000_000 > timeoutMs) throw AssertionError("condition not met in ${timeoutMs}ms")
            Thread.sleep(10)
        }
    }

    private fun GameStateHolder.phase() = (state.value as GameUiState.Ready).game.phase

    /** Plays both scripted turns (Spring and Fall 1901); the Fall results stay open. */
    private fun GameStateHolder.playTwoTurns() {
        newGame()
        await { state.value is GameUiState.Ready && !orders.value.busy }
        ready()
        await { results.value != null && !orders.value.busy }
        dismissResults()
        ready()
        await { results.value != null && !orders.value.busy && phase().type == "Adjustment" }
    }

    private fun GameStateHolder.awaitView(cond: (io.github.ray.greatpowers.shared.ui.ResultsView) -> Boolean) =
        await { resultsView.value?.let(cond) == true }

    @Test
    fun menuOpensTheLastTurnAndStepsBackThroughEarlierTurns() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val base = FakeCoreEngine()
        val h = GameStateHolder(GameRepository(engine(base)), scope, settings = MemoryAppSettings(false))
        h.playTwoTurns()
        h.dismissResults()
        assertNull(h.results.value)
        h.openHistory()
        h.awaitView { it.turn == 1 }
        val last = h.resultsView.value!!
        assertEquals(2, last.turns)
        assertTrue(last.latest)
        assertEquals("Fall", last.report.phase.season)
        // ◀ walks the Fall parts back, then into the Spring turn at its last part.
        val fallParts = last.model.parts.size
        repeat(fallParts - 1) { h.stepResults(-1) }
        assertEquals(0, h.resultsView.value!!.part)
        h.stepResults(-1)
        h.awaitView { it.turn == 0 }
        val spring = h.resultsView.value!!
        assertFalse(spring.latest)
        assertEquals(spring.model.parts.lastIndex, spring.part)
        assertEquals("Spring", spring.report.phase.season)
        assertNotNull(spring.board.units.firstOrNull { it.province == "lon" }, "the Spring board is the game's start")
        // Before the first turn there is nothing: ◀ stays.
        repeat(spring.model.parts.size + 2) { h.stepResults(-1) }
        Thread.sleep(100)
        assertEquals(0, h.resultsView.value!!.turn)
        assertEquals(0, h.resultsView.value!!.part)
        assertFalse(h.resultsView.value!!.hasPrevious)
        // Orders wait while the history is open.
        val advances = base.calls.count { it.startsWith("Advance(") }
        h.ready()
        Thread.sleep(100)
        assertEquals(advances, base.calls.count { it.startsWith("Advance(") })
        // ▶ goes forward again into the Fall turn.
        repeat(spring.model.parts.size) { h.stepResults(1) }
        h.awaitView { it.turn == 1 && it.part == 0 }
        // «Сейчас ▸» closes the history; the game is where it was.
        h.dismissResults(tapped = true)
        assertNull(h.resultsView.value)
        assertEquals("Adjustment", h.phase().type)
        scope.cancel()
    }

    // A ▶ tapped while ◀ still loads the turn before would be undone when that turn lands.
    @Test
    fun aStepWaitsWhileATurnLoads() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val base = FakeCoreEngine()
        var slow = false
        val engine = object : CoreEngine by engine(base) {
            override suspend fun replay(gameId: String, turn: Int): String {
                if (slow) delay(500)
                return base.replay(gameId, turn)
            }
        }
        val h = GameStateHolder(GameRepository(engine), scope, settings = MemoryAppSettings(false))
        h.playTwoTurns()
        h.dismissResults()
        h.openHistory()
        h.awaitView { it.turn == 1 }
        assertTrue(h.resultsView.value!!.model.parts.size > 1)
        slow = true
        h.stepResults(-1)
        h.stepResults(1)
        assertEquals(0, h.resultsView.value!!.part, "the step waits for the turn being loaded")
        h.chooseResultsFilter(ResultsFilter.Mine)
        assertEquals(ResultsFilter.All, h.resultsView.value!!.filter, "a filter waits for the turn being loaded")
        h.awaitView { it.turn == 0 }
        h.chooseResultsFilter(ResultsFilter.Mine)
        assertEquals(ResultsFilter.Mine, h.resultsView.value!!.filter)
        scope.cancel()
    }

    // Another game started or loaded while the results are open keeps their marker.
    @Test
    fun anotherGameKeepsTheResultsMarker() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val settings = MemoryAppSettings(false)
        val files = FakeSaveStore()
        val h = GameStateHolder(GameRepository(engine()), scope, settings = settings, store = files)
        h.playTwoTurns()
        files.files["s1"] = Fixtures.read("save_classical_england_f1901a.json")
        h.loadFromStore("s1")
        h.awaitView { it.turn == 1 }
        h.newGame()
        await { h.state.value is GameUiState.Ready && !h.orders.value.busy && h.phase().type == "Movement" }
        assertNull(h.results.value)
        h.loadFromStore("s1")
        h.awaitView { it.turn == 1 }
        scope.cancel()
    }

    @Test
    fun backFromFreshResultsGoesToTheTurnBefore() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val h = GameStateHolder(GameRepository(engine()), scope, settings = MemoryAppSettings(false))
        h.playTwoTurns()
        val fresh = h.resultsView.value!!
        assertNull(fresh.turn, "the results of the Advance itself")
        assertTrue(fresh.hasPrevious)
        h.chooseResultsFilter(ResultsFilter.All)
        repeat(fresh.model.parts.size) { h.stepResults(-1) }
        h.awaitView { it.turn == 0 }
        val v = h.resultsView.value!!
        assertEquals(2, v.turns)
        assertEquals(ResultsFilter.All, v.filter, "the filter stays")
        scope.cancel()
    }

    // On the results of the game's first turn there is no turn before: ◀ is off there.
    @Test
    fun theFirstTurnsResultsHaveNoBack() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val base = FakeCoreEngine()
        val h = GameStateHolder(GameRepository(engine(base)), scope, settings = MemoryAppSettings(false))
        h.newGame()
        await { h.state.value is GameUiState.Ready && !h.orders.value.busy }
        h.ready()
        await { h.results.value != null && !h.orders.value.busy }
        val fresh = h.resultsView.value!!
        assertNull(fresh.turn)
        assertEquals(0, fresh.part)
        assertFalse(fresh.hasPrevious, "nothing before the first turn")
        h.stepResults(-1)
        Thread.sleep(100)
        assertEquals(0, base.calls.count { it.startsWith("Replay(") })
        scope.cancel()
    }

    // The menu offers the history only once there is a turn to show.
    @Test
    fun theMenuOffersHistoryOnlyAfterATurn() = runAt {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val h = GameStateHolder(GameRepository(engine()), scope, settings = MemoryAppSettings(false)).apply { pickGuardMs = 0 }
        h.newGame()
        setContent { MaterialTheme { Surface { GamePlayScreen(h, Modifier.fillMaxSize(), onHome = {}) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        waitUntil(timeoutMillis = 5_000) { h.state.value is GameUiState.Ready && !h.orders.value.busy }
        onNodeWithTag("btn:menu").performClick()
        waitUntilAtLeastOneExists(hasTestTag("menu:home"), 5_000)
        onNodeWithTag("menu:history").assertDoesNotExist()
        onNodeWithTag("btn:menu").performClick()
        waitForIdle()
        h.ready()
        waitUntil(timeoutMillis = 5_000) { h.results.value != null && !h.orders.value.busy }
        h.dismissResults()
        waitForIdle()
        onNodeWithTag("btn:menu").performClick()
        waitUntilAtLeastOneExists(hasTestTag("menu:history"), 5_000)
        scope.cancel()
    }

    @Test
    fun theTutorialAndAGameWithoutTurnsOpenNoHistory() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val tutorial = GameStateHolder(GameRepository(engine()), scope, settings = MemoryAppSettings(false), turnResults = false)
        tutorial.newGame()
        await { tutorial.state.value is GameUiState.Ready }
        tutorial.openHistory()
        val fresh = GameStateHolder(GameRepository(engine()), scope, settings = MemoryAppSettings(false))
        fresh.newGame()
        await { fresh.state.value is GameUiState.Ready && !fresh.orders.value.busy }
        fresh.openHistory()
        Thread.sleep(200)
        assertNull(tutorial.results.value)
        assertNull(fresh.results.value)
        scope.cancel()
    }

    // Closed on the results → after a restart the results are there; closed after «Дальше» → not.
    @Test
    fun aGameLeftOnItsResultsOpensOnThemAgain() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val settings = MemoryAppSettings(false)
        val files = FakeSaveStore()
        val h = GameStateHolder(GameRepository(engine()), scope, settings = settings, store = files)
        h.playTwoTurns()
        // The app dies here, the results open. Its save is the Fall 1901 Adjustment one.
        files.files["s1"] = Fixtures.read("save_classical_england_f1901a.json")
        val again = GameStateHolder(GameRepository(engine()), scope, settings = settings, store = files)
        again.loadFromStore("s1")
        again.awaitView { it.turn == 1 }
        assertTrue(again.resultsView.value!!.latest)
        assertEquals("Fall", again.resultsView.value!!.report.phase.season)
        again.dismissResults(tapped = true)
        val third = GameStateHolder(GameRepository(engine()), scope, settings = settings, store = files)
        third.loadFromStore("s1")
        await { third.state.value is GameUiState.Ready && !third.orders.value.busy }
        Thread.sleep(200)
        assertNull(third.results.value)
        scope.cancel()
    }

    // A turn the core could not rebuild: no board, a note that says so with the recorded orders.
    @Test
    fun aDivergedTurnSaysSoAndListsItsOrders() = runAt {
        val base = FakeCoreEngine()
        val diverged = object : CoreEngine by engine(base) {
            override suspend fun replay(gameId: String, turn: Int): String {
                val v = Json.parseToJsonElement(base.replay(gameId, turn)).jsonObject
                return JsonObject(v + ("before" to JsonNull) + ("diverged" to JsonPrimitive(true))).toString()
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val h = GameStateHolder(GameRepository(diverged), scope, settings = MemoryAppSettings(false)).apply { pickGuardMs = 0 }
        h.playTwoTurns()
        h.dismissResults()
        setContent { MaterialTheme { Surface { GamePlayScreen(h, Modifier.fillMaxSize(), onHome = {}) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        onNodeWithTag("btn:menu").performClick()
        onNodeWithTag("menu:history").performClick()
        waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
        val v = h.resultsView.value!!
        assertTrue(v.diverged)
        assertTrue(v.board.units.isEmpty())
        val note = onNodeWithTag("results-diverged").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString(" ").orEmpty()
        assertTrue(note.startsWith("This turn's board could not be rebuilt"), note)
        assertTrue("North Sea: Move to Norway — succeeded" in note, note)
        // With no board there are no conflicts to step through: «Спорные» lists every order too.
        h.chooseResultsFilter(ResultsFilter.All)
        waitForIdle()
        val allMarks = h.resultsView.value!!.marks
        val all = onNodeWithTag("results-diverged").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString(" ").orEmpty()
        h.chooseResultsFilter(ResultsFilter.Contested)
        waitForIdle()
        val contested = onNodeWithTag("results-diverged").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString(" ").orEmpty()
        assertEquals(all, contested)
        // The map, the reader's text and the camera follow the same list.
        assertEquals(allMarks, h.resultsView.value!!.marks)
        assertTrue(h.resultsView.value!!.conflicts.isEmpty())
        // The last turn says «Дальше»; an earlier one «Сейчас ▸».
        onNode(hasTestTag(RESULTS_NEXT_TAG) and hasText("Next")).assertExists()
        while (h.resultsView.value?.turn != 0) {
            onNodeWithTag("btn:results-back").performClick()
            waitForIdle()
        }
        waitUntilAtLeastOneExists(hasTestTag(RESULTS_NEXT_TAG) and hasText("Now ▸"), 5_000)
        // A screen reader says what the button does, not the arrow.
        assertEquals(listOf("Back to the current turn"), onNodeWithTag(RESULTS_NEXT_TAG).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription))
        onNodeWithTag("btn:results-back").assertIsNotEnabled()
        onNodeWithTag(RESULTS_NEXT_TAG).performClick()
        waitForIdle()
        assertNull(h.resultsView.value)
        scope.cancel()
    }
}
