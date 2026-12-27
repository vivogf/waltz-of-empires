package io.github.ray.greatpowers.shared.ui

import io.github.ray.greatpowers.shared.model.PhaseReportDto
import io.github.ray.greatpowers.shared.model.StateDto

enum class TurnCue {
    Resolved, Built, Battle, Victory, Defeat;

    companion object {
        fun of(state: StateDto, reports: List<PhaseReportDto> = emptyList()): TurnCue =
            when (val result = GameResult.of(state)) {
                is GameResult.Winner -> when (state.human) {
                    "" -> Resolved
                    result.nation -> Victory
                    else -> Defeat
                }
                is GameResult.Eliminated -> Defeat
                null -> when {
                    state.human.isEmpty() -> Resolved
                    reports.any { phase -> phase.built.any { it.nation == state.human } } -> Built
                    reports.any { it.hasBattle(state.human) } -> Battle
                    else -> Resolved
                }
                else -> Resolved
            }

        // A bounce may involve just one power. Include the defender and any winning move.
        private fun PhaseReportDto.hasBattle(human: String): Boolean {
            if (phase.type != "Movement") return false
            if (dislodged.any { loser ->
                    loser.nation == human || moves.any {
                        it.nation == human && it.to.substringBefore('/') == loser.province.substringBefore('/')
                    }
                }) return true
            return bounces.any { bounce ->
                val target = bounce.province.substringBefore('/')
                val powers = bounce.nations.toMutableSet()
                holds.filter { it.hold > 0 && it.province.substringBefore('/') == target }.forEach { powers += it.nation }
                moves.filter { it.to.substringBefore('/') == target }.forEach { powers += it.nation }
                human in powers && powers.size > 1
            }
        }
    }
}

data class CompletedTurn(val gameId: String, val cue: TurnCue)
