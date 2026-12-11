package io.github.ray.greatpowers.shared.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Semantics of a scrolling sheet column: true while its bottom-edge fade shows (more below). */
val ScrollCueKey = SemanticsPropertyKey<Boolean>("ScrollCue")
private var SemanticsPropertyReceiver.scrollCue by ScrollCueKey

/** Height of the bottom-edge fade. */
val ScrollCueHeight = 28.dp

/**
 * The scroll cue of a sheet (S8 rulings): while [scroll] can move further down, the content
 * fades out over its bottom [ScrollCueHeight], so a row cut at the edge reads as "more below".
 * Apply it before the `verticalScroll` of the same column.
 */
@Composable
fun Modifier.bottomScrollCue(scroll: ScrollState): Modifier {
    val more = scroll.canScrollForward
    return this
        .semantics { scrollCue = more }
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            if (more) {
                val h = ScrollCueHeight.toPx().coerceAtMost(size.height)
                drawRect(
                    Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = size.height - h, endY = size.height),
                    topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - h),
                    size = androidx.compose.ui.geometry.Size(size.width, h),
                    blendMode = BlendMode.DstIn,
                )
            }
        }
}
