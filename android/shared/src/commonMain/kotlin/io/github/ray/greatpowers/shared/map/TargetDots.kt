package io.github.ray.greatpowers.shared.map

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.positionInRoot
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
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ray.greatpowers.shared.tutorial.spotTarget
import io.github.ray.greatpowers.shared.ui.AppIcon
import io.github.ray.greatpowers.shared.ui.AppIconView
import io.github.ray.greatpowers.shared.ui.LocalHudRects
import io.github.ray.greatpowers.shared.ui.PROMPT_PILL_TAG
import kotlin.math.roundToInt

/** Diameter of a target dot on screen. */
internal val TARGET_DOT = 26.dp

/** A tap this close to a target dot's centre picks that target (a coast of a split province too). */
internal val TARGET_DOT_HIT = 22.dp

private val DotInk = Color(0xFF1D1708)
private val DotReach = PieceReach(0.5f, 0.5f, 0.5f, 0.5f)
private val NamePanels = listOf("rail", "top-bar", PROMPT_PILL_TAG)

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

/** The dot of [node] follows the map transform in placement only. */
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
 * the dot's centre; its name is the node's text. Touches go through to the map, which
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
    selected: String? = null,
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
    val hud = LocalHudRects.current
    val nodes = dots.keys.toList()
    Layout(
        modifier = Modifier.fillMaxSize(),
        content = {
            for ((node, label) in dots) key(node) {
                Text(
                    label,
                    style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFF4EBD8)),
                    maxLines = 1,
                    modifier = Modifier
                        .testTag("target-label:$node")
                        .clearAndSetSemantics {}
                        .background(Color(0xE6161F2F), CircleShape)
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                )
            }
        },
    ) { measurables, constraints ->
        val names = measurables.map { it.measure(Constraints()) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            // Read the transform in placement only. The names share the end-of-turn
            // placement rule to keep clear of panels, dots and earlier names.
            val view = viewport.current()
            val origin = coordinates?.positionInRoot() ?: Offset.Zero
            val panels = NamePanels.mapNotNull { hud?.rects?.get(it)?.translate(-origin) }
            val screen = Rect(0f, 0f, constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
            val dot = TARGET_DOT.toPx()
            val gap = 4.dp.toPx()
            val points = nodes.map { targetDotCenter(model, it, view) }
            val dotsOnMap = points.filterNotNull().toMutableList()
            selected?.let { targetDotCenter(model, it, view) }?.let { dotsOnMap += it }
            val placed = ArrayList<Rect>(names.size)
            val obstacles = targetNameObstacles(dotsOnMap, dot, placed, 1.dp.toPx())
            for ((i, name) in names.withIndex()) {
                val at = points[i] ?: continue
                val size = Size(name.width.toFloat(), name.height.toFloat())
                val above = Rect(Offset(at.x - size.width / 2f, at.y - dot / 2f - gap - size.height), size)
                val clear = screen.contains(above.topLeft) && screen.contains(above.bottomRight) &&
                    panels.none { it.overlaps(above) } && obstacles.pieces.none { it.overlaps(above) } &&
                    placed.none { it.inflate(obstacles.pillGap).overlaps(above) }
                val r = if (clear || !screen.contains(at) || panels.any { it.contains(at) }) {
                    above
                } else {
                    endNamePill(at, size, true, dot, DotReach, obstacles, gap, panels, screen, preferClearPieces = true)
                }
                placed += r
                name.place(r.left.roundToInt(), r.top.roundToInt())
            }
        }
    }
}

internal fun targetNameObstacles(dots: List<Offset>, diameter: Float, placed: List<Rect>, gap: Float) =
    PillObstacles(
        pieces = dots.map { pieceBox(it, DotReach, diameter) },
        pills = placed,
        pillGap = gap,
    )
