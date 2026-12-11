package io.github.ray.greatpowers.shared.tutorial

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.center
import io.github.ray.greatpowers.shared.map.MapViewState
import io.github.ray.greatpowers.shared.map.MapViewport

/**
 * The elements a tutorial step may ask the player to tap (unit tokens, arc chips, target dots,
 * Ready), by test tag, with their live layout coordinates. Only Tutorial mode provides one
 * ([LocalSpotTargets]); elsewhere [spotTarget] adds nothing.
 */
class SpotTargets {
    private val coords = mutableStateMapOf<String, LayoutCoordinates>()

    /** Grows whenever a registered element is laid out again (moved, scaled, appeared). */
    var version by mutableIntStateOf(0)
        private set

    /** The game map's viewport: reading its transform makes a spotlight follow pans and zooms. */
    var viewport by mutableStateOf<MapViewport?>(null)

    /** Reads every value a spotlight position depends on, so the caller runs again when one changes. */
    fun observe() {
        version
        viewport?.let { it.zoom; it.offsetX; it.offsetY }
    }

    internal fun put(tag: String, c: LayoutCoordinates) {
        coords[tag] = c
        version++
    }

    internal fun remove(tag: String, c: LayoutCoordinates?) {
        // Two elements may share a tag in turn: only the one that registered last removes it.
        if (coords[tag] === c) {
            coords.remove(tag)
            version++
        }
    }

    val tags: Set<String> get() = coords.keys

    /** Bounds of [tag] in the coordinates of [within], or null when it is not laid out now. */
    fun bounds(tag: String, within: LayoutCoordinates): Rect? {
        val c = coords[tag] ?: return null
        if (!c.isAttached || !within.isAttached) return null
        return within.localBoundingBoxOf(c, clipBounds = false)
    }
}

val LocalSpotTargets = staticCompositionLocalOf<SpotTargets?> { null }

/** Registers this element under [tag] with the tutorial's [SpotTargets], when there is one. */
fun Modifier.spotTarget(tag: String): Modifier = composed {
    val reg = LocalSpotTargets.current
    if (reg == null) {
        Modifier
    } else {
        val mine = remember { arrayOfNulls<LayoutCoordinates>(1) }
        DisposableEffect(reg, tag) { onDispose { reg.remove(tag, mine[0]) } }
        Modifier.onGloballyPositioned {
            mine[0] = it
            reg.put(tag, it)
        }
    }
}

/**
 * The spotlight cut-out around an element's [bounds]: a pill (a circle for a square element)
 * at least [minSide] across, [minPad] to [maxPad] beyond the element on each side.
 */
fun spotlightOf(bounds: Rect, minPad: Float, maxPad: Float, minSide: Float): RoundRect {
    val small = minOf(bounds.width, bounds.height)
    val pad = ((minSide - small) / 2f).coerceIn(minPad, maxPad)
    val r = bounds.inflate(pad)
    val corner = minOf(r.width, r.height) / 2f
    return RoundRect(r, CornerRadius(corner, corner))
}

/**
 * The map transform that shows a map [element] (its spotlight, in view pixels at transform
 * [now]) whole, [margin] inside the [view] of a [mapW] × [mapH] map and clear of the [blocked]
 * HUD rectangles. Null when it already is. Else the element is centred at the smallest zoom,
 * from the current one up to [MapViewport.MAX_ZOOM], that clears it (a target dot near the
 * map's edge under the prompt pill needs a zoom, since the clamped map cannot pan at 1×);
 * when none does, the largest zoom tried.
 */
fun revealTransform(element: Rect, now: MapViewState, view: Size, mapW: Int, mapH: Int, blocked: List<Rect>, margin: Float): MapViewState? {
    val inner = Rect(Offset.Zero, view).deflate(margin)
    fun clear(r: Rect) = r.left >= inner.left && r.right <= inner.right && r.top >= inner.top && r.bottom <= inner.bottom &&
        blocked.none { r.overlaps(it) }
    if (clear(element) || now.fitScale <= 0f) return null
    val c = now.viewToMap(element.center)
    val zooms = (listOf(now.zoom) + REVEAL_ZOOMS.filter { it > now.zoom }).map { it.coerceAtMost(MapViewport.MAX_ZOOM) }.distinct()
    var last: MapViewState? = null
    for (z in zooms) {
        val s = now.fitScale * z
        val x = MapViewport.clampOffset(view.width / 2f - c.x * s, mapW * s, view.width)
        val y = MapViewport.clampOffset(view.height / 2f - c.y * s, mapH * s, view.height)
        val at = MapViewState(z, x, y, now.fitScale)
        last = at
        if (clear(Rect(at.mapToView(c.x, c.y) - element.size.center, element.size))) return at
    }
    return last
}

private val REVEAL_ZOOMS = listOf(1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f, 4f)

/**
 * Where the coach-mark card goes: next to the spotlight when there is one (right, left, below,
 * above, then the corners of the safe area), never over the spotlight while another place
 * exists, with the least overlap of the [avoid] rectangles (HUD controls, arc chips, target
 * dots, units) and else close to the spotlight. Without a spotlight the card prefers the centre
 * of [safe].
 */
object CoachMarkLayout {
    /**
     * Size and place of the card: [maxWidth] wide and [heightOf] its width tall. With a spotlight
     * the card goes into the free band right of, left of, below or above it where it fits whole,
     * the band that covers no [hud] control and the fewest [avoid] rectangles winning; when it
     * fits in none, it takes the largest band and scrolls. Without a spotlight it is placed by
     * [place] in [safe], off [keep] (the next step's element) if it can. A card that would cover
     * a [hud] control first narrows toward [minWidth], then widens up to half again its width,
     * to find a place clear of the HUD; covering a HUD control loses to covering [keep].
     */
    fun arrange(maxWidth: Float, minWidth: Float, heightOf: (Float) -> Float, spot: Rect?, safe: Rect, avoid: List<Rect>, gap: Float, keep: Rect? = null, hud: List<Rect> = avoid): Rect {
        fun hudCover(r: Rect) = hud.sumOf { overlapArea(r, it).toDouble() }.toFloat()
        fun keepCover(r: Rect) = keep?.let { overlapArea(r, it) } ?: 0f
        fun whole(): Rect {
            val ladder = widths(minOf(maxWidth, safe.width), minOf(minWidth, safe.width), minOf(maxWidth * 1.5f, safe.width))
            // The first width (normal, narrower, then wider) that shows the whole text clear of
            // the HUD and of [keep]; else the first clear of the HUD.
            val whole = ladder.mapNotNull { w ->
                val h = heightOf(w)
                if (h > safe.height) null else Rect(place(Size(w, h), spot, safe, avoid, gap, keep, hud), Size(w, h))
            }
            whole.firstOrNull { hudCover(it) == 0f && keepCover(it) == 0f }?.let { return it }
            // On a small screen a card that scrolls a little beats one over the next step's element.
            if (keep != null) {
                clearOfHud(maxWidth, minWidth, heightOf, null, safe, avoid, gap, keep, hud + keep)
                    ?.takeIf { it.height >= MIN_SHOWN_CLEAR_OF_KEEP * heightOf(it.width) }
                    ?.let { return it }
            }
            whole.firstOrNull { hudCover(it) == 0f }?.let { return it }
            clearOfHud(maxWidth, minWidth, heightOf, null, safe, avoid, gap, keep, hud)?.let { return it }
            val w = minOf(maxWidth, safe.width)
            val h = minOf(heightOf(w), safe.height)
            // A card too tall to sit clear of the HUD takes the free strip between the HUD rows
            // above and below its column and scrolls there, unless that strip is too short to read.
            val x0 = safe.center.x - w / 2f
            val column = hud.filter { it.left < x0 + w && it.right > x0 }
            val top = column.filter { it.center.y < safe.center.y }.maxOfOrNull { it.bottom + gap } ?: safe.top
            val bottom = column.filter { it.center.y >= safe.center.y }.minOfOrNull { it.top - gap } ?: safe.bottom
            val strip = Rect(safe.left, maxOf(safe.top, top), safe.right, minOf(safe.bottom, bottom))
            if (h > strip.height && strip.height >= safe.height / 2f) {
                return Rect(place(Size(w, strip.height), spot, strip, avoid, gap, keep, hud), Size(w, strip.height))
            }
            return Rect(place(Size(w, h), spot, safe, avoid, gap, keep, hud), Size(w, h))
        }
        if (spot == null) return whole()
        val bands = listOf(
            Rect(spot.right + gap, safe.top, safe.right, safe.bottom),
            Rect(safe.left, safe.top, spot.left - gap, safe.bottom),
            Rect(safe.left, spot.bottom + gap, safe.right, safe.bottom),
            Rect(safe.left, safe.top, safe.right, spot.top - gap),
        ).filter { it.width >= minWidth && it.height > 0f }
        fun fitsAt(narrow: Float?): List<Rect> = bands.mapNotNull { band ->
            val w = minOf(narrow ?: maxWidth, band.width)
            val h = heightOf(w)
            if (h > band.height) null else Rect(place(Size(w, h), spot, band, avoid, gap, null, hud), Size(w, h))
        }
        fun score(r: Rect) = avoid.sumOf { overlapArea(r, it).toDouble() }.toFloat() * 10f + (r.center - spot.center).getDistance()
        val fits = fitsAt(null)
        if (fits.isNotEmpty()) {
            fits.filter { hudCover(it) == 0f }.minByOrNull(::score)?.let { return it }
            // Every place at the normal width covers a HUD control: a narrower (taller) or a
            // wider (shorter) card may clear it.
            for (w in widths(maxWidth, minWidth, maxWidth * 1.5f).drop(1)) {
                fitsAt(w).filter { hudCover(it) == 0f }.minByOrNull(::score)?.let { return it }
            }
            clearOfHud(maxWidth, minWidth, heightOf, spot, safe, avoid, gap, keep, hud)?.let { return it }
            return fits.minBy { hudCover(it) * 1e4f + score(it) }
        }
        clearOfHud(maxWidth, minWidth, heightOf, spot, safe, avoid, gap, keep, hud)?.let { return it }
        val band = bands.maxByOrNull { minOf(it.width, maxWidth) * it.height } ?: return whole()
        val w = minOf(maxWidth, band.width)
        val h = minOf(heightOf(w), band.height)
        return Rect(place(Size(w, h), spot, band, avoid, gap, null, hud), Size(w, h))
    }

    /**
     * A card that scrolls its text in the free rectangle of [safe] clear of every [hud] control
     * and the spotlight that shows the most of its text; null when no such rectangle is at least
     * [minWidth] wide and a third of [safe] tall.
     */
    private fun clearOfHud(maxWidth: Float, minWidth: Float, heightOf: (Float) -> Float, spot: Rect?, safe: Rect, avoid: List<Rect>, gap: Float, keep: Rect?, hud: List<Rect>): Rect? {
        val blocks = hud + listOfNotNull(spot?.inflate(gap / 2f))
        val xs = (listOf(safe.left, safe.right) + blocks.flatMap { listOf(it.left - gap, it.right + gap) })
            .filter { it >= safe.left && it <= safe.right }.distinct().sorted()
        val ys = (listOf(safe.top, safe.bottom) + blocks.flatMap { listOf(it.top - gap, it.bottom + gap) })
            .filter { it >= safe.top && it <= safe.bottom }.distinct().sorted()
        var best: Rect? = null
        var bestShown = -1f
        var bestHeight = 0f
        for (i in xs.indices) for (j in i + 1 until xs.size) {
            if (xs[j] - xs[i] < minWidth) continue
            for (k in ys.indices) for (l in k + 1 until ys.size) {
                val free = Rect(xs[i], ys[k], xs[j], ys[l])
                if (free.height < safe.height / 3f || blocks.any { overlapArea(free, it) > 0f }) continue
                val w = minOf(free.width, maxWidth * 1.5f).coerceAtLeast(minWidth)
                val h = minOf(free.height, heightOf(w))
                val shown = h / heightOf(w)
                if (shown > bestShown + 1e-3f || (shown > bestShown - 1e-3f && h > bestHeight)) {
                    bestShown = shown
                    bestHeight = h
                    best = Rect(place(Size(w, h), spot, free, avoid, gap, keep, hud), Size(w, h))
                }
            }
        }
        return best
    }

    /** Least share of the card text a scrolling card clear of [arrange]'s keep must show at once. */
    private const val MIN_SHOWN_CLEAR_OF_KEEP = 0.75f

    /** Card widths to try: [normal], then narrower down to [min], then wider up to [max]. */
    private fun widths(normal: Float, min: Float, max: Float): List<Float> {
        val step = 24f
        val narrower = generateSequence(normal - step) { it - step }.takeWhile { it > min }.toList() + listOfNotNull(min.takeIf { it < normal })
        val wider = generateSequence(normal + step) { it + step }.takeWhile { it < max }.toList() + listOfNotNull(max.takeIf { it > normal })
        return listOf(normal) + narrower + wider
    }

    /**
     * The top-left corner of a [card] in [safe]: by the spotlight (right, left, below, above),
     * at the corners, edge centres and centre of [safe], or beside one of the obstacles. The
     * order of costs: covering the spotlight, covering a [hud] control, covering [keep], then
     * the covered [avoid] area; the distance to the spotlight (or the centre) breaks ties.
     */
    fun place(card: Size, spot: Rect?, safe: Rect, avoid: List<Rect>, gap: Float, keep: Rect? = null, hud: List<Rect> = emptyList()): Offset {
        val w = card.width
        val h = card.height
        fun clamp(x: Float, y: Float) = Offset(
            x.coerceIn(safe.left, maxOf(safe.left, safe.right - w)),
            y.coerceIn(safe.top, maxOf(safe.top, safe.bottom - h)),
        )
        val centre = clamp(safe.center.x - w / 2f, safe.center.y - h / 2f)
        val edges = listOf(
            clamp(safe.left, safe.top), clamp(safe.right - w, safe.top),
            clamp(safe.left, safe.bottom - h), clamp(safe.right - w, safe.bottom - h),
            clamp(safe.center.x - w / 2f, safe.top), clamp(safe.center.x - w / 2f, safe.bottom - h),
            clamp(safe.left, safe.center.y - h / 2f), clamp(safe.right - w, safe.center.y - h / 2f),
        )
        // Beside the obstacles: every left/right and top/bottom side a card edge can rest against.
        val blockers = hud + listOfNotNull(keep)
        val xs = listOf(safe.left, safe.right - w) + blockers.flatMap { listOf(it.right + gap, it.left - gap - w) }
        val ys = listOf(safe.top, safe.bottom - h) + blockers.flatMap { listOf(it.bottom + gap, it.top - gap - h) }
        val beside = if (blockers.isEmpty()) emptyList() else xs.flatMap { x -> ys.map { y -> clamp(x, y) } }
        val candidates = if (spot == null) {
            listOf(centre) + edges + beside
        } else {
            listOf(
                clamp(spot.right + gap, spot.center.y - h / 2f),
                clamp(spot.left - gap - w, spot.center.y - h / 2f),
                clamp(spot.center.x - w / 2f, spot.bottom + gap),
                clamp(spot.center.x - w / 2f, spot.top - gap - h),
            ) + edges + centre + beside
        }
        val keepClear = spot?.inflate(gap / 2f)
        val anchor = spot?.center ?: safe.center
        return candidates.minWith(
            compareBy<Offset>(
                { o -> keepClear?.let { overlapArea(Rect(o, card), it) } ?: 0f },
                { o -> hud.sumOf { overlapArea(Rect(o, card), it).toDouble() } },
                { o -> keep?.let { overlapArea(Rect(o, card), it) } ?: 0f },
                { o ->
                    val r = Rect(o, card)
                    avoid.sumOf { overlapArea(r, it).toDouble() }.toFloat() * 10f + (r.center - anchor).getDistance()
                },
            ),
        )
    }
    fun overlapArea(a: Rect, b: Rect): Float {
        val i = a.intersect(b)
        return if (i.width > 0f && i.height > 0f) i.width * i.height else 0f
    }
}
