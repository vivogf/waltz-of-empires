package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import io.github.ray.greatpowers.shared.resources.Res
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.MissingResourceException

/** A parsed map with cached province paths and colours, shared by all screens. */
class MapModel(val json: MapJson, val mapId: String = json.variant) {
    /**
     * Illustration styling (light rule over dark borders, light label ink, reduced fill alpha).
     * Currently off for every board so all maps share the standard staff-map style.
     */
    internal val painted: Boolean get() = false

    val width: Int get() = json.width
    val height: Int get() = json.height
    val geometry = MapGeometry(json)
    val crossings: List<MapCrossingJson> get() = json.crossings

    /**
     * Logical path per province (map pixels, even-odd so holes stay holes). Hit tests, selection and
     * order targets use it. The political fill uses [ownerFillPath] instead.
     */
    val provincePaths: Map<String, Path> = geometry.provinceRings.mapValues { (_, rings) -> ringsPath(rings) }

    /** Paint outlines (`paintPath`, architecture §5.1), parsed once at load. Empty values have no entry. */
    private val paintRings: Map<String, List<IntArray>> = json.provinces.mapNotNull { p ->
        p.paintPath?.takeIf { it.isNotEmpty() }?.let { p.id to parseMapPath(it) }
    }.toMap()

    private val paintPaths: Map<String, Path> = paintRings.mapValues { (_, rings) -> ringsPath(rings) }

    /** Provinces whose `paintPath` is present and empty: they get no political fill. */
    private val noPaintFill: Set<String> = json.provinces.filter { it.paintPath == "" }.mapTo(HashSet()) { it.id }

    /**
     * The political owner fill (owner colour and pattern) of [province], or null when it gets none.
     * A missing or null `paintPath` keeps the legacy fill from `path`. Hit testing, selection,
     * borders and order targets never use this; they use [provincePaths].
     */
    fun ownerFillPath(province: String): Path? =
        if (province in noPaintFill) null else paintPaths[province] ?: provincePaths[province]

    /** The parsed `paintPath` outline of [province] in map pixels, or null when it has none. */
    internal fun paintOutline(province: String): List<IntArray>? = paintRings[province]

    val powerColors: Map<String, Color> = json.powers.mapValues { (_, p) -> parseHexColor(p.color) }

    /** The number of home supply centres per power. */
    val homeCentres: Map<String, Int> = json.powers.mapValues { (_, p) -> p.home.count { it in json.anchors.sc } }

    /** Colour-blind territory pattern per power ([TERRITORY_PATTERNS]). */
    val powerPatterns: Map<String, String> = json.powers.mapValues { (_, p) -> p.pattern }

    private val hitTester = ProvinceHitTester(geometry.provinceRings)

    // Use one position for a province throughout a turn. Coast nodes keep the side of the
    // province the fleet can use. A departing unit reveals the dot at exactly the same point.
    internal val unitAnchors = json.anchors.unit.mapValues { (node, at) ->
        (json.anchors.sc[node] ?: at).toOffset()
    }

    fun unitAnchor(node: String): Offset? = unitAnchors[node]

    /**
     * Unit vector (map axes) from the unit anchor of [node] towards its dislodged anchor: a
     * dislodged unit is drawn beside the unit that took its place, shifted this way by a
     * screen-sized distance ([dislodgedCenter]). Up-right when the map has no separate anchor.
     */
    fun dislodgedDirection(node: String): Offset {
        // The two exported positions describe a direction, relative to their original origin.
        val at = json.anchors.unit[node]?.toOffset()
        val d = json.anchors.dislodged[node]?.toOffset()
        if (at != null && d != null) {
            val v = d - at
            val len = v.getDistance()
            if (len > 0.01f) return v / len
        }
        return Offset(0.7071f, -0.7071f)
    }

    /** The province (base id, never a coast) under map point [p] in map pixels, or null. */
    fun provinceAt(p: Offset): String? = hitTester.hit(p.x, p.y)

    // The board changes ownership and units, but the map's centre positions never move.
    private val centreAnchors = buildMap(json.anchors.sc.size) {
        for ((id, coords) in json.anchors.sc) put(id, unitAnchors[id] ?: coords.toOffset())
    }

    fun scAnchors(): Map<String, Offset> = centreAnchors

    /**
     * Where a game of [power] opens (architecture §13): the centroid of the supply-centre anchors
     * of its home centres; the map centre for a bots-only game or a power without home centres.
     */
    fun defaultFocus(power: String): Offset {
        val pts = json.powers[power]?.home.orEmpty().mapNotNull { json.anchors.sc[it]?.toOffset() }
        if (pts.isEmpty()) return Offset(width / 2f, height / 2f)
        return Offset(pts.sumOf { it.x.toDouble() }.toFloat() / pts.size, pts.sumOf { it.y.toDouble() }.toFloat() / pts.size)
    }

    /** Midpoint of the border shared by [a] and [b], or null when they do not touch. */
    fun sharedBorderMidpoint(a: String, b: String): Offset? {
        val segs = geometry.sharedBorder(a, b)
        if (segs.isEmpty()) return null
        var x = 0f
        var y = 0f
        for (s in segs) {
            x += (s[0] + s[2]) / 2f
            y += (s[1] + s[3]) / 2f
        }
        return Offset(x / segs.size, y / segs.size)
    }

    companion object {
        fun ringsPath(rings: List<IntArray>): Path = Path().apply {
            fillType = PathFillType.EvenOdd
            for (ring in rings) {
                moveTo(ring[0].toFloat(), ring[1].toFloat())
                var i = 2
                while (i < ring.size) {
                    lineTo(ring[i].toFloat(), ring[i + 1].toFloat())
                    i += 2
                }
                close()
            }
        }

        fun polylinesPath(lines: List<IntArray>): Path = Path().apply {
            for (line in lines) {
                moveTo(line[0].toFloat(), line[1].toFloat())
                var i = 2
                while (i < line.size) {
                    lineTo(line[i].toFloat(), line[i + 1].toFloat())
                    i += 2
                }
            }
        }
    }
}

internal fun List<Float>.toOffset() = Offset(this[0], this[1])

/** `#RRGGBB` → opaque colour. */
fun parseHexColor(hex: String): Color {
    val v = hex.removePrefix("#").toLong(16)
    return Color(0xFF000000 or v)
}

/**
 * Loads map assets from Compose resources and keeps the last loaded map: a game shows one map,
 * so switching maps drops the paths of the previous one.
 */
object MapAssets {
    private val mutex = Mutex()
    private val cache = HashMap<String, MapModel>()

    /** Mode variants of a map reuse its art (`classical-fva` → `classical`). */
    fun mapIdFor(variant: String): String = if (variant.startsWith("classical-")) "classical" else variant

    fun mapJsonPath(mapId: String) = "files/maps/$mapId/map.json"

    /** The point overrides of a map ([MapPlacementJson]); only some maps have one. */
    fun placementPath(mapId: String) = "files/maps/$mapId/placement.json"

    /**
     * The lock is taken and released on [Dispatchers.Default], never on the caller's thread: a caller
     * whose thread stops running (a screen closed mid-load) must not keep the lock for every later load.
     */
    suspend fun load(variant: String): MapModel {
        val id = mapIdFor(variant)
        return withContext(Dispatchers.Default) {
            mutex.withLock {
                cache[id] ?: run {
                    val placement = try {
                        Res.readBytes(placementPath(id)).decodeToString()
                    } catch (_: MissingResourceException) {
                        null
                    }
                    MapModel(MapJsonCodec.decode(Res.readBytes(mapJsonPath(id)).decodeToString(), placement), id)
                }.also {
                    cache.clear()
                    cache[id] = it
                }
            }
        }
    }
}
