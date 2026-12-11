package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The border tiles (architecture §6.1): the three border kinds baked at the level zooms 1, 1.6,
 * 2.5 and 4, exact on screen when the live zoom equals a level, crossfaded between two levels
 * by the live zoom without lightening the line, and never a hole while tiles still bake.
 */
class BorderTilesTest {
    // The OPPO (map area 720 px tall, density 2.0) and the emulators (1080 px, density 2.625), classical map.
    private val screens = listOf(720f / 3835f to 2f, 1080f / 3835f to 2.625f)
    private val wantDp = mapOf(BorderKind.Sea to 0.8f, BorderKind.Province to 1f, BorderKind.Power to 3f)

    /** VAL-BORD-001: level L is baked so that each kind is exactly its width on screen at live zoom L. */
    @Test
    fun eachLevelIsBakedAtTheExactScreenWidthOfItsZoom() {
        assertEquals(listOf(1f, 1.6f, 2.5f, 4f), BorderTiles.LEVELS.toList())
        for ((fit, density) in screens) for (i in BorderTiles.LEVELS.indices) for ((kind, dp) in wantDp) {
            val screen = BorderTiles.strokeMapPx(kind, fit, i, density) * fit * BorderTiles.LEVELS[i]
            assertEquals(dp * density, screen, 0.01f, "$kind at level ${BorderTiles.LEVELS[i]}, density $density")
        }
    }

    /** VAL-BORD-001: which levels a zoom draws, and their weights. */
    @Test
    fun theLiveZoomPicksOneLevelAtALevelZoomAndTwoBetween() {
        // At and below level 1 (the table view at 0.9x too): level 1 only.
        for (z in listOf(MapViewport.TABLE_MIN_ZOOM, 0.95f, 1f)) assertEquals(listOf(LevelShare(0, 1f)), BorderTiles.shares(z), "zoom $z")
        // At a level zoom: that level only.
        for (i in BorderTiles.LEVELS.indices) assertEquals(listOf(LevelShare(i, 1f)), BorderTiles.shares(BorderTiles.LEVELS[i]))
        // Between two levels: both, weights summing to 1, from (1, 0) at the lower to (0, 1) at the upper, monotone.
        for (a in 0 until BorderTiles.LEVELS.lastIndex) {
            val la = BorderTiles.LEVELS[a]
            val lb = BorderTiles.LEVELS[a + 1]
            var last = 0f
            for (k in 1 until 200) {
                val z = la + (lb - la) * k / 200f
                val s = BorderTiles.shares(z)
                assertEquals(listOf(a, a + 1), s.map { it.index }, "zoom $z")
                assertEquals(1f, s.sumOf { it.weight.toDouble() }.toFloat(), 1e-5f, "weights at $z")
                val t = s[1].weight
                assertTrue(t > last && t < 1f, "upper weight $t at $z after $last")
                last = t
            }
            assertTrue(BorderTiles.shares(la + 1e-3f)[1].weight < 0.01f)
            assertTrue(BorderTiles.shares(lb - 1e-3f)[1].weight > 0.99f)
            // The crossfade midpoint is the geometric mean of the two levels.
            assertEquals(0.5f, BorderTiles.shares(sqrt(la * lb))[1].weight, 1e-4f)
        }
    }

    /** VAL-BORD-002 (1): mid-gesture, the levels and weights follow the live zoom, not the settled one. */
    @Test
    fun levelsFollowTheLiveZoomBeforeTheGestureSettles() {
        val vp = MapViewport(4096, 3835, table = true).apply { resize(1612f, 720f) }
        assertEquals(listOf(LevelShare(0, 1f)), BorderTiles.shares(vp))
        // A pinch in steps, the fingers never lifted: 0.9 -> 1.35 -> 2.43 -> 3.57.
        for (step in listOf(1.5f, 1.8f, 1.47f)) {
            vp.gesture(Offset(800f, 360f), Offset.Zero, step)
            assertTrue(abs(vp.settled.zoom - vp.zoom) > 0.1f, "the gesture has not settled")
            assertEquals(BorderTiles.shares(vp.zoom), BorderTiles.shares(vp))
            assertTrue(BorderTiles.shares(vp) != BorderTiles.shares(vp.settled.zoom), "at ${vp.zoom}: the settled zoom ${vp.settled.zoom} gives the same levels")
        }
        assertTrue(vp.zoom > 3.5f, "the pinch reached ${vp.zoom}")
    }

    /** VAL-BORD-005, VAL-BORD-009: each level's geometry stays within half a screen pixel up to the next level, where it hands over. */
    @Test
    fun eachLevelUsesTheBucketOfTheHighestZoomItIsShownAt() {
        assertEquals(listOf(0, 1, 2, 2), BorderTiles.LEVELS.indices.map(BorderTiles::bucket))
        for (i in BorderTiles.LEVELS.indices) {
            val shownUpTo = BorderTiles.LEVELS[minOf(i + 1, BorderTiles.LEVELS.lastIndex)]
            assertTrue(BorderBuckets.UPPER[BorderTiles.bucket(i)] >= shownUpTo, "level ${BorderTiles.LEVELS[i]} is shown up to $shownUpTo")
        }
    }

    // OPPO A17 in landscape: fit-screen content 769 × 720 content pixels.
    private val w = 769
    private val h = 720

    /** The share of the frame each sample point of [visible] gets from [plan] (1 = the full line, 0 = a hole). */
    private fun weightAt(plan: List<BorderDraw>, p: Offset): Float = plan.filter { d ->
        OverlayTiles.contentRect(d.key).contains(p) && (d.clip?.contains(p) ?: true)
    }.sumOf { it.weight.toDouble() }.toFloat()

    private fun samples(visible: Rect, n: Int = 40): List<Offset> = (0 until n).flatMap { i ->
        (0 until n).map { j -> Offset(visible.left + visible.width * (i + 0.5f) / n, visible.top + visible.height * (j + 0.5f) / n) }
    }

    private fun keys(visible: Rect, zoom: Float): Set<TileKey> =
        BorderTiles.shares(zoom).flatMap { BorderTiles.window(visible, w, h, it.index).keys() }.toSet()

    /** VAL-BORD-002 (2): a tile not baked yet is replaced by the nearest ready level for its area. */
    @Test
    fun aTileNotReadyIsReplacedByTheNearestReadyLevel() {
        // At 2.0x on the OPPO the screen shows 806 x 360 screen px = 403 x 180 content px.
        val visible = Rect(200f, 200f, 603f, 380f)
        val base = BorderTiles.baseKeys(w, h).toSet()
        val l16 = BorderTiles.window(visible, w, h, 1).keys()
        val l25 = BorderTiles.window(visible, w, h, 2).keys()
        val missing = l25.first()
        val ready = base + l16 + l25 - missing
        val plan = BorderTiles.plan(ready, BorderTiles.shares(2f), visible, w, h)
        assertTrue(plan.all { it.key in ready }, "only ready tiles are drawn")
        // The missing 2.5x area is drawn from the 1.6x tiles (the nearest level), clipped to it, with the 2.5x weight.
        val stand = plan.filter { it.clip != null }
        assertTrue(stand.isNotEmpty() && stand.all { it.key.level == BorderTiles.levelKey(1) }, "stand-ins: $stand")
        assertEquals(BorderTiles.shares(2f)[1].weight, stand.first().weight, 1e-6f)
        val gap = OverlayTiles.contentRect(missing).intersect(visible)
        for (p in samples(visible)) assertEquals(1f, weightAt(plan, p), 1e-4f, "point $p (gap $gap)")
        // With only level 1 baked (just after a board change) every visible point still gets the full line.
        val planBase = BorderTiles.plan(base, BorderTiles.shares(2f), visible, w, h)
        assertTrue(planBase.all { it.key.level == BorderTiles.levelKey(0) })
        for (p in samples(visible)) assertEquals(1f, weightAt(planBase, p), 1e-4f, "base only, point $p")
    }

    /** No hole anywhere in view, for a pinch 0.9x -> 4x -> 0.9x and a pan at 4x, whatever is still baking. */
    @Test
    fun everyVisiblePointGetsTheWholeLineWhileTilesBake() {
        val vp = MapViewport(4096, 3835, table = true).apply { resize(1612f, 720f) }
        val cw = vp.fitWidth.roundToInt()
        val ch = vp.fitHeight.roundToInt()
        val base = BorderTiles.baseKeys(cw, ch).toSet()
        var ready = base
        var step = 0
        fun check() {
            val visible = BorderTiles.visibleContent(vp, cw, ch)
            val plan = BorderTiles.plan(ready, BorderTiles.shares(vp), visible, cw, ch)
            for (p in samples(visible, 24)) assertEquals(1f, weightAt(plan, p), 1e-4f, "zoom ${vp.zoom} step $step point $p")
            // Half of what this frame wants gets baked before the next frame.
            val want = BorderTiles.shares(vp).flatMap { BorderTiles.window(visible, cw, ch, it.index).keys() }
            ready = ready + want.filterIndexed { i, _ -> i % 2 == step % 2 }
            step++
        }
        repeat(30) { vp.gesture(Offset(900f, 400f), Offset.Zero, 1.05f); check() }
        repeat(30) { vp.gesture(Offset(500f, 300f), Offset.Zero, 1f / 1.05f); check() }
        repeat(6) { vp.gesture(Offset(800f, 360f), Offset.Zero, 1.3f); check() }
        repeat(8) { vp.gesture(Offset(800f, 360f), Offset(-150f, -90f), 1f); check() }
    }

    private fun bytes(keys: Collection<TileKey>, cw: Int, ch: Int): Long = keys.distinct().sumOf { k ->
        val (tw, th) = OverlayTiles.tileSize(cw, ch, k.level, k.x, k.y)
        tw.toLong() * th * 4
    }

    /**
     * The level ahead is baked only at a level zoom (between two levels the drawn upper or lower one
     * is ahead already), and only while it fits in the cap with the drawn and base tiles: a zoom
     * just past 1.6 must not want three whole levels at once.
     */
    @Test
    fun theLevelAheadIsBakedOnlyAtALevelZoomAndWithinTheCap() {
        val visible = Rect(200f, 200f, 603f, 380f)
        fun levels(z: Float, dir: Int) = BorderTiles.wanted(visible, z, dir, w, h).map { BorderTiles.indexOf(it.level) }.toSet()
        assertEquals(setOf(1, 2), levels(1.6f, 1))
        assertEquals(setOf(0, 1), levels(1.6f, -1))
        assertEquals(setOf(1), levels(1.6f, 0))
        assertEquals(setOf(1, 2), levels(1.61f, 1))
        assertEquals(setOf(1, 2), levels(2.49f, -1))
        // Every screen, classical map, every zoom, pan and direction: the level ahead never takes base +
        // wanted over the cap. On the OPPO the drawn levels alone fit too (bigger screens can exceed it).
        for ((sw, sh) in listOf(1612f to 720f, 720f to 1612f, 2400f to 1080f, 1080f to 2400f, 2560f to 1600f)) {
            val vp = MapViewport(4096, 3835, table = true).apply { resize(sw, sh) }
            val cw = vp.fitWidth.roundToInt()
            val ch = vp.fitHeight.roundToInt()
            val base = BorderTiles.baseKeys(cw, ch)
            var z = 0.9f
            while (z <= 4f) {
                for (gx in 0..4) for (gy in 0..4) for (dir in listOf(-1, 1)) {
                    val s = cw * gx / 4f
                    val t = ch * gy / 4f
                    // The view shows the viewport, wider or taller than the fitted content, divided by the zoom.
                    val half = Size(sw / z / 2f, sh / z / 2f)
                    val visible = Rect(s - half.width, t - half.height, s + half.width, t + half.height).intersect(Rect(0f, 0f, cw.toFloat(), ch.toFloat()))
                    val wanted = BorderTiles.wanted(visible, z, dir, cw, ch)
                    val drawn = BorderTiles.wanted(visible, z, 0, cw, ch)
                    val total = bytes(base + wanted, cw, ch)
                    assertTrue(total <= BorderTiles.MAX_BYTES || wanted.size == drawn.size, "${sw}x$sh zoom $z: ${total shr 20} MiB")
                    if (maxOf(sw, sh) <= 1612f) assertTrue(bytes(base + drawn, cw, ch) <= BorderTiles.MAX_BYTES, "${sw}x$sh zoom $z: drawn levels alone over the cap")
                }
                z += 0.01f
            }
        }
    }

    private val density = 2.625f
    private val fit = 0.25f

    // A straight power border across a 4096 x 4096 map, slightly off the pixel grid.
    private val paths: BorderPaths = run {
        val line = intArrayOf(0, 2001, 4096, 2003)
        val chunk = BorderChunk(Rect(0f, 2001f, 4096f, 2003f), listOf(line), MapModel.polylinesPath(listOf(line)))
        BorderPaths(mapOf(BorderKind.Power to List(BorderBuckets.UPPER.size) { listOf(chunk) }))
    }
    private val content = 1024

    /** The ink across the line at zoom [zoom]: per screen column of a 160 px wide shot, darkness on white. */
    private fun profileAt(zoom: Float, naive: Boolean = false): List<FloatArray> {
        val centre = Offset(512f, 500.5f)
        val half = 80f
        val visible = Rect(centre.x - half / zoom, centre.y - half / zoom, centre.x + half / zoom, centre.y + half / zoom)
        val shares = BorderTiles.shares(zoom)
        val keys = shares.flatMap { BorderTiles.window(visible, content, content, it.index).keys() } + BorderTiles.baseKeys(content, content)
        val tiles = keys.distinct().associateWith { BorderTiles.bake(it, paths, fit, content, content, Density(density)) }
        val plan = BorderTiles.plan(tiles.keys, shares, visible, content, content)
        val image = ImageBitmap(160, 160)
        CanvasDrawScope().draw(Density(density), LayoutDirection.Ltr, Canvas(image), Size(160f, 160f)) {
            drawRect(Color.White)
            translate(half, half) {
                scale(zoom, zoom, pivot = Offset.Zero) {
                    translate(-centre.x, -centre.y) {
                        if (naive) drawNaive(tiles, plan) else drawBorderTiles(tiles, plan, visible)
                    }
                }
            }
        }
        val px: PixelMap = image.toPixelMap()
        return (20 until 140 step 10).map { x ->
            FloatArray(160) { y -> px[x, y].let { 1f - (it.red + it.green + it.blue) / 3f } }
        }
    }

    /** Two semi-transparent rasters drawn one over the other: the blend the bake must not use. */
    private fun DrawScope.drawNaive(tiles: Map<TileKey, ImageBitmap>, plan: List<BorderDraw>) {
        for (d in plan) {
            val z = OverlayTiles.zoomOf(d.key.level)
            scale(1f / z, 1f / z, pivot = Offset.Zero) {
                drawImage(tiles.getValue(d.key), topLeft = Offset(d.key.x * OverlayTiles.TILE.toFloat(), d.key.y * OverlayTiles.TILE.toFloat()), alpha = d.weight)
            }
        }
    }

    private fun peak(columns: List<FloatArray>): Float = columns.map { c -> c.max() }.sorted()[columns.size / 2]

    /** Ink width: summed darkness across the line over its peak darkness (contract Conventions). */
    private fun inkWidth(columns: List<FloatArray>): Float = columns.map { c -> c.sum() / c.max() }.sorted()[columns.size / 2]

    /**
     * VAL-BORD-002 (3), VAL-BORD-001: the composited power border keeps its darkness at the crossfade
     * midpoints (at least 85 % of the at-level value; two plain α 0.9 rasters give about 78 %), is exact
     * at the level zooms and stays within the drift bound (3 dp ± 0.8 dp) in between.
     */
    @Test
    fun theCrossfadeKeepsThePowerBorderDarkAndItsWidthInBounds() {
        val want = 3f * density
        val atLevel = BorderTiles.LEVELS.associateWith { profileAt(it) }
        for ((l, p) in atLevel) assertEquals(want, inkWidth(p), 0.5f * density, "ink width at level ${l}x")
        val log = StringBuilder()
        for (a in 0 until BorderTiles.LEVELS.lastIndex) {
            val la = BorderTiles.LEVELS[a]
            val lb = BorderTiles.LEVELS[a + 1]
            val mid = sqrt(la * lb)
            val levelPeak = (peak(atLevel.getValue(la)) + peak(atLevel.getValue(lb))) / 2f
            val got = peak(profileAt(mid)) / levelPeak
            val naive = peak(profileAt(mid, naive = true)) / levelPeak
            log.append("midpoint ${"%.3f".format(mid)}x: peak darkness ${"%.3f".format(got)} of the levels (two plain rasters: ${"%.3f".format(naive)})\n")
            assertTrue(got >= 0.85f, "the power border lightens to $got of its darkness at ${mid}x")
            assertTrue(naive < 0.85f, "the check cannot tell plain src-over ($naive) apart")
            for (k in 1..9) {
                val z = la + (lb - la) * k / 10f
                val ink = inkWidth(profileAt(z))
                log.append("  ${"%.2f".format(z)}x ink width ${"%.2f".format(ink)} px\n")
                assertEquals(want, ink, 0.8f * density, "ink width at ${z}x")
            }
        }
        println(log)
    }
}
