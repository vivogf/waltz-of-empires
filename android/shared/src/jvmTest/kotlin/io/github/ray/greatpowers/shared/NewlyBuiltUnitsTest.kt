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
import io.github.ray.greatpowers.shared.model.ReportOrderDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.SubmitResultDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.testing.Fixtures
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.RemoteTurn
import io.github.ray.greatpowers.shared.ui.ResultsFilter
import io.github.ray.greatpowers.shared.ui.ResultsView
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NewlyBuiltUnitsTest {
    private val baseState = CoreJson.decodeFromString<StateDto>(Fixtures.read("state_classical_england_s1901m.json"))
    private val baseLegal = CoreJson.decodeFromString<OrderTreeDto>(Fixtures.read("legal_orders_classical_england_s1901m.json"))

    private fun adjustment(built: List<UnitDto>) = PhaseReportDto(
        phase = PhaseDto(1901, "Fall", "Adjustment"),
        orders = emptyList(),
        moves = emptyList(),
        bounces = emptyList(),
        dislodged = emptyList(),
        retreats = emptyList(),
        disbanded = emptyList(),
        built = built,
        scChanges = emptyList(),
        botThinkMs = emptyMap(),
    )

    private class ScriptedAdjustmentEngine(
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

    @Test
    fun nonAnimatedReadyShowsBuildsInResultsAndHistoryAndKeepsUnitsOnLiveBoard() = runTest {
        val built = UnitDto("lon", "England", "Fleet")
        val builtEnemy = UnitDto("bre", "France", "Fleet")
        val afterUnits = (baseState.units.filterNot { it.province == "lon" || it.province == "bre" }) + built + builtEnemy
        val afterState = baseState.copy(
            phase = PhaseDto(1902, "Spring", "Movement"),
            units = afterUnits,
            pendingOrders = emptyMap(),
        )
        val report = adjustment(listOf(built, builtEnemy))
        val engine = ScriptedAdjustmentEngine(baseState, baseLegal, AdvanceDto(listOf(report), afterState))
        val settings = MemoryAppSettings().apply { setAnimation(false) }
        val holder = GameStateHolder(GameRepository(engine), this, settings = settings)

        holder.newGame()
        testScheduler.runCurrent()
        assertNull(holder.resultsView.value)

        holder.ready()
        testScheduler.runCurrent()
        assertEquals(setOf("lon", "bre"), assertNotNull(holder.resultsView.value).builtProvinces)

        holder.dismissResults()
        assertNull(holder.resultsView.value)
        assertEquals(afterUnits, (holder.state.value as GameUiState.Ready).game.units)
        holder.selectUnit("lon")
        holder.chooseType("Move")
        holder.pick("nth")
        assertEquals(listOf("lon", "Move", "nth"), holder.orders.value.orders["lon"])
        assertNull(holder.resultsView.value)

        holder.deleteOrder("lon")
        assertTrue(holder.orders.value.orders.isEmpty())
        assertNull(holder.resultsView.value)

        holder.openHistory()
        testScheduler.runCurrent()
        assertEquals(setOf("lon", "bre"), assertNotNull(holder.resultsView.value).builtProvinces)
    }

    @Test
    fun animatedFinishShowsBuildsOnlyOnceResultsOpen() = runTest {
        val built = UnitDto("lon", "England", "Fleet")
        val afterState = baseState.copy(
            phase = PhaseDto(1902, "Spring", "Movement"),
            units = baseState.units.filterNot { it.province == "lon" } + built,
            pendingOrders = emptyMap(),
        )
        val report = adjustment(listOf(built))
        val engine = ScriptedAdjustmentEngine(baseState, baseLegal, AdvanceDto(listOf(report), afterState))
        val settings = MemoryAppSettings().apply { setAnimation(true) }
        val holder = GameStateHolder(GameRepository(engine), this, settings = settings)

        holder.newGame()
        testScheduler.runCurrent()
        holder.ready()
        testScheduler.runCurrent()
        assertNotNull(holder.playback.value)
        assertNull(holder.resultsView.value)

        holder.finishAnimation()
        testScheduler.runCurrent()
        assertNull(holder.playback.value)
        assertEquals(setOf("lon"), assertNotNull(holder.resultsView.value).builtProvinces)
        assertEquals(afterState.units, (holder.state.value as GameUiState.Ready).game.units)

        holder.dismissResults()
        assertNull(holder.resultsView.value)
    }

    @Test
    fun winterHistoryHighlightsSuccessfulBuildsOnlyOnTheAfterBoard() {
        val movement = adjustment(emptyList()).copy(
            phase = PhaseDto(1901, "Fall", "Movement"),
            orders = listOf(ReportOrderDto("England", listOf("edi", "Hold"), "success")),
        )
        val fleetLondon = UnitDto("lon", "England", "Fleet")
        val fleetPetersburg = UnitDto("stp/nc", "Russia", "Fleet")
        val winter = adjustment(listOf(fleetLondon, fleetPetersburg)).copy(
            orders = listOf(
                ReportOrderDto("England", listOf("lon", "Build", "Fleet"), "success"),
                ReportOrderDto("Russia", listOf("stp/nc", "Build", "Fleet"), "success"),
                ReportOrderDto("France", listOf("par", "Build", "Army"), "invalid"),
            ),
        )
        val before = baseState.copy(
            phase = movement.phase,
            units = baseState.units.filterNot { it.province.substringBefore('/') in setOf("lon", "stp") },
        )
        val replay = ReplayDto(0, 1, listOf(movement, winter), before)
        val history = assertNotNull(ResultsView.of(replay, "England", listOf("England", "Russia", "France"), atEnd = false))
        assertEquals(listOf(movement.phase, winter.phase), history.model.parts.map { it.phase })
        assertEquals(movement.phase, history.report.phase)
        assertTrue(history.builtProvinces.isEmpty())

        val winterAfter = history.withPart(1)
        assertEquals(winter.phase, winterAfter.report.phase)
        val expected = setOf("lon", "stp/nc")
        assertEquals(expected, winterAfter.builtProvinces)
        assertTrue(winterAfter.after.units.containsAll(listOf(fleetLondon, fleetPetersburg)))

        val mine = winterAfter.withFilter(ResultsFilter.Mine)
        assertEquals(listOf("England"), mine.marks.map { it.nation })
        assertEquals(expected, mine.builtProvinces)
        val winterBefore = mine.copy(before = true)
        assertTrue(winterBefore.builtProvinces.isEmpty())
        assertTrue(winterBefore.withPart(0).builtProvinces.isEmpty())
        assertEquals(expected, winterBefore.withPart(0).withPart(1).builtProvinces)
    }

    @Test
    fun remoteResultsShowBuildsRegardlessOfDraftsWhenReplayIsAvailable() = runTest {
        val built = UnitDto("lon", "England", "Fleet")
        val board = baseState.copy(
            phase = PhaseDto(1902, "Spring", "Movement"),
            units = baseState.units.filterNot { it.province == "lon" } + built,
            pendingOrders = emptyMap(),
        )
        val report = adjustment(listOf(built))
        val replay = ReplayDto(turn = 1, turns = 2, phases = listOf(report), before = baseState, diverged = false)
        val repo = GameRepository(ScriptedAdjustmentEngine(board, baseLegal, AdvanceDto(emptyList(), board)))

        val clean = GameStateHolder(repo, this, remote = RemoteTurn(board, baseLegal, replay, editable = true) {})
        assertEquals(setOf("lon"), assertNotNull(clean.resultsView.value).builtProvinces)
        clean.dismissResults()
        clean.selectUnit("lon")
        clean.chooseType("Move")
        clean.pick("nth")
        assertNull(clean.resultsView.value)
        clean.deleteOrder("lon")
        assertNull(clean.resultsView.value)

        val withPending = board.copy(pendingOrders = mapOf(board.human to listOf(listOf("lon", "Move", "nth"))))
        val pendingHolder = GameStateHolder(repo, this, remote = RemoteTurn(withPending, baseLegal, replay, editable = true) {})
        assertEquals(setOf("lon"), assertNotNull(pendingHolder.resultsView.value).builtProvinces)

        // Diverged replay -> stays empty.
        val divergedHolder = GameStateHolder(repo, this, remote = RemoteTurn(board, baseLegal, replay.copy(diverged = true), editable = true) {})
        assertTrue(assertNotNull(divergedHolder.resultsView.value).builtProvinces.isEmpty())

        // Awaiting confirmation -> stays empty.
        val awaitingHolder = GameStateHolder(
            repo,
            this,
            remote = RemoteTurn(board, baseLegal, replay, editable = true, awaitingConfirmation = true) {},
        )
        assertNull(awaitingHolder.resultsView.value)

        // No last replay -> stays empty.
        val noLastHolder = GameStateHolder(repo, this, remote = RemoteTurn(board, baseLegal, last = null, editable = true) {})
        assertNull(noLastHolder.resultsView.value)
    }
}
