package io.github.ray.greatpowers.shared

import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.AdvanceDto
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.PhaseReportDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.orders.baseOf
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.ui.ResultsFilter
import io.github.ray.greatpowers.shared.ui.ResultsView
import io.github.ray.greatpowers.shared.ui.TurnResultsModel
import io.github.ray.greatpowers.shared.ui.resultCameraRequest
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the turn results draw on the map for each part and filter (variant A, step 1). */
class ResultsViewTest {
    private val classical = listOf("Austria", "England", "France", "Germany", "Italy", "Russia", "Turkey")

    private val history by lazy {
        val text = ResultsViewTest::class.java.getResource("/results/web-classical-history.json")!!.readText()
        Json.parseToJsonElement(text).jsonObject.getValue("steps").jsonArray.map { it.jsonObject }
    }

    /** The busy Fall 1904 as the app would resolve it (Movement, Retreat, Adjustment), with England the player. */
    private val busy: ResultsView by lazy {
        val i = history.indexOfFirst { s -> phases(s).any { it.phase == PhaseDto(1904, "Fall", "Movement") } }
        val reports = (i..i + 2).flatMap { phases(history[it]) }
        val s = history[i - 1].getValue("state").jsonObject
        val before = CoreJson.decodeFromJsonElement(StateDto.serializer(), Json.parseToJsonElement(
            Json.parseToJsonElement(Scenarios.read("f-multi.load.json")).jsonObject.getValue("state").jsonObject.toMutableMap().apply {
                put("units", s.getValue("units")); put("dislodged", s.getValue("dislodged")); put("supplyCenters", s.getValue("supplyCenters"))
            }.let { kotlinx.serialization.json.JsonObject(it) }.toString(),
        ))
        ResultsView.of(TurnResultsModel.from(reports, "England", classical), reports, before, "England")
    }

    private fun phases(step: kotlinx.serialization.json.JsonObject): List<PhaseReportDto> =
        CoreJson.decodeFromJsonElement(ListSerializer(PhaseReportDto.serializer()), step.getValue("phases"))

    @Test
    fun opensOnTheMovementPartWithMyOrders() {
        assertEquals(listOf("Movement", "Retreat", "Adjustment"), busy.model.parts.map { it.phase.type })
        // Every power's orders show at first; «Мои» is one tap away.
        assertEquals(ResultsFilter.All, busy.filter)
        assertEquals(busy.report.orders.map { it.order }, busy.marks.map { it.order })
        val v = busy.copy(filter = ResultsFilter.Mine)
        assertEquals("Movement", v.report.phase.type)
        // The orders (conflicts, «Мои», arrows) read the board before the phase: the English fleet stood in Belgium.
        assertTrue(UnitDto("bel", "England", "Fleet") in v.board.units)
        // The map shows the units where the phase left them: movers at their destination, the dislodged
        // fleet no longer on Belgium but waiting beside it, the attacker in Belgium.
        assertTrue(v.report.moves.isNotEmpty())
        for (m in v.report.moves) {
            assertTrue(v.after.units.any { it.nation == m.nation && baseOf(it.province) == baseOf(m.to) }, "${m.nation} unit not at ${m.to}")
        }
        assertTrue(UnitDto("bel", "England", "Fleet") !in v.after.units)
        val waiting = v.retreating.single { it.province == "bel" }
        assertEquals("England", waiting.nation)
        assertTrue(waiting.attackerFrom.isNotEmpty(), "the dislodged fleet knows where its attacker came from")
        val mine = v.marks.map { it.order }
        assertTrue(listOf("eng", "Move", "bel") in mine && listOf("apu", "Move", "ven") !in mine)
        assertTrue(v.marks.filter { it.nation == "England" }.all { it.own })
        assertTrue(v.marks.single { it.order == listOf("hol", "Move", "bel") }.failed)
        assertTrue("bel" in v.dislodged)
        assertTrue(v.focus.containsAll(listOf("bel", "eng", "hol")))
    }

    // The map keeps the units where the turn left them: each part shows the board after it, the last the game's state.
    @Test
    fun theMapShowsTheBoardAfterThePart() {
        val i = history.indexOfFirst { s -> phases(s).any { it.phase == PhaseDto(1904, "Fall", "Movement") } }
        val finalUnits = CoreJson.decodeFromJsonElement(ListSerializer(UnitDto.serializer()), history[i + 2].getValue("state").jsonObject.getValue("units"))
        val last = busy.copy(part = 2)
        assertEquals(finalUnits.toSet(), last.after.units.toSet())
        assertEquals(emptyList(), last.retreating)
        // Keep each retreat's origin after the displaced unit has moved on or disbanded.
        val retreat = busy.copy(part = 1)
        assertEquals(emptyList(), retreat.retreating)
        assertEquals(retreat.board.dislodged.map { it.province }.toSet(), retreat.retreatStarts)
        for (r in retreat.report.retreats) assertTrue(retreat.after.units.any { baseOf(it.province) == baseOf(r.to) }, "no unit at ${r.to}")
        // The part before the last ends on the board the next part starts on.
        assertEquals(busy.copy(part = 1).board, busy.after)
        assertEquals(busy.copy(part = 2).board, busy.copy(part = 1).after)
    }

    @Test
    fun contestedStepsThroughConflictsOwnFirst() {
        val v = busy.copy(filter = ResultsFilter.Contested)
        assertTrue(v.conflicts.size >= 5, "${v.conflicts.map { it.province }}")
        val own = v.conflicts.takeWhile { c -> c.holder?.nation == "England" || (c.moves + c.supports).any { it.nation == "England" } }
        assertTrue(own.isNotEmpty() && v.conflicts.drop(own.size).none { c -> c.holder?.nation == "England" || c.moves.any { it.nation == "England" } })
        val ven = v.copy(conflict = v.conflicts.indexOfFirst { it.province == "ven" })
        assertEquals(setOf("apu", "tyr", "rom", "tri"), ven.marks.map { it.order[0] }.toSet())
        assertEquals(emptyList(), ven.centreChanges)
        assertEquals(setOf("apu", "ven", "tyr", "rom", "tri"), ven.focus.toSet())
        // Past the last conflict nothing is drawn.
        assertEquals(emptyList(), v.copy(conflict = v.conflicts.size).marks)
    }

    @Test
    fun onlyAnExplicitCompletedRetreatRequestsRoomBetweenItsTokens() {
        val orders = busy.copy(part = 1, filter = ResultsFilter.All)
        val index = orders.marks.indexOfFirst { it.result == "success" && it.order.getOrNull(1) == "Move" }
        assertTrue(index >= 0)
        val selected = orders.copy(selected = index)
        val pair = selected.selectedFocus
        val request = resultCameraRequest(pair, 1, selected)
        assertTrue(request.retreat)
        assertEquals(pair, request.provinces.map(::baseOf))
        assertFalse(resultCameraRequest(pair, 0, selected).retreat)
        assertFalse(resultCameraRequest(pair, 1, orders).retreat)
        assertFalse(resultCameraRequest(pair, 1, busy).retreat)
    }

    @Test
    fun laterPartsDrawOnTheirOwnBoard() {
        val retreat = busy.copy(part = 1)
        assertEquals("Retreat", retreat.report.phase.type)
        assertTrue(retreat.board.dislodged.isNotEmpty(), "the dislodged units wait beside their attackers")
        // «Спорные» in a phase without conflicts draws nothing (its card says there are none).
        assertEquals(emptyList(), retreat.copy(filter = ResultsFilter.Contested).marks)
        val adjustment = busy.copy(part = 2, filter = ResultsFilter.All)
        assertEquals("Adjustment", adjustment.report.phase.type)
        assertEquals(adjustment.report.orders.map { it.order }, adjustment.marks.map { it.order })
        // Centre changes of the turn are drawn in the part that carries them.
        val withCentres = busy.model.parts.indexOfFirst { it.centres.isNotEmpty() }
        assertTrue(busy.copy(part = withCentres, filter = ResultsFilter.All).centreChanges.isNotEmpty())
    }

    @Test
    fun powerFilterAndPowerList() {
        val italy = busy.copy(filter = ResultsFilter.Power("Italy"))
        assertTrue(italy.marks.isNotEmpty() && italy.marks.all { it.nation == "Italy" })
        assertEquals(classical.filter { n -> busy.report.orders.any { it.nation == n } }, busy.powers(classical))
    }
    // Review fix: a power filter whose power gave no orders in the next part falls back to «Все».
    @Test
    fun choosingAPartDropsAPowerFilterWithoutOrders() {
        val retreat = busy.copy(part = 1).report
        val absent = classical.first { n -> busy.report.orders.any { it.nation == n } && retreat.orders.none { it.nation == n } }
        assertEquals(ResultsFilter.All, busy.copy(filter = ResultsFilter.Power(absent)).withPart(1).filter)
        val present = retreat.orders.first().nation
        assertEquals(ResultsFilter.Power(present), busy.copy(filter = ResultsFilter.Power(present)).withPart(1).filter)
        assertEquals(ResultsFilter.All, busy.copy(conflict = 3).withPart(2).filter)
        assertEquals(0, busy.copy(conflict = 3).withPart(2).conflict)
    }

    // Review fix: the centres under each part are their owners before that part.
    @Test
    fun eachPartShowsTheCentreOwnersBeforeIt() {
        assertEquals(busy.centres, busy.centresBefore)
        val k = busy.reports.indexOfFirst { it.scChanges.isNotEmpty() }
        val change = busy.reports[k].scChanges.first()
        val partOf = { i: Int -> busy.model.parts.indexOfFirst { it.phase == busy.reports[i].phase } }
        assertEquals(change.from, busy.copy(part = partOf(k)).centresBefore[change.province].orEmpty())
        val later = (k + 1 until busy.reports.size).map(partOf).firstOrNull { it >= 0 }
        if (later != null) assertEquals(change.to, busy.copy(part = later).centresBefore[change.province].orEmpty())
    }

    // Review fix: «Ничего не изменилось» only when the phase itself has no orders and no centre changes.
    @Test
    fun nothingChangedOnlyForAnEmptyPhase() {
        val adjustment = busy.copy(part = 2, filter = ResultsFilter.Power("Russia"))
        assertTrue(!adjustment.phaseEmpty)
        val quiet = busy.copy(reports = busy.reports.mapIndexed { i, r -> if (i == 2) r.copy(orders = emptyList(), scChanges = emptyList()) else r }, part = 2)
        assertTrue(quiet.phaseEmpty)
    }

    // The report of an allied convoy still carries the route when a power filter hides the fleets.
    @Test
    fun filteredArmyRetainsItsConvoyRoute() {
        val before = CoreJson.decodeFromJsonElement(
            StateDto.serializer(),
            Json.parseToJsonElement(Scenarios.read("f-convoy-sc.load.json")).jsonObject.getValue("state"),
        )
        val src = CoreJson.decodeFromString(AdvanceDto.serializer(), Scenarios.advance("f-convoy-sc")).phases.first()
        val plain = src.copy(orders = src.orders.map {
            when {
                it.order.getOrNull(1) == "Convoy" -> it.copy(nation = "France")
                it.order.firstOrNull() == "wal" -> it.copy(order = listOf("wal", "Move", "nwy"))
                else -> it
            }
        })
        assertTrue(!plain.moves.single { it.from == "wal" }.via.isNullOrEmpty())
        fun filtered(report: PhaseReportDto) = ResultsView.of(
            TurnResultsModel.from(listOf(report), "England", classical), listOf(report), before, "England",
        ).copy(filter = ResultsFilter.Power("England"))
        val sailed = filtered(plain)
        assertTrue(sailed.copy(filter = ResultsFilter.All).marks.any { it.order.getOrNull(1) == "Convoy" })
        assertTrue(sailed.marks.none { it.order.getOrNull(1) == "Convoy" })
        val army = listOf("wal", "Move", "nwy")
        assertTrue(sailed.marks.single { it.order == army }.sailed)
        assertTrue(sailed.copy(filter = ResultsFilter.Mine).marks.single { it.order == army }.sailed)
        val unused = plain.copy(moves = plain.moves.map { if (it.from == "wal") it.copy(via = null) else it })
        assertFalse(filtered(unused).marks.single { it.order == army }.sailed)
        assertFalse(filtered(unused).copy(filter = ResultsFilter.All).marks.single { it.order == army }.sailed)
    }
}
