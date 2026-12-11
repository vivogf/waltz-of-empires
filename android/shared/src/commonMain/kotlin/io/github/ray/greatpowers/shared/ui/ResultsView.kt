package io.github.ray.greatpowers.shared.ui

import io.github.ray.greatpowers.shared.model.DislodgedDto
import io.github.ray.greatpowers.shared.model.MoveStrengthDto
import io.github.ray.greatpowers.shared.model.NotCutDto
import io.github.ray.greatpowers.shared.model.PhaseReportDto
import io.github.ray.greatpowers.shared.model.ReportOrderDto
import io.github.ray.greatpowers.shared.model.ScChangeDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.orders.baseOf

/**
 * One order drawn by the turn results on the map: its tokens, its power, the result shown
 * ([shownResult]) and whether it is the player's.
 */
data class ResultMark(val order: List<String>, val nation: String, val result: String, val own: Boolean) {
    val failed: Boolean get() = result != "success" && result != "convoyUnused"
}

/**
 * What the map shows while the turn results are open (variant A, step 1): the parts of [model]
 * (one per resolved phase shown), the [reports] of the Advance, the [boards] before each report,
 * the supply centres before the Advance ([centres]) and the player ([human]); the chosen [part],
 * [filter] and, under «Спорные», the shown [conflict]. Pure: every derived value is computed here.
 */
data class ResultsView(
    val model: TurnResultsModel,
    val reports: List<PhaseReportDto>,
    val boards: List<Board>,
    val centres: Map<String, String>,
    val human: String,
    /** Where the attackers of the units dislodged before the Advance came from, by province. */
    val startAttackers: Map<String, String> = emptyMap(),
    val part: Int = 0,
    val filter: ResultsFilter = ResultsFilter.All,
    val conflict: Int = 0,
    /**
     * Which turn of the game's history this is ([io.github.ray.greatpowers.shared.model.ReplayDto]),
     * of [turns]; null while not known yet (the results of the Advance that just ran).
     */
    val turn: Int? = null,
    val turns: Int = 0,
    /**
     * The core could not rebuild this turn's board (the recorded history no longer replays): the
     * [boards] are empty and the strip lists the recorded orders instead of drawing them.
     */
    val diverged: Boolean = false,
    /** Some turn came before this one; for the results of the last Advance, known from its board. */
    val earlier: Boolean = true,
) {
    /** The newest turn: the results of the last Advance. */
    val latest: Boolean get() = turn == null || turn == turns - 1

    /** ◀ leads somewhere: an earlier part of this turn, or an earlier turn. */
    val hasPrevious: Boolean get() = part > 0 || (if (turn == null) earlier else turn > 0)

    /** ▶ leads somewhere: a later part of this turn, or a later turn. */
    val hasNext: Boolean get() = part < model.parts.lastIndex || (turn != null && turn < turns - 1)
    private val index: Int = reports.indexOfFirst { it.phase == model.parts[part].phase }.coerceAtLeast(0)

    /** The report of the chosen part and the board its orders were given on. */
    val report: PhaseReportDto get() = reports[index]
    val board: Board get() = boards[index]


    /**
     * The board after the chosen part: where the map shows the units, so they stay where the turn
     * left them (for the last part, where the game stands now). The orders still read [board],
     * the one before, and their arrows start from the provinces the units left.
     */
    val after: Board by lazy { ResultsBoard.after(board, listOf(report)) }

    /**
     * The provinces whose unit waited, dislodged, when the chosen part began: a retreat order
     * starts beside its province, though the unit is no longer there on [after].
     */
    val retreatStarts: Set<String> get() = board.dislodged.mapTo(HashSet()) { it.province }

    /**
     * The contested conflicts of the chosen part, the player's first (those with an own order or
     * unit), then in the report's order. Empty outside a Movement phase.
     */
    val conflicts: List<Conflict> by lazy {
        if (diverged) return@lazy emptyList()
        val all = ResultsBoard.conflicts(report, board).filter { it.contested }
        all.sortedBy { c -> if (c.involves(human)) 0 else 1 }
    }

    private fun Conflict.involves(nation: String): Boolean =
        holder?.nation == nation || (moves + supports).any { it.nation == nation }

    /** The conflict shown under «Спорные», or null (another filter, or none in this phase). */
    val shownConflict: Conflict? get() = if (filter == ResultsFilter.Contested) conflicts.getOrNull(conflict) else null

    /** The numbers of [shownConflict] ([conflictNumbers]), or null. */
    val shownNumbers: ConflictNumbers? get() = shownConflict?.let { conflictNumbers(it, report) }

    /** On a [diverged] turn there is no board and so no conflict: «Спорные» lists like «Все». */
    private val listed: ResultsFilter get() = if (diverged && filter == ResultsFilter.Contested) ResultsFilter.All else filter

    /**
     * The orders drawn: under «Спорные» those of the shown conflict (none in a phase without
     * conflicts, as its card says), else those of [ResultsBoard.shown].
     */
    val orders: List<ReportOrderDto> by lazy {
        if (listed == ResultsFilter.Contested) {
            shownConflict?.let { c -> report.orders.filter { it in c.moves || it in c.supports || it == c.holderOrder } }.orEmpty()
        } else {
            ResultsBoard.shown(report, board, centresBefore, human, listed)
        }
    }

    val marks: List<ResultMark> by lazy { orders.map { ResultMark(it.order, it.nation, shownResult(it, report), it.nation == human) } }

    /**
     * The nodes (coast included, as on [board]) of the units dislodged in the chosen part that a
     * drawn order names.
     */
    val dislodged: Set<String> by lazy {
        val named = orders.flatMapTo(HashSet()) { resultFocus(it.order) }
        if (report.phase.type != "Movement") emptySet()
        else report.dislodged.map { baseOf(it.province) }.filter { it in named }
            .mapNotNullTo(HashSet()) { p -> board.units.firstOrNull { baseOf(it.province) == p }?.province }
    }

    /** The centre changes drawn: none under «Спорные», a power's own under its filter. */
    val centreChanges: List<ScChangeDto> get() = when (val f = listed) {
        ResultsFilter.Contested -> emptyList()
        is ResultsFilter.Power -> report.scChanges.filter { it.from == f.nation || it.to == f.nation }
        ResultsFilter.Mine -> if (human.isEmpty()) report.scChanges else report.scChanges.filter { it.from == human || it.to == human }
        ResultsFilter.All -> report.scChanges
    }

    /** The provinces the camera frames for this choice; empty when nothing is drawn. */
    val focus: List<String> get() =
        (orders.flatMap { resultFocus(it.order) } + centreChanges.map { baseOf(it.province) }).distinct()

    /**
     * The dislodged units on [after] as the map shows them: each beside the province its attacker
     * came from, as this part's report or the one before it says. After a Movement part the
     * attacker stands in that province and the dislodged unit waits beside it.
     */
    val retreating: List<DislodgedDto> get() {
        val earlier = reports.getOrNull(index - 1)?.dislodged?.associate { baseOf(it.province) to it.by } ?: startAttackers
        val by = earlier + report.dislodged.associate { baseOf(it.province) to it.by }
        return after.dislodged.map { DislodgedDto(it.province, it.nation, it.type, by[baseOf(it.province)].orEmpty()) }
    }

    /** The owners of the supply centres before the chosen part: [centres] with the earlier parts' changes. */
    val centresBefore: Map<String, String> get() =
        reports.take(index).flatMap { it.scChanges }.fold(centres) { m, c -> if (c.to.isEmpty()) m - c.province else m + (c.province to c.to) }

    /** The chosen part has no orders and no centre changes at all (not only none the filter keeps). */
    val phaseEmpty: Boolean get() = report.orders.isEmpty() && report.scChanges.isEmpty()

    /**
     * The view of part [part], at its first conflict; a power filter whose power gave no orders
     * there becomes «Все» (its dot is not shown in that part).
     */
    fun withPart(part: Int): ResultsView {
        val next = copy(part = part.coerceIn(0, model.parts.lastIndex), conflict = 0)
        val f = filter
        return if (f is ResultsFilter.Power && next.report.orders.none { it.nation == f.nation }) next.copy(filter = ResultsFilter.All) else next
    }

    /** The powers that gave orders in the chosen part, in the core's order, for the power filters. */
    fun powers(order: List<String>): List<String> {
        val present = report.orders.mapTo(LinkedHashSet()) { it.nation }
        return order.filter { it in present } + present.filter { it !in order }
    }

    companion object {
        /**
         * The view of the history turn [replay] for [human], power filters in [powerOrder]: its
         * first part, or with [atEnd] its last; null for a turn with no phases.
         */
        fun of(replay: io.github.ray.greatpowers.shared.model.ReplayDto, human: String, powerOrder: List<String>, atEnd: Boolean): ResultsView? {
            val phases = replay.phases
            if (phases.isEmpty()) return null
            val model = TurnResultsModel.from(phases, human, powerOrder)
            val before = replay.before
            val view = if (before != null && !replay.diverged) {
                of(model, phases, before, human)
            } else {
                ResultsView(model, phases, phases.map { Board(emptyList(), emptyList()) }, emptyMap(), human, diverged = true)
            }
            return view.copy(turn = replay.turn, turns = replay.turns).withPart(if (atEnd) model.parts.lastIndex else 0)
        }
        /**
         * The view of [phases] played from [before]: the first part, the filter «Все»; [earlier]:
         * a turn came before (false when [before] is the game's start).
         */
        fun of(model: TurnResultsModel, phases: List<PhaseReportDto>, before: StateDto, human: String, earlier: Boolean = true): ResultsView =
            ResultsView(
                model, phases, ResultsBoard.before(Board.of(before), phases), before.supplyCenters, human,
                before.dislodged.associate { it.province to it.attackerFrom }, earlier = earlier,
            )
    }
}

/** What the conflict card says about one order of a conflict, from the core's strength lists. */
sealed interface OrderNumbers {
    /** A move into the province: its [attack] on the unit there, [prevent] against other moves. */
    data class Strength(val attack: Int, val prevent: Int) : OrderNumbers

    /** Two units that moved into each other: [mine] is this move's attack, [theirs] the other's. */
    data class HeadOn(val mine: Int, val theirs: Int) : OrderNumbers

    /** The unit in the province held with strength [hold]. */
    data class Hold(val hold: Int) : OrderNumbers

    /** A support: `counted`, `cut`, `dislodged`, `notMatched` or `notCounted`, [by] the cutting unit. */
    data class Support(val result: String, val by: String?, val reason: String?, val notCutBy: List<NotCutDto>) : OrderNumbers
}

/**
 * The numbers of one conflict: the [score] ("3 : 1 : 1": the attacks into the province, highest
 * first, each with its strength against other moves in brackets when that differs, "0 (1)", then
 * the holder's hold, or its attack when it moved head-on into one of them) and per order source the [orders] notes (a holder that supported elsewhere
 * gets its hold and what became of its support). [uncertain] (a convoy
 * paradox): the numbers do not explain the outcome, so none are shown.
 */
data class ConflictNumbers(val score: List<String>, val orders: Map<String, List<OrderNumbers>>, val uncertain: Boolean = false)

/**
 * The numbers of [c] from [report]'s strength lists, or null when the report has none for it
 * (a report from before the core wrote them).
 */
fun conflictNumbers(c: Conflict, report: PhaseReportDto): ConflictNumbers? {
    val p = c.province
    val into = report.strengths.filter { baseOf(it.to) == p }
    val hold = report.holds.firstOrNull { baseOf(it.province) == p }?.takeIf { c.holder != null }
    if (into.isEmpty() && hold == null) return null
    if (into.any { it.uncertain } || hold?.uncertain == true) return ConflictNumbers(emptyList(), emptyMap(), uncertain = true)
    val notes = LinkedHashMap<String, MutableList<OrderNumbers>>()
    fun note(at: String, n: OrderNumbers) = notes.getOrPut(at) { mutableListOf() }.add(n)
    fun opposite(s: MoveStrengthDto) = report.strengths.firstOrNull { baseOf(it.from) == baseOf(s.to) && baseOf(it.to) == baseOf(s.from) }
    for (s in into) {
        val other = if (s.headOn) opposite(s) else null
        note(baseOf(s.from), if (other != null) OrderNumbers.HeadOn(s.attack, other.attack) else OrderNumbers.Strength(s.attack, s.prevent))
    }
    // The holder: its own head-on move out, else its hold.
    val out = report.strengths.firstOrNull { baseOf(it.from) == p && it.headOn }
    val back = out?.let(::opposite)
    val holder = when {
        out != null && back != null && baseOf(out.to) in notes.keys -> out.attack.also { note(p, OrderNumbers.HeadOn(out.attack, back.attack)) }
        hold != null -> hold.hold.also { note(p, OrderNumbers.Hold(hold.hold)) }
        else -> null
    }
    for (o in c.supports + listOfNotNull(c.holderOrder?.takeIf { it.order.getOrNull(1) == "Support" })) {
        val s = report.supports.firstOrNull { baseOf(it.at) == baseOf(o.order[0]) } ?: continue
        note(baseOf(o.order[0]), OrderNumbers.Support(s.result, s.by, s.reason, s.notCutBy))
    }
    val moves = into.sortedByDescending { it.attack }.map { if (it.attack == it.prevent) "${it.attack}" else "${it.attack} (${it.prevent})" }
    return ConflictNumbers(moves + listOfNotNull(holder?.toString()), notes)
}
