package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset

/**
 * How a border segment between two areas is drawn by the border tiles ([BorderTiles]).
 * Coast segments (land–water) are not drawn: the map tiles carry the coastline.
 */
enum class BorderKind { Province, Power, Sea }

/**
 * Province and decor polygons of one map, plus the shared-segment index used to draw borders.
 * mapgen writes shared borders with identical vertices, so a border between two areas is the
 * set of segments that appear in both polygons.
 */
class MapGeometry(map: MapJson) {
    /** Rings per province id, in map pixels. */
    val provinceRings: Map<String, List<IntArray>> = map.provinces.associate { it.id to parseMapPath(it.path) }

    /**
     * The visual centre of each province ([visualCentre]), worked out on first use (on several
     * threads) and kept with the map: a new language, font scale or screen reuses it.
     */
    val visualCentres: Map<String, Offset?> by lazy {
        val ids = provinceRings.keys.toList()
        val centres = inParts(ids) { part -> part.map { visualCentre(provinceRings.getValue(it)) } }
        ids.indices.associate { ids[it] to centres[it] }
    }

    private val areaIds: List<String> = map.provinces.map { it.id } + map.decor.map { it.id }
    private val areaWater: BooleanArray = BooleanArray(areaIds.size) { i ->
        val kind = if (i < map.provinces.size) map.provinces[i].kind else map.decor[i - map.provinces.size].kind
        kind == "sea" || kind == "lake"
    }
    private val decorStart = map.provinces.size

    /** Every distinct segment: packed endpoints and up to two owning areas (-1 = none). */
    private val segA: IntArray
    private val segB: IntArray
    private val segOwner1: IntArray
    private val segOwner2: IntArray

    init {
        val index = HashMap<Long, Int>()
        val a = IntArrayBuilder()
        val b = IntArrayBuilder()
        val o1 = IntArrayBuilder()
        val o2 = IntArrayBuilder()
        val allRings = map.provinces.map { provinceRings.getValue(it.id) } + map.decor.map { parseMapPath(it.path) }
        allRings.forEachIndexed { area, rings ->
            for (ring in rings) {
                val n = ring.size / 2
                for (k in 0 until n) {
                    val p = pack(ring[2 * k], ring[2 * k + 1])
                    val q = pack(ring[(2 * k + 2) % ring.size], ring[(2 * k + 3) % ring.size])
                    if (p == q) continue
                    val key = segmentKey(p, q)
                    val existing = index[key]
                    if (existing == null) {
                        index[key] = a.size
                        a.add(p); b.add(q); o1.add(area); o2.add(-1)
                    } else if (o1[existing] != area && o2[existing] == -1) {
                        o2[existing] = area
                    }
                }
            }
        }
        segA = a.toIntArray(); segB = b.toIntArray(); segOwner1 = o1.toIntArray(); segOwner2 = o2.toIntArray()
    }

    /** Number of distinct border segments (for tests and diagnostics). */
    val segmentCount: Int get() = segA.size

    /**
     * Border polylines (`x0, y0, x1, y1, …` in map pixels) by kind for the given territory
     * [control] (province id → nation). A land border is a power border when the two sides have
     * different controllers (an uncontrolled side counts as its own owner), otherwise a province
     * border; water–water borders are sea borders.
     */
    fun borderLines(control: Map<String, String>): Map<BorderKind, List<IntArray>> {
        val owner = arrayOfNulls<String>(areaIds.size)
        for (i in 0 until decorStart) owner[i] = control[areaIds[i]]
        val byKind = BorderKind.entries.associateWith { mutableListOf<Int>() }
        for (s in segA.indices) {
            val kind = classify(segOwner1[s], segOwner2[s], owner) ?: continue
            byKind.getValue(kind) += s
        }
        return byKind.mapValues { (_, segs) -> chain(segs) }
    }

    /** Packed points where three or more distinct segments meet: borders, coasts or the map's edge. */
    private val junctions: Set<Int> by lazy {
        val degree = HashMap<Int, Int>()
        for (s in segA.indices) {
            degree[segA[s]] = (degree[segA[s]] ?: 0) + 1
            degree[segB[s]] = (degree[segB[s]] ?: 0) + 1
        }
        degree.filterValues { it >= 3 }.keys
    }

    /** True where three or more segments meet at map point ([x], [y]): two borders, or a border and the coast. */
    fun isJunction(x: Int, y: Int): Boolean = pack(x, y) in junctions

    /**
     * [borderLines] cut at every junction: each run goes from a chain end or junction to the
     * next. Simplifying a run ([simplify]) keeps its ends, so the simplified borders still meet
     * each other and the baked coast where they did.
     */
    fun borderRuns(control: Map<String, String>): Map<BorderKind, List<IntArray>> =
        borderLines(control).mapValues { (_, lines) -> lines.flatMap(::cutAtJunctions) }

    private fun cutAtJunctions(line: IntArray): List<IntArray> {
        val runs = mutableListOf<IntArray>()
        var from = 0
        for (i in 1 until line.size / 2 - 1) {
            if (isJunction(line[2 * i], line[2 * i + 1])) {
                runs += line.copyOfRange(2 * from, 2 * i + 2)
                from = i
            }
        }
        runs += line.copyOfRange(2 * from, line.size)
        return runs
    }

    /** Segments `x1, y1, x2, y2` shared by provinces [a] and [b]; empty when they do not touch. */
    fun sharedBorder(a: String, b: String): List<IntArray> {
        val ia = areaIds.indexOf(a)
        val ib = areaIds.indexOf(b)
        if (ia < 0 || ib < 0) return emptyList()
        return segA.indices
            .filter { (segOwner1[it] == ia && segOwner2[it] == ib) || (segOwner1[it] == ib && segOwner2[it] == ia) }
            .map { intArrayOf(unpackX(segA[it]), unpackY(segA[it]), unpackX(segB[it]), unpackY(segB[it])) }
    }

    /** Kind of the border between provinces [a] and [b] under [control], or null when it is not drawn or they do not touch. */
    fun borderKind(a: String, b: String, control: Map<String, String>): BorderKind? {
        val ia = areaIds.indexOf(a)
        val ib = areaIds.indexOf(b)
        if (ia < 0 || ib < 0 || sharedBorder(a, b).isEmpty()) return null
        val owner = arrayOfNulls<String>(areaIds.size)
        for (i in 0 until decorStart) owner[i] = control[areaIds[i]]
        return classify(ia, ib, owner)
    }

    private fun classify(p: Int, q: Int, owner: Array<String?>): BorderKind? {
        if (q < 0) return null
        val wp = areaWater[p]
        val wq = areaWater[q]
        return when {
            wp && wq -> BorderKind.Sea
            wp || wq -> null
            owner[p] != owner[q] -> BorderKind.Power
            else -> BorderKind.Province
        }
    }

    /** Joins segments that share endpoints into polylines, so a border is one stroke, not many. */
    private fun chain(segs: List<Int>): List<IntArray> {
        if (segs.isEmpty()) return emptyList()
        val at = HashMap<Int, MutableList<Int>>()
        for (s in segs) {
            at.getOrPut(segA[s]) { mutableListOf() } += s
            at.getOrPut(segB[s]) { mutableListOf() } += s
        }
        val used = HashSet<Int>()
        val lines = mutableListOf<IntArray>()
        fun walk(from: Int, out: ArrayDeque<Int>, atEnd: Boolean) {
            var point = from
            while (true) {
                val next = at[point]?.firstOrNull { it !in used } ?: return
                used += next
                point = if (segA[next] == point) segB[next] else segA[next]
                if (atEnd) out.addLast(point) else out.addFirst(point)
            }
        }
        for (s in segs) {
            if (s in used) continue
            used += s
            val pts = ArrayDeque<Int>()
            pts.addLast(segA[s]); pts.addLast(segB[s])
            walk(segB[s], pts, atEnd = true)
            walk(segA[s], pts, atEnd = false)
            val line = IntArray(pts.size * 2)
            pts.forEachIndexed { i, p -> line[2 * i] = unpackX(p); line[2 * i + 1] = unpackY(p) }
            lines += line
        }
        return lines
    }

    companion object {
        private const val BIAS = 32768

        internal fun pack(x: Int, y: Int): Int = ((x + BIAS) shl 16) or (y + BIAS)
        internal fun unpackX(p: Int): Int = (p ushr 16) - BIAS
        internal fun unpackY(p: Int): Int = (p and 0xFFFF) - BIAS

        /**
         * [line] (`x0, y0, x1, y1, …`) with the vertices dropped that lie within [tolerance] map
         * pixels of the line that is left (Douglas–Peucker). The end points always stay; every
         * vertex that stays is one of [line]'s.
         */
        fun simplify(line: IntArray, tolerance: Float): IntArray {
            val n = line.size / 2
            if (n <= 2) return line.copyOf()
            val keep = BooleanArray(n)
            keep[0] = true
            keep[n - 1] = true
            val spans = ArrayDeque<Pair<Int, Int>>()
            spans.addLast(0 to n - 1)
            while (spans.isNotEmpty()) {
                val (a, b) = spans.removeLast()
                var worst = -1f
                var at = -1
                for (i in a + 1 until b) {
                    val d = distanceToSegment(line[2 * i], line[2 * i + 1], line[2 * a], line[2 * a + 1], line[2 * b], line[2 * b + 1])
                    if (d > worst) {
                        worst = d
                        at = i
                    }
                }
                if (at >= 0 && worst > tolerance) {
                    keep[at] = true
                    spans.addLast(a to at)
                    spans.addLast(at to b)
                }
            }
            val out = IntArray(2 * keep.count { it })
            var j = 0
            for (i in 0 until n) if (keep[i]) {
                out[j++] = line[2 * i]
                out[j++] = line[2 * i + 1]
            }
            return out
        }

        private fun distanceToSegment(px: Int, py: Int, ax: Int, ay: Int, bx: Int, by: Int): Float {
            val dx = (bx - ax).toFloat()
            val dy = (by - ay).toFloat()
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0f, 1f)
            val ex = px - (ax + t * dx)
            val ey = py - (ay + t * dy)
            return kotlin.math.sqrt(ex * ex + ey * ey)
        }
        private fun segmentKey(p: Int, q: Int): Long {
            val lo = minOf(p, q)
            val hi = maxOf(p, q)
            return (lo.toLong() shl 32) or (hi.toLong() and 0xFFFFFFFFL)
        }
    }
}

private class IntArrayBuilder {
    private var data = IntArray(1024)
    var size = 0
        private set

    operator fun get(i: Int) = data[i]
    operator fun set(i: Int, v: Int) {
        data[i] = v
    }

    fun add(v: Int) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = v
    }

    fun toIntArray(): IntArray = data.copyOf(size)
}
