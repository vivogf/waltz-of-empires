package io.github.ray.greatpowers.shared.ui

import io.github.ray.greatpowers.shared.map.ResultFocus
import io.github.ray.greatpowers.shared.map.linkedResults
import io.github.ray.greatpowers.shared.map.resultTarget
import io.github.ray.greatpowers.shared.model.DislodgedDto
import io.github.ray.greatpowers.shared.model.MoveStrengthDto
import io.github.ray.greatpowers.shared.model.NotCutDto
import io.github.ray.greatpowers.shared.model.PhaseReportDto
import io.github.ray.greatpowers.shared.model.ReportOrderDto
import io.github.ray.greatpowers.shared.model.ScChangeDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.orders.baseOf

/**
 * One order drawn by the turn results on the map: its tokens, its power, the result shown
 * ([shownResult]) and whether it is the player's.
 */
data class ResultMark(
    val order: List<String>, val nation: String, val result: String, val own: Boolean,
    /** A plain Move can also have crossed by sea. The report lists its actual convoy route. */
    val sailed: Boolean = false,
) {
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
    /** The order the player picked (android.md §3), its place in [marks]; null: none. */
    val selected: Int? = null,
    /**
     * «До хода»: the map shows the board the chosen part began on, without the result lines. The
     * pick keeps its target's outline and name pills there, to compare the board with the pick.
     */
    val before: Boolean = false,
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

    /** Successful winter builds on the visible after-board, independent of the order filter. */
    val builtProvinces: Set<String>
        get() = if (before || diverged || report.phase.type != "Adjustment") emptySet()
        else report.built.mapTo(linkedSetOf()) { it.province }


    /**
     * The board after the chosen part: where the map shows the units, so they stay where the turn
     * left them (for the last part, where the game stands now). The orders still read [board],
     * the one before, and their arrows start from the provinces the units left.
     */
    val after: Board by lazy { ResultsBoard.after(board, listOf(report)) }

    /**
     * Provinces with a dislodged unit at the beginning of this part. These identify retreats
     * even after the retreating unit has left its disc and arrived at the destination.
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

    val marks: List<ResultMark> by lazy {
        // An allied convoy can be hidden by the selected filter. Read the unfiltered routes.
        val sailed = report.moves.filter { it.type == "Army" && !it.via.isNullOrEmpty() }
            .mapTo(HashSet()) { Triple(it.nation, baseOf(it.from), baseOf(it.to)) }
        orders.map { o ->
            val order = o.order
            val sailedMove = order.size >= 3 && (order[1] == "Move" || order[1] == "MoveViaConvoy") &&
                Triple(o.nation, baseOf(order[0]), baseOf(order[2])) in sailed
            ResultMark(order, o.nation, shownResult(o, report), o.nation == human, sailedMove)
        }
    }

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

    /**
     * The units disbanded or destroyed in the chosen part (a dislodged unit with no retreat, a
     * retreat-phase or winter disband), each on the node it stood on before the part: all of them
     * under «Все»; under «Мои» the player's and under a power's filter that power's, with or
     * without an order (the core disbands some with none); and those a drawn order names.
     */
    val destroyed: List<UnitDto> by lazy {
        val named = orders.flatMapTo(HashSet()) { resultFocus(it.order) }
        report.disbanded.filter { d ->
            baseOf(d.province) in named || when (val f = listed) {
                ResultsFilter.All -> true
                ResultsFilter.Mine -> human.isEmpty() || d.nation == human
                is ResultsFilter.Power -> d.nation == f.nation
                ResultsFilter.Contested -> false
            }
        }.map { d ->
            val p = baseOf(d.province)
            (board.units + board.dislodged).firstOrNull { baseOf(it.province) == p && it.nation == d.nation }?.let { d.copy(province = it.province) } ?: d
        }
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

    /** The picked order's mark, or null. */
    val selectedMark: ResultMark? get() = selected?.let { marks.getOrNull(it) }

    /**
     * What the map shows for the picked order ([ResultFocus]): it and the orders of the same move
     * ([linkedResults]), its unit's node and the province it aims at ([resultTarget]).
     */
    val selection: ResultFocus? get() {
        val i = selected ?: return null
        val m = marks.getOrNull(i) ?: return null
        return ResultFocus(i, linkedResults(marks, i), m.order[0], resultTarget(m.order))
    }

    /**
     * A tap on order [index] of [marks] (null: on no order): picks it, or drops the pick when it is
     * the picked one or [index] is null. Picking returns from «До хода» to the results.
     */
    fun tap(index: Int?): ResultsView =
        if (index == null || index == selected || index !in marks.indices) copy(selected = null) else copy(selected = index, before = false)

    /** Chooses a named row in the shown orders, keeping the same pick if that row was selected. */
    fun chooseOrder(index: Int): ResultsView =
        if (index in marks.indices) copy(selected = index, before = false) else this

    /**
     * ‹ ([step] -1) / › (1): the previous or next order in [marks], wrapping around; from no pick
     * › starts at the first and ‹ at the last. Returns from «До хода» to the results.
     */
    fun stepOrder(step: Int): ResultsView {
        val k = marks.size
        if (k == 0) return this
        val s = selected
        val next = if (s == null) (if (step > 0) 0 else k - 1) else ((s + step) % k + k) % k
        return chooseOrder(next)
    }

    /** The provinces the camera frames for the picked order: its unit, the unit it serves, its target. */
    val selectedFocus: List<String> get() = selectedMark?.let { resultFocus(it.order) }.orEmpty()

    /**
     * The units dislodged before the chosen part, waiting for its retreats, as «До хода» shows
     * them: beside their provinces, towards where their attackers came from.
     */
    val waiting: List<DislodgedDto> get() {
        val by = reports.getOrNull(index - 1)?.dislodged?.associate { baseOf(it.province) to it.by } ?: startAttackers
        return board.dislodged.map { DislodgedDto(it.province, it.nation, it.type, by[baseOf(it.province)].orEmpty()) }
    }

    /**
     * What the core's report says about the order at [index] of [marks], for the panel: the
     * numbers of the contested province it aims at ([conflictNumbers]: its score, this order's
     * strength or what became of its support, or that a convoy paradox decided it) and, when its
     * unit was dislodged, by whom. Empty when the report says nothing more than the result.
     */
    fun notes(index: Int): List<ResultNote> {
        val m = marks.getOrNull(index) ?: return emptyList()
        if (diverged || report.phase.type != "Movement") return emptyList()
        val out = ArrayList<ResultNote>()
        val target = resultTarget(m.order)
        val c = allConflicts.firstOrNull { it.province == target && it.contested }
        val numbers = c?.let { conflictNumbers(it, report) }
        if (c != null && numbers != null) {
            if (numbers.uncertain) {
                out += ResultNote.Uncertain
            } else {
                if (numbers.score.isNotEmpty()) out += ResultNote.Score(c.province, numbers.score)
                numbers.orders[baseOf(m.order[0])].orEmpty().forEach { out += ResultNote.Numbers(it) }
            }
        }
        // A support to an uncontested province still says what became of it, when it did not simply count.
        if (m.order.getOrNull(1) == "Support" && out.none { (it as? ResultNote.Numbers)?.numbers is OrderNumbers.Support }) {
            report.supports.firstOrNull { baseOf(it.at) == baseOf(m.order[0]) }?.let { sp ->
                if (sp.result != "counted" || sp.notCutBy.isNotEmpty()) out += ResultNote.Numbers(OrderNumbers.Support(sp.result, sp.by, sp.reason, sp.notCutBy))
            }
        }
        // A support's own numbers already name the unit that dislodged its supporter.
        val said = out.any { (it as? ResultNote.Numbers)?.numbers.let { n -> n is OrderNumbers.Support && n.result == "dislodged" } }
        report.dislodged.firstOrNull { baseOf(it.province) == baseOf(m.order[0]) }?.let { d ->
            if (d.by.isNotEmpty() && !said) out += ResultNote.DislodgedBy(d.by)
        }
        return out
    }

    private val allConflicts: List<Conflict> by lazy { if (diverged) emptyList() else ResultsBoard.conflicts(report, board) }

    /** The chosen part has no orders and no centre changes at all (not only none the filter keeps). */
    val phaseEmpty: Boolean get() = report.orders.isEmpty() && report.scChanges.isEmpty()

    /**
     * The orders [filter] keeps, «Спорные» from its first conflict. The picked order stays picked
     * when the filter still shows it (found again by its order and nation), else the pick drops.
     * «Спорные» always drops it, so its conflict card and ‹ › for the conflicts show.
     * The map shows the turn again: «До хода» has its chip only in the order card, which the
     * conflict card and the filter notes replace.
     */
    fun withFilter(filter: ResultsFilter): ResultsView {
        val next = copy(filter = filter, conflict = 0, selected = null, before = false)
        if (filter == ResultsFilter.Contested) return next
        val m = selectedMark ?: return next
        val i = next.marks.indexOfFirst { it.order == m.order && it.nation == m.nation }
        return if (i < 0) next else next.copy(selected = i)
    }

    /**
     * The view of part [part], at its first conflict; a power filter whose power gave no orders
     * there becomes «Все» (its dot is not shown in that part).
     */
    fun withPart(part: Int): ResultsView {
        val next = copy(part = part.coerceIn(0, model.parts.lastIndex), conflict = 0, selected = null, before = false)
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

/** One thing the results panel says about a picked order ([ResultsView.notes]). */
sealed interface ResultNote {
    /** The contested [province] the order aims at and its [score] ([ConflictNumbers.score]). */
    data class Score(val province: String, val score: List<String>) : ResultNote

    /** This order's own numbers in that conflict. */
    data class Numbers(val numbers: OrderNumbers) : ResultNote

    /** The order's unit was dislodged by the unit from [by]. */
    data class DislodgedBy(val by: String) : ResultNote

    /** A convoy paradox decided the conflict: no numbers explain it. */
    data object Uncertain : ResultNote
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
