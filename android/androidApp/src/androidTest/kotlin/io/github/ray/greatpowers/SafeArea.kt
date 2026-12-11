package io.github.ray.greatpowers

import android.app.Activity
import android.graphics.Rect
import android.os.Build
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * The safe rectangle of VAL-APP-008 in window pixels: the window minus the cutout insets and the
 * visible system bars on all four edges. Bars hidden by immersive mode take no room (a bar an
 * edge swipe shows overlays the app for a moment). The app pads its full-height panels by the
 * same insets; a panel in one band of an edge (the top bar, the order line) may leave the cutout
 * inset where no cutout lies ([clearOfCutout]).
 */
fun overlaySafeRect(activity: Activity): Rect {
    val view = activity.window.decorView
    val all = ViewCompat.getRootWindowInsets(view)!!
    val bars = all.getInsets(WindowInsetsCompat.Type.systemBars())
    val cut = all.getInsets(WindowInsetsCompat.Type.displayCutout())
    return Rect(
        maxOf(bars.left, cut.left),
        maxOf(bars.top, cut.top),
        view.width - maxOf(bars.right, cut.right),
        view.height - maxOf(bars.bottom, cut.bottom),
    )
}

/** The window minus the visible system bars only, in window pixels. */
fun barSafeRect(activity: Activity): Rect {
    val view = activity.window.decorView
    val bars = ViewCompat.getRootWindowInsets(view)!!.getInsets(WindowInsetsCompat.Type.systemBars())
    return Rect(bars.left, bars.top, view.width - bars.right, view.height - bars.bottom)
}

/** The cutout's bounding rects in window pixels; empty without a cutout. */
fun cutoutRects(activity: Activity): List<Rect> =
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) emptyList() else activity.window.decorView.rootWindowInsets?.displayCutout?.boundingRects.orEmpty()

/** [rect] is inside [barSafe] and overlaps no rect of [cutouts]. */
fun clearOfCutout(rect: Rect, barSafe: Rect, cutouts: List<Rect>): Boolean =
    barSafe.contains(rect) && cutouts.none { Rect.intersects(it, rect) }

/**
 * Controls of the panels that keep to one band of an edge (the top bar, the order line, Skip):
 * they may pass beside the cutout, so they are checked with [clearOfCutout], not the whole edge.
 */
val BAND_PANEL_TAGS = setOf("top-bar", "phase-pill", "btn:hide-hud", "prompt-pill", "hint-pill", "build-count", "btn:back-to-types", "order-unit", "btn:cancel-order", "btn:skip-anim")

/**
 * Tag prefixes of the same kind of band panel: the turn results strip on the bottom edge and its
 * cards (padded like the order line), each control and text checked on its own.
 */
val BAND_PANEL_PREFIXES = listOf("results-", "btn:results-", "conflict-", "btn:conflict-")

/**
 * The game HUD's safe test in window pixels: inside [overlaySafeRect], or for a [BAND_PANEL_TAGS]
 * or [BAND_PANEL_PREFIXES] control inside the visible bars and clear of the cutout rects.
 */
fun hudSafe(activity: Activity): (String, androidx.compose.ui.geometry.Rect) -> Boolean {
    val safe = overlaySafeRect(activity)
    val bars = barSafeRect(activity)
    val cutouts = cutoutRects(activity)
    return { tag, r ->
        val box = Rect(r.left.toInt() + 1, r.top.toInt() + 1, kotlin.math.ceil(r.right).toInt() - 1, kotlin.math.ceil(r.bottom).toInt() - 1)
        // The strip's own glass ("results-panel") is no control: it keeps the strict test.
        val band = tag in BAND_PANEL_TAGS || (tag != "results-panel" && BAND_PANEL_PREFIXES.any { tag.startsWith(it) })
        safe.contains(box) || (band && clearOfCutout(box, bars, cutouts))
    }
}

/** [overlaySafeRect] as a Compose rect. */
fun overlaySafeComposeRect(activity: Activity): androidx.compose.ui.geometry.Rect =
    overlaySafeRect(activity).let { androidx.compose.ui.geometry.Rect(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()) }
