package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The name sprites stay within [MAX_NAME_SPRITE_BYTES] on every map, up to font scale 2 on a 4× screen. */
class MapNamesBudgetTest {
    private val dir = File("src/commonMain/composeResources")
    private val fonts = FontFamily(
        Font("ebgaramond-regular", File(dir, "font/ebgaramond_regular.ttf").readBytes(), FontWeight.Normal),
        Font("ebgaramond-semibold", File(dir, "font/ebgaramond_semibold.ttf").readBytes(), FontWeight.SemiBold),
    )
    private val maps = File(dir, "files/maps").listFiles()!!.filter { File(it, "map.json").exists() }.map { it.name }.sorted()

    private val ru get() = NameInk.ru

    private fun labels(mapId: String, model: MapModel): MapLabelTexts {
        val full = model.json.provinces.associate { p -> p.id to (ru[provinceNameKey(mapId, p.id)] ?: p.name) }
        val short = model.json.provinces.mapNotNull { p -> ru[provinceShortKey(mapId, p.id)]?.let { p.id to it } }.toMap()
        return MapLabelTexts(full, model.json.powers.keys.associateWith { it }, short)
    }

    private fun build(mapId: String, density: Float, fontScale: Float): Triple<MapNames, Long, Float> {
        val model = ShippedMap.modelOf(mapId)
        val d = Density(density, fontScale)
        val resolver = createFontFamilyResolver()
        val measurer = { TextMeasurer(resolver, d, LayoutDirection.Ltr, cacheSize = 0) }
        // A landscape phone: 806 × 360 dp of map.
        val fit = minOf(806f / model.width, 360f / model.height) * density
        val t0 = System.nanoTime()
        NameLayoutCache.clear()
        val names = buildMapNames(model, labels(mapId, model), fonts, measurer, fit, d)
        val ms = (System.nanoTime() - t0) / 1_000_000
        return Triple(names, ms, names.rasterZooms.last() / NAME_ZOOMS.last())
    }

    @Test
    fun measuredNamesKeepTheJapaneseCartographersSites() {
        val atlas = ShippedMap.modelOf("sengoku8")
        val expected = atlas.json.provinces.associate { it.id to it.labelSites }
        assertTrue(expected.getValue("yas").isNotEmpty() && expected.getValue("kaw").isNotEmpty())
        val (names) = build("sengoku8", 2.8125f, 1.15f)
        try {
            assertEquals(expected, names.placements.associate { it.id to it.request?.labelSites })
        } finally {
            names.release()
        }
    }

    @Test
    fun everyMapStaysWithinTheBudget() {
        val out = StringBuilder()
        val over = mutableListOf<String>()
        var rows = 0
        val setups = listOf(2.75f to 1f, 3.5f to 1f, 3.5f to 2f, 4f to 2f)
        for ((density, fontScale) in setups) for (mapId in maps) {
            val (names, ms, q) = build(mapId, density, fontScale)
            val bytes = names.bytes
            val sprites = names.levels.map { l -> l.sprites.count { it != null } }
            out.append("$mapId d=$density fs=$fontScale: ${"%.1f".format(bytes / 1048576.0)} MB ($bytes bytes), raster ${"%.2f".format(q)}× of full, ${names.levels.size} level(s) at ${NAME_ZOOMS.toList()}, ${names.levels.map { it.pages.size }} pages, $sprites/${names.placements.size} sprites, ${names.attempts} layout(s), $ms ms\n")
            rows++
            names.release()
            if (bytes > MAX_NAME_SPRITE_BYTES) over += "$mapId at density $density, font scale $fontScale: $bytes bytes"
        }
        File("build/reports").mkdirs()
        File("build/reports/name-sprite-bytes.txt").writeText(out.toString())
        println(out)
        assertTrue(over.isEmpty(), over.joinToString("\n"))
        assertTrue(rows == maps.size * setups.size && maps.size == 13, "$rows rows for ${maps.size} maps")
    }

    @Test
    fun layoutTime() {
        for (mapId in listOf("wwii", "civilwar", "wwii", "civilwar")) {
            val model = ShippedMap.modelOf(mapId)
            val measurer = TextMeasurer(createFontFamilyResolver(), Density(2.75f, 1f), LayoutDirection.Ltr, cacheSize = 0)
            val l = labels(mapId, model).forDrawing(model.mapId, model.json.provinces)
            val reqs = provinceLabelRequests(model, { l.drawnProvince(it) }, { t, _ -> measurer.widthEm(t, androidx.compose.ui.text.TextStyle(fontFamily = fonts)) }, l::shorterProvince)
            val fitDp = minOf(806f / model.width, 360f / model.height)
            val t0 = System.nanoTime()
            ProvinceLabelLayout.place(reqs, provinceLabelObstacles(model), model.width.toFloat(), model.height.toFloat(), fitDp, 1f)
            val t1 = System.nanoTime()
            ProvinceLabelLayout.place(reqs, provinceLabelObstacles(model), model.width.toFloat(), model.height.toFloat(), fitDp, 2f)
            println("layout $mapId fs1 ${(t1 - t0) / 1_000_000} ms, fs2 ${(System.nanoTime() - t1) / 1_000_000} ms")
        }
    }

    @Test
    fun stampBakeTimeOnTheBiggestMap() {
        val model = ShippedMap.modelOf("wwii")
        val patterns = model.powerColors.keys.withIndex().associate { (i, n) -> n to listOf("stripes", "dots", "cross", "grid")[i % 4] }
        val unit = maxOf(15f * 3.5f / 2f, 4f * 3.5f) * MapViewport.MAX_ZOOM.let { Math.pow(it.toDouble(), 0.35).toFloat() }
        repeat(3) { MapStamps.bake(stampKeys(model, patterns), unit).image }
        val t0 = System.nanoTime()
        val s = MapStamps.bake(stampKeys(model, patterns), unit)
        println("stamps wwii: ${stampKeys(model, patterns).size} stamps ${s.image.width}x${s.image.height}, bake ${(System.nanoTime() - t0) / 1_000_000} ms")
    }
}
