package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.ResultMark
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class HoldCutLeaderTest {
    private val model = ShippedMap.modelOf("wwii")

    private fun scene(supporter: String, attacker: String, attackerType: String) = ResultsLayer(
        listOf(
            UnitDto("ber", "Germany", "Army"), UnitDto(supporter, "Germany", "Army"),
            UnitDto(attacker, "France", attackerType),
        ), emptyList(), emptyMap(),
        listOf(
            ResultMark(listOf(supporter, "Support", "ber", "ber"), "Germany", "supportCut", own = false),
            ResultMark(listOf(attacker, "Move", supporter), "France", "bounce", own = false),
        ), emptyList(),
    )

    @Test fun theCrowdedCutNeedsALeaderOnlyAtFitZoom() {
        val fit = MapViewport.fitScale(model.width, model.height, 1280f, 600f)
        val attacks = listOf("ros" to "ste", "ste" to "ros")
        for ((supporter, attacker) in attacks) {
            for (attackerType in listOf("Army", "Fleet")) {
                val layer = scene(supporter, attacker, attackerType)
                for (zoom in listOf(1f, 2f, MapViewport.MAX_ZOOM, MapViewport.MAX_MANUAL_ZOOM)) {
                    val token = tokenContentPx(PieceSizes.TOKEN_DP * 2f, zoom)
                    val width = RESULT_LINE_WIDTH.value * 2f / zoom
                    val shapes = planResults(model, layer, fit, token, width)
                    val (support, move) = shapes
                    val cross = assertNotNull(support.cross, "$supporter ← $attacker at $zoom")
                    assertEquals(ResultKind.SupportHold, support.kind)
                    assertEquals(null, support.head)
                    assertEquals(null, support.join)
                    if (zoom == 1f) {
                        val ring = assertNotNull(support.held)
                        val rim = assertNotNull(support.holdCutRim)
                        assertTrue(abs((rim - ring).getDistance() - token * HOLD_RING_RADIUS) < 0.05f)
                        assertTrue((rim - cross).getDistance() <= width * 1.25f + 0.05f)
                        assertEquals(0, pickResult(model, layer, shapes, emptyList(), cross, fit, token, 35f, width))
                        val leader = (rim + cross) / 2f
                        assertEquals(0, pickResult(model, layer, shapes, emptyList(), leader, fit, token, 35f, width))
                        val rounded = Offset(cross.x.roundToInt().toFloat(), cross.y.roundToInt().toFloat())
                        assertEquals(0, pickResult(model, layer, shapes, emptyList(), rounded, fit, token, 35f, width))
                        val tip = assertNotNull(move.head).tip
                        assertEquals(1, pickResult(model, layer, shapes, emptyList(), tip, fit, token, 35f, width))
                    } else assertEquals(null, support.holdCutRim)
                }
            }
        }
    }

    @Test fun thePaintedCutCrossAndAttackTipSelectTheirOwnOrders() = runAt(TestScreen.SHORT) {
        val layer = scene("ros", "ste", "Army")
        val state = StateDto(
            "audit", "wwii", 0L, "", PhaseDto(1939, "Spring", "Movement"),
            layer.units, emptyList(), emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyMap(), "", false, false,
        )
        val viewport = MapViewport(model.width, model.height)
        val picks = mutableListOf<Int?>()
        setContent {
            MapView(model, state, Modifier.fillMaxSize(), viewport = viewport, results = layer, onResultTap = { picks += it })
        }
        val map = onNodeWithTag(MAP_TAG)
        waitUntil(timeoutMillis = 20_000) { map.fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitForIdle()
        val view = viewport.current()
        assertEquals(1f, view.zoom)
        val shapes = plannedResults(model, layer, view.fitScale, 1f, PieceSizes.TOKEN_DP * 2f, RESULT_LINE_WIDTH.value * 2f, "")
        val cross = assertNotNull(shapes[0].cross)
        val tip = assertNotNull(shapes[1].head).tip
        val offset = Offset(view.offsetX, view.offsetY)
        val at = cross + offset
        val attackCross = assertNotNull(shapes[1].cross)
        map.performTouchInput { click(at) }
        waitForIdle()
        map.performTouchInput { click(tip + offset) }
        waitForIdle()
        map.performTouchInput { click(attackCross + offset) }
        waitForIdle()
        assertEquals(listOf<Int?>(0, 1, 1), picks)
    }
}
