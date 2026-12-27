package io.github.ray.greatpowers.shared.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.back
import io.github.ray.greatpowers.shared.resources.close
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/** Overlay motion (architecture §13): 200–300 ms. Compose scales it by the system animator duration scale. */
object Motion {
    const val ENTER_MS = 250
    const val EXIT_MS = 220

    fun <T> enter(): FiniteAnimationSpec<T> = tween(ENTER_MS, easing = FastOutSlowInEasing)
    fun <T> exit(): FiniteAnimationSpec<T> = tween(EXIT_MS, easing = FastOutSlowInEasing)
}

val GlassBorder = BorderStroke(1.dp, Palette.Gold.copy(alpha = 0.42f))

/**
 * Makes a glass surface the target of every pointer event inside its bounds, so a tap or drag
 * on it never reaches the map below; outside its bounds the map gets the events as usual.
 */
fun Modifier.blockMapGestures(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope { while (true) awaitPointerEvent() }
}

/** Dark glass with the theme's light content colour. */
@Composable
fun Glass(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(22.dp),
    high: Boolean = false,
    blockMap: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier
            .then(if (blockMap) Modifier.blockMapGestures() else Modifier)
            .background(if (high) Glass.FillHigh else Glass.Fill, shape)
            .border(GlassBorder, shape),
    ) {
        CompositionLocalProvider(LocalContentColor provides Palette.Text) { content() }
    }
}

/** A glass card with padding and a column layout. */
@Composable
fun GlassCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Glass(modifier) { Column(Modifier.padding(24.dp), content = content) }
}

/** A rounded glass pill (phase pill, prompt, skip). */
@Composable
fun GlassPill(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Glass(modifier.heightIn(min = 48.dp), shape = CircleShape) {
        Row(
            Modifier.align(Alignment.Center).padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

/** A round glass button of at least 48 dp (menu, close); [gold] makes it the primary action. */
@Composable
fun RoundFab(
    onClick: () -> Unit,
    icon: AppIcon,
    description: String,
    modifier: Modifier = Modifier,
    size: Dp = 52.dp,
    gold: Boolean = false,
) {
    val tint = if (gold) Palette.GoldInk else Palette.Text
    Box(
        modifier
            .size(size)
            .blockMapGestures()
            .background(if (gold) Palette.Gold else Glass.FillHigh, CircleShape)
            .border(if (gold) BorderStroke(0.dp, Color.Transparent) else BorderStroke(1.dp, Palette.Line), CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { AppIconView(icon, tint, Modifier.size(24.dp)) }
}

/** A selectable glass chip. */
@Composable
fun GlassChip(selected: Boolean, onClick: () -> Unit, label: String, modifier: Modifier = Modifier) {
    val shape = CircleShape
    Box(
        modifier
            .sizeIn(minHeight = 48.dp)
            .blockMapGestures()
            .background(if (selected) Palette.Gold else Glass.FillHigh, shape)
            .border(if (selected) BorderStroke(0.dp, Color.Transparent) else BorderStroke(1.dp, Palette.Line), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (selected) Palette.GoldInk else Palette.Text, style = MaterialTheme.typography.labelLarge)
    }
}

enum class SheetSide { Right, Bottom }

/** Reserve at the top-end of a [GlassSheet] so [SheetHeader] clears its close button. */
internal val LocalSheetCloseReserve = compositionLocalOf { 0.dp }

/**
 * A glass sheet over the map, tagged [tag] (`sheet:<name>`). It has a close control
 * (`btn:close-sheet`) and closes when dragged towards its edge by more than a third of its size.
 */
@Composable
fun GlassSheet(
    tag: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    side: SheetSide = SheetSide.Bottom,
    content: @Composable BoxScope.() -> Unit,
) {
    val drag = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val close by rememberUpdatedState(onClose)
    val extent = remember { floatArrayOf(1f) }
    val orientation = if (side == SheetSide.Right) Orientation.Horizontal else Orientation.Vertical
    val state = rememberDraggableState { d -> scope.launch { drag.snapTo((drag.value + d).coerceAtLeast(0f)) } }
    Glass(
        modifier
            .offset { if (side == SheetSide.Right) IntOffset(drag.value.roundToInt(), 0) else IntOffset(0, drag.value.roundToInt()) }
            .onSizeChanged { extent[0] = (if (side == SheetSide.Right) it.width else it.height).toFloat().coerceAtLeast(1f) }
            .testTag(tag),
        shape = RoundedCornerShape(24.dp),
        high = true,
    ) {
        // Below the content: drags that no scrolling content takes move the sheet.
        Box(
            Modifier.matchParentSize().draggable(
                state,
                orientation,
                onDragStopped = {
                    if (drag.value > extent[0] / 3f) close() else scope.launch { drag.animateTo(0f, Motion.exit()) }
                },
            ),
        )
        CompositionLocalProvider(LocalSheetCloseReserve provides 52.dp) {
            content()
        }
        RoundFab(
            onClick = onClose,
            icon = AppIcon.Close,
            description = stringResource(Res.string.close),
            size = 48.dp,
            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).testTag("btn:close-sheet"),
        )
    }
}

/** Icons drawn by the project on a 24-unit grid, after the mockup's inline SVG symbols. */
enum class AppIcon { Menu, Close, Plus, Bookmark, Bulb, Sliders, Book, People, Play, Home, Bug, Back, Trash, Check, Crown, Shield, Arrow, Support, Ship, Swords, List, Eye, EyeOff }

@Composable
fun AppIconView(icon: AppIcon, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val k = size.minDimension / 24f
        scale(k, k, pivot = Offset.Zero) {
            val stroke = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            fun line(vararg p: Float) {
                val path = Path().apply {
                    moveTo(p[0], p[1])
                    var i = 2
                    while (i < p.size) {
                        lineTo(p[i], p[i + 1])
                        i += 2
                    }
                }
                drawPath(path, tint, style = stroke)
            }
            fun circle(x: Float, y: Float, r: Float) = drawCircle(tint, r, Offset(x, y), style = stroke)
            when (icon) {
                AppIcon.Menu -> { line(4f, 7f, 20f, 7f); line(4f, 12f, 20f, 12f); line(4f, 17f, 20f, 17f) }
                AppIcon.Close -> { line(6.5f, 6.5f, 17.5f, 17.5f); line(17.5f, 6.5f, 6.5f, 17.5f) }
                AppIcon.Plus -> { line(12f, 5f, 12f, 19f); line(5f, 12f, 19f, 12f) }
                AppIcon.Bookmark -> line(7f, 3.5f, 17f, 3.5f, 18f, 4.5f, 18f, 20.5f, 12f, 16.5f, 6f, 20.5f, 6f, 4.5f, 7f, 3.5f)
                AppIcon.Bulb -> {
                    line(9.5f, 18f, 14.5f, 18f); line(10.5f, 21f, 13.5f, 21f)
                    circle(12f, 9f, 5.5f); line(9.5f, 14f, 9.5f, 16f); line(14.5f, 14f, 14.5f, 16f)
                }
                AppIcon.Sliders -> {
                    line(4f, 7f, 13f, 7f); line(17f, 7f, 20f, 7f); line(4f, 17f, 7f, 17f); line(11f, 17f, 20f, 17f)
                    circle(15f, 7f, 2.2f); circle(9f, 17f, 2.2f)
                }
                AppIcon.Book -> {
                    line(12f, 6.5f, 8f, 4.6f, 4f, 5f, 4f, 19f, 8f, 18.6f, 12f, 20.5f, 16f, 18.6f, 20f, 19f, 20f, 5f, 16f, 4.6f, 12f, 6.5f)
                    line(12f, 6.5f, 12f, 20.5f)
                }
                AppIcon.People -> {
                    circle(9f, 8f, 3.2f); line(3.5f, 19.5f, 6f, 15.5f, 9f, 14.5f, 12f, 15.5f, 14.5f, 19.5f)
                    line(15.5f, 5.2f, 17.5f, 8f, 15.5f, 10.8f); line(17.5f, 14.6f, 20.5f, 19.5f)
                }
                AppIcon.Play -> drawPath(Path().apply { moveTo(7f, 4.5f); lineTo(7f, 19.5f); lineTo(19.5f, 12f); close() }, tint)
                AppIcon.Home -> { line(4f, 11f, 12f, 4f, 20f, 11f); line(6.5f, 9.5f, 6.5f, 20f, 17.5f, 20f, 17.5f, 9.5f); line(10f, 20f, 10f, 15f, 14f, 15f, 14f, 20f) }
                AppIcon.Bug -> {
                    circle(12f, 13f, 5f); line(12f, 8f, 12f, 18f); line(4f, 13f, 7f, 13f); line(17f, 13f, 20f, 13f)
                    line(6f, 7f, 8.5f, 9.5f); line(18f, 7f, 15.5f, 9.5f)
                }
                AppIcon.Back -> { line(19f, 12f, 5f, 12f); line(11f, 6f, 5f, 12f, 11f, 18f) }
                AppIcon.Trash -> {
                    line(4.5f, 6.5f, 19.5f, 6.5f); line(9.5f, 6.5f, 9.5f, 4f, 14.5f, 4f, 14.5f, 6.5f)
                    line(6.5f, 6.5f, 7.5f, 20f, 16.5f, 20f, 17.5f, 6.5f); line(10.5f, 10f, 10.5f, 16.5f); line(13.5f, 10f, 13.5f, 16.5f)
                }
                AppIcon.Check -> line(5f, 12.5f, 10f, 17.5f, 19f, 7f)
                AppIcon.List -> {
                    circle(5f, 7f, 1f); circle(5f, 12f, 1f); circle(5f, 17f, 1f)
                    line(9f, 7f, 20f, 7f); line(9f, 12f, 20f, 12f); line(9f, 17f, 20f, 17f)
                }
                AppIcon.Eye -> {
                    line(2.5f, 12f, 7f, 7f, 12f, 5.5f, 17f, 7f, 21.5f, 12f, 17f, 17f, 12f, 18.5f, 7f, 17f, 2.5f, 12f)
                    circle(12f, 12f, 3f)
                }
                AppIcon.EyeOff -> {
                    line(2.5f, 12f, 7f, 7f, 12f, 5.5f, 17f, 7f, 21.5f, 12f, 17f, 17f, 12f, 18.5f, 7f, 17f, 2.5f, 12f)
                    circle(12f, 12f, 3f)
                    line(4f, 20f, 20f, 4f)
                }
                AppIcon.Arrow -> { line(5f, 12f, 19f, 12f); line(13f, 6f, 19f, 12f, 13f, 18f) }
                AppIcon.Support -> { line(12f, 20f, 12f, 8f); line(6.5f, 13.5f, 12f, 8f, 17.5f, 13.5f); line(6f, 4f, 18f, 4f) }
                AppIcon.Ship -> {
                    line(3.5f, 15f, 20.5f, 15f, 18f, 19.5f, 6f, 19.5f, 3.5f, 15f)
                    line(12f, 4f, 12f, 15f); line(12f, 5f, 18f, 12.5f, 12f, 12.5f)
                }
                AppIcon.Swords -> {
                    line(5f, 5f, 16f, 16f); line(19f, 5f, 8f, 16f)
                    line(13.5f, 18.5f, 18.5f, 13.5f); line(5.5f, 13.5f, 10.5f, 18.5f)
                }
                AppIcon.Crown -> {
                    line(4f, 17f, 3.5f, 7.5f, 8.5f, 11.5f, 12f, 5f, 15.5f, 11.5f, 20.5f, 7.5f, 20f, 17f, 4f, 17f)
                    line(4f, 20f, 20f, 20f)
                }
                AppIcon.Shield -> drawPath(
                    Path().apply {
                        moveTo(12f, 2.5f); lineTo(20f, 5.5f); lineTo(20f, 11f)
                        cubicTo(20f, 16f, 16.5f, 19.5f, 12f, 21.5f); cubicTo(7.5f, 19.5f, 4f, 16f, 4f, 11f)
                        lineTo(4f, 5.5f); close()
                    },
                    tint,
                )
            }
        }
    }
}

/**
 * Where the open overlays lie on the screen (root coordinates), so a tap outside the top one
 * can close it. Sheets report themselves with [reportOverlayBounds].
 */
class OverlayBounds {
    val rects = mutableStateMapOf<Overlay, Rect>()
}

val LocalOverlayBounds = staticCompositionLocalOf<OverlayBounds?> { null }

/** Reports this element's bounds as those of [overlay] to [LocalOverlayBounds]. */
fun Modifier.reportOverlayBounds(overlay: Overlay): Modifier = composed {
    val bounds = LocalOverlayBounds.current
    if (bounds == null) {
        Modifier
    } else {
        DisposableEffect(bounds, overlay) { onDispose { bounds.rects.remove(overlay) } }
        Modifier.onGloballyPositioned { bounds.rects[overlay] = it.boundsInRoot() }
    }
}

/**
 * Offers every single tap that reaches this element to [onTap] (position in this element) before
 * any child sees it. When [onTap] returns true the tap is consumed, so nothing below (the map)
 * acts on it. A tap an outer [dismissTaps] already consumed is not offered again, so one tap
 * closes one layer: the menu over the orders sheet closes alone. Drags and pinches pass on untouched.
 */
fun Modifier.dismissTaps(onTap: (Offset) -> Boolean): Modifier = composed {
    val current by rememberUpdatedState(onTap)
    Modifier.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val slop = viewConfiguration.touchSlop
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.size > 1) break
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if ((change.position - down.position).getDistance() > slop) break
                if (!change.pressed) {
                    if (!change.isConsumed && current(change.position)) change.consume()
                    break
                }
            }
        }
    }
}

/**
 * Header of a sheet: the back arrow (`btn:back`) and the title in EB Garamond, then [trailing].
 * When the title's widest word and [trailing] do not fit on one row, [trailing] goes on a row
 * of its own under the title; the title never breaks inside a word.
 */
@Composable
fun SheetHeader(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    titleTag: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val backLabel = stringResource(Res.string.back)
    val style = MaterialTheme.typography.headlineSmall
    val measurer = rememberTextMeasurer()
    val closeReserve = LocalSheetCloseReserve.current
    SubcomposeLayout(modifier.fillMaxWidth().heightIn(min = 56.dp)) { c ->
        val gap = 12.dp.roundToPx()
        val firstRowWidth = (c.maxWidth - closeReserve.roundToPx()).coerceAtLeast(0)
        val loose = c.copy(minWidth = 0, minHeight = 0)
        val back = if (onBack != null) {
            subcompose("back") {
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onBack)
                        .semantics { contentDescription = backLabel }
                        .testTag("btn:back"),
                    contentAlignment = Alignment.Center,
                ) { AppIconView(AppIcon.Back, Palette.Text, Modifier.size(24.dp)) }
            }.first().measure(loose)
        } else {
            null
        }
        val tail = trailing?.let { t ->
            subcompose("trailing") { Row(verticalAlignment = Alignment.CenterVertically, content = t) }.first().measure(loose)
        }
        val backW = back?.let { it.width + gap } ?: 0
        val tailW = tail?.let { it.width + gap } ?: 0
        val oneRow = tail == null || backW + widestWord(measurer, title, style) + tailW <= firstRowWidth
        val titleMax = (firstRowWidth - backW - if (oneRow) tailW else 0).coerceAtLeast(0)
        val fitted = wordFitStyle(measurer, title, style, titleMax)
        val head = subcompose("title") {
            Text(
                title,
                style = fitted,
                color = Palette.Paper,
                maxLines = 2,
                modifier = Modifier.semantics { heading() }.then(if (titleTag != null) Modifier.testTag(titleTag) else Modifier),
            )
        }.first().measure(Constraints(maxWidth = titleMax))
        val rowH = maxOf(c.minHeight, 56.dp.roundToPx(), back?.height ?: 0, head.height, if (oneRow) tail?.height ?: 0 else 0)
        val height = rowH + (tail?.takeIf { !oneRow }?.height ?: 0)
        layout(c.maxWidth, height) {
            back?.placeRelative(0, (rowH - back.height) / 2)
            head.placeRelative(backW, (rowH - head.height) / 2)
            if (tail != null) {
                if (oneRow) tail.placeRelative(firstRowWidth - tail.width, (rowH - tail.height) / 2) else tail.placeRelative(0, rowH)
            }
        }
    }
}

/**
 * [style] shrunk just enough that the widest word of [text] fits in [maxWidth] px, or [style]
 * itself when it fits already. Compose breaks a line inside a word only when that word is wider
 * than the line, so with this style labels wrap between words at every text size.
 */
fun wordFitStyle(measurer: TextMeasurer, text: String, style: TextStyle, maxWidth: Int): TextStyle {
    if (maxWidth <= 0 || maxWidth == Constraints.Infinity) return style
    var widest = widestWord(measurer, text, style)
    if (widest <= maxWidth) return style
    // Width is not quite linear in the font size (hinting, rounding), so shrink and re-measure.
    var k = 1f
    var fitted = style
    repeat(8) {
        k *= maxWidth / widest * 0.98f
        fitted = style.scaled(k)
        widest = widestWord(measurer, text, fitted)
        if (widest <= maxWidth) return fitted
    }
    return fitted
}

private fun TextStyle.scaled(k: Float): TextStyle = copy(
    fontSize = if (fontSize.isSp) fontSize * k else fontSize,
    lineHeight = if (lineHeight.isSp) lineHeight * k else lineHeight,
    letterSpacing = if (letterSpacing.isSp) letterSpacing * k else letterSpacing,
)

/** Width in px of the widest space-separated word of [text] set in [style]. */
fun widestWord(measurer: TextMeasurer, text: String, style: TextStyle): Float =
    text.split(' ', '\n').filter { it.isNotEmpty() }.maxOfOrNull { word ->
        measurer.measure(word, style, softWrap = false, maxLines = 1).size.width.toFloat()
    } ?: 0f

/** Text scale above which menus change layout for large text (wider sheets, fewer pictures). */
const val LARGE_TEXT_SCALE = 1.5f

/** A label that wraps only between words: see [wordFitStyle]. [textModifier] goes on the text itself (test tags). */
@Composable
fun WordWrapText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    textModifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val fitted = wordFitStyle(measurer, text, style, constraints.maxWidth)
        Text(text, style = fitted, color = color, textAlign = textAlign, maxLines = maxLines, overflow = overflow, modifier = textModifier)
    }
}
/** One option of a [GlassSegmented] control. */
class Segment(val id: String, val label: String, val hint: String?, val tag: String)

/**
 * A segmented control on glass: the chosen segment is gold (mockup: text size, bot level). All
 * segments share one height. When a word of a label or hint does not fit a segment, the segments
 * go on two or more full rows (four as two and two) instead of the words shrinking; with no such
 * grid (three segments) the words shrink a little, and below [MIN_SHRINK] (or when even two
 * columns do not fit) the segments go one a row. A single column too narrow for a word still shrinks it ([wordFitStyle]).
 */
@Composable
fun GlassSegmented(options: List<Segment>, selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    val outer = RoundedCornerShape(18.dp)
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.titleMedium
    val hintStyle = MaterialTheme.typography.bodySmall
    BoxWithConstraints(
        modifier
            .background(Palette.Text.copy(alpha = 0.06f), outer)
            .border(BorderStroke(1.dp, Palette.Line.copy(alpha = 0.6f)), outer)
            .padding(5.dp)
            .selectableGroup(),
    ) {
        val density = LocalDensity.current
        val gap = with(density) { SEGMENT_GAP.roundToPx() }
        val pad = with(density) { SEGMENT_PAD_X.roundToPx() }
        val width = constraints.maxWidth
        val n = options.size.coerceAtLeast(1)
        val layout = remember(options.map { it.label to it.hint }, labelStyle, hintStyle, width, density) {
            fun textWidth(cols: Int) = ((width - gap * (cols - 1)) / cols - pad * 2).coerceAtLeast(1)
            fun fits(cols: Int) = options.all { o ->
                widestWord(measurer, o.label, labelStyle) <= textWidth(cols) && (o.hint == null || widestWord(measurer, o.hint, hintStyle) <= textWidth(cols))
            }
            fun layout(cols: Int): SegmentLayout {
                val tw = textWidth(cols)
                val label = wordFitStyle(measurer, options.joinToString(" ") { it.label }, labelStyle, tw)
                val hint = wordFitStyle(measurer, options.mapNotNull { it.hint }.joinToString(" "), hintStyle, tw)
                val textHeight = options.maxOf { o ->
                    measurer.measure(o.label, label, constraints = Constraints(maxWidth = tw)).size.height +
                        (o.hint?.let { measurer.measure(it, hint, constraints = Constraints(maxWidth = tw)).size.height } ?: 0)
                }
                return SegmentLayout(cols, label, hint, maxOf(with(density) { SEGMENT_MIN.roundToPx() }, textHeight + with(density) { (SEGMENT_PAD_Y * 2).roundToPx() }))
            }
            fun total(l: SegmentLayout) = (n / l.cols).let { rows -> rows * l.height + (rows - 1) * gap }
            // Full rows only (four segments go two and two; three never go two and one). Of the
            // grids whose words fit at full size, the shortest: a wrapped label makes every
            // segment as tall as the tallest. When none fits, segments with no grid but one row
            // (three) shrink their words a little rather than going one segment a row.
            val grids = (n downTo 2).filter { n % it == 0 }
            grids.filter { fits(it) }.map { layout(it) }.minByOrNull { total(it) }
                ?: grids.singleOrNull()?.let { layout(it) }?.takeIf { it.label.fontSize.value >= labelStyle.fontSize.value * MIN_SHRINK && it.hint.fontSize.value >= hintStyle.fontSize.value * MIN_SHRINK }
                ?: layout(1)
        }
        val cellHeight = with(density) { layout.height.toDp() }
        Column(verticalArrangement = Arrangement.spacedBy(SEGMENT_GAP)) {
            options.chunked(layout.cols).forEach { row ->
                // The measured height is a floor for every row; the intrinsic height keeps a row
                // even if a label still wraps taller than measured.
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(SEGMENT_GAP)) {
                    row.forEach { o ->
                        val on = o.id == selected
                        val shape = RoundedCornerShape(14.dp)
                        Column(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .heightIn(min = cellHeight)
                                .clip(shape)
                                .background(if (on) Palette.Gold else Color.Transparent, shape)
                                .selectable(selected = on, role = Role.RadioButton, onClick = { onSelect(o.id) })
                                .testTag(o.tag)
                                .padding(horizontal = SEGMENT_PAD_X, vertical = SEGMENT_PAD_Y),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            val ink = if (on) Palette.GoldInk else Palette.Text
                            Text(o.label, style = layout.label, color = ink, textAlign = TextAlign.Center)
                            if (o.hint != null) {
                                Text(o.hint, style = layout.hint, color = if (on) Palette.GoldInk else Palette.Text2, textAlign = TextAlign.Center)
                            }
                        }
                    }
                    repeat(layout.cols - row.size) { Box(Modifier.weight(1f)) }
                }
            }
        }
    }
}

private class SegmentLayout(val cols: Int, val label: TextStyle, val hint: TextStyle, val height: Int)

private val SEGMENT_GAP = 4.dp
private val SEGMENT_PAD_X = 4.dp
private val SEGMENT_PAD_Y = 6.dp
private val SEGMENT_MIN = 52.dp

/** The least a segment's words shrink to (of the theme's size) before the segments go one a row. */
private const val MIN_SHRINK = 0.85f

/**
 * A gold primary button of at least 48 dp. Plain text, so it works inside intrinsic measurement;
 * where a label word may not fit, pass a [textStyle] from [wordFitStyle].
 */
@Composable
fun GoldButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: AppIcon? = null,
    enabled: Boolean = true,
    textStyle: TextStyle = MaterialTheme.typography.titleMedium,
) {
    val shape = RoundedCornerShape(24.dp)
    Row(
        modifier
            .heightIn(min = 52.dp)
            .clip(shape)
            .background(if (enabled) Palette.Gold else Palette.Gold.copy(alpha = 0.4f), shape)
            .border(BorderStroke(1.dp, Palette.Gold2.copy(alpha = if (enabled) 0.65f else 0.25f)), shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null) AppIconView(icon, Palette.GoldInk, Modifier.size(20.dp))
        Text(text, style = textStyle, color = Palette.GoldInk)
    }
}

/** A secondary glass button with a 3:1 outline. */
@Composable
fun GlassButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: AppIcon? = null) {
    val shape = RoundedCornerShape(24.dp)
    Row(
        modifier
            .heightIn(min = 52.dp)
            .clip(shape)
            .background(Palette.Text.copy(alpha = 0.06f), shape)
            .border(BorderStroke(1.dp, Palette.Line.copy(alpha = 0.55f)), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null) AppIconView(icon, Palette.Gold, Modifier.size(20.dp))
        WordWrapText(text, MaterialTheme.typography.titleMedium, Palette.Text, Modifier.weight(1f, fill = false))
    }
}

/** A rounded tile inside a sheet (map card, save card, settings group). */
@Composable
fun SheetTile(modifier: Modifier = Modifier, selected: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .clip(shape)
            .background(Palette.Text.copy(alpha = if (selected) 0.10f else 0.05f), shape)
            .border(if (selected) BorderStroke(2.dp, Palette.Gold) else BorderStroke(1.dp, Palette.Line.copy(alpha = 0.50f)), shape),
        content = content,
    )
}

/** A label and a switch with an optional hint; the switch is tagged [tag], its On/Off text `<tag>-value`. */
@Composable
fun GlassSwitchRow(label: String, hint: String?, on: Boolean, onChange: (Boolean) -> Unit, tag: String, labelTag: String, onText: String, offText: String) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            WordWrapText(label, MaterialTheme.typography.bodyLarge, Palette.Text, textModifier = Modifier.testTag(labelTag))
            if (hint != null) WordWrapText(hint, MaterialTheme.typography.bodySmall, Palette.Text2)
        }
        Text(if (on) onText else offText, style = MaterialTheme.typography.labelLarge, color = Palette.Text2, modifier = Modifier.testTag("$tag-value"))
        Switch(
            checked = on,
            onCheckedChange = onChange,
            modifier = Modifier.testTag(tag).sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics { contentDescription = label },
            colors = SwitchDefaults.colors(
                checkedThumbColor = Palette.GoldInk,
                checkedTrackColor = Palette.Gold,
                uncheckedThumbColor = Palette.Text2,
                uncheckedTrackColor = Palette.Ink3,
                uncheckedBorderColor = Palette.Line,
            ),
        )
    }
}
