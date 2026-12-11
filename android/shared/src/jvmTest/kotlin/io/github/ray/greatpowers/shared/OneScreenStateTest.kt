package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.testing.FakeCoreEngine
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.fitWholeMap
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.testing.tapMapNode
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GreatPowersApp
import io.github.ray.greatpowers.shared.ui.HINT_PILL_TAG
import io.github.ray.greatpowers.shared.ui.HomeStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.Overlay
import io.github.ray.greatpowers.shared.ui.newGameConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * S8 one-screen details (architecture §13, Variant A): the order pill after an entry
 * (shot-A-ordered.png), a clean UI state for every new game, and outside taps that close only
 * the topmost overlay.
 */
@OptIn(ExperimentalTestApi::class)
class OneScreenStateTest {
    private fun ComposeUiTest.openGame(scope: CoroutineScope): GameStateHolder {
        val game = GameStateHolder(GameRepository(ScenarioFakeEngine()), scope, settings = MemoryAppSettings(false)).apply { pickGuardMs = 0 }
        game.newGame(newGameConfig("England", "normal", seed = 1))
        setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        fitWholeMap()
        waitUntil(timeoutMillis = 10_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null }
        return game
    }

    private fun ComposeUiTest.click(tag: String) {
        onNodeWithTag(tag).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.has(tag: String) = onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.enterLondonToNorthSea() {
        tapMapNode("unit:lon")
        click("order-type:Move")
        assertTrue(has("prompt-pill"), "no prompt pill during the pick")
        click("target:nth")
    }

    /**
     * The order line is a frame panel: a real touch on its text stays on it (here: with the orders
     * sheet open, a map tap would close the sheet).
     */
    @Test
    fun aTouchOnTheOrderLineTextStaysOnTheLine() = runAt {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = openGame(scope)
        tapMapNode("unit:lon")
        click("order-type:Move")
        click("orders-handle")
        assertTrue(has("sheet:orders"), "the sheet did not open")
        val line = onNodeWithTag("prompt-pill").fetchSemanticsNode().boundsInRoot
        // The middle of the text, clear of the back button at the start and cancel at the end.
        onRoot().performTouchInput { click(Offset(line.left + line.width * 0.5f, line.center.y)) }
        waitForIdle()
        assertTrue(has("sheet:orders"), "the touch on the order line reached the map")
        assertEquals("Move", game.orders.value.draft?.chip)
        scope.cancel()
    }

    /**
     * The order line shows only while something is selected: none while idle, none after an
     * entered order (the map shows the order), none after Ready.
     */
    @Test
    fun theOrderLineShowsOnlyWithASelection() = runAt {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = openGame(scope)
        assertFalse(has(HINT_PILL_TAG) || has("prompt-pill"), "a line while idle")
        enterLondonToNorthSea()
        assertFalse(has(HINT_PILL_TAG) || has("prompt-pill"), "a line after the order")
        tapMapNode("unit:edi")
        assertTrue(has("prompt-pill"), "no line for the selected unit")
        click("order-type:Hold")
        assertFalse(has(HINT_PILL_TAG) || has("prompt-pill"), "a line after the hold")
        val phase = game.orders.value.entry?.tree?.phase
        click("btn:ready")
        click("btn:ready-confirm")
        waitUntil(timeoutMillis = 10_000) { !game.orders.value.busy && game.orders.value.entry?.tree?.phase != phase }
        waitForIdle()
        assertFalse(has(HINT_PILL_TAG) || has("prompt-pill"), "a line after Ready")
        scope.cancel()
    }

    private fun ComposeUiTest.text(tag: String): String =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()
    /** The orders sheet (shot-A-orders.png): "Orders n/expected" and a muted row per unit without an order; a tap selects it. */
    @Test
    fun ordersSheetListsUnitsWithoutAnOrder() = runAt {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = openGame(scope)
        enterLondonToNorthSea()
        click("orders-handle")
        waitUntilAtLeastOneExists(hasTestTag("sheet:orders"), 5_000)
        assertEquals("Orders 1/3", text("orders-title"))
        assertTrue(has("order-row:lon"))
        assertFalse(has("order-missing:lon"), "an ordered unit is listed as missing")
        assertEquals("Edinburgh — no order", text("order-missing:edi"))
        assertEquals("Liverpool — no order", text("order-missing:lvp"))
        // As in the mockup, the order and the first unit without one show without scrolling the
        // sheet; the mockup cuts the third row at the sheet edge too.
        val visible = onNodeWithTag("orders-scroll").fetchSemanticsNode().boundsInRoot
        for (row in listOf("order-row:lon", "order-missing:edi")) {
            val b = onNodeWithTag(row).fetchSemanticsNode().boundsInRoot
            assertTrue(b.top >= visible.top && b.bottom <= visible.bottom + 0.5f, "$row $b is outside the visible sheet $visible")
        }
        onNodeWithTag("order-missing:edi").performScrollTo().performClick()
        waitForIdle()
        assertFalse(game.sheetOpen.value, "the sheet stayed open over the selected unit")
        assertEquals("edi", game.orders.value.selected)
        assertTrue(has("order-type:Hold"), "no arc for the selected unit")
        click("order-type:Hold")
        click("orders-handle")
        waitUntilAtLeastOneExists(hasTestTag("sheet:orders"), 5_000)
        assertEquals("Orders 2/3", text("orders-title"))
        assertFalse(has("order-missing:edi"))
        assertTrue(has("order-missing:lvp"))
        scope.cancel()
    }

    @Test
    fun ordersSheetMissingRowsInRussian() = runAt(locale = "ru") {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        openGame(scope)
        click("orders-handle")
        waitUntilAtLeastOneExists(hasTestTag("sheet:orders"), 5_000)
        assertEquals("Приказы 0/3", text("orders-title"))
        assertEquals("Эдинбург — без приказа", text("order-missing:edi"))
        scope.cancel()
    }

    /** A new game or a load starts with the orders sheet closed and nothing left of the last game. */
    @Test
    fun startingAGameResetsThePerGameUiState() = runAt {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = GameStateHolder(GameRepository(FakeCoreEngine()), scope).apply { pickGuardMs = 0 }
        game.newGame()
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null }
        // A selected unit and the open sheet.
        game.select("lon")
        game.openSheet()
        assertTrue(game.sheetOpen.value)
        game.newGame()
        assertFalse(game.sheetOpen.value, "the orders sheet stayed open across a new game")
        assertEquals(null, game.orders.value.selected)
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null }
        assertFalse(game.sheetOpen.value)
        // An entered order (the order pill source). A new selection would clear it, so none follows.
        game.select("lon")
        game.chooseType("Hold")
        assertEquals("lon", game.orders.value.lastEntered, "no order entered before the reset")
        game.newGame()
        // The reset is immediate: no pill of the old game while the new one loads.
        assertEquals(null, game.orders.value.lastEntered, "the last entered order outlived a new game")
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null }
        assertEquals(null, game.orders.value.lastEntered, "the last entered order came back with the new tree")
        scope.cancel()
    }

    /**
     * The menu opens in the corner of the orders sheet and closes it; then one outside tap closes
     * the menu and leaves the sheet closed.
     */
    @Test
    fun theMenuClosesTheOrdersSheetAndAnOutsideTapClosesTheMenu() = runAt {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repo = GameRepository(ScenarioFakeEngine())
        val game = GameStateHolder(repo, scope, settings = MemoryAppSettings(false)).apply { pickGuardMs = 0 }
        val navigator = AppNavigator()
        game.newGame(newGameConfig("England", "normal", seed = 1))
        navigator.setMode(AppMode.Game)
        setContent { GreatPowersApp(HomeStateHolder(repo, scope), navigator, game = game) }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null }
        click("orders-handle")
        assertTrue(has("sheet:orders"))
        click("btn:menu")
        assertTrue(has("sheet:menu"))
        assertEquals(Overlay.Menu, navigator.top)
        waitForIdle()
        assertFalse(game.sheetOpen.value, "the menu opened over the orders sheet")
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        val taken = listOf("sheet:orders", "sheet:menu", "btn:menu", "phase-pill", "btn:ready")
            .filter { has(it) }
            .map { onNodeWithTag(it, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot }
        val at = listOf(0.5f to 0.3f, 0.75f to 0.3f, 0.25f to 0.5f, 0.5f to 0.5f)
            .map { (fx, fy) -> Offset(root.width * fx, root.height * fy) }
            .first { p -> taken.none { it.inflate(8f).contains(p) } }
        onRoot().performTouchInput { click(at) }
        waitForIdle()
        assertFalse(has("sheet:menu"), "the menu is still open")
        assertFalse(has("sheet:orders"), "the orders sheet came back")
        scope.cancel()
    }
}
