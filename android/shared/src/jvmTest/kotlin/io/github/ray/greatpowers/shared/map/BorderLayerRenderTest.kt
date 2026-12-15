package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import kotlin.math.abs
import kotlin.math.floor
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The drawn borders keep their screen width while a pinch runs and after it settles: measured on
 * the rendered map across a power border (pru|war: Warsaw is Russian, Prussia unowned at the start),
 * a province border (kie|ber, both German) and a sea border
 * (nth|hel), and across the selection outline. The border tiles ([BorderTiles]) are baked at four
 * level zooms and crossfaded by the live zoom; the overlay tiles once baked the borders at the
 * settled zoom, and those grew with the pinch.
 */
@OptIn(ExperimentalTestApi::class)
class BorderLayerRenderTest {
    private val blankTiles: suspend (TileKey) -> ImageBitmap = { ImageBitmap(512, 512) }
    // No centre dots: since the dots grew and moved to the province centres (2026-12-14), Kiel's
    // or Berlin's lay on the kie|ber samples. The borders do not depend on the centres.
    private val model = ShippedMap.json.let { MapModel(it.copy(anchors = it.anchors.copy(sc = emptyMap())), "classical") }

    // No units: tokens and rings would cover some sample points.
    private val board = ShippedMap.start.copy(units = emptyList())

    private class Border(val a: String, val b: String, val dp: Float, val ink: Color, val alpha: Float)

    private val borders = listOf(
        Border("pru", "war", 3f, MapInk, 0.9f),
        Border("kie", "ber", 1f, MapInk, 0.6f),
        Border("nth", "hel", 0.8f, MapSeaInk, 0.45f),
    )

    /** A map point between the three borders: they all stay in view up to 4x on this screen. */
    private val focus = Offset(1800f, 1900f)

    /** Zoom steps of one pinch (false: fingers still down) and the settle after it. */
    private val steps = listOf(1f to true, 1.5f to false, 2.7f to false, 3.9f to false, 3.9f to true)

    private fun ComposeUiTest.waitDrawn() {
        waitUntil(timeoutMillis = 20_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitForIdle()
    }

    private fun ComposeUiTest.pinchTo(vp: MapViewport, zoom: Float, rest: Boolean) {
        runOnIdle {
            val c = vp.current().mapToView(focus.x, focus.y)
            if (abs(zoom - vp.zoom) > 1e-4f) vp.gesture(c, Offset.Zero, zoom / vp.zoom)
            if (rest) vp.settle()
        }
        waitDrawn()
        assertEquals(zoom, vp.zoom, 0.01f)
        if (!rest) assertNotEquals(vp.settled.zoom, vp.zoom, "the pinch at ${zoom}x has settled")
    }

    @Test
    fun bordersKeepTheirScreenWidthAtRestAndMidPinch() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles) }
        waitDrawn()
        val density = TestScreen.PHONE.density.density
        val log = StringBuilder()
        val misses = mutableListOf<String>()
        for ((zoom, rest) in steps) {
            pinchTo(vp, zoom, rest)
            val px = onRoot().captureToImage().toPixelMap()
            val view = vp.current()
            for (b in borders) {
                val want = b.dp * density
                val inkLum = b.ink.red + b.ink.green + b.ink.blue
                val widths = pieces(screenLine(b.a, b.b, view), px).mapNotNull { piece ->
                    piece.width { lum, base -> ((base - lum) / (b.alpha * (base - inkLum))).coerceIn(0f, 1.2f) }
                }
                assertTrue(widths.size >= 3, "${b.a}|${b.b} at ${zoom}x: only ${widths.size} pieces on screen")
                val got = median(widths)
                log.append("${zoom}x ${if (rest) "rest" else "mid-pinch"} ${b.a}|${b.b}: median ${"%.2f".format(got)} px of $want px, pieces ${widths.joinToString { "%.2f".format(it) }}\n")
                // VAL-BORD-001/002: within 0.5 dp of the kind's width, and within a quarter of it (the 0.8 dp sea border).
                if (abs(got - want) > minOf(0.5f * density, 0.25f * want)) misses += "${b.a}|${b.b} at ${zoom}x ${if (rest) "rest" else "mid-pinch"}: $got px, want $want"
            }
        }
        println(log)
        assertTrue(misses.isEmpty(), "border widths off: $misses")
    }

    @Test
    fun selectionOutlineKeepsItsScreenWidthMidPinch() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles, selected = "war") }
        waitDrawn()
        val density = TestScreen.PHONE.density.density
        val want = 3f * density
        val gold = Color(0xFFFFC928)
        val log = StringBuilder()
        val misses = mutableListOf<String>()
        for ((zoom, rest) in steps) {
            pinchTo(vp, zoom, rest)
            val px = onRoot().captureToImage().toPixelMap()
            val view = vp.current()
            val widths = pieces(screenLine("pru", "war", view), px).mapNotNull { piece ->
                piece.width(colour = { c -> if (abs(c.red - gold.red) < 0.16f && abs(c.green - gold.green) < 0.16f && abs(c.blue - gold.blue) < 0.16f) 1f else 0f })
            }
            assertTrue(widths.size >= 3, "selection outline at ${zoom}x: only ${widths.size} pieces on screen")
            val got = median(widths)
            log.append("${zoom}x ${if (rest) "rest" else "mid-pinch"} selection: median ${"%.2f".format(got)} px of $want px\n")
            // The gold core of the outline; its anti-aliased edges blend with the ink band under it.
            if (got < want - 2f || got > want + 1f) misses += "${zoom}x ${if (rest) "rest" else "mid-pinch"}: $got px"
        }
        println(log)
        assertTrue(misses.isEmpty(), "selection outline widths off (want $want px): $misses")
    }

    /**
     * VAL-BORD-012: a change of control re-bakes the border tiles on the bake thread, never the
     * main thread, and the old borders stay drawn until the new tiles are ready. Prussia turning
     * Russian makes pru|war (a power border at the start) a province border.
     */
    @Test
    fun aControlChangeRebakesTheBordersOffTheMainThread() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        var shownBoard by mutableStateOf(board)
        val threads = CopyOnWriteArrayList<Thread>()
        val hold = CountDownLatch(1)
        val holding = AtomicBoolean(false)
        BorderTilesGate.onBake = {
            threads += Thread.currentThread()
            if (holding.get()) hold.await(20, TimeUnit.SECONDS)
        }
        try {
            setContent { MapView(model, shownBoard, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles) }
            waitDrawn()
            // Between levels 1 and 1.6: both are drawn.
            pinchTo(vp, 1.3f, rest = true)
            val main = runOnIdle { Thread.currentThread() }
            fun inkWidth(): Float {
                val px = onRoot().captureToImage().toPixelMap()
                val inkLum = MapInk.red + MapInk.green + MapInk.blue
                // Calibrated for the power border's α 0.9: a 1 dp province border at α 0.6 reads as 2 × 0.67 px.
                val widths = pieces(screenLine("pru", "war", vp.current()), px).mapNotNull { p ->
                    p.width { lum, base -> ((base - lum) / (0.9f * (base - inkLum))).coerceIn(0f, 1.2f) }
                }
                assertTrue(widths.size >= 3, "pru|war: only ${widths.size} pieces on screen")
                return median(widths)
            }
            val before = inkWidth()
            assertTrue(before > 4.5f, "pru|war is a 3 dp power border at the start: $before px")
            threads.clear()
            holding.set(true)
            runOnIdle { shownBoard = board.copy(control = board.control + ("pru" to "Russia")) }
            waitUntil(timeoutMillis = 20_000) { threads.isNotEmpty() }
            waitForIdle()
            val baking = inkWidth()
            holding.set(false)
            hold.countDown()
            waitDrawn()
            val after = inkWidth()
            println("pru|war: $before px before, $baking px while the new tiles bake, $after px after; bake threads ${threads.map { it.name }.distinct()}")
            assertTrue(baking > 4.5f, "the old borders stay while the new tiles bake: $baking px")
            assertTrue(after < 2.5f, "pru|war is a province border once Prussia is Russian: $after px")
            assertTrue(threads.isNotEmpty() && threads.none { it === main }, "border tiles baked on the main thread ${main.name}")
        } finally {
            hold.countDown()
            BorderTilesGate.onBake = null
        }
    }

    /**
     * One 16 px stretch of a border on screen: the pixels within [BAND] px of the line whose
     * nearest line point lies in the stretch, with their distance and side.
     */
    private class Piece(val px: PixelMap, val near: List<Triple<Int, Int, Float>>, val far: List<Triple<Int, Int, Float>>) {
        /**
         * The line's width in screen pixels: the summed ink per pixel over the stretch's length
         * (area / length, so the border's bends do not count). [ink] turns a pixel's luminance and
         * its side's background luminance into ink coverage; [colour] scores a pixel directly.
         */
        fun width(colour: ((Color) -> Float)? = null, ink: ((Float, Float) -> Float)? = null): Float? {
            val base = mapOf(-1f to far.filter { it.third < 0f }.map { lum(it) }.average().toFloat(), 1f to far.filter { it.third > 0f }.map { lum(it) }.average().toFloat())
            if (base.values.any { it.isNaN() }) return null
            val sum = near.sumOf { p ->
                (colour?.invoke(px[p.first, p.second]) ?: ink!!(lum(p), base.getValue(if (p.third < 0f) -1f else 1f))).toDouble()
            }
            return (sum / (2 * HALF)).toFloat()
        }

        fun width(ink: (Float, Float) -> Float): Float? = width(colour = null, ink = ink)

        private fun lum(p: Triple<Int, Int, Float>) = px[p.first, p.second].let { it.red + it.green + it.blue }
    }

    /**
     * Stretches of the screen polyline [line] centred every 1/20 of its length, away from its
     * ends (other borders meet there) and inside the picture.
     */
    private fun pieces(line: List<Offset>, px: PixelMap): List<Piece> {
        val arc = FloatArray(line.size)
        for (i in 1 until line.size) arc[i] = arc[i - 1] + (line[i] - line[i - 1]).getDistance()
        val total = arc.last()
        return (1..19).mapNotNull { k ->
            val c = total * k / 20f
            if (c - HALF < FAR + 2f || c + HALF > total - FAR - 2f) return@mapNotNull null
            fun at(d: Float): Offset {
                val i = (1 until line.size).first { arc[it] >= d }
                val t = (d - arc[i - 1]) / (arc[i] - arc[i - 1]).coerceAtLeast(1e-6f)
                return line[i - 1] + (line[i] - line[i - 1]) * t
            }
            val pts = (0..(2 * (HALF + FAR)).toInt()).map { at(c - HALF - FAR + it) }
            val x0 = floor(pts.minOf { it.x } - FAR).toInt()
            val x1 = floor(pts.maxOf { it.x } + FAR).toInt()
            val y0 = floor(pts.minOf { it.y } - FAR).toInt()
            val y1 = floor(pts.maxOf { it.y } + FAR).toInt()
            if (x0 < 0 || y0 < 0 || x1 >= px.width || y1 >= px.height) return@mapNotNull null
            val near = mutableListOf<Triple<Int, Int, Float>>()
            val far = mutableListOf<Triple<Int, Int, Float>>()
            for (y in y0..y1) for (x in x0..x1) {
                val p = Offset(x + 0.5f, y + 0.5f)
                // Nearest point of the line: its arc position and the signed distance (left < 0).
                var best = Float.MAX_VALUE
                var at = 0f
                var side = 0f
                for (i in 1 until line.size) {
                    val a = line[i - 1]
                    val d = line[i] - a
                    val len = d.getDistance()
                    if (len < 1e-4f) continue
                    val t = (((p - a).x * d.x + (p - a).y * d.y) / (len * len)).coerceIn(0f, 1f)
                    val dist = (p - (a + d * t)).getDistance()
                    if (dist < best) {
                        best = dist
                        at = arc[i - 1] + len * t
                        side = if (d.x * (p - a).y - d.y * (p - a).x < 0f) -1f else 1f
                    }
                }
                if (at < c - HALF || at > c + HALF) continue
                if (best <= BAND) near += Triple(x, y, side * best)
                else if (best in (FAR - 4f)..FAR) far += Triple(x, y, side * best)
            }
            Piece(px, near, far)
        }
    }

    private fun median(v: List<Float>): Float = v.sorted().let { if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2f }

    /**
     * The shared border of [a] and [b] on screen for [view], with the zig-zags under half a pixel
     * removed (Douglas–Peucker, written here apart from the app's own): its length is the length
     * of the line the eye sees, which the measured ink area is divided by.
     */
    private fun screenLine(a: String, b: String, view: MapViewState): List<Offset> {
        val pts = orderedBorder(a, b).map { view.mapToView(it.x, it.y) }
        val keep = BooleanArray(pts.size).also { it[0] = true; it[pts.size - 1] = true }
        fun split(i: Int, j: Int) {
            if (j - i < 2) return
            val d = pts[j] - pts[i]
            val len = d.getDistance()
            var worst = -1f
            var at = -1
            for (k in i + 1 until j) {
                val e = pts[k] - pts[i]
                val dist = if (len < 1e-4f) e.getDistance() else abs(d.x * e.y - d.y * e.x) / len
                if (dist > worst) { worst = dist; at = k }
            }
            if (worst > 0.5f) {
                keep[at] = true
                split(i, at)
                split(at, j)
            }
        }
        split(0, pts.size - 1)
        return pts.filterIndexed { i, _ -> keep[i] }
    }

    /** The shared border of [a] and [b] as one ordered polyline (map pixels). */    private fun orderedBorder(a: String, b: String): List<Offset> {
        val segs = model.geometry.sharedBorder(a, b).map { Offset(it[0].toFloat(), it[1].toFloat()) to Offset(it[2].toFloat(), it[3].toFloat()) }.toMutableList()
        check(segs.isNotEmpty()) { "$a and $b do not touch" }
        val degree = HashMap<Offset, Int>()
        for ((p, q) in segs) {
            degree[p] = (degree[p] ?: 0) + 1
            degree[q] = (degree[q] ?: 0) + 1
        }
        // The border may come in several pieces: chain each one and keep the longest.
        val chains = mutableListOf<List<Offset>>()
        while (segs.isNotEmpty()) {
            var at = segs.flatMap { listOf(it.first, it.second) }.firstOrNull { degree[it] == 1 } ?: segs.first().first
            val out = mutableListOf(at)
            while (true) {
                val i = segs.indexOfFirst { it.first == at || it.second == at }
                if (i < 0) break
                val (p, q) = segs.removeAt(i)
                at = if (p == at) q else p
                out += at
            }
            chains += out
        }
        return chains.maxBy { c -> (1 until c.size).sumOf { (c[it] - c[it - 1]).getDistance().toDouble() } }
    }

    private companion object {
        /** Half the length of a measured stretch, screen px. */
        const val HALF = 8f

        /** Pixels this close to the line count for its width (the widest kind is 6 px at density 2). */
        const val BAND = 9f

        /** The side's background is read this far from the line (between FAR - 4 and FAR px). */
        const val FAR = 14f
    }
}
