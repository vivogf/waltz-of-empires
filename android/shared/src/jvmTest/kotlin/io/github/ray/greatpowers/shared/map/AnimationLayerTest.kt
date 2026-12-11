package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.anim.TurnTimeline
import io.github.ray.greatpowers.shared.model.MoveDto
import io.github.ray.greatpowers.shared.model.PhaseReportDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class AnimationLayerTest {
    @Test
    fun clockTicksDoNotRedrawStaticMapSiblings() = runComposeUiTest {
        val model = ShippedMap.model
        val viewport = MapViewport(model.width, model.height).apply { resize(600f, 400f) }
        val report = PhaseReportDto(
            phase = ShippedMap.start.phase,
            moves = listOf(MoveDto("lvp", "wal", "England", "Army")),
            orders = emptyList(), bounces = emptyList(), dislodged = emptyList(),
            retreats = emptyList(), disbanded = emptyList(), built = emptyList(),
            scChanges = emptyList(), botThinkMs = emptyMap(),
        )
        val timeline = TurnTimeline(listOf(report), ShippedMap.start.units, emptyList(), model::unitAnchor, model::unitAnchor)
        val time = mutableIntStateOf(0)
        var staticDraws = 0
        var animationDraws = 0
        setContent {
            Box(Modifier.size(600.dp, 400.dp)) {
                Canvas(Modifier.fillMaxSize()) { staticDraws++; drawRect(Color.White) }
                TurnPieces(model, timeline, { animationDraws++; time.intValue }, viewport, Modifier.fillMaxSize())
            }
        }
        waitForIdle()
        val baseline = staticDraws
        val before = animationDraws
        repeat(3) { i ->
            runOnIdle { time.intValue = (i + 1) * 100 }
            waitForIdle()
        }
        assertTrue(animationDraws > before, "animation actually redrew")
        assertEquals(baseline, staticDraws, "clock ticks must not re-record the static map")
    }
}
