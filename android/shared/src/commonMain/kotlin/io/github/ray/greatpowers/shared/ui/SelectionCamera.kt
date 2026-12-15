package io.github.ray.greatpowers.shared.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.map.ArcRoom
import io.github.ray.greatpowers.shared.map.MapModel
import io.github.ray.greatpowers.shared.map.MapViewState
import io.github.ray.greatpowers.shared.map.MapViewport
import io.github.ray.greatpowers.shared.map.PanSlack
import io.github.ray.greatpowers.shared.map.SelectionFraming
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.orders.baseOf
import kotlinx.coroutines.currentCoroutineContext
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/** Length of a selection camera move at animator scale 1 (architecture §13). */
const val SELECTION_CAMERA_MS = 300

/** Short side the selected province gets when nothing else limits the zoom (VAL-UI-030). */
private val FRAMED_MIN_SIDE = 48.dp

/** Margin of the free area inside the safe rectangle and around the HUD panels. */
private val FRAMING_MARGIN = 8.dp

/**
 * Floating HUD parts that count as map covers until they report themselves with
 * [coversMap]; each takes a band off its nearest screen edge ([freeMapArea]).
 */
private val FRAMING_HUD = listOf("phase-pill", "btn:menu", ORDERS_HANDLE_TAG, "btn:ready")

/**
 * False turns the selection camera off. Only tests and debug launch extras provide it (no
 * player setting exists); the tutorial turns the camera off through [GamePlayScreen] instead.
 */
val LocalSelectionCamera = staticCompositionLocalOf { true }

/**
 * Selection camera counters for tests: [starts] counts camera moves begun, [last] keeps the
 * last plan (zooms, the limit that set z*, the room), [lastSource] the province it framed.
 */
object SelectionCameraLog {
    var starts = 0
        internal set
    var last: SelectionFraming.Plan? = null
        internal set
    var lastSource: String? = null
        internal set

    /**
     * When a test sets a list, each camera frame appends its time since the move began (ns) and
     * its transform; a jump appends one entry with time -1.
     */
    var trace: MutableList<Pair<Long, MapViewState>>? = null
}

/**
 * What the camera frames: the selected [source] and the provinces of its framing set. [pick]
 * tells two picks of the same set apart, so the second is framed again (the turn results).
 */
data class CameraRequest(val source: String, val provinces: List<String>, val pick: Int = 0)

/**
 * What [SelectionCamera] decided for its request: [still] is the request it left the view as it
 * was for (the set already in view at a sufficient zoom), else null. The order arc reads it: with
 * no camera move to wait for, its opening placement must weigh the framed targets at once.
 */
@Stable
class SelectionCameraState {
    var still: CameraRequest? by mutableStateOf(null)
        internal set

    /** The request the camera planned a move for (kept after the move ends), else null. */
    var moved: CameraRequest? by mutableStateOf(null)
        internal set

    /** The request the camera is moving for and the view it moves to, while it moves (not a snapshot state). */
    var target: Pair<CameraRequest, MapViewState>? = null
        internal set
}

/**
 * Moves [viewport] to frame [request] (architecture §13 "Selection camera") each time the
 * request changes: once the HUD of the new selection is laid out, [SelectionFraming] plans the
 * move and the map glides there in [SELECTION_CAMERA_MS] ms, eased out, as a gesture would move
 * it (the arc follows and is placed again at the end). [instant] (animations off) or animator
 * scale 0 jumps. A finger on the map stops the move where it is. While a unit is selected the
 * map may pan past its edges as far as the plan needs ([MapViewport.slack]); a null request
 * (deselection) glides it back inside the map's bounds, if it is past them, and ends that.
 * [status] gets the request when the camera decides not to move. With [freeTable] (the turn
 * results) the plan may pan the map onto its table as far as it needs, past what the player
 * pulled into view, and a low free band above the results card gives way to the band beside it
 * ([freeMapArea] sideways), so a picked order's ends clear the results panels; a pick whose ends
 * lie too far apart for that band goes to the strip above the card ([freeMapAcross]). There is
 * no order fan, so a pick's start goes to the free area's centre. The zoom stays at or above the
 * default view's, which shows no table, and the camera does not zoom in past what a pick wants. When [freeTable] ends (the results close),
 * the map glides back to a view with no table: the default view's zoom, or the player's last
 * pinch if closer, around the same centre.
 */
@Composable
fun SelectionCamera(
    model: MapModel,
    game: StateDto,
    viewport: MapViewport,
    request: CameraRequest?,
    instant: Boolean,
    status: SelectionCameraState? = null,
    freeTable: Boolean = false,
) {
    val hud = LocalHudRects.current
    val covers = LocalMapCovers.current
    val arcRoom = LocalArcRoom.current
    val insets = WindowInsets.overlaySafe
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val origin = remember { floatArrayOf(0f, 0f) }
    // The source of the request before this one (null after a deselection).
    val previous = remember { arrayOfNulls<String>(1) }
    // The end view of a camera move while it runs, and after a new request cut it off: the next
    // request is planned from there, not from the half-way view, and the map goes on from where
    // it is. Null once a move ends, a finger stops it or the request is planned without a move;
    // kept through the frames before the next plan, so a request cut off there passes it on.
    val aim = remember { arrayOfNulls<MapViewState>(1) }
    // The unit the camera last set [MapViewport.selectionSlack] for; requests can change faster than they
    // plan, so this is not always the previous request's source.
    val roomOwner = remember { arrayOfNulls<String>(1) }
    // Whether the last request came with [freeTable]: the first one without it leaves the table.
    val wasFree = remember { booleanArrayOf(false) }
    val jump by rememberUpdatedState(instant)
    val state by rememberUpdatedState(game)
    Spacer(Modifier.fillMaxSize().onGloballyPositioned { val p = it.positionInRoot(); origin[0] = p.x; origin[1] = p.y })
    LaunchedEffect(request, viewport, freeTable) {
        status?.still = null
        status?.moved = null
        status?.target = null
        val leaving = wasFree[0] && !freeTable
        wasFree[0] = freeTable
        val prior = previous[0]
        previous[0] = request?.source
        val cut = aim[0]
        val req = request ?: run {
            aim[0] = null
            roomOwner[0] = null
            viewport.selectionSlack = PanSlack.None
            if (viewport.slack != PanSlack.None || leaving) {
                val at = viewport.current()
                val back = if (leaving) noTable(viewport, at) else viewport.clamped(at)
                aim[0] = back
                // A finger may stop the way back; then each settle shrinks the slack to what the
                // view uses, so it is gone once the player pans back inside the map.
                if (back == at || glide(viewport, back, if (jump) 0 else SELECTION_CAMERA_MS)) viewport.slack = PanSlack.None
                aim[0] = null
            }
            return@LaunchedEffect
        }
        val touches = viewport.touches
        // A request for another unit that ends without a plan must not keep the last unit's room.
        fun dropRoom() {
            if (roomOwner[0] == req.source) return
            roomOwner[0] = null
            viewport.selectionSlack = PanSlack.None
            viewport.slack = viewport.slack.intersect(viewport.slackUsed(viewport.current()))
        }
        // The arc of the new selection composes one frame after it ([AnimatedOrderArc]) and is
        // laid out then; the camera moves after that, so the arc's first placement is at the old view.
        withFrameNanos { }
        withFrameNanos { }
        // A finger put on the map meanwhile owns the view.
        if (viewport.touches != touches) {
            aim[0] = null
            dropRoom()
            status?.still = req
            return@LaunchedEffect
        }
        val at = viewport.current()
        val now = cut?.takeIf { it.fitScale == at.fitScale } ?: at
        val w = viewport.viewWidth
        val h = viewport.viewHeight
        if (now.fitScale <= 0f || w <= 0f) {
            aim[0] = null
            dropRoom()
            return@LaunchedEffect
        }
        val source = model.provincePaths[req.source]?.getBounds()
        val targets = req.provinces.drop(1).mapNotNull { id -> model.unitAnchor(id) ?: model.provincePaths[id]?.getBounds()?.center }
        val unit = cameraAnchor(model, state, req.source)
        if (unit == null || source == null) {
            aim[0] = null
            dropRoom()
            status?.still = req
            return@LaunchedEffect
        }
        val m = with(density) { FRAMING_MARGIN.toPx() }
        val safe = Rect(
            insets.getLeft(density, direction) + m,
            insets.getTop(density) + m,
            w - insets.getRight(density, direction) - m,
            h - insets.getBottom(density) - m,
        )
        val shift = Offset(origin[0], origin[1])
        val panels = covers.rects + FRAMING_HUD.mapNotNull { hud?.rects?.get(it) }
        val covering = panels.map { it.translate(-shift) }
        fun planIn(free: Rect) = SelectionFraming.plan(
            now, w, h, viewport.mapWidth, viewport.mapHeight, source, targets, unit, free,
            with(density) { FRAMED_MIN_SIDE.toPx() }, viewport.userZoom, sameUnit = prior == req.source,
            // The turn results draw no order fan: a pick's start goes to the free area's centre.
            arc = if (freeTable) ArcRoom.None else with(density) { ArcRoom(arcRoom.side, arcRoom.depth.toPx(), arcRoom.halfSpan.toPx()) },
            overscroll = true,
            // The results and the first request after them keep the default view's zoom floor.
            tableRoom = if (!viewport.table) null else if (freeTable || leaving) PanSlack.None else tableShown(now, w, h, viewport.mapWidth, viewport.mapHeight),
            freePan = freeTable,
        )
        val free = freeMapArea(Rect(0f, 0f, w, h), safe, covering, m, sideways = freeTable)
        val beside = planIn(free)
        // A pick whose ends lie too far apart for the band beside the results card (a long move
        // across a wide province) at the zoom floor: the strip above the card, when they fit there.
        val across = if (freeTable && beside != null && !SelectionFraming.holds(beside.target ?: now, unit, targets, free)) freeMapAcross(Rect(0f, 0f, w, h), safe, covering, m) else null
        val plan = across?.let { a -> planIn(a)?.takeIf { SelectionFraming.holds(it.target ?: now, unit, targets, a) } } ?: beside
        // The move may start past the map's edge and end inside it, or the other way round: the
        // frames on the way keep the room of both ends, the end keeps the plan's.
        // Without a plan another unit gets only the room the view uses now, never the last unit's.
        val slack = plan?.slack ?: if (roomOwner[0] == req.source) viewport.slack else viewport.slackUsed(now)
        viewport.slack = viewport.slack.union(slack)
        // A finger may stop the move half-way: the player can still pan to the planned view.
        viewport.selectionSlack = slack
        roomOwner[0] = req.source
        if (plan != null) {
            SelectionCameraLog.last = plan
            SelectionCameraLog.lastSource = req.source
        }
        val to = plan?.target ?: now.takeIf { it != at }
        if (to == null) {
            aim[0] = null
            viewport.slack = slack
            status?.still = req
            return@LaunchedEffect
        }
        SelectionCameraLog.starts++
        status?.target = req to to
        status?.moved = req
        aim[0] = to
        try {
            if (glide(viewport, to, if (jump) 0 else SELECTION_CAMERA_MS, focus = unit, touches = touches)) viewport.slack = slack
            aim[0] = null
        } finally {
            status?.target = null
        }
    }
}

/**
 * [at] with no table in view: zoomed in to the default view's zoom (the map covers the view)
 * or the player's last pinch, whichever is closer, around the view's centre, then inside the
 * map's bounds without the table margin.
 */
private fun noTable(viewport: MapViewport, at: MapViewState): MapViewState {
    val w = viewport.viewWidth
    val h = viewport.viewHeight
    val fit = at.fitScale
    if (!(fit > 0f) || w <= 0f || h <= 0f) return at
    val cover = maxOf(MapViewport.MIN_ZOOM, w / (viewport.mapWidth * fit), h / (viewport.mapHeight * fit))
    val z = max(cover, viewport.userZoom).coerceAtMost(MapViewport.MAX_ZOOM)
    val centre = at.viewToMap(Offset(w / 2f, h / 2f))
    val s = fit * z
    return MapViewState(
        z,
        MapViewport.clampOffset(w / 2f - centre.x * s, viewport.mapWidth * s, w),
        MapViewport.clampOffset(h / 2f - centre.y * s, viewport.mapHeight * s, h),
        fit,
    )
}

/** The strip past each edge of a [mapW] × [mapH] map that [v] shows in a [w] × [h] view, in view pixels from the view's edge. */
private fun tableShown(v: MapViewState, w: Float, h: Float, mapW: Int, mapH: Int): PanSlack {
    val s = v.fitScale * v.zoom
    return PanSlack(max(0f, v.offsetX), max(0f, v.offsetY), max(0f, w - (v.offsetX + mapW * s)), max(0f, h - (v.offsetY + mapH * s)))
}

/**
 * Offset [x] of content of size [content] in a view of size [view] moved so the strip before the
 * content is at most [before] and the strip after it at most [after]; when both cannot hold, the
 * midpoint, which shares the excess equally between the two sides.
 */
private fun capStrips(x: Float, content: Float, view: Float, before: Float, after: Float): Float {
    val lo = view - content - after
    val hi = before
    return if (lo <= hi) x.coerceIn(lo, hi) else (lo + hi) / 2f
}

/** The selected unit (the dislodged one in a Retreat phase) or the centre of a build, in map pixels. */
private fun cameraAnchor(model: MapModel, game: StateDto, base: String): Offset? {
    if (game.phase.type == "Retreat") {
        game.dislodged.firstOrNull { baseOf(it.province) == base }?.let { d -> model.unitAnchor(d.province)?.let { return it } }
    }
    val unit = game.units.firstOrNull { baseOf(it.province) == base }
    return unit?.let { model.unitAnchor(it.province) } ?: model.scAnchors()[base] ?: model.unitAnchor(base)
}

/**
 * Moves [viewport] to [to] in [durationMs] ms scaled by the animator scale with [ease]: the zoom
 * on a log scale and the [focus] map point (the view centre's when null) in a straight line on
 * screen, through [MapViewport.glide] per frame and one settle at the end. With the selected
 * unit as the focus, the unit slides straight to its place while the map scales around it.
 * Duration 0 jumps. A finger put on the map ends the move at once, so the map holds still under
 * it and a tap reaches what the player aimed at; the move settles then, unless a gesture step
 * came too (the gesture settles when it ends). Returns true when the move reached [to].
 */
suspend fun glide(viewport: MapViewport, to: MapViewState, durationMs: Int, focus: Offset? = null, touches: Long = viewport.touches): Boolean {
    val scale = currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f
    val total = durationMs * scale * 1_000_000f
    if (total <= 0f) {
        viewport.moveTo(to.zoom, to.offsetX, to.offsetY)
        viewport.settle()
        SelectionCameraLog.trace?.add(-1L to viewport.current())
        return true
    }
    val from = viewport.current()
    val f = focus ?: from.viewToMap(Offset(viewport.viewWidth / 2f, viewport.viewHeight / 2f))
    val p0 = from.mapToView(f.x, f.y)
    val p1 = to.mapToView(f.x, f.y)
    val steps = viewport.gestureSteps
    // The frames on the way show the table only as far as an end of the move does: past each side
    // no wider a strip than an end shows there (the log-zoom path with a straight focus line bulges
    // past both ends). The cap bounds every side, so the clamp keeps the whole margin: a share of
    // it, measured from the centred map, would snap an off-centre map narrower than the view back
    // to the centre and uncover the side the player had pulled it to.
    val w = viewport.viewWidth
    val h = viewport.viewHeight
    val cap = if (viewport.table) {
        tableShown(from, w, h, viewport.mapWidth, viewport.mapHeight).union(tableShown(to, w, h, viewport.mapWidth, viewport.mapHeight))
    } else {
        null
    }
    val margin = if (cap != null) 1f else max(viewport.marginUsed(from), viewport.marginUsed(to))
    var takenOver = false
    viewport.aimAt(to)
    try {
        val start = withFrameNanos { it }
        while (true) {
            val t = withFrameNanos { it }
            if (viewport.touches != touches || viewport.gestureSteps != steps) {
                takenOver = viewport.gestureSteps != steps
                return false
            }
            val p = ((t - start) / total).coerceIn(0f, 1f)
            if (p >= 1f) {
                viewport.glide(to.zoom, to.offsetX, to.offsetY)
                SelectionCameraLog.trace?.add(t - start to viewport.current())
                break
            }
            val e = ease(p)
            val z = exp(ln(from.zoom) + (ln(to.zoom) - ln(from.zoom)) * e)
            val at = p0 + (p1 - p0) * e
            val s = from.fitScale * z
            var x = at.x - f.x * s
            var y = at.y - f.y * s
            if (cap != null) {
                x = capStrips(x, viewport.mapWidth * s, w, cap.left, cap.right)
                y = capStrips(y, viewport.mapHeight * s, h, cap.top, cap.bottom)
            }
            viewport.glide(z, x, y, margin)
            SelectionCameraLog.trace?.add(t - start to viewport.current())
        }
        return true
    } finally {
        if (!takenOver) viewport.settle() else viewport.aimAt(null)
    }
}

/**
 * The camera's easing, the standard curve cubic-bezier(0.4, 0, 0.2, 1): a soft start, most of
 * the way early and a long gentle landing (about 78 % of the way at half time).
 */
fun ease(p: Float): Float {
    if (p <= 0f) return 0f
    if (p >= 1f) return 1f
    // Solve x(t) = p for the bezier parameter t (x is monotonic), then return y(t).
    var lo = 0f
    var hi = 1f
    var t = p
    repeat(24) {
        val x = bezier(t, 0.4f, 0.2f)
        if (x < p) lo = t else hi = t
        t = (lo + hi) / 2f
    }
    return bezier(t, 0f, 1f)
}

private fun bezier(t: Float, a: Float, b: Float): Float {
    val u = 1f - t
    return 3f * u * u * t * a + 3f * u * t * t * b + t * t * t
}
