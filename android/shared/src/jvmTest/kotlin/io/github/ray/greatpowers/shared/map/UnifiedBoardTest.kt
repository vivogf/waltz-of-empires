package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UnifiedBoardTest {
    @Test
    fun veyrnelHasTheExpectedAnchorsAndTiles() {
        val model = ShippedMap.modelOf("veyrnel")
        val veyrnel = model.json
        assertEquals(68, veyrnel.provinces.size)
        assertEquals(veyrnel.provinces.map { it.id }.toSet(), veyrnel.anchors.unit.keys)
        assertEquals(veyrnel.anchors.unit.keys, veyrnel.anchors.dislodged.keys)
        assertEquals(30, veyrnel.anchors.sc.size)
        for (anchors in listOf(veyrnel.anchors.unit, veyrnel.anchors.dislodged, veyrnel.anchors.sc)) {
            for ((id, point) in anchors) assertEquals(id, model.provinceAt(Offset(point[0], point[1])), id)
        }
        assertEquals("Ravilo", veyrnel.provinces.single { it.id == "and" }.name)
        assertEquals(setOf("Seymora", "Avelmar", "Nelvaris", "Tulmara", "Orsent", "Tavrenia"), veyrnel.powers.keys)
        val tiles = veyrnel.tiles.flatMap { (style, set) ->
            set.levels.flatMapIndexed { level, grid ->
                TileWindow(style, level, 0, 0, grid.cols - 1, grid.rows - 1).keys()
            }
        }
        assertEquals(87, tiles.size)
        for (tile in tiles) {
            val resources = ShippedMap.dir.parentFile.parentFile
            val path = TilePlanner.tilePath("veyrnel", tile)
            val own = File(resources, path)
            assertTrue(own.isFile, path)
        }
    }
}
