package io.github.ray.greatpowers.shared.model

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/** Output of `Advance`: the resolved phases in order, then the new state. */
@Serializable
data class AdvanceDto(
    val phases: List<PhaseReportDto>,
    val state: StateDto,
)

/**
 * Output of `Replay`: turn [turn] of [turns] of the game's history, rebuilt by the core from the
 * save. [phases] are the reports its Advance gave, [before] the state it started on. [diverged]:
 * the core did not reproduce the recorded history up to this turn, so [phases] carry only the
 * recorded orders and centre changes and [before] is null.
 */
@Serializable
data class ReplayDto(
    val turn: Int,
    val turns: Int,
    val phases: List<PhaseReportDto>,
    val before: StateDto? = null,
    val diverged: Boolean = false,
)

/** What happened in one resolved phase; drives the turn animation (architecture §8). */
@Serializable
data class PhaseReportDto(
    val phase: PhaseDto,
    val orders: List<ReportOrderDto>,
    val moves: List<MoveDto>,
    val bounces: List<BounceDto>,
    val dislodged: List<DislodgedReportDto>,
    val retreats: List<RetreatDto>,
    val disbanded: List<UnitDto>,
    val built: List<UnitDto>,
    val scChanges: List<ScChangeDto>,
    val botThinkMs: Map<String, Long>,
    val strengths: List<MoveStrengthDto> = emptyList(),
    val holds: List<HoldStrengthDto> = emptyList(),
    val supports: List<SupportOutcomeDto> = emptyList(),
)

/** `result`: success, bounce, supportCut, convoyFailed, dislodged, invalid or void. */
@Serializable
data class ReportOrderDto(
    val nation: String,
    val order: List<String>,
    val result: String,
    val detail: String? = null,
)

@Serializable
data class MoveDto(
    val from: String,
    val to: String,
    val nation: String,
    val type: String,
    val via: List<String>? = null,
)

@Serializable
data class BounceDto(
    val province: String,
    val nations: List<String>,
)

@Serializable
data class DislodgedReportDto(
    val province: String,
    val nation: String,
    val type: String,
    val by: String,
)

@Serializable
data class RetreatDto(
    val from: String,
    val to: String,
)

/** An empty [from] or [to] means unowned. */
@Serializable
data class ScChangeDto(
    val province: String,
    val from: String,
    val to: String,
)

/**
 * Movement only (empty in other phases): one row per accepted move order, including
 * MoveViaConvoy. [attack] is the strength against the unit in [to], [prevent] against other
 * moves into [to]; in a [headOn] battle the two attacks are compared. When [uncertain] is true
 * the numbers do not explain the outcome (a convoy paradox): show no numbers for [to].
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class MoveStrengthDto(
    val from: String,
    val to: String,
    val nation: String,
    val attack: Int,
    val prevent: Int,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val headOn: Boolean = false,
    val supports: List<String> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val notCounted: List<NotCountedDto> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val uncertain: Boolean = false,
)

/** A successful support left out of [MoveStrengthDto.attack]; `reason`: wouldDislodgeOwn. */
@Serializable
data class NotCountedDto(
    val at: String,
    val reason: String,
)

/** Hold strength of an attacked unit: 0 if it moved away, 1 if its move failed, else 1 + supports. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class HoldStrengthDto(
    val province: String,
    val nation: String,
    val hold: Int,
    val supports: List<String> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val uncertain: Boolean = false,
)

/**
 * What became of one support order; [to] is null for a hold support. `result`: counted, cut,
 * dislodged, notMatched or notCounted; [by] names the cutting or dislodging unit.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class SupportOutcomeDto(
    val at: String,
    val nation: String,
    val unit: String,
    val to: String? = null,
    val result: String,
    val by: String? = null,
    val reason: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val notCutBy: List<NotCutDto> = emptyList(),
)

/** An attack on the supporter that did not cut; `reason`: fromTarget, sameNation, convoyFailed or convoyThroughTarget. */
@Serializable
data class NotCutDto(
    val from: String,
    val reason: String,
)
