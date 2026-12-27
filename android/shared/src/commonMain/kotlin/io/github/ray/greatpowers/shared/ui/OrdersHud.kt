package io.github.ray.greatpowers.shared.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.map.drawCrossing
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.orders.BuildCount
import io.github.ray.greatpowers.shared.orders.Chips
import io.github.ray.greatpowers.shared.orders.EnemyReach
import io.github.ray.greatpowers.shared.orders.OrderEntry
import io.github.ray.greatpowers.shared.orders.OrderSession
import io.github.ray.greatpowers.shared.orders.OrdersUiState
import io.github.ray.greatpowers.shared.orders.PickKind
import io.github.ray.greatpowers.shared.orders.ShortfallKind
import io.github.ray.greatpowers.shared.orders.Step
import io.github.ray.greatpowers.shared.orders.baseOf
import io.github.ray.greatpowers.shared.orders.isNodeToken
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.back
import io.github.ray.greatpowers.shared.resources.build_count
import io.github.ray.greatpowers.shared.resources.build_count_capped
import io.github.ray.greatpowers.shared.resources.build_count_disband
import io.github.ray.greatpowers.shared.resources.close
import io.github.ray.greatpowers.shared.resources.hint_builds
import io.github.ray.greatpowers.shared.resources.hint_disbands
import io.github.ray.greatpowers.shared.resources.hint_retreat
import io.github.ray.greatpowers.shared.resources.order_cancel
import io.github.ray.greatpowers.shared.resources.order_cancel_build
import io.github.ray.greatpowers.shared.resources.order_cancel_disband
import io.github.ray.greatpowers.shared.resources.order_delete
import io.github.ray.greatpowers.shared.resources.order_error
import io.github.ray.greatpowers.shared.resources.order_missing
import io.github.ray.greatpowers.shared.resources.orders_empty
import io.github.ray.greatpowers.shared.resources.orders_none
import io.github.ray.greatpowers.shared.resources.orders_sheet_title
import io.github.ray.greatpowers.shared.resources.orders_targets
import io.github.ray.greatpowers.shared.resources.prompt_coast
import io.github.ray.greatpowers.shared.resources.prompt_coast_for
import io.github.ray.greatpowers.shared.resources.prompt_convoy_army
import io.github.ray.greatpowers.shared.resources.prompt_convoy_destination
import io.github.ray.greatpowers.shared.resources.prompt_destination
import io.github.ray.greatpowers.shared.resources.prompt_limit
import io.github.ray.greatpowers.shared.resources.prompt_limit_builds
import io.github.ray.greatpowers.shared.resources.prompt_limit_disbands
import io.github.ray.greatpowers.shared.resources.prompt_enemy_reach
import io.github.ray.greatpowers.shared.resources.prompt_no_orders
import io.github.ray.greatpowers.shared.resources.prompt_other
import io.github.ray.greatpowers.shared.resources.prompt_retreat
import io.github.ray.greatpowers.shared.resources.prompt_select_build
import io.github.ray.greatpowers.shared.resources.prompt_select_disband
import io.github.ray.greatpowers.shared.resources.prompt_select_dislodged
import io.github.ray.greatpowers.shared.resources.prompt_support_destination
import io.github.ray.greatpowers.shared.resources.prompt_support_destination_of
import io.github.ray.greatpowers.shared.resources.prompt_support_unit
import io.github.ray.greatpowers.shared.resources.prompt_tap_dislodged
import io.github.ray.greatpowers.shared.resources.prompt_crossing
import io.github.ray.greatpowers.shared.resources.prompt_crossing_army
import io.github.ray.greatpowers.shared.resources.prompt_type
import io.github.ray.greatpowers.shared.resources.prompt_unit_type
import io.github.ray.greatpowers.shared.resources.ready
import io.github.ray.greatpowers.shared.resources.ready_desc
import io.github.ray.greatpowers.shared.resources.ready_running
import io.github.ray.greatpowers.shared.resources.target_hold
import io.github.ray.greatpowers.shared.resources.unit_tile_desc
import io.github.ray.greatpowers.shared.resources.unit_tile_no_order
import io.github.ray.greatpowers.shared.resources.via_convoy
import io.github.ray.greatpowers.shared.tutorial.spotTarget
import org.jetbrains.compose.resources.stringResource

/** Test tag of the progress shown on Ready while it runs Submit and Advance. */
const val READY_PROGRESS_TAG = "ready-progress"

/** Test tag of the Ready badge "entered/expected". */
const val READY_BADGE_TAG = "ready-badge"

/** Test tags of the orders button (top of the unit column) and the orders sheet (architecture §13). */
const val ORDERS_HANDLE_TAG = "orders-handle"
const val ORDERS_SHEET_TAG = "sheet:orders"

/** Test tags of the order line while an entry is open, and while nothing is selected. */
const val PROMPT_PILL_TAG = "prompt-pill"
const val HINT_PILL_TAG = "hint-pill"

/** Test tag of the build count line of an Adjustment phase; its text is `build-count-text`. */
const val BUILD_COUNT_TAG = "build-count"

/** Test tag prefix of a unit tile in the unit column (`unit-tile:<province>`). */
const val UNIT_TILE_TAG = "unit-tile"

/**
 * Callbacks of the order entry controls (fan buttons, order line, unit column, orders sheet, Ready); each
 * one forwards to [GameStateHolder]. Taps carry where the finger went down ([PanelTap], null
 * when unknown) for the double-tap guard.
 */
class OrderPanelActions(
    val onChip: (String, PanelTap?) -> Unit = { _, _ -> },
    val onBackToTypes: (PanelTap?) -> Unit = {},
    val onViaConvoy: (Boolean, PanelTap?) -> Unit = { _, _ -> },
    val onPick: (String, PanelTap?) -> Unit = { _, _ -> },
    val onCancel: () -> Unit = {},
    val onCancelOrder: (PanelTap?) -> Unit = {},
    val onDelete: (String, PanelTap?) -> Unit = { _, _ -> },
    val onReady: () -> Unit = {},
    val onSelect: (String) -> Unit = {},
)

/**
 * The position (root coordinates) where the current gesture on an order control went down. A
 * click on that gesture takes it; when the gesture ends without a click (drag, cancel) it is
 * cleared, so a later click without a pointer (TalkBack, Switch Access, keyboard) never
 * inherits a stale position.
 */
class PanelPress(val slop: Float) {
    var at: Offset? = null

    fun take(): PanelTap? = at?.let { PanelTap(it.x, it.y, slop) }.also { at = null }
}

/** Records the down position of every gesture on this element in [press] (root coordinates). */
fun Modifier.trackPress(press: PanelPress): Modifier = composed {
    val origin = remember { floatArrayOf(0f, 0f) }
    this
        .onGloballyPositioned { val p = it.positionInRoot(); origin[0] = p.x; origin[1] = p.y }
        .pointerInput(press) {
            // Down is recorded before the children see it (Initial pass); the up is looked at
            // after they handled it (Final pass), so a click on this up has already taken the
            // position, and anything left over is stale.
            awaitPointerEventScope {
                while (true) {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    e.changes.firstOrNull { it.changedToDown() }?.let { press.at = Offset(origin[0] + it.position.x, origin[1] + it.position.y) }
                }
            }
        }
        .pointerInput(press) {
            awaitPointerEventScope {
                while (true) {
                    val e = awaitPointerEvent(PointerEventPass.Final)
                    if (e.changes.all { !it.pressed }) press.at = null
                }
            }
        }
}

/** [actions] with the position of the press taken from [press] on every tap. */
fun pressed(actions: OrderPanelActions, press: PanelPress) = OrderPanelActions(
    onChip = { c, _ -> actions.onChip(c, press.take()) },
    onBackToTypes = { actions.onBackToTypes(press.take()) },
    onViaConvoy = { on, _ -> actions.onViaConvoy(on, press.take()) },
    onPick = { t, _ -> actions.onPick(t, press.take()) },
    onCancel = actions.onCancel,
    onCancelOrder = { _ -> actions.onCancelOrder(press.take()) },
    onDelete = { src, _ -> actions.onDelete(src, press.take()) },
    onReady = actions.onReady,
    onSelect = actions.onSelect,
)


/**
 * The order types of the fan for a unit with the [legal] types, in fixed slots: Movement always
 * shows Hold, Move, Support and Convoy and Retreat shows Retreat and Disband, so a button keeps
 * its place whatever the unit can do (the ones it cannot do are greyed); an Adjustment shows
 * the legal type (Build or Disband).
 */
fun fanTypes(phase: String?, legal: List<String>): List<String> {
    val fixed = when (phase) {
        "Movement" -> listOf(Chips.HOLD, Chips.MOVE, Chips.SUPPORT, Chips.CONVOY)
        "Retreat" -> listOf(Chips.RETREAT, Chips.DISBAND)
        else -> emptyList()
    }
    return fixed + legal.filter { it !in fixed }
}

/** The number of fan slots for the open entry: the fixed types of the phase, or more for the choices of a pick. */
fun fanSlots(state: OrdersUiState, chips: List<ArcChip>): Int {
    val draft = state.draft ?: return 0
    val types = fanTypes(state.entry?.tree?.phase?.type, state.entry?.chips(draft.source).orEmpty())
    return maxOf(types.size, chips.maxOfOrNull { it.slot + 1 } ?: 0)
}

/**
 * The buttons of the order fan for the current step. Choosing the type: every type of the phase
 * in its fixed slot ([fanTypes]); the legal ones are `order-type:<Chip>`, the others greyed
 * `order-off:<Chip>`. During a pick the type buttons go, so the fan never hides a target of the
 * pick (the order line names the chosen type, and its icon goes back to the types); the slots,
 * top first, take the non-map choices of the step (`choice:<token>`: unit types of a build,
 * coasts), which never come with target dots. The via-convoy switch of a Move is in the order
 * line ([OrderLine]).
 */
@Composable
fun arcChips(state: OrdersUiState, actions: OrderPanelActions): List<ArcChip> {
    val draft = state.draft ?: return emptyList()
    val entry = state.entry ?: return emptyList()
    val phase = entry.tree.phase.type
    return when (val step = state.step) {
        is Step.ChooseType -> {
            val types = fanTypes(phase, step.chips).mapIndexed { i, chip ->
                val legal = chip in step.chips
                ArcChip(
                    if (legal) "order-type:$chip" else "order-off:$chip", chipLabel(chip), chipIcon(chip), { actions.onChip(chip, null) },
                    role = Role.Tab, slot = i, disabled = !legal,
                )
            }
            // A source that already has an Adjustment order offers its cancel below the types.
            if (OrderSession.canCancelOrder(state)) {
                val disband = entry.tree.mustDisband > 0
                types + ArcChip(
                    "order-cancel:${draft.source}",
                    stringResource(if (disband) Res.string.order_cancel_disband else Res.string.order_cancel_build),
                    AppIcon.Close, { actions.onCancelOrder(null) }, slot = types.size, wideLabel = true,
                )
            } else {
                types
            }
        }
        is Step.Pick -> {
            val choices = if (step.kind == PickKind.Coast || step.kind == PickKind.UnitType) step.options else state.choices
            choices.mapIndexed { i, token ->
                val label = if (isNodeToken(token)) shortNodeName(token) else choiceLabel(token)
                ArcChip("choice:$token", label, choiceIcon(token), { actions.onPick(token, null) }, slot = i)
            }
        }
        else -> emptyList()
    }
}

/** Labels of the targets of the current pick for the map dots and the sheet list. */
@Composable
fun targetLabels(state: OrdersUiState): Map<String, String> {
    val step = state.step as? Step.Pick ?: return emptyMap()
    // The coast of a build is a chip of the arc, not a place on the map.
    if (step.kind == PickKind.Coast) return emptyMap()
    // Support of a hold: the destination is the supported unit's own province.
    val holdOf = if (step.kind == PickKind.SupportDestination) state.draft?.picks?.firstOrNull() else null
    val hold = stringResource(Res.string.target_hold, "%s")
    return state.targets.associateWith { node ->
        val name = shortNodeName(node)
        if (holdOf != null && baseOf(node) == baseOf(holdOf)) hold.replace("%s", name) else name
    }
}

/** The prompt of the current entry step in full. */
@Composable
private fun promptOf(state: OrdersUiState): String {
    val draft = state.draft ?: return ""
    val step = state.step as? Step.Pick ?: return stringResource(Res.string.prompt_type)
    val chip = draft.chip.orEmpty()
    val supported = draft.picks.firstOrNull()
    val unitType = draft.picks.lastOrNull()?.takeIf { !isNodeToken(it) }
    return when {
        step.kind == PickKind.SupportDestination && supported != null -> stringResource(Res.string.prompt_support_destination_of, nodeName(supported))
        step.kind == PickKind.Destination && chip == Chips.RETREAT -> stringResource(Res.string.prompt_retreat)
        // The coast of a build names the unit type picked before it ("Fleet: choose the coast.").
        step.kind == PickKind.Coast && unitType != null -> stringResource(Res.string.prompt_coast_for, choiceLabel(unitType))
        else -> stringResource(
            when (step.kind) {
                PickKind.Destination -> Res.string.prompt_destination
                PickKind.SupportedUnit -> Res.string.prompt_support_unit
                PickKind.SupportDestination -> Res.string.prompt_support_destination
                PickKind.ConvoyedArmy -> Res.string.prompt_convoy_army
                PickKind.ConvoyDestination -> Res.string.prompt_convoy_destination
                PickKind.UnitType -> Res.string.prompt_unit_type
                PickKind.Coast -> Res.string.prompt_coast
                PickKind.Other -> Res.string.prompt_other
            },
        )
    }
}


/** The full-limit hint: all builds (or disbands) are used, and a tap on one cancels it. */
@Composable
private fun limitText(entry: OrderEntry): String =
    stringResource(if (entry.tree.mustDisband > 0) Res.string.prompt_limit_disbands else Res.string.prompt_limit_builds)

/**
 * What the selected unit still lets the player do, when it has no open entry: its rule, or why
 * it takes no order. Another power's unit with its moves outlined ([reach]) says so.
 */
@Composable
private fun selectionPrompt(state: OrdersUiState, reach: EnemyReach? = null): String? {
    val selected = state.selected ?: return null
    val entry = state.entry ?: return null
    val phase = entry.tree.phase.type
    return when {
        reach != null -> stringResource(Res.string.prompt_enemy_reach, nodeName(selected), powerName(reach.nation))
        // A tap on a legal Adjustment root at the full limit: all builds (or disbands) are used,
        // and a tap on one cancels it. The next tap or order change clears this hint. Short
        // enough for one line on a small screen; the province is the selection on the map.
        state.limitFull != null -> limitText(entry)
        // Retreat: the province also holds the attacker; the dislodged unit has its own token.
        phase == "Retreat" && entry.roots(selected).isNotEmpty() -> stringResource(Res.string.prompt_tap_dislodged, nodeName(selected))
        // An Adjustment root without a new order: the full-limit tap above reports the limit;
        // any other tap says nothing (the phase hint in the sheet gives the counts).
        phase == "Adjustment" && entry.roots(selected).isNotEmpty() -> null
        entry.roots(selected).isNotEmpty() -> stringResource(Res.string.prompt_limit, nodeName(selected))
        else -> stringResource(Res.string.prompt_no_orders, nodeName(selected))
    }
}

/**
 * Lines the order line takes at most at [fontScale]: two for large text, one above twice the
 * normal size (or the line would take the room the order fan needs above it), and one while the
 * type is being chosen ([choosingType]), when the whole fan stands above it.
 */
fun orderLineLines(fontScale: Float, choosingType: Boolean): Int =
    if (!choosingType && fontScale > 1.01f && fontScale <= 2.01f) 2 else 1

/**
 * The order line at the start of the bottom edge, shown only while a unit or province is
 * selected: while an order is entered the unit (`order-unit`), what to do next (`order-prompt`)
 * and a cancel control (`btn:cancel-order`), tagged [PROMPT_PILL_TAG]; for a selection without an
 * order what it can do ([HINT_PILL_TAG], text `hint-pill-text`). During an army's Move pick with
 * convoyed destinations the via-convoy switch (`toggle:via-convoy`) stands before the cancel
 * control; its text stays whole and the prompt gives way. The line's glass is
 * [HudGrid.LINE] tall and as wide as its text; its buttons are [HudGrid.ROW] tabs rising above
 * it. Text keeps to one line with an ellipsis; large text (up to twice the normal size) takes
 * at most two lines, broken between words, but one while the type is chosen, the prompt cut
 * before the unit's name ([orderLineLines]). The whole text is the row's description. Taps on it never reach the map.
 * In an Adjustment phase with nothing else to say, the line shows the build [count]
 * ([BUILD_COUNT_TAG]): centres, units and the builds (or disbands) the core allows, in up to three lines.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OrderLine(
    state: OrdersUiState,
    actions: OrderPanelActions,
    modifier: Modifier = Modifier,
    count: BuildCount? = null,
    reach: EnemyReach? = null,
    press: PanelPress? = null,
    crossingRoute: String? = null,
) {
    val draft = state.draft
    val choosingType = draft != null && state.step is Step.ChooseType
    val lines = orderLineLines(LocalDensity.current.fontScale, choosingType)
    val wrap = lines > 1
    // A full-limit tap during an open pick explains the limit in the prompt's place; the pick
    // stays open (its fan and cancel keep working). The next tap or order change clears it.
    val limitHint = if (state.limitFull != null && state.entry != null) limitText(state.entry) else null
    val selection = if (draft == null && state.selected != null && state.entry != null) selectionPrompt(state, reach) else null
    when {
        draft != null -> {
            val bridge = crossingRoute?.takeIf { choosingType && limitHint == null }
                ?.let { stringResource(Res.string.prompt_crossing, it) }
            val unitName = nodeName(draft.source)
            val prompt = limitHint ?: if (choosingType) stringResource(Res.string.prompt_type) else promptOf(state)
            val spoken = if (bridge == null) "$unitName: $prompt" else "$unitName: $prompt $bridge"
            val desc = stringResource(Res.string.order_cancel)
            val back = if (state.step is Step.Pick) stringResource(Res.string.back) else null
            // An army's Move with convoyed destinations: the switch between them and the plain ones.
            val viaConvoy = state.step is Step.Pick && draft.chip == Chips.MOVE && state.entry?.hasViaConvoy(draft.source) == true
            LineRow(
                modifier, PROMPT_PILL_TAG, spoken, draft.chip?.let(::chipIcon) ?: AppIcon.Bulb,
                bridgeIcon = bridge != null,
                onIcon = back?.let { desc -> desc to { if (!state.busy) actions.onBackToTypes(null) } },
                trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (viaConvoy) ViaConvoySwitch(draft.viaConvoy, enabled = !state.busy, press) { actions.onViaConvoy(it, null) }
                    Box(
                        Modifier
                            .size(HudGrid.ROW)
                            .clickable(enabled = !state.busy, role = Role.Button, onClick = actions.onCancel)
                            .semantics { contentDescription = desc }
                            .testTag("btn:cancel-order"),
                        contentAlignment = Alignment.Center,
                    ) { AppIconView(AppIcon.Close, Palette.Text2, Modifier.size(HudGrid.ICON)) }
                }
            }) {
                if (bridge != null) {
                    Column(Modifier.weight(1f, fill = false)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(HudGrid.GAP), maxLines = 2) {
                            Text(unitName, style = HudText.bodyBold, color = Palette.Gold, maxLines = 1, modifier = Modifier.testTag("order-unit"))
                            Text(prompt, style = HudText.body, color = Palette.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("order-prompt"))
                        }
                        Text(bridge, style = HudText.small, color = Palette.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("bridge-route"))
                    }
                } else if (wrap) {
                    // Large text: the prompt goes under the name when they do not fit side by
                    // side, and breaks only between words; two lines at most.
                    FlowRow(Modifier.weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(HudGrid.GAP), maxLines = 2) {
                        Text(unitName, style = HudText.bodyBold, color = Palette.Gold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("order-unit"))
                        Text(prompt, style = HudText.body, color = Palette.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("order-prompt"))
                    }
                } else {
                    // Choosing the type, the prompt gives way before the unit's name.
                    Text(
                        unitName, style = HudText.bodyBold, color = Palette.Gold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = (if (choosingType) Modifier else Modifier.widthIn(max = 180.dp)).testTag("order-unit"),
                    )
                    Text(
                        prompt, style = HudText.body, color = Palette.Text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false).testTag("order-prompt"),
                    )
                }
            }
        }
        selection != null -> {
            val bridge = crossingRoute?.takeIf { reach == null && limitHint == null }
            val hint = if (bridge != null) stringResource(Res.string.prompt_crossing_army, bridge) else selection
            LineRow(modifier, HINT_PILL_TAG, hint, AppIcon.Bulb, bridgeIcon = bridge != null) {
                Text(hint, style = HudText.body, color = Palette.Text, maxLines = if (bridge != null) 2 else lines, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).testTag("hint-pill-text"))
            }
        }
        count != null -> {
            val text = buildCountText(count)
            LineRow(modifier, BUILD_COUNT_TAG, text, if (count.disbands > 0) AppIcon.Trash else AppIcon.Plus) {
                // It wraps even at normal size: the capped Russian text is wider than a small
                // phone's map side, and takes three lines there at twice the size. No fan stands
                // above this line, so its height takes no room from one.
                Text(text, style = HudText.body, color = Palette.Text, maxLines = BUILD_COUNT_LINES, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).testTag("$BUILD_COUNT_TAG-text"))
            }
        }
    }
}

/**
 * The via-convoy switch of the order line (`toggle:via-convoy`, a switch for TalkBack): a ship
 * and "Via convoy" in a tap area at least [HudGrid.ROW] high, gold while [on]. Its text never
 * shortens. With [press] the tap carries its position for the double-tap guard.
 */
@Composable
private fun ViaConvoySwitch(on: Boolean, enabled: Boolean, press: PanelPress?, onChange: (Boolean) -> Unit) {
    val ink = if (on) Palette.GoldInk else Palette.Text
    Box(
        Modifier
            .heightIn(min = HudGrid.ROW)
            .then(if (press != null) Modifier.trackPress(press) else Modifier)
            .toggleable(value = on, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .testTag("toggle:via-convoy")
            .padding(start = HudGrid.GAP / 2),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .background(if (on) Palette.Gold else Glass.FillHigh, HudGrid.shape)
                .border(if (on) BorderStroke(1.5.dp, Palette.Ink) else BorderStroke(1.dp, Palette.Line), HudGrid.shape)
                .padding(horizontal = HudGrid.GAP, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            AppIconView(AppIcon.Ship, ink, Modifier.size(HudGrid.ICON))
            Text(stringResource(Res.string.via_convoy), style = HudText.body, color = ink, maxLines = 1, softWrap = false, modifier = Modifier.testTag("via-convoy-text"))
        }
    }
}

/** Lines the build count line takes at most. */
private const val BUILD_COUNT_LINES = 3

/** «Centres X, units Y: you can build Z», naming the free home centres when they cap Z, or the disbands. */
@Composable
private fun buildCountText(c: BuildCount): String = when {
    c.disbands > 0 -> stringResource(Res.string.build_count_disband, c.centres, c.units, c.disbands)
    c.capped -> stringResource(Res.string.build_count_capped, c.centres, c.units, c.builds)
    else -> stringResource(Res.string.build_count, c.centres, c.units, c.builds)
}

@Composable
private fun LineRow(
    modifier: Modifier,
    tag: String,
    description: String,
    icon: AppIcon,
    bridgeIcon: Boolean = false,
    onIcon: Pair<String, () -> Unit>? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val mirrored = LocalHudPrefs.current.leftHanded
    val corner = innerCorner(top = false, mirrored)
    // Every part's glass reaches the bottom edge; the outermost part also the side edge.
    val pad = LocalEdgePad.current
    val first = if (onIcon != null) 0 else 1
    val last = if (trailing != null) 2 else 1
    fun padOf(i: Int) = PaddingValues.Absolute(
        left = if (i == first) pad.left else 0.dp,
        right = if (i == last) pad.right else 0.dp,
        bottom = pad.bottom,
    )
    Row(
        modifier.hudRect(tag).semantics { contentDescription = description }.testTag(tag),
        verticalAlignment = Alignment.Bottom,
    ) {
        if (onIcon != null) {
            Glass(Modifier.coversMap(), shape = RectangleShape) {
                Box(
                    Modifier
                        .padding(padOf(0))
                        .size(HudGrid.ROW)
                        .clickable(role = Role.Button, onClick = onIcon.second)
                        .semantics { contentDescription = onIcon.first }
                        .testTag("btn:back-to-types"),
                    contentAlignment = Alignment.Center,
                ) { AppIconView(icon, Palette.Gold, Modifier.size(HudGrid.ICON)) }
            }
        }
        Glass(Modifier.weight(1f, fill = false).coversMap().testTag("order-line-glass"), shape = if (trailing == null) corner else RectangleShape) {
            Row(
                Modifier.padding(padOf(1)).heightIn(min = HudGrid.LINE).padding(horizontal = HudGrid.PAD),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(HudGrid.GAP),
            ) {
                if (onIcon == null) {
                    if (bridgeIcon) Canvas(Modifier.size(HudGrid.ICON)) {
                        drawCrossing(Offset(0f, size.height * 0.68f), Offset(size.width, size.height * 0.32f), 1f, selected = true)
                    } else AppIconView(icon, Palette.Gold, Modifier.size(HudGrid.ICON))
                }
                content()
            }
        }
        if (trailing != null) Glass(Modifier.coversMap(), shape = corner) { Box(Modifier.padding(padOf(2))) { trailing() } }
    }
}

/**
 * Units that still need an order and have none (Movement and Retreat; an Adjustment counts
 * builds or disbands, not units), in board order.
 */
fun missingOrders(state: OrdersUiState): List<String> = OrderSession.missingSources(state)

/**
 * The unit column of the rail on the screen edge (architecture §13): the orders button
 * ([ORDERS_HANDLE_TAG], opens and closes the orders sheet; [sheetOpen] marks it) and one
 * icon-only tile per unit or build site that takes an order this phase (`unit-tile:<province>`):
 * [HudGrid.TILE] drawn in a [HudGrid.ROW] tap cell, one column, two above
 * [HudGrid.ONE_COLUMN_UNITS] units; grey once it has an order, framed in gold while selected; a
 * tap selects it. It scrolls when the units do not fit. A tile's order text says "via convoy"
 * for a source in [convoyOnly] ([io.github.ray.greatpowers.shared.orders.ConvoyOnly.sources]).
 */
@Composable
fun UnitColumn(
    state: OrdersUiState,
    game: StateDto,
    sheetOpen: Boolean,
    onOrders: () -> Unit,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    convoyOnly: Set<String> = emptySet(),
) {
    val sources = state.entry?.sources.orEmpty().toList()
    val selected = (state.draft?.source ?: state.selected)?.let(::baseOf)
    val perRow = if (sources.size > HudGrid.ONE_COLUMN_UNITS) 2 else 1
    val pad = LocalEdgePad.current
    val portrait = LocalPortraitHud.current
    Glass(modifier.coversMap(), shape = RectangleShape) {
        if (portrait) {
            Row(
                Modifier
                    .padding(PaddingValues.Absolute(left = pad.left, top = pad.top, right = pad.right, bottom = pad.bottom))
                    .fillMaxWidth()
                    .heightIn(min = HudGrid.ROW)
                    .hudRect("unit-column")
                    .testTag("unit-column")
                    .padding(horizontal = HudGrid.TILE_GAP),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val spoken = stringResource(Res.string.orders_sheet_title, state.orders.size, OrderSession.expected(state))
                Box(
                    Modifier
                        .size(HudGrid.ROW)
                        .clickable(role = Role.Button, onClick = onOrders)
                        .semantics(mergeDescendants = true) {
                            this.selected = sheetOpen
                            text = AnnotatedString(spoken)
                        }
                        .testTag(ORDERS_HANDLE_TAG),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(HudGrid.TILE)
                            .background(if (sheetOpen) Palette.Gold.copy(alpha = 0.25f) else Color.Transparent, HudGrid.shape),
                        contentAlignment = Alignment.Center,
                    ) { AppIconView(AppIcon.List, Palette.Gold, Modifier.size(HudGrid.ICON)) }
                }
                if (sources.isNotEmpty()) {
                    val scroll = rememberScrollState()
                    Row(Modifier.weight(1f).horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically) {
                        sources.forEach { src ->
                            UnitTile(src, unitIcon(game, src), state.orders[src], src in convoyOnly, src == selected, state.entry?.tree?.phase?.type.orEmpty(), enabled = !state.busy) { onSelect(src) }
                        }
                    }
                }
            }
        } else {
            Column(
                Modifier
                    .padding(PaddingValues.Absolute(left = pad.left, top = pad.top, right = pad.right))
                    .widthIn(min = HudGrid.RAIL)
                    .fillMaxHeight()
                    .hudRect("unit-column")
                    .testTag("unit-column")
                    .padding(HudGrid.TILE_GAP),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Spoken with the count, as the sheet's title says it ("Orders 1/3").
                val spoken = stringResource(Res.string.orders_sheet_title, state.orders.size, OrderSession.expected(state))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(HudGrid.ROW)
                        .clickable(role = Role.Button, onClick = onOrders)
                        .semantics(mergeDescendants = true) {
                            this.selected = sheetOpen
                            text = AnnotatedString(spoken)
                        }
                        .testTag(ORDERS_HANDLE_TAG),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(HudGrid.TILE)
                            .background(if (sheetOpen) Palette.Gold.copy(alpha = 0.25f) else Color.Transparent, HudGrid.shape),
                        contentAlignment = Alignment.Center,
                    ) { AppIconView(AppIcon.List, Palette.Gold, Modifier.size(HudGrid.ICON)) }
                }
                if (sources.isNotEmpty()) {
                    val scroll = rememberScrollState()
                    Column(Modifier.weight(1f, fill = false).verticalScroll(scroll)) {
                        sources.chunked(perRow).forEach { cells ->
                            Row {
                                cells.forEach { src ->
                                    UnitTile(src, unitIcon(game, src), state.orders[src], src in convoyOnly, src == selected, state.entry?.tree?.phase?.type.orEmpty(), enabled = !state.busy) { onSelect(src) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The icon of the unit in [base] (the dislodged one in a Retreat), or a plus for an empty build site. */
private fun unitIcon(game: StateDto, base: String): AppIcon {
    val type = if (game.phase.type == "Retreat") {
        game.dislodged.firstOrNull { baseOf(it.province) == base }?.type
    } else {
        null
    } ?: game.units.firstOrNull { baseOf(it.province) == base }?.type
    return when (type) {
        "Army" -> AppIcon.Swords
        "Fleet" -> AppIcon.Ship
        else -> AppIcon.Plus
    }
}

@Composable
private fun UnitTile(src: String, icon: AppIcon, order: List<String>?, convoyOnly: Boolean, selected: Boolean, phaseType: String, enabled: Boolean, onClick: () -> Unit) {
    // The order text names the unit itself ("Yorkshire: Move to Norway"); only "no order" needs the name.
    val desc = order?.let { orderText(it, phaseType, convoyOnly) } ?: stringResource(Res.string.unit_tile_desc, nodeName(src), stringResource(Res.string.unit_tile_no_order))
    val done = order != null
    Box(
        Modifier
            .size(HudGrid.ROW)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = desc
                this.selected = selected
            }
            .testTag("$UNIT_TILE_TAG:$src"),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(HudGrid.TILE)
                .background(if (selected) Palette.Gold.copy(alpha = 0.25f) else Glass.FillHigh, HudGrid.shape)
                .border(if (selected) BorderStroke(2.dp, Palette.Gold) else BorderStroke(1.dp, Palette.Line), HudGrid.shape),
            contentAlignment = Alignment.Center,
        ) {
            AppIconView(
                icon,
                if (done && !selected) Palette.Text2.copy(alpha = 0.55f) else Palette.Gold,
                Modifier.size(HudGrid.ICON),
            )
        }
    }
}

/**
 * The orders sheet (`sheet:orders`, architecture §13): a glass panel beside the unit column,
 * as tall as the room between the top bar and the bottom allows; it scrolls inside. Its title
 * row (`orders-title`, "Orders n/m") has a close button (`btn:close-orders`). Inside: the phase
 * rule, the accessible list of the current pick's targets (`target:<node>`), the rows
 * `order-row:<src>` (order text, Submit error `order-error:<src>`, delete `order-delete:<src>`),
 * the rows of the missing orders (`order-missing:<src>` per unit; in an Adjustment phase one row
 * `order-missing:disbands` or `order-missing:builds`) and the error of a failed Ready
 * (`order-panel-error`). With [missingFirst] (Show on the Ready confirmation card) the missing
 * rows come first, above the phase rule and the entered orders. A row's text wraps between
 * words and is never cut: the row grows as tall as its text needs. The row of a source in
 * [convoyOnly] ([io.github.ray.greatpowers.shared.orders.ConvoyOnly.sources]) says "via convoy".
 * A target in [targetConvoy] (node → "Norway, via convoy", the convoy-only targets of the pick,
 * as the map dots have them) shows a small ship and carries that description.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OrdersSheet(
    state: OrdersUiState,
    actions: OrderPanelActions,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    press: PanelPress? = null,
    missingFirst: Boolean = false,
    shape: Shape = HudGrid.shape,
    convoyOnly: Set<String> = emptySet(),
    targetConvoy: Map<String, String> = emptyMap(),
) {
    val phaseType = state.entry?.tree?.phase?.type.orEmpty()
    Glass(
        modifier
            .fillMaxWidth()
            .hudRect(ORDERS_SHEET_TAG)
            .coversMap()
            .then(if (press != null) Modifier.trackPress(press) else Modifier)
            .testTag(ORDERS_SHEET_TAG),
        shape = shape,
        high = true,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = HudGrid.ROW).padding(start = HudGrid.PAD),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(Res.string.orders_sheet_title, state.orders.size, OrderSession.expected(state)),
                    style = HudText.bodyBold,
                    color = Palette.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).semantics { heading() }.testTag("orders-title"),
                )
                val close = stringResource(Res.string.close)
                Box(
                    Modifier
                        .size(HudGrid.ROW)
                        .clip(HudGrid.shape)
                        .clickable(role = Role.Button, onClick = onClose)
                        .semantics { contentDescription = close }
                        .testTag("btn:close-orders"),
                    contentAlignment = Alignment.Center,
                ) { AppIconView(AppIcon.Close, Palette.Text2, Modifier.size(HudGrid.ICON)) }
            }
            val scroll = rememberScrollState()
            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false).bottomScrollCue(scroll).verticalScroll(scroll).testTag("orders-scroll")
                    .padding(start = HudGrid.PAD, end = 4.dp, bottom = HudGrid.GAP),
            ) {
                if (missingFirst) MissingRows(state, actions)
                SheetPrompt(state)
                val targets = targetLabels(state)
                if (targets.isNotEmpty()) {
                    Text(stringResource(Res.string.orders_targets), style = HudText.small, color = Palette.Text2, modifier = Modifier.padding(vertical = 4.dp))
                    FlowRow(
                        Modifier.padding(bottom = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(HudGrid.TILE_GAP),
                        verticalArrangement = Arrangement.spacedBy(HudGrid.TILE_GAP),
                    ) {
                        targets.forEach { (node, label) ->
                            SheetTarget(label, "target:$node", targetConvoy[node], enabled = !state.busy) { actions.onPick(node, null) }
                        }
                    }
                }
                if (state.orders.isEmpty()) {
                    // "Units without an order hold" is true only for Movement; other phases say their rule above.
                    SheetText(
                        stringResource(if (phaseType == "Movement") Res.string.orders_empty else Res.string.orders_none),
                        Modifier.testTag("orders-empty"),
                    )
                }
                state.orders.forEach { (src, order) ->
                    OrderRow(src, orderText(order, phaseType, src in convoyOnly), state.rowErrors[src], enabled = !state.busy) { actions.onDelete(src, null) }
                }
                if (!missingFirst) MissingRows(state, actions)
                state.error?.let {
                    SheetText(stringResource(Res.string.order_error, it), Modifier.testTag("order-panel-error"), color = Palette.Error)
                }
            }
        }
    }
}

/** One muted rule or note of the sheet, at least a row tall; it wraps, and the full text is its semantics. */
@Composable
private fun SheetText(text: String, modifier: Modifier = Modifier, color: Color = Palette.Text2) {
    Box(Modifier.fillMaxWidth().heightIn(min = HudGrid.ROW), contentAlignment = Alignment.CenterStart) {
        // A rule of the sheet wraps: the sheet is the place for the whole text.
        Text(text, style = HudText.body, color = color, modifier = modifier.padding(vertical = 4.dp))
    }
}

/** The phase rule at the top of the sheet: what to tap (no entry open) and the Retreat/Adjustment rule. */
@Composable
private fun SheetPrompt(state: OrdersUiState) {
    val tree = state.entry?.tree
    val phase = tree?.phase?.type
    val mustDisband = tree?.mustDisband ?: 0
    val maxOrders = tree?.maxOrders ?: 0
    if (state.draft == null) {
        val text = selectionPrompt(state) ?: when {
            phase == "Retreat" -> stringResource(Res.string.prompt_select_dislodged)
            phase == "Adjustment" && mustDisband > 0 -> stringResource(Res.string.prompt_select_disband)
            phase == "Adjustment" -> stringResource(Res.string.prompt_select_build)
            // Movement with nothing selected: the order line says what to tap, and the rows of
            // units without an order start right under the title.
            else -> null
        }
        if (text != null) SheetText(text, Modifier.testTag("order-prompt"))
    }
    val hint = when {
        phase == "Retreat" -> stringResource(Res.string.hint_retreat)
        phase == "Adjustment" && mustDisband > 0 -> stringResource(Res.string.hint_disbands, state.orders.size, mustDisband)
        phase == "Adjustment" -> stringResource(Res.string.hint_builds, state.orders.size, maxOrders)
        else -> null
    }
    if (hint != null) SheetText(hint, Modifier.testTag("phase-hint"))
}

/** One target of the sheet's list; with [viaConvoy] (its description) it shows a small ship after the label. */
@Composable
private fun SheetTarget(label: String, tag: String, viaConvoy: String?, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .sizeIn(minHeight = HudGrid.ROW, minWidth = HudGrid.ROW)
            .clip(HudGrid.shape)
            .background(Palette.Text.copy(alpha = 0.08f), HudGrid.shape)
            .border(BorderStroke(1.dp, Palette.Gold.copy(alpha = 0.7f)), HudGrid.shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                text = AnnotatedString(label)
                if (viaConvoy != null) contentDescription = viaConvoy
            }
            .testTag(tag)
            .padding(horizontal = HudGrid.PAD),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = HudText.body, color = Palette.Text, modifier = Modifier.clearAndSetSemantics {})
            if (viaConvoy != null) AppIconView(AppIcon.Ship, Palette.Gold, Modifier.padding(start = 4.dp).size(14.dp))
        }
    }
}

@Composable
private fun OrderRow(src: String, text: String, error: String?, enabled: Boolean, onDelete: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            // The row node carries its order text itself, so tools that read the platform tree
            // (Maestro, TalkBack) find it on `order-row:<src>` and not only on an untagged child.
            Modifier.fillMaxWidth().heightIn(min = HudGrid.ROW).semantics(mergeDescendants = true) {
                this.text = AnnotatedString(if (error != null) "$text\n$error" else text)
            }.testTag("order-row:$src"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, style = HudText.body, color = Palette.Text, modifier = Modifier.weight(1f).clearAndSetSemantics {})
            val desc = stringResource(Res.string.order_delete, nodeName(src))
            Box(
                Modifier
                    .size(HudGrid.ROW)
                    .clip(HudGrid.shape)
                    .clickable(enabled = enabled, role = Role.Button, onClick = onDelete)
                    .semantics { contentDescription = desc }
                    .testTag("order-delete:$src"),
                contentAlignment = Alignment.Center,
            ) { AppIconView(AppIcon.Close, Palette.Text2, Modifier.size(HudGrid.ICON)) }
        }
        if (error != null) {
            Text(error, color = Palette.Error, style = HudText.small, modifier = Modifier.padding(bottom = 4.dp).testTag("order-error:$src"))
        }
    }
}

/** The rows of the missing orders: one per unit without an order, or the missing disbands or unused builds. */
@Composable
private fun MissingRows(state: OrdersUiState, actions: OrderPanelActions) {
    missingOrders(state).forEach { src ->
        MissingOrderRow(src, enabled = !state.busy) { actions.onSelect(src) }
    }
    val gap = OrderSession.shortfall(state)
    if (gap != null && (gap.kind == ShortfallKind.Disbands || gap.kind == ShortfallKind.Builds)) {
        val text = shortfallText(gap)
        val tag = if (gap.kind == ShortfallKind.Disbands) "order-missing:disbands" else "order-missing:builds"
        Row(
            Modifier.fillMaxWidth().heightIn(min = HudGrid.ROW).semantics(mergeDescendants = true) { this.text = AnnotatedString(text) }.testTag(tag),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, style = HudText.body, color = Palette.Text2, modifier = Modifier.clearAndSetSemantics {})
        }
    }
}

/** A muted row for a unit without an order (`order-missing:<src>`); a tap selects the unit. */
@Composable
private fun MissingOrderRow(src: String, enabled: Boolean, onSelect: () -> Unit) {
    val text = stringResource(Res.string.order_missing, nodeName(src))
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = HudGrid.ROW)
            .clip(HudGrid.shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onSelect)
            .semantics(mergeDescendants = true) { this.text = AnnotatedString(text) }
            .testTag("order-missing:$src"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = HudText.body, color = Palette.Text2, modifier = Modifier.clearAndSetSemantics {})
    }
}

/**
 * Ready (`btn:ready`) under the unit column in the screen corner: a gold [HudGrid.CORNER] square
 * with a check and the count "entered/expected" (`ready-badge`) under it; "Ready" is its spoken label. While Ready runs Submit and Advance it
 * shows a spinner ([READY_PROGRESS_TAG]) and a shimmer instead of the badge and takes no taps.
 */
@Composable
fun ReadyFab(state: OrdersUiState, enabled: Boolean, onReady: () -> Unit, modifier: Modifier = Modifier) {
    val busy = state.busy
    val shape = HudGrid.shape
    val active = enabled && !busy
    val label = if (busy) stringResource(Res.string.ready_running) else stringResource(Res.string.ready_desc, state.orders.size, OrderSession.expected(state))
    // The first busy frame after a cold start loaded the spinner and the shimmer's gradient
    // (101 ms on the OPPO, VAL-UI-042): a copy of the busy content, nearly transparent and hidden
    // from accessibility, is drawn behind Ready for a few frames once per process.
    var warm by remember { mutableStateOf(!ReadyWarmUp.done) }
    if (warm) LaunchedEffect(Unit) {
        repeat(3) { withFrameNanos { } }
        ReadyWarmUp.done = true
        warm = false
    }
    // The bottom of the rail, in the screen corner: the gold button inside the rail's glass,
    // which reaches the end and bottom edges.
    val pad = LocalEdgePad.current
    val portrait = LocalPortraitHud.current
    Glass(modifier.coversMap().testTag("ready-glass"), shape = RectangleShape) {
        if (portrait) {
            Box(
                Modifier
                    .padding(PaddingValues.Absolute(left = pad.left, right = pad.right, bottom = pad.bottom))
                    .heightIn(min = HudGrid.ROW)
                    .padding(horizontal = HudGrid.TILE_GAP),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .sizeIn(minWidth = HudGrid.ROW, minHeight = HudGrid.ROW)
                        .hudRect("btn:ready")
                        .clickable(enabled = active, role = Role.Button, onClick = onReady)
                        .semantics(mergeDescendants = true) { contentDescription = label }
                        .testTag("btn:ready")
                        .spotTarget("btn:ready"),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        Modifier
                            .heightIn(min = HudGrid.CORNER)
                            .clip(shape)
                            .background(if (active || busy) Palette.Gold else Palette.Gold.copy(alpha = 0.55f), shape)
                            .border(BorderStroke(1.5.dp, Palette.Ink), shape)
                            .then(if (busy) Modifier.shimmer() else Modifier)
                            .padding(horizontal = 10.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    ) {
                        if (busy) {
                            val running = stringResource(Res.string.ready_running)
                            CircularProgressIndicator(
                                Modifier.size(HudGrid.ICON).semantics { contentDescription = running }.testTag(READY_PROGRESS_TAG),
                                color = Palette.GoldInk,
                                strokeWidth = 2.dp,
                            )
                            Text(running, style = HudText.bodyBold, color = Palette.GoldInk, maxLines = 1)
                        } else {
                            AppIconView(AppIcon.Check, Palette.GoldInk, Modifier.size(HudGrid.ICON))
                            Text(stringResource(Res.string.ready), style = HudText.bodyBold, color = Palette.GoldInk, maxLines = 1)
                            Text(
                                "${state.orders.size}/${OrderSession.expected(state)}",
                                style = HudText.small,
                                color = Palette.GoldInk,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.testTag(READY_BADGE_TAG),
                            )
                        }
                    }
                }
            }
        } else {
            Box(
                Modifier
                    .padding(PaddingValues.Absolute(left = pad.left, right = pad.right, bottom = pad.bottom))
                    .widthIn(min = HudGrid.RAIL)
                    .fillMaxWidth()
                    .padding(HudGrid.TILE_GAP),
                contentAlignment = Alignment.Center,
            ) {
                // The tap cell is a row square; the gold square in it is [HudGrid.CORNER].
                Box(
                    Modifier
                        .sizeIn(minWidth = HudGrid.ROW, minHeight = HudGrid.ROW)
                        .hudRect("btn:ready")
                        .clickable(enabled = active, role = Role.Button, onClick = onReady)
                        .semantics(mergeDescendants = true) { contentDescription = label }
                        .testTag("btn:ready")
                        .spotTarget("btn:ready"),
                    contentAlignment = Alignment.Center,
                ) {
                    if (warm && !busy) {
                        Box(
                            Modifier.size(HudGrid.CORNER).graphicsLayer { alpha = 0.01f }.clearAndSetSemantics { }.shimmer(),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(Modifier.size(HudGrid.ICON), color = Palette.GoldInk, strokeWidth = 2.dp)
                        }
                    }
                    Column(
                        Modifier
                            .sizeIn(minWidth = HudGrid.CORNER, minHeight = HudGrid.CORNER)
                            .clip(shape)
                            .background(if (active || busy) Palette.Gold else Palette.Gold.copy(alpha = 0.55f), shape)
                            // The gold fill alone is too close to light parchment (1.1:1); the dark ring holds 3:1 there.
                            .border(BorderStroke(1.5.dp, Palette.Ink), shape)
                            .then(if (busy) Modifier.shimmer() else Modifier)
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (busy) {
                            val running = stringResource(Res.string.ready_running)
                            CircularProgressIndicator(
                                Modifier.size(HudGrid.ICON).semantics { contentDescription = running }.testTag(READY_PROGRESS_TAG),
                                color = Palette.GoldInk,
                                strokeWidth = 2.dp,
                            )
                        } else {
                            AppIconView(AppIcon.Check, Palette.GoldInk, Modifier.size(HudGrid.ICON))
                            // The count sits inside the button, under the check, never over its edge.
                            Text(
                                "${state.orders.size}/${OrderSession.expected(state)}",
                                style = HudText.small,
                                color = Palette.GoldInk,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.testTag(READY_BADGE_TAG),
                            )
                        }
                    }
                }
            }
        }
    }
}
/** Whether Ready's busy content has been drawn once in this process ([ReadyFab]). */
private object ReadyWarmUp {
    var done = false
}

/** A light band that sweeps across the element while it is shown (Ready at work). */
private fun Modifier.shimmer(): Modifier = composed {
    val t = rememberInfiniteTransition()
    val x by t.animateFloat(-0.4f, 1.4f, infiniteRepeatable(tween(1200), RepeatMode.Restart))
    drawWithContent {
        drawContent()
        val w = size.width
        drawRect(
            Brush.horizontalGradient(
                listOf(Color.Transparent, Color.White.copy(alpha = 0.35f), Color.Transparent),
                startX = (x - 0.25f) * w,
                endX = (x + 0.25f) * w,
            ),
        )
    }
}

/** Orders drawn on the map: the entered ones, in list order. */
fun mapOrders(state: OrdersUiState): List<List<String>> = OrderSession.submitList(state)
