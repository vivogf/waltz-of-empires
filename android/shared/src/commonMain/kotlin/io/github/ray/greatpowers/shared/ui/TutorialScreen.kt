package io.github.ray.greatpowers.shared.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.boundingRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import io.github.ray.greatpowers.shared.orders.Step
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.allStringResources
import io.github.ray.greatpowers.shared.resources.tutorial_close
import io.github.ray.greatpowers.shared.resources.tutorial_finish
import io.github.ray.greatpowers.shared.resources.tutorial_hint_ready
import io.github.ray.greatpowers.shared.resources.tutorial_hint_retype
import io.github.ray.greatpowers.shared.resources.tutorial_hint_target
import io.github.ray.greatpowers.shared.resources.tutorial_hint_type
import io.github.ray.greatpowers.shared.resources.tutorial_hint_unit
import io.github.ray.greatpowers.shared.resources.tutorial_next
import io.github.ray.greatpowers.shared.resources.tutorial_step_of
import io.github.ray.greatpowers.shared.resources.tutorial_title
import io.github.ray.greatpowers.shared.tutorial.CoachMarkLayout
import io.github.ray.greatpowers.shared.tutorial.LocalSpotTargets
import io.github.ray.greatpowers.shared.tutorial.SpotTargets
import io.github.ray.greatpowers.shared.tutorial.TutorialLessons
import io.github.ray.greatpowers.shared.tutorial.revealTransform
import io.github.ray.greatpowers.shared.tutorial.spotlightOf
import org.jetbrains.compose.resources.stringResource
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlin.math.min
import kotlin.math.roundToInt

/** Tag of the coach-mark card. */
const val COACH_MARK_TAG = "coach-mark"

/** Tag of an empty node with the bounds of the spotlight cut-out (for tests and validators). */
const val COACH_SPOTLIGHT_TAG = "coach-spotlight"

/**
 * Tutorial mode (architecture §13): the normal Game screen on the tutorial's own game, with
 * the coach mark over it: the rest of the screen dimmed, a spotlight cut-out around the element
 * the player taps next ([TutorialLessons.spotTag]: the unit, an arc chip, a target dot or Ready)
 * and the glass coach-mark card beside it. The spotlight follows its element as the arc opens
 * and the map moves. The dim layer takes no touches, so the game stays usable everywhere.
 * Ready is enabled only in the Ready lesson. [onExit] leaves the tutorial (Exit, Finish, menu
 * Home). During the turn animation the coach mark is hidden.
 */
@Composable
fun TutorialScreen(
    tutorial: TutorialStateHolder,
    modifier: Modifier = Modifier,
    onExit: () -> Unit,
    onRules: ((String) -> Unit)? = null,
    onSettings: (() -> Unit)? = null,
    menuOpen: Boolean? = null,
    onMenuOpen: (Boolean) -> Unit = {},
) {
    val step by tutorial.step.collectAsState()
    val orders by tutorial.game.orders.collectAsState()
    val playback by tutorial.game.playback.collectAsState()
    val spots = remember(tutorial) { SpotTargets() }
    val draft = orders.draft
    val target = TutorialLessons.spotTag(
        step,
        unit = draft?.source ?: orders.selected,
        chip = draft?.chip,
        choosingType = orders.step is Step.ChooseType,
        picks = draft?.picks.orEmpty(),
        busy = orders.busy,
        playing = playback != null,
    )
    val hint = target?.let { hintFor(it, wrongType = draft?.chip != null) }
    CompositionLocalProvider(LocalSpotTargets provides spots) {
        GamePlayScreen(
            tutorial.game,
            modifier.testTag("screen:tutorial"),
            onHome = onExit,
            onRules = onRules,
            onSettings = onSettings,
            menuOpen = menuOpen,
            onMenuOpen = onMenuOpen,
            readyEnabled = TutorialLessons.readyEnabled(step),
            // The spotlight moves the map itself; the selection camera stays off (architecture §13).
            selectionCamera = false,
            hideable = false,
            // The lessons teach the player's own orders; another power's moves stay off.
            enemyReach = false,
            coach = if (playback == null && menuOpen != true) {
                {
                    // The welcome card leaves London, the first unit to tap, in sight.
                    val keep = if (step == TutorialLessons.INTRO) "unit:" + TutorialLessons.MOVE_ORDER.first() else null
                    CoachMark(step, target, hint, spots, keep, onNext = tutorial::next, onExit = onExit)
                }
            } else {
                null
            },
        )
    }
}

/** What to tap, in words, for the spotlighted element [tag]. */
@Composable
private fun hintFor(tag: String, wrongType: Boolean): String? {
    val id = tag.substringAfter(':')
    return when {
        tag.startsWith("unit:") -> stringResource(Res.string.tutorial_hint_unit)
        tag.startsWith("order-type:") && wrongType -> stringResource(Res.string.tutorial_hint_retype, chipLabel(id))
        tag.startsWith("order-type:") -> stringResource(Res.string.tutorial_hint_type, chipLabel(id))
        tag.startsWith("target:") -> stringResource(Res.string.tutorial_hint_target, nodeName(id))
        tag == "btn:ready" -> stringResource(Res.string.tutorial_hint_ready)
        else -> null
    }
}

/** Layout passes of the coach-mark card's content, intrinsic height queries included (read by tests). */
internal var coachCardLayouts = 0
    private set

private val Dim = Color(0xFF070A10).copy(alpha = 0.64f)
private val SPOT_MIN_PAD = 10.dp
private val SPOT_MAX_PAD = 24.dp
private val SPOT_MIN_SIDE = 52.dp
private val RING_GAP = 4.dp
private val CARD_WIDTH = 300.dp
private val CARD_MIN_WIDTH = 220.dp
private val CARD_GAP = 16.dp
private val SAFE_MARGIN = 12.dp

/**
 * The dim layer with the spotlight on [target] (none when it is not on screen) and the card,
 * placed by [CoachMarkLayout] inside the safe drawing area, clear of the spotlight, the HUD and
 * the other tappable elements of the step.
 */
@Composable
private fun CoachMark(step: Int, target: String?, hint: String?, spots: SpotTargets, keepTag: String?, onNext: () -> Unit, onExit: () -> Unit) {
    val hud = LocalHudRects.current
    val density = LocalDensity.current
    var own by remember { mutableStateOf<LayoutCoordinates?>(null) }
    spots.observe()
    val o = own?.takeIf { it.isAttached }
    val spot: RoundRect? = if (o == null || target == null) {
        null
    } else {
        spots.bounds(target, o)
            ?.takeIf { it.overlaps(Rect(Offset.Zero, o.size.toSize())) }
            ?.let { with(density) { spotlightOf(it, SPOT_MIN_PAD.toPx(), SPOT_MAX_PAD.toPx(), SPOT_MIN_SIDE.toPx()) } }
    }
    val origin = o?.positionInRoot() ?: Offset.Zero
    val hudRects = hud?.rects?.values?.map { it.translate(-origin) }.orEmpty()
    val avoid = buildList {
        addAll(hudRects)
        if (o != null) spots.tags.filter { it != target }.forEach { t -> spots.bounds(t, o)?.let(::add) }
    }
    val spotRect = spot?.boundingRect
    val keep = if (o != null && keepTag != null) spots.bounds(keepTag, o)?.inflate(with(density) { SPOT_MIN_PAD.toPx() }) else null
    val pulse by rememberInfiniteTransition().animateFloat(0f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse))
    val insets = WindowInsets.overlaySafe
    // The card's height at a width depends on its texts and the text size, not on where the map
    // is. A pan or pinch places the card again every frame, trying many widths; without this
    // each try laid out all the card's texts again (a Text keeps only its last width's height).
    val typography = MaterialTheme.typography
    val heights = remember(step, hint, density, typography) { HashMap<Int, Float>() }
    // Once per target, a map element out of view or under a HUD control (Paris below the opening
    // view, Berlin under the prompt pill) is brought clear by a short pan and, if needed, zoom.
    LaunchedEffect(target, o != null) {
        val viewport = spots.viewport ?: return@LaunchedEffect
        if (o == null || target == null || !(target.startsWith("unit:") || target.startsWith("target:"))) return@LaunchedEffect
        val element = snapshotFlow { spots.observe(); spots.bounds(target, o) }.filterNotNull().first()
        // The HUD of this step (the prompt pill after a chip tap) is laid out by the next frame.
        withFrameNanos { }
        val at = o.positionInRoot()
        val blocked = hud?.rects?.values?.map { it.translate(-at) }.orEmpty()
        val spotSize = with(density) { spotlightOf(element, SPOT_MIN_PAD.toPx(), SPOT_MAX_PAD.toPx(), SPOT_MIN_SIDE.toPx()).boundingRect }
        val from = viewport.current()
        val to = revealTransform(spotSize, from, o.size.toSize(), viewport.mapWidth, viewport.mapHeight, blocked, with(density) { SAFE_MARGIN.toPx() })
            ?: return@LaunchedEffect
        animate(0f, 1f, animationSpec = tween(400)) { f, _ ->
            viewport.moveTo(lerp(from.zoom, to.zoom, f), lerp(from.offsetX, to.offsetX, f), lerp(from.offsetY, to.offsetY, f))
        }
        viewport.settle()
    }
    Box(Modifier.fillMaxSize().onGloballyPositioned { own = it }) {
        Canvas(Modifier.fillMaxSize()) {
            val path = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(Offset.Zero, size))
                if (spot != null) addRoundRect(spot)
            }
            drawPath(path, Dim)
            if (spot != null) {
                val g = RING_GAP.toPx()
                val r = spot.boundingRect.inflate(g)
                val corner = spot.topLeftCornerRadius.x + g
                drawRoundRect(
                    Palette.Gold2.copy(alpha = 0.95f - 0.45f * pulse),
                    r.topLeft,
                    r.size,
                    CornerRadius(corner, corner),
                    style = Stroke(2.dp.toPx()),
                )
            }
        }
        if (spotRect != null) {
            // Bounds only: no touches, no text; tools read the cut-out from here.
            Box(
                Modifier
                    .layout { m, _ ->
                        val p = m.measure(Constraints.fixed(spotRect.width.roundToInt(), spotRect.height.roundToInt()))
                        layout(0, 0) { p.place(spotRect.left.roundToInt(), spotRect.top.roundToInt()) }
                    }
                    .testTag(COACH_SPOTLIGHT_TAG),
            )
        }
        Layout(content = { CoachCard(step, hint, onNext, onExit) }, modifier = Modifier.fillMaxSize()) { ms, c ->
            val m = SAFE_MARGIN.toPx()
            val safe = Rect(
                insets.getLeft(this, layoutDirection) + m,
                insets.getTop(this) + m,
                c.maxWidth - insets.getRight(this, layoutDirection) - m,
                c.maxHeight - insets.getBottom(this) - m,
            )
            val card = ms.first()
            // The card grows with the text size, so its lines stay as long as at x1.0.
            val grow = fontScale.coerceIn(1f, 1.4f)
            val r = CoachMarkLayout.arrange(
                (CARD_WIDTH * grow).toPx(),
                (CARD_MIN_WIDTH * grow).toPx(),
                { w -> heights.getOrPut(w.toInt()) { card.maxIntrinsicHeight(w.toInt()).toFloat() } },
                spotRect,
                safe,
                avoid,
                CARD_GAP.toPx(),
                keep,
                hudRects,
            )
            // Rounded, not cut: a moved card's width can come out a hair under its pixels (599.99),
            // and a 1 px narrower card lays out its texts again.
            val w = r.width.roundToInt().coerceAtLeast(0)
            val p = card.measure(Constraints(minWidth = w, maxWidth = w, maxHeight = r.height.roundToInt().coerceAtLeast(0)))
            layout(c.maxWidth, c.maxHeight) { p.place(r.left.roundToInt(), r.top.roundToInt()) }
        }
    }
}

/**
 * The coach-mark card (`coach-mark`): "Step n of 6" (`tutorial:progress`), the lesson title
 * (`tutorial:title`), the lesson text (`tutorial:step-<n>`), what to tap now (`tutorial:hint`),
 * progress dots, Exit (`tutorial:exit`, steps 1–5) and Next (`tutorial:next`, step 1) or
 * Finish (`tutorial:exit`, step 6). The text scrolls only when the screen is too small for it.
 */
@Composable
private fun CoachCard(step: Int, hint: String?, onNext: () -> Unit, onExit: () -> Unit) {
    val last = step == TutorialLessons.RESULT
    val progress = stringResource(Res.string.tutorial_step_of, step, TutorialLessons.RESULT)
    val pane = stringResource(Res.string.tutorial_title) + ", " + progress
    Glass(
        Modifier
            .semantics { paneTitle = pane }
            .testTag(COACH_MARK_TAG)
            .layout { m, c ->
                coachCardLayouts++
                val p = m.measure(c)
                layout(p.width, p.height) { p.place(0, 0) }
            },
        shape = RoundedCornerShape(24.dp),
        high = true,
    ) {
        Column(Modifier.padding(start = 18.dp, end = 14.dp, top = 14.dp, bottom = 12.dp)) {
            Text(
                progress,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp),
                color = Palette.Gold2,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("tutorial:progress"),
            )
            val scroll = rememberScrollState()
            LaunchedEffect(step) { scroll.scrollTo(0) }
            Column(Modifier.weight(1f, fill = false).bottomScrollCue(scroll).verticalScroll(scroll).padding(end = 4.dp)) {
                Text(
                    lessonString("tutorial_head_$step"),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = Palette.Text,
                    modifier = Modifier.padding(top = 4.dp, bottom = 6.dp).semantics { heading() }.testTag("tutorial:title"),
                )
                Text(
                    lessonString("tutorial_step_$step"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Text2,
                    modifier = Modifier.testTag("tutorial:step-$step"),
                )
                if (hint != null) {
                    Row(
                        Modifier.padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AppIconView(AppIcon.Arrow, Palette.Gold2, Modifier.size(18.dp))
                        Text(hint, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), color = Palette.Gold2, modifier = Modifier.testTag("tutorial:hint"))
                    }
                }
            }
            Row(
                Modifier.padding(top = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ProgressDots(step, Modifier.weight(1f))
                if (!last) {
                    Box(
                        Modifier
                            .heightIn(min = 48.dp)
                            .widthIn(min = 48.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = onExit)
                            .testTag("tutorial:exit")
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(stringResource(Res.string.tutorial_close), style = MaterialTheme.typography.titleSmall, color = Palette.Text) }
                }
                if (TutorialLessons.hasNext(step) || last) {
                    GoldButton(
                        stringResource(if (last) Res.string.tutorial_finish else Res.string.tutorial_next),
                        if (last) onExit else onNext,
                        Modifier.testTag(if (last) "tutorial:exit" else "tutorial:next"),
                    )
                }
            }
        }
    }
}

@Composable
private fun ProgressDots(step: Int, modifier: Modifier) {
    Row(modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        for (n in TutorialLessons.INTRO..TutorialLessons.RESULT) {
            val on = n == step
            Box(
                Modifier
                    .size(width = if (on) 18.dp else 7.dp, height = 7.dp)
                    .background(if (on) Palette.Gold else Palette.Text.copy(alpha = 0.3f), CircleShape),
            )
        }
    }
}

@Composable
private fun lessonString(key: String): String {
    val res = Res.allStringResources[key] ?: error("no tutorial text $key")
    return stringResource(res)
}
