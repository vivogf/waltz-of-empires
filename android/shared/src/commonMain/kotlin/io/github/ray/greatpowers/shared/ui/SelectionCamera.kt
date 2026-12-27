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
import io.github.ray.greatpowers.shared.map.targetDotCenter
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.orders.baseOf
import kotlinx.coroutines.currentCoroutineContext
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.hypot

/** Length of a selection camera move at animator scale 1 (architecture §13). */
const val SELECTION_CAMERA_MS = 300

/** Extra layout frames for the new portrait HUD to report its bounds. */
private const val PORTRAIT_HUD_WAIT_FRAMES = 3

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
data class CameraRequest(val source: String, val provinces: List<String>, val pick: Int = 0, val retreat: Boolean = false)

/** A completed retreat shows the new holder and the arriving unit, including their exact coasts. */
internal fun resultCameraRequest(focus: List<String>, pick: Int, view: ResultsView?): CameraRequest {
    if (pick > 0 && focus.size == 2 && view != null && view.report.phase.type == "Retreat" &&
        view.selectedMark?.result == "success" && focus == view.selectedFocus) {
        val nodes = focus.mapNotNull { id -> view.after.units.firstOrNull { baseOf(it.province) == id }?.province }
        if (nodes.size == 2) return CameraRequest(focus.first(), nodes, pick, retreat = true)
    }
    return CameraRequest(focus.first(), focus, pick)
}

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

private data class SelectionMove(
    val sizeRevision: Long,
    val touches: Long,
    val gestureSteps: Long,
    val target: MapViewState? = null,
) {
    fun owns(viewport: MapViewport) = touches == viewport.touches && gestureSteps == viewport.gestureSteps
}

private data class SettledSelection(val request: CameraRequest, val orientation: Long, val move: SelectionMove)

/**
 * Moves [viewport] to frame [request] (architecture §13 "Selection camera") each time the
 * request changes: once the HUD of the new selection is laid out, [SelectionFraming] plans the
 * move and the map glides there in [SELECTION_CAMERA_MS] ms, eased out, as a gesture would move
 * it (the arc follows and is placed again at the end). [instant] (animations off) or animator
 * scale 0 jumps. A finger on the map stops the move where it is. While a unit is selected the
 * map may pan past its edges as far as the plan needs ([MapViewport.slack]); a null request
 * (deselection) glides it back inside the map's bounds, if it is past them, and ends that.
 * When [targetNodes] appear or the top action changes size, the pick can need a small pan at
 * the current zoom even if the framing set is unchanged.
 * [status] gets the request when the camera decides not to move. With [freeTable] (the turn
 * results) the plan may pan the map onto its table as far as it needs, past what the player
 * pulled into view, and a low free band above the results card gives way to the band beside it
 * ([freeMapArea] sideways), so a picked order's ends clear the results panels; a pick whose ends
 * lie too far apart for that band goes to the strip above the card ([freeMapAcross]). There is
 * no order fan, so a pick's start goes to the free area's centre. A long completed retreat
 * may need the whole table to show both pieces. It still respects the player's last pinch.
 * Other picks keep the default zoom floor. When [freeTable] ends (the results close),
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
    targetNodes: Set<String> = emptySet(),
    waitForPortraitHud: Boolean = false,
) {
    val hud = LocalHudRects.current
    val covers = LocalMapCovers.current
    val arcRoom = LocalArcRoom.current
    val insets = WindowInsets.overlaySafe
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val origin = remember { floatArrayOf(0f, 0f) }
    val previous = remember(viewport) { arrayOfNulls<CameraRequest>(1) }
    // Keep the pending move through cancellation. The next request may use its target on the
    // same layout, or replan after a resize while the automatic camera still owns the view.
    val aim = remember(viewport) { arrayOfNulls<SelectionMove>(1) }
    val settledSelection = remember(viewport) { arrayOfNulls<SettledSelection>(1) }
    val lastSize = remember(viewport) { longArrayOf(0L) }
    // The unit the camera last set [MapViewport.selectionSlack] for; requests can change faster than they
    // plan, so this is not always the previous request's source.
    val roomOwner = remember { arrayOfNulls<String>(1) }
    // Whether the last request came with [freeTable]: the first one without it leaves the table.
    val wasFree = remember { booleanArrayOf(false) }
    val jump by rememberUpdatedState(instant)
    val state by rememberUpdatedState(game)
    Spacer(Modifier.fillMaxSize().onGloballyPositioned { val p = it.positionInRoot(); origin[0] = p.x; origin[1] = p.y })
    val lastTargets = remember(viewport) { arrayOf<Set<String>>(emptySet()) }
    val lastTouches = remember(viewport) { longArrayOf(0L) }
    val lastGestureSteps = remember(viewport) { longArrayOf(0L) }
    val topAction = if (targetNodes.isNotEmpty() && !freeTable) hud?.rects?.get("top-action") else null
    val sizeRevision = viewport.sizeRevision
    LaunchedEffect(request, viewport, freeTable, targetNodes, topAction, sizeRevision, waitForPortraitHud) {
        if (sizeRevision == 0L) return@LaunchedEffect
        val resized = lastSize[0] != 0L && sizeRevision != lastSize[0]
        lastSize[0] = sizeRevision
        val cut = aim[0]
        val sameRequest = request == previous[0] && freeTable == wasFree[0]
        val orientation = viewport.orientationRevision
        val settled = settledSelection[0]?.takeIf { !freeTable && request == it.request && it.move.owns(viewport) }
        settledSelection[0] = settled
        val reframeSettled = sameRequest && targetNodes.isNotEmpty() && settled != null && settled.orientation != orientation
        val resumeMove = request != null && sameRequest && cut != null && cut.sizeRevision != sizeRevision && cut.owns(viewport)
        val replan = reframeSettled || resumeMove
        if (resized && sameRequest && !replan) {
            aim[0] = null
            return@LaunchedEffect
        }
        val hudOnly = request == previous[0] && targetNodes.isNotEmpty() && targetNodes == lastTargets[0]
        val playerMoved = lastTouches[0] != viewport.touches || lastGestureSteps[0] != viewport.gestureSteps
        if (!replan && hudOnly && playerMoved) {
            aim[0] = null
            return@LaunchedEffect
        }
        lastTargets[0] = targetNodes
        lastTouches[0] = viewport.touches
        lastGestureSteps[0] = viewport.gestureSteps
        status?.still = null
        status?.moved = null
        status?.target = null
        val leaving = wasFree[0] && !freeTable
        wasFree[0] = freeTable
        val prior = previous[0]
        previous[0] = request
        val move = SelectionMove(sizeRevision, viewport.touches, viewport.gestureSteps)
        val req = request ?: run {
            aim[0] = null
            roomOwner[0] = null
            viewport.selectionSlack = PanSlack.None
            if (viewport.slack != PanSlack.None || leaving) {
                val at = viewport.current()
                val back = if (leaving) noTable(viewport, at) else viewport.clamped(at)
                aim[0] = move.copy(target = back)
                // A finger may stop the way back; then each settle shrinks the slack to what the
                // view uses, so it is gone once the player pans back inside the map.
                if (back == at || glide(viewport, back, if (jump) 0 else SELECTION_CAMERA_MS)) viewport.slack = PanSlack.None
                aim[0] = null
            }
            return@LaunchedEffect
        }
        // A portrait HUD can remeasure during the wait below. Keep the old revision until the
        // replacement plan is ready, so that a restart of this effect still replans it.
        val previousTarget = cut?.takeIf { it.sizeRevision == sizeRevision }?.target
        if (!replan) aim[0] = move.copy(target = previousTarget)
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
        if (reframeSettled && waitForPortraitHud && hud != null && viewport.viewHeight > viewport.viewWidth) {
            // Prefer the measured portrait bands. A narrow or missing rail must not stall the camera.
            var frames = 0
            while (frames < PORTRAIT_HUD_WAIT_FRAMES && viewport.sizeRevision == sizeRevision && move.owns(viewport)) {
                val header = (hud.rects[PORTRAIT_HEADER_RECT]?.width ?: 0f) >= viewport.viewWidth * 0.9f
                val rail = hud.rects["rail"]?.isPortraitBand(viewport.viewWidth) == true
                if (header && rail) break
                withFrameNanos { }
                frames++
            }
        }
        if (viewport.sizeRevision != sizeRevision) return@LaunchedEffect
        // A finger or a fit action during layout owns the view.
        if (!move.owns(viewport)) {
            aim[0] = null
            dropRoom()
            status?.still = req
            return@LaunchedEffect
        }
        val at = viewport.current()
        val now = previousTarget ?: at
        val w = viewport.viewWidth
        val h = viewport.viewHeight
        if (now.fitScale <= 0f || w <= 0f) {
            aim[0] = null
            dropRoom()
            return@LaunchedEffect
        }
        val source = model.provincePaths[req.source]?.getBounds()
        val targets = req.provinces.drop(1).mapNotNull { id -> model.unitAnchor(id) ?: model.provincePaths[id]?.getBounds()?.center }
        val unit = if (req.retreat) model.unitAnchor(req.provinces.first()) else cameraAnchor(model, state, req.source)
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
        val portraitBands = if (replan && h > w) {
            listOfNotNull(hud?.rects?.get(PORTRAIT_HEADER_RECT), hud?.rects?.get("rail")?.takeIf { it.isPortraitBand(w) })
        } else emptyList()
        val panels = covers.rects + FRAMING_HUD.mapNotNull { hud?.rects?.get(it) } + portraitBands
        val covering = panels.map { it.translate(-shift) }
        val minSide = with(density) { FRAMED_MIN_SIDE.toPx() }
        fun frame(free: Rect, floor: Float, same: Boolean) = SelectionFraming.plan(
            now, w, h, viewport.mapWidth, viewport.mapHeight, source, targets, unit, free,
            minSide, floor, sameUnit = same,
            // The turn results draw no order fan: a pick's start goes to the free area's centre.
            arc = if (freeTable) ArcRoom.None else with(density) { ArcRoom(arcRoom.side, arcRoom.depth.toPx(), arcRoom.halfSpan.toPx()) },
            overscroll = true,
            // Start at the default zoom floor. A selected retreat may need more room below.
            tableRoom = if (!viewport.table) null else if (freeTable || leaving) PanSlack.None else tableShown(now, w, h, viewport.mapWidth, viewport.mapHeight),
            freePan = freeTable,
        )
        fun planIn(free: Rect): SelectionFraming.Plan? {
            val base = frame(free, viewport.userZoom, prior?.source == req.source) ?: return null
            if (!req.retreat || targets.size != 1) return base
            // Frame the endpoints of a short retreat, even if its province is much wider.
            // Use a temporary floor for this pick only. A pinch still owns the player's zoom.
            val distance = (targets.single() - unit).getDistance() * now.fitScale
            if (distance <= 0f) return base
            val floor = minOf(MapViewport.MAX_ZOOM, minSide / distance)
            val z = (base.target ?: now).zoom
            if (floor <= max(z, viewport.userZoom)) return base
            val closer = frame(free, floor, false) ?: return base
            val v = closer.target ?: now
            return if (v.zoom > z && SelectionFraming.holds(v, unit, targets, free.deflate(minSide / 2f))) closer else base
        }
        val free = freeMapArea(Rect(0f, 0f, w, h), safe, covering, m, sideways = freeTable)
        // A Move pick can keep the framing set but add a wider prompt. Preserve the
        // player's pan unless that prompt covers an actual dot and a plan clears them all.
        val beside = if (!replan && prior == req && !freeTable && !leaving) {
            val prompt = hud?.rects?.get(PROMPT_PILL_TAG)?.translate(-shift)
            val blocked = prompt != null && targetNodes.any { targetDotCenter(model, it, now)?.let(prompt::contains) == true }
            if (!blocked) null else planIn(free)?.takeIf { plan ->
                val to = plan.target ?: return@takeIf false
                targetNodes.all { node ->
                    val p = targetDotCenter(model, node, to) ?: return@all false
                    safe.contains(p) && !prompt.contains(p) && covering.none { it.contains(p) }
                }
            }
        } else planIn(free)
        // A pick whose ends lie too far apart for the band beside the results card (a long move
        // across a wide province) at the zoom floor: the strip above the card, when they fit there.
        val across = if (freeTable && beside != null && !SelectionFraming.holds(beside.target ?: now, unit, targets, free)) freeMapAcross(Rect(0f, 0f, w, h), safe, covering, m) else null
        val chosen = across?.let { a -> planIn(a)?.takeIf { SelectionFraming.holds(it.target ?: now, unit, targets, a) } } ?: beside
        val plan = if (freeTable && req.pick > 0 && chosen != null) {
            val base = chosen.target ?: now
            val points = (listOf(unit) + targets).map { base.mapToView(it.x, it.y) }
            val shift = SelectionFraming.resultShift(points, safe, covering, m)
            val shifted = if (shift == Offset.Zero) base else base.copy(offsetX = base.offsetX + shift.x, offsetY = base.offsetY + shift.y)
            val moved = if (req.retreat && viewport.table && targets.size == 1) {
                SelectionFraming.fitRetreat(shifted, unit, targets.single(), viewport.userZoom, safe, covering, m,
                    splitCoast = '/' in req.provinces.last())
            } else shifted
            if (moved == base) chosen else chosen.copy(zoom = moved.zoom, target = moved,
                slack = chosen.slack.union(viewport.slackUsed(moved)))
        } else if (!freeTable && !leaving && prior != req && chosen != null &&
            targetNodes.isEmpty() && targets.isNotEmpty() && hud != null && hud.rects[PROMPT_PILL_TAG] == null &&
            with(density) { (arcRoom.halfSpan * 2 + HudGrid.ROW).toPx() } > free.height
        ) {
            // A tall fan temporarily hides the order line. Leave room for its return
            // during the first pan, provided the fan and all targets still fit.
            val height = with(density) {
                max(HudGrid.ROW.toPx(), HudText.body.lineHeight.toPx() * orderLineLines(fontScale, false))
            }
            val base = chosen.target ?: now
            val bottom = targets.maxOf { base.mapToView(it.x, it.y).y }
            val dy = safe.bottom - height - bottom
            val moved = base.copy(offsetY = base.offsetY + dy)
            if (dy < 0f && chosen.home.contains(moved.mapToView(unit.x, unit.y)) &&
                SelectionFraming.holds(moved, unit, targets, free)
            ) chosen.copy(target = moved, slack = chosen.slack.union(viewport.slackUsed(moved))) else chosen
        } else chosen
        // The move may start past the map's edge and end inside it, or the other way round: the
        // frames on the way keep the room of both ends, the end keeps the plan's.
        // Without a plan another unit gets only the room the view uses now, never the last unit's.
        val baseSlack = plan?.slack ?: if (roomOwner[0] == req.source) viewport.slack else viewport.slackUsed(now)
        val framingSelection = targetNodes.isEmpty() && (prior != req || replan)
        val reveal = if (!freeTable && !leaving && (targetNodes.isNotEmpty() || framingSelection)) {
            val base = plan?.target ?: now
            val dots = if (framingSelection) targets.map { base.mapToView(it.x, it.y) }
                else targetNodes.mapNotNull { targetDotCenter(model, it, base) }
            val rail = hud?.rects?.get("rail")?.translate(-shift)?.takeIf { bounds -> dots.any(bounds::contains) }
            val selected = base.mapToView(unit.x, unit.y)
            val points = if (safe.contains(selected) && covering.none { it.contains(selected) }) dots + selected else dots
            val ready = if (framingSelection) rail != null else dots.size == targetNodes.size
            if (ready) revealPick(
                viewport, base, now, baseSlack, points, safe, covering,
                with(density) { FRAMED_MIN_SIDE.toPx() }, rail,
            ) else null
        } else null
        val slack = reveal?.let { baseSlack.union(viewport.slackUsed(it)) } ?: baseSlack
        viewport.slack = viewport.slack.union(slack)
        // A finger may stop the move half-way: the player can still pan to the planned view.
        viewport.selectionSlack = slack
        roomOwner[0] = req.source
        if (plan != null) {
            SelectionCameraLog.last = reveal?.let { plan.copy(target = it, slack = slack) } ?: plan
            SelectionCameraLog.lastSource = req.source
        }
        val to = reveal ?: plan?.target ?: now.takeIf { it != at }
        if (to == null) {
            aim[0] = null
            if (!freeTable && plan != null) settledSelection[0] = SettledSelection(req, orientation, move)
            viewport.slack = slack
            status?.still = req
            return@LaunchedEffect
        }
        SelectionCameraLog.starts++
        status?.target = req to to
        status?.moved = req
        aim[0] = move.copy(target = to)
        try {
            if (glide(viewport, to, if (jump) 0 else SELECTION_CAMERA_MS, focus = unit, touches = move.touches)) {
                viewport.slack = slack
                if (!freeTable) settledSelection[0] = SettledSelection(req, orientation, move)
            }
            if (viewport.sizeRevision == sizeRevision) aim[0] = null
        } finally {
            status?.target = null
        }
    }
}

private fun Rect.isPortraitBand(boardWidth: Float) = width > height && width >= boardWidth * 0.9f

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
    val z = max(cover, viewport.userZoom).coerceAtMost(MapViewport.cameraZoomLimit(viewport.userZoom))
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

/**
 * Last correction for a pick: keep the zoom and all its dots, and never expose a wider strip
 * of table. The regular framing pass still owns the unit, fan, and province bounds.
 */
private fun revealPick(
    viewport: MapViewport,
    base: MapViewState,
    from: MapViewState,
    slack: PanSlack,
    points: List<Offset>,
    safe: Rect,
    panels: List<Rect>,
    limit: Float,
    rail: Rect?,
): MapViewState? {
    val w = viewport.viewWidth
    val h = viewport.viewHeight
    val scale = base.fitScale * base.zoom
    val worldW = viewport.mapWidth * scale
    val worldH = viewport.mapHeight * scale
    // Convert from camera offsets to translations of the current points.
    val room = tableShown(from, w, h, viewport.mapWidth, viewport.mapHeight)
    val allowed = if (viewport.table) Rect(
        w - worldW - room.right - base.offsetX,
        h - worldH - room.bottom - base.offsetY,
        room.left - base.offsetX,
        room.top - base.offsetY,
    ) else Rect(
        MapViewport.clampOffset(Float.NEGATIVE_INFINITY, worldW, w, slack.left, slack.right) - base.offsetX,
        MapViewport.clampOffset(Float.NEGATIVE_INFINITY, worldH, h, slack.top, slack.bottom) - base.offsetY,
        MapViewport.clampOffset(Float.POSITIVE_INFINITY, worldW, w, slack.left, slack.right) - base.offsetX,
        MapViewport.clampOffset(Float.POSITIVE_INFINITY, worldH, h, slack.top, slack.bottom) - base.offsetY,
    )
    val covers = if (rail == null) panels else panels + rail
    if (points.all { p -> safe.contains(p) && covers.none { it.contains(p) } }) return null
    val shift = pickTargetShift(points, safe, covers, allowed, limit) ?: when {
        rail != null -> {
            // Keep the same zoom. Open room past that edge by at most the width of the rail.
            val horizontal = max(limit, rail.width)
            val sideways = if (rail.center.x > w / 2f) allowed.copy(left = minOf(allowed.left, -horizontal))
            else allowed.copy(right = maxOf(allowed.right, horizontal))
            val capped = sideways.intersect(Rect(-horizontal, -limit, horizontal, limit))
            pickTargetShift(points, safe, covers, capped, hypot(horizontal, limit))
        }
        viewport.table -> {
            // The pick may use the ordinary table margin if every target fits at this zoom.
            val lo = viewport.clamped(base.copy(offsetX = Float.NEGATIVE_INFINITY, offsetY = Float.NEGATIVE_INFINITY))
            val hi = viewport.clamped(base.copy(offsetX = Float.POSITIVE_INFINITY, offsetY = Float.POSITIVE_INFINITY))
            val table = Rect(lo.offsetX, lo.offsetY, hi.offsetX, hi.offsetY).translate(Offset(-base.offsetX, -base.offsetY))
            pickTargetShift(points, safe, covers, table, limit)
        }
        else -> null
    } ?: return null
    return base.copy(offsetX = base.offsetX + shift.x, offsetY = base.offsetY + shift.y)
}

/** Nearest translation that clears the measured panels for every point, within one tap cell. */
internal fun pickTargetShift(points: List<Offset>, safe: Rect, panels: List<Rect>, allowed: Rect, limit: Float): Offset? {
    if (points.isEmpty() || points.all { p -> safe.contains(p) && panels.none { it.contains(p) } }) return null
    // Allow one pixel for rounding when the dot is placed by Compose.
    val left = maxOf(allowed.left, -limit, safe.left - points.minOf { it.x } + 1f)
    val top = maxOf(allowed.top, -limit, safe.top - points.minOf { it.y } + 1f)
    val right = minOf(allowed.right, limit, safe.right - points.maxOf { it.x } - 1f)
    val bottom = minOf(allowed.bottom, limit, safe.bottom - points.maxOf { it.y } - 1f)
    if (left > right || top > bottom) return null
    val xs = mutableSetOf(0f.coerceIn(left, right))
    val ys = mutableSetOf(0f.coerceIn(top, bottom))
    val blocks = buildList {
        for (point in points) for (panel in panels) {
            val block = panel.inflate(1f).translate(-point)
            if (block.left > right || block.right < left || block.top > bottom || block.bottom < top) continue
            add(block)
            xs += (block.left - 1f).coerceIn(left, right)
            xs += (block.right + 1f).coerceIn(left, right)
            ys += (block.top - 1f).coerceIn(top, bottom)
            ys += (block.bottom + 1f).coerceIn(top, bottom)
        }
    }
    var chosen: Offset? = null
    var distance = limit * limit
    for (x in xs) for (y in ys) {
        val d = x * x + y * y
        if (d > distance || (chosen != null && d == distance)) continue
        val at = Offset(x, y)
        if (blocks.any { it.contains(at) }) continue
        distance = d
        chosen = at
    }
    return chosen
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
    val sizeRevision = viewport.sizeRevision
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
            if (viewport.sizeRevision != sizeRevision) return false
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
        if (viewport.sizeRevision == sizeRevision) {
            if (!takenOver) viewport.settle() else viewport.aimAt(null)
        }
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
