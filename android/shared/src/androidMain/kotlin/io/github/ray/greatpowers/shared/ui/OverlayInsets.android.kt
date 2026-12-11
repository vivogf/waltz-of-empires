package io.github.ray.greatpowers.shared.ui

import android.os.Build
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.LayoutDirection

// Bars hidden by immersive mode report zero insets, and a bar an edge swipe shows for a moment
// overlays the app without changing them, so in immersive mode this is the cutout alone.
actual val WindowInsets.Companion.overlaySafe: WindowInsets
    @Composable get() = WindowInsets.safeDrawing

actual val cutoutRects: List<Rect>
    @Composable get() {
        val view = LocalView.current
        val density = LocalDensity.current
        // Read through the Compose insets, so a rotation that moves the cutout recomposes.
        val cut = WindowInsets.displayCutout
        val key = listOf(cut.getLeft(density, LayoutDirection.Ltr), cut.getTop(density), cut.getRight(density, LayoutDirection.Ltr), cut.getBottom(density))
        return remember(view, key) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                emptyList()
            } else {
                view.rootWindowInsets?.displayCutout?.boundingRects.orEmpty().map { Rect(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()) }
            }
        }
    }
