package io.github.ray.greatpowers.shared

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapView
import io.github.ray.greatpowers.shared.map.MapViewport
import io.github.ray.greatpowers.shared.map.ShippedMap
import io.github.ray.greatpowers.shared.map.targetDotCenter
import io.github.ray.greatpowers.shared.orders.OrderSession
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.CameraRequest
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.HudRects
import io.github.ray.greatpowers.shared.ui.LocalHudRects
import io.github.ray.greatpowers.shared.ui.LocalMapCovers
import io.github.ray.greatpowers.shared.ui.MapCovers
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.SelectionCamera
import io.github.ray.greatpowers.shared.ui.coversMap
import io.github.ray.greatpowers.shared.ui.hudRect
import io.github.ray.greatpowers.shared.ui.newGameConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PickTargetCameraTest {
    @Test
    fun aNewClockCoverMovesThePickOnceAndTheDotReceivesARealTap() = runAt(TestScreen.PHONE) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val game = GameStateHolder(GameRepository(ScenarioFakeEngine()), scope, { 0L }, settings = MemoryAppSettings(false))
                .apply { pickGuardMs = 0 }
            game.newGame(newGameConfig("England", "normal", seed = 1))
            waitUntil(timeoutMillis = 5_000) { game.state.value is GameUiState.Ready && game.orders.value.entry != null }
            val state = (game.state.value as GameUiState.Ready).game
            runOnUiThread {
                game.select("lon")
                game.chooseType("Move")
            }
            val orders = game.orders.value
            val labels = orders.targets.associateWith { it }
            val target = "nth"
            assertTrue(target in labels)
            val request = CameraRequest("lon", OrderSession.framingSet(orders)!!)
            val model = ShippedMap.model
            val viewport = MapViewport(model.width, model.height, table = true)
            val hud = HudRects()
            val covers = MapCovers()
            var cover by mutableStateOf<Offset?>(null)
            var countdown by mutableStateOf("00:58")
            var clockTaps = 0
            setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalHudRects provides hud, LocalMapCovers provides covers) {
                        Box(Modifier.fillMaxSize()) {
                            MapView(
                                model, state, Modifier.fillMaxSize(), viewport = viewport, targetDots = labels,
                                onTarget = { node, _ -> game.pick(node) },
                            )
                            SelectionCamera(model, state, viewport, request, instant = true, targetNodes = labels.keys)
                            cover?.let { origin ->
                                Box(Modifier.offset { IntOffset(origin.x.roundToInt(), origin.y.roundToInt()) }
                                    .size(42.dp, 20.dp).hudRect("top-action").coversMap().clickable { clockTaps++ }) {
                                    Text(countdown)
                                }
                            }
                        }
                    }
                }
            }
            waitForIdle()
            val before = viewport.current()
            fun dot() = targetDotCenter(model, target, viewport.current())!!
            val underClock = dot()
            runOnUiThread { cover = underClock - Offset(24f, 16f) }
            waitForIdle()
            val after = viewport.current()
            val clock = hud.rects.getValue("top-action")
            assertTrue(clock.contains(underClock))
            assertTrue(!clock.contains(dot()), "the target remains behind the clock")
            assertEquals(before.zoom, after.zoom)

            runOnUiThread { countdown = "00:57" }
            waitForIdle()
            assertEquals(after, viewport.current())
            val at = dot()
            onNodeWithTag(MAP_TAG).performTouchInput { click(at) }
            waitForIdle()
            assertEquals(listOf("lon", "Move", target), game.orders.value.orders["lon"])
            assertEquals(0, clockTaps)
        } finally {
            scope.cancel()
        }
    }
}
