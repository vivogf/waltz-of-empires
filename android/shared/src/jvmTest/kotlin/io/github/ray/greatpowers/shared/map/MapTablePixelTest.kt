package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * VAL-TUT-005: the table, frame, shade and border drawing that draws only what can show keeps
 * the look. Each view is rendered twice in this process, once with the shipped drawing
 * ([MapTable], [drawBorderTiles]) and once with the 58a84e8 copy ([MapTable58a84e8],
 * [drawBorderTiles58a84e8]), over the same stand-in map (paper and the real classical border
 * tiles), on the OPPO's 1612 × 720 px game area at density 2. The tutorial's shots use its own
 * map's size (pure, 4096 × 3072) over plain paper: the classical border tiles do not fit it.
 */
class MapTablePixelTest {
    private val model = ShippedMap.model
    private val density = Density(2f)
    private val oppo = Size(1612f, 720f)

    private class Shot(val name: String, val tutorial: Boolean = false, val missingTile: Boolean = false, val place: MapViewport.() -> Unit)

    private fun MapViewport.centred(zoom: Float) = moveTo(zoom, (viewWidth - fitWidth * zoom) / 2f, (viewHeight - fitHeight * zoom) / 2f)

    private val corners = listOf("top left" to Offset(1e5f, 1e5f), "top right" to Offset(-1e5f, 1e5f), "bottom left" to Offset(1e5f, -1e5f), "bottom right" to Offset(-1e5f, -1e5f))

    private val shots = buildList {
        add(Shot("0.9x centred") { fitWhole() })
        for (z in listOf(1f, 1.07f)) for ((name, at) in corners) add(Shot("${z}x $name") { moveTo(z, at.x, at.y) })
        // The logged tutorial camera (GPZOOM): zoom 1.6791667 with a 67 px strip, and covered.
        add(Shot("tutorial 1.68x x=67", tutorial = true) { moveTo(1.6791667f, 67.1667f, 0f) })
        add(Shot("tutorial 1.68x x=0", tutorial = true) { moveTo(1.6791667f, 0f, 0f) })
        add(Shot("tutorial 1.68x x=0 y=-363", tutorial = true) { moveTo(1.6791667f, 0f, -363f) })
        add(Shot("1.68x left edge") { moveTo(1.68f, 1e5f, 0f) })
        add(Shot("2.1x centred") { centred(2.1f) })
        add(Shot("4.0x left edge") { moveTo(4f, 1e5f, -1200f) })
        // Border levels: one level drawn alone at each level zoom, two between.
        for (z in BorderTiles.LEVELS) add(Shot("border level ${z}x") { centred(z) })
        add(Shot("border between 1.3x") { centred(1.3f) })
        add(Shot("border between 2.0x") { centred(2f) })
        add(Shot("border level 2.5x, one tile not baked", missingTile = true) { centred(2.5f) })
        // Beyond the grid: seeded camera states anywhere the pan bounds allow, fractional offsets.
        val random = java.util.Random(58)
        repeat(12) { i ->
            val z = MapViewport.TABLE_MIN_ZOOM + random.nextFloat() * 1.6f
            val x = (random.nextFloat() - 0.5f) * 1600f
            val y = (random.nextFloat() - 0.5f) * 1000f
            add(Shot("random $i", tutorial = i % 3 == 0) { moveTo(z, x, y) })
        }
    }

    private val paper = Color(0xFFF1E6CB)

    /** Border tiles baked once per view size and key. */
    private val baked = HashMap<Pair<Size, TileKey>, ImageBitmap>()

    @Test
    fun theTableFrameShadeAndBordersRenderAsAt58a84e8() {
        val log = StringBuilder()
        val misses = mutableListOf<String>()
        for (shot in shots) {
            val vp = MapViewport(mapW(shot), mapH(shot), table = true).apply { resize(oppo.width, oppo.height) }
            shot.place(vp)
            val now = render(vp, shot, shipped = true)
            val old = render(vp, shot, shipped = false)
            val a = now.toPixelMap()
            val b = old.toPixelMap()
            var max = 0
            var differ = 0
            var table = 0
            for (y in 0 until a.height) for (x in 0 until a.width) {
                val p = a[x, y].toArgb()
                val q = b[x, y].toArgb()
                if (q != MapBackdrop.toArgb() && q != paper.toArgb()) table++
                if (p == q) continue
                differ++
                for (sh in intArrayOf(0, 8, 16, 24)) max = maxOf(max, abs(((p shr sh) and 0xFF) - ((q shr sh) and 0xFF)))
            }
            val share = differ * 100.0 / (a.width * a.height)
            log.append("${shot.name}: zoom ${"%.3f".format(vp.zoom)} at (${"%.1f".format(vp.offsetX)}, ${"%.1f".format(vp.offsetY)}), max diff $max/255, differing ${"%.4f".format(share)} % ($differ px), drawn (not backdrop or paper) $table px\n")
            if (max > 2 || share > 0.1) misses += "${shot.name}: max $max/255, $differ px (${"%.4f".format(share)} %)"
            // The comparison is not empty: the old drawing shows table, frame or borders in every shot.
            if (table == 0) misses += "${shot.name}: nothing but backdrop and paper"
        }
        println(log)
        File("build/reports").mkdirs()
        File("build/reports/map-table-pixels.txt").writeText(log.toString())
        assertTrue(misses.isEmpty(), "renders differ from 58a84e8:\n${misses.joinToString("\n")}\n$log")
    }

    private val newTable = MapTable()
    private val oldTable = MapTable58a84e8()

    private fun mapW(shot: Shot) = if (shot.tutorial) 4096 else model.width

    private fun mapH(shot: Shot) = if (shot.tutorial) 3072 else model.height

    private fun render(vp: MapViewport, shot: Shot, shipped: Boolean): ImageBitmap {
        val w = oppo.width.roundToInt()
        val h = oppo.height.roundToInt()
        val mapW = mapW(shot)
        val mapH = mapH(shot)
        val fit = vp.fitScale
        val s = fit * vp.zoom
        val l = vp.offsetX
        val t = vp.offsetY
        val r = l + mapW * s
        val b = t + mapH * s
        val cw = vp.fitWidth.roundToInt()
        val ch = vp.fitHeight.roundToInt()
        val visible = BorderTiles.visibleContent(vp, cw, ch)
        val shares = BorderTiles.shares(vp)
        val keys = shares.flatMap { BorderTiles.window(visible, cw, ch, it.index).keys() } + BorderTiles.baseKeys(cw, ch)
        val ready = keys.distinct().let { k -> if (shot.missingTile) k - BorderTiles.window(visible, cw, ch, shares.single().index).keys().first() else k }
        val tiles = if (shot.tutorial) emptyMap() else ready.associateWith { key -> baked.getOrPut(oppo to key) { BorderTiles.bake(key, paths(oppo, fit), fit, cw, ch, density) } }
        val plan = if (shot.tutorial) emptyList() else BorderTiles.plan(tiles.keys, shares, visible, cw, ch)
        if (shot.missingTile) check(plan.any { it.clip != null }) { "no stand-in tile in ${shot.name}" }
        val image = ImageBitmap(w, h)
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(image), oppo) {
            drawRect(MapBackdrop)
            if (shipped) with(newTable) { drawTable(l, t, r, b, s, vp.zoom, mapW, mapH) }
            else with(oldTable) { drawTable(l, t, r, b, s, vp.zoom, mapW, mapH) }
            // The map content box: content pixels (fit-scaled map pixels), moved and scaled by the camera.
            translate(l, t) {
                scale(vp.zoom, vp.zoom, pivot = Offset.Zero) {
                    drawRect(paper, Offset.Zero, Size(mapW * fit, mapH * fit))
                    if (shipped) drawBorderTiles(tiles, plan, visible) else drawBorderTiles58a84e8(tiles, plan, visible)
                }
            }
            if (shipped) with(newTable) { drawFrameShade(l, t, r, b, s, mapW, mapH) }
            else with(oldTable) { drawFrameShade(l, t, r, b, s, mapW, mapH) }
        }
        return image
    }

    private val pathsBySize = HashMap<Size, BorderPaths>()

    private fun paths(view: Size, fit: Float): BorderPaths = pathsBySize.getOrPut(view) { BorderPaths.build(model.geometry, ShippedMap.start.control, fit) }

}
