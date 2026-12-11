package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.ceil

/** The pieces [MapStamps] bakes: a unit token, an empty-centre mark ([drawScMark]) or a centre ring ([drawCentreRing]). */
internal enum class StampKind { Token, Mark, Ring }

/**
 * A stamp of [MapStamps]. [fill]: the token's power colour, or the centre owner's colour (null: a
 * neutral centre). [fleet] and the power [mark] are for tokens, [gold] for marks and rings.
 */
internal data class StampKey(
    val kind: StampKind,
    val fill: Color? = null,
    val fleet: Boolean = false,
    val mark: String? = null,
    val gold: Boolean = false,
)

/**
 * Unit tokens, supply-centre marks and rings baked once into one bitmap grid. A frame then draws
 * a bitmap per piece: the token paths, drawn live, made the GPU tessellate them again at every new
 * zoom scale, which cost more than all the map names together.
 *
 * A stamp is baked [unitPx] pixels per unit radius (the token's half width for tokens and rings,
 * the mark's radius for marks) with [EXTENT] units of room each way for the gold ring, the token
 * outline and the power mark. [COLUMNS] cells per row keep the bitmap within texture limits.
 */
internal class MapStamps(val image: ImageBitmap, private val cell: Int, private val unitPx: Float, private val index: Map<StampKey, Int>) {
    fun has(key: StampKey): Boolean = key in index

    /** Draws [key] centred on [center] with a unit radius of [radius] (current coordinates); false if it is not baked. */
    fun draw(scope: DrawScope, key: StampKey, center: Offset, radius: Float): Boolean {
        val i = index[key] ?: return false
        val s = radius / unitPx
        scope.withTransform({
            translate(center.x, center.y)
            scale(s, s, Offset.Zero)
            translate(-cell / 2f, -cell / 2f)
        }) {
            drawImage(image, srcOffset = IntOffset(i % COLUMNS * cell, i / COLUMNS * cell), srcSize = IntSize(cell, cell), dstSize = IntSize(cell, cell))
        }
        return true
    }

    companion object {
        /** Room each way in unit radii: the gold ring around a token reaches [PieceSizes.RING_OUTER]. */
        const val EXTENT = 1.7f
        const val COLUMNS = 16

        /** Bakes [keys] at [unitPx] pixels per unit radius (the largest radius they are drawn at, for sharp edges). */
        fun bake(keys: Collection<StampKey>, unitPx: Float, upload: (ImageBitmap) -> ImageBitmap = { it }): MapStamps {
            val list = keys.distinct()
            val cell = ceil(2f * EXTENT * unitPx).toInt() + 2
            val n = list.size.coerceAtLeast(1)
            val image = ImageBitmap(cell * minOf(n, COLUMNS), cell * ((n + COLUMNS - 1) / COLUMNS))
            val canvas = Canvas(image)
            CanvasDrawScope().draw(UNIT_DENSITY, LayoutDirection.Ltr, canvas, Size(image.width.toFloat(), image.height.toFloat())) {
                list.forEachIndexed { i, k ->
                    val c = Offset(i % COLUMNS * cell + cell / 2f, i / COLUMNS * cell + cell / 2f)
                    when (k.kind) {
                        StampKind.Token -> drawUnitToken(if (k.fleet) "Fleet" else "Army", c, 2f * unitPx, k.fill ?: Color.Gray, k.mark)
                        StampKind.Mark -> drawScMark(c, unitPx, k.fill, k.gold)
                        StampKind.Ring -> drawCentreRing(c, 2f * unitPx, k.fill, k.gold)
                    }
                }
            }
            return MapStamps(upload(image), cell, unitPx, list.withIndex().associate { it.value to it.index })
        }
    }
}
