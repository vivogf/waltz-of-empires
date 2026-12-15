package io.github.ray.greatpowers.shared.map

import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.GameHandleDto
import io.github.ray.greatpowers.shared.testing.Fixtures
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Shipped classical map.json and the start state from the Go fixtures. */
object ShippedMap {
    /** The shipped maps, one folder per map id. */
    val dir = File("src/commonMain/composeResources/files/maps")
    val file = File(dir, "classical/map.json")

    /** Map [mapId] as the app decodes it ([MapAssets.load]): its map.json with its placement.json, if any, applied. */
    fun decode(mapId: String): MapJson =
        MapJsonCodec.decode(File(dir, "$mapId/map.json").readText(), File(dir, "$mapId/placement.json").takeIf { it.isFile }?.readText())

    /** [decode] as a [MapModel] of [mapId]. */
    fun modelOf(mapId: String): MapModel = MapModel(decode(mapId), mapId)

    val json: MapJson by lazy { decode("classical") }
    val model: MapModel by lazy { MapModel(json) }
    val start by lazy { CoreJson.decodeFromString(GameHandleDto.serializer(), Fixtures.read("new_game_classical_england.json")).state }
}

class MapGeometryTest {
    @Test
    fun pathParserReadsRelativeSubpaths() {
        val rings = parseMapPath("M10 20l5 0l0 5l-5 0zM100 100l1 0l0 1z")
        assertEquals(2, rings.size)
        assertEquals(listOf(10, 20, 15, 20, 15, 25, 10, 25), rings[0].toList())
        assertEquals(listOf(100, 100, 101, 100, 101, 101), rings[1].toList())
    }

    @Test
    fun shippedMapHas75ProvincesWithPathsAndAnchors() {
        val m = ShippedMap.json
        assertEquals(75, m.provinces.size)
        for (p in m.provinces) {
            assertTrue(ShippedMap.model.geometry.provinceRings.getValue(p.id).isNotEmpty(), "no ring for ${p.id}")
            assertNotNull(m.anchors.unit[p.id], "no unit anchor for ${p.id}")
        }
        assertEquals(34, m.anchors.sc.size)
        assertEquals(7, m.powers.size)
    }

    @Test
    fun everyStartUnitHasAnAnchor() {
        val units = ShippedMap.start.units
        assertEquals(22, units.size)
        for (u in units) assertNotNull(ShippedMap.model.unitAnchor(u.province), "no anchor for ${u.province}")
    }

    @Test
    fun italyAustriaIsAPowerBorderAndViennaBudapestIsNot() {
        val g = ShippedMap.model.geometry
        val control = ShippedMap.start.control
        assertEquals(BorderKind.Power, g.borderKind("ven", "tri", control))
        assertEquals(BorderKind.Province, g.borderKind("vie", "bud", control))
        assertEquals(BorderKind.Sea, g.borderKind("adr", "ion", control))
        // Coasts are drawn by the tiles, not by the overlay.
        assertEquals(null, g.borderKind("ven", "adr", control))
    }

    @Test
    fun borderLinesCoverOnlySharedSegments() {
        val lines = ShippedMap.model.geometry.borderLines(ShippedMap.start.control)
        val power = lines.getValue(BorderKind.Power)
        val province = lines.getValue(BorderKind.Province)
        assertTrue(power.isNotEmpty() && province.isNotEmpty() && lines.getValue(BorderKind.Sea).isNotEmpty())
        // With no control at all there is no power border.
        assertTrue(ShippedMap.model.geometry.borderLines(emptyMap()).getValue(BorderKind.Power).isEmpty())
    }

    @Test
    fun gibraltarIsTheMidAtlanticWestMedBorder() {
        assertNotNull(ShippedMap.model.sharedBorderMidpoint("mid", "wes"))
    }

    private val wwii: MapModel by lazy { ShippedMap.modelOf("wwii") }

    /** The wwii board with each power on its home provinces (no start fixture for wwii). */
    private val wwiiControl: Map<String, String> by lazy {
        wwii.json.powers.flatMap { (nation, p) -> p.home.map { it to nation } }.toMap()
    }

    /** Classical at the start and wwii with home control, each on the OPPO (720 px tall) and the emulators (1080 px). */
    private val boards by lazy {
        listOf(
            Triple("classical", ShippedMap.model, ShippedMap.start.control),
            Triple("wwii", wwii, wwiiControl),
        )
    }

    private fun fits(m: MapModel) = listOf(720f / m.height, 1080f / m.height)

    /** Distance from [p] to the segment [a]-[b]. */
    private fun dist(px: Int, py: Int, ax: Int, ay: Int, bx: Int, by: Int): Double {
        val dx = (bx - ax).toDouble()
        val dy = (by - ay).toDouble()
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0.0) 0.0 else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0.0, 1.0)
        return kotlin.math.hypot(px - (ax + t * dx), py - (ay + t * dy))
    }

    /**
     * The largest distance (map pixels) from a vertex of [line] to [simple], which must keep a
     * subsequence of [line]'s vertices with the same end points; -1 when it does not. Each
     * original vertex is measured against the simplified segment that replaced it.
     */
    private fun deviation(line: IntArray, simple: IntArray): Double {
        val n = line.size / 2
        val k = simple.size / 2
        if (k < 2) return -1.0
        // Index in [line] of each simplified vertex, matched in order.
        val at = IntArray(k)
        var i = 0
        for (j in 0 until k) {
            while (i < n && (line[2 * i] != simple[2 * j] || line[2 * i + 1] != simple[2 * j + 1])) i++
            if (i == n) return -1.0
            at[j] = i
            if (j < k - 1) i++
        }
        if (at[0] != 0 || at[k - 1] != n - 1) return -1.0
        var worst = 0.0
        for (j in 0 until k - 1) for (v in at[j]..at[j + 1]) {
            worst = maxOf(worst, dist(line[2 * v], line[2 * v + 1], simple[2 * j], simple[2 * j + 1], simple[2 * j + 2], simple[2 * j + 3]))
        }
        return worst
    }

    @Test
    fun borderRunsCoverTheBorderLinesAndEndAtJunctions() {
        for ((name, m, control) in boards) {
            val g = m.geometry
            val lines = g.borderLines(control)
            val runs = g.borderRuns(control)
            for (kind in BorderKind.entries) {
                fun segments(ls: List<IntArray>) = ls.flatMap { l ->
                    (0 until l.size / 2 - 1).map { i ->
                        val p = l[2 * i] to l[2 * i + 1]
                        val q = l[2 * i + 2] to l[2 * i + 3]
                        if (p.first < q.first || (p.first == q.first && p.second <= q.second)) p to q else q to p
                    }
                }.toSet()
                assertEquals(segments(lines.getValue(kind)), segments(runs.getValue(kind)), "$name $kind: runs and lines cover different segments")
                for (r in runs.getValue(kind)) {
                    for (i in 1 until r.size / 2 - 1) {
                        assertTrue(!g.isJunction(r[2 * i], r[2 * i + 1]), "$name $kind: a run passes a junction at (${r[2 * i]}, ${r[2 * i + 1]})")
                    }
                }
            }
            // Chains pass through junctions (a land border meeting the coast, three provinces meeting): runs split them.
            assertTrue(runs.values.sumOf { it.size } > lines.values.sumOf { it.size }, "$name: no chain was split at a junction")
        }
    }

    /**
     * VAL-BORD-009: every simplified run stays within 0.5 screen pixel of the original at its
     * bucket's lowest zoom (and at its highest), keeps its end points (the junctions), and keeps
     * only original vertices. Prints the vertex counts per bucket for classical and wwii.
     */
    @Test
    fun simplifiedRunsStayWithinHalfAScreenPixelAndKeepTheirEnds() {
        for ((name, m, control) in boards) for (fit in fits(m)) {
            val runs = m.geometry.borderRuns(control)
            val original = runs.values.sumOf { ls -> ls.sumOf { it.size / 2 } }
            val counts = IntArray(BorderBuckets.UPPER.size)
            for (b in BorderBuckets.UPPER.indices) {
                val tol = BorderBuckets.tolerance(b, fit)
                var worstLow = 0.0
                var worstHigh = 0.0
                for ((kind, ls) in runs) for (line in ls) {
                    val s = MapGeometry.simplify(line, tol)
                    val d = deviation(line, s)
                    assertTrue(d >= 0.0, "$name $kind bucket $b: the simplified run lost its ends or left the original vertices")
                    worstLow = maxOf(worstLow, d * fit * BorderBuckets.lowestZoom(b))
                    worstHigh = maxOf(worstHigh, d * fit * BorderBuckets.UPPER[b])
                    counts[b] += s.size / 2
                }
                assertTrue(worstLow <= 0.5 + 1e-3, "$name fit $fit bucket $b: ${worstLow} screen px at its lowest zoom")
                assertTrue(worstHigh <= 0.5 + 1e-3, "$name fit $fit bucket $b: ${worstHigh} screen px at its highest zoom")
            }
            println("border vertices $name fit ${"%.4f".format(fit)}: original $original, buckets ${counts.joinToString()} (upper zooms ${BorderBuckets.UPPER.joinToString()})")
            assertTrue(counts[0] < original, "$name: the coarse bucket simplified nothing")
            assertTrue(counts[0] <= counts[1] && counts[1] <= counts[2], "$name: buckets not from coarse to fine: ${counts.toList()}")
        }
    }

    @Test
    fun simplifyDropsNearlyStraightPointsAndKeepsCorners() {
        // A straight run with a 0.4 px wobble and a 10 px corner.
        val line = intArrayOf(0, 0, 10, 0, 20, 0, 30, 10, 40, 0, 50, 0)
        assertEquals(listOf(0, 0, 20, 0, 30, 10, 40, 0, 50, 0), MapGeometry.simplify(line, 1f).toList())
        assertEquals(listOf(0, 0, 50, 0), MapGeometry.simplify(line, 20f).toList())
        // A closed loop keeps its start and end.
        val loop = intArrayOf(0, 0, 10, 0, 10, 10, 0, 10, 0, 0)
        assertEquals(loop.toList(), MapGeometry.simplify(loop, 1f).toList())
    }

    @Test
    fun borderPathsKeepEveryJunctionInEveryBucketAndEveryRunOnce() {
        for ((name, m, control) in boards) {
            val fit = 720f / m.height
            val runs = m.geometry.borderRuns(control)
            val paths = BorderPaths.build(m.geometry, control, fit)
            for (kind in BorderKind.entries) for (b in BorderBuckets.UPPER.indices) {
                val chunks = paths.chunks(kind, b)
                val drawn = chunks.flatMap { it.lines }
                assertEquals(runs.getValue(kind).size, drawn.size, "$name $kind bucket $b: every run is drawn once")
                val ends = runs.getValue(kind).flatMap { listOf(it[0] to it[1], it[it.size - 2] to it[it.size - 1]) }.toSet()
                val kept = drawn.flatMap { l -> (0 until l.size / 2).map { l[2 * it] to l[2 * it + 1] } }.toSet()
                assertTrue(kept.containsAll(ends), "$name $kind bucket $b: lost ${(ends - kept).take(3)}")
                for (c in chunks) for (l in c.lines) for (i in 0 until l.size / 2) {
                    assertTrue(c.bounds.inflate(0.01f).contains(androidx.compose.ui.geometry.Offset(l[2 * i].toFloat(), l[2 * i + 1].toFloat())), "$name $kind: a chunk's bounds miss its points")
                }
            }
        }
    }
}
