package io.github.ray.greatpowers

/**
 * A Friends snapshot earns a turn cue only when the same game's phase step advances from an
 * already running game. Opening, reopening, reconnecting (even if the step advanced while the
 * client was offline), duplicate responses and ready/status changes at the same step do not
 * replay a cue.
 */
internal fun friendsTurnAdvanced(
    previousId: String?,
    previousStep: Int,
    nextId: String,
    nextStep: Int,
    reconnected: Boolean = false,
): Boolean =
    !reconnected && previousId == nextId && previousStep > 0 && nextStep > previousStep

/** A slower response for the same game must not move that room's snapshot back a step. */
internal fun friendsSnapshotStale(
    previousId: String?,
    previousStep: Int,
    nextId: String,
    nextStep: Int,
): Boolean = previousId == nextId && nextStep < previousStep
