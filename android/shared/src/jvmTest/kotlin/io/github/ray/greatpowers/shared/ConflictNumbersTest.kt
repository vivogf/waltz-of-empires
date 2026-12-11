package io.github.ray.greatpowers.shared

import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.AdvanceDto
import io.github.ray.greatpowers.shared.model.HoldStrengthDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.ui.ConflictNumbers
import io.github.ray.greatpowers.shared.ui.OrderNumbers
import io.github.ray.greatpowers.shared.ui.ResultsFilter
import io.github.ray.greatpowers.shared.ui.ResultsView
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.ui.TurnResultsModel
import io.github.ray.greatpowers.shared.ui.conflictNumbers
import io.github.ray.greatpowers.shared.ui.ResultsBoard
import io.github.ray.greatpowers.shared.ui.Board
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The numbers of a conflict card from the core's strength lists: the busy Fall 1904 (web game
 * gp-done03) resolved by the core, England the player.
 */
class ConflictNumbersTest {
    private val classical = listOf("Austria", "England", "France", "Germany", "Italy", "Russia", "Turkey")

    private val view: ResultsView by lazy {
        val root = Json.parseToJsonElement(ConflictNumbersTest::class.java.getResource("/results/busy-f1904.json")!!.readText()).jsonObject
        val before = CoreJson.decodeFromJsonElement(StateDto.serializer(), root.getValue("before"))
        val adv = CoreJson.decodeFromJsonElement(AdvanceDto.serializer(), root.getValue("advance"))
        ResultsView.of(TurnResultsModel.from(adv.phases, "England", classical), adv.phases, before, "England").copy(filter = ResultsFilter.Contested)
    }

    private fun at(province: String): ConflictNumbers = view.copy(conflict = view.conflicts.indexOfFirst { it.province == province }).shownNumbers!!

    @Test
    fun belgiumIsThreeToOneToOne() {
        val bel = at("bel")
        assertEquals(listOf("3", "1", "1"), bel.score)
        assertEquals(listOf(OrderNumbers.Strength(3, 3)), bel.orders["eng"])
        // Holland and Belgium moved into each other: a head-on battle, 1 against 1.
        assertEquals(listOf(OrderNumbers.HeadOn(1, 1)), bel.orders["hol"])
        assertEquals(listOf(OrderNumbers.HeadOn(1, 1)), bel.orders["bel"])
        assertEquals(listOf(OrderNumbers.Support("counted", null, null, emptyList())), bel.orders["bur"])
        assertEquals(listOf(OrderNumbers.Support("counted", null, null, emptyList())), bel.orders["ruh"])
    }

    @Test
    fun veniceIsTwoToTwo() {
        val ven = at("ven")
        assertEquals(listOf("2", "2"), ven.score)
        assertEquals(listOf(OrderNumbers.Strength(2, 2)), ven.orders["apu"])
        assertEquals(listOf(OrderNumbers.Strength(2, 2)), ven.orders["tyr"])
    }

    // Review fix: a unit that left the province still has a hold row (0); with no holder on the
    // card it must not add a number to the score.
    @Test
    fun aVacatedProvinceAddsNoHold() {
        val r = view.reports[0]
        val left = view.copy(reports = listOf(r.copy(holds = r.holds + HoldStrengthDto("ven", "Italy", 0))))
        val ven = left.copy(conflict = left.conflicts.indexOfFirst { it.province == "ven" }).shownNumbers!!
        assertEquals(listOf("2", "2"), ven.score)
        assertNull(ven.orders["ven"])
    }

    @Test
    fun hollandHeadOnFromTheOtherSide() {
        val hol = at("hol")
        assertEquals(listOf("1", "1"), hol.score)
        assertEquals(listOf(OrderNumbers.HeadOn(1, 1)), hol.orders["bel"])
        assertEquals(listOf(OrderNumbers.HeadOn(1, 1)), hol.orders["hol"])
    }

    @Test
    fun uncertainAndOldReportsHaveNoNumbers() {
        val r = view.reports[0]
        val paradox = view.copy(reports = listOf(r.copy(strengths = r.strengths.map { if (it.to == "bel") it.copy(uncertain = true) else it })))
        val c = paradox.copy(conflict = paradox.conflicts.indexOfFirst { it.province == "bel" })
        assertEquals(true, c.shownNumbers!!.uncertain)
        assertEquals(emptyList(), c.shownNumbers!!.score)
        val old = view.copy(reports = listOf(r.copy(strengths = emptyList(), holds = emptyList(), supports = emptyList())))
        assertNull(old.copy(conflict = old.conflicts.indexOfFirst { it.province == "bel" }.coerceAtLeast(0)).shownNumbers)
        // Not under «Спорные»: no card, no numbers.
        assertNull(view.copy(filter = ResultsFilter.All).shownNumbers)
        assertTrue(view.conflicts.isNotEmpty())
    }

    // Every conflict of every scenario Movement has numbers, one note per move into it, and its
    // score lists those moves and the holder's hold.
    @Test
    fun everyScenarioConflictHasNumbers() {
        var checked = 0
        val all = Scenarios.withAdvance.map { Triple(it, it, Scenarios.advance(it)) } +
            Scenarios.withMoves.flatMap { n -> Scenarios.moves(n).map { Triple("$n/${it.key}", n, it.advance) } }
        for ((name, scenario, json) in all) {
            val adv = CoreJson.decodeFromString(AdvanceDto.serializer(), json)
            val start = CoreJson.decodeFromJsonElement(StateDto.serializer(), Json.parseToJsonElement(Scenarios.read("$scenario.load.json")).jsonObject.getValue("state"))
            val boards = ResultsBoard.before(Board.of(start), adv.phases)
            for ((i, r) in adv.phases.withIndex()) {
                for (c in ResultsBoard.conflicts(r, boards[i])) {
                    val n = conflictNumbers(c, r)
                    println("$name ${c.province}: ${n?.score} ${n?.orders}")
                    assertTrue(n != null && !n.uncertain, "$name ${c.province}")
                    assertEquals(c.moves.size + (if (n.orders[c.province]?.any { it is OrderNumbers.Hold || it is OrderNumbers.HeadOn } == true) 1 else 0), n.score.size, "$name ${c.province}")
                    checked++
                }
            }
        }
        assertTrue(checked >= 5, "checked $checked")
        // Pinned: a cut support (f-support-cut) and a head-on battle won 2 : 1 (f-dislodge).
        val cut = CoreJson.decodeFromString(AdvanceDto.serializer(), Scenarios.advance("f-support-cut")).phases[0]
        val start = CoreJson.decodeFromJsonElement(StateDto.serializer(), Json.parseToJsonElement(Scenarios.read("f-support-cut.load.json")).jsonObject.getValue("state"))
        val bel = conflictNumbers(ResultsBoard.conflicts(cut, Board.of(start)).single { it.province == "bel" }, cut)!!
        assertEquals(listOf("1", "1"), bel.score)
        assertEquals(listOf(OrderNumbers.Support("cut", "hel", null, emptyList())), bel.orders["nth"])
        val dis = CoreJson.decodeFromString(AdvanceDto.serializer(), Scenarios.advance("f-dislodge")).phases[0]
        val start2 = CoreJson.decodeFromJsonElement(StateDto.serializer(), Json.parseToJsonElement(Scenarios.read("f-dislodge.load.json")).jsonObject.getValue("state"))
        val swe = conflictNumbers(ResultsBoard.conflicts(dis, Board.of(start2)).single { it.province == "swe" }, dis)!!
        assertEquals(listOf("1 (0)", "2"), swe.score)
        assertEquals(listOf(OrderNumbers.HeadOn(2, 1)), swe.orders["swe"])
    }
}
