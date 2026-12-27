package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The geometry behind the paper casing on a failed move's open head: the part of a chevron arm
 * that lies inside a political border's ink width, found against the border paths the map draws.
 */
class FailedMoveCasingTest {
    private fun chunk(vararg lines: IntArray): BorderChunk {
        var x0 = Float.MAX_VALUE
        var y0 = Float.MAX_VALUE
        var x1 = -Float.MAX_VALUE
        var y1 = -Float.MAX_VALUE
        for (l in lines) for (i in 0 until l.size / 2) {
            x0 = minOf(x0, l[2 * i].toFloat()); x1 = maxOf(x1, l[2 * i].toFloat())
            y0 = minOf(y0, l[2 * i + 1].toFloat()); y1 = maxOf(y1, l[2 * i + 1].toFloat())
        }
        return BorderChunk(Rect(x0, y0, x1, y1), lines.toList(), Path())
    }

    private fun paths(kind: BorderKind, bucket: Int, vararg lines: IntArray): BorderPaths =
        BorderPaths(mapOf(kind to List(3) { i -> if (i == bucket) listOf(chunk(*lines)) else emptyList() }))

    private fun assertEquals(expected: Float, actual: Float, tol: Float = 1e-3f) =
        assertTrue(abs(expected - actual) <= tol, "expected $expected, got $actual")

    @Test
    fun anArmCrossingAPowerBorderGivesItsOverlapSpan() {
        val border = paths(BorderKind.Power, 0, intArrayOf(0, 100, 400, 100))
        val spans = powerBorderOverlap(Offset(200f, 0f), Offset(200f, 200f), border, listOf(PowerInk(0, 2f)), 1f)
        assertTrue(spans.size == 1, "one crossing: $spans")
        // Distance to the border is at most headRadius 1 + border radius 2 = 3.
        assertEquals(0.485f, spans[0].lo)
        assertEquals(0.515f, spans[0].hi)
    }

    @Test
    fun aParallelArmTouchesAtTheCombinedReachAndMissesBeyondIt() {
        val border = paths(BorderKind.Power, 0, intArrayOf(0, 100, 400, 100))
        val ink = listOf(PowerInk(0, 2f))
        val touching = powerBorderOverlap(Offset(50f, 103f), Offset(350f, 103f), border, ink, 1f)
        assertTrue(touching.size == 1, "touching interval: $touching")
        assertEquals(0f, touching[0].lo)
        assertEquals(1f, touching[0].hi)
        val beyond = powerBorderOverlap(Offset(50f, 103.01f), Offset(350f, 103.01f), border, ink, 1f)
        assertTrue(beyond.isEmpty(), "parallel arm beyond reach: $beyond")
    }

    @Test
    fun collinearAndPartiallyOverlappingArmsAreClipped() {
        val border = paths(BorderKind.Power, 0, intArrayOf(0, 100, 400, 100))
        val ink = listOf(PowerInk(0, 2f))
        val along = powerBorderOverlap(Offset(100f, 100f), Offset(300f, 100f), border, ink, 1f)
        assertTrue(along.size == 1)
        assertEquals(0f, along[0].lo)
        assertEquals(1f, along[0].hi)
        // Starts before the border's end; only the part within reach of the segment counts.
        val clipped = powerBorderOverlap(Offset(-10f, 100f), Offset(10f, 100f), border, ink, 1f)
        assertTrue(clipped.size == 1)
        assertEquals(0.35f, clipped[0].lo)
        assertEquals(1f, clipped[0].hi)
    }

    @Test
    fun degenerateArmAndBorderSegmentsStillCount() {
        val pointBorder = paths(BorderKind.Power, 0, intArrayOf(200, 100, 200, 100))
        val through = powerBorderOverlap(Offset(200f, 0f), Offset(200f, 200f), pointBorder, listOf(PowerInk(0, 2f)), 1f)
        assertTrue(through.size == 1)
        assertEquals(0.485f, through[0].lo)
        assertEquals(0.515f, through[0].hi)
        val lineBorder = paths(BorderKind.Power, 0, intArrayOf(0, 100, 400, 100))
        val pointArm = powerBorderOverlap(Offset(200f, 103f), Offset(200f, 103f), lineBorder, listOf(PowerInk(0, 2f)), 1f)
        assertTrue(pointArm.size == 1)
        assertEquals(0f, pointArm[0].lo)
        assertEquals(1f, pointArm[0].hi)
        val farPoint = powerBorderOverlap(Offset(200f, 104f), Offset(200f, 104f), lineBorder, listOf(PowerInk(0, 2f)), 1f)
        assertTrue(farPoint.isEmpty())
    }

    @Test
    fun onlyTheInkBucketAndPowerKindQueryTheBorderChunks() {
        val bucketOne = paths(BorderKind.Power, 1, intArrayOf(0, 100, 400, 100))
        assertTrue(powerBorderOverlap(Offset(200f, 0f), Offset(200f, 200f), bucketOne, listOf(PowerInk(0, 2f)), 1f).isEmpty())
        assertTrue(powerBorderOverlap(Offset(200f, 0f), Offset(200f, 200f), bucketOne, listOf(PowerInk(1, 2f)), 1f).isNotEmpty())
        val province = paths(BorderKind.Province, 0, intArrayOf(0, 100, 400, 100))
        assertTrue(powerBorderOverlap(Offset(200f, 0f), Offset(200f, 200f), province, listOf(PowerInk(0, 2f)), 1f).isEmpty())
        val sea = paths(BorderKind.Sea, 0, intArrayOf(0, 100, 400, 100))
        assertTrue(powerBorderOverlap(Offset(200f, 0f), Offset(200f, 200f), sea, listOf(PowerInk(0, 2f)), 1f).isEmpty())
    }

    @Test
    fun separateOverlapsAreKeptInOrderAndMergedWhenTheyTouch() {
        val two = paths(BorderKind.Power, 0, intArrayOf(0, 80, 400, 80), intArrayOf(0, 120, 400, 120))
        val spans = powerBorderOverlap(Offset(200f, 0f), Offset(200f, 200f), two, listOf(PowerInk(0, 1f)), 0f)
        assertTrue(spans.size == 2, "two separate crossings: $spans")
        assertEquals(0.395f, spans[0].lo)
        assertEquals(0.405f, spans[0].hi)
        assertEquals(0.595f, spans[1].lo)
        assertEquals(0.605f, spans[1].hi)
    }

    @Test
    fun exactLevelZoomUsesTheDrawnLevelForTheChevronCasing() {
        val zoom = 1.6f
        val fit = 2f
        val density = 1f
        val content = 1024
        val zq = planZoom(zoom)
        assertTrue(zq < zoom, "planZoom should round below exact 1.6: $zq")
        assertTrue(BorderTiles.shares(zoom) == listOf(LevelShare(1, 1f)))
        assertTrue(BorderTiles.shares(zq).map { it.index } == listOf(0, 1))
        val head = headAt(Offset(200f, 397.6f), RESULT_LINE_WIDTH.value * density / zq * 4f)
        val back = head.tip - head.direction * head.length
        val n = Offset(-head.direction.y, head.direction.x) * (head.length * 0.6f)
        assertEquals(head.tip.y, (back + n).y, 1e-3f)
        // Border 2.4 content px below the horizontal arm, in map coordinates (fit 2): y 200, x 96..98.
        val border = BorderPaths(mapOf(BorderKind.Power to List(BorderBuckets.UPPER.size) {
            listOf(chunk(intArrayOf(96, 200, 98, 200)))
        }))
        val ready = levelKeys(1, content).toSet()
        val shares = BorderTiles.shares(zoom)
        val radius = headRadiusAt(zoom, density)
        val localPlan = BorderTiles.plan(ready, shares, Rect(188f, 386f, 204f, 402f), content, content)
        assertTrue(localPlan.isNotEmpty() && localPlan.all { BorderTiles.indexOf(it.key.level) == 1 }, "plan: $localPlan")
        val distance = 2.4f / fit
        val actualReach = radius / fit + BorderTiles.strokeMapPx(BorderKind.Power, fit, 1, density) / 2f
        val oldReach = radius / fit + BorderTiles.strokeMapPx(BorderKind.Power, fit, 0, density) / 2f
        assertTrue(actualReach < distance && distance < oldReach, "actual $actualReach, distance $distance, old $oldReach")
        assertNull(
            failedMoveCasingPathForTiles(head, fit, border, ready, shares, content, content, density, radius),
            "level 1 at exact 1.6 reaches $actualReach, below the arm at $distance",
        )
        val oldInks = BorderTiles.shares(zq).map { share ->
            PowerInk(BorderTiles.bucket(share.index), BorderTiles.strokeMapPx(BorderKind.Power, fit, share.index, density) / 2f)
        }.distinctBy { it.bucket to it.radius }
        assertNotNull(
            failedMoveCasingPath(head, fit, border, oldInks, radius / fit),
            "v1 planZoom formula (~1.587) also picked level 0 and would case this arm (geometric red proof)",
        )
    }

    @Test
    fun localDetailTileReplacesTheBaseFallbackAtTheChevron() {
        val zoom = 4f
        val fit = 2f
        val density = 1f
        val content = 1024
        val zq = planZoom(zoom)
        assertTrue(BorderTiles.shares(zq).map { it.index } == listOf(3))
        val head = headAt(Offset(440f, 299f), 2.5f)
        // Border 1 content px below the horizontal arm, in map coordinates (fit 2): y 150, x 219..220.
        val border = BorderPaths(mapOf(BorderKind.Power to List(BorderBuckets.UPPER.size) {
            listOf(chunk(intArrayOf(219, 150, 220, 150)))
        }))
        val shares = BorderTiles.shares(zoom)
        assertTrue(shares == listOf(LevelShare(3, 1f)))
        val radius = headRadiusAt(zoom, density)
        val local = keyAtPoint(3, Offset(440f, 270f), content)
        val readyBase = BorderTiles.baseKeys(content, content).toSet()
        // Neighbouring detail tiles are ready; only the tile at this head is missing.
        val neighbours = levelKeys(3, content).filter { it != local }.toSet()
        val distance = 1f / fit
        val fallbackReach = radius / fit + BorderTiles.strokeMapPx(BorderKind.Power, fit, 0, density) / 2f
        val detailReach = radius / fit + BorderTiles.strokeMapPx(BorderKind.Power, fit, 3, density) / 2f
        assertTrue(detailReach < distance && distance < fallbackReach, "detail $detailReach, distance $distance, fallback $fallbackReach")
        assertNotNull(
            failedMoveCasingPathForTiles(head, fit, border, readyBase + neighbours, shares, content, content, density, radius),
            "the local base fallback reaches $fallbackReach and must case the arm at $distance",
        )
        val oldInks = BorderTiles.shares(zq).map { share ->
            PowerInk(BorderTiles.bucket(share.index), BorderTiles.strokeMapPx(BorderKind.Power, fit, share.index, density) / 2f)
        }
        assertNull(
            failedMoveCasingPath(head, fit, border, oldInks, radius / fit),
            "v1 planZoom formula used level 3 without readiness and saw no casing (geometric red proof)",
        )
        assertNull(
            failedMoveCasingPathForTiles(head, fit, border, readyBase + neighbours + local, shares, content, content, density, radius),
            "the local level 3 tile reaches $detailReach, below the arm at $distance",
        )
    }

    @Test
    fun aLocalFallbackDoesNotCaseTheReadyNeighboursPartOfTheChevron() {
        val zoom = 4f
        val fit = 2f
        val density = 1f
        val content = 1024
        val head = headAt(Offset(390f, 298.8f), 25f)
        // Border 1.2 content px below the horizontal arm, in map coordinates (fit 2): y 150, x 175..220.
        val border = BorderPaths(mapOf(BorderKind.Power to List(BorderBuckets.UPPER.size) {
            listOf(chunk(intArrayOf(175, 150, 220, 150)))
        }))
        val shares = BorderTiles.shares(zoom)
        val radius = headRadiusAt(zoom, density)
        val readyRight = keyAtPoint(3, Offset(300f, 270f), content)
        val missingLeft = keyAtPoint(3, Offset(400f, 270f), content)
        assertTrue(readyRight != missingLeft)
        // The ready detail tile and every other detail tile but the one under the head are baked.
        val ready = BorderTiles.baseKeys(content, content).toSet() + levelKeys(3, content).filter { it != missingLeft }
        val path = failedMoveCasingPathForTiles(head, fit, border, ready, shares, content, content, density, radius)
        assertNotNull(path, "the missing detail tile's base fallback must case its own part of the arm")
        val bounds = path!!.getBounds()
        assertTrue(bounds.left >= 384f - 0.01f, "base fallback leaked into the ready neighbour tile: $bounds")
        assertTrue(bounds.right <= 390f + 0.01f, "casing goes beyond the chevron tip: $bounds")
        assertNull(
            failedMoveCasingPathForTiles(head, fit, border, ready + missingLeft, shares, content, content, density, radius),
            "with the local level 3 tile ready both parts use detail ink and reach less than the arm distance",
        )
    }

    @Test
    fun armInkReachesTheFallbackEvenWhenItsAxisStaysInTheReadyTile() {
        assertNotNull(casingAtMixedTileSeam(383.5f, 776, armOnRight = false))
    }

    @Test
    fun fallbackInkFullyOutsideTheTileDoesNotCaseTheArm() {
        assertNull(casingAtMixedTileSeam(384.25f, 757, armOnRight = true))
    }

    private fun casingAtMixedTileSeam(armX: Float, borderMapX: Int, armOnRight: Boolean): Path? {
        val zoom = 4f
        val density = 3f
        val fit = 0.5f
        val content = 1024
        // One arm is vertical; the other stays on the same side of the seam at x=384.
        val direction = Offset(if (armOnRight) -0.6f else 0.6f, 1f)
        val head = ResultHead(Offset(armX, 300f), direction / direction.getDistance(), 25f, open = true)
        val line = intArrayOf(borderMapX, 400, borderMapX, 800)
        val border = BorderPaths(mapOf(BorderKind.Power to List(BorderBuckets.UPPER.size) { listOf(chunk(line)) }))
        val missing = keyAtPoint(3, Offset(400f, 280f), content)
        val ready = BorderTiles.baseKeys(content, content).toSet() + levelKeys(3, content).filter { it != missing }
        return failedMoveCasingPathForTiles(
            head, fit, border, ready, BorderTiles.shares(zoom), content, content, density, headRadiusAt(zoom, density),
        )
    }

    private fun headAt(tip: Offset, length: Float): ResultHead {
        val direction = Offset(1f, 0.6f)
        return ResultHead(tip, direction / sqrt(1f + 0.6f * 0.6f), length, open = true)
    }

    private fun headRadiusAt(zoom: Float, density: Float): Float {
        val zq = planZoom(zoom)
        val w = RESULT_LINE_WIDTH.value * density / zq
        val edge = 0.75f * density / zq
        return w / 2f + edge
    }

    private fun levelKeys(index: Int, content: Int): List<TileKey> =
        BorderTiles.window(Rect(0f, 0f, content.toFloat(), content.toFloat()), content, content, index).keys()

    private fun keyAtPoint(index: Int, point: Offset, content: Int): TileKey =
        BorderTiles.window(Rect(point.x, point.y, point.x + 0.01f, point.y + 0.01f), content, content, index).keys().single()

    @Test
    fun aClosedOrFarHeadGetsNoCasingAlongItsArms() {
        val side = paths(BorderKind.Power, 0, intArrayOf(150, 0, 150, 300))
        val ink = listOf(PowerInk(0, 2f))
        val open = ResultHead(Offset(200f, 100f), Offset(1f, 0f), 100f, open = true)
        assertNotNull(failedMoveCasingPath(open, 1f, side, ink, 1f), "arms cross the border")
        assertNull(failedMoveCasingPath(open.copy(open = false), 1f, side, ink, 1f), "a filled head is not outlined")
        // The map's own shaft crosses this border far behind the chevron; only the two arms count.
        val shaftOnly = paths(BorderKind.Power, 0, intArrayOf(50, 0, 50, 200))
        assertNull(failedMoveCasingPath(open, 1f, shaftOnly, ink, 1f), "only the shaft crosses")
        val fit = 2f
        val scaled = ResultHead(open.tip * fit, open.direction, open.length * fit, open = true)
        assertNotNull(failedMoveCasingPath(scaled, fit, side, ink, 1f), "content pixels convert to map pixels")
        assertNull(failedMoveCasingPath(open, 1f, paths(BorderKind.Province, 0, intArrayOf(150, 0, 150, 300)), ink, 1f))
    }
}
