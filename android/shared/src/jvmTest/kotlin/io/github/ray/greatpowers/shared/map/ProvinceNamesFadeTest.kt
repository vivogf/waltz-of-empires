package io.github.ray.greatpowers.shared.map

import org.jetbrains.skia.Data
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * When province names show (owner decision 2026-11-30): one fade band for every province name
 * near the closest zoom, from 3.4× to 4×, full opacity 0.6 only at 4×, one sprite level.
 */
class ProvinceNamesFadeTest {
    private val maps = File("src/commonMain/composeResources/files/maps").listFiles()!!.filter { File(it, "map.json").exists() }.map { it.name }.sorted()

    private val font by lazy {
        Font(FontMgr.default.makeFromData(Data.makeFromBytes(File("src/commonMain/composeResources/font/ebgaramond_regular.ttf").readBytes()))!!, 100f)
    }

    private fun strings(file: String): Map<String, String> =
        Regex("<string name=\"([^\"]+)\">(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
            .findAll(File(file).readText()).associate { it.groupValues[1] to it.groupValues[2].replace("\\'", "'") }

    private val en by lazy { strings("src/commonMain/composeResources/values/strings.xml") }
    private val ru by lazy { en + strings("src/commonMain/composeResources/values-ru/strings.xml") }

    private fun text(mapId: String, p: MapProvinceJson, lang: Map<String, String>): String {
        val full = (if (mapId in PROVINCE_NAMES_MAPS) lang[provinceNameKey(p.id)] else null) ?: p.name
        val short = lang[provinceShortKey(mapId, p.id)]?.let { mapOf(p.id to it) }.orEmpty()
        return drawnProvinceLabel(p, full, short)
    }

    private fun widthEm(t: String, sea: Boolean) = font.measureTextWidth(t) / 100f + provinceLetterSpacingEm(sea) * t.length

    /** Zooms from [from] to [to] in steps of [step], both ends included. */
    private fun zooms(from: Float, to: Float, step: Float): List<Float> {
        val n = Math.round((to - from) / step)
        return (0..n).map { from + it * step }
    }

    @Test
    fun noProvinceNameIsDrawnUpTo3_4xOnEveryMap() {
        val low = listOf(MapViewport.TABLE_MIN_ZOOM) + zooms(0.9f, 3.4f, 0.01f)
        val report = StringBuilder()
        for (mapId in maps) {
            val model = MapModel(MapJsonCodec.decode(File("src/commonMain/composeResources/files/maps/$mapId/map.json").readText()), mapId)
            val fitDp = minOf(806f / model.width, 360f / model.height)
            for ((lang, strs) in listOf("en" to en, "ru" to ru)) {
                val reqs = provinceLabelRequests(model, { text(mapId, it, strs) }, ::widthEm)
                val placed = ProvinceLabelLayout.place(reqs, provinceLabelObstacles(model), model.width.toFloat(), model.height.toFloat(), fitDp)
                assertEquals(model.json.provinces.size, placed.size, "$mapId $lang: every province has a name")
                for (p in placed) for (z in low) {
                    assertEquals(0f, ProvinceLabelLayout.alpha(z), "$mapId $lang ${p.id}: alpha at ${z}x")
                }
                report.append("$mapId $lang: ${placed.size} names, alpha 0 at ${low.size} zooms 0.90..3.40\n")
            }
        }
        println(report)
        assertEquals(11, maps.size, "maps: $maps")
        assertTrue("pure" in maps)
    }

    @Test
    fun oneMonotoneFadeFrom3_4xTo4x() {
        assertEquals(3.4f, ProvinceLabelLayout.FADE_FROM)
        assertEquals(MapViewport.MAX_ZOOM, ProvinceLabelLayout.FADE_FULL)
        assertEquals(0f, ProvinceLabelLayout.alpha(3.3f))
        assertEquals(0f, ProvinceLabelLayout.alpha(3.4f))
        var last = 0f
        for (z in zooms(0.9f, 4f, 0.001f)) {
            val a = ProvinceLabelLayout.alpha(z)
            assertTrue(a >= last - 1e-6f, "alpha falls at ${z}x")
            assertTrue(a - last < 0.01f, "alpha jumps ${a - last} at ${z}x")
            last = a
        }
        assertTrue(ProvinceLabelLayout.alpha(3.45f) > 0f, "no name at 3.45x")
        assertTrue(ProvinceLabelLayout.alpha(3.9f) < ProvinceLabelLayout.NAME_OPACITY, "full before 4x")
        // A per-name band would need a band in the placement: there is none, so every name follows this one curve.
        val fields = LabelPlacement::class.java.declaredFields.map { it.name }
        assertTrue(fields.none { it == "zoomIn" || it == "zoomFull" }, "per-name band fields: $fields")
    }

    @Test
    fun fullOpacityIsSixtyPercentAt4x() {
        assertEquals(0.6f, ProvinceLabelLayout.NAME_OPACITY)
        assertEquals(0.6f, ProvinceLabelLayout.alpha(4f), 1e-6f)
        assertTrue(ProvinceLabelLayout.alpha(3.7f) in 0.2f..0.4f, "alpha at 3.7x: ${ProvinceLabelLayout.alpha(3.7f)}")
    }

    @Test
    fun oneSpriteLevelAt4x() {
        assertTrue(NAME_ZOOMS.contentEquals(floatArrayOf(ProvinceLabelLayout.MAX_LABEL_ZOOM)), "NAME_ZOOMS ${NAME_ZOOMS.toList()}")
        assertEquals(4f, ProvinceLabelLayout.MAX_LABEL_ZOOM)
    }
}
