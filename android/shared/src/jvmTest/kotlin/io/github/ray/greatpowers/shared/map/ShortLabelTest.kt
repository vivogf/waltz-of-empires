package io.github.ray.greatpowers.shared.map

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Short labels in crowded spots (architecture §5.2): which text the map draws for a province. */
class ShortLabelTest {
    private fun prov(id: String, short: Boolean, name: String = "New Jersey") =
        MapProvinceJson(id = id, kind = "coastal", name = name, path = "M0 0l1 0l0 1z", label = MapLabelJson(1f, 2f, 0f, short))

    @Test
    fun unflaggedLabelDrawsTheFullName() {
        assertEquals("New Jersey", drawnProvinceLabel(prov("nje", short = false), "New Jersey", mapOf("nje" to "NJ")))
    }

    @Test
    fun flaggedLabelDrawsTheLocalizedShortName() {
        assertEquals("NJ", drawnProvinceLabel(prov("nje", short = true), "New Jersey", mapOf("nje" to "NJ")))
        assertEquals("Н.-Дж.", drawnProvinceLabel(prov("nje", short = true), "Нью-Джерси", mapOf("nje" to "Н.-Дж.")))
    }

    @Test
    fun flaggedLabelWithoutAShortNameDrawsTheBaseIdInCapitals() {
        assertEquals("PHI", drawnProvinceLabel(prov("phi", short = true, name = "Philadelphia"), "Philadelphia", emptyMap()))
        assertEquals("STP", drawnProvinceLabel(prov("stp/nc", short = true, name = "St Petersburg"), "St Petersburg", emptyMap()))
    }

    @Test
    fun drawnTextIsShortButPanelsKeepTheFullName() {
        val labels = MapLabelTexts(mapOf("nje" to "New Jersey", "phi" to "Philadelphia"), emptyMap(), mapOf("nje" to "NJ"))
        assertEquals("NJ", labels.drawnProvince(prov("nje", short = true)))
        assertEquals("PHI", labels.drawnProvince(prov("phi", short = true, name = "Philadelphia")))
        assertEquals("Philadelphia", labels.drawnProvince(prov("phi", short = false, name = "Philadelphia")))
        assertEquals("New Jersey", labels.provinces["nje"], "order panel, target list and accessibility read the full name")
    }

    @Test
    fun shortKeyNamesTheMapAndTheProvince() {
        assertEquals("prov_short_civilwar_nje", provinceShortKey("civilwar", "nje"))
    }

    @Test
    fun missingShortMeansTheFullName() {
        val p = """{"id":"lon","kind":"coastal","path":"M0 0l1 0l0 1z","label":{"x":1,"y":2,"angle":0}}"""
        val q = """{"id":"nje","kind":"coastal","path":"M0 0l1 0l0 1z","label":{"x":1,"y":2,"angle":0,"short":true}}"""
        val doc = """{"version":1,"variant":"t","width":10,"height":10,"provinces":[$p,$q],"anchors":{"unit":{}},"tiles":{},"powers":{}}"""
        val map = MapJsonCodec.decode(doc)
        assertFalse(map.provinces[0].label.short)
        assertTrue(map.provinces[1].label.short)
    }

    private fun shipped(map: String) = MapJsonCodec.decode(File("src/commonMain/composeResources/files/maps/$map/map.json").readText())

    @Test
    fun classicalHasNoShortLabels() {
        assertTrue(ShippedMap.json.provinces.none { it.label.short })
    }

    @Test
    fun crowdedShippedMapsFlagShortLabelsAndEveryShortNameBelongsToAFlaggedLabel() {
        val flagged = listOf("atlanticcolonies", "civilwar", "wwii").associateWith { m -> shipped(m).provinces.filter { it.label.short }.map { it.id }.toSet() }
        assertTrue("nje" in flagged.getValue("civilwar"), "civilwar New Jersey is drawn short")
        flagged.forEach { (m, ids) -> assertTrue(ids.isNotEmpty(), "$m has no short label") }
        for (locale in listOf("values", "values-ru")) {
            val keys = Regex("""<string name="(prov_short_[^"]+)">""").findAll(File("src/commonMain/composeResources/$locale/strings.xml").readText()).map { it.groupValues[1] }
            for (k in keys) {
                val (m, id) = k.removePrefix("prov_short_").split("_", limit = 2)
                assertTrue(id in flagged[m].orEmpty(), "$locale $k names no short label")
            }
        }
    }
}
