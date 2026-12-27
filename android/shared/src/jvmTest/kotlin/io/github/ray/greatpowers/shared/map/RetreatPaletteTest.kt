package io.github.ray.greatpowers.shared.map

import io.github.ray.greatpowers.shared.ui.ResultMark
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pink identifies retreats, even when a power filter hides the other orders. */
class RetreatPaletteTest {
    @Test fun pinkIsReservedForDislodgedUnitsAndRetreatsAcrossAllMaps() {
        assertEquals(ResultColors.Retreat, DislodgedColor)
        val maps = ShippedMap.dir.listFiles().orEmpty().filter { it.resolve("map.json").isFile }
        assertTrue(maps.isNotEmpty(), "missing map resources")
        for (file in maps) {
            val model = ShippedMap.modelOf(file.name)
            assertTrue(model.powerColors.isNotEmpty(), file.name)
            for ((nation, colour) in model.powerColors) {
                assertTrue(colour != ResultColors.Retreat, "${file.name} $nation uses reserved pink")
                for (result in listOf("success", "bounce")) {
                    val mark = ResultMark(listOf("rom", "Move", "nap"), nation, result, own = false)
                    for (kind in ResultKind.entries) {
                        val expected = if (kind == ResultKind.Retreat) ResultColors.Retreat else colour
                        assertEquals(expected, resultLineColour(model, mark, kind), "${file.name} $nation $kind $result")
                        assertEquals(kind.colour, resultLineColour(model, mark.copy(nation = ""), kind))
                    }
                }
            }
        }
    }
}
