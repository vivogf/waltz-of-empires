package io.github.ray.greatpowers.shared.map

import androidx.compose.runtime.compositionLocalOf

/** The player's «Relief near» setting: off keeps the paper style B at every zoom. */
val LocalReliefNear = compositionLocalOf { false }

/** Opacity of the terrain style A and the paper style B at one zoom; they always sum to 1. */
data class Crossfade(val alphaA: Float, val alphaB: Float)

/**
 * B is fully shown at or below this zoom: the map stays a paper map through every view of
 * several countries, the opening view (cover-width, about 2.1× on a phone) included.
 */
const val CROSSFADE_B_FULL_ZOOM = 2.2f

/** A is fully shown at or above this zoom: the screen shows about one country. */
const val CROSSFADE_A_FULL_ZOOM = 3.1f

/** Linear crossfade between the paper style (zoomed out) and the terrain style (zoomed in). */
fun crossfade(zoom: Float, reliefNear: Boolean): Crossfade {
    if (!reliefNear) return Crossfade(alphaA = 0f, alphaB = 1f)
    val t = ((zoom - CROSSFADE_B_FULL_ZOOM) / (CROSSFADE_A_FULL_ZOOM - CROSSFADE_B_FULL_ZOOM)).coerceIn(0f, 1f)
    return Crossfade(alphaA = t, alphaB = 1f - t)
}
