package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.map.ShippedMap
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.HudGrid
import io.github.ray.greatpowers.shared.ui.ResultLegend
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ResultLegendTest {
    @Test
    fun englishLegendFitsAndScrolls() = checkLegend(
        "en",
        listOf(
            "Colour shows the power. Shape shows the order. Retreats are pink.",
            "Move · solid arrow",
            "Support a move",
            "Support in place",
            "long dashes for the army",
            "pink arrow with two heads",
            "A failed move has an open arrowhead",
            "pale dots, no cross",
            "Dislodged unit",
            "New centre owner",
            "Contested strength = 1 + counted supports",
            "The number in brackets is the strength against other moves",
        ),
    )

    @Test
    fun russianLegendFitsAndScrolls() = checkLegend(
        "ru",
        listOf(
            "Цвет — держава. Форма — приказ. Отступление розовое.",
            "Ход · сплошная стрелка",
            "Поддержка хода",
            "Поддержка на месте",
            "длинные штрихи пути армии",
            "розовая стрелка, два наконечника",
            "открыт наконечник",
            "бледные точки без крестика",
            "Отряд выбит",
            "Новый владелец центра",
            "В споре сила = 1 + засчитанные поддержки",
            "Число в скобках показывает силу против других ходов",
        ),
    )

    @Test
    fun retreatShaftChevronAndHeadStayPinkForEveryPalette() = runAt(TestScreen.SHORT) {
        val powers = listOf("France", "Austria", "Italy").map(ShippedMap.model.powerColors::getValue)
        var order by mutableStateOf(powers)
        setContent { Box(Modifier.size(360.dp, 300.dp)) { ResultLegend(order) } }
        val panel = onNodeWithTag("results-legend")
        val retreat = onNodeWithText("Retreat · pink arrow", substring = true).assertIsDisplayed()
        val scale = TestScreen.SHORT.density.density
        val pink = 0xffc6279f.toInt()
        val national = powers.map { it.toArgb() }.toSet()
        for (i in powers.indices) {
            runOnIdle { order = powers.drop(i) + powers.take(i) }
            val shot = panel.captureToImage().toPixelMap()
            val y = (retreat.fetchSemanticsNode().boundsInRoot.center.y
                - panel.fetchSemanticsNode().boundsInRoot.top).roundToInt()
            for ((part, span) in listOf("shaft" to 8..30, "chevron" to 43..46, "head" to 51..58)) {
                val left = ((HudGrid.PAD.value + span.first) * scale).roundToInt()
                val right = ((HudGrid.PAD.value + span.last) * scale).roundToInt()
                val pixels = (left..right).map { shot[it, y].toArgb() }
                assertTrue(pink in pixels, "$part has no retreat pink for palette $i")
                assertTrue(pixels.none { it in national }, "$part uses a power colour for palette $i")
            }
        }
    }

    private fun checkLegend(locale: String, labels: List<String>) = runAt(TestScreen.SHORT, locale, 1.3f) {
        setContent { Box(Modifier.size(224.dp, 154.dp)) { ResultLegend(emptyList()) } }
        val panel = onNodeWithTag("results-legend").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val move = onNodeWithText(labels[1]).assertIsDisplayed().fetchSemanticsNode()
        assertEquals(move.size.height.toFloat(), move.boundsInRoot.height, 0.5f, labels[1])
        for (label in labels) {
            val text = onNodeWithText(label, substring = true).performScrollTo().assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertFalse(layout.didOverflowWidth, label)
            assertFalse(layout.didOverflowHeight, label)
            val node = text.fetchSemanticsNode()
            assertEquals(node.size.height.toFloat(), node.boundsInRoot.height, 0.5f, label)
            assertEquals(node.size.width.toFloat(), node.boundsInRoot.width, 0.5f, label)
            assertFalse(node.boundsInRoot.left < panel.left || node.boundsInRoot.right > panel.right, label)
        }
    }
}
