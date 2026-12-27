package io.github.ray.greatpowers.shared.map

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * A snapshot of the map transform: a map point (x, y) is drawn at
 * `(offsetX + x * fitScale * zoom, offsetY + y * fitScale * zoom)` in viewport pixels.
 * [fitScale] maps map pixels to viewport pixels at zoom 1 (the whole map fits the viewport).
 */
@Immutable
data class MapViewState(val zoom: Float, val offsetX: Float, val offsetY: Float, val fitScale: Float) {
    fun mapToView(x: Float, y: Float): Offset = Offset(offsetX + x * fitScale * zoom, offsetY + y * fitScale * zoom)

    fun viewToMap(p: Offset): Offset = Offset((p.x - offsetX) / (fitScale * zoom), (p.y - offsetY) / (fitScale * zoom))
}

/**
 * Extra pan room past the map's edges, view pixels: the map's left edge may move up to [left]
 * right of the view's left edge, and so on.
 */
@Immutable
data class PanSlack(val left: Float = 0f, val top: Float = 0f, val right: Float = 0f, val bottom: Float = 0f) {
    /** The room both give, side by side. */
    fun intersect(o: PanSlack) = PanSlack(min(left, o.left), min(top, o.top), min(right, o.right), min(bottom, o.bottom))

    /** The room of both, side by side. */
    fun union(o: PanSlack) = PanSlack(max(left, o.left), max(top, o.top), max(right, o.right), max(bottom, o.bottom))

    companion object {
        val None = PanSlack()
    }
}

/**
 * Zoom and pan of the map. Zoom 1 = fit-screen: the whole map is visible inside the viewport
 * (the map area), scale `min(viewWidth / mapWidth, viewHeight / mapHeight)`; zoom is kept in
 * [MIN_ZOOM]..[MAX_MANUAL_ZOOM] by manual gestures. Each axis is bounded on its own: where the scaled map is larger than
 * the viewport it covers the viewport, where it is smaller it is centred.
 *
 * With a [focus] (map pixels) the first size opens the default view (architecture §13):
 * cover-width (the map as wide as the viewport, at most [MAX_ZOOM]) centred on [focus] and
 * clamped to the pan bounds. Without one the first size opens at [minZoom].
 *
 * With [table] the map lies in a frame on a table ([MapTable]): the zoom goes down to
 * [TABLE_MIN_ZOOM], where the frame and a strip of table show around the whole map, and at
 * every zoom the map pans [tableMargin] past each of its edges, so the frame can be pulled
 * into view.
 *
 * [zoom], [offsetX] and [offsetY] change every gesture frame and must be read only in layer or
 * draw lambdas; [settled] changes once per gesture and drives stroke widths and label sizes.
 * [moving] is true from the first [gesture] step until [settle].
 */
@Stable
class MapViewport(
    val mapWidth: Int,
    val mapHeight: Int,
    val focus: Offset? = null,
    val table: Boolean = false,
    private val adaptToRotation: Boolean = table,
) {
    /** The farthest zoom: [MIN_ZOOM], or [TABLE_MIN_ZOOM] with a [table]. */
    val minZoom: Float = if (table) TABLE_MIN_ZOOM else MIN_ZOOM
    var viewWidth by mutableFloatStateOf(0f)
        private set
    var viewHeight by mutableFloatStateOf(0f)
        private set
    var zoom by mutableFloatStateOf(minZoom)
        private set
    var offsetX by mutableFloatStateOf(0f)
        private set
    var offsetY by mutableFloatStateOf(0f)
        private set
    var settled by mutableStateOf(MapViewState(1f, 0f, 0f, 0f))
        private set
    var moving by mutableStateOf(false)
        private set

    /**
     * Where a programmatic camera move ends, while it runs; null otherwise. The tiles are chosen
     * for this view, so the frames of the move neither re-record the tile layers nor fetch tiles
     * of zooms passed on the way.
     */
    var aim by mutableStateOf<MapViewState?>(null)
        private set

    fun aimAt(to: MapViewState?) {
        if (to != null) programmaticMove = true
        aim = to
    }

    /**
     * Counts the gesture steps applied so far, and the player's [fitWhole] (not a snapshot
     * state). A programmatic camera move compares it between frames: a change means the player
     * took over, and the move stops.
     */
    var gestureSteps = 0L
        private set

    /**
     * Counts the fingers put on the map (not a snapshot state). A programmatic camera move stops
     * when it changes: the map holds still under a finger, so a tap lands where the player aimed.
     */
    var touches = 0L
        private set

    /**
     * The zoom the player chose last (not a snapshot state): [minZoom] until the first pinch (the
     * opening zoom is the app's choice, not the player's) and after [fitWhole], else the zoom a
     * pinch ended at. Camera moves ([moveTo], [glide]) and one-finger
     * pans leave it, so the selection camera never zooms out below it but may undo its own zoom.
     */
    var userZoom = minZoom
        private set

    /**
     * Extra pan room past the map's edges (not a snapshot state). The selection camera sets it
     * while a unit is selected, so a unit at the map edge can still get its arc's room, and
     * clears it after it glides back on deselection. Setting it does not move the map. Each
     * [settle] shrinks it to what the settled view uses plus [selectionSlack], so room a view
     * has left (the player panned back in, a move was cut off half-way) is gone, never kept for
     * later, but the selected unit's own room stays.
     */
    var slack = PanSlack.None

    /**
     * The room the selected unit's view needs past the map's edges (not a snapshot state): set by
     * the selection camera when it plans, None after a deselection. [settle] never shrinks
     * [slack] below it.
     */
    var selectionSlack = PanSlack.None

    private data class PortraitPan(
        val top: Float,
        val bottom: Float,
        val first: Float,
        val last: Float,
        val pieceReach: Float,
    )

    private var portraitPan: PortraitPan? = null

    private var lastLandscape: Boolean? = null
    private var programmaticMove = false
    private val openingCamera: Boolean
        get() = touches == 0L && gestureSteps == 0L && !programmaticMove

    internal var sizeRevision by mutableStateOf(0L)
        private set
    internal var orientationRevision = 0L
        private set
    internal var openingRotation = 0L
        private set

    /** Extra vertical pan for pieces that the measured portrait HUD would otherwise cover. */
    internal fun setPortraitPan(top: Float, bottom: Float, pieces: List<Offset>, pieceReach: Float) {
        portraitPan = if (pieces.isEmpty()) null else PortraitPan(
            top, bottom, pieces.minOf { it.y }, pieces.maxOf { it.y }, pieceReach,
        )
    }

    /** Adjust the initial position by the smallest vertical shift that clears the player's pieces. */
    internal fun clearPortraitOpening(pieces: List<Offset>) {
        val room = portraitPan ?: return
        if (pieces.isEmpty() || viewHeight <= viewWidth || !openingCamera) return
        val fit = fitScale
        val reach = room.pieceReach * PieceSizes.screenScale(zoom)
        val first = pieces.minOf { it.y }
        val last = pieces.maxOf { it.y }
        val top = room.top + reach
        val bottom = viewHeight - room.bottom - reach
        if (top >= bottom) return
        val currentScale = fit * zoom
        if (first * currentScale + offsetY >= top && last * currentScale + offsetY <= bottom) return
        val span = last - first
        val targetZoom = if (span > 0f) min(zoom, (bottom - top) / (span * fit)).coerceAtLeast(minZoom) else zoom
        val scale = fit * targetZoom
        val targetReach = room.pieceReach * PieceSizes.screenScale(targetZoom)
        val lower = room.top + targetReach - first * scale
        val upper = viewHeight - room.bottom - targetReach - last * scale
        val x = if (targetZoom == zoom) offsetX else {
            viewWidth / 2f - (viewWidth / 2f - offsetX) * targetZoom / zoom
        }
        val y = if (lower <= upper) offsetY.coerceIn(lower, upper) else (lower + upper) / 2f
        positionCamera(targetZoom, x, y, 1f)
        settle()
    }

    private fun portraitSlack(v: MapViewState): PanSlack {
        val room = portraitPan ?: return PanSlack.None
        if (viewWidth >= viewHeight) return PanSlack.None
        val reach = room.pieceReach * PieceSizes.screenScale(v.zoom)
        if (room.top + room.bottom + 2f * reach >= viewHeight) return PanSlack.None
        val scale = v.fitScale * v.zoom
        val bottom = viewHeight - mapHeight * scale
        return PanSlack(
            top = (room.top + reach - room.first * scale - max(0f, bottom / 2f)).coerceAtLeast(0f),
            bottom = (min(bottom, bottom / 2f) - (viewHeight - room.bottom - reach - room.last * scale)).coerceAtLeast(0f),
        )
    }

    // The zoom when the fingers of the current gesture went down; NaN between gestures.
    private var pinchFrom = Float.NaN

    // The current gesture has been a pinch: every later zoom step of it sets userZoom.
    private var pinched = false

    val fitScale: Float get() = fitScale(mapWidth, mapHeight, viewWidth, viewHeight)

    /** Width of the map at zoom 1, in viewport pixels. */
    val fitWidth: Float get() = mapWidth * fitScale

    /** Height of the map at zoom 1, in viewport pixels. */
    val fitHeight: Float get() = mapHeight * fitScale

    fun resize(width: Float, height: Float) {
        if (width <= 0f || height <= 0f || width == viewWidth && height == viewHeight) return
        val first = viewWidth == 0f
        // A square intermediate layout has no orientation of its own.
        val landscape = (width > height).takeIf { width != height }
        val rotated = lastLandscape != null && landscape != null && lastLandscape != landscape
        if (landscape != null) lastLandscape = landscape
        if (rotated) orientationRevision++
        val reframe = adaptToRotation && rotated && focus != null && openingCamera
        val centre = if (adaptToRotation && !first && !reframe) {
            current().viewToMap(Offset(viewWidth / 2f, viewHeight / 2f))
        } else null
        viewWidth = width
        viewHeight = height
        sizeRevision++
        when {
            first || reframe -> {
                openAtFocus()
                if (reframe) openingRotation++
            }
            centre != null -> {
                val scale = fitScale * zoom
                offsetX = width / 2f - centre.x * scale
                offsetY = height / 2f - centre.y * scale
            }
        }
        clamp()
        settle()
    }

    private fun openAtFocus() {
        zoom = minZoom
        offsetX = 0f
        offsetY = 0f
        if (focus == null) return
        val fit = fitScale
        // The default view shows map only: the table margin is for the player to pull in.
        zoom = coverWidthZoom(mapWidth, mapHeight, viewWidth, viewHeight)
        if (table) zoom = max(zoom, (viewHeight / (mapHeight * fit)).coerceAtMost(MAX_ZOOM))
        offsetX = clampOffset(viewWidth / 2f - focus.x * fit * zoom, mapWidth * fit * zoom, viewWidth)
        offsetY = clampOffset(viewHeight / 2f - focus.y * fit * zoom, mapHeight * fit * zoom, viewHeight)
    }

    /** Applies one gesture step: zoom by [zoomChange] around [centroid] (viewport pixels), then move by [pan]. */
    fun gesture(centroid: Offset, pan: Offset, zoomChange: Float) {
        val newZoom = (zoom * zoomChange).coerceIn(minZoom, MAX_MANUAL_ZOOM)
        val k = newZoom / zoom
        offsetX = centroid.x - (centroid.x - offsetX) * k + pan.x
        offsetY = centroid.y - (centroid.y - offsetY) * k + pan.y
        if (pinchFrom.isNaN()) pinchFrom = zoom
        val from = pinchFrom
        zoom = newZoom
        // The zoom drift of a two-finger pan is not a choice: only a real pinch sets userZoom.
        if (zoomChange != 1f && (pinched || abs(ln(newZoom / from)) > ln(1f + PINCH_CHOICE))) {
            pinched = true
            userZoom = newZoom
        }
        clamp()
        gestureSteps++
        if (aim != null) aim = null
        if (!moving) moving = true
    }

    /** Zooms around the cursor and keeps that zoom when the selection camera resumes. */
    internal fun wheelZoom(at: Offset, scroll: Float) {
        gesture(at, Offset.Zero, exp(-0.16f * scroll.coerceIn(-6f, 6f)))
        userZoom = zoom
        settle()
    }

    /** A finger went down on the map. */
    fun touch() {
        touches++
        if (pinchFrom.isNaN()) pinchFrom = zoom
    }

    /**
     * One frame of a programmatic camera move: like [moveTo], and [moving] stays true until the
     * caller settles, so the overlay and the order arc treat it like a gesture.
     */
    fun glide(zoom: Float, x: Float, y: Float, margin: Float = 1f) {
        moveTo(zoom, x, y, margin)
        if (!moving) moving = true
    }

    /**
     * Jumps to zoom [zoom] at offset ([x], [y]); the caller settles. A camera move may
     * keep a higher manually chosen zoom, but it cannot choose one on its own.
     * [margin] is the share of the table margin the view may show (1 = all, as a gesture).
     */
    fun moveTo(zoom: Float, x: Float, y: Float, margin: Float = 1f) {
        programmaticMove = true
        positionCamera(zoom, x, y, margin)
    }

    private fun positionCamera(zoom: Float, x: Float, y: Float, margin: Float) {
        this.zoom = zoom.coerceIn(minZoom, cameraZoomLimit(userZoom))
        offsetX = x
        offsetY = y
        clamp(margin)
    }

    /** The farthest zoom ([minZoom]): the whole map in the viewport, centred. */
    fun fitWhole() {
        zoom = minZoom
        userZoom = minZoom
        offsetX = (viewWidth - fitWidth * zoom) / 2f
        offsetY = (viewHeight - fitHeight * zoom) / 2f
        clamp()
        gestureSteps++
        settle()
    }

    /** Publishes the current transform as [settled]; called when a gesture ends. */
    fun settle() {
        pinchFrom = Float.NaN
        pinched = false
        if (slack != PanSlack.None) slack = slack.intersect(slackUsed(current()).union(selectionSlack))
        settled = current()
        moving = false
        if (aim != null) aim = null
    }

    fun current(): MapViewState = MapViewState(zoom, offsetX, offsetY, fitScale)

    /** The part of the map (map pixels) that the viewport shows at transform [at] (now by default). */
    fun visibleMapRect(at: MapViewState = current()): Rect {
        val s = at.fitScale * at.zoom
        if (s == 0f) return Rect.Zero
        return Rect(-at.offsetX / s, -at.offsetY / s, (viewWidth - at.offsetX) / s, (viewHeight - at.offsetY) / s)
    }

    /**
     * Width of the strip of frame and table the map pans into past each of its edges, in view
     * pixels at scale [scale] (view pixels per map pixel); 0 without a [table]. The same on all
     * four sides, and sized so that at [TABLE_MIN_ZOOM] the map with its strips just fits the view.
     */
    fun tableMargin(scale: Float = fitScale * zoom): Float =
        if (table) TABLE_MARGIN_SHARE * min(mapWidth, mapHeight) * scale else 0f

    /** [v] moved into the pan bounds with [with] slack. */
    fun clamped(v: MapViewState, with: PanSlack = PanSlack.None): MapViewState {
        val s = v.fitScale * v.zoom
        val m = tableMargin(s)
        val vertical = with.union(portraitSlack(v))
        return MapViewState(
            v.zoom,
            clampOffset(v.offsetX, mapWidth * s, viewWidth, with.left, with.right, m),
            clampOffset(v.offsetY, mapHeight * s, viewHeight, vertical.top, vertical.bottom, m),
            v.fitScale,
        )
    }

    /** How far past the map's bounds without slack or table margin [v] is, per side. */
    fun slackUsed(v: MapViewState): PanSlack = slackUsed(v, mapWidth, mapHeight, viewWidth, viewHeight)

    /** The share of the table margin that [v] shows past the map's edges, 0..1; 0 without a table. */
    fun marginUsed(v: MapViewState): Float {
        val m = tableMargin(v.fitScale * v.zoom)
        if (m <= 0f) return 0f
        val u = slackUsed(v)
        return (max(max(u.left, u.right), max(u.top, u.bottom)) / m).coerceIn(0f, 1f)
    }

    // The table margin and camera slack remain independent of the limited portrait piece room.
    private fun clamp(marginShare: Float = 1f) {
        val m = tableMargin() * marginShare.coerceIn(0f, 1f)
        val vertical = slack.union(portraitSlack(current()))
        offsetX = clampOffset(offsetX, fitWidth * zoom, viewWidth, slack.left, slack.right, m)
        offsetY = clampOffset(offsetY, fitHeight * zoom, viewHeight, vertical.top, vertical.bottom, m)
    }

    companion object {
        /** Fit-screen: the farthest zoom of a map without a table. */
        const val MIN_ZOOM = 1f
        /** The upper limit for automatic zoom and the existing raster detail levels. */
        const val MAX_ZOOM = 4f

        const val MAX_MANUAL_ZOOM = 8f

        /** Automatic framing can keep, but cannot exceed, an extra zoom chosen by the player. */
        internal fun cameraZoomLimit(userZoom: Float): Float = userZoom.coerceIn(MAX_ZOOM, MAX_MANUAL_ZOOM)

        /** The farthest zoom of a map on a table: the map with its frame fits the view, table around it. */
        const val TABLE_MIN_ZOOM = 0.9f

        /** The table margin as a share of the map's short side: fills what [TABLE_MIN_ZOOM] leaves free. */
        const val TABLE_MARGIN_SHARE = (1f / TABLE_MIN_ZOOM - 1f) / 2f

        /** A gesture that changes the zoom by more than this share is the player's zoom choice. */
        const val PINCH_CHOICE = 0.05f

        /** Scale (view pixels per map pixel) at which a [mapW] × [mapH] map just fits a [viewW] × [viewH] area. */
        fun fitScale(mapW: Int, mapH: Int, viewW: Float, viewH: Float): Float =
            if (mapW <= 0 || mapH <= 0 || viewW <= 0f || viewH <= 0f) 0f else min(viewW / mapW, viewH / mapH)

        /** Zoom (relative to fit) at which the map is exactly as wide as the view, within [MIN_ZOOM]..[MAX_ZOOM]. */
        fun coverWidthZoom(mapW: Int, mapH: Int, viewW: Float, viewH: Float): Float {
            val fit = fitScale(mapW, mapH, viewW, viewH)
            if (fit == 0f) return MIN_ZOOM
            return (viewW / (mapW * fit)).coerceIn(MIN_ZOOM, MAX_ZOOM)
        }

        /** How far past the bounds of a [mapW] × [mapH] map in a [viewW] × [viewH] view [v] is, per side. */
        fun slackUsed(v: MapViewState, mapW: Int, mapH: Int, viewW: Float, viewH: Float): PanSlack {
            val s = v.fitScale * v.zoom
            val x0 = clampOffset(v.offsetX, mapW * s, viewW)
            val y0 = clampOffset(v.offsetY, mapH * s, viewH)
            return PanSlack(max(0f, v.offsetX - x0), max(0f, v.offsetY - y0), max(0f, x0 - v.offsetX), max(0f, y0 - v.offsetY))
        }

        /**
         * Offset of content of size [content] in a view of size [view]: bounded when larger,
         * centred when smaller, then free to move up to [before] towards the end (the content's
         * start edge inside the view) and up to [after] towards the start.
         *
         * A [margin] is a strip on both sides that belongs to the content: content plus strips
         * is bounded when larger than the view and centred when smaller. It does not add to
         * [before] and [after]; the wider room of the two counts.
         */
        fun clampOffset(value: Float, content: Float, view: Float, before: Float = 0f, after: Float = 0f, margin: Float = 0f): Float {
            val centre = (view - content) / 2f
            val m = margin.coerceAtLeast(0f)
            val lo = min(min(view - content, centre) - after.coerceAtLeast(0f), min(view - content - m, centre))
            val hi = max(max(0f, centre) + before.coerceAtLeast(0f), max(m, centre))
            return value.coerceIn(lo, hi)
        }
    }
}
