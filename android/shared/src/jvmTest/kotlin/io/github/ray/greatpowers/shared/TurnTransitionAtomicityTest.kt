package io.github.ray.greatpowers.shared

import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.engine.CoreEngine
import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.AdvanceDto
import io.github.ray.greatpowers.shared.model.GameHandleDto
import io.github.ray.greatpowers.shared.model.OrderTreeDto
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.PhaseReportDto
import io.github.ray.greatpowers.shared.model.ReplayDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.SubmitResultDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.testing.Fixtures
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.ui.BoardSnapshot
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.ResultsFilter
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TurnTransitionAtomicityTest {
    private val baseState = CoreJson.decodeFromString<StateDto>(Fixtures.read("state_classical_england_s1901m.json"))
    private val baseLegal = CoreJson.decodeFromString<OrderTreeDto>(Fixtures.read("legal_orders_classical_england_s1901m.json"))

    private class ScriptedEngine(
        private val initialState: StateDto,
        private val initialLegal: OrderTreeDto,
        private val advanceResult: AdvanceDto,
    ) : CoreEngine {
        private val legalJson = CoreJson.encodeToString(initialLegal)
        private val variantsJson = Fixtures.read("variants.json")
        private val versionJson = Fixtures.read("version.json")

        override suspend fun version(): String = versionJson
        override suspend fun variants(): String = variantsJson
        override suspend fun newGame(config: String): String =
            CoreJson.encodeToString(GameHandleDto("g1", initialState))
        override suspend fun state(gameId: String): String =
            CoreJson.encodeToString(advanceResult.state)
        override suspend fun legalOrders(gameId: String, nation: String): String = legalJson
        override suspend fun submit(gameId: String, nation: String, orders: String): String =
            CoreJson.encodeToString(SubmitResultDto(emptyList(), 0))
        override suspend fun advance(gameId: String): String =
            CoreJson.encodeToString(advanceResult)
        override suspend fun replay(gameId: String, turn: Int): String =
            CoreJson.encodeToString(ReplayDto(0, 1, advanceResult.phases, initialState))
        override suspend fun save(gameId: String): String = "{}"
        override suspend fun load(saveJson: String): String =
            CoreJson.encodeToString(GameHandleDto("g1", initialState))
        override suspend fun deleteGame(gameId: String): String = "{}"
        override suspend fun graphJson(variant: String): String = error("no graph")
    }

    private fun adjustmentAdvance(): AdvanceDto {
        val built = UnitDto("lon", "England", "Fleet")
        val afterUnits = baseState.units.filterNot { it.province == "lon" } + built
        val afterState = baseState.copy(
            phase = PhaseDto(1902, "Spring", "Movement"),
            units = afterUnits,
            pendingOrders = emptyMap(),
        )
        val report = PhaseReportDto(
            phase = PhaseDto(1901, "Fall", "Adjustment"),
            orders = emptyList(),
            moves = emptyList(),
            bounces = emptyList(),
            dislodged = emptyList(),
            retreats = emptyList(),
            disbanded = emptyList(),
            built = listOf(built),
            scChanges = emptyList(),
            botThinkMs = emptyMap(),
        )
        return AdvanceDto(listOf(report), afterState)
    }

    @Test
    fun finishAnimationTransitionsStatePlaybackAndWinterResultsAtomically() = runTest {
        val adv = adjustmentAdvance()
        val holder = GameStateHolder(
            GameRepository(ScriptedEngine(baseState, baseLegal, adv)),
            this,
            settings = MemoryAppSettings(start = true),
        ).apply {
            pickGuardMs = 0
            manualAnimTime = 0
        }

        val snapshots = mutableListOf<BoardSnapshot>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            holder.board.collect { snapshots += it }
        }

        holder.newGame()
        testScheduler.runCurrent()
        val beforeReady = holder.board.value.state as GameUiState.Ready
        assertEquals(baseState.phase, beforeReady.game.phase)

        // Enter a draft order before advancing to verify stale orders are cleared at finishAnimation.
        holder.selectUnit("lon")
        holder.chooseType("Move")
        holder.pick("nth")
        assertTrue(holder.orders.value.orders.isNotEmpty())

        holder.ready()
        testScheduler.runCurrent()
        assertNotNull(holder.board.value.playback)

        val beforeFinishCount = snapshots.size
        holder.finishAnimation()
        // Second call must be a complete no-op.
        holder.finishAnimation()
        testScheduler.runCurrent()

        val afterFinish = snapshots.drop(beforeFinishCount)
        assertEquals(1, afterFinish.size, "expected exactly one atomic BoardSnapshot emission for finishAnimation, got: $afterFinish")
        val settled = afterFinish.single()
        assertNull(settled.playback)
        assertEquals(adv.state.phase, (settled.state as GameUiState.Ready).game.phase)
        assertNotNull(settled.results)
        assertNotNull(settled.resultsView)
        assertNull(settled.resultsFocus)
        assertEquals(setOf("lon"), settled.resultsView.builtProvinces)
        assertEquals(adv.state.units, settled.state.game.units)

        // Zero split frames across the entire trace.
        assertTrue(
            snapshots.dropWhile { it.playback == null }.none { s ->
                s.playback == null && (s.state as? GameUiState.Ready)?.game?.phase == baseState.phase
            },
            "observed split frame where playback cleared while state remained pre-turn",
        )
        assertTrue(
            snapshots.dropWhile { it.playback == null }.none { s ->
                s.playback == null && s.results == null
            },
            "observed split frame where playback cleared before results opened",
        )

        // Individual derived flows stay strictly synchronized with board.value.
        assertEquals(settled.state, holder.state.value)
        assertEquals(settled.playback, holder.playback.value)
        assertEquals(settled.results, holder.results.value)
        assertEquals(settled.resultsView, holder.resultsView.value)
        assertEquals(settled.resultsFocus, holder.resultsFocus.value)

        // Stale draft orders are cleared.
        assertTrue(holder.orders.value.orders.isEmpty())

        collector.cancel()
    }

    @Test
    fun finishAnimationWithTurnResultsDisabledClearsPlaybackAndOrdersAtomically() = runTest {
        val adv = adjustmentAdvance()
        val holder = GameStateHolder(
            GameRepository(ScriptedEngine(baseState, baseLegal, adv)),
            this,
            settings = MemoryAppSettings(start = true),
            turnResults = false,
        ).apply {
            pickGuardMs = 0
            manualAnimTime = 0
        }

        val snapshots = mutableListOf<BoardSnapshot>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            holder.board.collect { snapshots += it }
        }

        holder.newGame()
        testScheduler.runCurrent()
        holder.selectUnit("lon")
        holder.chooseType("Move")
        holder.pick("nth")

        holder.ready()
        testScheduler.runCurrent()
        assertNotNull(holder.playback.value)

        val beforeFinishCount = snapshots.size
        holder.finishAnimation()
        val immediate = holder.board.value
        assertNull(immediate.playback)
        assertEquals(adv.state.phase, (immediate.state as GameUiState.Ready).game.phase)
        assertNull(immediate.results)
        assertNull(immediate.resultsView)
        assertEquals(adv.state.units, immediate.state.game.units)
        assertTrue(holder.orders.value.orders.isEmpty(), "stale orders must be cleared immediately when playback ends")

        testScheduler.runCurrent()
        val afterFinish = snapshots.drop(beforeFinishCount)
        assertEquals(1, afterFinish.size)
        collector.cancel()
    }

    @Test
    fun nonAnimatedReadyTransitionsAtomicallyInSingleSnapshot() = runTest {
        val adv = adjustmentAdvance()
        val holder = GameStateHolder(
            GameRepository(ScriptedEngine(baseState, baseLegal, adv)),
            this,
            settings = MemoryAppSettings(start = false),
        ).apply { pickGuardMs = 0 }

        val snapshots = mutableListOf<BoardSnapshot>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            holder.board.collect { snapshots += it }
        }

        holder.newGame()
        testScheduler.runCurrent()
        val beforeReadyCount = snapshots.size

        holder.ready()
        testScheduler.runCurrent()

        val afterReady = snapshots.drop(beforeReadyCount)
        assertEquals(1, afterReady.size, "expected one atomic emission for non-animated ready(), got: $afterReady")
        val settled = afterReady.single()
        assertEquals(adv.state.phase, (settled.state as GameUiState.Ready).game.phase)
        assertNull(settled.playback)
        assertNotNull(settled.results)
        assertNotNull(settled.resultsView)
        assertEquals(setOf("lon"), settled.resultsView.builtProvinces)
        assertEquals(adv.state.units, settled.state.game.units)
        collector.cancel()
    }

    @Test
    fun resultsChangesAndDismissEmitCoherentSnapshots() = runTest {
        val holder = GameStateHolder(
            GameRepository(ScenarioFakeEngine()),
            this,
            settings = MemoryAppSettings(start = true),
        ).apply {
            pickGuardMs = 0
            manualAnimTime = 0
        }

        val snapshots = mutableListOf<BoardSnapshot>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            holder.board.collect { snapshots += it }
        }

        holder.load(Scenarios.save("f-multi"))
        testScheduler.runCurrent()
        holder.ready()
        testScheduler.runCurrent()
        holder.finishAnimation()
        testScheduler.runCurrent()

        val opened = holder.board.value
        assertNotNull(opened.results)
        assertNotNull(opened.resultsView)

        val beforePartCount = snapshots.size
        holder.chooseResultsPart(0)
        holder.chooseResultsFilter(ResultsFilter.Mine)
        testScheduler.runCurrent()
        val afterPart = snapshots.drop(beforePartCount)
        assertTrue(afterPart.isNotEmpty(), "expected snapshot emissions for results part/filter changes")
        assertEquals(ResultsFilter.Mine, afterPart.last().resultsView?.filter)
        for (s in afterPart) {
            assertEquals(s.results != null, s.resultsView != null, "results and resultsView diverged: $s")
        }

        val beforeDismissCount = snapshots.size
        holder.dismissResults(tapped = true)
        testScheduler.runCurrent()
        val afterDismiss = snapshots.drop(beforeDismissCount)
        assertEquals(1, afterDismiss.size, "dismissResults must clear results, resultsView, and resultsFocus in one snapshot")
        val dismissed = afterDismiss.single()
        assertNull(dismissed.results)
        assertNull(dismissed.resultsView)
        assertNull(dismissed.resultsFocus)
        assertEquals(null, holder.results.value)
        assertEquals(null, holder.resultsView.value)
        assertEquals(null, holder.resultsFocus.value)

        // Closing winter results removes their highlights in the same snapshot and keeps the new units.
        val adv = adjustmentAdvance()
        val adjHolder = GameStateHolder(
            GameRepository(ScriptedEngine(baseState, baseLegal, adv)),
            this,
            settings = MemoryAppSettings(start = false),
        ).apply { pickGuardMs = 0 }
        val adjSnapshots = mutableListOf<BoardSnapshot>()
        val adjCollector = launch(start = CoroutineStart.UNDISPATCHED) {
            adjHolder.board.collect { adjSnapshots += it }
        }
        adjHolder.newGame()
        testScheduler.runCurrent()
        adjHolder.ready()
        testScheduler.runCurrent()
        assertEquals(setOf("lon"), assertNotNull(adjHolder.board.value.resultsView).builtProvinces)
        val beforeWinterDismiss = adjSnapshots.size
        adjHolder.dismissResults()
        testScheduler.runCurrent()
        val winterDismissed = adjSnapshots.drop(beforeWinterDismiss).single()
        assertNull(winterDismissed.resultsView)
        assertEquals(adv.state.units, (winterDismissed.state as GameUiState.Ready).game.units)

        val beforeOrderCount = adjSnapshots.size
        adjHolder.selectUnit("lon")
        adjHolder.chooseType("Move")
        adjHolder.pick("nth")
        testScheduler.runCurrent()
        val afterOrder = adjSnapshots.drop(beforeOrderCount)
        assertTrue(afterOrder.isEmpty(), "order entry must not change the results snapshot")
        assertEquals(listOf("lon", "Move", "nth"), adjHolder.orders.value.orders["lon"])

        adjCollector.cancel()
        collector.cancel()
    }
}
