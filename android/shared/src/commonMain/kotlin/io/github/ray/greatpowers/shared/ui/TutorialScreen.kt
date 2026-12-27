package io.github.ray.greatpowers.shared.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.allStringResources
import io.github.ray.greatpowers.shared.resources.tutorial_close
import io.github.ray.greatpowers.shared.resources.tutorial_compare_title
import io.github.ray.greatpowers.shared.resources.tutorial_finish
import io.github.ray.greatpowers.shared.resources.tutorial_lesson_of
import io.github.ray.greatpowers.shared.resources.tutorial_manual_prompt
import io.github.ray.greatpowers.shared.resources.tutorial_manual_ready
import io.github.ray.greatpowers.shared.resources.tutorial_manual_ready_custom
import io.github.ray.greatpowers.shared.resources.tutorial_next
import io.github.ray.greatpowers.shared.resources.tutorial_outcome_fail
import io.github.ray.greatpowers.shared.resources.tutorial_outcome_ok
import io.github.ray.greatpowers.shared.resources.tutorial_retry
import io.github.ray.greatpowers.shared.resources.tutorial_run
import io.github.ray.greatpowers.shared.resources.tutorial_title
import io.github.ray.greatpowers.shared.tutorial.AttemptOutcome
import io.github.ray.greatpowers.shared.tutorial.TutorialScenario
import io.github.ray.greatpowers.shared.tutorial.TutorialScenarios
import org.jetbrains.compose.resources.stringResource

/** Tag of the coach-mark card. */
const val COACH_MARK_TAG = "coach-mark"

/** Tag of an empty node with the bounds of the spotlight cut-out (kept for test compatibility). */
const val COACH_SPOTLIGHT_TAG = "coach-spotlight"

/** Layout passes of the coach-mark card's content (kept for test compatibility). */
internal var coachCardLayouts = 0
    private set

private val OutcomeSuccess = Color(0xFF4ADE80)
private val OutcomeFail = Palette.Error

/**
 * Five lessons on the classical map. The first two plan chips show how to enter orders by hand.
 * Once entered, the card shows the submitted plan ready to run. Later chips fill in the plan's
 * orders. Retry opens a fresh board and keeps the results for comparison.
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
    val lesson by tutorial.step.collectAsState()
    val selectedPlan by tutorial.selectedPlan.collectAsState()
    val resolved by tutorial.resolved.collectAsState()
    val allAttempts by tutorial.attempts.collectAsState()
    val orders by tutorial.game.orders.collectAsState()
    val playback by tutorial.game.playback.collectAsState()
    val gameState by tutorial.game.state.collectAsState()
    val scenario = TutorialScenarios.forLesson(lesson)
    val lessonAttempts = allAttempts[lesson].orEmpty()
    val ready = gameState is GameUiState.Ready
    val canRun = scenario.canRun(orders.orders)
    val shownPlan = if (scenario.teachesOrderEntry && canRun && !resolved) {
        TutorialScenarios.matchPlanId(scenario, orders.orders)
    } else {
        selectedPlan
    }

    CompositionLocalProvider(LocalTutorialFocusProvinces provides scenario.focusProvinces) {
        GamePlayScreen(
            tutorial.game,
            modifier.testTag("screen:tutorial"),
            onHome = onExit,
            onRules = onRules,
            onSettings = onSettings,
            menuOpen = menuOpen,
            onMenuOpen = onMenuOpen,
            readyEnabled = ready && !resolved && canRun,
            selectionCamera = false,
            hideable = false,
            enemyReach = false,
            coach = if (playback == null && menuOpen != true) {
                {
                    LessonCardOverlay(
                        scenario = scenario,
                        selectedPlan = shownPlan,
                        resolved = resolved,
                        busy = orders.busy || !ready,
                        canRun = canRun,
                        attempts = lessonAttempts,
                        onSelectPlan = tutorial::applyPlan,
                        onRun = tutorial::runTurn,
                        onRetry = tutorial::retry,
                        onNext = tutorial::next,
                        onExit = onExit,
                    )
                }
            } else {
                null
            },
        )
    }
}

internal fun landscapeLessonMaxHeight(safeHeight: Dp, orderClearance: Dp?): Dp {
    val preferred = safeHeight - 70.dp
    return minOf(preferred, orderClearance ?: preferred).coerceAtLeast(220.dp)
}

@Composable
private fun LessonCardOverlay(
    scenario: TutorialScenario,
    selectedPlan: String?,
    resolved: Boolean,
    busy: Boolean,
    canRun: Boolean,
    attempts: List<AttemptOutcome>,
    onSelectPlan: (Int) -> Unit,
    onRun: () -> Unit,
    onRetry: () -> Unit,
    onNext: () -> Unit,
    onExit: () -> Unit,
) {
    val insets = WindowInsets.overlaySafe
    val density = androidx.compose.ui.platform.LocalDensity.current
    val hud = LocalHudRects.current
    val headerHeight = hud?.rects?.get(PORTRAIT_HEADER_RECT)?.height
    val safeTop = with(density) { insets.getTop(this).toDp() }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .padding(
                start = with(androidx.compose.ui.platform.LocalDensity.current) { insets.getLeft(this, androidx.compose.ui.unit.LayoutDirection.Ltr).toDp() },
                end = with(androidx.compose.ui.platform.LocalDensity.current) { insets.getRight(this, androidx.compose.ui.unit.LayoutDirection.Ltr).toDp() },
                top = safeTop,
                bottom = with(androidx.compose.ui.platform.LocalDensity.current) { insets.getBottom(this).toDp() },
            ),
    ) {
        val portrait = maxHeight > maxWidth
        val cardModifier = if (portrait) {
            val header = with(density) { (headerHeight ?: return@BoxWithConstraints).toDp() } - safeTop
            val headerWithinSafeArea = header.coerceAtLeast(0.dp)
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = headerWithinSafeArea + PORTRAIT_LESSON_GAP, start = 10.dp, end = 10.dp)
                .widthIn(max = 360.dp)
                .fillMaxWidth()
                .heightIn(max = portraitLessonMaxHeight(maxHeight, headerWithinSafeArea))
        } else {
            val topPadding = 56.dp
            val startPadding = 12.dp
            val cardWidth = (maxWidth - startPadding).coerceIn(0.dp, 330.dp)
            var orderClearance: Dp? = null
            val orderRow = hud?.rects?.get(PROMPT_PILL_TAG)
            if (orderRow != null) {
                val direction = LocalLayoutDirection.current
                var safeStart by remember { mutableStateOf<Offset?>(null) }
                // Align to the same safe-area corner as the card, in the HUD's root coordinates.
                Spacer(Modifier.align(Alignment.TopStart).size(0.dp).onGloballyPositioned { safeStart = it.positionInRoot() })
                safeStart?.let { point ->
                    with(density) {
                        val left = if (direction == LayoutDirection.Ltr) point.x + startPadding.toPx()
                            else point.x - startPadding.toPx() - cardWidth.toPx()
                        val top = point.y + topPadding.toPx()
                        if (orderRow.left < left + cardWidth.toPx() && orderRow.right > left && orderRow.bottom > top) {
                            orderClearance = (orderRow.top - top).toDp() - 8.dp
                        }
                    }
                }
            }
            Modifier
                .align(Alignment.TopStart)
                .padding(top = topPadding, start = startPadding, bottom = 12.dp)
                .widthIn(max = 330.dp)
                .heightIn(max = landscapeLessonMaxHeight(maxHeight, orderClearance))
        }
        LessonCard(
            scenario = scenario,
            selectedPlan = selectedPlan,
            resolved = resolved,
            busy = busy,
            canRun = canRun,
            attempts = attempts,
            onSelectPlan = onSelectPlan,
            onRun = onRun,
            onRetry = onRetry,
            onNext = onNext,
            onExit = onExit,
            modifier = cardModifier,
        )
    }
}

@Composable
private fun LessonCard(
    scenario: TutorialScenario,
    selectedPlan: String?,
    resolved: Boolean,
    busy: Boolean,
    canRun: Boolean,
    attempts: List<AttemptOutcome>,
    onSelectPlan: (Int) -> Unit,
    onRun: () -> Unit,
    onRetry: () -> Unit,
    onNext: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lesson = scenario.lesson
    val last = lesson == TutorialScenarios.TOTAL
    val progress = stringResource(Res.string.tutorial_lesson_of, lesson, TutorialScenarios.TOTAL)
    val pane = stringResource(Res.string.tutorial_title) + ", " + progress
    val canSelectPlan = !busy && !resolved && (!scenario.teachesOrderEntry || !canRun)
    coachCardLayouts++
    Glass(
        modifier
            .semantics { paneTitle = pane }
            .testTag(COACH_MARK_TAG),
        shape = RoundedCornerShape(22.dp),
        high = true,
    ) {
        Column(Modifier.padding(start = 14.dp, end = 12.dp, top = 10.dp, bottom = 10.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    progress,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp),
                    color = Palette.Gold2,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("tutorial:progress"),
                )
                ProgressDots(lesson)
            }
            val scroll = rememberScrollState()
            LaunchedEffect(lesson, resolved, attempts.size) {
                if (resolved && attempts.isNotEmpty()) {
                    scroll.animateScrollTo(scroll.maxValue)
                } else {
                    scroll.scrollTo(0)
                }
            }
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .bottomScrollCue(scroll)
                    .verticalScroll(scroll)
                    .padding(end = 2.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    lessonString(scenario.titleKey),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = Palette.Text,
                    modifier = Modifier.padding(top = 2.dp).semantics { heading() }.testTag("tutorial:title"),
                )
                Text(
                    lessonString(scenario.bodyKey),
                    style = MaterialTheme.typography.bodySmall,
                    color = Palette.Text2,
                    modifier = Modifier.testTag("tutorial:step-$lesson"),
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PlanChip(
                        text = lessonString(scenario.plan1.labelKey),
                        selected = selectedPlan == scenario.plan1.id,
                        enabled = canSelectPlan,
                        onClick = { onSelectPlan(1) },
                        modifier = Modifier.weight(1f).testTag("tutorial:plan-1"),
                    )
                    PlanChip(
                        text = lessonString(scenario.plan2.labelKey),
                        selected = selectedPlan == scenario.plan2.id,
                        enabled = canSelectPlan,
                        onClick = { onSelectPlan(2) },
                        modifier = Modifier.weight(1f).testTag("tutorial:plan-2"),
                    )
                }
                val instructions = selectedPlan?.let { scenario.plan(it)?.instructionsKey }
                if (instructions != null && !resolved) {
                    Text(
                        lessonString(instructions),
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Text,
                        modifier = Modifier.testTag("tutorial:instructions"),
                    )
                }
                if (attempts.isNotEmpty()) {
                    CompareBox(attempts, scenario.teachesOrderEntry, Modifier.fillMaxWidth().testTag("tutorial:compare"))
                }
            }
            if (resolved) {
                CompactOutlineButton(
                    text = stringResource(Res.string.tutorial_retry),
                    onClick = onRetry,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp).testTag("tutorial:retry"),
                )
            } else if (scenario.teachesOrderEntry) {
                val plan = selectedPlan?.let(scenario::plan)
                val hint = when {
                    !canRun -> stringResource(Res.string.tutorial_manual_prompt)
                    plan == null -> stringResource(Res.string.tutorial_manual_ready_custom)
                    else -> stringResource(Res.string.tutorial_manual_ready, lessonString(plan.labelKey))
                }
                Text(
                    hint,
                    style = MaterialTheme.typography.labelMedium,
                    color = Palette.Text2,
                    modifier = Modifier.padding(top = 6.dp).testTag("tutorial:ready-hint"),
                )
            } else {
                GoldButton(
                    text = stringResource(Res.string.tutorial_run),
                    onClick = onRun,
                    enabled = !busy,
                    textStyle = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp).testTag("tutorial:run"),
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (!last) {
                    CompactTextButton(
                        text = stringResource(Res.string.tutorial_close),
                        onClick = onExit,
                        modifier = Modifier.testTag("tutorial:exit"),
                    )
                }
                Box(Modifier.weight(1f))
                if (TutorialScenarios.hasNext(lesson)) {
                    CompactOutlineButton(
                        text = stringResource(Res.string.tutorial_next),
                        onClick = onNext,
                        gold = resolved,
                        modifier = Modifier.testTag("tutorial:next"),
                    )
                } else {
                    GoldButton(
                        text = stringResource(Res.string.tutorial_finish),
                        onClick = onExit,
                        textStyle = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.testTag("tutorial:exit"),
                    )
                }
            }
        }
    }
}

@Composable
private fun PlanChip(
    text: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    val bg = when {
        selected -> Palette.Gold.copy(alpha = 0.22f)
        else -> Palette.Text.copy(alpha = 0.06f)
    }
    val stroke = when {
        selected -> Palette.Gold2
        else -> Palette.Line.copy(alpha = 0.5f)
    }
    Box(
        modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clip(shape)
            .background(bg, shape)
            .border(BorderStroke(if (selected) 1.5.dp else 1.dp, stroke), shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium),
            color = if (selected) Palette.Gold2 else if (enabled) Palette.Text else Palette.Text2.copy(alpha = 0.6f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CompareBox(attempts: List<AttemptOutcome>, manual: Boolean, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier
            .background(Palette.Ink.copy(alpha = 0.68f), shape)
            .border(BorderStroke(1.dp, Palette.Gold.copy(alpha = 0.35f)), shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            stringResource(Res.string.tutorial_compare_title),
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp),
            color = Palette.Gold2,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (attempt in attempts) {
                val accent = if (attempt.succeeded) OutcomeSuccess else OutcomeFail
                Column(
                    Modifier
                        .weight(1f)
                        .background(accent.copy(alpha = 0.1f), RoundedCornerShape(10.dp))
                        .border(BorderStroke(1.dp, accent.copy(alpha = 0.45f)), RoundedCornerShape(10.dp))
                        .padding(horizontal = 7.dp, vertical = 5.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        if (manual) lessonString(attempt.labelKey)
                        else lessonString(attempt.labelKey) + " · " + stringResource(if (attempt.succeeded) Res.string.tutorial_outcome_ok else Res.string.tutorial_outcome_fail),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = accent,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        lessonString(attempt.summaryKey),
                        style = MaterialTheme.typography.labelSmall,
                        color = Palette.Text,
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.titleSmall, color = Palette.Text, maxLines = 1)
    }
}

@Composable
private fun CompactOutlineButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    gold: Boolean = false,
) {
    val shape = CircleShape
    Box(
        modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clip(shape)
            .background(if (gold) Palette.Gold.copy(alpha = 0.22f) else Palette.Text.copy(alpha = 0.06f), shape)
            .border(BorderStroke(1.dp, if (gold) Palette.Gold2 else Palette.Line.copy(alpha = 0.55f)), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.titleSmall, color = if (gold) Palette.Gold2 else Palette.Text, maxLines = 1)
    }
}

@Composable
private fun ProgressDots(lesson: Int) {
    Row(Modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        for (n in TutorialScenarios.LESSON_MOVE_HOLD..TutorialScenarios.TOTAL) {
            val on = n == lesson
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
