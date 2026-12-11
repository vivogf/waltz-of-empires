package io.github.ray.greatpowers.shared.ui

import io.github.ray.greatpowers.shared.model.DislodgedReportDto
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.PhaseReportDto
import io.github.ray.greatpowers.shared.model.ReportOrderDto
import io.github.ray.greatpowers.shared.model.ScChangeDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.orders.baseOf

/**
 * What the results panel «Итоги хода» lists after a Ready (architecture §4.6): pure data built
 * from the Advance's phase reports, one titled [Part] per resolved phase in order.
 */
data class TurnResultsModel(val parts: List<Part>) {
    /** The resolved phases of the parts, in order. */
    val phases: List<PhaseDto> get() = parts.map { it.phase }

    /**
     * One resolved phase: the order lines per power ([blocks]), the units dislodged in a Movement
     * phase, the centres that changed owner, the units built and disbanded in an Adjustment
     * phase, and the units a Retreat phase disbanded that no other line names. A list is empty
     * when the phase has nothing of its kind.
     */
    data class Part(
        val phase: PhaseDto,
        val blocks: List<PowerBlock>,
        val dislodged: List<Dislodged>,
        val centres: List<ScChangeDto>,
        val built: List<UnitDto>,
        val disbanded: List<UnitDto>,
        /**
         * A Retreat phase with no retreat order and no unit retreated or disbanded in it: the
         * core still reports it, because it carries the centre changes of its turn. The panel
         * titles such a part by those changes, not as a Retreat.
         */
        val centresOnly: Boolean,
    ) {
        val isEmpty: Boolean get() = blocks.isEmpty() && dislodged.isEmpty() && centres.isEmpty() && built.isEmpty() && disbanded.isEmpty()
    }

    /** The orders of one power in one phase, in the report's order, each with its result. */
    data class PowerBlock(val nation: String, val orders: List<ReportOrderDto>)

    /** A unit dislodged in a Movement phase and what became of it. */
    data class Dislodged(val unit: DislodgedReportDto, val fate: Fate)

    sealed interface Fate {
        /** It retreated to [to] in a later phase of the same Advance. */
        data class Retreated(val to: String) : Fate

        /** It had no retreat, or it was disbanded in the Retreat phase. */
        data object Disbanded : Fate

        /** Its Retreat phase is still to be ordered (the Advance stopped there for the player). */
        data object Pending : Fate
    }

    companion object {
        /**
         * The panel's content for the phase reports [phases] of one Advance. Blocks: [human]
         * first, then the other powers in [powerOrder] (the core's order); a power missing from
         * it comes last, by name. A power with no order in a phase has no block there. A phase
         * with nothing to show (an empty Retreat) gets no part, unless no phase has anything:
         * then every phase keeps its part, so the header still names them.
         */
        fun from(phases: List<PhaseReportDto>, human: String, powerOrder: List<String>): TurnResultsModel {
            val parts = phases.mapIndexed { i, report -> part(report, phases.take(i), phases.drop(i + 1), human, powerOrder) }
            val shown = parts.filterNot { it.isEmpty }
            return TurnResultsModel(shown.ifEmpty { parts })
        }

        private fun part(report: PhaseReportDto, earlier: List<PhaseReportDto>, later: List<PhaseReportDto>, human: String, powerOrder: List<String>): Part {
            val type = report.phase.type
            val rank = { nation: String ->
                when (val i = powerOrder.indexOf(nation)) {
                    -1 -> powerOrder.size
                    else -> i
                }
            }
            // A convoy no army sailed through reads "not used" (shownResult), not the core's "success".
            val blocks = report.orders.map { it.copy(result = shownResult(it, report)) }.groupBy { it.nation }
                .map { (nation, orders) -> PowerBlock(nation, orders) }
                .sortedWith(compareBy<PowerBlock>({ it.nation != human }, { rank(it.nation) }, { it.nation }))
            val dislodged = if (type == "Movement") report.dislodged.map { Dislodged(it, fateOf(it, report, later)) } else emptyList()
            return Part(
                phase = report.phase,
                blocks = blocks,
                dislodged = dislodged,
                centres = report.scChanges,
                built = if (type == "Adjustment") report.built else emptyList(),
                disbanded = when (type) {
                    "Adjustment" -> report.disbanded
                    "Retreat" -> retreatDisbands(report, earlier)
                    else -> emptyList()
                },
                centresOnly = type == "Retreat" && report.orders.isEmpty() && report.retreats.isEmpty() &&
                    report.disbanded.isEmpty() && report.scChanges.isNotEmpty(),
            )
        }

        /**
         * The units a Retreat phase disbanded that no other line names: not those with their own
         * Disband order, and not those whose dislodged line in this Advance already says "disbanded".
         */
        private fun retreatDisbands(report: PhaseReportDto, earlier: List<PhaseReportDto>): List<UnitDto> {
            val ordered = report.orders.filter { it.order.getOrNull(1) == "Disband" }.map { baseOf(it.order[0]) }.toSet()
            val shown = earlier.filter { it.phase.type == "Movement" }.flatMap { it.dislodged }.map { baseOf(it.province) }.toSet()
            return report.disbanded.filter { baseOf(it.province) !in ordered && baseOf(it.province) !in shown }
        }

        private fun fateOf(unit: DislodgedReportDto, movement: PhaseReportDto, later: List<PhaseReportDto>): Fate {
            val base = baseOf(unit.province)
            if (movement.disbanded.any { baseOf(it.province) == base }) return Fate.Disbanded
            val retreat = later.firstOrNull { it.phase.type == "Retreat" } ?: return Fate.Pending
            retreat.retreats.firstOrNull { baseOf(it.from) == base }?.let { return Fate.Retreated(it.to) }
            return Fate.Disbanded
        }
    }
}

/**
 * The provinces a results line shows on the map, the order's own unit first: a move, retreat or
 * convoy adds its destination, a support its supported unit and target. Base ids, no repeats.
 */
fun resultFocus(order: List<String>): List<String> {
    val type = order.getOrNull(1)
    val nodes = when (type) {
        "Move", "MoveViaConvoy", "Support", "Convoy" -> listOf(order[0]) + order.drop(2)
        else -> order.take(1)
    }
    return nodes.map(::baseOf).distinct()
}

/** The provinces of a dislodged line: where the unit stood, where the attack came from, where it went. */
fun resultFocus(d: TurnResultsModel.Dislodged): List<String> =
    listOfNotNull(d.unit.province, d.unit.by.takeIf { it.isNotEmpty() }, (d.fate as? TurnResultsModel.Fate.Retreated)?.to)
        .map(::baseOf).distinct()
