package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Test-only copy of the table drawing at 58a84e8 (MapTable.kt): the reference the drawing that
 * draws only what can show must match pixel for pixel (VAL-TUT-005). Do not change it.
 */
internal class MapTable58a84e8 {
    private val grain = ShaderBrush(ImageShader(WoodGrain, TileMode.Repeated, TileMode.Repeated))
    private val face = Path()

    /**
     * The table and the frame around the map rectangle [l], [t], [r], [b] (view pixels), drawn
     * before the map. [scale] is view pixels per map pixel, [zoom] the map zoom; the map is
     * [mapW] × [mapH] map pixels.
     */
    fun DrawScope.drawTable(l: Float, t: Float, r: Float, b: Float, scale: Float, zoom: Float, mapW: Int, mapH: Int) {
        // The map covers the whole view: nothing of the table shows.
        if (l <= 0f && t <= 0f && r >= size.width && b >= size.height) return
        val u = unit(scale, mapW, mapH)
        val f = FRAME * u
        // Never under the map: its tiles are opaque, and before they load its paper shows.
        clipRect(l, t, r, b, ClipOp.Difference) {
            val radius = TABLE_GLOW * (r - l)
            withTransform({
                translate((l + r) / 2f, (t + b) / 2f)
                scale(radius, radius, Offset.Zero)
            }) { drawRect(TableGlow, Offset(-UNIT_REACH, -UNIT_REACH), Size(2 * UNIT_REACH, 2 * UNIT_REACH)) }
            grain(l, t, TABLE_GRAIN.toPx() * zoom)
            // The frame's shadow on the table, lit from the top left: a soft edge from stacked layers.
            for (i in 0 until SHADOW_LAYERS) {
                val grow = SHADOW_SPREAD * u * (1f - 2f * i / (SHADOW_LAYERS - 1))
                val corner = max(grow, 0f) + 2f * u
                drawRoundRect(
                    Color.Black,
                    Offset(l - f - grow + SHADOW_DX * u, t - f - grow + SHADOW_DY * u),
                    Size(r - l + 2f * (f + grow), b - t + 2f * (f + grow)),
                    CornerRadius(corner, corner),
                    alpha = SHADOW_LAYER_ALPHA,
                )
            }
            drawRect(FrameWood, Offset(l - f, t - f), Size(r - l + 2f * f, b - t + 2f * f))
            clipRect(l - f, t - f, r + f, b + f) { grain(l, t, FRAME_GRAIN.toPx() * zoom) }
            val outer = FRAME_FACE_OUTER * u
            bevel(l - outer, t - outer, r + outer, b + outer, f - outer, OuterTop, OuterRight, OuterBottom, OuterLeft)
            val brass = BRASS * u
            bevel(l - brass, t - brass, r + brass, b + brass, FRAME_FACE_INNER * u - brass, InnerTop, InnerRight, InnerBottom, InnerLeft)
            withTransform({
                translate(l - brass, t - brass)
                scale(r - l + 2f * brass, b - t + 2f * brass, Offset.Zero)
            }) { drawRect(Brass, Offset.Zero, Size(1f, 1f)) }
            // The dark lip between brass and paper; at least a pixel, so the map's edge stays crisp.
            val lip = max(LIP * u, 1f)
            drawRect(FrameLip, Offset(l - lip, t - lip), Size(r - l + 2f * lip, b - t + 2f * lip))
            drawRect(Color.Black, Offset(l - f + 0.5f, t - f + 0.5f), Size(r - l + 2f * f - 1f, b - t + 2f * f - 1f), alpha = 0.55f, style = Stroke(1f))
        }
    }

    /** The shadow the frame casts on the map's edges, deepest at the top and left; drawn over the map. */
    fun DrawScope.drawFrameShade(l: Float, t: Float, r: Float, b: Float, scale: Float, mapW: Int, mapH: Int) {
        val u = unit(scale, mapW, mapH)
        val w = size.width
        val h = size.height
        if (r <= 0f || l >= w || b <= 0f || t >= h) return
        val top = SHADE_TOP * u
        if (t + top > 0f) {
            withTransform({ translate(l, t); scale(r - l, top, Offset.Zero) }) { drawRect(FadeDown, Offset.Zero, Size(1f, 1f), alpha = 0.42f) }
        }
        val left = SHADE_LEFT * u
        if (l + left > 0f) {
            withTransform({ translate(l, t); scale(left, b - t, Offset.Zero) }) { drawRect(FadeRight, Offset.Zero, Size(1f, 1f), alpha = 0.34f) }
        }
        val far = SHADE_FAR * u
        if (r - far < w) {
            withTransform({ translate(r, t); scale(-far, b - t, Offset.Zero) }) { drawRect(FadeRight, Offset.Zero, Size(1f, 1f), alpha = 0.14f) }
        }
        if (b - far < h) {
            withTransform({ translate(l, b); scale(r - l, -far, Offset.Zero) }) { drawRect(FadeDown, Offset.Zero, Size(1f, 1f), alpha = 0.12f) }
        }
    }

    /** The grain tile repeated over the view, [texel] view pixels per texel, fixed to the map's corner ([x], [y]). */
    private fun DrawScope.grain(x: Float, y: Float, texel: Float) {
        withTransform({
            translate(x, y)
            scale(texel, texel, Offset.Zero)
        }) { drawRect(grain, Offset(-GRAIN_REACH, -GRAIN_REACH), Size(2 * GRAIN_REACH, 2 * GRAIN_REACH)) }
    }

    /** Four mitred faces between the rectangle and the rectangle grown by [w]. */
    private fun DrawScope.bevel(l: Float, t: Float, r: Float, b: Float, w: Float, top: Color, right: Color, bottom: Color, left: Color) {
        val ol = l - w
        val ot = t - w
        val or = r + w
        val ob = b + w
        face(ol, ot, or, ot, r, t, l, t, top)
        face(or, ot, or, ob, r, b, r, t, right)
        face(or, ob, ol, ob, l, b, r, b, bottom)
        face(ol, ob, ol, ot, l, t, l, b, left)
    }

    private fun DrawScope.face(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float, color: Color) {
        face.rewind()
        face.moveTo(x0, y0)
        face.lineTo(x1, y1)
        face.lineTo(x2, y2)
        face.lineTo(x3, y3)
        face.close()
        drawPath(face, color)
    }

    companion object {
        /** Short side of the map the sizes below are given for. */
        private const val REF_SHORT_SIDE = 3835f

        /** Width of the whole frame, from the map's edge to the table. */
        const val FRAME = 64f

        // From the map's edge outwards: lip, brass, inner bevel, flat face, outer bevel.
        private const val LIP = 1.8f
        private const val BRASS = 8f
        private const val FRAME_FACE_INNER = 20f
        private const val FRAME_FACE_OUTER = 50f

        private const val SHADOW_DX = 14f
        private const val SHADOW_DY = 44f
        private const val SHADOW_SPREAD = 90f
        private const val SHADOW_LAYERS = 10

        // Ten layers over each other give the shadow's core an alpha of 0.65.
        private const val SHADOW_LAYER_ALPHA = 0.1f

        private const val SHADE_TOP = 46f
        private const val SHADE_LEFT = 36f
        private const val SHADE_FAR = 18f

        /** Radius of the table's lit patch, in map widths. */
        private const val TABLE_GLOW = 1.15f

        // Unit-space rectangles large enough for any view the pan bounds allow.
        private const val UNIT_REACH = 4f
        private const val GRAIN_REACH = 8192f

        private val TABLE_GRAIN = 0.8.dp
        private val FRAME_GRAIN = 0.5.dp

        private val TableGlow = Brush.radialGradient(0.25f to Color(0xFF4D3826), 1f to Color(0xFF1E150D), center = Offset.Zero, radius = 1f)
        private val FrameWood = Color(0xFF553B27)
        private val FrameLip = Color(0xFF1A120B)
        private val OuterTop = Color(0xFF84613F)
        private val OuterRight = Color(0xFF3C2A1B)
        private val OuterBottom = Color(0xFF2B1D12)
        private val OuterLeft = Color(0xFF684A30)
        private val InnerTop = Color(0xFF2A1C11)
        private val InnerRight = Color(0xFF6A4C32)
        private val InnerBottom = Color(0xFF7B5A3C)
        private val InnerLeft = Color(0xFF33231A)
        private val Brass = Brush.linearGradient(
            0f to Color(0xFFECD590), 0.5f to Color(0xFFA3843C), 1f to Color(0xFFDCC078),
            start = Offset.Zero, end = Offset(1f, 1f),
        )
        private val FadeDown = Brush.verticalGradient(0f to Color.Black, 1f to Color.Transparent, startY = 0f, endY = 1f)
        private val FadeRight = Brush.horizontalGradient(0f to Color.Black, 1f to Color.Transparent, startX = 0f, endX = 1f)

        /** View pixels per frame unit at [scale] view pixels per map pixel. */
        fun unit(scale: Float, mapW: Int, mapH: Int): Float = scale * min(mapW, mapH) / REF_SHORT_SIDE

        private const val GRAIN_SIZE = 256
        private const val GRAIN_STEP = 4

        /** The strongest streak's alpha, in 1/255 steps. */
        private const val GRAIN_ALPHA = 20

                private val WoodGrain: ImageBitmap by lazy { woodGrain() }

        /**
         * A tile of wood grain: faint light and dark streaks along x that wander from row to row,
         * with a slow wave across. Always the same tile (a fixed seed).
         *
         * The streaks are 4 × 1 px cells of white or black at an alpha of 0..[GRAIN_ALPHA]/255.
         * The cells do not overlap, so each colour and alpha level is one path of cells, drawn
         * once: about 40 draw calls instead of one per cell.
         */
        private fun woodGrain(): ImageBitmap {
            val n = GRAIN_SIZE
            var seed = 7
            fun next(): Float {
                seed = seed * 1664525 + 1013904223
                return (seed ushr 8) / 16777216f
            }
            val phase = next() * 2f * PI.toFloat()
            val light = Array(GRAIN_ALPHA + 1) { Path() }
            val dark = Array(GRAIN_ALPHA + 1) { Path() }
            var row = 0f
            for (y in 0 until n) {
                row = row * 0.8f + (next() - 0.5f) * 0.55f
                for (x in 0 until n step GRAIN_STEP) {
                    val v = row + 0.12f * sin(x.toFloat() / n * 4f * PI.toFloat() + phase)
                    val level = (min(1f, abs(v)) * GRAIN_ALPHA).roundToInt()
                    if (level == 0) continue
                    (if (v > 0f) light else dark)[level].addRect(Rect(x.toFloat(), y.toFloat(), (x + GRAIN_STEP).toFloat(), y + 1f))
                }
            }
            val image = ImageBitmap(n, n)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(n.toFloat(), n.toFloat())) {
                for (level in 1..GRAIN_ALPHA) {
                    drawPath(light[level], Color.White, alpha = level / 255f)
                    drawPath(dark[level], Color.Black, alpha = level / 255f)
                }
            }
            return image
        }
    }
}

/** Test-only copy of [drawBorderTiles] at 58a84e8: every plan drawn added (Plus) in one layer. */
internal fun DrawScope.drawBorderTiles58a84e8(tiles: Map<TileKey, ImageBitmap>, plan: List<BorderDraw>, visible: Rect) {
    if (plan.isEmpty()) return
    val canvas = drawContext.canvas
    canvas.saveLayer(visible, Paint())
    try {
        for (d in plan) {
            val image = tiles[d.key] ?: continue
            val clip = d.clip
            if (clip == null) drawLevelTile58a84e8(d.key, image, d.weight)
            else clipRect(clip.left, clip.top, clip.right, clip.bottom) { drawLevelTile58a84e8(d.key, image, d.weight) }
        }
    } finally {
        canvas.restore()
    }
}

private fun DrawScope.drawLevelTile58a84e8(key: TileKey, image: ImageBitmap, weight: Float) {
    val z = OverlayTiles.zoomOf(key.level)
    scale(1f / z, 1f / z, pivot = Offset.Zero) {
        translate(key.x * OverlayTiles.TILE.toFloat(), key.y * OverlayTiles.TILE.toFloat()) {
            drawImage(image, alpha = weight, blendMode = BlendMode.Plus)
        }
    }
}
