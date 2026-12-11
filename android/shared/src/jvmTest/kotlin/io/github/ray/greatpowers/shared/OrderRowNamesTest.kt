package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapJsonCodec
import io.github.ray.greatpowers.shared.map.PROVINCE_NAMES_MAPS
import io.github.ray.greatpowers.shared.map.ShippedMap
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.orders.Draft
import io.github.ray.greatpowers.shared.orders.OrdersUiState
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.GameScreen
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.OrderPanelActions
import io.github.ray.greatpowers.shared.ui.OrdersSheet
import io.github.ray.greatpowers.shared.ui.OrderLine
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Order rows, the delete control and the order line name provinces by the names of the map in
 * play: on a non-classical map (wwii) its map.json names, never the raw id; on classical the
 * translated string resources as before. Russian on a non-classical map shows the English
 * map.json name where no Russian name exists.
 */
@OptIn(ExperimentalTestApi::class)
class OrderRowNamesTest {
    /** A wwii Spring 1939 position without units: only the names matter here. */
    private val wwii: StateDto = ShippedMap.start.copy(
        variant = "wwii",
        human = "Britain",
        units = emptyList(),
        dislodged = emptyList(),
        supplyCenters = emptyMap(),
        control = emptyMap(),
        scCounts = emptyMap(),
        adjustments = emptyMap(),
        pendingOrders = emptyMap(),
    )

    private fun ComposeUiTest.show(game: StateDto, state: OrdersUiState) {
        setContent {
            MaterialTheme {
                Surface {
                    GameScreen(
                        GameUiState.Ready("g1", game),
                        Modifier.fillMaxSize(),
                        bottomLine = { OrderLine(state, OrderPanelActions()) },
                        sidePanel = { OrdersSheet(state, OrderPanelActions(), onClose = {}) },
                    )
                }
            }
        }
        // The names arrive with the map, which loads off the main thread.
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        waitUntilAtLeastOneExists(hasTestTag("sheet:orders"), 10_000)
        waitForIdle()
    }

    private fun ComposeUiTest.text(tag: String): String =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString().orEmpty()

    private fun ComposeUiTest.desc(tag: String): String =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString().orEmpty()

    private fun wwiiOrders() = OrdersUiState(
        draft = Draft("dor"),
        orders = linkedMapOf("dor" to listOf("dor", "Hold"), "lon" to listOf("lon", "Move", "dor")),
    )

    private fun wwiiRowsUseTheMapNames(locale: String, hold: String, move: String, delete: String) = runAt(locale = locale) {
        show(wwii, wwiiOrders())
        assertEquals(hold, text("order-row:dor"))
        assertEquals(move, text("order-row:lon"))
        assertEquals(delete, desc("order-delete:dor"))
        assertEquals("Dorset", text("order-unit"))
    }

    @Test
    fun wwiiOrderRowsAndPromptPillShowTheProvinceNameEn() =
        wwiiRowsUseTheMapNames("en", "Dorset: Hold", "London: Move to Dorset", "Delete the order of Dorset")

    @Test
    fun wwiiOrderRowsFallBackToTheEnglishMapNameInRussian() =
        wwiiRowsUseTheMapNames("ru", "Dorset: стоять", "London: ход → Dorset", "Удалить приказ: Dorset")

    private fun classicalRowsUnchanged(locale: String, hold: String, unit: String) = runAt(locale = locale) {
        show(ShippedMap.start, OrdersUiState(draft = Draft("lon"), orders = linkedMapOf("lon" to listOf("lon", "Hold"))))
        assertEquals(hold, text("order-row:lon"))
        assertEquals(unit, text("order-unit"))
    }

    @Test
    fun classicalRowsKeepTheTranslatedNamesEn() = classicalRowsUnchanged("en", "London: Hold", "London")

    @Test
    fun classicalRowsKeepTheTranslatedNamesRu() = classicalRowsUnchanged("ru", "Лондон: стоять", "Лондон")

    // The translated classical names are right for a map only when its ids name the same places.
    @Test
    fun mapsWithTranslatedNamesUseTheClassicalIdsAndNames() {
        fun names(map: String) = MapJsonCodec.decode(File("src/commonMain/composeResources/files/maps/$map/map.json").readText())
            .provinces.associate { it.id to it.name }
        val classical = names("classical")
        PROVINCE_NAMES_MAPS.forEach { map ->
            names(map).forEach { (id, name) -> assertEquals(classical[id], name, "$map/$id") }
        }
    }
}
