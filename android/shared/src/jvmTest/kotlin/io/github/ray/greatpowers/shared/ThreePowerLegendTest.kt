package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.map.ShippedMap
import io.github.ray.greatpowers.shared.model.AdvanceDto
import io.github.ray.greatpowers.shared.testing.Fixtures
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.AppTheme
import io.github.ray.greatpowers.shared.ui.HudGrid
import io.github.ray.greatpowers.shared.ui.ResultsStrip
import io.github.ray.greatpowers.shared.ui.ResultsView
import io.github.ray.greatpowers.shared.ui.TurnResultsModel
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ThreePowerLegendTest {
    @Test
    fun englishSamplesUseShippedPowerColours() = checkColours(
        "en", "Move · solid arrow", "Support a move", "Support in place", "Colour shows the power",
    )

    @Test
    fun russianSamplesUseShippedPowerColours() = checkColours(
        "ru", "Ход · сплошная стрелка", "Поддержка хода", "Поддержка на месте", "Цвет — держава",
    )

    private fun checkColours(locale: String, move: String, support: String, hold: String, rule: String) =
        runAt(TestScreen.SHORT, locale, 1.3f) {
            val powers = listOf("France", "England", "Italy")
            val colours = ShippedMap.model.powerColors
            val before = ShippedMap.start
            val raw = Fixtures.read("advance_classical_england_s1901m.json")
            val advance = CoreJson.decodeFromString(AdvanceDto.serializer(), raw)
            val phases = advance.phases.map { phase -> phase.copy(orders = phase.orders.filter { it.nation in powers }) }
            assertEquals(powers.toSet(), phases.first().orders.map { it.nation }.toSet())
            val view = ResultsView.of(TurnResultsModel.from(phases, before.human, powers), phases, before, before.human)
            var order by mutableStateOf(powers)
            setContent {
                AppTheme {
                    Box(Modifier.size(620.dp, 275.dp)) {
                        ResultsStrip(view, order, colours, onPart = {}, onFilter = {}, onStep = {}, onNext = {})
                    }
                }
            }
            onNodeWithTag("btn:results-legend").performClick()
            onNodeWithText(rule, substring = true).assertExists()
            val panel = onNodeWithTag("results-legend")
            for (i in powers.indices) {
                val (first, second, third) = powers.drop(i) + powers.take(i)
                runOnIdle { order = listOf(first, second, third) }
                val shot = panel.captureToImage().toPixelMap()
                val bounds = panel.fetchSemanticsNode().boundsInRoot
                val expected = listOf(first, second, third).map { colours.getValue(it).toArgb() }
                val scale = TestScreen.SHORT.density.density
                fun samples(label: String, columns: IntRange, rows: IntRange = 0..27): Set<Int> {
                    val row = onNodeWithText(label, substring = true).fetchSemanticsNode().boundsInRoot
                    val left = HudGrid.PAD.value * scale
                    val top = row.center.y - bounds.top - 14 * scale
                    val x = (left + columns.first * scale).roundToInt() until (left + (columns.last + 1) * scale).roundToInt()
                    val y = (top + rows.first * scale).roundToInt() until (top + (rows.last + 1) * scale).roundToInt()
                    return buildSet {
                        for (line in y) for (column in x) {
                            val pixel = shot[column, line].toArgb()
                            if (pixel in expected) add(pixel)
                        }
                    }
                }
                val (a, b, c) = expected
                assertEquals(setOf(a), samples(move, 8..58), "move: $first")
                assertEquals(setOf(b), samples(support, 8..23), "support dashes: $second")
                assertEquals(setOf(b), samples(support, 48..58), "supported arrow: $second")
                assertEquals(setOf(c), samples(hold, 8..38), "hold support dashes: $third")
                assertEquals(setOf(c), samples(hold, 42..44), "hold support ring: $third")
                assertEquals(setOf(c), samples(hold, 49..54, 9..18), "held unit: $third")
            }
        }
}
