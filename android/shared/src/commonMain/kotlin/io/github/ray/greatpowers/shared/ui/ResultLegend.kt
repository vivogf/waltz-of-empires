package io.github.ray.greatpowers.shared.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.map.CONVOY_ICON_RADIUS
import io.github.ray.greatpowers.shared.map.MapInk
import io.github.ray.greatpowers.shared.map.MapPaper
import io.github.ray.greatpowers.shared.map.RESULT_LINE_WIDTH
import io.github.ray.greatpowers.shared.map.ResultColors
import io.github.ray.greatpowers.shared.map.convoyMoveEffect
import io.github.ray.greatpowers.shared.map.drawConvoyAnchor
import io.github.ray.greatpowers.shared.map.drawDislodgedToken
import io.github.ray.greatpowers.shared.map.drawRetreatChevron
import io.github.ray.greatpowers.shared.map.drawScMark
import io.github.ray.greatpowers.shared.map.drawUnitToken
import io.github.ray.greatpowers.shared.map.drawCrossing
import io.github.ray.greatpowers.shared.map.markDot
import io.github.ray.greatpowers.shared.map.markLine
import io.github.ray.greatpowers.shared.map.markRing
import io.github.ray.greatpowers.shared.map.supportDashEffect
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.results_legend
import io.github.ray.greatpowers.shared.resources.results_legend_brackets
import io.github.ray.greatpowers.shared.resources.results_legend_centre
import io.github.ray.greatpowers.shared.resources.results_legend_crossing
import io.github.ray.greatpowers.shared.resources.results_legend_convoy
import io.github.ray.greatpowers.shared.resources.results_legend_dislodged
import io.github.ray.greatpowers.shared.resources.results_legend_failed
import io.github.ray.greatpowers.shared.resources.results_legend_move
import io.github.ray.greatpowers.shared.resources.results_legend_retreat
import io.github.ray.greatpowers.shared.resources.results_legend_strength
import io.github.ray.greatpowers.shared.resources.results_legend_support_hold
import io.github.ray.greatpowers.shared.resources.results_legend_support_move
import io.github.ray.greatpowers.shared.resources.results_legend_unused
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private val ExampleBlue = Color(0xFF33559B)
private val ExampleRed = Color(0xFFB43D41)
private val ArrowLength = 9.dp

@Composable
internal fun ResultLegend(colours: List<Color>, modifier: Modifier = Modifier, hasCrossings: Boolean = false) {
    val palette = colours.distinct().ifEmpty { listOf(ExampleBlue, ExampleRed) }
    val scroll = rememberScrollState()
    Glass(modifier.coversMap().testTag("results-legend"), shape = HudGrid.shape, high = true) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = HudGrid.PAD, vertical = HudGrid.GAP)
                .bottomScrollCue(scroll).verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                stringResource(Res.string.results_legend), style = HudText.small, color = Palette.Gold,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("results-legend-rule"),
            )
            for (sign in LegendSign.entries) {
                if (sign == LegendSign.Crossing && !hasCrossings) continue
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Canvas(Modifier.size(width = 64.dp, height = 28.dp).background(MapPaper, RoundedCornerShape(5.dp))) {
                        drawLegendSign(sign, palette[sign.colourIndex % palette.size])
                    }
                    Text(
                        stringResource(sign.label), style = HudText.small, color = Palette.Text, modifier = Modifier.weight(1f),
                    )
                }
            }
            Text(stringResource(Res.string.results_legend_strength), style = HudText.small, color = Palette.Text2)
            Text(stringResource(Res.string.results_legend_brackets), style = HudText.small, color = Palette.Text2)
        }
    }
}

private enum class LegendSign(val label: StringResource, val colourIndex: Int = 0) {
    Move(Res.string.results_legend_move),
    Crossing(Res.string.results_legend_crossing),
    SupportMove(Res.string.results_legend_support_move, 1),
    SupportHold(Res.string.results_legend_support_hold, 2),
    Convoy(Res.string.results_legend_convoy),
    Retreat(Res.string.results_legend_retreat),
    Failed(Res.string.results_legend_failed),
    Unused(Res.string.results_legend_unused),
    Dislodged(Res.string.results_legend_dislodged),
    Centre(Res.string.results_legend_centre),
}

private fun DrawScope.drawLegendSign(sign: LegendSign, colour: Color) {
    fun at(x: Int, y: Int = 14) = Offset(x.dp.toPx(), y.dp.toPx())
    val width = RESULT_LINE_WIDTH.toPx()
    val edge = 0.65.dp.toPx()
    val start = at(8)
    val tip = at(60)

    fun dash(from: Offset, to: Offset) =
        markLine(from, to, 0f, 0f, colour, width, edge, supportDashEffect(width), MapInk)

    val anchorRadius = width * CONVOY_ICON_RADIUS
    val dotRadius = 1.35.dp.toPx()

    when (sign) {
        LegendSign.Move -> legendArrow(start, tip, colour, width, edge)
        LegendSign.Crossing -> drawCrossing(at(12, 19), at(52, 9), zoom = 1f, selected = false)
        LegendSign.SupportMove -> {
            legendArrow(at(26, 8), at(60, 8), colour, width, edge)
            val join = at(41, 8)
            dash(at(8, 21), join)
            markDot(join, 2.5.dp.toPx(), colour, edge, MapInk)
        }
        LegendSign.SupportHold -> {
            val token = at(51)
            val tokenSize = 13.dp.toPx()
            dash(start, at(41))
            markRing(token, tokenSize * 0.7125f, colour, 1.6.dp.toPx(), edge, MapInk)
            drawUnitToken("Army", token, tokenSize, colour)
        }
        LegendSign.Convoy -> {
            val fleet = at(16, 18)
            val join = at(43, 6)
            legendArrow(at(7, 6), at(60, 6), colour, width, edge, effect = convoyMoveEffect(width))
            for (i in 2..5) {
                markDot(fleet + (join - fleet) * (i / 5f), dotRadius, colour, edge, MapInk)
            }
            drawConvoyAnchor(fleet, anchorRadius, colour, MapInk)
        }
        LegendSign.Retreat -> {
            val pink = ResultColors.Retreat
            legendArrow(start, tip, pink, width, edge)
            drawRetreatChevron(tip, Offset(1f, 0f), ArrowLength.toPx(), pink, MapInk, width)
        }
        LegendSign.Failed -> {
            legendArrow(start, tip, colour.copy(alpha = 0.6f), width, edge, open = true)
            for ((a, b) in listOf(at(25, 10) to at(33, 18), at(25, 18) to at(33, 10))) {
                markLine(a, b, 0f, 0f, ResultColors.Cross, width, edge, null, MapPaper)
            }
        }
        LegendSign.Unused -> {
            val pale = colour.copy(alpha = 0.5f)
            val paleEdge = MapInk.copy(alpha = 0.5f)
            for (x in 9..39 step 6) markDot(at(x), dotRadius, pale, edge, paleEdge)
            drawConvoyAnchor(at(53), anchorRadius, pale, paleEdge)
        }
        LegendSign.Dislodged -> drawDislodgedToken("Army", at(34), 16.dp.toPx(), colour, disc = ResultColors.Retreat)
        LegendSign.Centre -> {
            val centre = at(34)
            markRing(centre, 7.dp.toPx(), colour, 1.6.dp.toPx(), edge, MapInk)
            drawScMark(centre, 3.8.dp.toPx(), colour)
        }
    }
}

/** The horizontal samples use the same dark edge as the arrows on the map. */
private fun DrawScope.legendArrow(
    start: Offset, tip: Offset, colour: Color, width: Float, edge: Float,
    open: Boolean = false, effect: PathEffect? = null,
) {
    val length = ArrowLength.toPx()
    val side = 4.dp.toPx()
    val outline = MapInk.copy(alpha = colour.alpha)
    val end = tip - Offset(length, 0f)
    markLine(start, end, 0f, 0f, colour, width, edge, effect, outline)

    val head = Path().apply {
        moveTo(end.x, end.y - side)
        lineTo(tip.x, tip.y)
        lineTo(end.x, end.y + side)
        if (!open) close()
    }
    if (open) {
        drawPath(head, outline, style = Stroke(width + edge * 2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(head, colour, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
    } else {
        drawPath(head, outline, style = Stroke(edge * 2f, join = StrokeJoin.Round))
        drawPath(head, colour)
    }
}
