package io.github.ray.greatpowers.benchmark

import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The pure geometry of MapZoomPanBenchmark (android/benchmark/src/geometry), compiled into this test source set
 * because the com.android.test benchmark module has no JVM unit tests.
 */
class PinchGeometryTest {
    // The OPPO map area in landscape: 1612 x 720 px, centre (806, 360).
    private val area = Box(0, 0, 1612, 720)
    private fun band(covers: List<Box>, angles: List<Int> = listOf(0, 90)) =
        PinchGeometry.band(area, 806f, 360f, covers, angles, step = 8f, edgeMargin = 24, minSpan = 120f)

    @Test
    fun freeAreaUsesTheLongestLineFromHalfTheShortestSpanToTheEdge() {
        val b = assertNotNull(band(emptyList()))
        assertEquals(0, b.angle)
        assertEquals(60f, b.inner)
        // 806 + 780 = 1586 < 1612 - 24; the next sample (788) reaches 1594.
        assertEquals(780f, b.outer)
    }

    @Test
    fun overlaysOnTheCentreLeaveABandAwayFromIt() {
        // The order arc chips of London lie on the map centre after "Show the whole map".
        val chips = Box(706, 260, 906, 460)
        val b = assertNotNull(band(listOf(chips)))
        assertEquals(0, b.angle)
        // Right: x = 906 is outside (right edge exclusive, like Rect); left: x = 706 is still inside, 698 is not.
        assertEquals(108f, b.inner)
        assertEquals(780f, b.outer)
    }

    @Test
    fun bothSidesMustBeClearAtTheSameDistance() {
        // Covers only the right side: the left side is clear everywhere, but a finger pair needs both.
        val right = Box(1000, 0, 1100, 720)
        val b = assertNotNull(band(listOf(right), angles = listOf(0)))
        // Runs [60, 188] (reach 3.13) and [300, 780] (reach 2.6): the larger reach wins.
        assertEquals(60f, b.inner)
        assertEquals(188f, b.outer)
    }

    @Test
    fun theLineWithTheLargestReachWins() {
        val right = Box(1000, 0, 1100, 720)
        val b = assertNotNull(band(listOf(right), angles = listOf(0, 90)))
        // Vertical: [60, 332], reach 5.5 > 3.13.
        assertEquals(90, b.angle)
        assertEquals(332f, b.outer)
        assertEquals(0f, b.ux, 1e-6f)
        assertEquals(1f, b.uy, 1e-6f)
    }

    @Test
    fun noBandWhenEveryLineIsCovered() {
        assertNull(band(listOf(Box(0, 0, 1612, 720))))
    }

    @Test
    fun partsSplitAPinchTheBandCannotHoldInOne() {
        val b = PinchBand(0, 1f, 0f, 100f, 340f)
        assertEquals(1, PinchGeometry.parts(3f, b))
        assertEquals(1, PinchGeometry.parts(1f / 3f, b))
        assertEquals(1, PinchGeometry.parts(3.4f, b))
        assertEquals(2, PinchGeometry.parts(4f / 0.9f, b))
        assertEquals(2, PinchGeometry.parts(0.9f / 4f, b))
        // Exactly reach^2 needs 2 parts, not 3 from rounding.
        assertEquals(2, PinchGeometry.parts(3.4f * 3.4f, b))
        assertEquals(3, PinchGeometry.parts(3.4f * 3.4f * 1.05f, b))
        assertEquals(1, PinchGeometry.parts(1f, b))
        assertNull(PinchGeometry.parts(2f, PinchBand(0, 1f, 0f, 100f, 100f)))
    }

    @Test
    fun splitPartsMultiplyToTheRatioAndEachFitsTheBand() {
        val b = PinchBand(0, 1f, 0f, 100f, 340f)
        for (ratio in listOf(4f / 0.9f, 0.9f / 4f, 2.2f, 20f, 1f / 20f)) {
            var left = ratio
            var product = 1f
            var count = 0
            while (true) {
                val part = PinchGeometry.nextPart(left, b) ?: break
                val (d0, d1) = PinchGeometry.spans(part, b)
                assertTrue(minOf(d0, d1) / 2 >= b.inner * 0.999f, "ratio $ratio part $part: span $d0 -> $d1 leaves the band")
                assertTrue(maxOf(d0, d1) / 2 <= b.outer * 1.001f, "ratio $ratio part $part: span $d0 -> $d1 leaves the band")
                assertEquals(part, d1 / d0, part * 1e-4f)
                product *= part
                left /= part
                count++
                assertTrue(count <= 10, "ratio $ratio does not end")
            }
            assertEquals(ratio, product, ratio * 1e-4f)
            assertEquals(PinchGeometry.parts(ratio, b), count)
        }
    }

    @Test
    fun nextPartIsNullWhenNothingIsLeft() {
        assertNull(PinchGeometry.nextPart(1f, PinchBand(0, 1f, 0f, 100f, 340f)))
        // Reach 1.2: ln 2 / ln 1.2 = 3.8, so 4 parts of 2^(1/4).
        assertEquals(2f.pow(0.25f), PinchGeometry.nextPart(2f, PinchBand(0, 1f, 0f, 100f, 120f))!!, 1e-6f)
    }

    @Test
    fun spansKeepTheFingersAtTheOuterEndOfTheBand() {
        val b = PinchBand(0, 1f, 0f, 60f, 780f)
        assertEquals(1560f / 4f to 1560f, PinchGeometry.spans(4f, b))
        assertEquals(1560f to 1560f / 4f, PinchGeometry.spans(0.25f, b))
    }

    @Test
    fun wholeNodesKeepOnlyUncutNodesOfTheCommonSize() {
        val nodes = mapOf(
            "province:vie" to Box(822, 276, 982, 436),
            "province:war" to Box(994, 64, 1154, 224),
            "province:hun" to Box(1030, 332, 1190, 492),
            // Compose clips a node to the part its neighbours leave uncovered.
            "province:inn" to Box(758, 396, 762, 444),
            "province:mun" to Box(818, 348, 822, 360),
            // Cut by the right edge, yet almost square.
            "province:bla" to Box(1490, 496, 1612, 620),
            // Square, but clipped to a smaller square.
            "province:trn" to Box(762, 360, 830, 428),
            // Whole, but not inside the area.
            "province:kie" to Box(706, -40, 866, 120),
            "unit:lon" to Box(406, 104, 566, 264),
        )
        val whole = PinchGeometry.wholeNodes(nodes, area)
        assertEquals(setOf("province:vie", "province:war", "province:hun"), whole.keys)
        assertEquals(Pt(902f, 356f), whole["province:vie"])
    }

    @Test
    fun wholeNodesIgnoreSquaresSmallerThanTheNodesAtTheFarthestZoom() {
        val nodes = mapOf(
            "province:a" to Box(100, 100, 260, 260),
            "province:b" to Box(900, 300, 1060, 460),
            // More square slivers than whole nodes.
            "province:s0" to Box(400, 400, 408, 408),
            "province:s1" to Box(420, 400, 428, 408),
            "province:s2" to Box(440, 400, 448, 408),
        )
        assertEquals(setOf("province:a", "province:b"), PinchGeometry.wholeNodes(nodes, area, minSide = 35).keys)
        assertEquals(setOf("province:s0", "province:s1", "province:s2"), PinchGeometry.wholeNodes(nodes, area).keys)
    }

    @Test
    fun nodeSideIsTheCommonSideOfTheWholeNodes() {
        val whole = mapOf("province:a" to Box(0, 0, 36, 36), "province:b" to Box(100, 0, 136, 36), "province:c" to Box(200, 0, 235, 36))
        assertEquals(36, PinchGeometry.nodeSide(whole))
        assertNull(PinchGeometry.nodeSide(emptyMap()))
    }

    @Test
    fun wholeNodesIsEmptyWithoutProvinceNodes() {
        assertTrue(PinchGeometry.wholeNodes(mapOf("unit:lon" to Box(0, 0, 40, 40)), area).isEmpty())
    }

    @Test
    fun zoomPairsAreFarthestApartFirstAndKnownAtBothReadings() {
        val at1x = mapOf("a" to Pt(0f, 0f), "b" to Pt(10f, 0f), "c" to Pt(100f, 0f), "d" to Pt(0f, 50f), "gone" to Pt(300f, 300f))
        val now = mapOf("a" to Pt(0f, 0f), "b" to Pt(40f, 0f), "c" to Pt(400f, 0f), "d" to Pt(0f, 200f), "new" to Pt(900f, 0f))
        val pairs = PinchGeometry.zoomPairs(at1x, now, minDistance = 20f)
        // b-a is 10 px apart at 1x: too short for a precise zoom.
        assertEquals(listOf("c" to "d", "a" to "c", "b" to "c", "b" to "d", "a" to "d"), pairs)
        assertEquals(4f, PinchGeometry.zoom(at1x, now, "a" to "c", farZoom = 1f))
        assertEquals(3.6f, PinchGeometry.zoom(at1x, now, "a" to "c", farZoom = 0.9f), 1e-5f)
    }
}
