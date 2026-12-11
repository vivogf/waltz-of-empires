package io.github.ray.greatpowers.shared.orders

import io.github.ray.greatpowers.shared.model.OrderNode
import io.github.ray.greatpowers.shared.model.OrderTreeDto

/** Base province of a graph node: `stp/nc` → `stp`. */
fun baseOf(node: String): String = node.substringBefore('/')

/** Province and coast ids are lower case in every godip variant; order and unit types are not. */
fun isNodeToken(token: String): Boolean = token.firstOrNull()?.isLowerCase() == true

/** Chip names (test tags `order-type:<chip>`), in display order. */
object Chips {
    const val HOLD = "Hold"
    const val MOVE = "Move"
    const val RETREAT = "Retreat"
    const val SUPPORT = "Support"
    const val CONVOY = "Convoy"
    const val BUILD = "Build"
    const val DISBAND = "Disband"
    val ORDER = listOf(HOLD, MOVE, RETREAT, SUPPORT, CONVOY, BUILD, DISBAND)
}

/** Tree token of a convoyed army move; the UI shows it under the Move chip. */
const val MOVE_VIA_CONVOY = "MoveViaConvoy"

/** What the player picks at the current step; it only selects the prompt text. */
enum class PickKind { Destination, SupportedUnit, SupportDestination, ConvoyedArmy, ConvoyDestination, UnitType, Coast, Other }

/**
 * An order being entered for the unit or province [source] (a base province id):
 * the chosen [chip], the convoy switch of the Move chip, the tokens picked after the order
 * type and, when several tree roots share the province (`stp`, `stp/nc`, `stp/sc` for builds),
 * the chosen [root]. [coastFilter] narrows the offered nodes to the coasts of one province
 * after a map tap on a province with several coast targets.
 */
data class Draft(
    val source: String,
    val chip: String? = null,
    val viaConvoy: Boolean = false,
    val picks: List<String> = emptyList(),
    val root: String? = null,
    val coastFilter: String? = null,
)

/** The current step of a [Draft]. */
sealed interface Step {
    /** The order-type chips are shown. */
    data class ChooseType(val chips: List<String>) : Step

    /** Tokens offered for the next pick (graph nodes are targets, other tokens are choices). */
    data class Pick(val kind: PickKind, val options: List<String>) : Step

    /** A complete order: one root-to-leaf path of the tree. */
    data class Done(val order: List<String>) : Step
}

/**
 * Order entry over one LegalOrders tree (architecture §7). It only walks the tree, so every
 * order it produces is a root-to-leaf path and nothing outside the tree can be entered.
 * Two UI conventions (architecture §6 test tags): a convoyed army move (`MoveViaConvoy`) is
 * entered under the Move chip with the convoy switch on, and a Move in a Retreat phase is shown
 * as the Retreat chip.
 */
class OrderEntry(val tree: OrderTreeDto) {
    private val root: OrderNode get() = tree.tree
    private val retreatPhase = tree.phase.type == "Retreat"

    /** Tree roots in province [base] (one per unit; up to three for a build at `stp`). */
    fun roots(base: String): List<String> = root.children.keys.filter { baseOf(it) == base }

    /** Base provinces that have at least one legal order. */
    val sources: Set<String> get() = root.children.keys.mapTo(sortedSetOf()) { baseOf(it) }

    fun chipOf(typeToken: String): String = when {
        typeToken == MOVE_VIA_CONVOY -> Chips.MOVE
        typeToken == "Move" && retreatPhase -> Chips.RETREAT
        else -> typeToken
    }

    /** Chips for [base]: the order types of the tree under its roots, mapped as described above. */
    fun chips(base: String): List<String> {
        val chips = roots(base).flatMap { root.children.getValue(it).children.keys }.map(::chipOf).toSet()
        return chips.sortedWith(compareBy({ Chips.ORDER.indexOf(it).let { i -> if (i < 0) Int.MAX_VALUE else i } }, { it }))
    }

    /** True when the Move chip of [base] has convoyed destinations (the convoy switch is shown). */
    fun hasViaConvoy(base: String): Boolean = roots(base).any { MOVE_VIA_CONVOY in root.children.getValue(it).children }

    /** The tree token of [chip] for this draft. */
    fun typeToken(base: String, chip: String, viaConvoy: Boolean): String {
        val types = roots(base).flatMap { root.children.getValue(it).children.keys }.toSet()
        return when (chip) {
            Chips.RETREAT -> "Move"
            Chips.MOVE -> when {
                viaConvoy && MOVE_VIA_CONVOY in types -> MOVE_VIA_CONVOY
                "Move" in types -> "Move"
                else -> MOVE_VIA_CONVOY
            }
            else -> chip
        }
    }

    /** Tree prefixes that match the draft, each with its subtree. */
    private fun candidates(d: Draft): List<Pair<List<String>, OrderNode>> {
        val chip = d.chip ?: return emptyList()
        val type = typeToken(d.source, chip, d.viaConvoy)
        var list = roots(d.source).filter { d.root == null || it == d.root }.mapNotNull { r ->
            root.children.getValue(r)[type]?.let { listOf(r, type) to it }
        }
        for (p in d.picks) {
            list = list.mapNotNull { (prefix, node) -> node[p]?.let { prefix + p to it } }
        }
        return list
    }

    fun step(d: Draft): Step {
        if (d.chip == null) return Step.ChooseType(chips(d.source))
        val cands = candidates(d)
        val open = cands.filter { !it.second.isLeaf }
        if (open.isEmpty()) {
            if (cands.size == 1) return Step.Done(cands.single().first)
            // Leaves that differ only in their root: the coast of a build (stp/nc or stp/sc).
            return Step.Pick(PickKind.Coast, cands.map { it.first.first() }.distinct().sorted())
        }
        val options = open.flatMap { it.second.children.keys }.distinct().sorted()
        val filtered = d.coastFilter?.let { f -> options.filter { baseOf(it) == f } }?.takeIf { it.isNotEmpty() } ?: options
        return Step.Pick(kindOf(d.chip, d.picks.size, filtered), filtered)
    }

    private fun kindOf(chip: String, depth: Int, options: List<String>): PickKind = when {
        options.isNotEmpty() && options.none(::isNodeToken) -> PickKind.UnitType
        chip == Chips.MOVE || chip == Chips.RETREAT -> PickKind.Destination
        chip == Chips.SUPPORT -> if (depth == 0) PickKind.SupportedUnit else PickKind.SupportDestination
        chip == Chips.CONVOY -> if (depth == 0) PickKind.ConvoyedArmy else PickKind.ConvoyDestination
        else -> PickKind.Other
    }

    /** Picks [token] of the current step; null when the step does not offer it. */
    fun pick(d: Draft, token: String): Draft? {
        val s = step(d) as? Step.Pick ?: return null
        if (token !in s.options) return null
        return if (s.kind == PickKind.Coast && candidates(d).none { !it.second.isLeaf }) {
            d.copy(root = token, coastFilter = null)
        } else {
            d.copy(picks = d.picks + token, coastFilter = null)
        }
    }

    /**
     * A map tap on province [base] during a pick step: picks the one offered node in that
     * province, narrows the offer to its coasts when there are several, and returns null when
     * the province is not offered (the tap adds nothing).
     */
    fun tap(d: Draft, base: String): Draft? {
        val s = step(d) as? Step.Pick ?: return null
        val inProvince = s.options.filter { isNodeToken(it) && baseOf(it) == base }
        return when (inProvince.size) {
            0 -> null
            1 -> pick(d, inProvince.single())
            else -> d.copy(coastFilter = base)
        }
    }

    /** True when [order] is one root-to-leaf path of the tree. */
    fun isPath(order: List<String>): Boolean {
        var node = root
        for (t in order) node = node[t] ?: return false
        return order.isNotEmpty() && node.isLeaf
    }
}
