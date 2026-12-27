package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import kotlin.math.abs

/**
 * Pinch-zoom and drag. Unlike `detectTransformGestures`, the motion made before the touch slop
 * is passed is applied too, so the zoom of a pinch equals the ratio of the finger spans and a
 * drag moves the map by exactly the finger movement. [onEnd] runs when the last finger lifts
 * after a gesture. [onDown] runs when the first finger goes down. [onTap] gets the touch-down
 * position of a one-finger touch that never passed the slop. Taps are not consumed.
 */
suspend fun PointerInputScope.detectMapGestures(
    onGesture: (centroid: Offset, pan: Offset, zoom: Float) -> Unit,
    onEnd: () -> Unit,
    onTap: (Offset) -> Unit = {},
    onDown: () -> Unit = {},
) {
    awaitEachGesture {
        var zoom = 1f
        var pan = Offset.Zero
        var pastSlop = false
        var multiTouch = false
        var canceled: Boolean
        val slop = viewConfiguration.touchSlop
        val down = awaitFirstDown(requireUnconsumed = false).position
        onDown()
        do {
            val event = awaitPointerEvent()
            canceled = event.changes.any { it.isConsumed }
            if (event.changes.size > 1) multiTouch = true
            if (!canceled) {
                val zoomChange = event.calculateZoom()
                val panChange = event.calculatePan()
                if (!pastSlop) {
                    zoom *= zoomChange
                    pan += panChange
                    val centroidSize = event.calculateCentroidSize(useCurrent = false)
                    if (abs(1 - zoom) * centroidSize > slop || pan.getDistance() > slop) {
                        pastSlop = true
                        onGesture(event.calculateCentroid(useCurrent = true), pan, zoom)
                    }
                } else if (zoomChange != 1f || panChange != Offset.Zero) {
                    onGesture(event.calculateCentroid(useCurrent = true), panChange, zoomChange)
                }
                if (pastSlop) event.changes.forEach { if (it.positionChanged()) it.consume() }
            }
        } while (!canceled && event.changes.any { it.pressed })
        if (pastSlop) onEnd() else if (!canceled && !multiTouch) onTap(down)
    }
}

/** The desktop window enables wheel zoom for maps that accept input. */
val LocalMapWheelZoom = staticCompositionLocalOf { false }

internal fun Modifier.mapWheelZoom(viewport: MapViewport): Modifier = pointerInput(viewport) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            if (event.type != PointerEventType.Scroll) continue
            val change = event.changes.firstOrNull() ?: continue
            val scroll = change.scrollDelta.y
            if (change.isConsumed || !scroll.isFinite() || scroll == 0f) continue
            viewport.wheelZoom(change.position, scroll)
            change.consume()
        }
    }
}
