package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The name layout's shortcuts give what the plain computations give, bit for bit, on the busiest
 * shipped maps: [ProvinceLabelLayout.AlongEdges] (edges in bands, only the crossings inside a
 * segment sorted, segments off a band's edges skipped) against every edge of the outline sorted;
 * [ProvinceLabelLayout.Obstacles] (each test looks only as far as its pieces reach) against one
 * cell holding every piece; the places a name with no free place may step to, walked or read
 * whole, against the whole grid sorted by distance.
 */
class NameLayoutShortcutsTest {
    private val maps = listOf("wwii", "civilwar", "classical")

    private fun requests(mapId: String): Pair<MapModel, List<LabelRequest>> {
        val model = NameInk.model(mapId)
        val texts = model.json.provinces.associate { it.id to NameInk.text(mapId, it, NameInk.ru) }
        return model to provinceLabelRequests(model, { texts.getValue(it.id) }, NameInk::widthEm)
    }

    /** How much of the segment [u0]..[u1] along [angleDeg] from [p] lies inside [rings]: every crossing, sorted, paired. */
    private fun plainInside(rings: List<IntArray>, p: Offset, angleDeg: Float, u0: Float, u1: Float): Float {
        val a = angleDeg * ProvinceLabelLayout.DEG
        val c = cos(a)
        val s = sin(a)
        val xs = ArrayList<Float>()
        for (ring in rings) for (k in 0 until ring.size / 2) {
            val ax = ring[2 * k] - p.x
            val ay = ring[2 * k + 1] - p.y
            val bx = ring[(2 * k + 2) % ring.size] - p.x
            val by = ring[(2 * k + 3) % ring.size] - p.y
            val av = -ax * s + ay * c
            val bv = -bx * s + by * c
            if ((av > 0f) == (bv > 0f)) continue
            val au = ax * c + ay * s
            val bu = bx * c + by * s
            xs += au + (bu - au) * av / (av - bv)
        }
        xs.sort()
        var len = 0f
        var k = 0
        while (k + 1 < xs.size) {
            val lo = max(xs[k], u0)
            val hi = min(xs[k + 1], u1)
            if (hi > lo) len += hi - lo
            k += 2
        }
        return len
    }

    @Test
    fun bandedEdgesGiveTheInsideLengthsAndChordsOfEveryEdge() {
        val rnd = Random(5)
        var checked = 0
        val wrong = ArrayList<String>()
        for (mapId in maps) {
            val (_, reqs) = requests(mapId)
            for (r in reqs) {
                if (r.rings.isEmpty()) continue
                var x0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
                for (ring in r.rings) for (k in 0 until ring.size / 2) {
                    x0 = min(x0, ring[2 * k].toFloat()); x1 = max(x1, ring[2 * k].toFloat())
                    y0 = min(y0, ring[2 * k + 1].toFloat()); y1 = max(y1, ring[2 * k + 1].toFloat())
                }
                val w = x1 - x0
                val h = y1 - y0
                for (angle in listOf(0f, 90f, 37.5f, r.tilt)) {
                    val edges = r.along(angle)
                    repeat(60) {
                        val p = Offset(x0 - 0.3f * w + rnd.nextFloat() * 1.6f * w, y0 - 0.3f * h + rnd.nextFloat() * 1.6f * h)
                        val hw = (0.02f + rnd.nextFloat() * 0.8f) * max(w, h)
                        val off = (rnd.nextFloat() - 0.5f) * hw
                        val u0 = -hw + off
                        val u1 = hw + off
                        val plain = plainInside(r.rings, p, angle, u0, u1)
                        val banded = edges.insideLength(p, u0, u1)
                        if (plain.toRawBits() != banded.toRawBits()) wrong += "$mapId ${r.id} $angle $p [$u0, $u1]: inside $banded, every edge $plain"
                        if (edges.most(p, u0, u1) < banded) wrong += "$mapId ${r.id} $angle $p: bound ${edges.most(p, u0, u1)} under $banded"
                        val chord = ProvinceLabelLayout.chord(r.rings, p, angle)
                        if (chord.toRawBits() != edges.chord(p).toRawBits()) wrong += "$mapId ${r.id} $angle $p: chord ${edges.chord(p)}, every edge $chord"
                        checked++
                    }
                }
            }
        }
        assertTrue(checked > 50_000, "$checked segments")
        assertTrue(wrong.isEmpty(), "${wrong.size} of $checked differ:\n" + wrong.take(20).joinToString("\n"))
    }

    @Test
    fun segmentEndsOnACrossingGiveTheSameInsideLength() {
        // A square with a square hole and a notch, so a line meets 2, 4 or 6 edges; integer corners
        // put crossings exactly on segment ends.
        val outer = intArrayOf(0, 0, 100, 0, 100, 100, 60, 100, 60, 80, 40, 80, 40, 100, 0, 100)
        val hole = intArrayOf(20, 20, 30, 20, 30, 30, 20, 30)
        val r = LabelRequest("t", Offset(50f, 50f), listOf(outer, hole), 1f, false, emptyList())
        val ends = listOf(-100f, -60f, -50f, -40f, -30f, -25f, -20f, 0f, 10f, 20f, 30f, 40f, 50f, 60f, 100f)
        val wrong = ArrayList<String>()
        for (y in listOf(0f, 25f, 50f, 80f, 90f, 100f)) for (x in listOf(0f, 20f, 25f, 50f, 60f, 100f)) {
            val p = Offset(x, y)
            for (angle in listOf(0f, 90f)) {
                val edges = r.along(angle)
                for (u0 in ends) for (u1 in ends) {
                    val plain = plainInside(r.rings, p, angle, u0, u1)
                    val banded = edges.insideLength(p, u0, u1)
                    if (plain.toRawBits() != banded.toRawBits()) wrong += "$p $angle [$u0, $u1]: $banded, every edge $plain"
                }
                val chord = ProvinceLabelLayout.chord(r.rings, p, angle)
                if (chord.toRawBits() != edges.chord(p).toRawBits()) wrong += "$p $angle: chord ${edges.chord(p)}, every edge $chord"
            }
        }
        assertTrue(wrong.isEmpty(), "${wrong.size} differ:\n" + wrong.take(20).joinToString("\n"))
    }

    @Test
    fun obstaclesLookAsFarAsEveryPieceReaches() {
        val rnd = Random(9)
        var hits = 0
        var marks = 0
        var checked = 0
        for (mapId in maps) {
            val (model, reqs) = requests(mapId)
            val w = model.width.toFloat()
            val h = model.height.toFloat()
            val fitDp = NameInk.fitDp(model)
            val idOf = reqs.withIndex().associate { (i, r) -> r.id to i }
            val reach = ProvinceLabelLayout.Reach(fitDp)
            val nodes = model.json.anchors.unit.keys.toList()
            val dislodged = List(40) { nodes.random(rnd) }
            val sets = listOf(provinceLabelObstacles(model), boardPieces(model, nodes.filter { rnd.nextFloat() < 0.4f }, dislodged))
            for (pieces in sets) {
                val whole = ProvinceLabelLayout.Obstacles(pieces, ProvinceLabelLayout.Grid(w, h, 2f * max(w, h)), reach) { idOf[it] ?: -1 }
                for (cellDp in listOf(4f, 16f, 64f)) {
                    val cells = ProvinceLabelLayout.Obstacles(pieces, ProvinceLabelLayout.Grid(w, h, cellDp / fitDp), reach) { idOf[it] ?: -1 }
                    repeat(4000) {
                        val near = pieces.random(rnd).at
                        val ring = 2f * reach.ring
                        val c = Offset(near.x + (rnd.nextFloat() - 0.5f) * 6f * ring, near.y + (rnd.nextFloat() - 0.5f) * 6f * ring)
                        val b = ProvinceLabelLayout.Box(c, (0.1f + 2f * rnd.nextFloat()) * ring, (0.1f + rnd.nextFloat()) * ring, if (rnd.nextBoolean()) 0f else rnd.nextFloat() * 180f)
                        val self = if (rnd.nextBoolean()) idOf[pieces.random(rnd).province] ?: -1 else -1
                        val hit = whole.hitsPiece(self, b)
                        val mark = whole.touchesMark(b)
                        assertEquals(hit, cells.hitsPiece(self, b), "$mapId cells $cellDp dp: hitsPiece at $c")
                        assertEquals(mark, cells.touchesMark(b), "$mapId cells $cellDp dp: touchesMark at $c")
                        if (hit) hits++
                        if (mark) marks++
                        checked++
                    }
                }
            }
        }
        // The boxes must meet pieces and marks often, or the test proves nothing.
        assertTrue(hits > checked / 10 && marks > checked / 50, "$hits pieces and $marks marks met in $checked boxes")
    }

    /** [ProvinceLabelLayout.asideSpots] the plain way: the whole grid sorted by distance, then each place's share. */
    private fun plainAside(r: LabelRequest, p: LabelPlacement, fitDp: Float, mapW: Float, mapH: Float): List<Offset> {
        val hw = p.halfW
        val hh = p.halfH
        val room = ProvinceLabelLayout.ASIDE_PIECES * 2f * ProvinceLabelLayout.Reach(fitDp).ring
        val step = ProvinceLabelLayout.ASIDE_STEP * hh
        val nu = ((hw + room) / step).toInt().coerceAtMost(ProvinceLabelLayout.ASIDE_MAX_STEPS)
        val nv = ((hh + room) / step).toInt().coerceAtMost(ProvinceLabelLayout.ASIDE_MAX_STEPS)
        val u = ArrayList<Float>()
        val v = ArrayList<Float>()
        for (j in -nu..nu) for (k in -nv..nv) if (j != 0 || k != 0) {
            u += j * step
            v += k * step
        }
        val a = p.angleDeg * ProvinceLabelLayout.DEG
        val ux = cos(a)
        val uy = sin(a)
        val order = u.indices.sortedWith(compareBy<Int> { hypot(u[it], v[it]) }.thenBy { it })
        val good = ArrayList<Offset>()
        val rest = ArrayList<Pair<Offset, Float>>()
        for (i in order) {
            val at = Offset(p.center.x + u[i] * ux - v[i] * uy, p.center.y + u[i] * uy + v[i] * ux)
            if (!ProvinceLabelLayout.Box(at, hw, hh, p.angleDeg).inside(mapW, mapH)) continue
            val share = ProvinceLabelLayout.insideShare(r, at, p.size, p.angleDeg)
            if (share >= ProvinceLabelLayout.ASIDE_SHARE) good += at else if (share >= ProvinceLabelLayout.ASIDE_MIN_SHARE) rest += at to share
        }
        return good + rest.sortedByDescending { it.second }.map { it.first }
    }

    @Test
    fun aNameWithNoFreePlaceStepsToThePlacesOfTheWholeGrid() {
        var names = 0
        var places = 0
        for (mapId in maps) {
            val (model, reqs) = requests(mapId)
            val w = model.width.toFloat()
            val h = model.height.toFloat()
            val fitDp = NameInk.fitDp(model)
            val req = reqs.associateBy { it.id }
            fun layout() = ProvinceLabelLayout.place(reqs, provinceLabelObstacles(model), w, h, fitDp, 1f).filter { it.place == NamePlace.NoRoom }
            val walked = layout()
            val read = layout()
            val half = layout()
            assertTrue(walked.isNotEmpty(), "$mapId: no name without a free place to check")
            for (i in walked.indices) {
                val p = walked[i]
                val plain = plainAside(req.getValue(p.id), p, fitDp, w, h)
                assertEquals(plain, p.aside.iterator().asSequence().toList(), "$mapId ${p.id}: walked")
                assertEquals(plain, p.aside.toList(), "$mapId ${p.id}: walked again")
                assertEquals(plain, List(read[i].aside.size) { read[i].aside[it] }, "$mapId ${p.id}: read whole")
                // A walk that stops early, then the whole list.
                assertEquals(plain.take(3), half[i].aside.iterator().asSequence().take(3).toList(), "$mapId ${p.id}: walked partly")
                assertEquals(plain, List(half[i].aside.size) { half[i].aside[it] }, "$mapId ${p.id}: read whole after a partial walk")
                names++
                places += plain.size
            }
        }
        // Was 5 000 places: pieces reserved at 3.4× (not 2.2×) leave fewer names without a free place (queue 8).
        assertTrue(names > 100 && places > 3_000, "$names names, $places places")
    }
}
