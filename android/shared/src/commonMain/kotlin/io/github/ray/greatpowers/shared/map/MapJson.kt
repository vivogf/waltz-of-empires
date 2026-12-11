package io.github.ray.greatpowers.shared.map

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** `map.json` version 1 written by mapgen (architecture §5). Unknown keys are ignored. */
@Serializable
data class MapJson(
    val version: Int,
    val variant: String,
    val width: Int,
    val height: Int,
    val provinces: List<MapProvinceJson>,
    val decor: List<MapDecorJson> = emptyList(),
    val anchors: MapAnchorsJson,
    val tiles: Map<String, TileSetJson>,
    val powers: Map<String, MapPowerJson>,
    val attribution: List<String> = emptyList(),
)

@Serializable
data class MapProvinceJson(
    val id: String,
    /** `land`, `coastal` or `sea`. */
    val kind: String,
    val name: String = "",
    val path: String,
    val label: MapLabelJson,
    /**
     * Optional political-fill outline (architecture §5.1). Missing or null keeps the fill from [path],
     * an empty string means no fill, any other value is the outline in the same `M`/`l`/`z` grammar.
     */
    val paintPath: String? = null,
)

/** [short]: the full name does not fit at the real layout, the map draws a short form (architecture §5.2). */
@Serializable
data class MapLabelJson(val x: Float, val y: Float, val angle: Float = 0f, val short: Boolean = false)

/** Areas without a province: impassable land, lakes. */
@Serializable
data class MapDecorJson(val id: String, val kind: String, val path: String)

/** Points are `[x, y]` in map pixels. `unit` and `dislodged` are keyed by node id (`stp/nc`), `sc` by province. */
@Serializable
data class MapAnchorsJson(
    val unit: Map<String, List<Float>>,
    val sc: Map<String, List<Float>> = emptyMap(),
    val dislodged: Map<String, List<Float>> = emptyMap(),
)

@Serializable
data class TileSetJson(val tileSize: Int, val levels: List<TileLevelJson>)

/** One pyramid level: the whole map scaled by [scale], cut into [cols] × [rows] tiles. */
@Serializable
data class TileLevelJson(val scale: Float, val cols: Int, val rows: Int)

@Serializable
data class MapPowerJson(val color: String, val pattern: String = "", val home: List<String> = emptyList())

/** Only the powers of a `map.json` (the New game map cards need their colours, not the geometry). */
@Serializable
data class MapPowersJson(val powers: Map<String, MapPowerJson>)

object MapJsonCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun decode(text: String): MapJson = json.decodeFromString(MapJson.serializer(), text)

    fun decodePowers(text: String): MapPowersJson = json.decodeFromString(MapPowersJson.serializer(), text)
}
