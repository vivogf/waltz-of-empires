package io.github.ray.greatpowers.shared.map

import io.github.ray.greatpowers.shared.ui.traced
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.em
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The map's province names as sprites ([LabelSprites]): placed in map space
 * ([ProvinceLabelLayout]) and baked at the raster zooms [rasterZooms]. Built off the main thread
 * once per map, text set, fit and font scale.
 */
internal class MapNames(
    val placements: List<LabelPlacement>,
    /** Advance width of each placed name in map pixels. */
    val widths: FloatArray,
    /** One sprite set per zoom of [NAME_ZOOMS], with a sprite for every name. */
    val levels: List<SpritePages>,
    /** The zoom each set of [levels] is baked at: [NAME_ZOOMS], lower when the budget is tight ([rasterZoom]). */
    val rasterZooms: FloatArray,
    /** Layouts measured to fit the budget; only the last one is baked into pixels. */
    val attempts: Int = 1,
    /** Per name, the index in each set of [levels] of the sprite of its spare form ([LabelPlacement.spare]), or -1. */
    val spareSprites: IntArray = IntArray(0),
) {
    /** The size in map pixels the sprite of name [i] in [form] is baked at ([spriteOf]). */
    fun bakedSize(i: Int, form: Int): Float = if (form == placements[i].form) placements[i].size else placements[i].floor

    /** The sprite index of name [i] drawn in [form]: its own, its spare form's, or -1 (not baked). */
    fun spriteOf(i: Int, form: Int): Int = when (form) {
        placements[i].form -> i
        placements[i].spare -> spareSprites.getOrElse(i) { -1 }
        else -> -1
    }

    val bytes: Long get() = levels.sumOf { it.bytes }

    fun release() {
        levels.forEach { it.pages.forEach(ImageRelease.release) }
    }
}

/**
 * Zooms the province-name sprite sets serve. A name is drawn from the set of the lowest zoom at
 * or above the view's. One set at [ProvinceLabelLayout.MAX_LABEL_ZOOM]: no name shows below
 * [ProvinceLabelLayout.FADE_FROM], so a sprite shrinks at most 4 / 3.4 ≈ 1.2× (bilinear stays sharp).
 */
internal val NAME_ZOOMS = floatArrayOf(ProvinceLabelLayout.MAX_LABEL_ZOOM)

/**
 * Pixel budget of the name sprites, as for the overlay tiles ([OverlayTiles.MAX_BYTES]). Only one
 * set lives at a time: the old one is released before its successor bakes. A set over the budget
 * is baked at a lower raster zoom, the highest set first: the same size on the map, a little softer near 4×.
 */
internal const val MAX_NAME_SPRITE_BYTES = 24L * 1024 * 1024

/** Below this alpha a name is not drawn at all. */
internal const val MIN_ALPHA = 0.004f

/** Laid-out and measured names, ready to bake: no pixels are allocated yet. */
internal class MapNamesPlan(
    val placements: List<LabelPlacement>,
    val widths: FloatArray,
    val levels: List<List<SpriteSource?>>,
    val rasterZooms: FloatArray,
    val attempts: Int,
    val spareSprites: IntArray = IntArray(0),
) {
    val bytes: Long get() = levels.sumOf { SpriteBaker.bytes(it) }
}

/** The zoom the sprite set of [NAME_ZOOMS] index [level] is baked at, with the highest set at share [q] of its zoom. */
internal fun rasterZoom(level: Int, q: Float): Float = min(NAME_ZOOMS[level], NAME_ZOOMS.last() * q)

/**
 * Province names laid out in map space: the part of [planMapNames] that [NameLayoutCache] keeps.
 * [spares] holds per name the text of its spare form ([LabelPlacement.spare]), or null.
 */
internal class NameLayout(
    val texts: List<String>,
    val placements: List<LabelPlacement>,
    val widths: FloatArray,
    val seas: BooleanArray,
    val spares: List<String?> = List(texts.size) { null },
)

/**
 * The last few province-name layouts by map, texts (the language), fit in dp (the screen size)
 * and font scale, so opening a map again skips the measuring and the layout. A layout is a few
 * hundred small objects; the sprites are not kept.
 */
internal object NameLayoutCache {
    private data class Key(val mapId: String, val w: Int, val h: Int, val texts: List<String>, val fonts: FontFamily, val fitDp: Float, val fontScale: Float)

    private const val SIZE = 6
    private val entries = LinkedHashMap<Key, NameLayout>(SIZE, 0.75f, true)

    fun getOrPut(model: MapModel, texts: List<String>, fonts: FontFamily, fitDp: Float, fontScale: Float, make: () -> NameLayout): NameLayout {
        val key = Key(model.mapId, model.width, model.height, texts, fonts, fitDp, fontScale)
        synchronized(this) { entries[key] }?.let { return it }
        val made = make()
        synchronized(this) {
            entries[key] = made
            if (entries.size > SIZE) entries.remove(entries.keys.first())
        }
        return made
    }

    fun clear() = synchronized(this) { entries.clear() }
}

/** Measures and places the province names of [model] ([ProvinceLabelLayout]). */
internal fun layoutProvinceNames(model: MapModel, labels: MapLabelTexts, fonts: FontFamily, measurer: () -> TextMeasurer, fitDp: Float, fontScale: Float): NameLayout {
    // Per province its full drawn name, then its shorter forms for a province too small for it.
    val drawing = labels.forDrawing(model.mapId, model.json.provinces)
    val forms = model.json.provinces.map { listOf(drawing.drawnProvince(it)) + drawing.shorterProvince(it) }
    return NameLayoutCache.getOrPut(model, forms.flatten(), fonts, fitDp, fontScale) {
        val byId = model.json.provinces.indices.associateBy { model.json.provinces[it].id }
        val requests = traced("MapNames.measure") {
            val widths = inParts(model.json.provinces) { part ->
                val m = measurer()
                part.map { p -> forms[byId.getValue(p.id)].map { m.widthEm(it, provinceNameStyle(fonts, p.kind == "sea", model.mapId)) } }
            }
            provinceLabelRequests(model, { forms[byId.getValue(it.id)][0] }, { _, _ -> 0f })
                .mapIndexed { i, r ->
                    LabelRequest(
                        r.id, r.anchor, r.rings, widths[i][0], r.sea, r.ownUnits, r.lineEm, r.centre, r.ring,
                        if (r.stayInside) FloatArray(0) else widths[i].drop(1).toFloatArray(),
                        r.dot, r.interiorOutline, r.hasDescenders, r.labelSites,
                    )
                }
        }
        val placements = traced("MapNames.place") {
            val base = ProvinceLabelLayout.place(requests, provinceLabelObstacles(model), model.width.toFloat(), model.height.toFloat(), fitDp, fontScale)
            // Rasterise the Japanese names at their largest displayed screen size.
            if (model.mapId == "sengoku8") base.map {
                it.copy(size = it.floor * ProvinceLabelLayout.JAPAN_DETAIL_GROWTH)
            } else base
        }
        NameLayout(
            placements.map { forms[byId.getValue(it.id)][it.form] }, placements,
            FloatArray(placements.size) { requests[it].widthOf(placements[it].form) * placements[it].size }, BooleanArray(placements.size) { requests[it].sea },
            placements.map { p -> if (p.spare >= 0) forms[byId.getValue(p.id)][p.spare] else null },
        )
    }
}

private fun provinceNameStyle(fonts: FontFamily, sea: Boolean, mapId: String) =
    TextStyle(fontFamily = fonts, fontWeight = FontWeight.Normal, letterSpacing = provinceLetterSpacingEm(sea, mapId).em)

/**
 * Lays out and measures the province names of [model] so their pages fit in [room] bytes
 * ([MAX_NAME_SPRITE_BYTES]). [fit] is screen pixels per map pixel at zoom 1. A tight budget
 * lowers the raster zoom of the highest set first ([rasterZoom]).
 */
internal fun planMapNames(
    model: MapModel,
    labels: MapLabelTexts,
    fonts: FontFamily,
    measurer: () -> TextMeasurer,
    fit: Float,
    density: Density,
    room: Long,
): MapNamesPlan {
    val layout = layoutProvinceNames(model, labels, fonts, measurer, fit / density.density, density.fontScale)
    val placements = layout.placements
    // Reserve pixels for names that can grow after seating the pieces. The
    // Japanese board already provides its own maximum size in layoutProvinceNames.
    val growth = if (model.mapId == "sengoku8") 1f else ProvinceLabelLayout.FREE_GROWTH
    val widths = FloatArray(layout.widths.size) { layout.widths[it] * growth }
    fun bakeZoom(level: Int, q: Float) = rasterZoom(level, q) * growth
    // A sprite per name in its form, then one per spare form, baked at the name's layout size.
    val spareOf = placements.indices.filter { layout.spares[it] != null }
    val spareSprites = IntArray(placements.size) { -1 }
    spareOf.forEachIndexed { k, i -> spareSprites[i] = placements.size + k }
    // A spare form is drawn at the smallest size only ([LabelPlacement.spare]): it is baked at that size.
    val baked = placements.indices.map { Triple(it, layout.texts[it], placements[it].size) } + spareOf.map { Triple(it, layout.spares[it]!!, placements[it].floor) }
    fun sources(q: Float): List<List<SpriteSource?>> = NAME_ZOOMS.indices.map { level ->
        inParts(baked) { part ->
            val m = measurer()
            part.map { (i, text, size) ->
                val sea = layout.seas[i]
                val exact = size * fit * bakeZoom(level, q)
                val px = quantizedPx(exact)
                val style = provinceNameStyle(fonts, sea, model.mapId)
                if (model.painted) {
                    val ink = if (sea) Color(0xFFE4F8EF) else Color(0xFFFFF1CB)
                    m.spriteSource(text, style, px, HALO_EM * px, ink, exact / px, Color(0xF0121210))
                } else {
                    m.spriteSource(text, style, px, HALO_EM * px, if (sea) MapSeaInk else MapInk, exact / px)
                }
            }
        }
    }
    // Bytes grow with the square of the raster zoom: start from the estimate, then pack the
    // measured names (no pixels yet) until they fit, so only the final set is ever allocated.
    var q = estimateNameScale(placements, layout.widths, fit * growth, room)
    var attempts = 0
    while (true) {
        attempts++
        val planned = traced("MapNames.sources") { sources(q) }
        val bytes = planned.sumOf { SpriteBaker.bytes(it) }
        if (bytes <= room || q <= MIN_RASTER_SCALE) {
            // Only a set of thousands of names reaches the floor; the budget test covers every shipped map.
            return MapNamesPlan(placements, widths, planned, FloatArray(NAME_ZOOMS.size) { bakeZoom(it, q) }, attempts, spareSprites)
        }
        q = (q * sqrt(room.toFloat() / bytes) * 0.98f).coerceAtLeast(MIN_RASTER_SCALE)
    }
}

/** Bakes [plan] into sprite pages: the only step that allocates pixels. */
internal fun bakeMapNames(plan: MapNamesPlan): MapNames = MapNames(
    plan.placements, plan.widths,
    traced("MapNames.draw") { SpriteBaker.bakeSets(plan.levels) { traced("MapNames.upload") { ImageUpload.upload(it) } } },
    plan.rasterZooms, plan.attempts, plan.spareSprites,
)

/** The province names in the whole budget, as the map view builds them. */
internal fun buildMapNames(
    model: MapModel,
    labels: MapLabelTexts,
    fonts: FontFamily,
    measurer: () -> TextMeasurer,
    fit: Float,
    density: Density,
): MapNames = bakeMapNames(planMapNames(model, labels, fonts, measurer, fit, density, MAX_NAME_SPRITE_BYTES))

/**
 * How many threads measure and draw the names at once. A slow phone runs them on its small cores,
 * so one thread takes about 3× as long as four.
 */
internal expect val NAME_THREADS: Int

/**
 * [block] on [items] cut into up to [NAME_THREADS] runs of neighbours, at once on
 * [Dispatchers.Default]; the results in order. The caller's thread waits, so its trace sections
 * keep the wall time. It blocks a pool thread while the parts wait for others: safe only while one
 * caller at a time does so (the single-thread names dispatcher), as Default has at least two threads.
 */
internal fun <T, R> inParts(items: List<T>, block: (List<T>) -> List<R>): List<R> {
    if (NAME_THREADS <= 1 || items.size < 2 * NAME_THREADS) return block(items)
    val n = (items.size + NAME_THREADS - 1) / NAME_THREADS
    return runBlocking { items.chunked(n).map { async(Dispatchers.Default) { block(it) } }.awaitAll().flatten() }
}

/** No set is baked below this share of its zoom: a name drawn at 4× would blur past reading. */
private const val MIN_RASTER_SCALE = 0.4f

/**
 * The share of [NAME_ZOOMS] to bake at so the sprites of [placements] (advance [widths]) fit in
 * [room] bytes: 1 when they fit at full zoom, from the boxes' area plus a shelf-packing margin.
 */
internal fun estimateNameScale(placements: List<LabelPlacement>, widths: FloatArray, fit: Float, room: Long): Float {
    fun bytes(q: Float): Double {
        var sum = 0.0
        for (level in NAME_ZOOMS.indices) placements.forEachIndexed { i, p ->
            val k = fit * rasterZoom(level, q)
            val pad = HALO_EM * p.size * k + 2f + SpriteBaker.GAP
            sum += ceil(widths[i] * k + pad) * ceil(LINE_EM * p.size * k + pad) * 4.0
        }
        return sum * PACKING
    }
    val full = bytes(1f)
    if (full <= room) return 1f
    var q = sqrt(room / full).toFloat()
    while (q > MIN_RASTER_SCALE && bytes(q) > room) q *= 0.97f
    return q.coerceAtLeast(MIN_RASTER_SCALE)
}

/** Shelf packing of names sorted by height wastes little: a few per cent per shelf. */
private const val PACKING = 1.08
