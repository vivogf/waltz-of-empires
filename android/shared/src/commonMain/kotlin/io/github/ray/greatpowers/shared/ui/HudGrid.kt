package io.github.ray.greatpowers.shared.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The one size grid of the game HUD: every tap target is at least [ROW] square, every icon
 * [ICON], every corner [RADIUS]; panels keep [PAD] inside. Text comes in three sizes ([HudText]).
 * The compact frame: the top bar [BAR] tall, the rail [RAIL] wide with [TILE] unit tiles in
 * [ROW] cells, the order line [LINE] tall, Ready and the restore button [CORNER] square, each
 * plus the inset of the screen edges it touches ([EdgePad]).
 */
object HudGrid {
    /** The least touch target (menu rows, rail cells, buttons): 48 dp. */
    val ROW = 48.dp

    val ICON = 20.dp
    val RADIUS = 6.dp
    val GAP = 8.dp
    val PAD = 12.dp

    /** Height of the top bar's glass (its hide button's [ROW] tap cell reaches below it unseen). */
    val BAR = 32.dp

    /** Height of the order line's glass (its buttons rise above it as [ROW] tabs). */
    val LINE = 36.dp

    /** Side of a unit tile as drawn; its tap cell is [ROW]. */
    val TILE = 40.dp
    val TILE_GAP = 4.dp

    /** Width of the one-column rail: a [ROW] cell and its padding. */
    val RAIL = ROW + TILE_GAP * 2

    /** The rail shows tiles in two columns only above this many units. */
    const val ONE_COLUMN_UNITS = 6

    /** Side of Ready and of the restore button as drawn; their tap cell is [ROW]. */
    val CORNER = 44.dp

    val shape = RoundedCornerShape(RADIUS)
}

/**
 * The overlay-safe inset on each screen edge a frame panel touches, absolute (left is the
 * screen's left). The panel's glass reaches the screen edge and pads its controls by these, so
 * the controls stay in the overlay-safe area.
 */
@Immutable
data class EdgePad(val left: Dp = 0.dp, val top: Dp = 0.dp, val right: Dp = 0.dp, val bottom: Dp = 0.dp) {
    fun values(): PaddingValues = PaddingValues.Absolute(left, top, right, bottom)
}

/** The [EdgePad] of the frame slot a HUD panel is placed in (the rail, the bottom line). */
val LocalEdgePad = staticCompositionLocalOf { EdgePad() }

/** The HUD text sizes: [body] 15 sp, [small] 12 sp and the serif [date] 18 sp of the top bar. */
object HudText {
    // Material 3's body style underneath: a glyph from a fallback font (the arrow of "London →
    // North Sea") keeps to its line there, while a bare TextStyle overflows it.
    private val base = Typography().bodyLarge
    val body = base.copy(fontSize = 15.sp, lineHeight = 22.sp)
    val bodyBold = base.copy(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    val small = base.copy(fontSize = 12.sp, lineHeight = 16.sp)
    val date = base.copy(fontSize = 18.sp, lineHeight = 24.sp, fontFamily = FontFamily.Serif)
}
