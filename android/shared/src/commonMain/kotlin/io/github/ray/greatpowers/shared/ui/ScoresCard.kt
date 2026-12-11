package io.github.ray.greatpowers.shared.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.scores_builds
import io.github.ray.greatpowers.shared.resources.scores_centres
import io.github.ray.greatpowers.shared.resources.scores_col_adjust
import io.github.ray.greatpowers.shared.resources.scores_disbands
import io.github.ray.greatpowers.shared.resources.scores_eliminated
import io.github.ray.greatpowers.shared.resources.scores_row
import io.github.ray.greatpowers.shared.resources.scores_title
import io.github.ray.greatpowers.shared.resources.scores_title_to_win
import io.github.ray.greatpowers.shared.resources.scores_to_win
import io.github.ray.greatpowers.shared.resources.scores_units
import io.github.ray.greatpowers.shared.resources.scores_you
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * One power's row of the scores table: its supply [centres] and [units]; [toWin], the centres it
 * still needs for a solo win (never below 0; null when the target is unknown or the power is
 * out); [adjustment], its builds (+) or disbands (−) in an Adjustment phase, else null. A power
 * of the variant with no centre and no unit left is [eliminated].
 */
data class PowerScore(
    val nation: String,
    val centres: Int,
    val units: Int,
    val toWin: Int?,
    val adjustment: Int?,
    val eliminated: Boolean,
)

/**
 * The rows of the scores table for [state]: one per power of [powers] (the variant's nations;
 * the state's own `scCounts` powers while they are unknown), by centres, then units, then name.
 * [soloScs] is the solo target of the map.
 */
fun powerScores(state: StateDto, powers: List<String>, soloScs: Int?): List<PowerScore> {
    val adjustment = state.phase.type == "Adjustment"
    return powers.ifEmpty { state.scCounts.keys.toList() }.map { nation ->
        val centres = state.scCounts[nation] ?: 0
        val units = state.units.count { it.nation == nation }
        val out = centres == 0 && units == 0
        PowerScore(
            nation, centres, units,
            toWin = if (out || soloScs == null) null else maxOf(0, soloScs - centres),
            adjustment = if (adjustment) state.adjustments[nation] ?: 0 else null,
            eliminated = out,
        )
    }.sortedWith(compareByDescending<PowerScore> { it.centres }.thenByDescending { it.units }.thenBy { it.nation })
}

/** A build count as the table shows it: "+2", "−1" (a minus sign), nothing for 0. */
fun adjustmentText(n: Int): String = when {
    n > 0 -> "+$n"
    n < 0 -> "\u2212${-n}"
    else -> ""
}

/**
 * The power scores card (mockup idea 4): a glass table of every power of the game, its map
 * colour from [powerColors] (the game-over card's), name, centres, units and the centres it
 * needs to win ([soloScs]; the column is left out while unknown), plus its builds or disbands in
 * an Adjustment phase. The column heads are icons: the centre mark, an army and a fleet, the
 * crown (the title gives the target). The human's power is gold and bold with a gold-ringed dot
 * ("(you)" to TalkBack), an eliminated one grey with "—".
 * Names wrap rather than end in an ellipsis; the table scrolls when it is taller than its room.
 * Each row (`scores-row:<Nation>`) reads whole to TalkBack.
 */
@Composable
internal fun ScoresCard(
    state: StateDto,
    powers: List<String>,
    soloScs: Int?,
    powerColors: Map<String, Color>,
    modifier: Modifier = Modifier,
) {
    val rows = powerScores(state, powers, soloScs)
    val adjust = state.phase.type == "Adjustment"
    // The column heads are the top bar's icons (a short sign for the builds), so they never
    // widen a column or take a second line: the centre mark, an army and a fleet, the crown.
    val unitsHead = 16.dp
    val adjustHead = stringResource(Res.string.scores_col_adjust)
    val heads: List<Pair<Dp, @Composable () -> Unit>> = listOfNotNull(
        HudGrid.ICON to { ScMarkIcon(null, Modifier.size(HudGrid.ICON)) },
        unitsHead * 2 to {
            Row {
                AppIconView(AppIcon.Swords, Palette.Text2, Modifier.size(unitsHead))
                AppIconView(AppIcon.Ship, Palette.Text2, Modifier.size(unitsHead))
            }
        },
        if (soloScs != null) HudGrid.ICON to { AppIconView(AppIcon.Crown, Palette.Text2, Modifier.size(HudGrid.ICON)) } else null,
        if (adjust) 0.dp to { Text(adjustHead, style = HudText.small, color = Palette.Text2, maxLines = 1) } else null,
    )
    val cells = rows.map { r ->
        listOfNotNull(
            r.centres.toString(),
            r.units.toString(),
            if (soloScs != null) r.toWin?.toString() ?: "\u2014" else null,
            r.adjustment?.let(::adjustmentText),
        )
    }
    val cellTags = listOfNotNull("scores-centres", "scores-units", if (soloScs != null) "scores-to-win" else null, if (adjust) "scores-adjust" else null)
    // One width per column, the same in every row: its widest value, or its head's icon, plus a
    // little air on its left so right-aligned numbers do not run together.
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    fun widest(texts: List<String>, style: TextStyle): Dp =
        with(density) { texts.maxOfOrNull { measurer.measure(it, style).size.width }?.toDp() ?: 0.dp }
    val widths = heads.indices.map { i ->
        maxOf(heads[i].first, widest(cells.map { it[i] }, HudText.body), if (adjust && i == heads.lastIndex) widest(listOf(adjustHead), HudText.small) else 0.dp) + 6.dp
    }
    // The human's row says "(you)" to TalkBack only: on screen its gold name and ringed dot mark
    // it, and the name keeps to one line beside the numbers at large text.
    val names = rows.map { r -> powerName(r.nation) }
    val title = if (soloScs != null) pluralStringResource(Res.plurals.scores_title_to_win, soloScs, soloScs) else stringResource(Res.string.scores_title)
    val dot = 10.dp
    val slack = 1.dp
    val columns = widths.fold(0.dp) { sum, w -> sum + w + HudGrid.GAP }
    BoxWithConstraints(modifier) {
        // As wide as the longest name on one line beside the numbers, if there is room; else
        // names wrap between words; when not even a name's longest word fits beside the numbers
        // (very large text), each row puts its numbers on a line of their own under the name.
        val frame = HudGrid.PAD * 2 + dot + HudGrid.GAP + slack
        // The title gets its one line too while the room allows.
        val natural = maxOf(frame + widest(names, HudText.bodyBold) + columns, HudGrid.PAD * 2 + slack + widest(listOf(title), HudText.bodyBold))
        val stacked = frame + widest(names.flatMap { it.split(' ') }, HudText.bodyBold) + columns > maxWidth
        val width = if (stacked) maxWidth else minOf(natural, maxWidth)
        Glass(Modifier.width(width).testTag("scores-card"), shape = HudGrid.shape, high = true) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = HudGrid.PAD, vertical = HudGrid.GAP),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(title, style = HudText.bodyBold, color = Palette.Gold, modifier = Modifier.semantics { heading() }.testTag("scores-title"))
                // The column heads: each row says them itself to TalkBack.
                Row(
                    Modifier.fillMaxWidth().testTag("scores-head").clearAndSetSemantics {},
                    horizontalArrangement = Arrangement.spacedBy(HudGrid.GAP),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Spacer(Modifier.weight(1f))
                    heads.forEachIndexed { i, (_, head) ->
                        Box(Modifier.width(widths[i]), contentAlignment = Alignment.BottomEnd) { head() }
                    }
                }
                rows.forEachIndexed { i, r ->
                    val you = r.nation == state.human
                    val parts = mutableListOf<String>()
                    if (r.eliminated) {
                        parts += stringResource(Res.string.scores_eliminated)
                    } else {
                        parts += pluralStringResource(Res.plurals.scores_centres, r.centres, r.centres)
                        parts += pluralStringResource(Res.plurals.scores_units, r.units, r.units)
                        r.toWin?.let { parts += stringResource(Res.string.scores_to_win, it) }
                        val a = r.adjustment ?: 0
                        if (a > 0) parts += pluralStringResource(Res.plurals.scores_builds, a, a)
                        if (a < 0) parts += pluralStringResource(Res.plurals.scores_disbands, -a, -a)
                    }
                    val spoken = if (you) stringResource(Res.string.scores_you, names[i]) else names[i]
                    val desc = stringResource(Res.string.scores_row, spoken, parts.joinToString(", "))
                    val ink = when {
                        r.eliminated -> Palette.Line
                        you -> Palette.Gold
                        else -> Palette.Text
                    }
                    val name: @Composable RowScope.() -> Unit = {
                        Box(
                            Modifier
                                .size(dot)
                                .background(if (r.eliminated) Palette.Line else powerColors[r.nation] ?: Palette.Line, CircleShape)
                                .then(if (you) Modifier.border(2.dp, Palette.Gold, CircleShape) else Modifier),
                        )
                        Text(names[i], style = if (you) HudText.bodyBold else HudText.body, color = ink, modifier = Modifier.weight(1f))
                    }
                    val numbers: @Composable RowScope.() -> Unit = {
                        cells[i].forEachIndexed { c, text ->
                            Text(
                                text,
                                style = HudText.body,
                                color = ink,
                                textAlign = TextAlign.End,
                                modifier = Modifier.width(widths[c]).testTag("${cellTags[c]}:${r.nation}"),
                            )
                        }
                    }
                    val row = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = desc }.testTag("scores-row:${r.nation}")
                    if (stacked) {
                        Column(row) {
                            Row(horizontalArrangement = Arrangement.spacedBy(HudGrid.GAP), verticalAlignment = Alignment.CenterVertically, content = name)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(HudGrid.GAP, Alignment.End), content = numbers)
                        }
                    } else {
                        Row(row, horizontalArrangement = Arrangement.spacedBy(HudGrid.GAP), verticalAlignment = Alignment.CenterVertically) {
                            name()
                            numbers()
                        }
                    }
                }
            }
        }
    }
}
