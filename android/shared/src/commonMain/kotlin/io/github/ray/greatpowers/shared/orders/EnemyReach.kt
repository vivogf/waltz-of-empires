package io.github.ray.greatpowers.shared.orders

import io.github.ray.greatpowers.shared.model.GraphDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.UnitDto

/**
 * The provinces (base ids) a unit of [nation] can move to this turn: the map shows them when the
 * player taps another power's unit in a Movement phase. Direct moves only; a convoy is not shown.
 */
data class EnemyReach(val nation: String, val provinces: Set<String>) {
    companion object {
        /**
         * The direct moves of [unit] on [graph] (GraphJSON): an army along the edges flagged
         * `Land` from its province, a fleet along the edges flagged `Sea` from its node (the
         * coast node, such as `stp/nc`, on a split coast). A coast target counts as its province.
         */
        fun moves(graph: GraphDto, unit: UnitDto): Set<String> {
            val flag = if (unit.type == "Fleet") "Sea" else "Land"
            return graph.edges.filter { it.from == unit.province && flag in it.flags }.mapTo(sortedSetOf()) { baseOf(it.to) }
        }

        /**
         * The reach to show for [orders]' selection, or null: only in a Movement phase of an
         * unfinished game, with no order being entered and Ready not running, when the selected
         * province holds a unit of another power than the player's and [graph] is [state]'s map.
         */
        fun of(graph: GraphDto?, state: StateDto, orders: OrdersUiState): EnemyReach? {
            if (graph == null || graph.variant != state.variant) return null
            if (state.finished || state.phase.type != "Movement") return null
            if (orders.draft != null || orders.busy) return null
            val selected = orders.selected ?: return null
            val unit = state.units.firstOrNull { baseOf(it.province) == selected } ?: return null
            if (unit.nation == state.human) return null
            return EnemyReach(unit.nation, moves(graph, unit))
        }
    }
}
