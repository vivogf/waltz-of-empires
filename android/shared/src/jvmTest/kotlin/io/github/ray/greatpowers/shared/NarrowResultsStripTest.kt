package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.map.ShippedMap
import io.github.ray.greatpowers.shared.model.AdvanceDto
import io.github.ray.greatpowers.shared.model.GameHandleDto
import io.github.ray.greatpowers.shared.testing.Fixtures
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.ui.AppTheme
import io.github.ray.greatpowers.shared.ui.RESULTS_NEXT_TAG
import io.github.ray.greatpowers.shared.ui.ResultsFilter
import io.github.ray.greatpowers.shared.ui.ResultsStrip
import io.github.ray.greatpowers.shared.ui.ResultsView
import io.github.ray.greatpowers.shared.ui.TurnResultsModel
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class NarrowResultsStripTest {
    @Test fun singlePhaseShowsFiltersAndNext() = checkStrip(multi = false, locale = "en", scale = 1f)
    @Test fun multiPhaseShowsPartsAndNextInRussian() = checkStrip(multi = true, locale = "ru", scale = 1.3f)

    private fun checkStrip(multi: Boolean, locale: String, scale: Float) {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(locale))
        try {
            runSkikoComposeUiTest(Size(600f, 1200f), Density(1.5f, scale)) {
                val before = if (multi) CoreJson.decodeFromString(GameHandleDto.serializer(), Scenarios.read("f-multi.load.json")).state
                    else ShippedMap.start
                val raw = if (multi) Scenarios.advance("f-multi") else Fixtures.read("advance_classical_england_s1901m.json")
                val advance = CoreJson.decodeFromString(AdvanceDto.serializer(), raw)
                val powers = ShippedMap.model.json.powers.keys.toList()
                val results = TurnResultsModel.from(advance.phases, before.human, powers)
                var view by mutableStateOf(ResultsView.of(results, advance.phases, before, before.human))
                var next = false
                setContent {
                    AppTheme {
                        Box(Modifier.fillMaxSize()) {
                            // 400 dp minus the game's 56 dp side rail.
                            Box(Modifier.align(Alignment.BottomStart).width(344.dp)) {
                                ResultsStrip(view, powers, ShippedMap.model.powerColors,
                                    onPart = { view = view.copy(part = it) },
                                    onFilter = { view = view.copy(filter = it) },
                                    onStep = {}, onNext = { next = true }, onOrderChoose = {})
                            }
                        }
                    }
                }
                onNodeWithTag("results-filter:mine").assertIsDisplayed().performTouchInput { click() }
                onNodeWithTag("results-filter:mine").assertIsSelected()
                assertEquals(ResultsFilter.Mine, view.filter)
                onNodeWithTag("results-filter:all").assertIsDisplayed().performTouchInput { click() }
                assertEquals(ResultsFilter.All, view.filter)
                if (multi) {
                    onNodeWithTag("results-part:1").assertIsDisplayed().performTouchInput { click() }
                    assertEquals(1, view.part)
                }
                onNodeWithTag("results-shown", useUnmergedTree = true).assertIsDisplayed()
                val button = onNodeWithTag(RESULTS_NEXT_TAG).assertIsDisplayed()
                val bounds = button.fetchSemanticsNode().boundsInRoot
                assertTrue(bounds.width >= 48f * 1.5f && bounds.height >= 48f * 1.5f, "Next tap bounds $bounds")
                button.performTouchInput { click() }
                assertTrue(next)
            }
        } finally {
            Locale.setDefault(previous)
        }
    }
}
