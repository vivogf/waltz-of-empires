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

    fun model(mapId: String) = MapModel(MapJsonCodec.decode(File("src/commonMain/composeResources/files/maps/$mapId/map.json").readText()), mapId)

    private val font by lazy { Font(FontMgr.default.makeFromData(Data.makeFromBytes(File("src/commonMain/composeResources/font/ebgaramond_regular.ttf").readBytes()))!!, 100f) }

    private fun strings(file: String): Map<String, String> =
        Regex("<string name=\"([^\"]+)\">(.*?)</string>", RegexOption.DOT_MATCHES_ALL).findAll(File(file).readText()).associate { it.groupValues[1] to it.groupValues[2].replace("\\'", "'") }

    val en by lazy { strings("src/commonMain/composeResources/values/strings.xml") }
    val ru by lazy { en + strings("src/commonMain/composeResources/values-ru/strings.xml") }

    /** The text the app draws for [p] on [mapId] in the language [lang]. */
    fun text(mapId: String, p: MapProvinceJson, lang: Map<String, String>): String {
        val full = (if (mapId in PROVINCE_NAMES_MAPS) lang[provinceNameKey(p.id)] else null) ?: p.name
        val short = lang[provinceShortKey(mapId, p.id)]?.let { mapOf(p.id to it) }.orEmpty()
        return drawnProvinceLabel(p, full, short)
    }

    /** The shorter forms the app may draw for [p] on [mapId] in [lang] when its province is too small ([shorterProvinceNames]). */
    fun shorter(mapId: String, p: MapProvinceJson, lang: Map<String, String>): List<String> =
        shorterProvinceNames(text(mapId, p, lang), lang[provinceShortKey(mapId, p.id)])

    /** The text drawn for the placement [placed] of [p]: its form ([LabelPlacement.form]) of the name. */
    fun text(mapId: String, p: MapProvinceJson, lang: Map<String, String>, placed: LabelPlacement): String =
        if (placed.form == 0) text(mapId, p, lang) else shorter(mapId, p, lang)[placed.form - 1]

    /** The name requests of [model] as the app makes them in [lang], shorter forms included ([layoutProvinceNames]). */
    fun requests(model: MapModel, lang: Map<String, String>): List<LabelRequest> =
        provinceLabelRequests(model, { text(model.mapId, it, lang) }, ::widthEm) { shorter(model.mapId, it, lang) }

    /** Advance width of [t] in em, letter spacing included. */
    fun widthEm(t: String, sea: Boolean) = font.measureTextWidth(t) / 100f + provinceLetterSpacingEm(sea) * t.length

    /**
     * The ink box of [t] relative to its pivot (the middle of the capitals, centred on the advance
     * [widthEm]), in em, halo included: left, top, right, bottom.
     */
    fun inkEm(t: String, sea: Boolean, widthEm: Float): FloatArray {
        val b = font.measureText(t)
        val adv = widthEm * 100f
        val ls = provinceLetterSpacingEm(sea) * 100f * (t.length - 1).coerceAtLeast(0)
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
