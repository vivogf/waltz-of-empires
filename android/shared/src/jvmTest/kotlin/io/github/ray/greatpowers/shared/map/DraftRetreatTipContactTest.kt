package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.ray.greatpowers.shared.model.DislodgedDto
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.UnitDto
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DraftRetreatTipContactTest {
    @Test fun theParisAndMunichRetreatPaintStartsBesideTheirDislodgedDiscs() {
        val model = ShippedMap.model
        val board = StateDto(
            "retreat-tail", "classical", 0L, "England", PhaseDto(1904, "Fall", "Retreat"),
            listOf(UnitDto("par", "England", "Army"), UnitDto("mun", "Austria", "Army"), UnitDto("bel", "Italy", "Army")),
            listOf(DislodgedDto("par", "Austria", "Army", "bre"), DislodgedDto("mun", "Italy", "Army", "boh"),
                DislodgedDto("bel", "England", "Army", "pic")),
            mapOf("bel" to "England", "par" to "Austria", "mun" to "Italy"),
            mapOf("par" to "England", "mun" to "Austria", "bel" to "Italy"),
            emptyMap(), emptyMap(), emptyMap(), "", false, false,
        )
        val routes = listOf("par" to "bur", "mun" to "ruh", "bel" to "hol")
        runSkikoComposeUiTest(Size(1280f, 720f), Density(2f)) {
            val viewport = MapViewport(model.width, model.height)
            var orders by mutableStateOf(emptyList<List<String>>())
            setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = viewport, orders = orders) }
            val map = onNodeWithTag(MAP_TAG)
            waitUntil(timeoutMillis = 20_000) { viewport.viewWidth > 0 }
            runOnIdle {
                viewport.gesture(Offset(640f, 360f), Offset.Zero, 5f / viewport.zoom)
                viewport.settle()
                val scale = viewport.fitScale * 5f
                viewport.moveTo(5f, 640f - 1270f * scale, 360f - 2290f * scale)
                viewport.settle()
            }
            waitUntil(timeoutMillis = 20_000) { map.fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
            waitForIdle()
            val view = viewport.current()
            val before = map.captureToImage().toPixelMap()
            runOnIdle { orders = routes.map { (from, to) -> listOf(from, "Move", to) } }
            waitForIdle()
            val picture = map.captureToImage()
            val after = picture.toPixelMap()
            System.getenv("SCENES")?.let { dir ->
                ImageIO.write(picture.toAwtImage(), "png", File(dir, "retreat-start-5x.png"))
            }
            val token = tokenContentPx(PieceSizes.TOKEN_DP * 2f, view.zoom)
            val rim = token * (PieceSizes.DISLODGED_RADIUS + PieceSizes.DISLODGED_STROKE / 2f) * view.zoom
            val offset = Offset(view.offsetX, view.offsetY)
            val pink = ResultColors.Retreat
            for ((from, to) in routes.take(2)) {
                val center = checkNotNull(dislodgedCenter(model, from, view.fitScale, token)) * view.zoom + offset
                val destination = checkNotNull(model.unitAnchor(to)) * (view.fitScale * view.zoom) + offset
                val vector = destination - center
                val ray = vector / vector.getDistance()
                val across = Offset(-ray.y, ray.x)
                val contact = (1..4).any { n ->
                    (-1..1).any { side ->
                        val p = center + ray * (rim + n * 0.5f) + across * (side * 0.5f)
                        val x = p.x.roundToInt()
                        val y = p.y.roundToInt()
                        val pixel = after[x,y]
                        before[x,y].toArgb() != pixel.toArgb() &&
                            abs(pixel.red - pink.red) + abs(pixel.green - pink.green) + abs(pixel.blue - pink.blue) < 0.18f
                    }
                }
                val shield = checkNotNull(model.unitAnchor(from)) * (view.fitScale * view.zoom) + offset
                val sx = shield.x.roundToInt()
                val sy = shield.y.roundToInt()
                val unchanged = (-6..6).all { dx ->
                    (-6..6).all { dy -> before[sx+dx,sy+dy].toArgb() == after[sx+dx,sy+dy].toArgb() }
                }
                assertTrue(unchanged, "$from starting shield changed")
                assertTrue(contact, "$from pink shaft does not reach the dislodged disc at 5×")
            }
        }
    }
}
