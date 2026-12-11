package io.github.ray.greatpowers.shared.ui

import io.github.ray.greatpowers.shared.model.PhaseReportDto
import io.github.ray.greatpowers.shared.model.ReportOrderDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.orders.baseOf

/**
 * The units at one moment of a turn: [units] on their provinces and the [dislodged] ones that
 * wait for a Retreat phase. Province ids keep the coast the core gave (`stp/sc`).
 */
data class Board(val units: List<UnitDto>, val dislodged: List<UnitDto>) {
    companion object {
        fun of(state: StateDto): Board = Board(state.units, state.dislodged.map { UnitDto(it.province, it.nation, it.type) })
    }
}

/** Which orders of a phase the turn results draw on the map. */
sealed interface ResultsFilter {
    /** The player's orders and every order that names a province of the player's units or centres. */
    data object Mine : ResultsFilter

    data object All : ResultsFilter

    /** The orders of the [Conflict]s that are [Conflict.contested]. */
    data object Contested : ResultsFilter

    /** The orders of one power. */
    data class Power(val nation: String) : ResultsFilter
}

/**
 * Everything that went into one province [province] (base id) in a Movement phase: the [moves]
 * into it, the unit that stood there at the start ([holder], with its order) unless it left
 * successfully, and the [supports] and convoys given to those moves or to the holder. [headOn]
 * is the source of a mover that the holder moved into at the same time (a head-on battle).
 * A single successful move into an empty province is not [contested].
 */
data class Conflict(
    val province: String,
    val moves: List<ReportOrderDto>,
    val holder: UnitDto?,
    val holderOrder: ReportOrderDto?,
    val headOn: String?,
    val supports: List<ReportOrderDto>,
    val contested: Boolean,
)

/**
 * Pure functions of the turn results on the map: the board under each phase's marks (replayed
 * from the board the Advance started on, so it needs no core call), the conflicts of a Movement
 * phase and the orders a filter shows.
 */
object ResultsBoard {
    /** The board after all [phases], starting from [start]. */
    fun after(start: Board, phases: List<PhaseReportDto>): Board = phases.fold(start, ::afterPhase)

    /** The board before each of [phases]: the first is [start]. */
    fun before(start: Board, phases: List<PhaseReportDto>): List<Board> = phases.runningFold(start, ::afterPhase).dropLast(1)

    private fun afterPhase(board: Board, report: PhaseReportDto): Board = when (report.phase.type) {
        "Movement" -> {
            val out = report.dislodged.mapTo(HashSet()) { baseOf(it.province) }
            val moved = report.moves.associateBy { baseOf(it.from) }
            val units = board.units.mapNotNull { u ->
                val at = baseOf(u.province)
                moved[at]?.let { u.copy(province = it.to) } ?: u.takeUnless { at in out }
            }
            // A dislodged unit with no retreat open is disbanded in the Movement phase itself.
            val gone = report.disbanded.mapTo(HashSet()) { baseOf(it.province) }
            val dislodged = board.units.filter { baseOf(it.province) in out && baseOf(it.province) !in gone && baseOf(it.province) !in moved }
            Board(units, dislodged)
        }
        "Retreat" -> {
            val waiting = board.dislodged.associateBy { baseOf(it.province) }
            Board(board.units + report.retreats.mapNotNull { r -> waiting[baseOf(r.from)]?.copy(province = r.to) }, emptyList())
        }
        "Adjustment" -> {
            val gone = report.disbanded.mapTo(HashSet()) { baseOf(it.province) }
            Board(board.units.filter { baseOf(it.province) !in gone } + report.built, board.dislodged)
        }
        else -> board
    }

    /**
     * The conflicts of a Movement phase on [board] (the board before it), one per province some
     * move went into, in the order of the first such move in the report. Empty for other phases.
     */
    fun conflicts(report: PhaseReportDto, board: Board): List<Conflict> {
        if (report.phase.type != "Movement") return emptyList()
        val bySource = report.orders.associateBy { baseOf(it.order[0]) }
        val left = report.moves.mapTo(HashSet()) { baseOf(it.from) }
        val moves = report.orders.filter { it.order.getOrNull(1) in MOVES }.groupBy { baseOf(it.order[2]) }
        return moves.map { (p, into) ->
            val holder = board.units.firstOrNull { baseOf(it.province) == p && p !in left }
            val holderOrder = holder?.let { bySource[p] }
            val headOn = holderOrder?.takeIf { it.order[1] == "Move" }?.let { h ->
                into.firstOrNull { it.order[1] == "Move" && baseOf(it.order[0]) == baseOf(h.order[2]) }
                    ?.takeUnless { m -> bySea(m, report) || bySea(h, report) }
                    ?.let { baseOf(it.order[0]) }
            }
            val sources = into.mapTo(HashSet()) { baseOf(it.order[0]) }
            val helpers = report.orders.filter { o ->
                val type = o.order.getOrNull(1)
                (type == "Support" || type == "Convoy") && o.order.size >= 4 && baseOf(o.order[3]) == p &&
                    (baseOf(o.order[2]) in sources || (type == "Support" && holder != null && baseOf(o.order[2]) == p))
            }
            val contested = into.size > 1 || holder != null || into.any { it.result != "success" }
            Conflict(p, into, holder, holderOrder, headOn, helpers, contested)
        }
    }

    /**
     * The orders of [report] that [filter] shows. [centres] are the supply centre owners before the
     * Advance; «Mine» with no [human] (a bots-only game) shows every order.
     */
    fun shown(report: PhaseReportDto, board: Board, centres: Map<String, String>, human: String, filter: ResultsFilter): List<ReportOrderDto> =
        when (filter) {
            ResultsFilter.All -> report.orders
            is ResultsFilter.Power -> report.orders.filter { it.nation == filter.nation }
            ResultsFilter.Contested -> {
                val inConflict = conflicts(report, board).filter { it.contested }
                    .flatMapTo(HashSet()) { c -> c.moves + c.supports + listOfNotNull(c.holderOrder) }
                report.orders.filter { it in inConflict }
            }
            ResultsFilter.Mine -> {
                if (human.isEmpty()) {
                    report.orders
                } else {
                    val own = (board.units + board.dislodged).filter { it.nation == human }.mapTo(HashSet()) { baseOf(it.province) }
                    centres.filterValues { it == human }.keys.mapTo(own, ::baseOf)
                    report.orders.filter { o -> o.nation == human || resultFocus(o.order).any { it in own } }
                }
            }
        }

    /**
     * A move that needs a convoy keeps the token "Move" when it has no land route, so the order
     * alone does not tell a swap by sea from a head-on battle: its convoy failed, or some fleet
     * was ordered to convoy it.
     */
    private fun bySea(move: ReportOrderDto, report: PhaseReportDto): Boolean {
        if (move.result == "convoyFailed") return true
        val from = baseOf(move.order[0])
        val to = baseOf(move.order[2])
        return report.orders.any { o -> o.order.getOrNull(1) == "Convoy" && o.order.size >= 4 && baseOf(o.order[2]) == from && baseOf(o.order[3]) == to }
    }

    private val MOVES = setOf("Move", "MoveViaConvoy")
}

/**
 * The result the turn results show for [order]: the core's, except a Convoy that "succeeded"
 * while no army sailed through its fleet reads `convoyUnused` (the core reports the order, not
 * whether it was used; owner decision of 2026-11-30, engine unchanged). A convoyed move lists its
 * fleets in `moves[].via` only when it happened; a convoyed army that tried and failed keeps the core's word.
 */
fun shownResult(order: ReportOrderDto, report: PhaseReportDto): String {
    val o = order.order
    if (o.getOrNull(1) != "Convoy" || order.result != "success" || o.size < 4) return order.result
    val fleet = baseOf(o[0])
    val used = report.moves.any { m ->
        baseOf(m.from) == baseOf(o[2]) && baseOf(m.to) == baseOf(o[3]) && m.via.orEmpty().any { baseOf(it) == fleet }
    }
    // `moves` lists successful moves only: an army that made this crossing and then bounced (or
    // was dislodged) at the destination has no `via`, but the fleet did carry it, so the core's
    // word stays. A convoyFailed army found no route: the convoy was not used. (A land move that
    // bounced while a fleet offered the same crossing also keeps "succeeded": the report cannot
    // tell it from a convoyed one.)
    val tried = report.orders.any { a ->
        a.order.getOrNull(1) in setOf("Move", "MoveViaConvoy") && a.order.size >= 3 &&
            baseOf(a.order[0]) == baseOf(o[2]) && baseOf(a.order[2]) == baseOf(o[3]) && a.result in setOf("bounce", "dislodged")
    }
    return if (used || tried) order.result else "convoyUnused"
}
