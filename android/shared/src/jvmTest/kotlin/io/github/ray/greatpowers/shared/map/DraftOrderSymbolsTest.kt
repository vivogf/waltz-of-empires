package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.ray.greatpowers.shared.model.DislodgedDto
import io.github.ray.greatpowers.shared.model.UnitDto
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Isolate the actual entry layer on black. Map paper or a different origin must not pass as a sign. */
@OptIn(ExperimentalTestApi::class)
class DraftOrderSymbolsTest {
    private val model = ShippedMap.model

    @Test fun convoyCarriesAPaperAnchorWithDarkInk() {
        val units = listOf(UnitDto("lon", "England", "Army"), UnitDto("eng", "England", "Fleet"))
        val orders = listOf(listOf("lon", "MoveViaConvoy", "bel"), listOf("eng", "Convoy", "lon", "bel"))
        val (paper, ink) = paint(orders, units)
        assertTrue(paper >= 120, "light anchor disk has only $paper pixels")
        assertTrue(ink >= 45, "dark anchor has only $ink pixels")
    }

    @Test fun theRetreatChevronHasALightOutlineOnBothSides() {
        val displaced = listOf(DislodgedDto("mos", "Austria", "Army", "war"))
        paint(listOf(listOf("mos", "Move", "ukr")), emptyList(), displaced)
    }

    private fun paint(
        orders: List<List<String>>, units: List<UnitDto>, displaced: List<DislodgedDto> = emptyList(),
    ): Pair<Int, Int> {
        val from = orders.first().first()
        val to = orders.first()[2]
        val a = assertNotNull(model.unitAnchor(from))
        val b = assertNotNull(model.unitAnchor(to))
        val middle = (a + b) / 2f
        val viewport = MapViewport(model.width, model.height)
        viewport.resize(1280f, 600f)
        val scale = viewport.fitScale * 3f
        viewport.moveTo(3f, 640f - middle.x * scale, 300f - middle.y * scale, margin = 0f)
        viewport.settle()
        val view = viewport.current()
        var pink = 0
        var paper = 0
        var left = 0
        var right = 0
        val axis = b * viewport.fitScale - (dislodgedCenter(model, from, viewport.fitScale,
            tokenContentPx(PieceSizes.TOKEN_DP * 2f, view.zoom)) ?: (a * viewport.fitScale))
        val end = b * (view.fitScale * view.zoom) + Offset(view.offsetX, view.offsetY)
        var ink = 0
        val plan = DraftOrderPlan(model, orders, displaced.mapTo(HashSet()) { it.province }, units, displaced)
        runSkikoComposeUiTest(Size(1280f, 600f), Density(2f)) {
            setContent {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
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
            for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
                val c = pixels[x, y]
                when {
                    c.red > 0.85f && c.green > 0.80f && c.blue > 0.67f -> {
                        paper++
                        if ((x - end.x) * axis.y > (y - end.y) * axis.x) left++ else right++
                    }
                    c.toArgb() == MapInk.toArgb() -> ink++
                    c.toArgb() == ResultColors.Retreat.toArgb() -> pink++
                }
            }
            if (displaced.isNotEmpty()) {
                assertTrue(left >= 6 && right >= 6, "chevron rim missing on one side ($left, $right)")
                assertTrue(pink > 100, "retreat arrow missing its pink shaft ($pink pixels)")
            } else assertTrue(pink == 0, "a regular convoy uses reserved pink")
        }
        return paper to ink
    }
}
