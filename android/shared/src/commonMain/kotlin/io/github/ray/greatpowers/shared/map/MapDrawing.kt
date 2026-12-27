package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.abs
import kotlin.math.sqrt

/** Dark brown ink of borders, markers and labels. */
val MapInk = Color(0xFF3B2A1A)

/** Paper colour of marker centres and label halos. */
val MapPaper = Color(0xFFF3E9D2)

/** Ink of sea borders and sea labels. */
val MapSeaInk = Color(0xFF2E4A5C)

/** Shown under the map's tiles until they load, and around a map without a table ([MapTable]). */
val MapBackdrop = Color(0xFFCFC3A6)

private const val SHIELD_X = 0.84f
private const val SHIELD_TOP = 0.88f
private const val SHIELD_SIDE = 0.06f
private const val SHIELD_CONTROL = 0.66f

/**
 * Unit-token outlines in unit space (radius 1, centred at the origin). Every animation frame
 * draws ~30 tokens; building these paths per frame re-generated ~200 segments on the UI thread
 * and replayed them on the RenderThread, so the shapes are built once and drawn through one
 * transform. Stroke widths below are unit-space: under the [size]/2 scale they render as the
 * same pixel widths the direct construction produced.
 */
private object TokenShapes {
    val armyShield = Path().apply {
        moveTo(-SHIELD_X, -SHIELD_TOP)
        lineTo(SHIELD_X, -SHIELD_TOP)
        lineTo(SHIELD_X, SHIELD_SIDE)
        quadraticTo(SHIELD_X, SHIELD_CONTROL, 0f, 1f)
        quadraticTo(-SHIELD_X, SHIELD_CONTROL, -SHIELD_X, SHIELD_SIDE)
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

    /** The fleet's round outline. */
    val fleetDisc = Path().apply { addOval(Rect(-1f, -1f, 1f, 1f)) }
}

/** A token's outline grown by its ink edge (half the 0.18 stroke) and an anti-alias rim. */
private const val TOKEN_OUTSIDE = 1.1f

/** Distance to the visible outline on a unit ray pointing from the centre towards an arrow. */
internal fun tokenEdge(fleet: Boolean, size: Float, ray: Offset): Float {
    val r = size * 0.5f * TOKEN_OUTSIDE
    if (fleet) return r
    val x = abs(ray.x)
    val y = ray.y
    if (-y * SHIELD_X >= x * SHIELD_TOP) return r * SHIELD_TOP / -y
    if (y * SHIELD_X <= x * SHIELD_SIDE) return r * SHIELD_X / x
    // Intersect the ray with the rounded lower edge. Its Bezier parameter runs
    // from the end of the vertical side to the bottom point. Mirror the left half.
    val b = 2f * (SHIELD_CONTROL - SHIELD_SIDE)
    val a = SHIELD_X * y + (1f - SHIELD_SIDE - b) * x
    val c = SHIELD_X * y - SHIELD_SIDE * x
    val t = 2f * c / (b * x + sqrt(b * b * x * x + 4f * a * c))
    val px = SHIELD_X * (1f - t * t)
    val py = SHIELD_SIDE + b * t + (1f - SHIELD_SIDE - b) * t * t
    return r * (px * x + py * y)
}

/**
 * Draws [block] everywhere but on the unit token [size] pixels wide at [center], its ink edge
 * included: a fleet's disc or an army's shield, as [drawUnitToken] draws them.
 */
internal fun DrawScope.drawOutsideToken(fleet: Boolean, center: Offset, size: Float, block: DrawScope.() -> Unit) {
    val r = size / 2f * TOKEN_OUTSIDE
    if (r <= 0f) return block()
    withTransform({
        translate(center.x, center.y)
        scale(r, r, Offset.Zero)
    }) {
        clipPath(if (fleet) TokenShapes.fleetDisc else TokenShapes.armyShield, ClipOp.Difference) {
            withTransform({
                scale(1f / r, 1f / r, Offset.Zero)
                translate(-center.x, -center.y)
            }) { block() }
        }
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
        // In half token widths here: the mark's place and size are the name layout's too (PieceReach).
        if (mark != null) drawPowerMark(mark, Offset(2f * PieceSizes.POWER_MARK_AT, -2f * PieceSizes.POWER_MARK_AT), 2f * PieceSizes.POWER_MARK_RADIUS)
    }
}

/** Fill of a neutral supply centre's mark. */
val NeutralCentre = Color(0xFFFFFCF0)

// Radii of a supply-centre mark, in mark radii: owner colour and centre dot inside the ink edge;
// the human's own centre adds a white ring up to OWN_WHITE in a dark frame up to PieceSizes.MARK_OWN.
private const val MARK_FILL = 0.76f
internal const val MARK_DOT = 0.26f
private const val OWN_WHITE = 1.2f

/**
 * A supply-centre mark: an ink edge of [radius] pixels, the owner's colour [fill] (null: a neutral
 * centre, paper) and a centre dot (white on a colour, ink on paper). [own] (the human's centre)
 * adds a white ring in a dark frame up to [PieceSizes.MARK_OWN] radii (not gold: gold and
 * Turkey's yellow are too close).
 */
fun DrawScope.drawScMark(center: Offset, radius: Float, fill: Color?, own: Boolean = false) {
    if (own) {
        drawCircle(MapInk, radius * PieceSizes.MARK_OWN, center)
        drawCircle(Color.White, radius * OWN_WHITE, center)
    }
    drawCircle(MapInk, radius, center)
    drawCircle(fill ?: NeutralCentre, radius * MARK_FILL, center)
    drawCircle(if (fill == null) MapInk else Color.White, radius * MARK_DOT, center)
}

/**
 * The badge of a supply centre a unit stands on, centred on [center] ([scBadgeCentre]): the
 * centre's mark ([drawScMark]) at [PieceSizes.BADGE_MARK] × [radius] (the empty-centre mark's
 * radius) on a paper disc that reaches [scBadgeRadius]. Draw it over the token.
 */
fun DrawScope.drawScBadge(center: Offset, radius: Float, fill: Color?, own: Boolean = false) {
    drawCircle(MapPaper, scBadgeRadius(radius, own), center)
    drawScMark(center, radius * PieceSizes.BADGE_MARK, fill, own)
}
