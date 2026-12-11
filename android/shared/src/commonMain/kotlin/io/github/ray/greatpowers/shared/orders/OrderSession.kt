package io.github.ray.greatpowers.shared.orders

/** What the core does with the orders Ready leaves out, by phase. */
enum class ShortfallKind {
    /** Movement: units without an order hold. */
    Holds,

    /** Retreat: dislodged units without an order are disbanded. */
    Retreats,

    /** Adjustment: the core picks the missing disbands. */
    Disbands,

    /** Adjustment: unused builds are lost. */
    Builds,
}

/** [count] orders of [kind] are missing when Ready is tapped. */
data class ReadyShortfall(val kind: ShortfallKind, val count: Int)

/**
 * What the Ready confirmation card shows: the orders still missing ([gap], null when complete)
 * and the army moves by sea that no own Convoy order carries ([convoys], [ConvoyOnly.unconvoyed]).
 */
data class ReadyCheck(val gap: ReadyShortfall?, val convoys: List<List<String>> = emptyList())

/**
 * Everything the order panel and the map show about the orders of the current phase.
 * [orders] holds at most one order per source province (base id), in entry order; every
 * value is a path of [entry]'s tree. [rowErrors] are Submit errors keyed like [orders].
 * [lastEntered] is the source of the order entered last, kept until the next map tap, a delete
 * of that order, Ready or the next phase (the top-centre order pill shows it).
 * [limitFull] is the province of a tap that wanted a new Adjustment order while the limit was
 * reached (the hint place explains it); the next tap or order change clears it.
 */
data class OrdersUiState(
    val entry: OrderEntry? = null,
    val selected: String? = null,
    val draft: Draft? = null,
    val orders: Map<String, List<String>> = emptyMap(),
    val rowErrors: Map<String, String> = emptyMap(),
    val busy: Boolean = false,
    val error: String? = null,
    val lastEntered: String? = null,
    val limitFull: String? = null,
) {
    val step: Step? get() = draft?.let { d -> entry?.step(d) }

    /** The order entered last while no other entry is open, or null. */
    val lastOrder: List<String>? get() = if (draft != null || busy) null else lastEntered?.let { orders[it] }

    /** Graph nodes offered at the current pick step (highlighted on the map and listed in the panel). */
    val targets: List<String> get() = (step as? Step.Pick)?.options?.filter(::isNodeToken).orEmpty()

    /** Non-node tokens offered at the current pick step (unit types of a build). */
    val choices: List<String> get() = (step as? Step.Pick)?.options?.filterNot(::isNodeToken).orEmpty()
}

/**
 * The order-entry rules of the Game screen as pure functions on [OrdersUiState]
 * (architecture §7): tap own unit → chips → target picks → one order per unit (replace,
 * delete). A tap that is not part of the current step leaves the state unchanged.
 */
object OrderSession {
    /** True when [base] may start a new order: it has a tree root and, in an Adjustment phase, the limit is not reached. */
    fun canOrder(s: OrdersUiState, base: String): Boolean {
        val entry = s.entry ?: return false
        if (entry.roots(base).isEmpty()) return false
        if (atLimit(s, entry, base)) return false
        return true
    }

    /** True when an Adjustment phase's limit blocks a NEW order for the legal root [base] (one it does not already have). */
    private fun atLimit(s: OrdersUiState, entry: OrderEntry, base: String): Boolean =
        entry.tree.phase.type == "Adjustment" && entry.roots(base).isNotEmpty() && base !in s.orders && s.orders.size >= limit(entry)

    /** The order count an Adjustment phase allows: the required disbands, else the build limit. */
    private fun limit(entry: OrderEntry): Int =
        if (entry.tree.mustDisband > 0) entry.tree.mustDisband else entry.tree.maxOrders

    /**
     * True when the last tap wanted a new Adjustment order for a legal root while the limit was
     * reached ([OrdersUiState.limitFull]): the hint place explains that all builds (or disbands)
     * are used and a tap on one cancels it. The next tap or order change clears it.
     */
    fun limitFull(s: OrdersUiState): Boolean = s.limitFull != null

    /**
     * True when the open draft is the choice of an Adjustment source that already has an order:
     * the cancel chip removes that order ([cancelOrder]). Movement and Retreat never offer it.
     */
    fun canCancelOrder(s: OrdersUiState): Boolean {
        val entry = s.entry ?: return false
        val d = s.draft ?: return false
        return entry.tree.phase.type == "Adjustment" && d.source in s.orders
    }

    /**
     * A tap on province [base] (map tap, province node or unit node), or with [dislodged] on the
     * dislodged unit drawn in [base]. In a Retreat phase the units to order are the dislodged
     * ones, and their province holds the attacker too: a plain province tap there only selects
     * the province, and only a tap on the dislodged unit opens (or reopens) its order.
     */
    fun tapProvince(state: OrdersUiState, base: String?, dislodged: Boolean = false): OrdersUiState {
        if (state.busy) return state
        // Any map tap is a new selection: the pill of the last entered order and the full-limit
        // hint go.
        val s = state.copy(lastEntered = null, limitFull = null)
        val d = s.draft
        val entry = s.entry
        val reachesUnit = dislodged || entry?.tree?.phase?.type != "Retreat"
        if (d != null && entry != null && d.chip != null) {
            // A tap outside the map (empty background) cancels the entry.
            if (base == null) return cancel(s)
            val next = entry.tap(d, base)
                ?: return when {
                    // A tap on the unit itself goes back to its order types.
                    base == d.source && reachesUnit -> s.copy(draft = Draft(d.source))
                    // Another own unit that is not a target of this pick: its own order starts.
                    reachesUnit && canOrder(s, base) -> s.copy(selected = base, draft = Draft(base))
                    // A legal Adjustment root at the limit: no order, the hint explains the limit
                    // (the prompt pill shows it over the open pick). Only the first such tap sets
                    // it; the next tap (even the same province) clears it.
                    reachesUnit && state.limitFull == null && atLimit(s, entry, base) -> s.copy(selected = base, limitFull = base)
                    // Any other non-target adds nothing and keeps the pick open.
                    else -> s
                }
            return advance(s, next)
        }
        if (base != null && reachesUnit && canOrder(s, base)) return s.copy(selected = base, draft = Draft(base))
        // A legal Adjustment root at the limit reports the full limit instead of a silent no-op.
        // Only the first such tap sets it; the next tap (even the same province) clears it.
        if (base != null && reachesUnit && state.limitFull == null && entry != null && atLimit(s, entry, base)) return s.copy(selected = base, draft = null, limitFull = base)
        return s.copy(selected = base, draft = null)
    }

    /**
     * A unit picked from the HUD (unit tile or a "no order" row of the sheet), not from the map:
     * it starts that unit's own order even while a pick is open, never becomes the pick's target.
     */
    fun selectUnit(state: OrdersUiState, base: String): OrdersUiState {
        if (state.busy) return state
        val s = state.copy(lastEntered = null, limitFull = null)
        if (canOrder(s, base)) return s.copy(selected = base, draft = Draft(base))
        // A free Adjustment root at the limit reports the full limit, like a map tap on it.
        // Only the first such selection sets it; the next one clears it.
        val entry = s.entry
        if (entry != null && state.limitFull == null && atLimit(s, entry, base)) return s.copy(selected = base, draft = null, limitFull = base)
        return s.copy(selected = base, draft = null)
    }

    fun chooseType(s: OrdersUiState, chip: String): OrdersUiState {
        val d = s.draft ?: return s
        val entry = s.entry ?: return s
        if (s.busy || chip !in entry.chips(d.source)) return s
        return advance(s.copy(limitFull = null), Draft(d.source, chip = chip, viaConvoy = d.viaConvoy && chip == Chips.MOVE))
    }

    fun setViaConvoy(s: OrdersUiState, on: Boolean): OrdersUiState {
        val d = s.draft ?: return s
        val entry = s.entry ?: return s
        if (s.busy || !entry.hasViaConvoy(d.source)) return s
        // Switching restarts the destination pick: the convoyed and direct targets differ.
        return s.copy(draft = d.copy(viaConvoy = on, picks = emptyList(), root = null, coastFilter = null))
    }

    /** A pick from the panel's target or choice list. */
    fun pick(s: OrdersUiState, token: String): OrdersUiState {
        val d = s.draft ?: return s
        val entry = s.entry ?: return s
        if (s.busy) return s
        val next = entry.pick(d, token) ?: return s
        return advance(s, next)
    }

    /** Back from a pick step to the order types of the same unit. */
    fun backToTypes(s: OrdersUiState): OrdersUiState {
        val d = s.draft ?: return s
        return if (s.busy) s else s.copy(draft = Draft(d.source), limitFull = null)
    }

    // Closing the draft (the pill's X, Back, a tap on empty background) also clears the
    // full-limit report: a stale report would silence the next at-limit tap.
    fun cancel(s: OrdersUiState): OrdersUiState = if (s.busy) s else s.copy(draft = null, selected = null, limitFull = null)

    /**
     * Cancel of the entered Adjustment order of the open draft's source (the cancel chip of its
     * choice): the order goes ([delete]), the choice closes and the freed limit takes a new order.
     * Without such an order ([canCancelOrder]) the state is unchanged.
     */
    fun cancelOrder(s: OrdersUiState): OrdersUiState {
        if (s.busy || !canCancelOrder(s)) return s
        val source = s.draft!!.source
        return delete(s, source).copy(draft = null, selected = null)
    }

    fun delete(s: OrdersUiState, source: String): OrdersUiState =
        if (s.busy) s else s.copy(orders = s.orders - source, rowErrors = s.rowErrors - source, lastEntered = s.lastEntered.takeIf { it != source }, limitFull = null)

    private fun advance(s: OrdersUiState, d: Draft): OrdersUiState {
        val entry = s.entry ?: return s
        val step = entry.step(d)
        if (step !is Step.Done) return s.copy(draft = d)
        check(entry.isPath(step.order)) { "not a tree path: ${step.order}" }
        // A new order for the same unit replaces the old one and keeps its place in the list.
        val orders = LinkedHashMap(s.orders).apply { put(d.source, step.order) }
        return s.copy(draft = null, selected = null, orders = orders, rowErrors = s.rowErrors - d.source, error = null, lastEntered = d.source, limitFull = null)
    }

    /**
     * How many orders the phase expects (the Ready badge "entered/expected"): every unit with a
     * tree root in Movement and Retreat (own units, own dislodged units), the build limit in a
     * build phase and the number of required disbands in a disband phase.
     */
    fun expected(s: OrdersUiState): Int {
        val tree = s.entry?.tree ?: return 0
        return when {
            tree.phase.type == "Adjustment" && tree.mustDisband > 0 -> tree.mustDisband
            tree.phase.type == "Adjustment" -> tree.maxOrders
            else -> s.entry.sources.size
        }
    }

    /**
     * The provinces the selection camera frames for the open entry (architecture §13), the
     * source first, or null without one: while a pick offers map targets, the source, the nodes
     * picked so far and those targets (the candidates of a support or convoy pick); otherwise the source and its Move
     * targets (Retreat targets in a Retreat phase); in an Adjustment phase the centre alone.
     */
    fun framingSet(s: OrdersUiState): List<String>? {
        val d = s.draft ?: return null
        val entry = s.entry ?: return null
        val phase = entry.tree.phase.type
        val picked = s.targets
        val nodes = when {
            picked.isNotEmpty() -> picked
            phase == "Adjustment" -> emptyList()
            else -> {
                val chip = if (phase == "Retreat") Chips.RETREAT else Chips.MOVE
                if (chip !in entry.chips(d.source)) emptyList()
                else (entry.step(Draft(d.source, chip = chip)) as? Step.Pick)?.options?.filter(::isNodeToken).orEmpty()
            }
        }
        // During a pick the nodes already picked (a supported or convoyed unit) stay framed.
        val kept = if (picked.isNotEmpty()) d.picks.filter(::isNodeToken) else emptyList()
        return (listOf(d.source) + (kept + nodes).map(::baseOf)).distinct()
    }

    /** Orders as sent to Submit, in list order. */
    fun submitList(s: OrdersUiState): List<List<String>> = s.orders.values.toList()

    /** Units of a Movement or Retreat phase with a tree root and no entered order, in board order. */
    fun missingSources(s: OrdersUiState): List<String> {
        val entry = s.entry ?: return emptyList()
        val phase = entry.tree.phase.type
        if (phase == "Adjustment") return emptyList()
        val ordered = s.orders.keys.mapTo(mutableSetOf(), ::baseOf)
        return entry.sources.filter { it !in ordered }
    }

    /**
     * What Ready would leave to the core defaults (architecture §13, Ready confirmation), or null
     * when the orders are complete: Movement and Retreat sources without an order; in an
     * Adjustment phase the disbands still missing (mustDisband > 0) or the builds left unused.
     */
    fun shortfall(s: OrdersUiState): ReadyShortfall? {
        val tree = s.entry?.tree ?: return null
        val gap = when {
            tree.phase.type == "Adjustment" && tree.mustDisband > 0 -> ReadyShortfall(ShortfallKind.Disbands, tree.mustDisband - s.orders.size)
            tree.phase.type == "Adjustment" -> ReadyShortfall(ShortfallKind.Builds, tree.maxOrders - s.orders.size)
            tree.phase.type == "Retreat" -> ReadyShortfall(ShortfallKind.Retreats, missingSources(s).size)
            else -> ReadyShortfall(ShortfallKind.Holds, missingSources(s).size)
        }
        return gap.takeIf { it.count > 0 }
    }

    /** Keeps the orders of [orders] that are paths of the new tree (e.g. pending orders of a loaded save). */
    fun withEntry(entry: OrderEntry?, orders: List<List<String>> = emptyList()): OrdersUiState {
        val kept = LinkedHashMap<String, List<String>>()
        if (entry != null) for (o in orders) if (entry.isPath(o)) kept[baseOf(o.first())] = o
        return OrdersUiState(entry = entry, orders = kept)
    }
}
