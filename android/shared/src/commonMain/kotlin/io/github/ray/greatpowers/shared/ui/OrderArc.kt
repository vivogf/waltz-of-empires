package io.github.ray.greatpowers.shared.ui

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.map.ArcSide
import io.github.ray.greatpowers.shared.map.MapModel
import io.github.ray.greatpowers.shared.map.MapViewState
import io.github.ray.greatpowers.shared.map.MapViewport
import io.github.ray.greatpowers.shared.map.PieceSizes
import io.github.ray.greatpowers.shared.map.TOKEN_SIZE
import io.github.ray.greatpowers.shared.map.dislodgedCenter
import io.github.ray.greatpowers.shared.map.tokenContentPx
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.orders.Chips
import io.github.ray.greatpowers.shared.orders.baseOf
import io.github.ray.greatpowers.shared.tutorial.spotTarget
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Test tag of the order fan at the selected unit (architecture §13). */
const val ORDER_ARC_TAG = "order-arc"

/**
 * One button of the order fan: an order type, a unit type or a coast, in
 * fan [slot] (0 is the top). A [disabled] button is an order type the unit cannot take: it stays
 * in its slot, greyed, so the other buttons never move.
 */
class ArcChip(
    val tag: String,
    val label: String,
    val icon: AppIcon,
    val onClick: () -> Unit,
    val selected: Boolean = false,
    val role: Role = Role.Button,
    val slot: Int = 0,
    val disabled: Boolean = false,
    /** The label is an action the player must read whole (the cancel of an entered order): no ellipsis. */
    val wideLabel: Boolean = false,
)

/** Diameter of a fan button's disc. */
private val FAN_DISC = 34.dp

/** Side of a fan button's tap area, and the vertical distance between two slots. */
val FAN_HIT = HudGrid.ROW

/** Distance from the unit to the disc centres of the middle slots (across the fan's side). */
private val FAN_X = 44.dp

/** How far the outer slots bend back towards the unit, per [FAN_HIT] of distance from the middle (squared). */
private val FAN_BEND = 14.dp

/** Nearest a disc centre comes to the unit across the side. */
private val FAN_MIN_X = 24.dp

/** Ring radius around the unit that [FAN_X] leaves room for; a bigger token pushes the fan out. */
private val RING_ROOM = 22.dp

/** Margin kept inside the safe drawing area. */
private val SAFE_MARGIN = 8.dp

/** Scale the fan grows from (enter) and shrinks to (exit), about the unit. */
private const val ARC_START_SCALE = 0.92f

/**
 * Room the fan takes across its side of the unit, with labels ([labels]) or icons only: the
 * selection camera keeps this much free map beside the unit (see [LocalArcRoom]).
 */
fun fanDepth(labels: Boolean, fontScale: Float = 1f): Dp = FAN_X + FAN_HIT / 2 + if (labels) fanLabelMax(fontScale) + FAN_LABEL_GAP else 0.dp

/** Widest a fan label gets at [fontScale]: large text keeps a short label whole. */
private fun fanLabelMax(fontScale: Float): Dp = FAN_LABEL_MAX * max(1f, fontScale)

/** Widest a fan label gets at normal text size; a longer one ends in an ellipsis. */
private val FAN_LABEL_MAX = 90.dp

/** Gap between a disc's tap area and its label. */
private val FAN_LABEL_GAP = 6.dp


/** Half the fan's height along its side for four slots: the outer disc centre plus half a tap area. */
val FAN_HALF_SPAN: Dp = FAN_HIT * 1.5f + FAN_HIT / 2

/**
 * What the order fan shows: the buttons of the unit in [base] in [slots] slots on [side] of it,
 * with or without [labels]. [cancel] (its label and action) is offered on every button as an
 * accessibility action, so the entry can be cancelled from the fan alone.
 */
class ArcSpec(
    val base: String,
    val game: StateDto,
    val chips: List<ArcChip>,
    val enabled: Boolean,
    val slots: Int = chips.maxOfOrNull { it.slot + 1 } ?: 0,
    val side: ArcSide = ArcSide.Right,
    val labels: Boolean = true,
    val cancel: Pair<String, () -> Unit>? = null,
)

/**
 * The order fan with its motion (architecture §13, VAL-UI-026): it fades in and grows from 0.92×
 * about the unit in [Motion.ENTER_MS], and fades and shrinks in [Motion.EXIT_MS]. It is keyed by
 * the unit: selecting another unit lets the old fan leave (no touches, no tags) while the new
 * one enters, so no fan stays at the old unit. [arc] null closes it.
 */
@Composable
fun AnimatedOrderArc(model: MapModel, viewport: MapViewport, arc: ArcSpec?, press: PanelPress? = null) {
    // A new fan composes one frame after its selection: the selection recomposes the screen, and
    // that frame plus the fan's first composition cost the OPPO 45-90 ms in one frame.
    var opened by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(arc?.base) {
        // With the animator scale at 0 the fan shows at once (VAL-UI-026 b).
        val instant = coroutineContext[MotionDurationScale]?.scaleFactor == 0f
        if (arc != null && arc.base != opened && !instant) withFrameNanos { }
        opened = arc?.base
    }
    // The fade is each button's own layer alpha, not fadeIn/fadeOut: those fade a full-screen
    // layer offscreen on every frame of the camera move that runs meanwhile.
    AnimatedKeyed(arc?.takeIf { it.base == opened }, { it.base }, EnterTransition.None, ExitTransition.None) { spec, active ->
        val scale = transition.animateFloat(
            transitionSpec = { if (targetState == EnterExitState.Visible) Motion.enter() else Motion.exit() },
            label = "arc-scale",
        ) { if (it == EnterExitState.Visible) 1f else ARC_START_SCALE }
        val alpha = transition.animateFloat(
            transitionSpec = { if (targetState == EnterExitState.Visible) Motion.enter() else Motion.exit() },
            label = "arc-alpha",
        ) { if (it == EnterExitState.Visible) 1f else 0f }
        OrderArc(
            model, spec.game, viewport, spec.base, spec.chips, spec.enabled && active, press,
            slots = spec.slots, side = spec.side, labels = spec.labels, cancel = spec.cancel,
            scale = { scale.value }, alpha = { alpha.value }, active = active,
        )
    }
}

/**
 * Where the fan's unit is on screen: the selected unit's token (in a Retreat phase the
 * dislodged unit's token beside the attacker), else the supply centre of a build, in map view
 * pixels for the transform the viewport has now. Null when the map is not laid out yet.
 */
fun arcAnchor(model: MapModel, game: StateDto, viewport: MapViewport, base: String, tokenPx: Float): Offset? =
    arcAnchor(model, game, viewport.current(), base, tokenPx)

/** [arcAnchor] for the transform [v]. */
fun arcAnchor(model: MapModel, game: StateDto, v: MapViewState, base: String, tokenPx: Float): Offset? {
    if (v.fitScale == 0f) return null
    if (game.phase.type == "Retreat") {
        val d = game.dislodged.firstOrNull { baseOf(it.province) == base }
        if (d != null) {
            val c = dislodgedCenter(model, d.province, v.fitScale, tokenContentPx(tokenPx, v.zoom)) ?: return null
            return Offset(v.offsetX + c.x * v.zoom, v.offsetY + c.y * v.zoom)
        }
    }
    val unit = game.units.firstOrNull { baseOf(it.province) == base }
    val a = (unit?.let { model.unitAnchor(it.province) }) ?: model.scAnchors()[base] ?: model.unitAnchor(base) ?: return null
    return v.mapToView(a.x, a.y)
}

/**
 * Disc centres of a fan of [slots] slots on [side] of a unit at the origin, in dp, for the slots
 * in [used]: slot 0 on top, one [FAN_HIT] apart along the side, the outer ones bent back towards
 * the unit. [push] moves the whole fan away from the unit (a large token at a high zoom).
 */
internal fun fanCentres(slots: Int, used: List<Int>, side: ArcSide, push: Float = 0f): List<Offset> {
    val pitch = FAN_HIT.value
    val mid = (slots - 1) / 2f
    return used.map { s ->
        val along = (s - mid) * pitch
        val across = max(FAN_X.value - FAN_BEND.value * (along / pitch / 1.5f).pow(2), FAN_MIN_X.value) + push
        when (side) {
            ArcSide.Right -> Offset(across, along)
            ArcSide.Left -> Offset(-across, along)
            ArcSide.Bottom -> Offset(along, across)
            ArcSide.Top -> Offset(along, -across)
        }
    }
}

/**
 * The order fan (architecture §13): a gold ring around the unit of [base] and its [chips] in
 * fixed slots on one [side] of it, top to bottom ([fanCentres]). The side never changes: the
 * selection camera keeps room for the fan there ([LocalArcRoom]); while the map moves by hand
 * the fan follows the unit, shifted only as far as needed to stay in the free map area (clear of
 * the HUD panels that cover the map). While the unit is off screen the fan is hidden. Only the
 * buttons take touches; the rest of the map gets every gesture.
 */
@Composable
fun OrderArc(
    model: MapModel,
    game: StateDto,
    viewport: MapViewport,
    base: String,
    chips: List<ArcChip>,
    enabled: Boolean,
    press: PanelPress? = null,
    slots: Int = chips.maxOfOrNull { it.slot + 1 } ?: 0,
    side: ArcSide = ArcSide.Right,
    labels: Boolean = true,
    cancel: Pair<String, () -> Unit>? = null,
    scale: () -> Float = { 1f },
    alpha: () -> Float = { 1f },
    active: Boolean = true,
) {
    val insets = WindowInsets.overlaySafe
    val covers = LocalMapCovers.current
    val origin = remember { floatArrayOf(0f, 0f) }
    val mirrored = side == ArcSide.Left
    Layout(
        content = {
            // The fan's own node covers the ring and the buttons only, never the whole screen.
            Box(if (active) Modifier.testTag(ORDER_ARC_TAG) else Modifier)
            chips.forEach { chip -> key(chip.tag) { FanButton(chip, enabled, press, active, alpha, labels, mirrored, cancel) } }
        },
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { val p = it.positionInRoot(); origin[0] = p.x; origin[1] = p.y }
            .graphicsLayer {
                val s = scale()
                if (s != 1f) {
                    val c = arcAnchor(model, game, viewport, base, TOKEN_SIZE.toPx())
                    if (c != null && size.width > 0f && size.height > 0f) transformOrigin = TransformOrigin(c.x / size.width, c.y / size.height)
                    scaleX = s
                    scaleY = s
                }
            }
            .then(if (active) Modifier else Modifier.clearAndSetSemantics { })
            .drawBehind {
                val c = arcAnchor(model, game, viewport, base, TOKEN_SIZE.toPx()) ?: return@drawBehind
                val r = tokenRadius(viewport.zoom, TOKEN_SIZE.toPx()) + 5.dp.toPx()
                val a = alpha()
                drawCircle(Palette.Gold.copy(alpha = 0.28f), r + 6.dp.toPx(), c, alpha = a)
                drawCircle(Palette.Gold, r, c, alpha = a, style = Stroke(3.dp.toPx()))
            },
    ) { measurables, constraints ->
        val placeables = measurables.drop(1).map { it.measure(Constraints()) }
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val tokenPx = TOKEN_SIZE.toPx()
        val c = arcAnchor(model, game, viewport, base, tokenPx)
        // A unit panned off screen hides the fan; it comes back with the unit. A token cut by the
        // screen edge (its centre just outside) still shows it: the player can see and tap it.
        val token = tokenRadius(viewport.zoom, tokenPx)
        if (c == null || c.x < -token || c.y < -token || c.x > w + token || c.y > h + token) {
            return@Layout layout(constraints.maxWidth, constraints.maxHeight) {}
        }
        val shift = Offset(origin[0], origin[1])
        val panels = covers.rects.map { it.translate(-shift) }
        // A unit under a HUD panel (a unit at the map edge can stay under the side column at any
        // zoom) keeps its fan, the only way to choose its order type: the fan moves into the free
        // area even across the hidden unit.
        val covered = panels.any { it.contains(c) }
        val ring = token + 11.dp.toPx()
        val push = max(0f, ring - RING_ROOM.toPx()) / density
        val centres = fanCentres(slots, chips.map { it.slot }, side, push).map { c + Offset(it.x.dp.toPx(), it.y.dp.toPx()) }
        val half = FAN_HIT.toPx() / 2f
        // The disc sits at the button's unit-side end; the label runs away from the unit.
        val rects = placeables.mapIndexed { i, p ->
            val d = centres[i]
            val left = if (mirrored) d.x + half - p.width else d.x - half
            Rect(left, d.y - half, left + p.width, d.y - half + p.height)
        }
        // Shifted into the map area clear of the HUD panels, never flipped to the other side.
        val m = SAFE_MARGIN.toPx()
        val safe = Rect(
            insets.getLeft(this@Layout, layoutDirection) + m,
            insets.getTop(this@Layout) + m,
            w - insets.getRight(this@Layout, layoutDirection) - m,
            h - insets.getBottom(this@Layout) - m,
        )
        val free = freeMapArea(Rect(0f, 0f, w, h), safe, panels, m)
        // The fan stays on its side of its unit while the free area has room there.
        val dx = if (rects.isEmpty()) 0f else {
            val lo = rects.minOf { it.left }
            val hi = rects.maxOf { it.right }
            val want = into(lo, hi, free.left, free.right)
            val side = if (mirrored) min(want, c.x - ring - hi) else max(want, c.x + ring - lo)
            // Buttons under a panel cannot be tapped: without room on its side the fan goes into
            // the free area even over its unit (the camera normally keeps that room).
            val fits = lo + side >= free.left - 0.5f && hi + side <= free.right + 0.5f
            val kept = if (!covered && fits) side else want
            kept.coerceAtLeast(safe.left - lo).coerceAtMost(safe.right - hi)
        }
        val dy = if (rects.isEmpty()) 0f else into(rects.minOf { it.top }, rects.maxOf { it.bottom }, free.top, free.bottom)
        val placed = rects.map { it.translate(dx, dy) }
        val bounds = placed.fold(Rect(c.x - ring, c.y - ring, c.x + ring, c.y + ring)) { a, r ->
            Rect(min(a.left, r.left), min(a.top, r.top), max(a.right, r.right), max(a.bottom, r.bottom))
        }
        // Whole pixels outward, so every button (placed at rounded positions) lies inside the node.
        val left = floor(bounds.left).toInt() - 1
        val top = floor(bounds.top).toInt() - 1
        val marker = measurables.first().measure(
            Constraints.fixed((ceil(bounds.right).toInt() + 1 - left).coerceAtLeast(1), (ceil(bounds.bottom).toInt() + 1 - top).coerceAtLeast(1)),
        )
        layout(constraints.maxWidth, constraints.maxHeight) {
            marker.place(left, top)
            placeables.forEachIndexed { i, p -> p.place(placed[i].left.roundToInt(), placed[i].top.roundToInt()) }
        }
    }
}

/** The shift that brings the span [lo]..[hi] inside [min]..[max]; a span too long for it keeps its start at [min]. */
private fun into(lo: Float, hi: Float, min: Float, max: Float): Float = when {
    max <= min -> 0f
    hi - lo > max - min || lo < min -> min - lo
    hi > max -> max - hi
    else -> 0f
}

/** Radius of a unit token on screen at [zoom] (tokens grow slowly with zoom). */
private fun tokenRadius(zoom: Float, tokenPx: Float): Float = tokenPx * PieceSizes.screenScale(zoom) / 2f

/**
 * One fan button: a [FAN_DISC] disc in a [FAN_HIT] square tap area and, with [labels], its label
 * on the side away from the unit ([mirrored]: the fan is left of the unit). The whole row takes
 * the tap. A disabled button is greyed and lets touches through to the map.
 */
@Composable
private fun FanButton(chip: ArcChip, enabled: Boolean, press: PanelPress?, active: Boolean, alpha: () -> Float, labels: Boolean, mirrored: Boolean, cancel: Pair<String, () -> Unit>?) {
    val on = chip.selected
    val disc = if (on) Palette.Gold else Glass.FillHigh
    val tint = if (on) Palette.GoldInk else Palette.Text
    val dim = if (chip.disabled) 0.32f else 1f
    Row(
        Modifier
            .graphicsLayer { this.alpha = alpha() * dim }
            .height(FAN_HIT)
            // A greyed button has no pointer input at all: a touch on it reaches the map (a
            // neighbouring unit under it stays tappable).
            .then(if (press != null && !chip.disabled) Modifier.trackPress(press) else Modifier)
            .clip(RoundedCornerShape(FAN_HIT / 2))
            .semantics(mergeDescendants = true) {
                role = chip.role
                if (chip.role == Role.Tab) selected = chip.selected
                if (!labels) contentDescription = chip.label
                if (chip.disabled) disabled()
                if (cancel != null && enabled) customActions = listOf(CustomAccessibilityAction(cancel.first) { cancel.second(); true })
            }
            .then(if (chip.disabled) Modifier else Modifier.clickable(enabled = enabled, onClick = chip.onClick))
            // A leaving fan keeps no tag and no spotlight target: the new fan may show the same button.
            .then(if (active) Modifier.testTag(chip.tag).spotTarget(chip.tag) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (labels && mirrored) FanLabel(chip.label, on, chip.wideLabel, Modifier.padding(start = FAN_LABEL_GAP))
        Box(Modifier.size(FAN_HIT), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(FAN_DISC)
                    .background(disc, CircleShape)
                    // A dark ring keeps a selected gold disc apart from light parchment behind it.
                    .border(if (on) BorderStroke(1.5.dp, Palette.Ink) else BorderStroke(1.dp, Palette.Line), CircleShape),
                contentAlignment = Alignment.Center,
            ) { AppIconView(chip.icon, tint, Modifier.size(HudGrid.ICON)) }
        }
        if (labels && !mirrored) FanLabel(chip.label, on, chip.wideLabel, Modifier.padding(end = FAN_LABEL_GAP))
    }
}

@Composable
private fun FanLabel(label: String, on: Boolean, wide: Boolean, modifier: Modifier) {
    Text(
        label,
        style = HudText.small,
        color = if (on) Palette.GoldInk else Palette.Text,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            // A wide label (the cancel action) keeps its whole text; the fan shifts to stay on screen.
            .then(if (wide) Modifier else Modifier.widthIn(max = fanLabelMax(LocalDensity.current.fontScale)))
            .background(if (on) Palette.Gold else Glass.Fill, RoundedCornerShape(HudGrid.RADIUS))
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/** The icon of an order button. */
fun chipIcon(chip: String): AppIcon = when (chip) {
    Chips.MOVE -> AppIcon.Arrow
    Chips.HOLD -> AppIcon.Shield
    Chips.SUPPORT -> AppIcon.Support
    Chips.CONVOY -> AppIcon.Ship
    Chips.RETREAT -> AppIcon.Back
    Chips.BUILD -> AppIcon.Plus
    Chips.DISBAND -> AppIcon.Close
    else -> AppIcon.Check
}

/** The icon of a non-order choice (unit type or coast). */
fun choiceIcon(token: String): AppIcon = when (token) {
    "Army" -> AppIcon.Swords
    "Fleet" -> AppIcon.Ship
    else -> AppIcon.Ship
}
