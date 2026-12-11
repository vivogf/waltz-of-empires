package io.github.ray.greatpowers.shared.map

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MapLabelStringsTest {
    private fun keys(locale: String): Map<String, String> {
        val f = File("src/commonMain/composeResources/$locale/strings.xml")
        return Regex("""<string name="([^"]+)">([^<]*)</string>""").findAll(f.readText())
            .associate { it.groupValues[1] to it.groupValues[2] }
    }

    @Test
    fun everyProvinceAndPowerHasEnglishAndRussianNames() {
        val en = keys("values")
        val ru = keys("values-ru")
        val wanted = ShippedMap.json.provinces.map { provinceNameKey(it.id) } + ShippedMap.json.powers.keys.map { powerNameKey(it) }
        assertEquals(82, wanted.size)
        for (k in wanted) {
            assertTrue(!en[k].isNullOrBlank(), "missing en $k")
            val r = ru[k]
            assertTrue(!r.isNullOrBlank(), "missing ru $k")
            assertTrue(r.none { it in 'A'..'Z' || it in 'a'..'z' }, "Latin letters in ru $k = $r")
        }
    }
}
