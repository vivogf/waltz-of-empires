package io.github.ray.greatpowers.shared.orders

import io.github.ray.greatpowers.shared.model.OrderTreeDto
import io.github.ray.greatpowers.shared.model.StateDto

/**
 * The numbers behind the human's Adjustment limit: [centres] and [units] from the state,
 * [builds] (the tree's maxOrders) or [disbands] (its mustDisband) from the core. The core caps
 * builds at the free home centres, so [builds] can be below centres − units.
 */
data class BuildCount(val centres: Int, val units: Int, val builds: Int, val disbands: Int) {
    /** The free home centres, not the balance, set [builds]: there are fewer of them than centres − units. */
    val capped: Boolean get() = disbands == 0 && builds < centres - units

    companion object {
        /**
         * The count of [game]'s human in an Adjustment phase, or null in other phases, in a
         * bots-only game, or while [tree] belongs to another phase or nation (a phase change in progress).
         */
        fun of(game: StateDto, tree: OrderTreeDto?): BuildCount? {
            if (tree == null || game.human.isEmpty() || tree.nation != game.human) return null
            if (tree.phase.type != "Adjustment" || tree.phase != game.phase) return null
            return BuildCount(
                centres = game.supplyCenters.count { it.value == game.human },
                units = game.units.count { it.nation == game.human },
                builds = if (tree.mustDisband > 0) 0 else tree.maxOrders,
                disbands = tree.mustDisband,
            )
        }
    }
}
