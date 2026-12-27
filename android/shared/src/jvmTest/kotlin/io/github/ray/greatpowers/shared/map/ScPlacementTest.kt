package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow

/**
 * The supply-centre dots of the maps with a placement.json (next to their map.json) stand at the
 * centre of their province, applied in the one decode step ([MapJsonCodec.decode]) that the app
 * ([MapAssets.load]) and the tests ([ShippedMap.decode]) share. Raw unit positions still define the dislodged offset. MapModel shares the displayed anchor.
 */
class ScPlacementTest {
    private val classicalMap = File(ShippedMap.dir, "classical/map.json").readText()

    @Test
    fun viennaDotStandsAtItsCentreAfterTheDecodeStep() {
        assertEquals(Offset(1919.2f, 2525.6f), ShippedMap.model.scAnchors().getValue("vie"))
        assertEquals(listOf(1919.2f, 2525.6f), ShippedMap.decode("classical").anchors.sc.getValue("vie"))
    }

    @Test
    fun theAppLoadsTheSameDotsForEveryClassicVariant() {
        for (variant in listOf("classical", "classical-fva", "classical-gvi")) {
            val app = runBlocking { MapAssets.load(variant) }
            assertEquals(ShippedMap.json.anchors.sc, app.json.anchors.sc, variant)
            assertEquals(Offset(1919.2f, 2525.6f), app.scAnchors().getValue("vie"), variant)
        }
    }

    @Test
    fun decodingKeepsTheRawUnitAndDislodgedPositions() {
        val raw = MapJsonCodec.decode(classicalMap, placement = null)
        val placed = ShippedMap.json
        assertEquals(raw.anchors.unit, placed.anchors.unit, "raw unit anchors changed")
        assertEquals(raw.anchors.dislodged, placed.anchors.dislodged)
        assertEquals(raw.provinces, placed.provinces)
        assertEquals(raw.anchors.sc.keys, placed.anchors.sc.keys)
        // Every city sits off its province's centre, so all 34 dots move.
        assertEquals(34, raw.anchors.sc.count { (id, v) -> placed.anchors.sc.getValue(id) != v })
    }

    @Test
    fun aMapWithoutPlacementKeepsItsMapJsonDots() {
        val raw = MapJsonCodec.decode(File(ShippedMap.dir, "veyrnel/map.json").readText(), placement = null)
        assertEquals(raw.anchors.sc, ShippedMap.decode("veyrnel").anchors.sc)
        assertEquals(raw.anchors.sc, runBlocking { MapAssets.load("veyrnel") }.json.anchors.sc)
    }

    @Test
    fun everyMapKeepsUnitAndDislodgedAnchorsAndTheFullSetOfCentres() {
        for (mapId in BOARDS) {
            val file = File(ShippedMap.dir, "$mapId/map.json")
            val raw = MapJsonCodec.decode(file.readText(), placement = null)
            val placed = ShippedMap.decode(mapId)
            assertEquals(raw.anchors.unit, placed.anchors.unit, "$mapId: raw unit anchors changed")
            assertEquals(raw.anchors.dislodged, placed.anchors.dislodged, "$mapId: dislodged anchors moved")
            if (mapId != "ancientmediterranean") assertEquals(raw.provinces, placed.provinces, mapId)
            assertEquals(raw.anchors.sc.keys, placed.anchors.sc.keys, "$mapId: SC keys changed")
            val placementFile = File(file.parentFile, "placement.json")
            if (mapId in NO_PLACEMENT_BOARDS) {
                // Only these boards ship their centre points inside map.json (no placement.json);
                // the decode above must then keep the embedded sc anchors unchanged.
                assertTrue(!placementFile.exists(), "$mapId: placement.json appeared; remove $mapId from NO_PLACEMENT_BOARDS")
                assertEquals(raw.anchors.sc, placed.anchors.sc, "$mapId: embedded sc anchors changed")
            } else {
                // Every other board must ship a placement.json covering all its centres:
                // a missing file fails here instead of silently keeping the raw anchors.
                val json = placementFile.readText()
                val corrections = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
                    .decodeFromString(MapPlacementJson.serializer(), json)
                assertEquals(raw.anchors.sc.keys, corrections.sc.keys, "$mapId: incomplete placement")
            }
        }
    }

    @Test
    fun theAppLoadsEveryPlacementResource() {
        for (mapId in BOARDS) {
            val app = runBlocking { MapAssets.load(mapId) }
            assertEquals(ShippedMap.decode(mapId).anchors.sc, app.json.anchors.sc, mapId)
        }
    }

    @Test
    fun aPlacementForAnUnknownCentreFails() {
        val e = assertFailsWith<IllegalArgumentException> {
            MapJsonCodec.decode(classicalMap, """{"version":1,"sc":{"xyz":[1,2]}}""")
        }
        assertTrue("xyz" in e.message.orEmpty(), e.message)
        assertFailsWith<IllegalArgumentException> { MapJsonCodec.decode(classicalMap, """{"version":1,"sc":{"vie":[1]}}""") }
    }

    /** Review fix: a placement of a version this app does not know fails instead of being half read. */
    @Test
    fun aPlacementOfAnotherVersionFails() {
        val e = assertFailsWith<IllegalArgumentException> {
            MapJsonCodec.decode(classicalMap, """{"version":2,"sc":{"vie":[1919.1,2525.5]}}""")
        }
        assertTrue("version" in e.message.orEmpty(), e.message)
    }

    /**
     * Owner (2026-12-14): every supply-centre dot stands in the middle of its province, as far from
     * its border as the shape allows: the centre of the largest circle that fits inside.
     */
    @Test
    fun everyDotStandsAtTheCentreOfItsProvince() {
        val folders = ShippedMap.dir.listFiles().orEmpty().filter { File(it, "map.json").isFile }
        assertEquals(BOARDS.toSet(), folders.map { it.name }.toSet())
        val failures = mutableListOf<String>()
        var total = 0
        for (mapId in BOARDS) {
            val model = ShippedMap.modelOf(mapId)
            val misses = model.json.anchors.sc.mapNotNull { (id, p) ->
                total++
                val rings = rings(model.json, id)
                val province = model.json.provinces.single { it.id == id }
                val paint = province.paintPath?.let { parseMapPath(it) }
                if (paint != null && !inside(paint, p[0], p[1])) return@mapNotNull "$id: outside painted land"
                // The tappable sea around an island isn't part of its visible area.
                val visible = if (id in ISLANDS[mapId].orEmpty()) {
                    requireNotNull(paint).filter { inside(listOf(it), p[0], p[1]) }
                } else paint
                val d = depth(rings, visible, p[0], p[1])
                val r = inradius(rings, visible)
                val minimum = SEPARATED_CLEARANCE[mapId]?.get(id) ?: (r - SLACK)
                when {
                    model.provinceAt(Offset(p[0], p[1])) != id -> "$id: dot outside its province"
                    d < minimum -> "$id: ${"%.1f".format(d)} px from the outline, needs ${"%.1f".format(minimum)}"
                    else -> null
                }
            }
            if (misses.isNotEmpty()) failures += "$mapId: $misses"
        }
        assertEquals(422, total)
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test
    fun separatedCentresShareTheirUnitAnchorsWithRoomForBothPieces() {
        val pairs = mapOf(
            "atlanticcolonies" to listOf("gib" to "val", "gor" to "sen"),
            "civilwar" to listOf("nje" to "nyc"),
        )
        val zoom = MapViewport.MAX_ZOOM
        for ((mapId, neighbours) in pairs) {
            val model = ShippedMap.modelOf(mapId)
            val fit = min(640f / model.width, 300f / model.height)
            val tokenWidth = PieceSizes.TOKEN_DP * zoom.pow(PieceSizes.GROWTH) / (fit * zoom)
            val dots = model.scAnchors()
            for ((a, b) in neighbours) {
                assertEquals(dots.getValue(a), model.unitAnchor(a), "$mapId $a")
                assertEquals(dots.getValue(b), model.unitAnchor(b), "$mapId $b")
                val gap = (dots.getValue(a) - dots.getValue(b)).getDistance()
                assertTrue(gap >= tokenWidth * 1.09f + 0.5f, "$mapId $a/$b gap=$gap")
            }
        }
    }

    /** Explicit painted-island fixes stand on their painted island, not the gameplay province maximum. */
    @Test
    fun correctedIslandDotsStandAtTheirPaintedIslandCentres() {
        for ((mapId, expected) in CORRECTED) {
            val model = ShippedMap.modelOf(mapId)
            for ((id, point) in expected) {
                assertEquals(point, model.json.anchors.sc.getValue(id), "$mapId $id")
                assertEquals(id, model.provinceAt(Offset(point[0], point[1])), "$mapId $id: dot outside its province")
                val province = model.json.provinces.single { it.id == id }
                val paintRings = parseMapPath(province.paintPath ?: error("$mapId $id has no paintPath"))
                assertTrue(inside(paintRings, point[0], point[1]), "$mapId $id: dot outside its painted fill")
                val island = paintRings.filter { inside(listOf(it), point[0], point[1]) }
                assertTrue(island.isNotEmpty(), "$mapId $id: no painted island contains the dot")
                val d = outlineDistance(island, point[0], point[1])
                val r = inradius(island)
                assertTrue(d >= r - SLACK, "$mapId $id: ${"%.1f".format(d)} px from its island outline, the centre is ${"%.1f".format(r)}")
            }
        }
    }

    @Test
    fun ancientMediterraneanDecodingPreservesUnitOffsetsAndCorrectsOneName() {
        val raw = MapJsonCodec.decode(File(ShippedMap.dir, "ancientmediterranean/map.json").readText(), placement = null)
        val placed = ShippedMap.decode("ancientmediterranean")
        assertEquals(raw.anchors.unit, placed.anchors.unit, "raw unit anchors changed")
        assertEquals(raw.anchors.dislodged, placed.anchors.dislodged)
        assertEquals(raw.anchors.sc.keys, placed.anchors.sc.keys)
        val renamed = raw.provinces.zip(placed.provinces).filter { (a, b) -> a != b }
        assertEquals(listOf("tys"), renamed.map { it.first.id })
        assertEquals(renamed.single().first.copy(name = "Tyrrhenian Sea"), renamed.single().second)
    }

    /** Owner (2026-12-14): the source's «Tyrrhenean Sea» typo is fixed in the app; mapgen's map.json keeps the source name. */
    @Test
    fun theTyrrhenianSeaIsSpelledRight() {
        val raw = MapJsonCodec.decode(File(ShippedMap.dir, "ancientmediterranean/map.json").readText(), placement = null)
        assertEquals("Tyrrhenean Sea", raw.provinces.single { it.id == "tys" }.name)
        val app = runBlocking { MapAssets.load("ancientmediterranean") }
        assertEquals("Tyrrhenian Sea", app.json.provinces.single { it.id == "tys" }.name)
    }

    @Test
    fun aNameForAnUnknownProvinceFails() {
        val e = assertFailsWith<IllegalArgumentException> {
            MapJsonCodec.decode(classicalMap, """{"version":1,"names":{"xyz":"Nowhere"}}""")
        }
        assertTrue("xyz" in e.message.orEmpty(), e.message)
        assertFailsWith<IllegalArgumentException> { MapJsonCodec.decode(classicalMap, """{"version":1,"names":{"vie":" "}}""") }
    }

    private fun rings(json: MapJson, id: String): List<IntArray> = parseMapPath(json.provinces.single { it.id == id }.path)

    private fun outlineDistance(rings: List<IntArray>, x: Float, y: Float): Float {
        var best = Float.MAX_VALUE
        for (r in rings) {
            val n = r.size / 2
            for (i in 0 until n) {
                val ax = r[2 * i].toFloat(); val ay = r[2 * i + 1].toFloat()
                val bx = r[2 * ((i + 1) % n)].toFloat(); val by = r[2 * ((i + 1) % n) + 1].toFloat()
                val dx = bx - ax; val dy = by - ay
                val len = dx * dx + dy * dy
                val t = if (len == 0f) 0f else (((x - ax) * dx + (y - ay) * dy) / len).coerceIn(0f, 1f)
                best = min(best, hypot(x - ax - t * dx, y - ay - t * dy))
            }
        }
        return best
    }

    private fun inside(rings: List<IntArray>, x: Float, y: Float): Boolean {
        var odd = false
        for (r in rings) {
            val n = r.size / 2
            for (i in 0 until n) {
                val ax = r[2 * i].toFloat(); val ay = r[2 * i + 1].toFloat()
                val bx = r[2 * ((i + 1) % n)].toFloat(); val by = r[2 * ((i + 1) % n) + 1].toFloat()
                if ((ay > y) != (by > y) && x < ax + (y - ay) * (bx - ax) / (by - ay)) odd = !odd
            }
        }
        return odd
    }

    private fun depth(rings: List<IntArray>, paint: List<IntArray>?, x: Float, y: Float): Float {
        val d = outlineDistance(rings, x, y)
        return if (paint == null) d else min(d, outlineDistance(paint, x, y))
    }

    /** Radius of the largest circle inside the province: an 8-px grid, then 1 px around its best point (a lower bound within about 1 px). */
    private fun inradius(rings: List<IntArray>, paint: List<IntArray>? = null): Float {
        val xs = rings.flatMap { r -> r.filterIndexed { i, _ -> i % 2 == 0 } }
        val ys = rings.flatMap { r -> r.filterIndexed { i, _ -> i % 2 == 1 } }
        fun best(x0: Float, x1: Float, y0: Float, y1: Float, step: Float, from: Triple<Float, Float, Float>): Triple<Float, Float, Float> {
            var b = from
            var y = y0
            while (y <= y1) {
                var x = x0
                while (x <= x1) {
                    if (inside(rings, x, y) && (paint == null || inside(paint, x, y))) {
                        val d = depth(rings, paint, x, y)
                        if (d > b.third) b = Triple(x, y, d)
                    }
                    x += step
                }
                y += step
            }
            return b
        }
        val coarse = best(xs.min().toFloat(), xs.max().toFloat(), ys.min().toFloat(), ys.max().toFloat(), 8f, Triple(0f, 0f, 0f))
        return best(coarse.first - 8f, coarse.first + 8f, coarse.second - 8f, coarse.second + 8f, 1f, coarse).third
    }

    private companion object {
        /** The only boards without a placement.json: their centre points are embedded in map.json. */
        val NO_PLACEMENT_BOARDS = setOf("sengoku8", "veyrnel")
        val BOARDS = listOf(
            "ancientmediterranean", "atlanticcolonies", "civilwar", "classical", "coldwar", "hundred",
            "northseawars", "pure", "sengoku8", "southamerica4", "treatyofverdun", "veyrnel", "wwii",
        )
        val SEPARATED_CLEARANCE = mapOf(
            "atlanticcolonies" to mapOf("gib" to 9f, "sen" to 22f, "val" to 8.5f),
            "civilwar" to mapOf("nje" to 7.4f, "nyc" to 10.9f),
        )
        val ISLANDS = mapOf(
            "ancientmediterranean" to setOf("bal"),
            "atlanticcolonies" to setOf("ais", "bah", "ber", "cis", "cve", "fis", "gor", "jam", "lis", "mad", "wis"),
            "wwii" to setOf("cis"),
        )
        val CORRECTED = mapOf(
            "ancientmediterranean" to mapOf("bal" to listOf(948.0f, 970.8f)),
            "wwii" to mapOf("cis" to listOf(296.6f, 2891.5f)),
            "atlanticcolonies" to mapOf(
                "ber" to listOf(1590.5f, 1016.5f),
                "gor" to listOf(2783.8f, 1484.0f),
                "jam" to listOf(1267.1f, 1396.8f),
                "mad" to listOf(2790.6f, 1005.5f),
                "wis" to listOf(1674.3f, 1465.8f),
            ),
        )
        /** Grid and rounding slack of the check, in map px (about 0.4 dp at the default view). */
        const val SLACK = 2f
    }
}
