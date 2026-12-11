package io.github.ray.greatpowers.shared.model

import kotlinx.serialization.Serializable

/** Output of `State` (architecture §3.1). Orders are token lists such as `["lon","Move","nth"]`. */
@Serializable
data class StateDto(
    val gameId: String,
    val variant: String,
    val seed: Long,
    val human: String,
    val phase: PhaseDto,
    val units: List<UnitDto>,
    val dislodged: List<DislodgedDto>,
    val supplyCenters: Map<String, String>,
    val control: Map<String, String>,
    val scCounts: Map<String, Int>,
    val adjustments: Map<String, Int>,
    val pendingOrders: Map<String, List<List<String>>>,
    val winner: String,
    val finished: Boolean,
    val draw: Boolean,
)

@Serializable
data class DislodgedDto(
    val province: String,
    val nation: String,
    val type: String,
    val attackerFrom: String,
)
