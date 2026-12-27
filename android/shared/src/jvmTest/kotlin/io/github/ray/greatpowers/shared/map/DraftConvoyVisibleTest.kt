package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.ray.greatpowers.shared.model.UnitDto
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DraftConvoyVisibleTest {
    @Test fun enteringTheConvoyShowsItsAnchorBesideTheFocusedFleet() {
        val model = ShippedMap.modelOf("southamerica4")
        val nation = model.json.powers.keys.first()
        val fleets = listOf("gpa", "gse", "spa", "sse")
        val units = listOf(UnitDto("med", nation, "Army")) + fleets.map { UnitDto(it, nation, "Fleet") }
        val orders = listOf(listOf("med", "MoveViaConvoy", "tfu")) +
            fleets.map { listOf(it, "Convoy", "med", "tfu") }
        val fleet = checkNotNull(model.unitAnchor("gpa"))
        val viewport = MapViewport(model.width, model.height)
        viewport.resize(1280f, 600f)
        val zoom = 2f
        val scale = viewport.fitScale * zoom
        viewport.moveTo(zoom, 640f - fleet.x * scale, 300f - fleet.y * scale, margin = 0f)
        viewport.settle()
        val view = viewport.current()
        val at = view.mapToView(fleet.x, fleet.y)
        val plan = DraftOrderPlan(model, orders, units = units)
        runSkikoComposeUiTest(Size(1280f, 600f), Density(2f)) {
            setContent {
                Box(Modifier.fillMaxSize().clipToBounds().background(Color.Black)) {
                    plan.OrderMarks(viewport, Modifier.fillMaxSize().graphicsLayer {
                        translationX = view.offsetX
                        translationY = view.offsetY
                        scaleX = view.zoom
                        scaleY = view.zoom
                        transformOrigin = TransformOrigin(0f, 0f)
                    })
                }
            }
            val pixels = onRoot().captureToImage().toPixelMap()
            val x = at.x.roundToInt()
            val y = at.y.roundToInt()
            var paper = 0
            for (dy in -78..78) for (dx in -78..78) {
                if (dx * dx + dy * dy > 78 * 78) continue
                if (x + dx !in 0..<pixels.width || y + dy !in 0..<pixels.height) continue
                val ink = pixels[x + dx, y + dy]
                if (ink.red > 0.85f && ink.green > 0.80f && ink.blue > 0.67f) paper++
            }
            assertTrue(paper >= 60, "the focused fleet has only $paper paper pixels in its anchor area at 2×")
        }
    }
}
