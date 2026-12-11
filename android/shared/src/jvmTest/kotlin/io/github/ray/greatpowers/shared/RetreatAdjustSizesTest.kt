package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.text.TextLayoutResult
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.map.MapViewStateKey
import io.github.ray.greatpowers.shared.map.ShippedMap
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.testing.fitWholeMap
import io.github.ray.greatpowers.shared.testing.isMapNodeTag
import io.github.ray.greatpowers.shared.testing.tapMapNode
import io.github.ray.greatpowers.shared.testing.endTurnAnywayIfAsked
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.RESULTS_NEXT_TAG
import io.github.ray.greatpowers.shared.ui.RESULTS_PANEL_TAG
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Retreat, build and disband picks and the game-over banner on short landscape phones: every
 * chip, target, choice, order row and banner control is fully on screen (visible bounds equal
 * the laid-out size, inside the side panel), and every prompt, rule hint and result text is
 * laid out in full (no height overflow, last line ends at the text end). Sizes: the emulator
 * safe area (866 × 363 dp, density 2.75), a 1600 × 720 px phone (density 2.0) and a small
 * 640 × 360 dp phone; English and Russian. PNGs of each state go to `build/order-screens/`.
 */
@OptIn(ExperimentalTestApi::class)
class RetreatAdjustSizesTest {
    private val out = File("build/order-screens").apply { mkdirs() }

    private fun ComposeUiTest.open(camera: Boolean = true): Pair<GameStateHolder, CoroutineScope> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = GameStateHolder(GameRepository(ScenarioFakeEngine()), scope).apply { pickGuardMs = 0 }
        game.load(Scenarios.save("f-retreat"))
        setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}, selectionCamera = camera) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        fitWholeMap()
        settle(game)
        return game to scope
    }

    private fun ComposeUiTest.settle(game: GameStateHolder) {
        waitUntil(timeoutMillis = 10_000) { game.state.value is GameUiState.Ready && !game.orders.value.busy }
        waitForIdle()
        waitUntil(timeoutMillis = 10_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitForIdle()
    }

    /** Loads another scenario into the same screen. */
    private fun ComposeUiTest.load(game: GameStateHolder, scenario: String) {
        game.load(Scenarios.save(scenario))
        waitUntil(timeoutMillis = 10_000) { (game.state.value as? GameUiState.Ready)?.game?.let { it.phase == Scenarios.tree(scenario).phase && it.human == Scenarios.tree(scenario).nation } == true }
        waitForIdle()
        fitWholeMap()
        settle(game)
    }

    private fun ComposeUiTest.tap(tag: String) {
        if (isMapNodeTag(tag)) return tapMapNode(tag)
        onNodeWithTag(tag).performTouchInput { click() }
        waitForIdle()
    }

    /**
     * A plain click: no scrolling first, everything tapped here must already be on screen. A
     * target dot gets the accessibility click (its touch path is covered by the touch tests).
     */
    private fun ComposeUiTest.click(tag: String) {
        if (tag.startsWith("target:")) onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick) else onNodeWithTag(tag).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.openSheet() {
        if (onAllNodes(hasTestTag("sheet:orders")).fetchSemanticsNodes().isEmpty()) click("orders-handle")
    }

    private fun ComposeUiTest.closeSheet() {
        if (onAllNodes(hasTestTag("sheet:orders")).fetchSemanticsNodes().isNotEmpty()) click("orders-handle")
    }

    private fun ComposeUiTest.tags(prefix: String): Set<String> =
        onAllNodes(SemanticsMatcher("tag starts with $prefix") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true }, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.TestTag].removePrefix(prefix) }
            .toSet()

    /** [tag] is displayed and not cut: visible bounds equal its laid-out size (±1 px) and lie inside [container]. */
    private fun ComposeUiTest.assertFullyShown(tag: String, log: StringBuilder, container: String = "sheet:orders") {
        val interaction = onNodeWithTag(tag, useUnmergedTree = true)
        // The sheet scrolls; anything in it is first scrolled into view.
        if (container == "sheet:orders") runCatching { interaction.performScrollTo() }
        waitForIdle()
        interaction.assertIsDisplayed()
        val node = interaction.fetchSemanticsNode()
        val b = node.boundsInRoot
        val panel = onNodeWithTag(container).fetchSemanticsNode().boundsInRoot
        log.append("$tag visible=$b size=${node.size}\n")
        assertTrue(abs(b.height - node.size.height) <= 1f && abs(b.width - node.size.width) <= 1f, "$tag is cut: visible $b, size ${node.size}")
        assertTrue(b.top >= panel.top - 0.5f && b.bottom <= panel.bottom + 0.5f && b.left >= panel.left - 0.5f && b.right <= panel.right + 0.5f, "$tag $b outside $container $panel")
    }

    /** The text of [tag] is laid out in full (no overflow, the last line ends at the text end) and fully shown. */
    private fun ComposeUiTest.assertTextFull(tag: String, log: StringBuilder, container: String = "sheet:orders") {
        val node = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        val layout = results.single()
        val text = layout.layoutInput.text.text
        val end = layout.getLineEnd(layout.lineCount - 1, visibleEnd = true)
        // Skiko may retain the paragraph's max constraint after Text shrinks to its glyphs.
        // didOverflowWidth then compares that paragraph box, not the actual drawn lines.
        val linesFit = (0 until layout.lineCount).all {
            layout.getLineLeft(it) >= -1f && layout.getLineRight(it) <= layout.size.width + 1f
        }
        log.append("$tag '$text' lines=${layout.lineCount} heightOverflow=${layout.didOverflowHeight} linesFit=$linesFit end=$end/${text.length}\n")
        assertTrue(!layout.didOverflowHeight && linesFit, "$tag overflows: '$text'")
        assertEquals(text.length, end, "$tag is cut: '$text'")
        assertFullyShown(tag, log, container)
    }

    /** The chip's label is laid out in full (the cancel action must be readable, no ellipsis). */
    private fun ComposeUiTest.assertChipLabelFull(tag: String, log: StringBuilder) {
        val node = onNodeWithTag(tag).fetchSemanticsNode()
        fun texts(n: SemanticsNode): List<TextLayoutResult> {
            val mine = mutableListOf<TextLayoutResult>()
            n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(mine)
            return mine + n.children.flatMap { texts(it) }
        }
        val layout = texts(node).single()
        val text = layout.layoutInput.text.text
        val end = layout.getLineEnd(layout.lineCount - 1, visibleEnd = true)
        log.append("$tag label '$text' end=$end/${text.length}\n")
        assertEquals(text.length, end, "$tag label is cut: '$text'")
    }

    private fun ComposeUiTest.shot(name: String) {
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, "$name.png"))
    }

    private fun run(screen: TestScreen, locale: String) = runAt(screen, locale) {
        val log = StringBuilder("$screen $locale retreat/build/disband/game over\n")
        val prefix = "ra-${screen.name.lowercase()}-$locale"
        val (game, scope) = open()

        // At 1× the dislodged token's tap area leaves the neighbours' nodes (and the targets) free.
        val token = onNodeWithTag("unit-dislodged:hol", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        for (p in listOf("bel", "kie", "hel", "ruh", "den")) {
            val c = onNodeWithTag("province:$p", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
            log.append("unit-dislodged:hol $token vs province:$p centre $c\n")
            assertTrue(!token.contains(c), "the dislodged token at $token covers the centre of province:$p ($c)")
        }

        // F-RETREAT: idle prompt and rule hint in the sheet, then the dislodged army's arc and its retreat pick.
        openSheet()
        assertTextFull("order-prompt", log)
        assertTextFull("phase-hint", log)
        closeSheet()
        tap("unit-dislodged:hol")
        assertEquals(setOf("Retreat", "Disband"), tags("order-type:"))
        listOf("order-type:Retreat", "order-type:Disband").forEach { assertFullyShown(it, log, "order-arc") }
        shot("$prefix-retreat-types")
        click("order-type:Retreat")
        assertEquals(setOf("bel", "kie"), tags("target:"))
        // During the pick the type buttons go; the order line's icon goes back to them.
        assertFullyShown("btn:back-to-types", log, "prompt-pill")
        listOf("target:bel", "target:kie").forEach { assertFullyShown(it, log, MAP_TAG) }
        listOf("order-unit", "btn:cancel-order").forEach { assertFullyShown(it, log, "prompt-pill") }
        assertTextFull("order-prompt", log, "prompt-pill")
        shot("$prefix-retreat-pick")
        click("target:bel")
        openSheet()
        assertFullyShown("order-row:hol", log)
        assertFullyShown("btn:ready", log, MAP_TAG)
        closeSheet()

        // F-BUILD: stp Build → unit type → coast, all on the arc; then a second build and the limit.
        load(game, "f-build")
        openSheet()
        assertTextFull("order-prompt", log)
        assertTextFull("phase-hint", log)
        closeSheet()
        tap("province:stp")
        assertFullyShown("order-type:Build", log, "order-arc")
        click("order-type:Build")
        assertEquals(setOf("Army", "Fleet"), tags("choice:"))
        listOf("choice:Army", "choice:Fleet").forEach { assertFullyShown(it, log, "order-arc") }
        assertFullyShown("order-unit", log, "prompt-pill")
        assertTextFull("order-prompt", log, "prompt-pill")
        shot("$prefix-build-type")
        click("choice:Fleet")
        assertEquals(setOf("stp/nc", "stp/sc"), tags("choice:"))
        assertEquals(emptySet(), tags("target:"))
        listOf("choice:stp/nc", "choice:stp/sc").forEach { assertFullyShown(it, log, "order-arc") }
        assertTextFull("order-prompt", log, "prompt-pill")
        shot("$prefix-build-coast")
        click("choice:stp/sc")
        tap("province:mos"); click("order-type:Build"); click("choice:Army")
        tap("province:war")
        assertEquals(emptySet(), tags("order-type:"))
        // The full-limit hint fits in the sheet and in the order line (VAL-BUILD-005).
        assertTextFull("hint-pill-text", log, "hint-pill")
        openSheet()
        listOf("order-row:stp", "order-row:mos").forEach { assertFullyShown(it, log) }
        assertFullyShown("btn:ready", log, MAP_TAG)
        assertTextFull("order-prompt", log)
        assertTextFull("phase-hint", log)
        shot("$prefix-build-limit")
        closeSheet()
        // The choice of a centre with a pending build offers the cancel chip (VAL-BUILD-003).
        tap("province:mos")
        assertFullyShown("order-cancel:mos", log, "order-arc")
        assertChipLabelFull("order-cancel:mos", log)
        shot("$prefix-build-cancel")
        click("order-cancel:mos")
        assertEquals(setOf("stp"), game.orders.value.orders.keys)

        // F-DISBAND: the Disband chip of gal, then both disbands and the limit at vie.
        load(game, "f-disband")
        openSheet()
        assertTextFull("order-prompt", log)
        assertTextFull("phase-hint", log)
        closeSheet()
        tap("unit:gal")
        assertEquals(setOf("Disband"), tags("order-type:"))
        assertFullyShown("order-type:Disband", log, "order-arc")
        shot("$prefix-disband-pick")
        click("order-type:Disband")
        tap("unit:alb"); click("order-type:Disband")
        tap("unit:vie")
        assertEquals(emptySet(), tags("order-type:"))
        assertTextFull("hint-pill-text", log, "hint-pill")
        openSheet()
        listOf("order-row:gal", "order-row:alb").forEach { assertFullyShown(it, log) }
        assertFullyShown("btn:ready", log, MAP_TAG)
        assertTextFull("order-prompt", log)
        assertTextFull("phase-hint", log)
        shot("$prefix-disband-limit")
        closeSheet()
        // The choice of a unit with a pending disband offers the cancel chip (VAL-BUILD-006).
        tap("unit:gal")
        assertFullyShown("order-cancel:gal", log, "order-arc")
        assertChipLabelFull("order-cancel:gal", log)
        shot("$prefix-disband-cancel")
        click("order-cancel:gal")
        assertEquals(setOf("alb"), game.orders.value.orders.keys)

        // Game over: F-SOLO (ukr → rum entered by taps), F-CAP and F-ELIM, Ready once each.
        for (scenario in listOf("f-solo", "f-cap", "f-elim")) {
            load(game, scenario)
            if (scenario == "f-solo") {
                tap("unit:ukr"); click("order-type:Move"); click("target:rum")
            }
            click("btn:ready")
            endTurnAnywayIfAsked()
            waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 10_000)
            click(RESULTS_NEXT_TAG)
            waitUntilAtLeastOneExists(hasTestTag("game-over"), 10_000)
            settle(game)
            assertEquals(emptySet(), tags("btn:ready"))
            assertFullyShown("game-over", log, "game-over-panel")
            assertTextFull("game-over-text", log, "game-over-panel")
            assertFullyShown("btn:new-game", log, "game-over-panel")
            onNodeWithTag("phase-label").assertTextEquals(if (locale == "ru") "Игра окончена" else "Game over")
            assertTextFull("phase-label", log, "phase-label")
            shot("$prefix-game-over-${scenario.removePrefix("f-")}")
        }
        println(log)
        scope.cancel()
    }

    @Test fun emulatorEn() = run(TestScreen.EMULATOR, "en")
    @Test fun emulatorRu() = run(TestScreen.EMULATOR, "ru")
    @Test fun phoneEn() = run(TestScreen.PHONE, "en")
    @Test fun phoneRu() = run(TestScreen.PHONE, "ru")
    @Test fun smallEn() = run(TestScreen.SMALL, "en")
    @Test fun smallRu() = run(TestScreen.SMALL, "ru")

    /** Close-ups at ~3× for visual review: the dislodged army beside the German one, the stp coasts, the Austrian disbands. */
    private fun closeUps(screen: TestScreen, locale: String) = runAt(screen, locale) {
        val prefix = "ra-${screen.name.lowercase()}-$locale"
        val (game, scope) = open()
        fun zoomAt(tag: String) {
            val at = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.center
            val map = onNodeWithTag(MAP_TAG).fetchSemanticsNode().boundsInRoot
            val c = at - map.topLeft
            onNodeWithTag(MAP_TAG).performTouchInput { pinch(c - Offset(40f, 0f), c - Offset(120f, 0f), c + Offset(40f, 0f), c + Offset(120f, 0f), 400) }
            settle(game)
        }
        zoomAt("unit:hol")
        tap("unit-dislodged:hol")
        click("order-type:Retreat")
        settle(game)
        shot("$prefix-retreat-pick-3x")
        click("target:bel")
        settle(game)
        shot("$prefix-retreat-order-3x")
        scope.cancel()
    }

    @Test fun closeUpsEmulatorEn() = closeUps(TestScreen.EMULATOR, "en")
    @Test fun closeUpsPhoneRu() = closeUps(TestScreen.PHONE, "ru")

    /**
     * At the farthest zoom the dislodged hol token's accessibility box lies over kie (a target) and hel.
     * The painted disc owns its touches, even over a legal target. Only points outside the
     * disc pass through to the map while choosing a retreat.
     */
    private fun touchThroughTheDislodgedBox(screen: TestScreen) = runAt(screen, "en") {
        // The probes are laid out on the box overlap at the farthest zoom; the selection camera would zoom away from it.
        val (game, scope) = open(camera = false)
        tap("unit-dislodged:hol")
        click("order-type:Retreat")
        assertEquals(setOf("bel", "kie"), tags("target:"))
        val box = onNodeWithTag("unit-dislodged:hol", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val map = onNodeWithTag(MAP_TAG).fetchSemanticsNode()
        val view = map.config[MapViewStateKey]
        assertEquals(io.github.ray.greatpowers.shared.map.MapViewport.TABLE_MIN_ZOOM, view.zoom)
        val token = io.github.ray.greatpowers.shared.map.tokenContentPx(15f * screen.density.density, view.zoom)
        // The token's width on screen.
        val tokenWidth = token * view.zoom
        val center = io.github.ray.greatpowers.shared.map.dislodgedCenter(
            ShippedMap.model, "hol", view.fitScale, token,
        )!! * view.zoom + map.boundsInRoot.topLeft + Offset(view.offsetX, view.offsetY)
        // Probe the centre and the painted outer disc beyond TOKEN_SIZE / 2.
        for (offset in listOf(Offset.Zero, Offset(tokenWidth * 0.55f, 0f), Offset(-tokenWidth * 0.55f, 0f), Offset(0f, tokenWidth * 0.55f), Offset(0f, -tokenWidth * 0.55f))) {
            onRoot().performTouchInput { click(center + offset) }
            waitForIdle()
            assertEquals(emptyMap(), game.orders.value.orders, "token touch added an order at $offset")
            assertEquals(setOf("Retreat", "Disband"), tags("order-type:"))
            assertEquals(emptySet(), tags("target:"))
            click("order-type:Retreat")
        }
        val under = HashMap<String?, MutableList<Offset>>()
        var y = center.y - tokenWidth
        while (y < center.y + tokenWidth) {
            var x = center.x - tokenWidth
            while (x < center.x + tokenWidth) {
                val at = Offset(x, y)
                if ((at - center).getDistance() > tokenWidth * 0.615f + 1f) {
                    under.getOrPut(ShippedMap.model.provinceAt(view.viewToMap(at - map.boundsInRoot.topLeft))) { mutableListOf() } += at
                }
                x += 1f
            }
            y += 1f
        }
        val share = under.mapValues { (_, v) -> v.size }
        println("${screen.name} outside painted disc near $box: points per province $share")
        val kie = under["kie"].orEmpty()
        assertTrue(kie.isNotEmpty(), "no kie point outside the disc near $box: $share")
        under["hel"]?.let { hel ->
            onRoot().performTouchInput { click(hel[hel.size / 2]) }
            waitForIdle()
            assertEquals(emptyMap(), game.orders.value.orders)
            assertEquals(setOf("bel", "kie"), tags("target:"), "a touch on hel outside the disc left the pick")
        }
        val at = kie[kie.size / 2]
        assertTrue((at - center).getDistance() > tokenWidth * 0.615f)
        onRoot().performTouchInput { click(at) }
        waitForIdle()
        println("${screen.name} touch at $at (kie) outside the disc -> orders ${game.orders.value.orders}")
        assertEquals(mapOf("hol" to listOf("hol", "Move", "kie")), game.orders.value.orders)
        // The token still opens its chooser outside a pick.
        onRoot().performTouchInput { click(center) }
        waitForIdle()
        assertEquals(setOf("Retreat", "Disband"), tags("order-type:"))
        scope.cancel()
    }

    @Test fun touchThroughTheDislodgedBoxPhone() = touchThroughTheDislodgedBox(TestScreen.PHONE)
    @Test fun touchThroughTheDislodgedBoxSmall() = touchThroughTheDislodgedBox(TestScreen.SMALL)
    @Test fun touchThroughTheDislodgedBoxLarge() = touchThroughTheDislodgedBox(TestScreen.LARGE)
    @Test fun touchThroughTheDislodgedBoxEmulator() = touchThroughTheDislodgedBox(TestScreen.EMULATOR)
}
