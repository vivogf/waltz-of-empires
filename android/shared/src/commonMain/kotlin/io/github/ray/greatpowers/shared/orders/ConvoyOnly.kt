package io.github.ray.greatpowers.shared.orders

import io.github.ray.greatpowers.shared.model.GraphDto
import io.github.ray.greatpowers.shared.model.StateDto

/**
 * Convoy-only moves. The core offers under an army's plain Move also the places it reaches only
 * by convoy; such a move fails when no fleet carries it, so the app says so (the order row, the
 * dashed arrow). Presentation only: the tokens sent to the core stay as entered.
 */
object ConvoyOnly {
    /**
     * True when the army in [source] can reach [destination] (a node) only by convoy: in a
     * Movement phase of [state], with [graph] its map, no edge flagged `Land` leads from the
     * army's province to the destination's province ([EnemyReach.moves]). Fleets, an empty
     * [source], other phases and a missing graph: false.
     */
    fun isConvoyOnly(graph: GraphDto?, state: StateDto, source: String, destination: String): Boolean {
        if (graph == null || graph.variant != state.variant) return false
        if (state.phase.type != "Movement") return false
        val unit = state.units.firstOrNull { baseOf(it.province) == baseOf(source) } ?: return false
        if (unit.type != "Army") return false
        return baseOf(destination) !in EnemyReach.moves(graph, unit)
    }

    /**
     * The targets of the current destination pick of [orders] that are convoy-only: during the
     * pick of an army's plain Move (the Move chip chosen). With the convoy switch on
     * (`MoveViaConvoy`) every target goes by sea, so none is singled out; other picks, a missing
     * graph and phases other than Movement: none.
     */
    fun pickTargets(graph: GraphDto?, state: StateDto, orders: OrdersUiState): Set<String> {
        val d = orders.draft ?: return emptySet()
        val entry = orders.entry ?: return emptySet()
        if (d.chip != Chips.MOVE || d.picks.isNotEmpty()) return emptySet()
        val nodes = orders.targets
        // The switch picks the tree token: only the plain Move has convoy-only targets to mark.
        if (nodes.isEmpty() || entry.typeToken(d.source, Chips.MOVE, d.viaConvoy) != "Move") return emptySet()
        return nodes.filterTo(mutableSetOf()) { isConvoyOnly(graph, state, d.source, it) }
    }

    /** The keys of [orders] (entered orders by source) whose order is a plain army Move to a convoy-only destination. */
    fun sources(graph: GraphDto?, state: StateDto, orders: Map<String, List<String>>): Set<String> =
        orders.filterValues { o -> o.size == 3 && o[1] == "Move" && isConvoyOnly(graph, state, o[0], o[2]) }.keys

    /**
     * The army moves of [orders] (entered orders by source) that go by sea while the entered
     * orders do not carry them, in entry order: a `MoveViaConvoy`, or a plain Move to a
     * convoy-only destination ([isConvoyOnly], so none without [graph]). With [graph] the fleets
     * whose order convoys the move (`[fleet, "Convoy", army, destination]`) must form a chain of
     * seas from the army's province to the destination ([carried]); without it (or for another
     * variant) any such order carries the move. Movement phases only. The Ready card warns
     * about them; it never blocks the turn.
     */
    fun unconvoyed(graph: GraphDto?, state: StateDto, orders: Map<String, List<String>>): List<List<String>> {
        if (state.phase.type != "Movement") return emptyList()
        val map = graph?.takeIf { it.variant == state.variant }
        val convoys = orders.values.filter { it.size == 4 && it[1] == Chips.CONVOY }
        return orders.values.filter { o ->
            if (o.size != 3 || !(o[1] == MOVE_VIA_CONVOY || (o[1] == "Move" && isConvoyOnly(graph, state, o[0], o[2])))) return@filter false
            val fleets = convoys.filter { baseOf(it[2]) == baseOf(o[0]) && baseOf(it[3]) == baseOf(o[2]) }.map { baseOf(it[0]) }
            !carried(map, o[0], o[2], fleets)
        }
    }

    /**
     * True when [fleets] (provinces of the fleets convoying the army from [source] to
     * [destination]) carry it: with [graph], some of them form a chain of neighbours (an edge
     * flagged `Sea` between two of them) from one next to [source] to one next to [destination];
     * without it, any fleet at all.
     */
    private fun carried(graph: GraphDto?, source: String, destination: String, fleets: List<String>): Boolean {
        if (graph == null) return fleets.isNotEmpty()
        fun touch(a: String, b: String) = graph.edges.any { "Sea" in it.flags && baseOf(it.from) == a && baseOf(it.to) == b }
        val from = baseOf(source)
        val to = baseOf(destination)
        val reached = fleets.filterTo(mutableSetOf()) { touch(from, it) || touch(it, from) }
        val queue = ArrayDeque(reached)
        while (queue.isNotEmpty()) {
            val f = queue.removeFirst()
            if (touch(f, to) || touch(to, f)) return true
            for (n in fleets) if (n !in reached && (touch(f, n) || touch(n, f))) {
                reached += n
                queue += n
            }
        }
        return false
    }
}
