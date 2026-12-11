package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.geometry.Offset
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.newGameConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * Renders the Game screen with the order panel at the emulator-5580 landscape safe area
 * (866 × 363 dp, density 2.75; one phone 1600 × 720 px in Russian) and writes PNGs to `build/order-screens/` for visual
 * review on the desktop renderer: Move targets of London, a convoy pick, and the VAL-ORD-032
 * orders before and after deleting the London row. Device screenshots come from the
 * instrumented tests.
 */
@OptIn(ExperimentalTestApi::class)
class OrderScreensRenderTest {
    private val out = File("build/order-screens").apply { mkdirs() }

    private fun ComposeUiTest.open(scenario: String): CoroutineScope {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = GameStateHolder(GameRepository(ScenarioFakeEngine()), scope).apply { pickGuardMs = 0 }
        if (scenario == "f-start") game.newGame(newGameConfig("England", "normal", seed = 1)) else game.load(Scenarios.save(scenario))
        setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        waitUntil(timeoutMillis = 10_000) { game.orders.value.entry != null }
        settle()
        return scope
    }

    private fun ComposeUiTest.settle() {
        waitForIdle()
        waitUntil(timeoutMillis = 10_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitForIdle()
    }

    private fun ComposeUiTest.shot(name: String) {
        settle()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, "$name.png"))
    }

    private fun ComposeUiTest.tap(tag: String) {
        onNodeWithTag(tag).performTouchInput { click() }
        waitForIdle()
    }

    private fun ComposeUiTest.click(tag: String) {
        val n = onNodeWithTag(tag)
        runCatching { n.performScrollTo() }
        n.performClick()
        waitForIdle()
    }

    @Test
    fun renderMoveTargetsAndOrders() = runAt(TestScreen.EMULATOR) {
        val scope = open("f-start")
        tap("unit:lon"); click("order-type:Move")
        shot("lon-move-targets")
        click("target:nth")
        tap("unit:edi"); click("order-type:Support"); click("target:lon"); click("target:nth")
        tap("unit:lvp"); click("order-type:Hold")
        shot("ord-032-orders")
        // Zoom 3× around London to look at the marks closely.
        val lon = onNodeWithTag("unit:lon").fetchSemanticsNode().boundsInRoot.center
        val map = onNodeWithTag(MAP_TAG).fetchSemanticsNode().boundsInRoot
        val c = lon - map.topLeft
        onNodeWithTag(MAP_TAG).performTouchInput {
            pinch(c - Offset(40f, 0f), c - Offset(120f, 0f), c + Offset(40f, 0f), c + Offset(120f, 0f), 400)
        }
        shot("ord-032-orders-3x")
        click("orders-handle")
        shot("orders-sheet")
        click("order-delete:lon")
        click("orders-handle")
        shot("ord-032-deleted")
        scope.cancel()
    }

    @Test
    fun renderConvoyPick() = runAt(TestScreen.EMULATOR) {
        val scope = open("f-convoy")
        tap("unit:nth"); click("order-type:Convoy"); click("target:yor")
        shot("convoy-second-pick")
        scope.cancel()
    }

    @Test
    fun renderPhoneRussianConvoyedMove() = runAt(TestScreen.PHONE, "ru") {
        val scope = open("f-convoy")
        tap("unit:yor"); click("order-type:Move")
        shot("phone-ru-yor-move")
        scope.cancel()
    }
}
