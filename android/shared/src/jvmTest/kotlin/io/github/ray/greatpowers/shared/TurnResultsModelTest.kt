package io.github.ray.greatpowers.shared

import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.AdvanceDto
import io.github.ray.greatpowers.shared.model.DislodgedReportDto
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.PhaseReportDto
import io.github.ray.greatpowers.shared.model.ReportOrderDto
import io.github.ray.greatpowers.shared.model.RetreatDto
import io.github.ray.greatpowers.shared.model.ScChangeDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.testing.Fixtures
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.ui.TurnResultsModel
import io.github.ray.greatpowers.shared.ui.TurnResultsModel.Fate
import io.github.ray.greatpowers.shared.ui.resultFocus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The results panel's pure model (architecture §4.6, VAL-RES-002…004, 011) against the real
 * core's Advance outputs of the scenario fixtures.
 */
class TurnResultsModelTest {
    private val classical = listOf("Austria", "England", "France", "Germany", "Italy", "Russia", "Turkey")

    private fun advance(json: String): AdvanceDto = CoreJson.decodeFromString(AdvanceDto.serializer(), json)

    private fun phase(season: String, type: String, year: Int = 1901) = PhaseDto(year, season, type)

    private fun report(
        phase: PhaseDto,
        orders: List<ReportOrderDto> = emptyList(),
        dislodged: List<DislodgedReportDto> = emptyList(),
        retreats: List<RetreatDto> = emptyList(),
        disbanded: List<UnitDto> = emptyList(),
        built: List<UnitDto> = emptyList(),
        scChanges: List<ScChangeDto> = emptyList(),
    ) = PhaseReportDto(phase, orders, emptyList(), emptyList(), dislodged, retreats, disbanded, built, scChanges, emptyMap())

    // VAL-RES-004: a Fall turn that resolves Movement, Retreat and Adjustment has three titled parts.
    @Test
    fun fallTurnWithThreePhasesHasThreePartsInOrder() {
        val adv = advance(Scenarios.advance("f-multi"))
        val m = TurnResultsModel.from(adv.phases, "England", classical)
        assertEquals(listOf("Movement", "Retreat", "Adjustment"), m.phases.map { it.type })
        assertEquals(adv.phases.map { it.phase }, m.phases)

        val movement = m.parts[0]
        assertEquals(listOf("England", "Austria", "France", "Germany", "Italy", "Russia", "Turkey"), movement.blocks.map { it.nation })
        assertEquals(adv.phases[0].orders.filter { it.nation == "England" }, movement.blocks[0].orders)
        // Every order of the report is in exactly one block.
        assertEquals(adv.phases[0].orders.toSet(), movement.blocks.flatMap { it.orders }.toSet())
        assertEquals(adv.phases[0].orders.size, movement.blocks.sumOf { it.orders.size })
        // Germany's army in Denmark had no retreat: dislodged by Sweden and disbanded.
        assertEquals(listOf(TurnResultsModel.Dislodged(adv.phases[0].dislodged.single(), Fate.Disbanded)), movement.dislodged)
        assertEquals(emptyList(), movement.centres)
        assertEquals(emptyList(), movement.built)
        assertEquals(emptyList(), movement.disbanded, "a Movement disband is the dislodged unit's fate, not an Adjustment line")

        val retreat = m.parts[1]
        assertEquals(emptyList(), retreat.blocks)
        assertEquals(adv.phases[1].scChanges, retreat.centres)
        assertEquals(listOf("den" to "", "kie" to "Germany", "spa" to ""), retreat.centres.map { it.province to it.from })

        val adjustment = m.parts[2]
        assertEquals(listOf("France", "Germany"), adjustment.blocks.map { it.nation }, "core order, not report order")
        assertEquals(adv.phases[2].built, adjustment.built)
        assertEquals(emptyList(), adjustment.dislodged)
    }

    // VAL-RES-002: the player's orders equal the report, with a success, a bounce and a cut support.
    @Test
    fun playerOrdersEqualTheReportWithEveryOutcome() {
        val adv = advance(Scenarios.advance("f-support-cut"))
        val m = TurnResultsModel.from(adv.phases, "England", classical)
        // The empty Spring Retreat has no part.
        assertEquals(listOf(phase("Spring", "Movement")), m.phases)
        val mine = m.parts.single().blocks.first()
        assertEquals("England", mine.nation)
        assertEquals(adv.phases[0].orders.filter { it.nation == "England" }, mine.orders)
        assertEquals(setOf("bounce", "supportCut"), mine.orders.map { it.result }.toSet())
        val all = m.parts.single().blocks.flatMap { b -> b.orders.map { it.result } }.toSet()
        assertTrue("success" in all && "bounce" in all && "supportCut" in all, "kinds: $all")
    }

    // VAL-RES-003: the other powers follow the player in the core's order; a power with no orders has no block.
    @Test
    fun otherPowersFollowInCoreOrderAndSilentPowersHaveNoBlock() {
        val p = phase("Spring", "Movement")
        val orders = listOf(
            ReportOrderDto("Turkey", listOf("ank", "Hold"), "success"),
            ReportOrderDto("Austria", listOf("bud", "Hold"), "success"),
            ReportOrderDto("Russia", listOf("mos", "Hold"), "success"),
            ReportOrderDto("Russia", listOf("war", "Move", "gal"), "bounce"),
        )
        val m = TurnResultsModel.from(listOf(report(p, orders)), "Russia", classical)
        assertEquals(listOf("Russia", "Austria", "Turkey"), m.parts.single().blocks.map { it.nation })
        assertEquals(orders.filter { it.nation == "Russia" }, m.parts.single().blocks[0].orders)
        // A bots-only game: no player block first; an unknown power comes last.
        val bots = TurnResultsModel.from(listOf(report(p, orders + ReportOrderDto("Atlantis", listOf("atl", "Hold"), "success"))), "", classical)
        assertEquals(listOf("Austria", "Russia", "Turkey", "Atlantis"), bots.parts.single().blocks.map { it.nation })
    }

    // VAL-RES-004 / 011: a dislodged unit names its attacker and where it retreated, or that it waits for the player.
    @Test
    fun dislodgedFateFollowsTheRetreatPhaseOfTheSameAdvance() {
        val unit = DislodgedReportDto("hol", "England", "Army", "ruh")
        val movement = report(phase("Fall", "Movement"), listOf(ReportOrderDto("England", listOf("hol", "Hold"), "dislodged")), dislodged = listOf(unit))
        // The Advance stopped at the player's Retreat phase.
        assertEquals(Fate.Pending, TurnResultsModel.from(listOf(movement), "England", classical).parts.single().dislodged.single().fate)
        // A bot's retreat resolved in the same Advance.
        val retreated = report(phase("Fall", "Retreat"), listOf(ReportOrderDto("England", listOf("hol", "Move", "bel"), "success")), retreats = listOf(RetreatDto("hol", "bel")))
        val m = TurnResultsModel.from(listOf(movement, retreated), "England", classical)
        assertEquals(Fate.Retreated("bel"), m.parts[0].dislodged.single().fate)
        assertEquals(listOf("hol", "ruh", "bel"), resultFocus(m.parts[0].dislodged.single()))
        // The retreat line is an order of the Retreat part.
        assertEquals(listOf(listOf("hol", "Move", "bel")), m.parts[1].blocks.single().orders.map { it.order })
        val disbanded = report(phase("Fall", "Retreat"), listOf(ReportOrderDto("England", listOf("hol", "Disband"), "success")), disbanded = listOf(UnitDto("hol", "England", "Army")))
        assertEquals(Fate.Disbanded, TurnResultsModel.from(listOf(movement, disbanded), "England", classical).parts[0].dislodged.single().fate)
        // The real core's Retreat answer of F-RETREAT: the player's retreat and the centre changes.
        val bel = advance(Scenarios.moves("f-retreat").first { it.key == "retreat-bel" }.advance)
        val r = TurnResultsModel.from(bel.phases, "England", classical)
        assertEquals("Retreat", r.parts.first().phase.type)
        assertEquals(listOf(listOf("hol", "Move", "bel")), r.parts.first().blocks.first().orders.map { it.order })
        assertEquals(bel.phases.flatMap { it.scChanges }, r.parts.flatMap { it.centres })
    }

    // VAL-RES-004: builds and Adjustment disbands; nothing of the kind, nothing shown.
    @Test
    fun adjustmentListsBuildsAndDisbands() {
        val adj = report(
            phase("Winter", "Adjustment"),
            listOf(ReportOrderDto("England", listOf("lon", "Build", "Fleet"), "success"), ReportOrderDto("France", listOf("par", "Disband"), "success")),
            built = listOf(UnitDto("lon", "England", "Fleet")),
            disbanded = listOf(UnitDto("par", "France", "Army")),
        )
        val part = TurnResultsModel.from(listOf(adj), "England", classical).parts.single()
        assertEquals(listOf(UnitDto("lon", "England", "Fleet")), part.built)
        assertEquals(listOf(UnitDto("par", "France", "Army")), part.disbanded)
        assertEquals(emptyList(), part.centres)
        assertEquals(emptyList(), part.dislodged)
    }

    // A Fall Retreat phase nobody retreated in carries only the turn's centre changes: its part says so.
    @Test
    fun retreatPhaseWithOnlyCentreChangesIsACentresPart() {
        val adv = advance(Scenarios.advance("f-multi"))
        val m = TurnResultsModel.from(adv.phases, "England", classical)
        assertEquals(listOf(false, true, false), m.parts.map { it.centresOnly })
        // A retreat order makes it a Retreat part again, with the centre changes as one of its lists.
        val bel = advance(Scenarios.moves("f-retreat").first { it.key == "retreat-bel" }.advance)
        val r = TurnResultsModel.from(bel.phases, "England", classical).parts.first()
        assertTrue(r.centres.isNotEmpty())
        assertEquals(false, r.centresOnly)
        // Centre changes of another phase type keep the phase's own title.
        val movement = report(phase("Fall", "Movement"), scChanges = listOf(ScChangeDto("bel", "", "England")))
        val retreat = report(phase("Fall", "Retreat"), scChanges = listOf(ScChangeDto("hol", "", "England")))
        val both = TurnResultsModel.from(listOf(movement, retreat), "England", classical)
        assertEquals(listOf(false, true), both.parts.map { it.centresOnly })
        // A dislodged unit left without an order is disbanded in the Retreat phase: that is a retreat outcome, so the part stays a Retreat.
        val lost = report(phase("Fall", "Retreat"), disbanded = listOf(UnitDto("hol", "England", "Army")), scChanges = listOf(ScChangeDto("hol", "", "Germany")))
        assertEquals(listOf(false), TurnResultsModel.from(listOf(lost), "England", classical).parts.map { it.centresOnly })
        val moved = report(phase("Fall", "Retreat"), retreats = listOf(RetreatDto("hol", "bel")), scChanges = listOf(ScChangeDto("bel", "", "England")))
        assertEquals(listOf(false), TurnResultsModel.from(listOf(moved), "England", classical).parts.map { it.centresOnly })
        // An all-empty Retreat is not a centres part.
        assertEquals(listOf(false), TurnResultsModel.from(listOf(report(phase("Fall", "Retreat"))), "England", classical).parts.map { it.centresOnly })
    }

    // A dislodged unit disbanded in its own Retreat turn has a line: with no order it would vanish silently.
    @Test
    fun retreatTurnListsTheDislodgedUnitsItDisbanded() {
        val holArmy = UnitDto("hol", "England", "Army")
        val ordered = Json.parseToJsonElement(Scenarios.read("f-retreat.advance-disband.json")).jsonObject.getValue("advance").toString()
        val withOrder = advance(ordered).phases
        // The core's answer when the player gives the dislodged unit no order: the same disband, no order line.
        val noOrder = withOrder.map { it.copy(orders = emptyList()) }
        val lost = TurnResultsModel.from(noOrder, "England", classical).parts.single()
        assertEquals(listOf(holArmy), lost.disbanded)
        assertEquals(emptyList(), lost.blocks)
        // A Disband order already reads "Disband — succeeded": no second line.
        val disband = TurnResultsModel.from(withOrder, "England", classical).parts.single()
        assertEquals(listOf(listOf("hol", "Disband")), disband.blocks.single().orders.map { it.order })
        assertEquals(emptyList(), disband.disbanded)
        // A retreat that bounced reads "bounced": the disband that followed gets its line.
        val bounced = report(
            phase("Fall", "Retreat"),
            listOf(ReportOrderDto("England", listOf("hol", "Move", "bel"), "bounce")),
            disbanded = listOf(holArmy),
        )
        assertEquals(listOf(holArmy), TurnResultsModel.from(listOf(bounced), "England", classical).parts.single().disbanded)
        // Dislodged and disbanded in one Advance: the Movement part's dislodged line already says so.
        val movement = report(
            phase("Fall", "Movement"),
            listOf(ReportOrderDto("England", listOf("hol", "Hold"), "dislodged")),
            dislodged = listOf(DislodgedReportDto("hol", "England", "Army", "ruh")),
        )
        val both = TurnResultsModel.from(listOf(movement) + noOrder, "England", classical)
        assertEquals(Fate.Disbanded, both.parts[0].dislodged.single().fate)
        assertEquals(emptyList(), both.parts[1].disbanded)
    }

    /** A turn where nothing at all happened still names its phases. */
    @Test
    fun allEmptyPhasesKeepTheirParts() {
        val m = TurnResultsModel.from(listOf(report(phase("Fall", "Retreat")), report(phase("Winter", "Adjustment"))), "England", classical)
        assertEquals(listOf("Retreat", "Adjustment"), m.phases.map { it.type })
        assertTrue(m.parts.all { it.isEmpty })
    }

    // VAL-RES-006: a line shows its own province, and a move's destination.
    @Test
    fun focusOfOrderLines() {
        assertEquals(listOf("lon"), resultFocus(listOf("lon", "Hold")))
        assertEquals(listOf("lon", "nth"), resultFocus(listOf("lon", "Move", "nth")))
        assertEquals(listOf("stp", "bot"), resultFocus(listOf("stp/sc", "Move", "bot")))
        assertEquals(listOf("lvp", "nwy"), resultFocus(listOf("lvp", "MoveViaConvoy", "nwy")))
        assertEquals(listOf("nth", "eng", "bel"), resultFocus(listOf("nth", "Support", "eng", "bel")))
        assertEquals(listOf("nap", "rom"), resultFocus(listOf("nap", "Support", "rom", "rom")))
        assertEquals(listOf("lon"), resultFocus(listOf("lon", "Build", "Fleet")))
        assertEquals(listOf("par"), resultFocus(listOf("par", "Disband")))
    }

    /** A convoy no army sailed through reads "not used", not "succeeded" (owner decision of 2026-11-30). */
    @Test
    fun convoyThatNoArmyUsedIsNotUsed() {
        val adv = advance(Scenarios.advance("f-convoy-sc"))
        val used = TurnResultsModel.from(adv.phases, "England", classical).parts.first().blocks.first()
        assertEquals(listOf("success", "success"), used.orders.filter { it.order[1] == "Convoy" }.map { it.result })
        val stayed = adv.phases.first().let { r -> r.copy(moves = r.moves.filterNot { it.from == "wal" }) }
        val unused = TurnResultsModel.from(listOf(stayed), "England", classical).parts.first().blocks.first()
        assertEquals(listOf("convoyUnused", "convoyUnused"), unused.orders.filter { it.order[1] == "Convoy" }.map { it.result })
    }

    /** The F1901 fixture of the scripted game has a failed convoy: every result kind of the fixtures maps. */
    @Test
    fun fixtureWithConvoyFailedKeepsAllOrders() {
        val adv = advance(Fixtures.read("advance_classical_england_f1901m.json"))
        val m = TurnResultsModel.from(adv.phases, "England", classical)
        val results = m.parts.flatMap { p -> p.blocks.flatMap { b -> b.orders.map { it.result } } }.toSet()
        assertTrue("convoyFailed" in results, "kinds: $results")
        assertEquals(adv.phases.sumOf { it.orders.size }, m.parts.sumOf { p -> p.blocks.sumOf { it.orders.size } })
    }
}
