package io.github.ray.greatpowers.shared.map

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ray.greatpowers.shared.tutorial.spotTarget
import io.github.ray.greatpowers.shared.ui.AppIcon
import io.github.ray.greatpowers.shared.ui.AppIconView
import kotlin.math.roundToInt

/** Diameter of a target dot on screen. */
internal val TARGET_DOT = 26.dp

/** A tap this close to a target dot's centre picks that target (a coast of a split province too). */
internal val TARGET_DOT_HIT = 22.dp

private val DotInk = Color(0xFF1D1708)

/**
 * The pulse of the target highlight: 0..1 and back every 1.6 s while [active], 0 otherwise.
 * It runs as an infinite animation, so Compose tests with an auto-advancing clock see it still;
 * a test that stops the clock before the targets appear sees it move.
 */
@Composable
internal fun rememberTargetPulse(active: Boolean): State<Float> {
    val pulse = remember { Animatable(0f) }
    LaunchedEffect(active) {
        if (!active) {
            pulse.snapTo(0f)
            return@LaunchedEffect
        }
        pulse.animateTo(1f, infiniteRepeatable(tween(800), RepeatMode.Reverse))
    }
    return pulse.asState()
}

/** Screen centre (map view pixels) of the dot of target [node]. */
internal fun targetDotCenter(model: MapModel, node: String, view: MapViewState): Offset? {
    val a = model.unitAnchor(node) ?: model.unitAnchor(node.substringBefore('/')) ?: return null
    return view.mapToView(a.x, a.y)
}

/** Places a target's layer (its dot or its label) centred on the dot of [node]; it follows the map transform in the placement step only. */
private fun Modifier.atTargetDot(model: MapModel, node: String, viewport: MapViewport): Modifier =
    layout { measurable, constraints ->
        val p = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
        layout(p.width, p.height) {
            val c = targetDotCenter(model, node, viewport.current()) ?: return@layout
            p.place((c.x - p.width / 2f).roundToInt(), (c.y - p.height / 2f).roundToInt())
        }
    }

/**
 * A pulsing gold dot with a name label on every target of the current pick (architecture §13).
 * Each dot is the accessible node `target:<node>` when [accessible] (the orders sheet's list is
 * closed); its click picks the target. The node's bounds are the dot itself, so its centre is
 * the dot's centre; the label above it is the node's text. Touches go through to the map, which
 * hit-tests the dots ([TARGET_DOT_HIT]). A target in [convoy] (node to its spoken description,
 * e.g. "Norway, via convoy") is reached only by convoy: a dashed ring with a ship instead of the
 * dot's centre, and the description as the node's content description next to its text.
 *
 * Every dot is drawn first and every label (`target-label:<node>`, silent for TalkBack) after
 * them, so a target's dot never covers another target's label (seen on the store screenshot of
 * London's Move targets: Yorkshire's ring over "Wales").
 */
@Composable
internal fun TargetDots(
    model: MapModel,
    dots: Map<String, String>,
    viewport: MapViewport,
    pulse: State<Float>,
    accessible: Boolean,
    convoy: Map<String, String> = emptyMap(),
    onTarget: (String) -> Unit,
) {
    dots.forEach { (node, label) ->
        key(node) {
            val viaConvoy = convoy[node]
            Box(
                Modifier
                    .atTargetDot(model, node, viewport)
                    .then(
                        if (accessible) {
                            Modifier.semantics {
                                role = Role.Button
                                text = AnnotatedString(label)
                                if (viaConvoy != null) contentDescription = viaConvoy
                                onClick { onTarget(node); true }
                            }.testTag("target:$node")
                        } else {
                            Modifier.clearAndSetSemantics {}
                        },
                    )
                    .size(TARGET_DOT)
                    .spotTarget("target:$node")
                    .drawBehind {
                        val p = pulse.value
                        val r = size.minDimension / 2f
                        drawCircle(TargetColor.copy(alpha = 0.25f + 0.25f * p), r * (0.75f + 0.25f * p))
                        if (viaConvoy == null) {
                            drawCircle(TargetColor, r * (0.62f + 0.3f * p), style = Stroke(2.dp.toPx()))
                            drawCircle(DotInk.copy(alpha = 0.6f), r * 0.26f)
                            drawCircle(Color.White, r * 0.18f)
                        } else {
                            val dash = 3.dp.toPx()
                            drawCircle(TargetColor, r * (0.62f + 0.3f * p), style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash))))
                            drawCircle(DotInk.copy(alpha = 0.6f), r * 0.42f)
                        }
                    },
            ) {
                if (viaConvoy != null) AppIconView(AppIcon.Ship, Color.White, Modifier.align(Alignment.Center).size(14.dp))
            }
        }
    }
    dots.forEach { (node, label) ->
        key(node) {
            Box(Modifier.atTargetDot(model, node, viewport).size(TARGET_DOT)) {
                Text(
                    label,
                    style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFF4EBD8)),
                    maxLines = 1,
                    modifier = Modifier
                        .testTag("target-label:$node")
                        .clearAndSetSemantics {}
                        // Above the dot, centred on it, outside the dot's own bounds.
                        .layout { measurable, _ ->
                            val p = measurable.measure(androidx.compose.ui.unit.Constraints())
                            layout(0, 0) {
                                val gap = 4.dp.roundToPx()
                                p.place((TARGET_DOT.roundToPx() - p.width) / 2, -p.height - gap)
                            }
                        }
                        .background(Color(0xE6161F2F), CircleShape)
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                )
            }
        }
    }
}
