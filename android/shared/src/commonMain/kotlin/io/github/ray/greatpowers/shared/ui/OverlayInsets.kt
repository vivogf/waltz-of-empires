package io.github.ray.greatpowers.shared.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.map.ArcSide
import kotlin.math.max
import kotlin.math.min

/**
 * The insets every overlay keeps clear of (VAL-APP-008): the cutout and the visible system bars.
 * Bars hidden by immersive mode take no room, so the map and the panels get the whole screen
 * but the cutout; a bar an edge swipe shows overlays the app for a moment. This is
 * `safeDrawing`.
 */
expect val WindowInsets.Companion.overlaySafe: WindowInsets
    @Composable get

/**
 * The cutout's bounding rects in root pixels; empty without a cutout. A panel that keeps to one
 * band of an edge (the top bar, the order line) needs the cutout inset there only when a rect
 * lies in that band ([inBand]).
 */
expect val cutoutRects: List<Rect>
    @Composable get

/** Cutout rects for desktop tests, which have no window insets. */
val LocalTestCutouts = staticCompositionLocalOf<List<Rect>> { emptyList() }

/** Overlay-safe insets for desktop tests (a cutout's side inset); null: the window's own. */
val LocalTestInsets = staticCompositionLocalOf<WindowInsets?> { null }

/**
 * Whether a rect lies on the [left] (else the right) half of a [width] px wide root and overlaps
 * the rows from [top] to [bottom] (root pixels).
 */
fun List<Rect>.inBand(top: Float, bottom: Float, left: Boolean, width: Float): Boolean =
    any { it.top < bottom && it.bottom > top && (if (left) it.left < width / 2 else it.right > width / 2) }

/** Pads the content by [WindowInsets.Companion.overlaySafe]. */
fun Modifier.overlaySafePadding(): Modifier = composed { windowInsetsPadding(WindowInsets.overlaySafe) }

/**
 * The HUD panels that cover the map (top bar, bottom bar, side panel), in root pixels: the one
 * source of the free map area. Each panel reports itself with [Modifier.coversMap]; [freeMapArea]
 * turns the reports into the free area.
 */
@Stable
class MapCovers {
    private val covers = mutableStateMapOf<Any, Rect>()

    /** The reported panel bounds (root pixels). */
    val rects: Collection<Rect> get() = covers.values

    fun report(key: Any, bounds: Rect) {
        if (covers[key] != bounds) covers[key] = bounds
    }

    fun remove(key: Any) {
        covers.remove(key)
    }
}

/**
 * The room the order arc takes beside the selected unit: [depth] out from the unit on [side]
 * and [halfSpan] to each side of the unit across that axis. The selection camera keeps the
 * unit at least that far from the free area's edges, so the arc fits there without a flip.
 * The HUD sets it with `CompositionLocalProvider(LocalArcRoom provides …)`; the default is the
 * fan with labels at font scale 1 (164 dp deep, four 48 dp slots).
 */
data class ArcRoomSpec(val side: ArcSide = ArcSide.Right, val depth: Dp = 164.dp, val halfSpan: Dp = 96.dp)

val LocalArcRoom = staticCompositionLocalOf { ArcRoomSpec() }

/** The app's one [MapCovers]; device tests read it to measure the free map area. */
val AppMapCovers = MapCovers()

/** One app-wide [MapCovers]: panels and the map may sit in different subtrees, so no provider is needed. */
val LocalMapCovers = staticCompositionLocalOf { AppMapCovers }

/**
 * Reports this element, while it is shown, as a HUD panel over the map. The selection camera
 * then frames the selected unit in the map area clear of it (see [freeMapArea]).
 */
fun Modifier.coversMap(): Modifier = composed {
    val covers = LocalMapCovers.current
    val key = remember { Any() }
    DisposableEffect(covers) { onDispose { covers.remove(key) } }
    onGloballyPositioned { covers.report(key, it.boundsInRoot()) }
}

/**
 * The part of [view] (the map, root pixels) clear of [safe] (the overlay-safe rect, root pixels)
 * and of every rect in [covers], each grown by [pad]. A cover cuts a band off the edge of [view]
 * where that band takes the smallest share of its axis, so a top bar takes a top band, a side
 * panel (even a tall one) a side band and a corner button the band of its nearer edge. When the bands would leave
 * less than [minShare] of the view on an axis, that axis keeps only the safe rect. With
 * [sideways] (the turn results' camera) the width keeps its bands down to [SIDE_SHARE] of the
 * view, so a narrow phone keeps the band beside the results card (about a third of the width);
 * and when the top and bottom bands leave too little height, a cover that can instead takes its
 * nearer side band (the one that leaves the largest bands first, until the height is enough),
 * as long as the width left stays at least [SIDE_SHARE]: the bottom-left results card then cuts
 * the left, not the whole free height.
 */
fun freeMapArea(view: Rect, safe: Rect, covers: Collection<Rect>, pad: Float, minShare: Float = 0.4f, sideways: Boolean = false): Rect {
    val across = if (sideways) SIDE_SHARE else minShare
    val plain = freeArea(view, safe, covers, pad, minShare, emptySet(), across)
    if (!sideways || plain.second.height >= minShare * view.height) return plain.first
    // While the bands leave too little height, turn to its side edge the cover that leaves the
    // largest bands, as long as that gains height and the width stays at least [SIDE_SHARE].
    val sides = HashSet<Rect>()
    var bands = plain.second
    while (bands.height < minShare * view.height) {
        var best: Rect? = null
        var bestBands = bands
        for (c in covers) {
            if (c in sides || !c.overlaps(view)) continue
            val tried = freeArea(view, safe, covers, pad, minShare, sides + c, across).second
            if (tried.width < across * view.width || tried.height <= bands.height) continue
            if (best == null || tried.width * tried.height > bestBands.width * bestBands.height) {
                best = c
                bestBands = tried
            }
        }
        sides += best ?: break
        bands = bestBands
    }
    return freeArea(view, safe, covers, pad, minShare, sides, across).first
}

/**
 * The free map area with every cover cutting the nearer of its top and bottom bands, however
 * little height that leaves: the wide strip above a bottom-left results card. The turn results'
 * camera frames a pick in it when the pick's ends do not fit beside the card ([freeMapArea]
 * sideways). Null when nothing is left.
 */
fun freeMapAcross(view: Rect, safe: Rect, covers: Collection<Rect>, pad: Float): Rect? =
    freeArea(view, safe, covers, pad, 0f, emptySet(), 0f, across = true).first.takeIf { it.width > 0f && it.height > 0f }

/** The least share of the view's width that [freeMapArea] sideways keeps beside the side bands. */
internal const val SIDE_SHARE = 0.3f

/**
 * [freeMapArea] with each cover in [sides] cutting its nearer side band (with [across], every
 * cover its nearer top or bottom band); also the bands themselves, before the [minShare] rule
 * ([widthShare] across) drops an axis.
 */
private fun freeArea(view: Rect, safe: Rect, covers: Collection<Rect>, pad: Float, minShare: Float, sides: Set<Rect>, widthShare: Float = minShare, across: Boolean = false): Pair<Rect, Rect> {
    var l = max(view.left, safe.left)
    var t = max(view.top, safe.top)
    var r = min(view.right, safe.right)
    var b = min(view.bottom, safe.bottom)
    var cl = l
    var ct = t
    var cr = r
    var cb = b
    for (c in covers) {
        if (!c.overlaps(view)) continue
        val w = view.width.coerceAtLeast(1f)
        val h = view.height.coerceAtLeast(1f)
        val depths = listOf((c.bottom - view.top) / h, (c.right - view.left) / w, (view.bottom - c.top) / h, (view.right - c.left) / w)
        val edge = when {
            across -> if (depths[0] <= depths[2]) 0 else 2
            c in sides -> if (depths[1] <= depths[3]) 1 else 3
            else -> depths.indices.minBy { depths[it] }
        }
        when (edge) {
            0 -> ct = max(ct, c.bottom + pad)
            1 -> cl = max(cl, c.right + pad)
            2 -> cb = min(cb, c.top - pad)
            else -> cr = min(cr, c.left - pad)
        }
    }
    val bands = Rect(cl, ct, cr, cb)
    if (cr - cl >= widthShare * view.width) {
        l = cl
        r = cr
    }
    if (cb - ct >= minShare * view.height) {
        t = ct
        b = cb
    }
    return Rect(l, t, r, b) to bands
}
