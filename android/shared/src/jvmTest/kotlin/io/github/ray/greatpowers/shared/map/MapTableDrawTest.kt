package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.Vertices
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * VAL-TUT-004: the table, the frame and the frame's edge shade draw only what can show.
 *
 * On the OPPO (PowerVR) a blended draw costs GPU time for its whole area inside the clip bounds,
 * even where a `ClipOp.Difference` clip hides it: the 58a84e8 table drew about 17 view-sized
 * layers under the map's cut-out and took 39.7 ms of GPU time per tutorial frame. A recording
 * canvas here notes each draw's destination: its bounds in view pixels, cut to the bounds of the
 * intersected clips (a difference clip does not shrink them, as on the GPU).
 */
class MapTableDrawTest {
    private val classical = ShippedMap.model.let { IntSize(it.width, it.height) }

    /**
     * The tutorial's map (pure, 4096 × 3072): the classical map is too narrow to cover the OPPO's
     * 1612 px wide game area at zoom 1.68. The logged tutorial camera (GPZOOM,
     * evidence/tutorial-gpu/ablation) settles at zoom 1.6791667, where this map is 1612 px wide,
     * with x = 0 (no table shows, y = 0 or −363) and with x = 67.1667 (a 67 px strip on the left).
     */
    private val pure = IntSize(4096, 3072)
    private val oppo = Size(1612f, 720f)
    private val tutorialZoom = 1.6791667f

    private class Case(val name: String, val map: IntSize, val covered: Boolean, val place: MapViewport.() -> Unit)

    private val cases = listOf(
        Case("(a) tutorial 1.68x, the map covers the view", pure, covered = true) { moveTo(tutorialZoom, 0f, 0f) },
        Case("(a) tutorial 1.68x at y = -363, the map covers the view", pure, covered = true) { moveTo(tutorialZoom, 0f, -363f) },
        Case("(b) tutorial 1.68x, 67 px strip on the left", pure, covered = false) { moveTo(tutorialZoom, 67.1667f, 0f) },
        Case("(b) classical 1.68x at the left edge", classical, covered = false) { moveTo(1.68f, 1e5f, 0f) },
        Case("(c) classical 0.9x, whole map centred", classical, covered = false) { fitWhole() },
        Case("(d) classical 1.0x, top left corner", classical, covered = false) { moveTo(1f, 1e5f, 1e5f) },
        Case("(d) classical 1.0x, bottom right corner", classical, covered = false) { moveTo(1f, -1e5f, -1e5f) },
    )

    private companion object {
        const val TABLE_LAYERS = 2
        const val FRAME_LAYERS = 19
    }

    /** One draw: where it lands in the view, cut to the clip bounds; empty when clipped away. */
    private class Op(val dest: Rect)

    @Test
    fun tableFrameAndShadeDrawOnlyWhatCanShow() {
        val log = StringBuilder()
        val misses = mutableListOf<String>()
        for (case in cases) {
            val mapW = case.map.width
            val mapH = case.map.height
            val vp = MapViewport(mapW, mapH, table = true).apply { resize(oppo.width, oppo.height) }
            case.place(vp)
            val s = vp.fitScale * vp.zoom
            val map = Rect(vp.offsetX, vp.offsetY, vp.offsetX + mapW * s, vp.offsetY + mapH * s)
            val view = Rect(Offset.Zero, oppo)
            val covers = map.left <= 0f && map.top <= 0f && map.right >= view.right && map.bottom >= view.bottom
            assertTrue(covers == case.covered, "${case.name}: zoom ${vp.zoom}, map $map in $view")
            if (case.name.startsWith("(b) tutorial")) assertTrue(abs(map.left - 67.1667f) < 0.01f, "${case.name}: the strip is ${map.left} px")

            val (table, shade) = record(oppo, map, s, vp.zoom, mapW, mapH)
            val u = MapTable.unit(s, mapW, mapH)
            // The visible table: the view outside the map. The visible frame: the part of it the
            // frame and its shadow reach.
            val visible = area(view) - area(view.intersect(map))
            val reach = (MapTable.FRAME + MapTable.SHADOW_SPREAD + MapTable.SHADOW_DY) * u
            val visibleFrame = area(view.intersect(map.inflate(reach))) - area(view.intersect(map))
            val drawn = table.sumOf { area(it.dest).toDouble() }.toFloat()
            val onMap = table.sumOf { area(it.dest.intersect(map)).toDouble() }.toFloat()
            // Tolerance: the table's strips are cut on whole pixels, so a draw may cover the map's
            // own edge pixels: at most one pixel along each side of its destination.
            val tolerance = table.sumOf { (it.dest.width + it.dest.height).toDouble() }.toFloat()
            // The look stacks layers: on the table its glow and grain; on the frame ten shadow
            // layers, the wood, its grain, two bevels (whose faces' bounds overlap in the corners,
            // so two each), the brass, the lip and the outline. Each layer may cover its visible
            // part once.
            val budget = TABLE_LAYERS * visible + FRAME_LAYERS * visibleFrame + tolerance
            val interior = map.deflate(1f)
            val inside = table.count { area(it.dest.intersect(interior)) > 0f }
            log.append(
                "${case.name}: zoom ${"%.3f".format(vp.zoom)}, map ${fmt(map)}; table+frame ${table.size} draws, " +
                    "${"%.0f".format(drawn)} px² drawn (budget ${"%.0f".format(budget)}), visible table ${"%.0f".format(visible)} px², " +
                    "of it frame ${"%.0f".format(visibleFrame)} px², on the map ${"%.0f".format(onMap)} px² " +
                    "(tolerance ${"%.0f".format(tolerance)}), draws over the map interior $inside; shade ${shade.size} draws\n",
            )
            if (case.covered) {
                if (table.isNotEmpty()) misses += "${case.name}: ${table.size} table/frame draws while the map covers the view"
            } else {
                if (table.isEmpty()) misses += "${case.name}: no table drawn although $visible px² of it show"
                if (drawn > budget) misses += "${case.name}: ${"%.0f".format(drawn)} px² of table/frame drawn, budget ${"%.0f".format(budget)}"
                // Each draw pays only for pixels that can show: its destination is the visible table
                // (and frame) plus the edge tolerance.
                if (onMap > tolerance) misses += "${case.name}: ${"%.0f".format(onMap)} px² of table/frame drawn on the map (tolerance ${"%.0f".format(tolerance)})"
                if (inside > 0) misses += "${case.name}: $inside table/frame draws cover the map's interior"
            }
            // A draw cut away whole by its clip still costs a draw call: a side that does not meet
            // the view is not drawn at all.
            val wasted = table.count { area(it.dest) == 0f } + shade.count { area(it.dest) == 0f }
            if (wasted > 0) {
                val which = (table.withIndex().filter { area(it.value.dest) == 0f }.map { "table #${it.index}" } +
                    shade.withIndex().filter { area(it.value.dest) == 0f }.map { "shade #${it.index}" })
                misses += "${case.name}: $wasted table/frame/shade draws land outside the view or their strip: $which"
            }
            // The shade lies on the map's edges: each draw inside the band it darkens, within the view.
            val bands = listOf(
                Rect(map.left, map.top, map.right, map.top + MapTable.SHADE_TOP * u),
                Rect(map.left, map.top, map.left + MapTable.SHADE_LEFT * u, map.bottom),
                Rect(map.right - MapTable.SHADE_FAR * u, map.top, map.right, map.bottom),
                Rect(map.left, map.bottom - MapTable.SHADE_FAR * u, map.right, map.bottom),
            ).map { it.intersect(view).inflate(0.5f) }
            for (op in shade) {
                if (area(op.dest) > 0f && bands.none { it.contains(op.dest.topLeft) && it.contains(op.dest.bottomRight) }) {
                    misses += "${case.name}: a shade draw ${fmt(op.dest)} leaves its band"
                }
            }
        }
        println(log)
        assertTrue(misses.isEmpty(), "draws beyond what can show:\n${misses.joinToString("\n")}\n$log")
    }

    /** The table's draws ([MapTable.drawTable]) and the shade's draws ([MapTable.drawFrameShade]) for the map rect [map]. */
    private fun record(view: Size, map: Rect, s: Float, zoom: Float, mapW: Int, mapH: Int): Pair<List<Op>, List<Op>> {
        val canvas = Recorder(Canvas(ImageBitmap(view.width.toInt(), view.height.toInt())), Rect(Offset.Zero, view))
        val table = MapTable()
        var tableOps = emptyList<Op>()
        CanvasDrawScope().draw(Density(2f), LayoutDirection.Ltr, canvas, view) {
            with(table) { drawTable(map.left, map.top, map.right, map.bottom, s, zoom, mapW, mapH) }
            tableOps = canvas.ops.toList()
            canvas.ops.clear()
            with(table) { drawFrameShade(map.left, map.top, map.right, map.bottom, s, mapW, mapH) }
        }
        return tableOps to canvas.ops.toList()
    }

    private fun area(r: Rect): Float = if (r.width <= 0f || r.height <= 0f) 0f else r.width * r.height

    private fun fmt(r: Rect) = "[%.1f, %.1f, %.1f, %.1f]".format(r.left, r.top, r.right, r.bottom)

    /**
     * Passes every call to [inner] and notes each draw's destination. Tracks a scale + translate
     * transform (all the table uses) and the bounds of the intersected clips.
     */
    private class Recorder(private val inner: Canvas, view: Rect) : Canvas by inner {
        val ops = mutableListOf<Op>()

        private class State(val sx: Float, val sy: Float, val tx: Float, val ty: Float, val clip: Rect)

        private var sx = 1f
        private var sy = 1f
        private var tx = 0f
        private var ty = 0f
        private var clip = view
        private val stack = ArrayDeque<State>()

        private fun toView(l: Float, t: Float, r: Float, b: Float): Rect {
            val x0 = sx * l + tx
            val x1 = sx * r + tx
            val y0 = sy * t + ty
            val y1 = sy * b + ty
            return Rect(min(x0, x1), min(y0, y1), max(x0, x1), max(y0, y1))
        }

        private fun note(bounds: Rect, paint: Paint?) {
            val grow = if (paint?.style == PaintingStyle.Stroke) paint.strokeWidth / 2f else 0f
            val d = toView(bounds.left - grow, bounds.top - grow, bounds.right + grow, bounds.bottom + grow).intersect(clip)
            ops += Op(if (d.width > 0f && d.height > 0f) d else Rect.Zero)
        }

        override fun save() {
            stack.addLast(State(sx, sy, tx, ty, clip))
            inner.save()
        }

        override fun saveLayer(bounds: Rect, paint: Paint) {
            stack.addLast(State(sx, sy, tx, ty, clip))
            inner.saveLayer(bounds, paint)
        }

        override fun restore() {
            val s = stack.removeLast()
            sx = s.sx
            sy = s.sy
            tx = s.tx
            ty = s.ty
            clip = s.clip
            inner.restore()
        }

        override fun translate(dx: Float, dy: Float) {
            tx += sx * dx
            ty += sy * dy
            inner.translate(dx, dy)
        }

        override fun scale(sx: Float, sy: Float) {
            this.sx *= sx
            this.sy *= sy
            inner.scale(sx, sy)
        }

        override fun rotate(degrees: Float) {
            require(degrees % 360f == 0f) { "the recorder tracks scale and translate only" }
            inner.rotate(degrees)
        }

        override fun skew(sx: Float, sy: Float) = error("the recorder tracks scale and translate only")

        override fun concat(matrix: Matrix) {
            val v = matrix.values
            require(v[Matrix.SkewX] == 0f && v[Matrix.SkewY] == 0f) { "the recorder tracks scale and translate only" }
            tx += sx * v[Matrix.TranslateX]
            ty += sy * v[Matrix.TranslateY]
            sx *= v[Matrix.ScaleX]
            sy *= v[Matrix.ScaleY]
            inner.concat(matrix)
        }

        override fun clipRect(left: Float, top: Float, right: Float, bottom: Float, clipOp: ClipOp) {
            if (clipOp == ClipOp.Intersect) clip = clip.intersect(toView(left, top, right, bottom))
            inner.clipRect(left, top, right, bottom, clipOp)
        }

        override fun clipRect(rect: Rect, clipOp: ClipOp) = clipRect(rect.left, rect.top, rect.right, rect.bottom, clipOp)

        override fun clipPath(path: Path, clipOp: ClipOp) {
            if (clipOp == ClipOp.Intersect) path.getBounds().let { clip = clip.intersect(toView(it.left, it.top, it.right, it.bottom)) }
            inner.clipPath(path, clipOp)
        }

        override fun drawLine(p1: Offset, p2: Offset, paint: Paint) {
            note(Rect(min(p1.x, p2.x), min(p1.y, p2.y), max(p1.x, p2.x), max(p1.y, p2.y)), paint)
            inner.drawLine(p1, p2, paint)
        }

        override fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
            note(Rect(left, top, right, bottom), paint)
            inner.drawRect(left, top, right, bottom, paint)
        }

        override fun drawRect(rect: Rect, paint: Paint) = drawRect(rect.left, rect.top, rect.right, rect.bottom, paint)

        override fun drawRoundRect(left: Float, top: Float, right: Float, bottom: Float, radiusX: Float, radiusY: Float, paint: Paint) {
            note(Rect(left, top, right, bottom), paint)
            inner.drawRoundRect(left, top, right, bottom, radiusX, radiusY, paint)
        }

        override fun drawOval(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
            note(Rect(left, top, right, bottom), paint)
            inner.drawOval(left, top, right, bottom, paint)
        }

        override fun drawOval(rect: Rect, paint: Paint) = drawOval(rect.left, rect.top, rect.right, rect.bottom, paint)

        override fun drawCircle(center: Offset, radius: Float, paint: Paint) {
            note(Rect(center, radius), paint)
            inner.drawCircle(center, radius, paint)
        }

        override fun drawArc(left: Float, top: Float, right: Float, bottom: Float, startAngle: Float, sweepAngle: Float, useCenter: Boolean, paint: Paint) {
            note(Rect(left, top, right, bottom), paint)
            inner.drawArc(left, top, right, bottom, startAngle, sweepAngle, useCenter, paint)
        }

        override fun drawArc(rect: Rect, startAngle: Float, sweepAngle: Float, useCenter: Boolean, paint: Paint) =
            drawArc(rect.left, rect.top, rect.right, rect.bottom, startAngle, sweepAngle, useCenter, paint)

        override fun drawPath(path: Path, paint: Paint) {
            note(path.getBounds(), paint)
            inner.drawPath(path, paint)
        }

        override fun drawImage(image: ImageBitmap, topLeftOffset: Offset, paint: Paint) {
            note(Rect(topLeftOffset, Size(image.width.toFloat(), image.height.toFloat())), paint)
            inner.drawImage(image, topLeftOffset, paint)
        }

        override fun drawImageRect(image: ImageBitmap, srcOffset: IntOffset, srcSize: IntSize, dstOffset: IntOffset, dstSize: IntSize, paint: Paint) {
            note(Rect(dstOffset.x.toFloat(), dstOffset.y.toFloat(), (dstOffset.x + dstSize.width).toFloat(), (dstOffset.y + dstSize.height).toFloat()), paint)
            inner.drawImageRect(image, srcOffset, srcSize, dstOffset, dstSize, paint)
        }

        override fun drawPoints(pointMode: PointMode, points: List<Offset>, paint: Paint) {
            if (points.isNotEmpty()) note(Rect(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y }), paint)
            inner.drawPoints(pointMode, points, paint)
        }

        override fun drawRawPoints(pointMode: PointMode, points: FloatArray, paint: Paint) {
            note(clip, null)
            inner.drawRawPoints(pointMode, points, paint)
        }

        override fun drawVertices(vertices: Vertices, blendMode: BlendMode, paint: Paint) {
            note(clip, null)
            inner.drawVertices(vertices, blendMode, paint)
        }
    }
}
