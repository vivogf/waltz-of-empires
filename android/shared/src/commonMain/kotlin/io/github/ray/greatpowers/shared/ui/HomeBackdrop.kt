package io.github.ray.greatpowers.shared.ui

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.map.MapView
import io.github.ray.greatpowers.shared.map.MapViewport
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.StateDto
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.coroutines.coroutineContext

/** Dimming of the live map under the Home card. */
const val HOME_DIM = 0.45f

/** Zoom of the Home map relative to cover-width, so it has room to drift on both axes. */
private const val HOME_ZOOM = 1.3f

/** Drift speed of the Home map. */
private val HOME_DRIFT = 14.dp

/**
 * The live map under the Home card (architecture §13): [variant] (the last played one, else
 * classical) with [state] when known, dimmed and drifting slowly. It takes no input: taps and
 * drags on it reach nothing. The drift stops while the system animator duration scale is 0;
 * tests stop it too (it runs as an infinite animation). [dimmed] false leaves out the dim layer
 * (tests compare the two).
 */
@Composable
fun HomeBackdrop(variant: String, state: StateDto?, dimmed: Boolean = true) {
    Box(Modifier.fillMaxSize().testTag("home-map")) {
        val load = rememberMapLoad(variant)
        if (load is MapLoad.Ready) {
            val model = load.model
            val viewport = remember(model) { MapViewport(model.width, model.height, Offset(model.width / 2f, model.height / 2f)) }
            val speed = with(LocalDensity.current) { HOME_DRIFT.toPx() }
            MapView(
                model,
                state ?: emptyState(model.mapId),
                Modifier.fillMaxSize(),
                viewport = viewport,
                interactive = false,
            )
            LaunchedEffect(viewport) {
                snapshotFlow { viewport.viewWidth }.first { it > 0f }
                viewport.gesture(Offset(viewport.viewWidth / 2f, viewport.viewHeight / 2f), Offset.Zero, HOME_ZOOM)
                viewport.settle()
                var dirX = 1f
                var dirY = 1f
                var last = 0L
                var sinceSettle = 0f
                while (true) {
                    val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
                    if (scale == 0f) {
                        // Animations off: no frames at all, only a check now and then.
                        last = 0L
                        delay(1_000)
                        continue
                    }
                    withInfiniteAnimationFrameNanos { now ->
                        if (last != 0L) {
                            val dt = ((now - last) / 1e9f).coerceAtMost(0.1f)
                            val x = viewport.offsetX
                            val y = viewport.offsetY
                            viewport.gesture(Offset.Zero, Offset(-dirX * speed * dt, -dirY * speed * dt * 0.6f), 1f)
                            if (viewport.offsetX == x) dirX = -dirX
                            if (viewport.offsetY == y) dirY = -dirY
                            sinceSettle += dt
                            // Re-bake the overlay tiles for the newly shown area now and then.
                            if (sinceSettle > 2f) {
                                viewport.settle()
                                sinceSettle = 0f
                            }
                        }
                        last = now
                    }
                }
            }
        }
        Box(Modifier.fillMaxSize().then(if (dimmed) Modifier.background(Palette.Ink.copy(alpha = HOME_DIM)) else Modifier).blockMapGestures())
    }
}

/** A board without units or owners: the bare map. */
private fun emptyState(variant: String) = StateDto(
    gameId = "",
    variant = variant,
    seed = 0,
    human = "",
    phase = PhaseDto(1901, "Spring", "Movement"),
    units = emptyList(),
    dislodged = emptyList(),
    supplyCenters = emptyMap(),
    control = emptyMap(),
    scCounts = emptyMap(),
    adjustments = emptyMap(),
    pendingOrders = emptyMap(),
    winner = "",
    finished = false,
    draw = false,
)
