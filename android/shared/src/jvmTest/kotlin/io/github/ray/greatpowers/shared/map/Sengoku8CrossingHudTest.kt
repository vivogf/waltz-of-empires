package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.model.OrderNode
import io.github.ray.greatpowers.shared.model.OrderTreeDto
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.orders.Draft
import io.github.ray.greatpowers.shared.orders.OrderEntry
import io.github.ray.greatpowers.shared.orders.OrdersUiState
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.OrderLine
import io.github.ray.greatpowers.shared.ui.OrderPanelActions
import io.github.ray.greatpowers.shared.ui.ProvideProvinceNames
import io.github.ray.greatpowers.shared.ui.ResultLegend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class Sengoku8CrossingHudTest {
    private val model = ShippedMap.modelOf("sengoku8")
    private val phase = PhaseDto(1570, "Spring", "Movement")
    private val game = ShippedMap.start.copy(
        variant = "sengoku8", phase = phase,
        units = listOf(UnitDto("iyo", "Asakura", "Army"), UnitDto("mik", "Oda", "Fleet")),
    )

    @Test
    fun showBothRoutesAtIyoButNoneForFleetsOrOtherPhases() {
        assertEquals("Iyo ↔ Bungo, Suo", model.crossingRoute(game, "iyo"))
        assertEquals("Kii ↔ Awa", model.crossingRoute(game, "kii"))
        assertNull(model.crossingRoute(game, "mik"))
        assertNull(model.crossingRoute(game, null))
        assertNull(model.crossingRoute(game, "yas"))
        assertNull(model.crossingRoute(game.copy(phase = phase.copy(type = "Adjustment")), "iyo"))
        assertNull(ShippedMap.model.crossingRoute(ShippedMap.start, "lon"))
    }

    @Test
    fun routeExplainsTheBridgeWithoutHidingTheDestinationPrompt() = runAt(TestScreen.PHONE, "ru") {
        checkPrompt(336)
    }

    @Test
    fun routeRemainsCompleteOnNarrowScreensWithLargeText() = runAt(TestScreen.PHONE, "ru", fontScale = 1.3f) {
        checkPrompt(320)
    }

    private fun ComposeUiTest.checkPrompt(widthDp: Int) {
        fun complete(text: String) {
            val layouts = mutableListOf<TextLayoutResult>()
            onNodeWithText(text).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertFalse(layout.didOverflowHeight, text)
            val last = layout.lineCount - 1
            assertEquals(text.length, layout.getLineEnd(last, visibleEnd = true), text)
            for (line in 0..last) {
                assertFalse(layout.isLineEllipsized(line), text)
                assertFalse(layout.getLineRight(line) > layout.size.width + 0.5f, text)
            }
        }

        val destinations = OrderNode(mapOf("bug" to OrderNode(emptyMap()), "suo" to OrderNode(emptyMap())))
        val tree = OrderNode(mapOf("iyo" to OrderNode(mapOf("Move" to destinations))))
        val entry = OrderEntry(OrderTreeDto("Asakura", phase, 1, 0, tree))
        var state by mutableStateOf(OrdersUiState(entry = entry, selected = "kii"))
        setContent {
            ProvideProvinceNames(model) {
                Box(Modifier.width(widthDp.dp)) {
                    OrderLine(state, OrderPanelActions(), crossingRoute = model.crossingRoute(game, state.selected))
                }
            }
        }
        complete("Kii ↔ Awa · Армия без конвоя")
        runOnIdle { state = state.copy(selected = "iyo", draft = Draft("iyo")) }
        complete("Выберите приказ.")
        complete("Iyo ↔ Bungo, Suo · Без конвоя")
        runOnIdle { state = state.copy(draft = Draft("iyo", chip = "Move")) }
        onNodeWithText("Выберите, куда идти.").assertIsDisplayed()
        onNodeWithText("Без конвоя", substring = true).assertDoesNotExist()
    }

    @Test
    fun bridgeLegendOnlyAppearsOnMapsThatHaveCrossings() = runAt(TestScreen.SHORT, "en") {
        var show by mutableStateOf(false)
        setContent { ResultLegend(emptyList(), hasCrossings = show) }
        val row = onNodeWithText("without a convoy", substring = true)
        row.assertDoesNotExist()
        runOnIdle { show = true }
        row.performScrollTo().assertIsDisplayed()
    }
}
