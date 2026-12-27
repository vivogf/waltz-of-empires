package io.github.ray.greatpowers.shared.map

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MapLabelStringsTest {
    @Test
    fun japanDrawsLargeBoardNamesWithoutChangingOtherMapsOrLocalizedResources() {
        val japan = ShippedMap.decode("sengoku8")
        assertEquals(81, japan.provinces.size)
        val printedNames = mapOf(
            "set" to "Set",
            "toj" to "Tojama Bay",
            "tus" to "Tushima Strait",
            "yas" to "Yamash",
        )
        assertTrue(japan.provinces.map { it.id }.containsAll(printedNames.keys))
        for (province in japan.provinces) {
            val en = NameInk.drawingNames("sengoku8", province, NameInk.en)
            val ru = NameInk.drawingNames("sengoku8", province, NameInk.ru)
            assertEquals(listOf(printedNames[province.id] ?: province.name), en, province.id)
            assertEquals(en, ru, province.id)
        }
        val yamashiroKey = provinceNameKey("sengoku8", "yas")
        assertEquals("Yamashiro", NameInk.en.getValue(yamashiroKey))
        assertTrue(NameInk.ru.getValue(yamashiroKey).any { it in 'А'..'я' })
        val london = ShippedMap.json.provinces.single { it.id == "lon" }
        assertEquals("London", NameInk.text("classical", london, NameInk.en))
        assertEquals("Лондон", NameInk.text("classical", london, NameInk.ru))
    }

    @Test
    fun everyProvinceAndPowerHasEnglishAndRussianNames() {
        val en = NameInk.strings("values")
        val ru = NameInk.strings("values-ru")
        val wanted = ShippedMap.json.provinces.map { provinceNameKey(it.id) } + ShippedMap.json.powers.keys.map { powerNameKey(it) }
        assertEquals(82, wanted.size)
        for (k in wanted) {
            assertTrue(!en[k].isNullOrBlank(), "missing en $k")
            val r = ru[k]
            assertTrue(!r.isNullOrBlank(), "missing ru $k")
            assertTrue(r.none { it in 'A'..'Z' || it in 'a'..'z' }, "Latin letters in ru $k = $r")
        }
    }

    @Test
    fun provinceNameKeyKeepsClassicalKeysAndScopesOtherMapsByMapId() {
        assertEquals("prov_lon", provinceNameKey("classical", "lon"))
        assertEquals("prov_lon", provinceNameKey("pure", "lon"))
        assertEquals("region_wwii_dor", provinceNameKey("wwii", "dor"))
        assertEquals("region_civilwar_nje", provinceNameKey("civilwar", "nje"))
    }

    @Test
    fun everyShippedMapProvinceAndPowerHasEnglishAndRussianNames() {
        val en = NameInk.strings("values")
        val ru = NameInk.strings("values-ru")
        val maps = File("src/commonMain/composeResources/files/maps").listFiles()!!.filter { File(it, "map.json").exists() }.map { it.name }.sorted()
        assertEquals(13, maps.size, "maps: $maps")
        for (mapId in maps) {
            val json = ShippedMap.decode(mapId)
            if (mapId !in PROVINCE_NAMES_MAPS) {
                for (p in json.provinces) {
                    assertEquals(p.name, en[provinceNameKey(mapId, p.id)], "$mapId/${p.id}")
                    if (p.label.short) {
                        val shortKey = provinceShortKey(mapId, p.id)
                        assertTrue(!ru[shortKey].isNullOrBlank(), "missing ru $shortKey")
                    }
                }
            }
            val wanted = json.provinces.map { provinceNameKey(mapId, it.id) } + json.powers.keys.map { powerNameKey(it) }
            for (k in wanted) {
                assertTrue(!en[k].isNullOrBlank(), "missing en $k on $mapId")
                val r = ru[k]
                assertTrue(!r.isNullOrBlank(), "missing ru $k on $mapId")
                assertTrue(r.none { it in 'A'..'Z' || it in 'a'..'z' }, "Latin letters in ru $k on $mapId = $r")
            }
        }
    }
}
