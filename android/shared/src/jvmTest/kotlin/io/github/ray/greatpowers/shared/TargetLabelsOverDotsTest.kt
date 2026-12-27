package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.map.PieceReach
import io.github.ray.greatpowers.shared.map.endNamePill
import io.github.ray.greatpowers.shared.map.targetNameObstacles
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.testing.tapMapNode
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.newGameConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A Move target's name label is never under another target's dot. The store screenshot of
 * London's Move targets (emulator-5582, 2026-12-15) showed Yorkshire's gold ring drawn over the
 * end of the "Wales" label: each target drew its dot and its label together, so a later target's
 * dot covered an earlier target's label. Now every dot is drawn first and every label after them.
 * Checked in paint order (every `target-label:` node after every `target:` node) and in pixels
 * (no ring gold inside any label), on the store screenshot's scene: England, seed 1, London Move.
 */
@OptIn(ExperimentalTestApi::class)
class TargetLabelsOverDotsTest {
    @Test fun nameClearsFourNearbyTargetsWhenTheNextRowIsFree() {
        val at = Offset(100f, 100f)
        val dots = listOf(at, Offset(126f, 85f), Offset(74f, 85f), Offset(126f, 115f), Offset(74f, 115f))
        val obstacles = targetNameObstacles(dots, 26f, emptyList(), 1f)
        val label = endNamePill(
            at, Size(80f, 22f), true, 26f, PieceReach(0.5f, 0.5f, 0.5f, 0.5f),
            obstacles, 4f, screen = Rect(0f, 0f, 300f, 300f), preferClearPieces = true,
        )
        assertTrue(obstacles.pieces.none { it.overlaps(label) }, "A target lies under $label")
        assertEquals(Rect(60f, 35f, 140f, 57f), label, "First clear farther row above the dot")
    }

    @Test fun denseSceneKeepsOriginalFallbackWhenNoSideIsClear() {
        val at = Offset(100f, 100f)
        // The five-dot scene plus a dot in every farther side: no side is clear.
        val dots = listOf(
            at, Offset(126f, 85f), Offset(74f, 85f), Offset(126f, 115f), Offset(74f, 115f),
            Offset(100f, 46f), Offset(100f, 154f), Offset(183f, 100f), Offset(40f, 100f),
            Offset(157f, 46f), Offset(43f, 46f), Offset(157f, 154f), Offset(43f, 154f),
            Offset(183f, 72f), Offset(40f, 72f), Offset(183f, 128f), Offset(40f, 128f),
        )
        val obstacles = targetNameObstacles(dots, 26f, emptyList(), 1f)
        val label = endNamePill(
            at, Size(80f, 22f), true, 26f, PieceReach(0.5f, 0.5f, 0.5f, 0.5f),
            obstacles, 4f, screen = Rect(0f, 0f, 300f, 300f), preferClearPieces = true,
        )
        assertEquals(Rect(60f, 61f, 140f, 83f), label, "Use the nearest row when all the other rows are occupied")
    }

    private fun ComposeUiTest.openLondonMove(): CoroutineScope {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = GameStateHolder(GameRepository(ScenarioFakeEngine()), scope).apply { pickGuardMs = 0 }
        game.newGame(newGameConfig("England", "normal", seed = 1))
        setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        waitUntil(timeoutMillis = 10_000) { game.orders.value.entry != null }
        tapMapNode("unit:lon")
        waitUntilAtLeastOneExists(hasTestTag("order-type:Move"), 5_000)
        onNodeWithTag("order-type:Move").performClick()
        waitForIdle()
        waitUntil(timeoutMillis = 10_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitForIdle()
        return scope
    }

    /** Tags of [node] and its descendants in paint order: a parent before its children, children in order. */
    private fun paintOrder(node: SemanticsNode): List<String> =
        listOfNotNull(node.config.getOrNull(SemanticsProperties.TestTag)) + node.children.flatMap { paintOrder(it) }

    /** True for the gold of a target ring (TargetColor F2CF63 and its translucent fill over the map). */
    private fun gold(rgb: Int): Boolean {
        val r = rgb shr 16 and 0xFF
        val g = rgb shr 8 and 0xFF
        val b = rgb and 0xFF
        return r > 170 && g > 140 && b < 140 && r - b > 80
    }

    private fun check(screen: TestScreen, locale: String) = runAt(screen, locale) {
        val scope = openLondonMove()
        val tags = paintOrder(onRoot(useUnmergedTree = true).fetchSemanticsNode())
        val dots = tags.withIndex().filter { it.value.startsWith("target:") }
        val labels = tags.withIndex().filter { it.value.startsWith("target-label:") }
        assertEquals(
            dots.map { it.value.removePrefix("target:") }.toSet(),
            labels.map { it.value.removePrefix("target-label:") }.toSet(),
            "$screen $locale: every target has one label",
        )
        val lastDot = dots.maxOf { it.index }
        val early = labels.filter { it.index < lastDot }.map { it.value }
        assertEquals(emptyList(), early, "$screen $locale: labels drawn before a target dot")

        // No ring gold inside a label: the inner part of the pill, without its round ends.
        val image = onRoot().captureToImage().toAwtImage()
        val bad = mutableListOf<String>()
        for (l in labels) {
            val b: Rect = onNodeWithTag(l.value, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val inset = b.height / 2f
            var n = 0
            for (y in (b.top + 3).roundToInt() until (b.bottom - 3).roundToInt()) {
                for (x in (b.left + inset).roundToInt() until (b.right - inset).roundToInt()) {
                    if (x in 0 until image.width && y in 0 until image.height && gold(image.getRGB(x, y))) n++
                }
            }
            if (n > 0) bad += "${l.value}: $n gold px"
        }
        assertTrue(bad.isEmpty(), "$screen $locale: ring gold inside labels: $bad")
        scope.cancel()
    }

    @Test fun emulatorEnglish() = check(TestScreen.EMULATOR, "en")

    @Test fun emulatorRussian() = check(TestScreen.EMULATOR, "ru")

    @Test fun phoneRussian() = check(TestScreen.PHONE, "ru")
}
