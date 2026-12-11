package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform

/** Dark brown ink of borders, markers and labels. */
val MapInk = Color(0xFF3B2A1A)

/** Paper colour of marker centres and label halos. */
val MapPaper = Color(0xFFF3E9D2)

/** Ink of sea borders and sea labels. */
val MapSeaInk = Color(0xFF2E4A5C)

/** Shown under the map's tiles until they load, and around a map without a table ([MapTable]). */
val MapBackdrop = Color(0xFFCFC3A6)

/**
 * Unit-token outlines in unit space (radius 1, centred at the origin). Every animation frame
 * draws ~30 tokens; building these paths per frame re-generated ~200 segments on the UI thread
 * and replayed them on the RenderThread, so the shapes are built once and drawn through one
 * transform. Stroke widths below are unit-space: under the [size]/2 scale they render as the
 * same pixel widths the direct construction produced.
 */
private object TokenShapes {
    val armyShield = Path().apply {
        moveTo(-0.84f, -0.88f)
        lineTo(0.84f, -0.88f)
        lineTo(0.84f, 0.06f)
        quadraticTo(0.84f, 0.66f, 0f, 1f)
        quadraticTo(-0.84f, 0.66f, -0.84f, 0.06f)
        close()
    }

    /** The two long blades of the army cross, drawn as one path. */
    val armyBlades = Path().apply {
        moveTo(-0.44f, -0.52f)
        lineTo(0.4f, 0.44f)
        moveTo(0.44f, -0.52f)
        lineTo(-0.4f, 0.44f)
    }

    /** The two short guard blades, drawn as one path with their own thinner stroke. */
    val armyGuards = Path().apply {
        moveTo(-0.5f, 0.14f)
        lineTo(-0.12f, 0.46f)
        moveTo(0.5f, 0.14f)
        lineTo(0.12f, 0.46f)
    }

    val fleetHull = Path().apply {
        moveTo(-0.66f, 0.14f)
        lineTo(0.66f, 0.14f)
        lineTo(0.42f, 0.52f)
        lineTo(-0.42f, 0.52f)
        close()
    }

    val fleetSails = Path().apply {
        moveTo(-0.06f, -0.66f)
        lineTo(-0.06f, 0.04f)
        lineTo(-0.52f, 0.04f)
        close()
        moveTo(0.08f, -0.5f)
        lineTo(0.08f, 0.04f)
        lineTo(0.48f, 0.04f)
        close()
    }
}

/**
 * Draws our own unit token, centred at [center], [size] pixels wide: an army is a shield with
 * crossed swords, a fleet is a round badge with a sailing ship. Both are filled with [fill].
 * A [mark] (colour-blind mode: the power's pattern) adds the power mark ([drawPowerMark]) at
 * the top right. A [halo] colour draws a paper-coloured band around the outer shape first, so
 * a build silhouette ([BuildColor]) reads apart from the fill under it.
 */
fun DrawScope.drawUnitToken(type: String, center: Offset, size: Float, fill: Color, mark: String? = null, halo: Color? = null) {
    val r = size / 2f
    withTransform({
        translate(center.x, center.y)
        scale(r, r, Offset.Zero)
    }) {
        if (type == "Fleet") {
            // The default circle centre is the canvas centre, not the token origin.
            if (halo != null) drawCircle(halo, 1f, Offset.Zero, style = Stroke(width = 0.36f, join = StrokeJoin.Round))
            drawCircle(fill, 1f, Offset.Zero)
            drawCircle(MapInk, 1f, Offset.Zero, style = Stroke(width = 0.18f, join = StrokeJoin.Round))
            drawPath(TokenShapes.fleetHull, Color.White)
            drawPath(TokenShapes.fleetSails, Color.White)
        } else {
            if (halo != null) drawPath(TokenShapes.armyShield, halo, style = Stroke(width = 0.36f, join = StrokeJoin.Round))
            drawPath(TokenShapes.armyShield, fill)
            drawPath(TokenShapes.armyShield, MapInk, style = Stroke(width = 0.18f, join = StrokeJoin.Round))
            drawPath(TokenShapes.armyBlades, Color.White, style = Stroke(width = 0.22f, cap = StrokeCap.Round))
            drawPath(TokenShapes.armyGuards, Color.White, style = Stroke(width = 0.176f, cap = StrokeCap.Round))
        }
        if (mark != null) drawPowerMark(mark, Offset(0.8f, -0.8f), 0.6f)
    }
}

/** Fill of a neutral supply centre's mark and ring. */
val NeutralCentre = Color(0xFFFFFCF0)

/** Gold of the outer ring that marks the human's own supply centres. */
val CentreGold = Color(0xFFD9B868)

// Radii of a ring around a token, in token radii (outside in): gold edge, ink edge, owner
// colour, paper; the token sits on the paper, which keeps a dark owner colour apart from the
// token's ink outline. Gold reaches PieceSizes.RING_OUTER.
private const val RING_INK = 1.44f
private const val RING_FILL = 1.35f
private const val RING_PAPER = 1.15f
private const val RING_GOLD_EDGE = 0.07f

// Radii of an empty-centre mark, in mark radii: owner colour and centre dot inside the ink edge.
private const val MARK_FILL = 0.76f
private const val MARK_DOT = 0.26f
private const val MARK_GOLD_EDGE = 0.12f

/** A gold disc of [radius] with an ink edge [edge] wide inside it. */
private fun DrawScope.drawGold(center: Offset, radius: Float, edge: Float) {
    drawCircle(CentreGold, radius, center)
    drawCircle(MapInk, radius - edge / 2f, center, style = Stroke(width = edge))
}

/**
 * An empty supply centre (K3): an ink edge of [radius] pixels, the owner's colour [fill] (null:
 * a neutral centre, paper) and a centre dot (white on a colour, ink on paper). [gold] (the
 * human's centre) adds a gold outer ring up to [PieceSizes.MARK_GOLD] radii.
 */
fun DrawScope.drawScMark(center: Offset, radius: Float, fill: Color?, gold: Boolean = false) {
    if (gold) drawGold(center, radius * PieceSizes.MARK_GOLD, radius * MARK_GOLD_EDGE)
    drawCircle(MapInk, radius, center)
    drawCircle(fill ?: NeutralCentre, radius * MARK_FILL, center)
    drawCircle(if (fill == null) MapInk else Color.White, radius * MARK_DOT, center)
}

/**
 * The ring around a unit token [tokenSize] pixels wide standing on a supply centre (K3): an ink
 * edge, a band in the centre owner's colour [fill] (null: neutral, paper) and a white disc under
 * the token. [gold] (the human's centre) adds a gold outer ring up to [PieceSizes.RING_OUTER].
 * Draw the token over it.
 */
fun DrawScope.drawCentreRing(center: Offset, tokenSize: Float, fill: Color?, gold: Boolean = false) {
    val r = tokenSize / 2f
    if (gold) drawGold(center, r * PieceSizes.RING_OUTER, r * RING_GOLD_EDGE)
    drawCircle(MapInk, r * RING_INK, center)
    drawCircle(fill ?: NeutralCentre, r * RING_FILL, center)
    drawCircle(Color.White, r * RING_PAPER, center)
}
