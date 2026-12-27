package io.github.ray.greatpowers.shared.model

import kotlinx.serialization.Serializable

@Serializable
data class PhaseDto(
    val year: Int,
    val season: String,
    val type: String,
)

/** A unit on the board, in reports (`disbanded`, `built`) and in GraphJSON start units. */
@Serializable
data class UnitDto(
    val province: String,
    val nation: String,
    val type: String,
)

@Serializable
data class VersionDto(
    val core: String,
    val godip: String,
    val saveFormat: Int,
)

@Serializable
data class VariantsDto(val variants: List<VariantDto>)

@Serializable
data class VariantDto(
    val id: String,
    /** English name; [nameRu] is the Russian one. */
    val name: String,
    val nameRu: String = "",
    val nations: List<String>,
    val soloSCs: Int,
    val totalSCs: Int,
    val provinces: Int,
    val modeOf: String? = null,
    /** English rules text; [rulesRu] is the Russian one. */
    val rules: String,
    val rulesRu: String = "",
    val createdBy: String,
    val adaptedBy: String,
    val attribution: String,
    val startPhase: PhaseDto,
    val lastYear: Int,
    val inPicker: Boolean,
    val startControl: Map<String, String> = emptyMap(),
)

/** Input of `NewGame`. An empty [human] means a bots-only game. */
@Serializable
data class NewGameConfig(
    val variant: String,
    val seed: Long,
    val human: String = "",
    val botLevel: String? = null,
    val botLevels: Map<String, String>? = null,
)

/** Output of `NewGame` and `Load`. */
@Serializable
data class GameHandleDto(
    val gameId: String,
    val state: StateDto,
)
