package io.github.ray.greatpowers.shared

import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.AdvanceDto
import io.github.ray.greatpowers.shared.model.MoveDto
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.PhaseReportDto
import io.github.ray.greatpowers.shared.model.ReportOrderDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.testing.Fixtures
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.ui.Board
import io.github.ray.greatpowers.shared.ui.ResultsBoard
import io.github.ray.greatpowers.shared.ui.ResultsFilter
import io.github.ray.greatpowers.shared.ui.shownResult
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The board under the turn results, the filters and the conflicts (variant A of the turn results
 * on the map) against real core answers: the scenario fixtures and a whole bot game of the web
 * version (`results/web-classical-history.json`, the same core), whose Fall 1904 is the busy turn
 * of the mockup (34 orders).
 */
class ResultsBoardTest {
    private fun advance(json: String): AdvanceDto = CoreJson.decodeFromString(AdvanceDto.serializer(), json)

    private fun loadState(name: String): StateDto =
        CoreJson.decodeFromJsonElement(StateDto.serializer(), Json.parseToJsonElement(Scenarios.read("$name.load.json")).jsonObject.getValue("state"))

    /** Units sorted, so the comparison ignores the order of the lists. */
    private fun sorted(units: List<UnitDto>) = units.sortedWith(compareBy({ it.province }, { it.nation }, { it.type }))

    private fun assertBoard(expected: Board, actual: Board, what: String) {
        assertTrue(expected.units.isNotEmpty(), "$what: the core state has units")
        assertEquals(sorted(expected.units), sorted(actual.units), "$what: units")
        assertEquals(sorted(expected.dislodged), sorted(actual.dislodged), "$what: dislodged")
    }

    private val history: List<JsonObject> by lazy {
        val text = ResultsBoardTest::class.java.getResource("/results/web-classical-history.json")!!.readText()
        Json.parseToJsonElement(text).jsonObject.getValue("steps").jsonArray.map { it.jsonObject }
    }

    private fun webBoard(step: JsonObject): Board {
        val s = step.getValue("state").jsonObject
        val units = CoreJson.decodeFromJsonElement(ListSerializer(UnitDto.serializer()), s.getValue("units"))
        val dislodged = s.getValue("dislodged").jsonArray.map { d ->
            val o = d.jsonObject
            UnitDto(o.getValue("province").jsonPrimitive.content, o.getValue("nation").jsonPrimitive.content, o.getValue("type").jsonPrimitive.content)
        }
        return Board(units, dislodged)
    }

    private fun webPhases(step: JsonObject): List<PhaseReportDto> =
        CoreJson.decodeFromJsonElement(ListSerializer(PhaseReportDto.serializer()), step.getValue("phases"))

    private fun webCentres(step: JsonObject): Map<String, String> =
        CoreJson.decodeFromJsonElement(MapSerializer(String.serializer(), String.serializer()), step.getValue("state").jsonObject.getValue("supplyCenters"))

    /** Fall 1904 Movement of the web game: the board before it, its report, the centres before it. */
    private val busy by lazy {
        val i = history.indexOfFirst { s -> webPhases(s).any { it.phase == PhaseDto(1904, "Fall", "Movement") } }
        Triple(webBoard(history[i - 1]), webPhases(history[i]).single(), webCentres(history[i - 1]))
    }

    // The board after the last phase of every Advance of the scenarios equals the core's new state.
    @Test
    fun replayOfEveryScenarioAdvanceEndsOnTheCoreState() {
        var checked = 0
        for (name in Scenarios.withAdvance) {
            val adv = advance(Scenarios.advance(name))
            assertBoard(Board.of(adv.state), ResultsBoard.after(Board.of(loadState(name)), adv.phases), name)
            checked++
        }
        for (name in Scenarios.withMoves) for (move in Scenarios.moves(name)) {
            val adv = advance(move.advance)
            assertBoard(Board.of(adv.state), ResultsBoard.after(Board.of(loadState(name)), adv.phases), "$name/${move.key}")
            checked++
        }
        assertTrue(checked >= 20, "checked $checked Advances")
    }

    // A whole bot game: every step from the previous state, then the busy Fall 1904 as one Advance
    // of three phases (Movement, Retreat, Adjustment), the way the app resolves it.
    @Test
    fun replayOfAWholeBotGameEndsOnTheCoreStateAtEveryStep() {
        var start = Board(
            CoreJson.decodeFromJsonElement(ListSerializer(UnitDto.serializer()), initialUnits()),
            emptyList(),
        )
        history.forEachIndexed { i, step ->
            val after = ResultsBoard.after(start, webPhases(step))
            assertBoard(webBoard(step), after, "step $i")
            start = after
        }
        val i = history.indexOfFirst { s -> webPhases(s).any { it.phase == PhaseDto(1904, "Fall", "Movement") } }
        val phases = (i..i + 2).flatMap { webPhases(history[it]) }
        assertEquals(listOf("Movement", "Retreat", "Adjustment"), phases.map { it.phase.type })
        val boards = ResultsBoard.before(webBoard(history[i - 1]), phases)
        assertEquals(3, boards.size)
        assertBoard(webBoard(history[i]), boards[1], "before the Fall 1904 Retreat")
        assertBoard(webBoard(history[i + 1]), boards[2], "before the Fall 1904 Adjustment")
        assertBoard(webBoard(history[i + 2]), ResultsBoard.after(webBoard(history[i - 1]), phases), "after Fall 1904")
    }

    private fun resource(path: String): String = ResultsBoardTest::class.java.getResource(path)!!.readText()

    private fun initialUnits() =
        resource("/results/web-classical-history.json")
            .let { Json.parseToJsonElement(it).jsonObject.getValue("initial").jsonObject.getValue("units") }

    // Belgium: France eng→bel (3) beats Germany hol→bel (1) and dislodges the English fleet in bel, whose bel→hol met hol→bel head on.
    @Test
    fun belgiumIsAThreeWayConflictWithAHeadOnMove() {
        val (board, report) = busy
        val bel = ResultsBoard.conflicts(report, board).single { it.province == "bel" }
        assertEquals(listOf(listOf("eng", "Move", "bel") to "success", listOf("hol", "Move", "bel") to "bounce"), bel.moves.map { it.order to it.result })
        assertEquals(UnitDto("bel", "England", "Fleet"), bel.holder)
        assertEquals(listOf("bel", "Move", "hol"), bel.holderOrder?.order)
        assertEquals("hol", bel.headOn)
        // The two supports of the French move.
        assertEquals(listOf("bur", "ruh"), bel.supports.map { it.order[0] })
        assertTrue(bel.contested)
    }

    // Venice: Italy apu→ven and Austria tyr→ven, each with one support, bounce off each other (2 : 2).
    @Test
    fun veniceIsAStandoffOfTwoSupportedMoves() {
        val (board, report) = busy
        val ven = ResultsBoard.conflicts(report, board).single { it.province == "ven" }
        assertEquals(setOf("apu", "tyr"), ven.moves.map { it.order[0] }.toSet())
        assertTrue(ven.moves.all { it.result == "bounce" })
        assertEquals(null, ven.holder)
        assertEquals(null, ven.headOn)
        assertEquals(setOf("rom", "tri"), ven.supports.map { it.order[0] }.toSet())
    }

    // Norway: the player's own army in nwy failed to leave, so the player's own move into nwy bounced.
    @Test
    fun ownUnitThatStayedBlocksOwnMove() {
        val (board, report) = busy
        val nwy = ResultsBoard.conflicts(report, board).single { it.province == "nwy" }
        assertEquals(listOf("nth"), nwy.moves.map { it.order[0] })
        assertEquals("England", nwy.holder?.nation)
        assertEquals(null, nwy.headOn)
        assertTrue(nwy.contested)
        // An uncontested move into an empty province is no conflict worth a card.
        val quiet = ResultsBoard.conflicts(report, board).filter { !it.contested }
        assertTrue(quiet.all { it.moves.size == 1 && it.holder == null && it.moves.single().result == "success" }, "$quiet")
    }

    // «Мои»: the player's orders and every order that names a province of the player's units or centres.
    @Test
    fun filters() {
        val (board, report, centres) = busy
        val mine = ResultsBoard.shown(report, board, centres, "England", ResultsFilter.Mine).map { it.order }
        val england = report.orders.filter { it.nation == "England" }.map { it.order }
        assertTrue(mine.containsAll(england))
        assertTrue(listOf("eng", "Move", "bel") in mine, "a French move into the English army's province")
        assertTrue(listOf("apu", "Move", "ven") !in mine, "Venice touches nothing English")
        assertTrue(mine.size < report.orders.size)
        assertEquals(report.orders, ResultsBoard.shown(report, board, centres, "England", ResultsFilter.All))
        assertEquals(report.orders.filter { it.nation == "Italy" }, ResultsBoard.shown(report, board, centres, "England", ResultsFilter.Power("Italy")))
        // A bots-only game has no own orders: «Мои» shows everything.
        assertEquals(report.orders, ResultsBoard.shown(report, board, centres, "", ResultsFilter.Mine))
        // «Спорные»: the orders of the contested conflicts, Venice's among them, quiet moves not.
        val contested = ResultsBoard.shown(report, board, centres, "England", ResultsFilter.Contested).map { it.order }
        assertTrue(listOf("apu", "Move", "ven") in contested && listOf("rom", "Support", "apu", "ven") in contested, "$contested")
        val quiet = ResultsBoard.conflicts(report, board).filter { !it.contested }.flatMap { it.moves }.map { it.order }
        assertTrue(quiet.isNotEmpty() && quiet.none { it in contested })
    }

    // Two armies that swap by sea are no head-on battle, even when neither convoy goes through:
    // the real core's answer (England lon→bel with nth convoying, France bel→lon with no convoy).
    @Test
    fun aSwapBySeaIsNoHeadOnBattle() {
        val step = Json.parseToJsonElement(resource("/results/convoy-swap.json")).jsonObject
        val before = CoreJson.decodeFromJsonElement(StateDto.serializer(), step.getValue("before"))
        val report = CoreJson.decodeFromJsonElement(AdvanceDto.serializer(), step.getValue("advance")).phases.first()
        val conflicts = ResultsBoard.conflicts(report, Board.of(before)).associateBy { it.province }
        assertEquals("bounce", conflicts.getValue("bel").moves.single().result)
        assertEquals("convoyFailed", conflicts.getValue("lon").moves.single().result)
        assertEquals(null, conflicts.getValue("bel").headOn)
        assertEquals(null, conflicts.getValue("lon").headOn)
        // The same two moves by land are a head-on battle.
        val land = report.copy(orders = report.orders.filter { it.order[1] != "Convoy" }.map { if (it.result == "convoyFailed") it.copy(result = "bounce") else it })
        assertEquals("lon", ResultsBoard.conflicts(land, Board.of(before)).single { it.province == "bel" }.headOn)
    }

    // A support to hold the unit that stands in the province belongs to that province's conflict.
    @Test
    fun aHoldSupportOfTheHolderIsPartOfTheConflict() {
        val report = PhaseReportDto(
            PhaseDto(1901, "Spring", "Movement"),
            listOf(
                ReportOrderDto("Italy", listOf("ven", "Hold"), "success"),
                ReportOrderDto("Italy", listOf("rom", "Support", "ven", "ven"), "success"),
                ReportOrderDto("Austria", listOf("tri", "Move", "ven"), "bounce"),
                ReportOrderDto("Italy", listOf("nap", "Support", "rom", "rom"), "success"),
            ),
            emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyMap(),
        )
        val board = Board(listOf(UnitDto("ven", "Italy", "Army"), UnitDto("rom", "Italy", "Army"), UnitDto("tri", "Austria", "Army"), UnitDto("nap", "Italy", "Fleet")), emptyList())
        val ven = ResultsBoard.conflicts(report, board).single()
        assertEquals("ven", ven.province)
        assertEquals(listOf(listOf("rom", "Support", "ven", "ven")), ven.supports.map { it.order })
        // Once the holder has left, its hold support is no part of the province's conflict.
        val left = report.copy(
            orders = report.orders.map { if (it.order[0] == "ven") it.copy(order = listOf("ven", "Move", "pie")) else it },
            moves = listOf(MoveDto("ven", "pie", "Italy", "Army")),
        )
        assertEquals(emptyList(), ResultsBoard.conflicts(left, board).single { it.province == "ven" }.supports)
    }
    // A convoy order the army did not sail through reads "not used", not "succeeded" (owner decision 3).
    @Test
    fun convoyNotUsedWhenTheArmyDidNotSailThroughTheFleet() {
        val adv = advance(Scenarios.advance("f-convoy-sc"))
        val report = adv.phases.first()
        val convoys = report.orders.filter { it.order[1] == "Convoy" }
        assertEquals(listOf("success", "success"), convoys.map { shownResult(it, report) }, "both fleets carried wal→nwy")
        // The same convoys when the army went by land or stayed: no move with these fleets in `via`.
        val noMove = report.copy(moves = report.moves.filterNot { it.from == "wal" })
        assertEquals(listOf("convoyUnused", "convoyUnused"), convoys.map { shownResult(it, noMove) })
        // A convoyed army that bounced is in no `moves` (they list successful moves only): the
        // fleets did carry it, so they keep the core's word.
        val bounced = noMove.copy(orders = noMove.orders.map { if (it.order[0] == "wal") it.copy(result = "bounce") else it })
        assertEquals(listOf("success", "success"), convoys.map { shownResult(it, bounced) })
        // An army whose convoy found no route (engine audit C3, t2-self-convoy): not used.
        val noRoute = noMove.copy(orders = noMove.orders.map { if (it.order[0] == "wal") it.copy(result = "convoyFailed") else it })
        assertEquals(listOf("convoyUnused", "convoyUnused"), convoys.map { shownResult(it, noRoute) })
        val byOther = report.copy(moves = report.moves.map { if (it.from == "wal") it.copy(via = listOf("eng")) else it })
        assertEquals(listOf("success", "convoyUnused"), convoys.map { shownResult(it, byOther) })
        // Other results and other orders keep the core's word.
        val failed = ReportOrderDto("England", listOf("nth", "Convoy", "wal", "nwy"), "dislodged")
        assertEquals("dislodged", shownResult(failed, noMove))
        val move = ReportOrderDto("England", listOf("wal", "MoveViaConvoy", "nwy"), "success")
        assertEquals("success", shownResult(move, report))
        // The scripted game's F1901 fixture keeps every result the core gave.
        val f1901 = advance(Fixtures.read("advance_classical_england_f1901m.json")).phases.first()
        f1901.orders.filter { it.order[1] != "Convoy" }.forEach { assertEquals(it.result, shownResult(it, f1901)) }
        assertEquals(MoveDto("wal", "nwy", "England", "Army", listOf("eng", "nth")), report.moves.single { it.from == "wal" })
    }
}
