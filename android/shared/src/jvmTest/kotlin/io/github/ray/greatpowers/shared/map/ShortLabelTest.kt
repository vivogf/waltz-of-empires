package io.github.ray.greatpowers.shared.map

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
        val map = MapJsonCodec.decode(doc, placement = null)
        assertFalse(map.provinces[0].label.short)
        assertTrue(map.provinces[1].label.short)
    }

    private fun shipped(map: String) = ShippedMap.decode(map)

    @Test
    fun classicalHasNoShortLabels() {
        assertTrue(ShippedMap.json.provinces.none { it.label.short })
    }

    @Test
    fun everyShortResourceIsDrawnAlwaysOrIsAnAvailableFallback() {
        val boards = listOf("atlanticcolonies", "civilwar", "wwii").associateWith(::shipped)
        val flagged = boards.mapValues { (_, map) -> map.provinces.filter { it.label.short }.map { it.id }.toSet() }
        // These waters keep the full name when it fits. Their short form is never forced.
        val optional = setOf(
            "atlanticcolonies_eca", "civilwar_lon", "civilwar_wcs", "wwii_nas", "wwii_sas",
        )
        assertTrue("nje" in flagged.getValue("civilwar"), "civilwar New Jersey is drawn short")
        flagged.forEach { (m, ids) -> assertTrue(ids.isNotEmpty(), "$m has no short label") }
        for (locale in listOf("values", "values-ru")) {
            val strings = NameInk.strings(locale)
            val fallbacks = mutableSetOf<String>()
            for ((key, text) in strings.filterKeys { it.startsWith("prov_short_") }) {
                val name = key.removePrefix("prov_short_")
                val (m, id) = name.split("_", limit = 2)
                val p = boards.getValue(m).provinces.single { it.id == id }
                assertTrue(text.isNotBlank(), "$locale $key is blank")
                if (id in flagged.getValue(m)) {
                    assertEquals(text, NameInk.text(m, p, strings), "$locale $key")
                } else {
                    val full = strings.getValue(provinceNameKey(m, id))
                    assertEquals(full, NameInk.text(m, p, strings), "$locale $key")
                    assertTrue(text in NameInk.shorter(m, p, strings), "$locale $key is not a usable short form")
                    fallbacks += name
                }
            }
            assertEquals(optional, fallbacks, "$locale unexpected or missing fallback")
        }
    }
}
