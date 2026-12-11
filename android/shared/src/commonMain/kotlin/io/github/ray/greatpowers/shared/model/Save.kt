package io.github.ray.greatpowers.shared.model

import kotlinx.serialization.Serializable

/**
 * Output of `Save` (format 1, architecture §3.3). Android stores the raw JSON string; this DTO
 * is for reading a save without loading it (saved-games list, checks).
 */
@Serializable
data class SaveDto(
    val version: Int,
    val variant: String,
    val seed: Long,
    val human: String,
    val botLevels: Map<String, String>,
    val phase: PhaseDto,
    val units: Map<String, SaveUnitDto>,
    val supplyCenters: Map<String, String>,
    val dislodgeds: Map<String, SaveUnitDto>,
    val dislodgers: Map<String, String>,
    val bounces: Map<String, Map<String, Boolean>>,
    val control: Map<String, String>,
    val pendingOrders: Map<String, List<List<String>>>,
    val history: List<PhaseSummaryDto>,
    val winner: String,
    val finished: Boolean,
    val draw: Boolean,
)

@Serializable
data class SaveUnitDto(
    val nation: String,
    val type: String,
)

@Serializable
data class PhaseSummaryDto(
    val phase: PhaseDto,
    val orders: List<ReportOrderDto>,
    val scChanges: List<ScChangeDto>,
)
