package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Shorter forms of province names (owner report 2026-12-06): the abbreviations
 * ([shorterProvinceNames]), the layout taking one only where the full name has no place, and no
 * name steeper than [ProvinceLabelLayout.MAX_TILT].
 */
class ProvinceNameFormsTest {
    @Test
    fun abbreviationsCutCompassWordsThenLongWords() {
        assertEquals(listOf("W. Germany", "W. Ger."), shorterProvinceNames("West Germany", null))
        assertEquals(listOf("E. Mediterranean", "E. Med."), shorterProvinceNames("East Mediterranean", null))
        assertEquals(listOf("Alb."), shorterProvinceNames("Albania", null))
        assertEquals(listOf("G. of Mexico", "G. of Mex."), shorterProvinceNames("Gulf of Mexico", null))
        assertEquals(listOf("Сев. море"), shorterProvinceNames("Северное море", null))
        // A short name from the resources comes in by its length; nothing longer than the name itself.
        assertEquals(listOf("New Jer.", "NJ"), shorterProvinceNames("New Jersey", "NJ"))
        assertEquals(emptyList(), shorterProvinceNames("Iran", null))
        assertEquals(emptyList(), shorterProvinceNames("NYC", null))
    }

    @Test
    fun crowdedNamesHaveDistinctShortForms() {
        assertEquals(listOf("Озе. Эри", "Эри"), shorterProvinceNames("Озеро Эри", null))
        assertEquals(listOf("Озе. Гур.", "Гурон"), shorterProvinceNames("Озеро Гурон", null))
        assertEquals(listOf("Зал. Фон.", "Фонсека"), shorterProvinceNames("Залив Фонсека", null))
        assertEquals(listOf("Зал. Свя. Лав.", "Св. Лавр."), shorterProvinceNames("Залив Святого Лаврентия", null))
        assertEquals(listOf("Лос-Анд.", "ЛА"), shorterProvinceNames("Лос-Анджелес", null))
        assertEquals(listOf("Озе. Эри", "Э."), shorterProvinceNames("Озеро Эри", "Э."))
        // No bare-name fallback where it would name the adjacent province or the other Washington.
        assertEquals(listOf("Озе. Онт."), shorterProvinceNames("Озеро Онтарио", null))
        assertEquals(listOf("Озе. Мич."), shorterProvinceNames("Озеро Мичиган", null))
        assertEquals(listOf("Ваш. (окр. Кол.)"), shorterProvinceNames("Вашингтон (округ Колумбия)", null))
    }

    private fun rect(x0: Int, y0: Int, x1: Int, y1: Int) = intArrayOf(x0, y0, x1, y0, x1, y1, x0, y1)

    @Test
    fun aNameTooLongForItsProvinceTakesTheFirstShorterFormThatFits() {
        val fitDp = 0.2f
        val floor = ProvinceLabelLayout.floorSize(fitDp, 1f)
        // 4 floor sizes wide: a 6 em name does not fit level, a 3 em one does; a 2 em one is not needed.
        val small = LabelRequest("s", Offset.Zero, listOf(rect(400, 400, 400 + (4 * floor).toInt(), 400 + (3 * floor).toInt())), 6f, false, emptyList(), shorter = floatArrayOf(3f, 2f))
        val big = LabelRequest("b", Offset.Zero, listOf(rect(0, 0, 300, 300)), 6f, false, emptyList(), shorter = floatArrayOf(3f))
        val placed = ProvinceLabelLayout.place(listOf(small, big), emptyList(), 1000f, 1000f, fitDp).associateBy { it.id }
        assertEquals(1, placed.getValue("s").form, "the small province's name")
        assertEquals(NamePlace.Centre, placed.getValue("s").place)
        assertEquals(0, placed.getValue("b").form, "a name with room keeps its full form")
    }

    @Test
    fun noNameOnAShippedMapIsSteeperThanTheLimit() {
        for (mapId in NameInk.maps) {
            val model = NameInk.model(mapId)
            val placed = ProvinceLabelLayout.place(NameInk.requests(model, NameInk.en), provinceLabelObstacles(model), model.width.toFloat(), model.height.toFloat(), NameInk.fitDp(model))
            val steep = placed.filter { abs(it.angleDeg) > ProvinceLabelLayout.MAX_TILT + 1e-3f }
            assertTrue(steep.isEmpty(), "$mapId: ${steep.map { it.id to it.angleDeg }}")
        }
    }
}
