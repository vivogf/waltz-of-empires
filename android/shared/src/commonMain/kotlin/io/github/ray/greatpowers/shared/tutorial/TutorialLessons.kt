package io.github.ray.greatpowers.shared.tutorial

import io.github.ray.greatpowers.shared.model.NewGameConfig
import io.github.ray.greatpowers.shared.model.PhaseDto

/**
 * The tutorial's lessons on the `pure` map (validation contract VAL-TUT): an intro, then Move,
 * Hold and Support with the army in London, one Ready turn and a result step. Steps are
 * numbered from 1 like their test tags (`tutorial:step-<n>`). A lesson step ends when the
 * player's order for London is the one the lesson names; the Ready step ends when the board
 * shows a phase after the start phase and no turn animation plays.
 */
object TutorialLessons {
    const val INTRO = 1
    const val MOVE = 2
    const val HOLD = 3
    const val SUPPORT = 4
    const val READY = 5
    const val RESULT = 6

    /** The tutorial game: pure, England, easy bots, a fixed seed so every run is the same. */
    val CONFIG = NewGameConfig(variant = "pure", seed = 1, human = "England", botLevel = "easy")

    val START_PHASE = PhaseDto(year = 1901, season = "Spring", type = "Movement")

    val MOVE_ORDER = listOf("lon", "Move", "par")
    val HOLD_ORDER = listOf("lon", "Hold")
    val SUPPORT_ORDER = listOf("lon", "Support", "par", "ber")

    /** True for the steps that the player leaves with the Next control. */
    fun hasNext(step: Int): Boolean = step == INTRO

    /** Ready is offered only in its own lesson, so the turn cannot resolve before the lessons are done. */
    fun readyEnabled(step: Int): Boolean = step == READY

    /**
     * The test tag of the element the player taps next in [step] (the coach mark's spotlight),
     * from the order entry: the unit being ordered ([unit], the draft's source or the selection),
     * the chosen order type [chip] (null while [choosingType]) and the [picks] made so far.
     * Null when the step asks only for its own card controls (Next, Finish) or while the turn
     * runs ([busy], [playing]).
     */
    fun spotTag(
        step: Int,
        unit: String?,
        chip: String?,
        choosingType: Boolean,
        picks: List<String>,
        busy: Boolean,
        playing: Boolean,
    ): String? {
        if (busy || playing) return null
        val order = when (step) {
            MOVE -> MOVE_ORDER
            HOLD -> HOLD_ORDER
            SUPPORT -> SUPPORT_ORDER
            READY -> return "btn:ready"
            else -> return null
        }
        val source = order[0]
        val type = order[1]
        val wanted = order.drop(2)
        if (unit != source) return "unit:$source"
        if (chip == null || choosingType) return "order-type:$type"
        // A wrong type or a wrong pick: tapping the chosen type goes back to the type chips.
        if (chip != type || picks != wanted.take(picks.size)) return "order-type:$chip"
        return wanted.getOrNull(picks.size)?.let { "target:$it" } ?: "unit:$source"
    }

    /** The step after [step] once [orders] (by source province), the shown [phase] and [playing] are known. */
    fun advance(step: Int, orders: Map<String, List<String>>, phase: PhaseDto?, playing: Boolean): Int {
        val lon = orders["lon"]
        return when (step) {
            MOVE -> if (lon == MOVE_ORDER) HOLD else step
            HOLD -> if (lon == HOLD_ORDER) SUPPORT else step
            SUPPORT -> if (lon == SUPPORT_ORDER) READY else step
            READY -> if (!playing && phase != null && phase != START_PHASE) RESULT else step
            else -> step
        }
    }
}
