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
    val crossings: List<MapCrossingJson> = emptyList(),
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
    /** Optional cartographer's alternatives. The current board still decides whether they fit. */
    val labelSites: List<MapLabelJson> = emptyList(),
)

/** [short]: the full name does not fit at the real layout, the map draws a short form (architecture §5.2). */
@Serializable
data class MapLabelJson(val x: Float, val y: Float, val angle: Float = 0f, val short: Boolean = false)

/** A crossing across water. Each bank is [x, y] in map pixels, in province order. */
@Serializable
data class MapCrossingJson(val a: String, val b: String, val start: List<Float>, val end: List<Float>) {
    init {
        require(start.size == 2 && end.size == 2 && start != end)
    }

    fun otherBank(province: String): String? = when (province) {
        a -> b
        b -> a
        else -> null
    }
}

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

/**
 * `placement.json` next to a map's `map.json`: the app's corrections to the mapgen output without a
 * new mapgen run (mapgen and the tiles stay frozen). [sc]: supply-centre dot places by province,
 * `[x, y]`. [names]: province names that replace the source's, by province (a typo fix).
 */
@Serializable
data class MapPlacementJson(
    val version: Int,
    val sc: Map<String, List<Float>> = emptyMap(),
    val names: Map<String, String> = emptyMap(),
)

object MapJsonCodec {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The one decode step of a map: [map] (`map.json`) with [placement] (its `placement.json`, null
     * when the map has none) applied. Every reader of a map (the app's [MapAssets.load], the tests)
     * goes through here, so all see the same points and names. A placement of another version than
     * 1, a point for a centre that `map.json` does not have or not `[x, y]`, or a name for a province
     * that `map.json` does not have or a blank one, fails.
     */
    fun decode(map: String, placement: String?): MapJson {
        val base = json.decodeFromString(MapJson.serializer(), map)
        if (placement == null) return base
        val p = json.decodeFromString(MapPlacementJson.serializer(), placement)
        require(p.version == 1) { "placement.json of ${base.variant}: version ${p.version}, this app reads 1" }
        for ((id, v) in p.sc) {
            require(id in base.anchors.sc) { "placement.json of ${base.variant}: no supply centre $id in map.json" }
            require(v.size == 2) { "placement.json of ${base.variant}: sc $id is not [x, y]: $v" }
        }
        val ids = base.provinces.mapTo(HashSet()) { it.id }
        for ((id, name) in p.names) {
            require(id in ids) { "placement.json of ${base.variant}: no province $id in map.json" }
            require(name.isNotBlank()) { "placement.json of ${base.variant}: blank name for $id" }
        }
        return base.copy(
            provinces = base.provinces.map { pr -> p.names[pr.id]?.let { pr.copy(name = it) } ?: pr },
            anchors = base.anchors.copy(sc = base.anchors.sc + p.sc),
        )
    }

    fun decodePowers(text: String): MapPowersJson = json.decodeFromString(MapPowersJson.serializer(), text)
}
