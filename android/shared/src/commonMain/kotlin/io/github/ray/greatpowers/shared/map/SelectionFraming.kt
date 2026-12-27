package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/** The side of the selected unit the order arc is drawn on. */
enum class ArcSide { Left, Right, Top, Bottom }

/**
 * The room the order arc takes beside the selected unit, in view pixels: [depth] out from the
 * unit on [side] and [halfSpan] to each side of the unit across that axis.
 */
data class ArcRoom(val side: ArcSide, val depth: Float, val halfSpan: Float = 0f) {
    /**
     * Where the unit may sit so the arc fits [free]: [free] less [depth] on [side] and less
     * [halfSpan] at both ends of the cross axis. The depth cut takes at most half of its axis
     * and each span cut at most [MAX_SPAN_SHARE] of it, so a small free area still leaves the
     * unit a home.
     */
    fun home(free: Rect): Rect {
        val horizontal = side == ArcSide.Left || side == ArcSide.Right
        val cut = min(depth, (if (horizontal) free.width else free.height) / 2f)
        val span = min(halfSpan, (if (horizontal) free.height else free.width) * MAX_SPAN_SHARE)
        return when (side) {
            ArcSide.Left -> Rect(free.left + cut, free.top + span, free.right, free.bottom - span)
            ArcSide.Right -> Rect(free.left, free.top + span, free.right - cut, free.bottom - span)
            ArcSide.Top -> Rect(free.left + span, free.top + cut, free.right - span, free.bottom)
            ArcSide.Bottom -> Rect(free.left + span, free.top, free.right - span, free.bottom - cut)
        }
    }

    companion object {
        val None = ArcRoom(ArcSide.Right, 0f)
        const val MAX_SPAN_SHARE = 0.45f
    }
}

/**
 * Where the selection camera (architecture §13 "Selection camera") takes the map when a unit or
 * home centre is selected. It frames the selected province and the tap points (anchors) of its
 * current legal targets in the free area: the map area clear of the system insets and the HUD.
 *
 * The rule, in this order:
 * 1. Wanted zoom zWant = clamp(min(zSide, zFit, [AUTO_MAX_ZOOM]), 1, 4): zSide gives the selected
 *    province a short side of `minSide`, zFit is the largest zoom at which, with the selected unit
 *    at the centre of the free area, the province and a `minSide` square around every target
 *    anchor are inside the free area.
 * 2. The zoom changes only as much as needed. Below zWant / (1 + [ZOOM_SLACK]) it goes up to
 *    zWant. Above zFit, where the set no longer fits, it comes down to zFit. Otherwise it stays.
 *    It never goes below the zoom of the player's last pinch: the camera may undo a zoom it set
 *    itself, never the player's.
 * 3. When the zoom stays and the set is in the free area (or, above zFit, no pan at this zoom
 *    cuts it less) with the unit in the middle part ([CALM_ZONE]) of its home, the map does not
 *    move. Otherwise the unit goes to the centre of its home (as far as the pan bounds allow). If the set is then cut by the free area's edge,
 *    the map shifts, within the pan bounds, by the least that brings the selected province and
 *    every target square into the free area, keeping the unit in its home when that holds too.
 *    When the whole squares cannot fit (the zoom floor of a map with a table keeps the set too
 *    tall), half squares, then the province with the target anchors alone: a dot under the HUD
 *    cannot be tapped.
 * 4. When the pan bounds then keep the unit out of its home or part of the set out of the free
 *    area (near a map edge, or near 1.0× where nothing pans), the camera tries other zooms in
 *    small steps, nearest first, between the player's zoom and [AUTO_MAX_ZOOM] (or the player's
 *    zoom when higher), and takes the first view where they fit; if none does, the view that
 *    keeps the unit in the free area, then cuts the set least, then brings the unit nearest
 *    its home. Moves smaller than a zoom step and half of `minSide` that do not cut the set less
 *    are dropped, so a second plan from the result rarely moves again (and then only by a nudge).
 *
 * The home is the free area less the [ArcRoom] on the order arc's side: with the unit in it,
 * the arc, drawn on that fixed side of the unit, has its room inside the free area. Near the map
 * edge on the arc's side the pan bounds make that impossible at any zoom unless the plan may
 * overscroll: then the map pans past its edge just far enough.
 * 0. Before all that: when only the target set of the same unit changed (an order type chosen),
 *    the map does not move while the whole new set is in the free area and the unit in its home.
 */
object SelectionFraming {
    /**
     * A long order may fit around the panels even when it cannot fit inside one rectangular
     * strip. At fixed zoom the nearest free translation is on an edge of a panel or the screen,
     * or zero along that axis. For a retreat also keep the connecting segment clear.
     * This small set of candidates does not try to find every possible diagonal shift.
     */
    internal fun resultShift(
        points: List<Offset>, safe: Rect, panels: List<Rect>, margin: Float, route: Boolean = false,
    ): Offset {
        if (points.size !in 1..3) return Offset.Zero
        fun clear(shift: Offset, boxes: List<Rect>): Boolean =
            if (route) boxes.none { it.cuts(points.first() + shift, points.last() + shift) }
            else points.none { p -> boxes.any { it.contains(p + shift) } }
        if (points.all { safe.contains(it) } && clear(Offset.Zero, panels)) return Offset.Zero
        val minX = points.minOf { it.x }
        val maxX = points.maxOf { it.x }
        val minY = points.minOf { it.y }
        val maxY = points.maxOf { it.y }
        // If the order nearly spans the screen, share the last few pixels between both ends.
        val room = min(safe.width - (maxX - minX), safe.height - (maxY - minY))
        val inset = (room / 2f - 0.01f).coerceIn(0f, margin)
        for (pad in listOf(margin * 2f, margin, inset, 0f).distinct()) {
            val left = safe.left + pad - minX
            val right = safe.right - pad - maxX
            val top = safe.top + pad - minY
            val bottom = safe.bottom - pad - maxY
            if (left > right || top > bottom) continue
            val xs = mutableSetOf(0f.coerceIn(left, right))
            val ys = mutableSetOf(0f.coerceIn(top, bottom))
            val edges = panels.distinct().map { it.inflate(max(margin, pad)) }
            // Open edges allow a point exactly one margin away from a panel.
            val blocked = edges.map { it.deflate(0.01f) }
            for (r in edges) for (p in points) {
                xs += (r.left - p.x).coerceIn(left, right)
                xs += (r.right - p.x).coerceIn(left, right)
                ys += (r.top - p.y).coerceIn(top, bottom)
                ys += (r.bottom - p.y).coerceIn(top, bottom)
            }
            var best: Offset? = null
            for (x in xs) for (y in ys) {
                val shift = Offset(x, y)
                if (best != null && shift.getDistanceSquared() >= best.getDistanceSquared()) continue
                if (clear(shift, blocked)) best = shift
            }
            if (best != null) return best
        }
        return Offset.Zero
    }

    // Separate a line segment from a panel on x, y or the normal to the line.
    private fun Rect.cuts(a: Offset, b: Offset): Boolean {
        if (a == b) return contains(a)
        if (max(a.x, b.x) <= left || min(a.x, b.x) >= right ||
            max(a.y, b.y) <= top || min(a.y, b.y) >= bottom) return false
        val d = b - a
        val p = center - a
        return abs(d.x * p.y - d.y * p.x) * 2f < abs(d.x) * height + abs(d.y) * width
    }

    /** For a retreat keep space for both pieces and the arrow joining them, down to the last pinch. */
    internal fun fitRetreat(
        base: MapViewState, unit: Offset, target: Offset, userZoom: Float,
        safe: Rect, panels: List<Rect>, margin: Float, splitCoast: Boolean = false,
    ): MapViewState {
        val floor = minOf(userZoom, base.zoom)
        // At a manual close-up, keep the current pan if both centres already have room.
        fun hasRoom(node: Offset): Boolean {
            val p = base.mapToView(node.x, node.y)
            return safe.inflate(0.01f).contains(p) && panels.none { it.inflate(margin - 0.01f).contains(p) }
        }
        val keepPieces = base.zoom == floor && hasRoom(unit) && hasRoom(target)
        // Curved orders can skirt the corner of a panel even when their chord grazes it.
        if (keepPieces) {
            val a = base.mapToView(unit.x, unit.y)
            val b = base.mapToView(target.x, target.y)
            if (panels.none { it.deflate(margin).cuts(a, b) }) return base
        }
        val steps = if (base.zoom == floor) 0 else 8
        // Keep the badge and the piece clear first. When the player has zoomed too
        // close for that, favour the body, then at least both ends of the arrow.
        for (step in 0..(steps + 2)) {
            val zoom = if (step >= steps) floor else base.zoom - (base.zoom - floor) * step / steps
            val ratio = zoom / base.zoom
            val centre = safe.center
            val view = if (zoom == base.zoom) base else base.copy(zoom = zoom,
                offsetX = centre.x + (base.offsetX - centre.x) * ratio,
                offsetY = centre.y + (base.offsetY - centre.y) * ratio)
            val a = view.mapToView(unit.x, unit.y)
            val b = view.mapToView(target.x, target.y)
            val pad = when {
                step <= steps -> 2f * margin
                step == steps + 1 -> margin * PieceSizes.screenScale(zoom)
                keepPieces -> return base
                else -> margin / 4f
            }
            val area = safe.deflate(pad - margin)
            val covers = panels.map { it.inflate(pad) }
            var delta = resultShift(listOf(a, b), area, covers, 1f, route = true)
            if (area.contains(a + delta) && area.contains(b + delta) && covers.none { it.cuts(a + delta, b + delta) }) {
                // The badge grows with the token. Leave extra room for the chevron
                // when a narrow coast turns the head sideways. Use a local pan only,
                // without reducing zoom or disturbing a manual close-up.
                if (steps > 0 && step <= steps) {
                    val piece = 2f * margin * PieceSizes.screenScale(zoom)
                    val reach = piece * (if (splitCoast) 1.5f else PieceReach.OnCentre.left)
                    if (reach > pad) {
                        val extra = resultShift(listOf(a + delta, b + delta), safe.deflate(reach - margin),
                            panels.map { it.inflate(reach) }, 1f, route = true)
                        if (extra.getDistance() <= piece) delta += extra
                    }
                }
                return if (delta == Offset.Zero) view else view.copy(offsetX = view.offsetX + delta.x, offsetY = view.offsetY + delta.y)
            }
        }
        return base
    }

    /** The camera never zooms in past this on its own (a pinch still reaches 4.0×). */
    const val AUTO_MAX_ZOOM = 2.5f

    /** How far below zWant the zoom may be and still stay (no zoom wobble between neighbours). */
    const val ZOOM_SLACK = 0.4f

    /** Share of the free area's width and height, around its centre, where the unit may stay put. */
    const val CALM_ZONE = 0.6f

    /**
     * The result of [plan]: [zSide], [zFit] and [zWant] of rule 1, [limit] names what set zWant
     * (`side`, `fit`, `auto-max`, `min`), [zoom] is the zoom to end at, [free] the free area,
     * [home] the part of it the unit is kept in (its centre is where the unit goes), [slack] the
     * pan room past the map edges the end view uses (to keep while the unit stays selected) and
     * [target] the transform to move to, or null when the map stays.
     */
    data class Plan(
        val zSide: Float,
        val zFit: Float,
        val zWant: Float,
        val zoom: Float,
        val limit: String,
        val free: Rect,
        val home: Rect,
        val target: MapViewState?,
        val slack: PanSlack = PanSlack.None,
    )

    /**
     * Plans the camera move from [now] in a [viewW] × [viewH] view of a [mapW] × [mapH] map.
     * [source] is the bbox of the selected province and [targets] the anchors of its targets, in
     * map pixels; [unit] is the selected unit or centre in map pixels. [free] is the free area in
     * view pixels. [minSide] is the wanted short side of the selected province and the side of
     * the square kept around each target anchor, in view pixels. [userZoom] is the zoom of the
     * player's last pinch (1.0× before any). [sameUnit] is true when the
     * selected unit stays and only its target set changed (an order type was chosen, a pick was
     * made): then the map stays as long as the whole new set is in the free area. [arc] is the
     * room the order arc takes beside the unit. With [overscroll] the map may pan past its edges
     * just far enough for the map edge to reach the home's edge, so a unit at the map edge still
     * gets into its home and the arc's room. The camera never zooms out past fit-screen
     * ([MapViewport.MIN_ZOOM]), also on a map with a table that the player may zoom out to
     * 0.9x. On a map with a table, [tableRoom] is the strip of table past each map edge (view
     * pixels from the view's edge) that the camera may show: the strips the view shows now, so the
     * table shows only where the player pulled it into view. The camera then neither zooms out
     * until the centred map leaves a wider strip on a side nor overscrolls past that strip. With
     * [freePan] (the turn results) [tableRoom] sets only that zoom floor: the plan may pan onto the
     * table as far as it needs.
     */
    fun plan(
        now: MapViewState,
        viewW: Float,
        viewH: Float,
        mapW: Int,
        mapH: Int,
        source: Rect,
        targets: List<Offset>,
        unit: Offset,
        free: Rect,
        minSide: Float,
        userZoom: Float,
        sameUnit: Boolean = false,
        arc: ArcRoom = ArcRoom.None,
        overscroll: Boolean = false,
        tableRoom: PanSlack? = null,
        freePan: Boolean = false,
    ): Plan? {
        val fit = now.fitScale
        if (!(fit > 0f) || !free.isFinite || !(free.width > 0f) || !(free.height > 0f)) return null
        val home = arc.home(free)
        val c = home.center
        val slack = if (overscroll) PanSlack(home.left, home.top, viewW - home.right, viewH - home.bottom) else PanSlack.None
        // The farthest zoom at which the centred map leaves no more than the table room free on each side.
        val zMin = if (tableRoom == null) {
            MapViewport.MIN_ZOOM
        } else {
            maxOf(
                MapViewport.MIN_ZOOM,
                (viewW - 2f * max(0f, min(tableRoom.left, tableRoom.right))) / (mapW * fit),
                (viewH - 2f * max(0f, min(tableRoom.top, tableRoom.bottom))) / (mapH * fit),
            ).coerceAtMost(MapViewport.MAX_ZOOM)
        }
        // The overscroll slack at a content size: slack is counted from the centred map, the table
        // room from the view's edge, so the centring strip ([MapViewport.clampOffset]) comes off it.
        fun slackAt(content: Float, view: Float, before: Float, after: Float, roomBefore: Float, roomAfter: Float): Pair<Float, Float> {
            if (tableRoom == null || freePan) return before to after
            val gap = max(0f, (view - content) / 2f)
            return min(before, max(0f, roomBefore - gap)) to min(after, max(0f, roomAfter - gap))
        }
        val zSide = minSide / (min(source.width, source.height).coerceAtLeast(1f) * fit)
        val zFit = fitAround(source, targets, unit, free, c, fit, minSide / 2f)
        val raw = minOf(zSide, zFit, AUTO_MAX_ZOOM)
        val zWant = raw.coerceIn(zMin, MapViewport.MAX_ZOOM)
        val limit = when {
            raw <= zMin -> "min"
            raw == AUTO_MAX_ZOOM -> "auto-max"
            raw == zSide -> "side"
            else -> "fit"
        }
        val zoomLimit = MapViewport.cameraZoomLimit(userZoom)
        val user = userZoom.coerceIn(zMin, zoomLimit)
        val lower = max(zWant / (1f + ZOOM_SLACK), user)
        val upper = max(zFit, user).coerceIn(zMin, zoomLimit)
        val zoom = when {
            now.zoom < lower * (1f - ZOOM_EPS) -> max(zWant, user)
            now.zoom > upper * (1f + ZOOM_EPS) -> upper
            else -> now.zoom
        }
        val r = minSide / 2f
        // The unit at the home centre as far as the map's bounds let it go; past them (overscroll)
        // only as far as it takes to bring the unit to the home's edge.
        fun axis(want: Float, at: Float, content: Float, view: Float, lo: Float, hi: Float, before: Float, after: Float): Float {
            val x = MapViewport.clampOffset(want, content, view)
            val p = x + at
            // A little inside the home's edge, not on it, so the unit is in the home for sure.
            val m = min(r, (hi - lo) / 4f)
            val need = if (p < lo + m) lo + m - p else if (p > hi - m) hi - m - p else 0f
            return if (need == 0f) x else MapViewport.clampOffset(x + need, content, view, before, after)
        }
        // Then, within the pan bounds, the least shift that brings the selected province and every
        // target square into the free area, keeping the unit in its home if that can hold too: a
        // target cut by the HUD cannot be tapped, a unit off its home centre only moves the arc.
        // When the whole squares cannot fit (the zoom floor of a map with a table keeps the set
        // too tall), half squares, then the province with the target anchors alone: a dot cut at
        // its edge can still be tapped at its anchor, a dot under the HUD cannot. Last, when even
        // the province is too big (a wide sea at the floor), the unit and the target squares.
        fun fitted(x: Float, z: Float, content: Float, view: Float, before: Float, after: Float, lo: Float, hi: Float, fLo: Float, fHi: Float, at: (Offset) -> Float, srcLo: Float, srcHi: Float): Float {
            val s = fit * z
            val bLo = MapViewport.clampOffset(Float.NEGATIVE_INFINITY, content, view, before, after)
            val bHi = MapViewport.clampOffset(Float.POSITIVE_INFINITY, content, view, before, after)
            for ((k, whole) in listOf(r to true, r / 2f to true, 0f to true, r to false, 0f to false)) {
                var first = if (whole) srcLo * s else at(unit) * s - k
                var last = if (whole) srcHi * s else at(unit) * s + k
                for (p in targets) {
                    first = min(first, at(p) * s - k)
                    last = max(last, at(p) * s + k)
                }
                val sLo = max(bLo, fLo - first)
                val sHi = min(bHi, fHi - last)
                if (sLo > sHi) continue
                val m = min(r, (hi - lo) / 4f)
                val hLo = max(sLo, lo + m - at(unit) * s)
                val hHi = min(sHi, hi - m - at(unit) * s)
                return if (hLo <= hHi) x.coerceIn(hLo, hHi) else x.coerceIn(sLo, sHi)
            }
            return x
        }
        fun centred(z: Float): MapViewState {
            val s = fit * z
            val room = tableRoom ?: PanSlack.None
            val (l, r) = slackAt(mapW * s, viewW, slack.left, slack.right, room.left, room.right)
            val (t, b) = slackAt(mapH * s, viewH, slack.top, slack.bottom, room.top, room.bottom)
            val x = axis(c.x - unit.x * s, unit.x * s, mapW * s, viewW, home.left, home.right, l, r)
            val y = axis(c.y - unit.y * s, unit.y * s, mapH * s, viewH, home.top, home.bottom, t, b)
            return MapViewState(
                z,
                fitted(x, z, mapW * s, viewW, l, r, home.left, home.right, free.left, free.right, { it.x }, source.left, source.right),
                fitted(y, z, mapH * s, viewH, t, b, home.top, home.bottom, free.top, free.bottom, { it.y }, source.top, source.bottom),
                fit,
            )
        }
        // How far the unit is from where it should be: any distance out of the free area weighs
        // more than any distance out of the home.
        fun miss(v: MapViewState): Float {
            val p = v.mapToView(unit.x, unit.y)
            return FREE_WEIGHT * gap(p, free) + gap(p, home)
        }
        // How far the selected province and the target squares reach out of the free area.
        fun cut(v: MapViewState) = cutOut(v, source, targets, free, r)
        // The unit in its home and the whole set in the free area.
        fun good(v: MapViewState) = miss(v) == 0f && cut(v) == 0f
        val u = now.mapToView(unit.x, unit.y)
        val atHome = home.contains(u)
        // The slack the end view uses: kept while the unit stays selected, so the map does not
        // jump back into its bounds under the player's next pan; no more than that.
        fun used(v: MapViewState) = if (overscroll) MapViewport.slackUsed(v, mapW, mapH, viewW, viewH) else PanSlack.None
        fun plan(z: Float, to: MapViewState?) = Plan(zSide, zFit, zWant, z, limit, free, home, to, used(to ?: now))
        // 0 with the unit in its home, 1 in the free area, 2 outside it.
        fun rank(p: Offset) = if (home.contains(p)) 0 else if (free.contains(p)) 1 else 2
        // A move that changes the zoom by under [DEAD_ZOOM], moves the unit by under r and does
        // not bring it into its home or the free area is noise (another zoom step of the search).
        fun move(to: MapViewState): Plan {
            val v = to.mapToView(unit.x, unit.y)
            val small = abs(ln(to.zoom / now.zoom)) < ln(1f + DEAD_ZOOM) && (v - u).getDistance() < r && rank(v) >= rank(u) && cut(to) >= cut(now) - 0.5f
            return if (small) plan(now.zoom, null) else plan(to.zoom, to)
        }
        if (sameUnit && atHome && shows(now, source, targets, free, r)) return plan(now.zoom, null)
        val calm = Rect(
            c.x - home.width * CALM_ZONE / 2f, c.y - home.height * CALM_ZONE / 2f,
            c.x + home.width * CALM_ZONE / 2f, c.y + home.height * CALM_ZONE / 2f,
        )
        val t = centred(zoom)
        // Calm: the unit stays where it is with the set shown or, above zFit (the player's zoom,
        // where no zoom search may go below), when no pan at this zoom cuts the set less.
        val stays = cut(now) == 0f || (now.zoom > zFit * (1f + ZOOM_EPS) && cut(now) <= cut(t) + 0.5f)
        if (zoom == now.zoom && calm.contains(u) && miss(now) == 0f && stays) return plan(zoom, null)
        if (good(t)) return move(t)
        // The pan bounds keep the unit out of its home or the set cut at this zoom (near a map edge,
        // or near 1.0× where nothing pans): try other zooms between the player's zoom and the
        // camera's cap, nearest first and in before out, and take the first view that works, else
        // the one that cuts the set least and, among those, brings the unit nearest its home.
        // With [freePan] the pan reaches every home, so a zoom-in only makes a cut set bigger: the
        // search only zooms out, and a set too big for the floor keeps the floor's zoom.
        val cap = if (freePan) zoom else max(max(zWant, AUTO_MAX_ZOOM), user).coerceAtMost(zoomLimit)
        val tries = mutableListOf<Float>()
        var up = zoom
        var down = zoom
        while (up < cap * (1f - ZOOM_EPS) || down > user * (1f + ZOOM_EPS)) {
            if (up < cap * (1f - ZOOM_EPS)) {
                up = min(up * ZOOM_STEP, cap)
                tries += up
            }
            if (down > user * (1f + ZOOM_EPS)) {
                down = max(down / ZOOM_STEP, user)
                tries += down
            }
        }
        // The unit out of the free area weighs most, then the cut, then the unit out of its home.
        fun lost(v: MapViewState) = gap(v.mapToView(unit.x, unit.y), free)
        var best = t
        var bestLost = lost(t)
        var bestCut = cut(t)
        var bestMiss = miss(t)
        for (z in tries) {
            val v = centred(z)
            if (good(v)) return move(v)
            val g = lost(v)
            val k = cut(v)
            val m = miss(v)
            val better = when {
                g < bestLost - 0.5f -> true
                g > bestLost + 0.5f -> false
                k < bestCut - 0.5f -> true
                k > bestCut + 0.5f -> false
                else -> m < bestMiss - 0.5f
            }
            if (better) {
                best = v
                bestLost = g
                bestCut = k
                bestMiss = m
            }
        }
        return move(best)
    }

    /** How far [p] lies outside [r] (0 inside). */
    private fun gap(p: Offset, r: Rect): Float {
        val dx = max(max(r.left - p.x, p.x - r.right), 0f)
        val dy = max(max(r.top - p.y, p.y - r.bottom), 0f)
        return dx + dy
    }

    /**
     * The largest zoom at which, with [unit] at view point [at], [source] and a square of half
     * side [r] (view pixels) around each of [targets] (map pixels) lie inside [free].
     */
    fun fitAround(source: Rect, targets: List<Offset>, unit: Offset, free: Rect, at: Offset, fit: Float, r: Float): Float {
        val left = at.x - free.left
        val right = free.right - at.x
        val up = at.y - free.top
        val down = free.bottom - at.y
        var z = Float.MAX_VALUE
        fun limit(d: Float, room: Float) {
            if (d > 0f) z = min(z, room.coerceAtLeast(0f) / (d * fit))
        }
        limit(unit.x - source.left, left)
        limit(source.right - unit.x, right)
        limit(unit.y - source.top, up)
        limit(source.bottom - unit.y, down)
        for (t in targets) {
            if (t.x < unit.x) limit(unit.x - t.x, left - r) else limit(t.x - unit.x, right - r)
            if (t.y < unit.y) limit(unit.y - t.y, up - r) else limit(t.y - unit.y, down - r)
        }
        return if (z == Float.MAX_VALUE) MapViewport.MAX_ZOOM else z
    }

    /** True when [unit] and every one of [targets] (map pixels) lie inside [free] at [v]. */
    fun holds(v: MapViewState, unit: Offset, targets: List<Offset>, free: Rect): Boolean =
        (targets + unit).all { t ->
            val p = v.mapToView(t.x, t.y)
            p.x >= free.left - 0.5f && p.x <= free.right + 0.5f && p.y >= free.top - 0.5f && p.y <= free.bottom + 0.5f
        }

    /** True when [source] and the [r] squares around [targets] lie inside [free] at [v]. */
    fun shows(v: MapViewState, source: Rect, targets: List<Offset>, free: Rect, r: Float): Boolean {
        val s = v.fitScale * v.zoom
        val box = Rect(v.offsetX + source.left * s, v.offsetY + source.top * s, v.offsetX + source.right * s, v.offsetY + source.bottom * s)
        if (!inside(box, free)) return false
        return targets.all { t ->
            val p = v.mapToView(t.x, t.y)
            p.x - r >= free.left - 0.5f && p.x + r <= free.right + 0.5f && p.y - r >= free.top - 0.5f && p.y + r <= free.bottom + 0.5f
        }
    }

    /**
     * How far (view pixels, summed over the sides) [source] and the [r] squares around [targets]
     * reach out of [free] at [v]; 0 when [shows] is true.
     */
    fun cutOut(v: MapViewState, source: Rect, targets: List<Offset>, free: Rect, r: Float): Float {
        val s = v.fitScale * v.zoom
        fun out(l: Float, t: Float, rr: Float, b: Float): Float {
            val d = max(0f, free.left - l) + max(0f, free.top - t) + max(0f, rr - free.right) + max(0f, b - free.bottom)
            return if (d <= 0.5f) 0f else d
        }
        var sum = out(v.offsetX + source.left * s, v.offsetY + source.top * s, v.offsetX + source.right * s, v.offsetY + source.bottom * s)
        for (t in targets) {
            val p = v.mapToView(t.x, t.y)
            sum += out(p.x - r, p.y - r, p.x + r, p.y + r)
        }
        return sum
    }

    private fun inside(r: Rect, outer: Rect) =
        r.left >= outer.left - 0.5f && r.top >= outer.top - 0.5f && r.right <= outer.right + 0.5f && r.bottom <= outer.bottom + 0.5f

    private const val ZOOM_EPS = 0.002f
    private const val ZOOM_STEP = 1.02f
    private const val DEAD_ZOOM = 0.06f
    private const val FREE_WEIGHT = 1000f
}
