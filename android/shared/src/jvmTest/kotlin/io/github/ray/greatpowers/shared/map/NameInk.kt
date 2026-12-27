package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import org.jetbrains.skia.Data
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import java.io.File
import kotlin.math.cos
import kotlin.math.sin

/**
 * The province names as the app draws them, for the JVM audits: the shipped maps, the texts in
 * en and ru (rememberMapLabels, drawnProvinceLabel) and the ink boxes of the real glyphs (Skia,
 * EB Garamond) with the paper halo.
 */
internal object NameInk {
    val maps: List<String> = File("src/commonMain/composeResources/files/maps").listFiles()!!.filter { File(it, "map.json").exists() }.map { it.name }.sorted()

    fun model(mapId: String) = ShippedMap.modelOf(mapId)

    private val font by lazy { Font(FontMgr.default.makeFromData(Data.makeFromBytes(File("src/commonMain/composeResources/font/ebgaramond_regular.ttf").readBytes()))!!, 100f) }

    /** Read real board names and their short forms. Keep locale coverage separate from fallback. */
    fun strings(locale: String): Map<String, String> {
        val directory = File("src/commonMain/composeResources/$locale")
        val entry = Regex("""<string name="([^"]+)">([^<]*)</string>""")
        val entries = listOf("strings.xml", "regions.xml").flatMap { name ->
            entry.findAll(File(directory, name).readText()).map {
                it.groupValues[1] to it.groupValues[2].replace("\\'", "'")
            }
        }
        val names = entries.toMap()
        check(entries.size == names.size) { "Duplicate string keys in $locale" }
        return names
    }

    val en by lazy { strings("values") }
    val ru by lazy { en + strings("values-ru") }

    fun drawingNames(mapId: String, p: MapProvinceJson, lang: Map<String, String>): List<String> {
        val full = lang[provinceNameKey(mapId, p.id)] ?: p.name
        val short = lang[provinceShortKey(mapId, p.id)]?.let { mapOf(p.id to it) }.orEmpty()
        val drawing = MapLabelTexts(mapOf(p.id to full), emptyMap(), short).forDrawing(mapId, listOf(p))
        return listOf(drawing.drawnProvince(p)) + drawing.shorterProvince(p)
    }

    /** The text the app draws for [p] on [mapId] in the language [lang]. */
    fun text(mapId: String, p: MapProvinceJson, lang: Map<String, String>): String = drawingNames(mapId, p, lang).first()

    /** The shorter forms the app may draw when this province is too small for its name. */
    fun shorter(mapId: String, p: MapProvinceJson, lang: Map<String, String>): List<String> = drawingNames(mapId, p, lang).drop(1)

    /** The text drawn for the placement [placed] of [p]: its form ([LabelPlacement.form]) of the name. */
    fun text(mapId: String, p: MapProvinceJson, lang: Map<String, String>, placed: LabelPlacement): String =
        if (placed.form == 0) text(mapId, p, lang) else shorter(mapId, p, lang)[placed.form - 1]

    /** The name requests of [model] as the app makes them in [lang], shorter forms included ([layoutProvinceNames]). */
    fun requests(model: MapModel, lang: Map<String, String>): List<LabelRequest> =
        provinceLabelRequests(model, { text(model.mapId, it, lang) }, { t, sea -> widthEm(t, sea, model.mapId) }) { shorter(model.mapId, it, lang) }

    /** Advance width of [t] in em, letter spacing included. */
    fun widthEm(t: String, sea: Boolean, mapId: String = "") = font.measureTextWidth(t) / 100f + provinceLetterSpacingEm(sea, mapId) * t.length

    /**
     * The ink box of [t] relative to its pivot (the middle of the capitals, centred on the advance
     * [widthEm]), in em, halo included: left, top, right, bottom.
     */
    fun inkEm(t: String, sea: Boolean, widthEm: Float, mapId: String = ""): FloatArray {
        val b = font.measureText(t)
        val adv = widthEm * 100f
        val ls = provinceLetterSpacingEm(sea, mapId) * 100f * (t.length - 1).coerceAtLeast(0)
        val h = HALO_EM * 100f / 2f
        return floatArrayOf((b.left - adv / 2f - h) / 100f, (b.top + CAP_EM * 50f - h) / 100f, (b.right + ls - adv / 2f + h) / 100f, (b.bottom + CAP_EM * 50f + h) / 100f)
    }

    /** The ink box [e] ([inkEm]) of a name of [size] map pixels with its pivot at [at], turned by [angle] degrees. */
    fun box(e: FloatArray, size: Float, at: Offset, angle: Float): ProvinceLabelLayout.Box {
        val cx = (e[0] + e[2]) / 2f * size
        val cy = (e[1] + e[3]) / 2f * size
        val a = angle * (Math.PI / 180).toFloat()
        val c = Offset(at.x + cx * cos(a) - cy * sin(a), at.y + cx * sin(a) + cy * cos(a))
        return ProvinceLabelLayout.Box(c, (e[2] - e[0]) / 2f * size, (e[3] - e[1]) / 2f * size, angle)
    }

    /** Map pixels per dp at zoom 1 on the OPPO A17's 806 × 360 dp map area, as the audits use. */
    fun fitDp(model: MapModel) = minOf(806f / model.width, 360f / model.height)
}
