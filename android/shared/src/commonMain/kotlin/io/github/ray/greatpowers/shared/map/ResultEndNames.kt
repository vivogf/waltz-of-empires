package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.ui.LocalMapCovers
import io.github.ray.greatpowers.shared.ui.overlaySafe
import kotlin.math.roundToInt

/** The least room between the two name pills of a pick, in dp. */
internal const val PILLS_APART = 4f

/** Room between a piece's edge and the name beside it. */
private val NAME_GAP = 3.dp

/**
 * The names of the picked order's start and target ([ResultFocus]) on the turn results map, so
 * both read at any zoom: a dark pill beside each place, clear of its piece with its badge
 * ([PieceReach]) and, when a side allows, of the pick's linked lines of [layer], the other pill
 * and the other pieces ([endNamePill], [PillObstacles]); first on the side
 * away from the other end, so it does not cover the order's line (one pill, under, when the
 * order stays in its province). A pill that would reach under
 * a HUD panel ([LocalMapCovers]) while its place is clear of it slides off the panel's edge
 * ([clearOfCovers]) before its side is judged. They fade out as the map's own province names fade in
 * ([ProvinceLabelLayout.FADE_FROM]), which then name the places. Full names; the panel says the
 * same, so the pills are hidden from screen readers. Positions follow the map transform in the
 * placement step only; the second pill keeps clear of the first. Tagged `result-name:<province>`.
 */
@Composable
internal fun ResultEndNames(
    model: MapModel,
    focus: ResultFocus,
    units: List<UnitDto>,
    labels: MapLabelTexts,
    viewport: MapViewport,
    tokenPx: Float,
    layer: ResultsLayer? = null,
    human: String = "",
) {
    val ends = listOf(focus.start, focus.target).distinctBy { it.substringBefore('/') }
    fun anchor(node: String) = model.unitAnchor(node) ?: model.unitAnchor(node.substringBefore('/'))
    val centres = remember(model) { model.scAnchors().keys }
    fun reachOf(province: String) = PieceReach.of(province in centres)
    // A centre is either a badge on a piece or an empty dot, never both.
    val pieces = remember(model, units, layer?.centres, human) {
        val standing = units.mapNotNull { u ->
            val province = u.province.substringBefore('/')
            model.unitAnchor(u.province)?.let { Triple(province, it, reachOf(province)) }
        }
        val held = standing.mapTo(HashSet()) { it.first }
        val radius = PieceSizes.MARK_DP / PieceSizes.TOKEN_DP
        fun dot(r: Float) = PieceReach(r, r, r, r)
        val plain = dot(radius)
        val ring = dot(radius * PieceSizes.REACH_DOT)
        standing + model.scAnchors().mapNotNull { (id, at) ->
            if (id in held) null else Triple(id, at, if (human.isNotEmpty() && layer?.centres?.get(id) == human) ring else plain)
        }
    }
    val covers = LocalMapCovers.current
    val insets = WindowInsets.overlaySafe
    val origin = remember { floatArrayOf(0f, 0f) }
    // The linked orders' lines as drawn ([plannedResults]), kept for the last fit and zoom step.
    val lines = remember(model, layer, human, focus.linked) { LinkedLines() }
    val placed = ends.mapNotNull { node -> anchor(node)?.let { node.substringBefore('/') to it } }
    Layout(
        content = {
            for ((province, _) in placed) key(province) {
                Text(
                    labels.provinces[province] ?: province,
                    style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFF4EBD8)),
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .clearAndSetSemantics { testTag = "result-name:$province" }
                        .graphicsLayer {
                            alpha = 1f - ProvinceLabelLayout.smoothstep(ProvinceLabelLayout.FADE_FROM, ProvinceLabelLayout.FADE_FULL, viewport.zoom)
                        }
                        .background(Color(0xE6161F2F), RoundedCornerShape(12.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        },
        modifier = Modifier.fillMaxSize().onGloballyPositioned { val p = it.positionInRoot(); origin[0] = p.x; origin[1] = p.y },
    ) { measurables, constraints ->
        // Long names on short screens can fill most of the space beside the results card.
        // Keep words intact and the text at the requested size.
        val pills = measurables.map {
            val word = it.minIntrinsicWidth(Constraints.Infinity)
            // A single line fits between a button and the results panel in less height.
            // Give it extra width only when the entire name fits on that line.
            val single = it.maxIntrinsicWidth(Constraints.Infinity)
            // Keep long ocean names narrow. At larger text sizes, leave the wider
            // column available so the extra line does not run into the results card.
            val width = when {
                fontScale > 1f -> if (single <= constraints.maxWidth / 4) single else maxOf(constraints.maxWidth / 5, word)
                single <= constraints.maxWidth / 5 -> single
                else -> maxOf(constraints.maxWidth / 8, word)
            }
            val compact = it.minIntrinsicHeight(word) == it.minIntrinsicHeight(width)
            it.measure(Constraints(maxWidth = if (compact) word else width))
        }
        // The map runs edge to edge. Names stay clear of the visible bars and cutout.
        val screen = Rect(
            insets.getLeft(this, layoutDirection).toFloat(),
            insets.getTop(this).toFloat(),
            (constraints.maxWidth - insets.getRight(this, layoutDirection)).toFloat(),
            (constraints.maxHeight - insets.getBottom(this)).toFloat(),
        )
        layout(constraints.maxWidth, constraints.maxHeight) {
            val v = viewport.current()
            val token = tokenContentPx(tokenPx, v.zoom) * v.zoom
            val gap = NAME_GAP.toPx()
            val shift = Offset(origin[0], origin[1])
            val panels = covers.rects.map { it.translate(-shift) }
            val w = RESULT_LINE_WIDTH.toPx()
            val shapes = if (layer == null) emptyList() else lines.get(v.fitScale, planZoom(v.zoom)) {
                plannedResults(model, layer, v.fitScale, v.zoom, tokenPx, w, human).filter { it.index in focus.linked }
            }
            fun screen(p: Offset) = Offset(v.offsetX + p.x * v.zoom, v.offsetY + p.y * v.zoom)
            val polylines = shapes.flatMap { it.nameObstacles() }.map { it.map(::screen) }
            val joins = shapes.flatMap { s -> listOfNotNull(s.cross, s.join).map(::screen) }
            // Both pills in one pass: the second keeps PILLS_APART off the first.
            val taken = ArrayList<Rect>(pills.size)
            for ((i, p) in pills.withIndex()) {
                val (province, at) = placed[i]
                val c = v.mapToView(at.x, at.y)
                val above = placed.firstOrNull { it.first != province }?.let { it.second.y > at.y } == true
                val others = PillObstacles(
                    pieces.filter { it.first != province }.map { (_, a, reach) -> pieceBox(v.mapToView(a.x, a.y), reach, token) },
                    taken, polylines, joins, lineReach = w * 2f, markReach = w * 3.5f, pillGap = PILLS_APART.dp.toPx(),
                )
                val pill = endNamePill(
                    c, Size(p.width.toFloat(), p.height.toFloat()), above, token, reachOf(province),
                    others, gap, panels, screen, preferClearPieces = true,
                )
                taken += pill
                p.place(pill.left.roundToInt(), pill.top.roundToInt())
            }
        }
    }
}

/** A name must miss the full arrow, including the two corners either side of the shaft. */
internal fun ResultShape.nameObstacles(): List<List<Offset>> {
    val arrow = head ?: return listOf(points)
    val triangle = headTriangle(arrow)
    val edges = listOf(points, triangle + triangle.first())
    return if (kind == ResultKind.Retreat) edges + listOf(retreatWings()) else edges
}

/** The linked orders' result shapes for one fit and plan zoom ([planZoom]); rebuilt when either changes. */
private class LinkedLines {
    private var fit = Float.NaN
    private var zoom = Float.NaN
    private var shapes: List<ResultShape> = emptyList()

    fun get(fit: Float, zoom: Float, build: () -> List<ResultShape>): List<ResultShape> {
        if (fit != this.fit || zoom != this.zoom) { shapes = build(); this.fit = fit; this.zoom = zoom }
        return shapes
    }
}

/** The box [reach] covers around a piece at screen point [at], for a token [token] px wide. */
internal fun pieceBox(at: Offset, reach: PieceReach, token: Float) =
    Rect(at.x - reach.left * token, at.y - reach.up * token, at.x + reach.right * token, at.y + reach.down * token)

/**
 * What a name pill keeps off, on screen: the board's [pieces] (each with its badge), the other
 * [pills] ([pillGap] apart), and the picked order's linked [lines] (polylines, heads included)
 * with their crosses and joins ([marks]), [lineReach] and [markReach] around them.
 */
internal class PillObstacles(
    val pieces: List<Rect>,
    val pills: List<Rect> = emptyList(),
    val lines: List<List<Offset>> = emptyList(),
    val marks: List<Offset> = emptyList(),
    val lineReach: Float = 0f,
    val markReach: Float = 0f,
    val pillGap: Float = 0f,
) {
    /** How badly [r] lies: on another pill first, then on a linked line or mark (length), then on pieces (area). */
    fun cost(r: Rect): Triple<Int, Float, Float> {
        val clash = pills.count { it.inflate(pillGap).overlaps(r) }
        val near = r.inflate(lineReach)
        var line = 0f
        for (l in lines) for (k in 1 until l.size) line += lengthInside(l[k - 1], l[k], near)
        val markBox = r.inflate(markReach)
        line += marks.count { markBox.contains(it) } * markReach * 2f
        var area = 0f
        for (o in pieces) { val c = r.intersect(o); if (!c.isEmpty) area += c.width * c.height }
        return Triple(clash, line, area)
    }
}

/**
 * The pill of size [size] that names the place at screen point [at], whose piece reaches [own]
 * around it (token [token] px wide), [gap] off that reach: above the piece when [above] (the
 * order's other end lies lower), else under it, so it clears the order's line; then the other
 * side, right, left, and the four corners. Each side is first slid off the HUD panels ([panels],
 * [clearOfCovers]). The first side clear of all [obstacles]; with none, the side that lies on
 * them least ([PillObstacles.cost]: another pill weighs above a linked line, a line above a piece).
 * A side slid off a panel must still clear its own piece; when every side is crowded, this
 * matters before distance from the piece and after clashes with other pills and linked lines.
 * Where every side lies on another pill or a linked line (two ends close together, far out), the
 * same sides one pill height farther out may take the pill off them; a near side wins a tie. A
 * side that sliding leaves on a panel (slid off one onto another) loses to every side clear of them.
 * With [preferClearPieces], try another row before covering a piece or an empty centre.
 * When every row is crowded, the usual closest placement still wins an equal score.
 */
internal fun endNamePill(
    at: Offset, size: Size, above: Boolean, token: Float, own: PieceReach,
    obstacles: PillObstacles, gap: Float, panels: List<Rect> = emptyList(),
    screen: Rect? = null, preferClearPieces: Boolean = false,
): Rect {
    val top = at.y - own.up * token - gap - size.height
    val bottom = at.y + own.down * token + gap
    val rightX = at.x + own.right * token + gap
    val leftX = at.x - own.left * token - gap - size.width
    val midX = at.x - size.width / 2f
    val midY = at.y - size.height / 2f
    // Each side with the way out from the place: its farther side lies one pill height (and gap) that way.
    val up = Offset(midX, top) to Offset(0f, -1f)
    val down = Offset(midX, bottom) to Offset(0f, 1f)
    val vertical = if (above) listOf(up, down) else listOf(down, up)
    val beside = listOf(Offset(rightX, midY) to Offset(1f, 0f), Offset(leftX, midY) to Offset(-1f, 0f))
    val corners = listOf(Offset(rightX, top) to Offset(0f, -1f), Offset(leftX, top) to Offset(0f, -1f), Offset(rightX, bottom) to Offset(0f, 1f), Offset(leftX, bottom) to Offset(0f, 1f))
    val near = vertical + beside + corners
    val step = size.height + gap
    val ownBox = pieceBox(at, own, token)
    fun placed(p: Offset): Rect {
        // A long coastal name may just miss the edge. Slide it in before scoring it;
        // never pin a label to the screen when its province has already panned away.
        var x = p.x
        if (screen != null && screen.contains(at) && size.width <= screen.width) {
            val inside = x.coerceIn(screen.left, screen.right - size.width)
            if (p.y <= top || p.y >= bottom || inside >= rightX - gap || inside <= leftX + gap) x = inside
        }
        return Rect(clearOfCovers(Rect(Offset(x, p.y), size), at, panels, gap), size)
    }
    fun hidden(r: Rect) = panels.any { it.overlaps(r) && !it.contains(at) } ||
        (screen != null && screen.contains(at) && (r.left < screen.left || r.top < screen.top || r.right > screen.right || r.bottom > screen.bottom))
    val diagonal = corners.map { (p, _) -> placed(Offset(p.x + if (p.x == rightX) step else -step, p.y)) }
    val sides = near.map { placed(it.first) } + near.map { (p, out) -> placed(p + out * step) } + diagonal
    val costs = sides.map(obstacles::cost)
    val clearSides = if (preferClearPieces) sides.indices else near.indices
    fun clearOfOwn(i: Int) = !hidden(sides[i]) && !sides[i].overlaps(ownBox)
    val clear = clearSides.firstOrNull { clearOfOwn(it) && costs[it].first == 0 && costs[it].second == 0f && costs[it].third == 0f }
    if (clear != null) return sides[clear]
    // A multi-line label can fit between the edges of two panels but not along any
    // of the usual directions. Keep every existing unobstructed placement.
    if (screen != null && screen.contains(at) && panels.isNotEmpty() &&
        (preferClearPieces || sides.indices.none { clearOfOwn(it) && costs[it].first == 0 && costs[it].second == 0f })) {
        val xs = panels.flatMap { listOf(it.right + gap, it.left - gap - size.width) } +
            listOf(midX, leftX, rightX, screen.left, screen.right - size.width)
        val ys = panels.flatMap { listOf(it.bottom + gap, it.top - gap - size.height) } +
            listOf(midY, top, bottom, screen.top, screen.bottom - size.height)
        val ownRoom = ownBox.inflate(gap)
        val aligned = xs.distinct().flatMap { x -> ys.distinct().map { y -> Rect(Offset(x, y), size) } }
            .filter { !hidden(it) && !it.overlaps(ownRoom) && it.inflate(step + gap).contains(at) }
            .sortedBy { (it.center - at).getDistanceSquared() }
        for (r in aligned) {
            val cost = obstacles.cost(r)
            if (cost.first == 0 && cost.second == 0f && cost.third == 0f) return r
        }
        // At the edge, a linked line can cross every near side. Try one more
        // step out or sideways before allowing a name to cover the order.
        if (obstacles.lines.isNotEmpty()) {
            val extra = near.flatMap { (p, out) ->
                val side = Offset(-out.y, out.x) * step
                val far = p + out * step
                listOf(placed(far + out * step), placed(far + side), placed(far - side))
            }.distinct().filter { !hidden(it) && !it.overlaps(ownRoom) }
                .sortedBy { (it.center - at).getDistanceSquared() }
            for (r in extra) {
                val cost = obstacles.cost(r)
                if (cost.first == 0 && cost.second == 0f && cost.third == 0f) return r
            }
        }
    }
    val best = sides.indices.minWith(compareBy<Int>(
        { hidden(sides[it]) }, { costs[it].first }, { costs[it].second },
        { sides[it].overlaps(ownBox) }, { it >= near.size }, { costs[it].third },
    ))
    return sides[best]
}

/** The length of segment [a]–[b] inside [r] (Liang–Barsky clipping). */
internal fun lengthInside(a: Offset, b: Offset, r: Rect): Float {
    val d = b - a
    var t0 = 0f
    var t1 = 1f
    val p = floatArrayOf(-d.x, d.x, -d.y, d.y)
    val q = floatArrayOf(a.x - r.left, r.right - a.x, a.y - r.top, r.bottom - a.y)
    for (i in 0..3) {
        if (p[i] == 0f) { if (q[i] < 0f) return 0f; continue }
        val t = q[i] / p[i]
        if (p[i] < 0f) { if (t > t1) return 0f; if (t > t0) t0 = t } else { if (t < t0) return 0f; if (t < t1) t1 = t }
    }
    return (t1 - t0) * d.getDistance()
}

/**
 * The top left of [pill] moved off each cover it overlaps while its [anchor] is clear of that
 * cover: sideways when the anchor lies beside the cover, else up or down, [gap] off the cover's
 * edge. So the pill still starts at its place and reads in full. A pill whose place is under a
 * cover stays: the place is hidden too.
 */
internal fun clearOfCovers(pill: Rect, anchor: Offset, covers: List<Rect>, gap: Float): Offset {
    var r = pill
    for (c in covers) {
        if (!r.overlaps(c) || c.contains(anchor)) continue
        r = when {
            anchor.x >= c.right -> r.translate(c.right + gap - r.left, 0f)
            anchor.x <= c.left -> r.translate(c.left - gap - r.right, 0f)
            anchor.y >= c.bottom -> r.translate(0f, c.bottom + gap - r.top)
            else -> r.translate(0f, c.top - gap - r.bottom)
        }
    }
    return r.topLeft
}
