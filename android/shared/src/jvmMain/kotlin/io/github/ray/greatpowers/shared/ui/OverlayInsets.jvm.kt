package io.github.ray.greatpowers.shared.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Rect

actual val WindowInsets.Companion.overlaySafe: WindowInsets
    @Composable get() = LocalTestInsets.current ?: WindowInsets.safeDrawing

actual val cutoutRects: List<Rect>
    @Composable get() = LocalTestCutouts.current
