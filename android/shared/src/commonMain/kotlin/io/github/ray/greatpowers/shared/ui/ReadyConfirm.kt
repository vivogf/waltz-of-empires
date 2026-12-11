package io.github.ray.greatpowers.shared.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.orders.ReadyCheck
import io.github.ray.greatpowers.shared.orders.ReadyShortfall
import io.github.ray.greatpowers.shared.orders.ShortfallKind
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.ready_confirm_builds
import io.github.ray.greatpowers.shared.resources.ready_confirm_convoy
import io.github.ray.greatpowers.shared.resources.ready_confirm_disbands
import io.github.ray.greatpowers.shared.resources.ready_confirm_end
import io.github.ray.greatpowers.shared.resources.ready_confirm_holds
import io.github.ray.greatpowers.shared.resources.ready_confirm_retreats
import io.github.ray.greatpowers.shared.resources.ready_confirm_show
import io.github.ray.greatpowers.shared.resources.ready_confirm_title
import org.jetbrains.compose.resources.PluralStringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** Test tags of the Ready confirmation card (architecture §13) and its parts. */
const val READY_CONFIRM_TAG = "ready-confirm"
const val READY_CONFIRM_TEXT_TAG = "ready-confirm-text"
const val READY_SHOW_TAG = "btn:ready-show"
const val READY_CONFIRM_BUTTON_TAG = "btn:ready-confirm"

/** Prefix of the convoy warning lines of the card: `ready-confirm-convoy:<army source>`. */
const val READY_CONVOY_TAG = "ready-confirm-convoy"

/** The plural message of [kind]: the count and what the core does with the missing orders. */
fun shortfallPlural(kind: ShortfallKind): PluralStringResource = when (kind) {
    ShortfallKind.Holds -> Res.plurals.ready_confirm_holds
    ShortfallKind.Retreats -> Res.plurals.ready_confirm_retreats
    ShortfallKind.Disbands -> Res.plurals.ready_confirm_disbands
    ShortfallKind.Builds -> Res.plurals.ready_confirm_builds
}

/** "2 units have no orders — they will hold" and the like, in the UI language. */
@Composable
fun shortfallText(gap: ReadyShortfall): String = pluralStringResource(shortfallPlural(gap.kind), gap.count, gap.count)

/** "Yorkshire → Norway needs a convoy, but none of your fleets carries it." for the army move [order]. */
@Composable
fun convoyWarningText(order: List<String>): String = stringResource(Res.string.ready_confirm_convoy, nodeName(order[0]), nodeName(order[2]))

/**
 * The Ready confirmation layer of [game]: the [ReadyConfirmCard] while [GameStateHolder.readyConfirm]
 * holds a check, fading and scaling in and out; while it leaves it shows its last text.
 */
@Composable
fun ReadyConfirmLayer(game: GameStateHolder) {
    val check by game.readyConfirm.collectAsState()
    val last = remember { arrayOfNulls<ReadyCheck>(1) }
    check?.let { last[0] = it }
    AnimatedVisibility(
        check != null,
        enter = fadeIn(Motion.enter()) + scaleIn(Motion.enter(), initialScale = 0.94f),
        exit = fadeOut(Motion.exit()) + scaleOut(Motion.exit(), targetScale = 0.94f),
    ) {
        (check ?: last[0])?.let { ReadyConfirmCard(it, onShow = game::showMissing, onConfirm = game::confirmReady, onCancel = game::cancelReady) }
    }
}

/**
 * The Ready confirmation (`ready-confirm`): a centred glass card over the map that says how many
 * orders are missing and what the core will do with them (`ready-confirm-text`), then one line per
 * army move that needs a convoy none of the player's fleets gives (`ready-confirm-convoy:<source>`),
 * with Show (`btn:ready-show`) and End turn anyway (`btn:ready-confirm`). The layer around the card takes every touch, so a tap
 * outside the card only calls [onCancel] and never reaches the map; a drag there does nothing.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReadyConfirmCard(
    check: ReadyCheck,
    onShow: () -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cancel by rememberUpdatedState(onCancel)
    val title = stringResource(Res.string.ready_confirm_title)
    Box(modifier.fillMaxSize()) {
        // The card is a sibling above this layer, so a touch on the card never reaches it.
        Box(
            Modifier
                .fillMaxSize()
                .background(Palette.Ink.copy(alpha = 0.28f))
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        var moved = false
                        while (true) {
                            val event = awaitPointerEvent()
                            event.changes.forEach { it.consume() }
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                            if (!change.pressed) {
                                if (!moved) cancel()
                                break
                            }
                        }
                    }
                },
        )
        Box(Modifier.fillMaxSize().overlaySafePadding().padding(16.dp), contentAlignment = Alignment.Center) {
            Glass(
                Modifier.widthIn(max = 560.dp).semantics { paneTitle = title }.testTag(READY_CONFIRM_TAG),
                shape = RoundedCornerShape(28.dp),
                high = true,
            ) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    check.gap?.let { gap ->
                        Text(
                            shortfallText(gap),
                            style = MaterialTheme.typography.bodyLarge,
                            color = Palette.Text,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(READY_CONFIRM_TEXT_TAG),
                        )
                    }
                    for (order in check.convoys) {
                        Text(
                            convoyWarningText(order),
                            style = MaterialTheme.typography.bodyLarge,
                            color = Palette.Text,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("$READY_CONVOY_TAG:${order[0]}"),
                        )
                    }
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        GlassButton(stringResource(Res.string.ready_confirm_show), onShow, Modifier.testTag(READY_SHOW_TAG))
                        GoldButton(stringResource(Res.string.ready_confirm_end), onConfirm, Modifier.testTag(READY_CONFIRM_BUTTON_TAG), icon = AppIcon.Check)
                    }
                }
            }
        }
    }
}
