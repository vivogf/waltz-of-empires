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

/**
 * The supply-centre dots of the maps with a placement.json (next to their map.json) stand at the
 * centre of their province, applied in the one decode step ([MapJsonCodec.decode]) that the app
 * ([MapAssets.load]) and the tests ([ShippedMap.decode]) share. Unit anchors do not move.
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
    fun thePlacementMovesOnlyScDots() {
        val raw = MapJsonCodec.decode(classicalMap, placement = null)
        val placed = ShippedMap.json
        assertEquals(raw.anchors.unit, placed.anchors.unit, "unit anchors moved")
        assertEquals(raw.anchors.dislodged, placed.anchors.dislodged)
        assertEquals(raw.provinces, placed.provinces)
        assertEquals(raw.anchors.sc.keys, placed.anchors.sc.keys)
        // Every city sits off its province's centre, so all 34 dots move.
        assertEquals(34, raw.anchors.sc.count { (id, v) -> placed.anchors.sc.getValue(id) != v })
    }

    @Test
    fun aMapWithoutPlacementKeepsItsMapJsonDots() {
        val raw = MapJsonCodec.decode(File(ShippedMap.dir, "wwii/map.json").readText(), placement = null)
        assertEquals(raw.anchors.sc, ShippedMap.decode("wwii").anchors.sc)
        assertEquals(raw.anchors.sc, runBlocking { MapAssets.load("wwii") }.json.anchors.sc)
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
        for (mapId in PLACED) {
            val model = ShippedMap.modelOf(mapId)
            val misses = model.json.anchors.sc.mapNotNull { (id, p) ->
                val rings = rings(model.json, id)
                val d = outlineDistance(rings, p[0], p[1])
                val r = inradius(rings)
                when {
                    model.provinceAt(Offset(p[0], p[1])) != id -> "$id: dot outside its province"
                    d < r - SLACK -> "$id: ${"%.1f".format(d)} px from the outline, the centre is ${"%.1f".format(r)}"
                    else -> null
                }
            }
            assertTrue(misses.isEmpty(), "$mapId: $misses")
        }
    }

    @Test
    fun ancientMediterraneanMovesOnlyItsDotsAndOneName() {
        val raw = MapJsonCodec.decode(File(ShippedMap.dir, "ancientmediterranean/map.json").readText(), placement = null)
        val placed = ShippedMap.decode("ancientmediterranean")
        assertEquals(raw.anchors.unit, placed.anchors.unit, "unit anchors moved")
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

    /** Radius of the largest circle inside the province: an 8-px grid, then 1 px around its best point (a lower bound within about 1 px). */
    private fun inradius(rings: List<IntArray>): Float {
        val xs = rings.flatMap { r -> r.filterIndexed { i, _ -> i % 2 == 0 } }
        val ys = rings.flatMap { r -> r.filterIndexed { i, _ -> i % 2 == 1 } }
        fun best(x0: Float, x1: Float, y0: Float, y1: Float, step: Float, from: Triple<Float, Float, Float>): Triple<Float, Float, Float> {
            var b = from
            var y = y0
            while (y <= y1) {
                var x = x0
                while (x <= x1) {
                    if (inside(rings, x, y)) outlineDistance(rings, x, y).let { if (it > b.third) b = Triple(x, y, it) }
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
        val PLACED = listOf("classical", "ancientmediterranean")
        /** Grid and rounding slack of the check, in map px (about 0.4 dp at the default view). */
        const val SLACK = 2f
    }
}
