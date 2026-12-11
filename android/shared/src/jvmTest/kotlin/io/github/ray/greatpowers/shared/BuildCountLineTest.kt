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
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.text.TextLayoutResult
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.engine.CoreEngine
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.fitWholeMap
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.testing.tapMapNode
import io.github.ray.greatpowers.shared.ui.BUILD_COUNT_TAG
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.HINT_PILL_TAG
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The build count line of an Adjustment phase (owner item 4, VAL-BUILD-007): one line in the
 * order line's place says the human's centres X, units Y and the builds Z the core allows
 * (or the disbands), names the free home centres when they cap Z below X − Y, and fits in full
 * at font scale 1.0, 1.3 and 2.0 without covering the top bar, the rail or Ready. PNGs go to
 * `build/order-screens/`.
 */
@OptIn(ExperimentalTestApi::class)
class BuildCountLineTest {
    private val out = File("build/order-screens").apply { mkdirs() }

    /**
     * F-BUILD with three more Russian centres (nwy, den, bul): 9 centres, 4 units, balance 5,
     * and the 4 free home centres cap the builds at 4, as the core does (the tree says 4).
     * Other scenarios load unchanged.
     */
    private class CappedEngine(private val inner: ScenarioFakeEngine = ScenarioFakeEngine()) : CoreEngine by inner {
        private var capped = false
        private val tree = Json.parseToJsonElement(Scenarios.read("f-build.legal.json")).jsonObject
            .let { JsonObject(it + ("maxOrders" to JsonPrimitive(4))).toString() }

        private fun more(state: JsonElement): JsonElement {
            if (!capped) return state
            val s = state.jsonObject
            val scs = s.getValue("supplyCenters").jsonObject + listOf("nwy", "den", "bul").associateWith { JsonPrimitive("Russia") }
            val counts = s.getValue("scCounts").jsonObject + ("Russia" to JsonPrimitive(9))
            val adj = s.getValue("adjustments").jsonObject + ("Russia" to JsonPrimitive(5))
            return JsonObject(s + mapOf("supplyCenters" to JsonObject(scs), "scCounts" to JsonObject(counts), "adjustments" to JsonObject(adj)))
        }

        override suspend fun load(saveJson: String): String {
            capped = saveJson.trim() == Scenarios.save("f-build").trim()
            inner.legal = if (capped) tree else null
            val o = Json.parseToJsonElement(inner.load(saveJson)).jsonObject
            return JsonObject(o + ("state" to more(o.getValue("state")))).toString()
        }

        override suspend fun state(gameId: String): String = more(Json.parseToJsonElement(inner.state(gameId))).toString()
    }

    private fun ComposeUiTest.open(scenario: String, engine: CoreEngine = ScenarioFakeEngine()): Pair<GameStateHolder, CoroutineScope> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = GameStateHolder(GameRepository(engine), scope).apply { pickGuardMs = 0 }
        game.load(Scenarios.save(scenario))
        setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        fitWholeMap()
        settle(game)
        return game to scope
    }

    private fun ComposeUiTest.settle(game: GameStateHolder) {
        waitUntil(timeoutMillis = 10_000) { game.state.value is GameUiState.Ready && game.orders.value.entry != null && !game.orders.value.busy }
        waitForIdle()
        waitUntil(timeoutMillis = 10_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitForIdle()
    }

    private fun ComposeUiTest.load(game: GameStateHolder, scenario: String) {
        game.load(Scenarios.save(scenario))
        waitUntil(timeoutMillis = 10_000) { (game.state.value as? GameUiState.Ready)?.game?.phase == Scenarios.tree(scenario).phase && game.orders.value.entry?.tree?.nation == Scenarios.tree(scenario).nation }
        settle(game)
    }

    private fun ComposeUiTest.has(tag: String) = onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.text(tag: String): String =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString(" ").orEmpty()

    private fun ComposeUiTest.lineText() = text("$BUILD_COUNT_TAG-text")

    /** X and Y read from the state the screen shows, Z from its tree: the line must say these. */
    private fun numbers(game: GameStateHolder): Triple<Int, Int, Int> {
        val s = (game.state.value as GameUiState.Ready).game
        val tree = game.orders.value.entry!!.tree
        return Triple(s.supplyCenters.count { it.value == s.human }, s.units.count { it.nation == s.human }, if (tree.mustDisband > 0) tree.mustDisband else tree.maxOrders)
    }

    private fun check(game: GameStateHolder, x: Int, y: Int, z: Int) {
        assertEquals(Triple(x, y, z), numbers(game), "the fixture's state and tree")
    }

    @Test
    fun theLineSaysTheNumbersOfTwoBuildStatesEn() = runAt(locale = "en") {
        val (game, scope) = open("f-build")
        check(game, 6, 4, 2)
        assertEquals("Centres 6, units 4: you can build 2", lineText())
        load(game, "f-build-a")
        check(game, 4, 3, 1)
        assertEquals("Centres 4, units 3: you can build 1", lineText())
        scope.cancel()
    }

    @Test
    fun theLineSaysTheNumbersOfTwoBuildStatesRu() = runAt(locale = "ru") {
        val (game, scope) = open("f-build")
        assertEquals("Центров 6, войск 4: можно построить 2", lineText())
        load(game, "f-build-a")
        assertEquals("Центров 4, войск 3: можно построить 1", lineText())
        scope.cancel()
    }

    @Test
    fun aDisbandPhaseSaysHowManyUnitsToDisband() {
        for ((locale, want) in listOf("en" to "Centres 2, units 4: disband 2", "ru" to "Центров 2, войск 4: распустить 2")) runAt(locale = locale) {
            val (game, scope) = open("f-disband")
            check(game, 2, 4, 2)
            assertEquals(want, lineText())
            scope.cancel()
        }
    }

    @Test
    fun theFreeHomeCentresAreNamedWhenTheyCapTheBuilds() {
        for ((locale, want) in listOf(
            "en" to "Centres 9, units 4: you can build 4 (free home centres: 4)",
            "ru" to "Центров 9, войск 4: можно построить 4 (свободных домашних центров: 4)",
        )) runAt(locale = locale) {
            val (game, scope) = open("f-build", CappedEngine())
            check(game, 9, 4, 4)
            assertEquals(want, lineText())
            scope.cancel()
        }
    }

    /** The line gives its place to the order entry and the full-limit hint, and comes back after. */
    @Test
    fun theLineGivesWayToTheEntryAndTheLimitHint() = runAt(locale = "en") {
        val (game, scope) = open("f-build")
        assertTrue(has(BUILD_COUNT_TAG))
        tapMapNode("province:mos")
        assertFalse(has(BUILD_COUNT_TAG), "the line stays beside an open entry")
        assertTrue(has("prompt-pill"))
        onNodeWithTag("order-type:Build").performClick(); waitForIdle()
        onNodeWithTag("choice:Army").performClick(); waitForIdle()
        assertTrue(has(BUILD_COUNT_TAG), "no line after the build")
        assertEquals("Centres 6, units 4: you can build 2", lineText())
        // A second build reaches the limit; a tap on the last free centre shows the hint instead.
        tapMapNode("province:sev"); onNodeWithTag("order-type:Build").performClick(); waitForIdle()
        onNodeWithTag("choice:Army").performClick(); waitForIdle()
        tapMapNode("province:war")
        assertTrue(has(HINT_PILL_TAG), "no full-limit hint")
        assertFalse(has(BUILD_COUNT_TAG), "the line and the hint both show")
        tapMapNode("province:war")
        assertTrue(has(BUILD_COUNT_TAG), "no line after the hint cleared")
        scope.cancel()
    }

    /** Hiding the HUD with nothing selected clears the map's bottom edge; showing it brings the line back. */
    @Test
    fun theHiddenHudTakesTheLineAway() = runAt(locale = "en") {
        val (_, scope) = open("f-build")
        assertTrue(has(BUILD_COUNT_TAG))
        onNodeWithTag("btn:hide-hud").performClick(); waitForIdle()
        assertTrue(has("btn:show-hud"), "the HUD did not hide")
        assertFalse(has(BUILD_COUNT_TAG), "the line stays over the map with the HUD hidden")
        onNodeWithTag("btn:show-hud").performClick(); waitForIdle()
        assertTrue(has(BUILD_COUNT_TAG), "no line after the HUD came back")
        scope.cancel()
    }

    private fun ComposeUiTest.bounds(tag: String): Rect = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun overlaps(a: Rect, b: Rect) = a.left < b.right - 0.5f && b.left < a.right - 0.5f && a.top < b.bottom - 0.5f && b.top < a.bottom - 0.5f

    /** The line's text is laid out in full (no ellipsis, no height overflow) and the line is inside the screen, clear of the HUD controls. */
    private fun ComposeUiTest.assertFits(label: String, log: StringBuilder) {
        val node = onNodeWithTag("$BUILD_COUNT_TAG-text", useUnmergedTree = true).fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        val layout = results.single()
        val text = layout.layoutInput.text.text
        val end = layout.getLineEnd(layout.lineCount - 1, visibleEnd = true)
        val linesFit = (0 until layout.lineCount).all { layout.getLineLeft(it) >= -1f && layout.getLineRight(it) <= layout.size.width + 1f }
        val line = bounds(BUILD_COUNT_TAG)
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        log.append("$label '$text' lines=${layout.lineCount} end=$end/${text.length} line=$line\n")
        assertTrue(!layout.didOverflowHeight && linesFit, "$label: '$text' overflows")
        assertEquals(text.length, end, "$label: '$text' is cut")
        assertTrue(abs(node.boundsInRoot.height - node.size.height) <= 1f && abs(node.boundsInRoot.width - node.size.width) <= 1f, "$label: text clipped ${node.boundsInRoot} vs ${node.size}")
        assertTrue(line.left >= root.left - 0.5f && line.right <= root.right + 0.5f && line.bottom <= root.bottom + 0.5f, "$label: line $line leaves the screen $root")
        for (control in listOf("top-bar", "rail", "unit-column", "btn:ready", "btn:hide-hud", "btn:menu")) {
            if (!has(control)) continue
            val b = bounds(control)
            assertFalse(overlaps(line, b), "$label: line $line covers $control $b")
        }
    }

    private fun ComposeUiTest.shot(name: String) {
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, "$name.png"))
    }

    @Test
    fun theLineFitsAtEveryFontScale() {
        val log = StringBuilder()
        for (screen in listOf(TestScreen.EMULATOR, TestScreen.PHONE, TestScreen.SMALL, TestScreen.OPPO_SAFE)) for (font in listOf(1f, 1.3f, 2f)) for (locale in listOf("en", "ru")) {
            runAt(screen, locale, fontScale = font) {
                val label = "${screen.name.lowercase()}-$locale-$font"
                val (game, scope) = open("f-build", CappedEngine())
                assertFits("$label capped", log)
                shot("build-count-$label-capped")
                load(game, "f-disband")
                assertFits("$label disband", log)
                shot("build-count-$label-disband")
                scope.cancel()
            }
        }
        println(log)
    }
}
