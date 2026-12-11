package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapTargetsKey
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.fitWholeMap
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.testing.tapMapNode
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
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
 * VAL-UI-012(b): the target highlight pulses during a pick and stops after it. The test clock is
 * stopped before the targets appear, so the endless pulse runs only on the frames the test steps.
 */
@OptIn(ExperimentalTestApi::class)
class TargetPulseTest {
    private val frameMs = 150L
    private val frames = 10 // 10 × 150 ms = 1.5 s

    /** Pixel signature of [rect] (root pixels) in [image]: alpha-weighted channel sum. */
    private fun signature(image: ImageBitmap, rect: Rect): Long {
        val px = image.toPixelMap()
        var sum = 0L
        for (y in rect.top.roundToInt() until rect.bottom.roundToInt().coerceAtMost(image.height)) {
            for (x in rect.left.roundToInt() until rect.right.roundToInt().coerceAtMost(image.width)) {
                val c = px[x, y]
                sum += ((c.red + c.green + c.blue) * c.alpha * 1000).roundToInt()
            }
        }
        return sum
    }

    private fun ComposeUiTest.sampleFrames(rect: Rect): List<Long> = (0 until frames).map {
        mainClock.advanceTimeBy(frameMs)
        signature(onRoot().captureToImage(), rect)
    }

    /** Hash of every pixel on screen, one per stepped frame: any drawn pulse changes it. */
    private fun ComposeUiTest.sampleScreen(): List<Int> = (0 until frames).map {
        mainClock.advanceTimeBy(frameMs)
        onRoot().captureToImage().toPixelMap().buffer.contentHashCode()
    }

    @Test
    fun moveTargetsPulseDuringThePickAndStopAfterIt() = runAt {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = GameStateHolder(GameRepository(ScenarioFakeEngine()), scope, { 0L }, settings = MemoryAppSettings(false))
            .apply { pickGuardMs = 0 }
        game.newGame(newGameConfig("England", "normal", seed = 1))
        setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        fitWholeMap()
        waitUntil(timeoutMillis = 10_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null }
        tapMapNode("unit:lon")
        waitUntilAtLeastOneExists(hasTestTag("order-type:Move"), 5_000)

        mainClock.autoAdvance = false
        try {
            onNodeWithTag("order-type:Move").performSemanticsAction(SemanticsActions.OnClick)
            mainClock.advanceTimeByFrame()
            assertEquals(setOf("eng", "nth", "wal", "yor"), onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTargetsKey])
            val dot = onNodeWithTag("target:nth", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val during = sampleFrames(dot)
            println("VAL-UI-012(b) target:nth dot $dot, signatures every $frameMs ms during the pick: $during")
            assertTrue(during.toSet().size >= 2, "the dot did not change over 1.5 s: $during")
            // The whole-screen hash sees the pulse, so it is a fair probe once the dots are gone.
            val screenDuring = sampleScreen()
            assertTrue(screenDuring.toSet().size >= 2, "the screen did not change during the pick: $screenDuring")

            onNodeWithTag("target:nth", useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
            // Let the pill and the order arrow settle before sampling the stopped highlight.
            mainClock.advanceTimeBy(600)
            assertEquals(listOf("lon", "Move", "nth"), game.orders.value.orders["lon"])
            assertTrue(onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTargetsKey].isEmpty(), "targets left after the pick")
            // The old dot spot is empty now, so check what is still drawn: the London unit,
            // the order arrow to the North Sea, the pill and the HUD over the whole screen.
            assertTrue(game.orders.value.lastOrder != null, "no order pill source after the pick")
            val after = sampleScreen()
            println("VAL-UI-012(b) whole-screen hashes after the pick: $after")
            assertEquals(1, after.toSet().size, "the screen still changes after the pick: $after")
        } finally {
            mainClock.autoAdvance = true
            scope.cancel()
        }
    }
}
