package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Sengoku8BoardTest {
    @Test
    fun shippedBoardSupportsAllEightClansAndTheirCentres() {
        val board = ShippedMap.modelOf("sengoku8")
        assertEquals(81, board.json.provinces.size)
        assertEquals(8, board.json.powers.size)
        assertTrue(Color.Gray !in board.powerColors.values)
        assertEquals(listOf("ecz", "omi"), board.json.powers.getValue("Asakura").home)
        assertEquals(37, board.json.anchors.sc.size)
        val ids = board.json.provinces.map { it.id }.toSet()
        assertEquals(ids, board.json.anchors.unit.keys)
        assertEquals(ids, board.json.anchors.dislodged.keys)
        for (anchors in listOf(board.json.anchors.unit, board.json.anchors.dislodged, board.json.anchors.sc)) {
            for ((id, xy) in anchors) assertEquals(id, board.provinceAt(Offset(xy[0], xy[1])), id)
        }
    }

    @Test
    fun everyAtlasTileIsShipped() {
        val board = ShippedMap.decode("sengoku8")
        assertEquals(setOf("A", "B"), board.tiles.keys)
        var count = 0
        for ((style, set) in board.tiles) {
            for ((level, grid) in set.levels.withIndex()) {
                for (key in TileWindow(style, level, 0, 0, grid.cols - 1, grid.rows - 1).keys()) {
                    val path = TilePlanner.tilePath("sengoku8", key)
                    assertTrue(File(ShippedMap.dir.parentFile.parentFile, path).length() > 0, path)
                    count++
                }
            }
        }
        assertEquals(104, count)
    }
}
