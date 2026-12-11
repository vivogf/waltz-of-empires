package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.text.TextLayoutResult
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.ShippedMap
import io.github.ray.greatpowers.shared.orders.Draft
import io.github.ray.greatpowers.shared.orders.OrderEntry
import io.github.ray.greatpowers.shared.orders.OrdersUiState
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.fitWholeMap
import io.github.ray.greatpowers.shared.testing.isMapNodeTag
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.testing.tapMapNode
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.OrderPanelActions
import io.github.ray.greatpowers.shared.ui.OrdersSheet
import io.github.ray.greatpowers.shared.ui.newGameConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The orders sheet and the order line on short landscape phones (architecture §13): the sheet
 * lies beside the unit column, every target of a pick, every row and every Submit error can be
 * scrolled fully into view inside it, and the order line keeps the prompt on one line.
 * Sizes: the emulator safe area (866 × 363 dp, density 2.75), a 1600 × 720 px phone (density
 * 2.0) and a small 640 × 360 dp phone; English and Russian.
 */
@OptIn(ExperimentalTestApi::class)
class OrdersSheetSizesTest {
    private val rejectText = "illegal_order: this order was rejected by the test engine"

    private fun ComposeUiTest.open(scenario: String, engine: ScenarioFakeEngine): Pair<GameStateHolder, CoroutineScope> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = GameStateHolder(GameRepository(engine), scope).apply { pickGuardMs = 0 }
        if (scenario == "f-start") game.newGame(newGameConfig("England", "normal", seed = 1)) else game.load(Scenarios.save(scenario))
        setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        fitWholeMap()
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null }
        if (engine.graph) waitUntil(timeoutMillis = 5_000) { game.graph.value != null }
        waitForIdle()
        return game to scope
    }

    /** The sheet alone (inside the real Game screen HUD) for a given [state]. */
    private fun ComposeUiTest.showSheet(state: OrdersUiState) {
        setContent {
            MaterialTheme {
                Surface {
                    GameScreen(GameUiState.Ready("g1", ShippedMap.start), Modifier.fillMaxSize(), sidePanel = {
                        OrdersSheet(state, OrderPanelActions(), onClose = {})
                    })
                }
            }
        }
        waitUntilAtLeastOneExists(hasTestTag("sheet:orders"), 10_000)
        waitForIdle()
    }

    private fun ComposeUiTest.tap(tag: String) {
        if (isMapNodeTag(tag)) return tapMapNode(tag)
        onNodeWithTag(tag).performTouchInput { click() }
        waitForIdle()
    }

    private fun ComposeUiTest.click(tag: String) {
        onNodeWithTag(tag).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.openSheet() {
        if (onAllNodes(hasTestTag("sheet:orders")).fetchSemanticsNodes().isEmpty()) click("orders-handle")
    }

    private fun ComposeUiTest.tags(prefix: String): Set<String> =
        onAllNodes(SemanticsMatcher("tag starts with $prefix") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true }, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.TestTag].removePrefix(prefix) }
            .toSet()

    private fun ComposeUiTest.bounds(tag: String): Rect = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    /**
     * The sheet lies on the side, beside the unit column: at most 42% of the screen width, its
     * left edge right of the screen centre, inside the screen (VAL-UI-017, VAL-ORD-031).
     */
    private fun ComposeUiTest.assertSheetHeight(log: StringBuilder) {
        val sheet = bounds("sheet:orders")
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        log.append("sheet $sheet share ${sheet.width / root.width}\n")
        assertTrue(sheet.width <= root.width * 0.42f + 1f, "sheet $sheet wider than 42% of ${root.width}")
        assertTrue(sheet.left >= root.center.x, "sheet $sheet covers the screen centre")
        assertTrue(sheet.bottom <= root.bottom && sheet.top >= root.top, "sheet $sheet off screen")
    }

    /**
     * [tag] is scrolled into view and not cut: its visible (clipped) bounds equal its laid-out
     * size (±1 px) and lie inside the orders sheet.
     */
    private fun ComposeUiTest.assertFullyShown(tag: String, log: StringBuilder) {
        val interaction = onNodeWithTag(tag, useUnmergedTree = true)
        runCatching { interaction.performScrollTo() }
        waitForIdle()
        interaction.assertIsDisplayed()
        val node = interaction.fetchSemanticsNode()
        val b = node.boundsInRoot
        val sheet = bounds("sheet:orders")
        log.append("$tag visible=$b size=${node.size}\n")
        assertTrue(abs(b.height - node.size.height) <= 1f && abs(b.width - node.size.width) <= 1f, "$tag is cut: visible $b, size ${node.size}")
        assertTrue(b.top >= sheet.top - 0.5f && b.bottom <= sheet.bottom + 0.5f && b.left >= sheet.left - 0.5f && b.right <= sheet.right + 0.5f, "$tag $b outside the sheet $sheet")
    }

    /** With [graph] the convoy-only targets show a ship after their label (F-CONVOY: four of them); none may be cut. */
    private fun movePickListsAllTargets(scenario: String, src: String, count: Int, screen: TestScreen, locale: String, graph: Boolean = false) = runAt(screen, locale) {
        val (_, scope) = open(scenario, ScenarioFakeEngine(graph = graph))
        tap("unit:$src")
        click("order-type:Move")
        val want = Scenarios.tree(scenario).tree[src]!!["Move"]!!.children.keys
        assertEquals(count, want.size)
        // The map dots, then the sheet's list: the same targets.
        assertEquals(want, tags("target:"))
        openSheet()
        assertEquals(want, tags("target:"))
        val log = StringBuilder("$screen $locale $scenario $src Move\n")
        assertSheetHeight(log)
        want.forEach { assertFullyShown("target:$it", log) }
        println(log)
        scope.cancel()
    }

    /** F-START: lon Move nth, edi Support lon nth, lvp Support lon wal; Ready with [rejected] refused. */
    private fun ComposeUiTest.failedReady(rejected: List<String>): Pair<GameStateHolder, CoroutineScope> {
        val opened = open("f-start", ScenarioFakeEngine(rejects = rejected.associateWith { "$rejectText ($it)" }))
        tap("unit:lon"); click("order-type:Move"); click("target:nth")
        tap("unit:edi"); click("order-type:Support"); click("target:lon"); click("target:nth")
        tap("unit:lvp"); click("order-type:Support"); click("target:lon"); click("target:wal")
        click("btn:ready")
        waitUntil(timeoutMillis = 5_000) { opened.first.orders.value.rowErrors.isNotEmpty() && !opened.first.orders.value.busy }
        waitForIdle()
        return opened
    }

    private fun errorsShownInTheSheet(rejected: List<String>, screen: TestScreen, locale: String) = runAt(screen, locale) {
        val (_, scope) = failedReady(rejected)
        val log = StringBuilder("$screen $locale F-START rejected $rejected\n")
        // A failed Ready opens the sheet on its own, so the errors are seen.
        assertTrue(onAllNodes(hasTestTag("sheet:orders")).fetchSemanticsNodes().isNotEmpty(), "the sheet did not open")
        assertSheetHeight(log)
        rejected.forEach { assertFullyShown("order-error:$it", log) }
        tap("unit:lon")
        click("order-type:Support")
        val want = Scenarios.tree("f-start").tree["lon"]!!["Support"]!!.children.keys
        openSheet()
        assertEquals(want, tags("target:"))
        want.forEach { assertFullyShown("target:$it", log) }
        rejected.forEach { assertFullyShown("order-error:$it", log) }
        println(log)
        scope.cancel()
    }

    // F-CONVOY yor Move: 8 targets.
    @Test fun convoyMoveTargetsEmulatorEn() = movePickListsAllTargets("f-convoy", "yor", 8, TestScreen.EMULATOR, "en")
    @Test fun convoyMoveTargetsEmulatorRu() = movePickListsAllTargets("f-convoy", "yor", 8, TestScreen.EMULATOR, "ru")
    @Test fun convoyMoveTargetsPhoneEn() = movePickListsAllTargets("f-convoy", "yor", 8, TestScreen.PHONE, "en")
    @Test fun convoyMoveTargetsPhoneRu() = movePickListsAllTargets("f-convoy", "yor", 8, TestScreen.PHONE, "ru")
    @Test fun convoyMarkedTargetsPhoneEn() = movePickListsAllTargets("f-convoy", "yor", 8, TestScreen.PHONE, "en", graph = true)
    @Test fun convoyMarkedTargetsPhoneRu() = movePickListsAllTargets("f-convoy", "yor", 8, TestScreen.PHONE, "ru", graph = true)

    // F-COAST mid Move: 10 targets incl. spa/nc, spa/sc and wes.
    @Test fun coastMoveTargetsEmulatorEn() = movePickListsAllTargets("f-coast", "mid", 10, TestScreen.EMULATOR, "en")
    @Test fun coastMoveTargetsEmulatorRu() = movePickListsAllTargets("f-coast", "mid", 10, TestScreen.EMULATOR, "ru")
    @Test fun coastMoveTargetsPhoneEn() = movePickListsAllTargets("f-coast", "mid", 10, TestScreen.PHONE, "en")
    @Test fun coastMoveTargetsPhoneRu() = movePickListsAllTargets("f-coast", "mid", 10, TestScreen.PHONE, "ru")

    // One rejected order (lvp), then lon Support.
    @Test fun oneErrorEmulatorEn() = errorsShownInTheSheet(listOf("lvp"), TestScreen.EMULATOR, "en")
    @Test fun oneErrorEmulatorRu() = errorsShownInTheSheet(listOf("lvp"), TestScreen.EMULATOR, "ru")
    @Test fun oneErrorPhoneEn() = errorsShownInTheSheet(listOf("lvp"), TestScreen.PHONE, "en")
    @Test fun oneErrorPhoneRu() = errorsShownInTheSheet(listOf("lvp"), TestScreen.PHONE, "ru")
    @Test fun oneErrorSmallRu() = errorsShownInTheSheet(listOf("lvp"), TestScreen.SMALL, "ru")

    // All three orders rejected, then lon Support.
    @Test fun threeErrorsEmulatorEn() = errorsShownInTheSheet(listOf("lon", "edi", "lvp"), TestScreen.EMULATOR, "en")
    @Test fun threeErrorsEmulatorRu() = errorsShownInTheSheet(listOf("lon", "edi", "lvp"), TestScreen.EMULATOR, "ru")
    @Test fun threeErrorsPhoneEn() = errorsShownInTheSheet(listOf("lon", "edi", "lvp"), TestScreen.PHONE, "en")
    @Test fun threeErrorsPhoneRu() = errorsShownInTheSheet(listOf("lon", "edi", "lvp"), TestScreen.PHONE, "ru")

    /** Twelve orders: the sheet stays at most 45% high and scrolls to every row (VAL-UI-017 e). */
    private fun manyRows(screen: TestScreen, locale: String) = runAt(screen, locale) {
        val provinces = listOf("par", "mar", "bre", "ber", "kie", "mun", "rom", "nap", "ven", "vie", "bud", "tri")
        val state = OrdersUiState(
            entry = OrderEntry(Scenarios.tree("f-start")),
            orders = LinkedHashMap(provinces.associateWith { listOf(it, "Hold") }),
        )
        showSheet(state)
        val log = StringBuilder("$screen $locale 12 rows\n")
        assertSheetHeight(log)
        val sheet = bounds("sheet:orders")
        val visible = provinces.count { p ->
            val n = onNodeWithTag("order-row:$p").fetchSemanticsNode()
            n.boundsInRoot.height >= n.size.height - 1f && n.boundsInRoot.bottom <= sheet.bottom + 0.5f
        }
        assertTrue(visible < provinces.size, "12 rows fit without scrolling: the test does not cover the scroll")
        provinces.forEach { assertFullyShown("order-row:$it", log) }
        println(log)
    }

    @Test fun manyRowsEmulatorEn() = manyRows(TestScreen.EMULATOR, "en")
    @Test fun manyRowsPhoneRu() = manyRows(TestScreen.PHONE, "ru")

    /** 8 orders of which 3 were rejected, then the 11 Move targets of the North Sea fleet in F-CONVOY. */
    private fun elevenTargetsWithErrors(screen: TestScreen, locale: String) = runAt(screen, locale) {
        val provinces = listOf("par", "mar", "bre", "ber", "kie", "mun", "rom", "nap")
        val errors = listOf("par", "ber", "rom").associateWith { "$rejectText ($it)" }
        val state = OrdersUiState(
            entry = OrderEntry(Scenarios.tree("f-convoy")),
            selected = "nth",
            draft = Draft("nth", chip = "Move"),
            orders = LinkedHashMap(provinces.associateWith { listOf(it, "Hold") }),
            rowErrors = errors,
        )
        showSheet(state)
        val want = Scenarios.tree("f-convoy").tree["nth"]!!["Move"]!!.children.keys
        assertEquals(11, want.size)
        assertEquals(want, tags("target:"))
        val log = StringBuilder("$screen $locale nth Move with 3 errors\n")
        assertSheetHeight(log)
        want.forEach { assertFullyShown("target:$it", log) }
        errors.keys.forEach { assertFullyShown("order-error:$it", log) }
        println(log)
    }

    @Test fun elevenTargetsWithErrorsEmulatorEn() = elevenTargetsWithErrors(TestScreen.EMULATOR, "en")
    @Test fun elevenTargetsWithErrorsEmulatorRu() = elevenTargetsWithErrors(TestScreen.EMULATOR, "ru")
    @Test fun elevenTargetsWithErrorsPhoneEn() = elevenTargetsWithErrors(TestScreen.PHONE, "en")
    @Test fun elevenTargetsWithErrorsPhoneRu() = elevenTargetsWithErrors(TestScreen.PHONE, "ru")

    /**
     * The order line keeps the prompt on one line (an ellipsis where it is too long) and names
     * it in full in its description; it lies inside the screen at the bottom and overlaps
     * neither the top bar, the unit column nor Ready.
     */
    private fun ComposeUiTest.assertPromptFull(log: StringBuilder, contains: String? = null) {
        val node = onNodeWithTag("order-prompt", useUnmergedTree = true).fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        val layout = results.single()
        val text = layout.layoutInput.text.text
        log.append("prompt '$text' lines=${layout.lineCount} ellipsis=${layout.isLineEllipsized(0)}\n")
        assertEquals(1, layout.lineCount, "prompt wraps: '$text'")
        val line = onNodeWithTag("prompt-pill").fetchSemanticsNode()
        val desc = line.config[SemanticsProperties.ContentDescription].joinToString()
        assertTrue(desc.endsWith(text), "line description '$desc' does not hold the whole prompt '$text'")
        if (contains != null) assertTrue(text.contains(contains), "prompt '$text' does not name $contains")
        val pill = line.boundsInRoot
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        log.append("line $pill\n")
        assertTrue(pill.left >= root.left && pill.right <= root.right && pill.bottom <= root.bottom && pill.top > root.center.y, "line $pill not at the bottom of the screen")
        for (other in listOf("top-bar", "unit-column", "btn:ready")) {
            assertTrue(!pill.overlaps(bounds(other)), "line $pill overlaps $other ${bounds(other)}")
        }
        val prompt = node.boundsInRoot
        assertTrue(abs(prompt.height - node.size.height) <= 1f, "prompt is clipped: $prompt, size ${node.size}")
    }

    private fun ComposeUiTest.shot(name: String) {
        val dir = java.io.File("build/order-screens").apply { mkdirs() }
        javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", java.io.File(dir, "$name.png"))
    }

    /** lvp → Support → edi (support-unit and support-destination prompts), and a build at stp in F-BUILD. */
    private fun promptsAreNotCut(screen: TestScreen, locale: String) = runAt(screen, locale) {
        val log = StringBuilder("$screen $locale prompts\n")
        val edinburgh = if (locale == "ru") "Эдинбург" else "Edinburgh"
        val (game, scope) = open("f-start", ScenarioFakeEngine())
        tap("unit:lvp")
        click("order-type:Support")
        assertPromptFull(log)
        click("target:edi")
        assertPromptFull(log, contains = edinburgh)
        shot("prompt-${screen.name.lowercase()}-$locale-support-dest")
        assertEquals(Scenarios.tree("f-start").tree["lvp"]!!["Support"]!!["edi"]!!.children.keys, tags("target:"))
        // Same screen, next scenario: F-BUILD (a build at stp, then the coast pick).
        game.load(Scenarios.save("f-build"))
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry?.tree?.phase?.type == "Adjustment" }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        waitForIdle()
        fitWholeMap()
        tap("province:stp")
        click("order-type:Build")
        assertPromptFull(log)
        click("choice:Fleet")
        assertPromptFull(log)
        shot("prompt-${screen.name.lowercase()}-$locale-build-coast")
        println(log)
        scope.cancel()
    }

    @Test fun promptsEmulatorEn() = promptsAreNotCut(TestScreen.EMULATOR, "en")
    @Test fun promptsEmulatorRu() = promptsAreNotCut(TestScreen.EMULATOR, "ru")
    @Test fun promptsPhoneEn() = promptsAreNotCut(TestScreen.PHONE, "en")
    @Test fun promptsPhoneRu() = promptsAreNotCut(TestScreen.PHONE, "ru")
    @Test fun promptsSmallEn() = promptsAreNotCut(TestScreen.SMALL, "en")
    @Test fun promptsSmallRu() = promptsAreNotCut(TestScreen.SMALL, "ru")

    /** The ru runs really render Russian (Compose resources follow the JVM default locale). */
    @Test
    fun russianLocaleIsApplied() = runAt(TestScreen.PHONE, "ru") {
        val (_, scope) = open("f-start", ScenarioFakeEngine())
        val label = onNodeWithTag("phase-label").fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()
        assertEquals("Весна 1901 Ходы", label)
        scope.cancel()
    }
}
