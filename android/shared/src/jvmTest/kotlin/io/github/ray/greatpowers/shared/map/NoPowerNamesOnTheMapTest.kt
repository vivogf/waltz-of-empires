package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * No power name is drawn on the map (owner decision 2026-11-30): on all 11 maps, at 1× and 2×,
 * the opening board with no orders entered, and the same board under the turn
 * results layer, look the same in Russian and in English. Province names show only from 3.4× on,
 * so nothing else on the map has text in these views. The tutorial is not opened here; it draws
 * the map through the same [MapView].
 */
@OptIn(ExperimentalTestApi::class)
class NoPowerNamesOnTheMapTest {
    private val dir = File("src/commonMain/composeResources")
    private val maps = File(dir, "files/maps").listFiles()!!.filter { File(it, "map.json").exists() }.map { it.name }.sorted()
    private val blankTiles: suspend (TileKey) -> ImageBitmap = { ImageBitmap(512, 512) }

    private fun model(mapId: String) = MapModel(MapJsonCodec.decode(File(dir, "files/maps/$mapId/map.json").readText()), mapId)

    /** The opening board: every power controls its home provinces and has an army on each home centre. */
    private fun opening(model: MapModel): StateDto {
        val control = model.json.powers.flatMap { (n, p) -> p.home.map { it to n } }.toMap()
        val units = control.keys.filter { it in model.json.anchors.sc }.mapNotNull { p ->
            val node = p.takeIf { it in model.json.anchors.unit } ?: model.json.anchors.unit.keys.sorted().firstOrNull { it.substringBefore('/') == p }
            node?.let { UnitDto(it, control.getValue(p), "Army") }
        }
        return ShippedMap.start.copy(
            variant = model.mapId, human = model.json.powers.keys.first(), units = units, dislodged = emptyList(),
            supplyCenters = control.filterKeys { it in model.json.anchors.sc }, control = control,
        )
    }

    private fun ComposeUiTest.waitDrawn() {
        waitUntil(timeoutMillis = 30_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitForIdle()
    }

    /** The map's pixels in [locale] at each of [ZOOMS], first with no results, then with the turn results. */
    private fun shots(model: MapModel, state: StateDto, locale: String): List<IntArray> {
        val out = mutableListOf<IntArray>()
        val results = ResultsLayer(state.units, emptyList(), state.supplyCenters, emptyList(), emptySet(), emptyList())
        for (withResults in listOf(false, true)) runAt(TestScreen.PHONE, locale) {
            val vp = MapViewport(model.width, model.height)
            setContent { MapView(model, state, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles, results = results.takeIf { withResults }) }
            waitDrawn()
            for (zoom in ZOOMS) {
                runOnIdle {
                    val c = vp.current().mapToView(model.width / 2f, model.height / 2f)
                    vp.gesture(c, Offset.Zero, zoom / vp.zoom)
                    vp.settle()
                }
                waitDrawn()
                out += onRoot().captureToImage().toPixelMap().buffer.copyOf()
            }
        }
        return out
    }

    @Test
    fun theMapLooksTheSameInRussianAndEnglish() {
        val misses = mutableListOf<String>()
        for (mapId in maps) {
            val model = model(mapId)
            val state = opening(model)
            val en = shots(model, state, "en")
            val ru = shots(model, state, "ru")
            for (i in en.indices) {
                val differ = en[i].indices.count { en[i][it] != ru[i][it] }
                val view = "${if (i < ZOOMS.size) "orders" else "turn results"} at ${ZOOMS[i % ZOOMS.size]}x"
                if (differ > 0) misses += "$mapId $view: $differ pixels differ between ru and en"
            }
        }
        assertEquals(11, maps.size, "maps: $maps")
        assertTrue(misses.isEmpty(), "power names drawn:\n" + misses.joinToString("\n"))
    }

    companion object {
        val ZOOMS = listOf(1f, 2f)
    }
}
