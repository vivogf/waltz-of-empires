package io.github.ray.greatpowers.shared.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import io.github.ray.greatpowers.shared.orders.baseOf
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.allStringResources
import io.github.ray.greatpowers.shared.resources.close
import io.github.ray.greatpowers.shared.resources.result_line
import io.github.ray.greatpowers.shared.resources.results_centre
import io.github.ray.greatpowers.shared.resources.results_conflict_count
import io.github.ray.greatpowers.shared.resources.results_conflict_next
import io.github.ray.greatpowers.shared.resources.results_conflict_prev
import io.github.ray.greatpowers.shared.resources.results_filter_all
import io.github.ray.greatpowers.shared.resources.results_filter_contested
import io.github.ray.greatpowers.shared.resources.results_filter_mine
import io.github.ray.greatpowers.shared.resources.results_headon
import io.github.ray.greatpowers.shared.resources.results_hold
import io.github.ray.greatpowers.shared.resources.results_legend_button
import io.github.ray.greatpowers.shared.resources.results_back
import io.github.ray.greatpowers.shared.resources.results_before
import io.github.ray.greatpowers.shared.resources.results_before_note
import io.github.ray.greatpowers.shared.resources.results_dislodged_by
import io.github.ray.greatpowers.shared.resources.results_order_count
import io.github.ray.greatpowers.shared.resources.results_order_hint
import io.github.ray.greatpowers.shared.resources.results_order_next
import io.github.ray.greatpowers.shared.resources.results_order_prev
import io.github.ray.greatpowers.shared.resources.results_orders_list
import io.github.ray.greatpowers.shared.resources.results_diverged
import io.github.ray.greatpowers.shared.resources.results_forward
import io.github.ray.greatpowers.shared.resources.results_next
import io.github.ray.greatpowers.shared.resources.results_now
import io.github.ray.greatpowers.shared.resources.results_now_spoken
import io.github.ray.greatpowers.shared.resources.results_no_conflicts
import io.github.ray.greatpowers.shared.resources.results_none_mine
import io.github.ray.greatpowers.shared.resources.results_none_power
import io.github.ray.greatpowers.shared.resources.results_notcut
import io.github.ray.greatpowers.shared.resources.results_nothing
import io.github.ray.greatpowers.shared.resources.results_reason_convoyfailed
import io.github.ray.greatpowers.shared.resources.results_reason_convoythroughtarget
import io.github.ray.greatpowers.shared.resources.results_reason_fromtarget
import io.github.ray.greatpowers.shared.resources.results_reason_samenation
import io.github.ray.greatpowers.shared.resources.results_strength
import io.github.ray.greatpowers.shared.resources.results_support_cut
import io.github.ray.greatpowers.shared.resources.results_support_dislodged
import io.github.ray.greatpowers.shared.resources.results_support_notcounted
import io.github.ray.greatpowers.shared.resources.results_support_notmatched
import io.github.ray.greatpowers.shared.resources.results_title
import io.github.ray.greatpowers.shared.resources.results_uncertain
import io.github.ray.greatpowers.shared.resources.results_unowned
import org.jetbrains.compose.resources.stringResource

/**
 * The turn results' strip along the bottom edge while their orders are drawn on the map
 * ([io.github.ray.greatpowers.shared.map.ResultMarks]): a row of filters «Мои» / «Все» / «Спорные»
 * (`results-filter:mine|all|contested`) and one coloured dot per power that gave orders
 * (`results-filter:<nation>`). On multi-phase turns the filters sit above the date and resolved
 * phases (`results-part:<i>`); on single-phase turns they take the phases' place. The legend
 * «?» (`btn:results-legend`) and «Дальше»
 * ([RESULTS_NEXT_TAG]; «Сейчас ▸» on an earlier turn of the history); around the date
 * ◀ ▶ (`btn:results-back|forward`) step through the parts and on through the game's earlier
 * turns. The strip is tagged [RESULTS_PANEL_TAG]. Above it, under «Спорные», the
 * card of the shown conflict (`results-conflict`, ‹ › step through them); with the legend open,
 * the legend card (`results-legend`); «Ничего не изменилось.» (`results-nothing`) when the
 * phase has no orders and no centre changes, on a turn the core could not rebuild
 * (`results-diverged`) a note saying so with the recorded orders, a note (`results-filtered`) when the filter keeps
 * none of them. Otherwise the order card (`results-order`, android.md §3): ‹ › ([onOrderStep])
 * step through the drawn orders, the picked one reads with full names, its result and what the
 * core's report explains about it; «До хода» ([onBefore], `btn:results-before`) shows the board
 * before the part. The order list selects any order in the filter. The node `results-shown` reads the drawn orders as text.
 */
@Composable
fun ResultsStrip(
    view: ResultsView,
    powerOrder: List<String>,
    colours: Map<String, Color>,
    onPart: (Int) -> Unit,
    onFilter: (ResultsFilter) -> Unit,
    onStep: (Int) -> Unit,
    onNext: () -> Unit,
    onTurnStep: (Int) -> Unit = {},
    onOrderStep: (Int) -> Unit = {},
    onBefore: (() -> Unit)? = null,
    onOrderChoose: ((Int) -> Unit)? = null,
    wideRetreat: Boolean = false,
    hasCrossings: Boolean = false,
) {
    var orderList by remember(view.turn, view.report.phase, view.filter, view.conflict) { mutableStateOf(false) }
    var legend by remember(view.turn, view.part, view.filter, view.selected) { mutableStateOf(false) }
    val title = stringResource(Res.string.results_title)
    val pad = LocalEdgePad.current
    val mirrored = LocalHudPrefs.current.leftHanded
    val multi = view.model.parts.size > 1
    Column(horizontalAlignment = if (mirrored) Alignment.End else Alignment.Start) {
        // The card yields when the screen is short (large text): measured after the strip, it
        // takes the height left and scrolls, so the strip's chips keep their 48 dp; at most
        // CARD_MAX high, so it stays clear of the top bar on a landscape phone.
        val card = Modifier.weight(1f, fill = false)
            .padding(start = pad.left + HudGrid.GAP, end = pad.right + HudGrid.GAP, bottom = HudGrid.GAP)
            .widthIn(max = if (wideRetreat && !legend) 480.dp else 360.dp).heightIn(max = CARD_MAX)
        when {
            legend -> ResultLegend(powerOrder.mapNotNull(colours::get), card, hasCrossings)
            // A picked order is named under every filter, on a diverged turn too.
            // A wide order may need the band above the card when the space beside it is too narrow.
            view.selection != null -> OrderCard(view, onOrderStep, onBefore, if (multi) card.heightIn(max = HudGrid.ROW * 2) else card, wideRetreat)
            view.diverged -> {
                val type = view.report.phase.type
                val lines = view.marks.map { stringResource(Res.string.result_line, orderText(it.order, type), resultWord(it.result)) }
                Note((listOf(stringResource(Res.string.results_diverged)) + lines).joinToString("\n"), "results-diverged", card)
            }
            view.filter == ResultsFilter.Contested -> ConflictCard(view, onStep, card)
            view.phaseEmpty -> Note(stringResource(Res.string.results_nothing), "results-nothing", card)
            // The phase has orders or changes, but the filter keeps none of them.
            view.marks.isEmpty() && view.centreChanges.isEmpty() -> {
                val f = view.filter
                val text = if (f is ResultsFilter.Power) stringResource(Res.string.results_none_power, powerName(f.nation)) else stringResource(Res.string.results_none_mine)
                Note(text, "results-filtered", card)
            }
            else -> OrderCard(view, onOrderStep, onBefore, card)
        }
        Glass(
            Modifier.hudRect(RESULTS_PANEL_TAG).coversMap().semantics { paneTitle = title }.testTag(RESULTS_PANEL_TAG),
            shape = if (LocalPortraitHud.current) RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp) else innerCorner(top = false, mirrored),
            high = true,
        ) {
            BoxWithConstraints(Modifier.padding(PaddingValues.Absolute(left = pad.left, right = pad.right, bottom = pad.bottom))) {
                val compact = maxWidth < 560.dp
                val filtersAbove = multi || compact
                Column {
                    if (filtersAbove) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            ResultFilters(view, powerOrder, colours, onFilter, Modifier.weight(1f))
                            if (onOrderChoose != null && view.marks.isNotEmpty()) ResultOrdersButton { orderList = true }
                        }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
                    }
                    if (compact && multi) {
                        PhaseChips(view, onPart, Modifier.fillMaxWidth())
                        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        StepButton("◀", stringResource(Res.string.results_back), "btn:results-back", enabled = view.hasPrevious) { onTurnStep(-1) }
                        ShownText(view, title, if (compact) Modifier.weight(1f) else Modifier)
                        StepButton("▶", stringResource(Res.string.results_forward), "btn:results-forward", enabled = view.hasNext) { onTurnStep(1) }
                        if (multi && !compact) PhaseChips(view, onPart, Modifier.weight(1f))
                        if (!filtersAbove) {
                            ResultFilters(view, powerOrder, colours, onFilter, Modifier.weight(1f))
                            if (onOrderChoose != null && view.marks.isNotEmpty()) ResultOrdersButton { orderList = true }
                        }
                        val legendText = stringResource(Res.string.results_legend_button)
                        Box(
                            Modifier.size(HudGrid.ROW).clickable(role = Role.Button) { legend = !legend }
                                .semantics { contentDescription = legendText; if (legend) selected = true }.testTag("btn:results-legend"),
                            contentAlignment = Alignment.Center,
                        ) { Text("?", style = HudText.bodyBold, color = if (legend) Palette.Gold else Palette.Text2, modifier = Modifier.clearAndSetSemantics {}) }
                        // A screen reader would read the arrow of «Сейчас ▸» aloud; it hears what the button does.
                        val spoken = if (view.latest) null else stringResource(Res.string.results_now_spoken)
                        val nextWidth = if (compact) Modifier.widthIn(min = HudGrid.ROW) else Modifier
                        GoldButton(
                            stringResource(if (view.latest) Res.string.results_next else Res.string.results_now),
                            onNext,
                            Modifier.padding(HudGrid.GAP / 2).then(nextWidth)
                                .semantics { if (spoken != null) contentDescription = spoken }.testTag(RESULTS_NEXT_TAG),
                            textStyle = HudText.bodyBold,
                        )
                    }
                }
            }
        }
    }

    if (orderList && onOrderChoose != null && view.marks.isNotEmpty()) {
        ResultOrderPicker(view, onClose = { orderList = false }) { index ->
            orderList = false
            onOrderChoose(index)
        }
    }
}

@Composable
private fun ResultOrdersButton(onClick: () -> Unit) {
    val title = stringResource(Res.string.results_orders_list)
    Box(
        Modifier.size(HudGrid.ROW).clip(HudGrid.shape).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = title }.testTag("btn:results-orders"),
        contentAlignment = Alignment.Center,
    ) { AppIconView(AppIcon.List, Palette.Text, Modifier.size(HudGrid.ICON)) }
}

@Composable
private fun ResultOrderPicker(view: ResultsView, onClose: () -> Unit, onChoose: (Int) -> Unit) {
    val title = stringResource(Res.string.results_orders_list)
    val phase = view.report.phase.type
    val list = rememberLazyListState(view.selected ?: 0)
    Dialog(onDismissRequest = onClose) {
        Glass(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().heightIn(max = 440.dp)
                .semantics { paneTitle = title }.testTag("results-order-picker"),
            shape = HudGrid.shape,
            high = true,
        ) {
            Column(Modifier.padding(HudGrid.GAP)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = HudText.bodyBold, color = Palette.Text,
                        modifier = Modifier.weight(1f).padding(horizontal = HudGrid.GAP).semantics { heading() })
                    RoundFab(onClose, AppIcon.Close, stringResource(Res.string.close),
                        Modifier.testTag("btn:results-orders-close"), size = HudGrid.ROW)
                }
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f, fill = false).testTag("results-order-list"),
                    state = list,
                ) {
                    itemsIndexed(view.marks) { index, mark ->
                        val picked = view.selected == index
                        Column(
                            Modifier.fillMaxWidth().heightIn(min = HudGrid.ROW).clip(HudGrid.shape)
                                .background(if (picked) Palette.Gold.copy(alpha = 0.12f) else Color.Transparent)
                                .clickable(role = Role.Button) { onChoose(index) }
                                .semantics { selected = picked }.testTag("results-order-choice:$index")
                                .padding(horizontal = HudGrid.GAP, vertical = HudGrid.GAP / 2),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(stringResource(Res.string.result_line, orderText(mark.order, phase), resultWord(mark.result)),
                                style = HudText.bodyBold, color = if (picked) Palette.Gold else Palette.Text)
                            Text(powerName(mark.nation), style = HudText.small, color = Palette.Text2)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhaseChips(view: ResultsView, onPart: (Int) -> Unit, modifier: Modifier) {
    val chips = rememberScrollState()
    BoxWithConstraints(modifier) {
        // On the narrowest screens reserving both fades leaves less than one long word.
        val fade = if (maxWidth < HudGrid.ROW * 3) 0.dp else CHIPS_FADE
        val fit = maxWidth - fade * 2
        Row(
            Modifier.fillMaxWidth().edgeFades(chips, fade).testTag("results-chips").horizontalScroll(chips),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val unique = view.model.parts.map { it.phase.type }.toSet().size == view.model.parts.size
            view.model.parts.forEachIndexed { i, part ->
                StripChip(if (unique) phaseKindText(part.phase.type) else phaseText(part.phase.forResultsDisplay()), i == view.part, "results-part:$i", fit, keepInView = true, fadeWidth = fade) { onPart(i) }
            }
        }
    }
}

@Composable
private fun ResultFilters(view: ResultsView, powerOrder: List<String>, colours: Map<String, Color>, onFilter: (ResultsFilter) -> Unit, modifier: Modifier = Modifier) {
    val scroll = rememberScrollState()
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val fit = maxWidth - HudGrid.GAP * 2 - CHIPS_FADE * 2
        Row(
            Modifier.fillMaxWidth().edgeFades(scroll).testTag("results-filters")
                .horizontalScroll(scroll).padding(horizontal = HudGrid.GAP),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            StripChip(stringResource(Res.string.results_filter_mine), view.filter == ResultsFilter.Mine, "results-filter:mine", fit) { onFilter(ResultsFilter.Mine) }
            StripChip(stringResource(Res.string.results_filter_all), view.filter == ResultsFilter.All, "results-filter:all", fit) { onFilter(ResultsFilter.All) }
            StripChip(stringResource(Res.string.results_filter_contested), view.filter == ResultsFilter.Contested, "results-filter:contested", fit) { onFilter(ResultsFilter.Contested) }
            Box(Modifier.size(width = 1.dp, height = 24.dp).background(Palette.Line))
            view.powers(powerOrder).forEach { nation ->
                val on = view.filter == ResultsFilter.Power(nation)
                PowerDot(nation, colours[nation] ?: Palette.Text2, on) { onFilter(if (on) ResultsFilter.All else ResultsFilter.Power(nation)) }
            }
        }
    }
}

/**
 * The date as a heading, with the phase unless it has its own chip. For screen readers it also
 * reads every drawn order with its result and the centres that changed owner, which the map
 * itself does not.
 */
@Composable
private fun ShownText(view: ResultsView, title: String, modifier: Modifier = Modifier) {
    val displayPhase = view.report.phase.forResultsDisplay()
    val phase = phaseText(displayPhase)
    val type = view.report.phase.type
    val lines = view.marks.map { stringResource(Res.string.result_line, orderText(it.order, type), resultWord(it.result)) }
    val unowned = stringResource(Res.string.results_unowned)
    val centres = view.centreChanges.map { c ->
        stringResource(Res.string.results_centre, nodeName(c.province), c.from.ifEmpty { null }?.let { powerName(it) } ?: unowned, c.to.ifEmpty { null }?.let { powerName(it) } ?: unowned)
    }
    val spoken = (listOf("$title. $phase") + lines + centres).joinToString(". ")
    Text(
        if (view.model.parts.size > 1) seasonYearText(displayPhase) else phase,
        style = HudText.small,
        color = Palette.Text2,
        // No line cap: at large text the strip grows rather than cutting the season and year.
        modifier = modifier.widthIn(max = 140.dp).testTag("results-shown")
            .clearAndSetSemantics { heading(); text = AnnotatedString(spoken) },
    )
}

/** "Ходы", "Отступления", "Строительство": the phase chip's word; an unknown kind as the core sent it. */
@Composable
private fun phaseKindText(type: String): String =
    Res.allStringResources["phase_${type.lowercase()}"]?.let { stringResource(it) } ?: type

/** Semantics of the strip's chip row: whether it fades at its start and at its end. */
val ResultsChipsFadeKey = SemanticsPropertyKey<List<Boolean>>("ResultsChipsFade")
private var SemanticsPropertyReceiver.chipsFade by ResultsChipsFadeKey

/** The tallest a card above the strip grows (it scrolls beyond). */
private val CARD_MAX = 200.dp

/** Width of the fade at a cut edge of the chip row. */
private val CHIPS_FADE = 24.dp

/**
 * The chip row's cut edges: while [scroll] can move back the start fades out, while it can move
 * on the end does, so a chip cut at the edge reads as "more this way". Apply it before the
 * `horizontalScroll` of the same row.
 */
@Composable
private fun Modifier.edgeFades(scroll: ScrollState, fadeWidth: Dp = CHIPS_FADE): Modifier {
    val start = fadeWidth > 0.dp && scroll.canScrollBackward
    val end = fadeWidth > 0.dp && scroll.canScrollForward
    return this
        .semantics { chipsFade = listOf(start, end) }
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val w = fadeWidth.toPx().coerceAtMost(size.width / 2)
            if (start) {
                drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), startX = 0f, endX = w), size = Size(w, size.height), blendMode = BlendMode.DstIn)
            }
            if (end) {
                drawRect(
                    Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = size.width - w, endX = size.width),
                    topLeft = Offset(size.width - w, 0f),
                    size = Size(w, size.height),
                    blendMode = BlendMode.DstIn,
                )
            }
        }
}

/**
 * A chip of the strip. With [keepInView] (the phase chips) the chosen one scrolls whole into the
 * row, clear of its fades; the filter chips do not, so they neither push the phase chip out nor
 * move the row under the player's finger.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StripChip(label: String, on: Boolean, tag: String, fit: Dp, keepInView: Boolean = false, fadeWidth: Dp = CHIPS_FADE, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val inView = remember { BringIntoViewRequester() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val fade = with(density) { fadeWidth.toPx() }
    // A label wider than [fit] first takes a second line at a space ("Весна 1901" over
    // "Строительство"), then smaller letters, step by step, until it fits whole.
    val measurer = rememberTextMeasurer()
    // The width the text really gets: layout rounds the cap and each padding to pixels on its own.
    val room = with(density) { (fit.roundToPx() - CHIP_PAD.roundToPx() * 2).coerceAtLeast(1) }
    val (style, fits) = remember(label, room, density) {
        var sp = HudText.body.fontSize.value
        fun fits() = chipFits(measurer.measure(label, chipStyle(sp), maxLines = 2, constraints = Constraints(maxWidth = room)))
        while (sp > CHIP_MIN_SP && !fits()) sp -= 0.5f
        chipStyle(sp) to fits()
    }
    LaunchedEffect(on, size, fade, fit) {
        if (keepInView && on && size != IntSize.Zero) inView.bringIntoView(Rect(-fade, 0f, size.width + fade, size.height.toFloat()))
    }
    Box(
        Modifier.bringIntoViewRequester(inView).onSizeChanged { size = it }
            .sizeIn(minWidth = HudGrid.ROW, minHeight = HudGrid.ROW).clickable(role = Role.Button, onClick = onClick)
            .semantics { if (on) selected = true }.testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = style,
            color = if (on) Palette.GoldInk else Palette.Text,
            textAlign = TextAlign.Center,
            // Whole label, never "…": the row scrolls and fades at its edges instead.
            maxLines = if (fits) 2 else 1,
            softWrap = fits,
            // Too narrow even at the smallest size: the chip grows past the row, which scrolls.
            modifier = Modifier.then(if (fits) Modifier.widthIn(max = fit) else Modifier).clip(shape).background(if (on) Palette.Gold else Color.Transparent, shape)
                .border(1.dp, if (on) Color.Transparent else Palette.Line, shape).padding(horizontal = CHIP_PAD, vertical = 4.dp),
        )
    }
}

private val CHIP_PAD = 10.dp
private const val CHIP_MIN_SP = 4f

/** The chip text at [sp], its line height in the body's proportion so two lines stay compact. */
private fun chipStyle(sp: Float) = HudText.body.copy(fontSize = sp.sp, lineHeight = (sp * HudText.body.lineHeight.value / HudText.body.fontSize.value).sp)

/** Whole: within two lines, every line inside the width, a break only at a space. */
private fun chipFits(l: TextLayoutResult): Boolean {
    val t = l.layoutInput.text.text
    return !l.didOverflowHeight && !l.didOverflowWidth && (0 until l.lineCount - 1).all { t[l.getLineEnd(it) - 1] == ' ' }
}

@Composable
private fun PowerDot(nation: String, colour: Color, on: Boolean, onClick: () -> Unit) {
    val name = powerName(nation)
    Box(
        Modifier.size(HudGrid.ROW).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = name; if (on) selected = true }.testTag("results-filter:$nation"),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(if (on) 22.dp else 18.dp).background(colour, CircleShape)
                .border(if (on) 2.dp else 1.dp, if (on) Palette.Gold else Palette.Line, CircleShape),
        )
    }
}

/** A short glass note above the strip. */
@Composable
private fun Note(text: String, tag: String, modifier: Modifier) {
    Glass(modifier.coversMap().semantics(mergeDescendants = true) {}.testTag(tag), shape = HudGrid.shape, high = true) {
        val scroll = rememberScrollState()
        Text(
            text,
            style = HudText.body,
            color = Palette.Text,
            modifier = Modifier.bottomScrollCue(scroll).verticalScroll(scroll).padding(horizontal = HudGrid.PAD, vertical = HudGrid.GAP),
        )
    }
}

/**
 * The shown conflict under «Спорные»: the province with its score ("Бельгия 3 : 1 : 1") and its
 * place among them, ‹ › to step, then each of its orders with its result and, from the core's
 * strength lists, its numbers ([conflictNumbers]): none when the report has no lists, and a note
 * instead of numbers when they are uncertain (a convoy paradox). "Спорных мест нет" when the
 * phase has none.
 */
@Composable
private fun ConflictCard(view: ResultsView, onStep: (Int) -> Unit, modifier: Modifier) {
    val c = view.shownConflict
    if (c == null) {
        Note(stringResource(Res.string.results_no_conflicts), "results-conflict", modifier)
        return
    }
    val type = view.report.phase.type
    val numbers = view.shownNumbers
    val score = numbers?.score?.takeIf { it.isNotEmpty() }?.joinToString(" : ")
    val place = if (score != null) "${nodeName(c.province)} $score" else nodeName(c.province)
    Glass(modifier.coversMap().testTag("results-conflict"), shape = HudGrid.shape, high = true) {
        val scroll = key(view.turn, view.part, view.conflict) { rememberScrollState() }
        // The title row with ‹ › stays put; the order lines under it scroll when the card is short.
        Column(Modifier.padding(bottom = HudGrid.GAP)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StepButton("‹", stringResource(Res.string.results_conflict_prev), "btn:conflict-prev") { onStep(-1) }
                Text(
                    stringResource(Res.string.results_conflict_count, place, view.conflict + 1, view.conflicts.size),
                    style = HudText.bodyBold,
                    color = Palette.Gold,
                    modifier = Modifier.weight(1f, fill = false).semantics { heading() }.testTag("conflict-title"),
                )
                StepButton("›", stringResource(Res.string.results_conflict_next), "btn:conflict-next") { onStep(1) }
            }
            Column(Modifier.weight(1f, fill = false).bottomScrollCue(scroll).verticalScroll(scroll)) {
                if (numbers?.uncertain == true) {
                    Text(
                        stringResource(Res.string.results_uncertain),
                        style = HudText.small,
                        color = Palette.Text2,
                        modifier = Modifier.padding(horizontal = HudGrid.PAD, vertical = 2.dp).testTag("conflict-uncertain"),
                    )
                }
                view.marks.forEach { m ->
                    val line = stringResource(Res.string.result_line, orderText(m.order, type), resultWord(m.result))
                    val note = numbers?.orders?.get(baseOf(m.order.first()))?.mapNotNull { numbersText(it) }?.joinToString(" · ")?.ifEmpty { null }
                    Text(
                        if (note != null) "$line · $note" else line,
                        style = HudText.small,
                        color = if (m.own) Palette.Text else Palette.Text2,
                        modifier = Modifier.padding(horizontal = HudGrid.PAD, vertical = 2.dp).testTag("conflict-order:${m.order.first()}"),
                    )
                }
            }
        }
    }
}

/**
 * The picked order (android.md §3) between ‹ and ›: "Tyrolia: Move to Venice — bounced" in full
 * names, under it its place among the drawn orders and the report's notes ([ResultsView.notes]);
 * with no pick, how many orders there are and how to pick one; under «До хода» a note that the
 * map shows the positions before the turn. The text is a polite live region, so a screen reader
 * says each new pick. «До хода» (with [onBefore]) is a chip at the end.
 */
@Composable
private fun OrderCard(view: ResultsView, onStep: (Int) -> Unit, onBefore: (() -> Unit)?, modifier: Modifier, wideRetreat: Boolean = false) {
    val type = view.report.phase.type
    val i = view.selected
    val m = view.selectedMark
    val title = if (m != null) stringResource(Res.string.result_line, orderText(m.order, type), resultWord(m.result)) else stringResource(Res.string.results_order_hint, view.marks.size)
    val notes = if (i != null && m != null) view.notes(i).mapNotNull { noteText(it) } else emptyList()
    val detail = when {
        view.before -> stringResource(Res.string.results_before_note)
        i != null && m != null -> (listOf(powerName(m.nation), stringResource(Res.string.results_order_count, i + 1, view.marks.size)) + notes).joinToString(" · ")
        else -> null
    }
    Glass(modifier.coversMap().testTag("results-order"), shape = HudGrid.shape, high = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StepButton("‹", stringResource(Res.string.results_order_prev), "btn:order-prev") { onStep(-1) }
            val scroll = key(view.turn, view.part, view.filter, view.selected, view.before) { rememberScrollState() }
            Column(
                Modifier.weight(1f, fill = false).bottomScrollCue(scroll).verticalScroll(scroll).padding(vertical = HudGrid.GAP / 2)
                    .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }.testTag("order-text"),
            ) {
                Text(title, style = if (m == null || wideRetreat) HudText.small else HudText.bodyBold, color = if (m != null) Palette.Gold else Palette.Text, modifier = Modifier.testTag("order-title"))
                if (detail != null) Text(detail, style = HudText.small, color = Palette.Text2, modifier = Modifier.testTag("order-detail"))
            }
            StepButton("›", stringResource(Res.string.results_order_next), "btn:order-next") { onStep(1) }
            if (onBefore != null) {
                StripChip(stringResource(Res.string.results_before), view.before, "btn:results-before", BEFORE_CHIP_MAX) { onBefore() }
                Box(Modifier.size(width = HudGrid.GAP / 2, height = 1.dp))
            }
        }
    }
}

/** The widest «До хода» gets in the order card before its label takes a second line. */
private val BEFORE_CHIP_MAX = 112.dp

/** One of [ResultsView.notes] in words; null when there is nothing to add. */
@Composable
private fun noteText(n: ResultNote): String? = when (n) {
    is ResultNote.Score -> "${nodeName(n.province)} ${n.score.joinToString(" : ")}"
    is ResultNote.Numbers -> numbersText(n.numbers)
    is ResultNote.DislodgedBy -> stringResource(Res.string.results_dislodged_by, nodeName(n.by))
    ResultNote.Uncertain -> stringResource(Res.string.results_uncertain)
}

/**
 * One order's numbers in words: "strength 2", "strength 0 (1)" when its attack and its strength
 * against other moves differ, "head-on 1 : 1", "hold 1", or what became of a support. Null when
 * there is nothing to add (a support that counted with no failed cut).
 */
@Composable
private fun numbersText(n: OrderNumbers): String? = when (n) {
    is OrderNumbers.Strength ->
        stringResource(Res.string.results_strength, if (n.attack == n.prevent) "${n.attack}" else "${n.attack} (${n.prevent})")
    is OrderNumbers.HeadOn -> stringResource(Res.string.results_headon, n.mine, n.theirs)
    is OrderNumbers.Hold -> stringResource(Res.string.results_hold, n.hold)
    is OrderNumbers.Support -> {
        val what = when (n.result) {
            "cut" -> n.by?.let { stringResource(Res.string.results_support_cut, nodeName(it)) }
            "dislodged" -> n.by?.let { stringResource(Res.string.results_support_dislodged, nodeName(it)) }
            "notMatched" -> stringResource(Res.string.results_support_notmatched)
            "notCounted" -> stringResource(Res.string.results_support_notcounted)
            else -> null
        }
        val kept = n.notCutBy.map { stringResource(Res.string.results_notcut, nodeName(it.from), reasonText(it.reason)) }
        (listOfNotNull(what) + kept).joinToString(" · ").ifEmpty { null }
    }
}

@Composable
private fun reasonText(reason: String): String = when (reason) {
    "fromTarget" -> stringResource(Res.string.results_reason_fromtarget)
    "sameNation" -> stringResource(Res.string.results_reason_samenation)
    "convoyFailed" -> stringResource(Res.string.results_reason_convoyfailed)
    "convoyThroughTarget" -> stringResource(Res.string.results_reason_convoythroughtarget)
    else -> reason
}
@Composable
private fun StepButton(label: String, description: String, tag: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.size(HudGrid.ROW).clip(RectangleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }.testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = HudText.bodyBold, color = if (enabled) Palette.Text else Palette.Line, modifier = Modifier.clearAndSetSemantics {}) }
}
