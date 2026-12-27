package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * One province name to place. Positions are map pixels; text sizes are in em (multiples of the
 * font size), measured with the map font and its letter spacing. A request caches edge tables
 * and is not thread-safe: one [ProvinceLabelLayout.place] or [ProvinceLabelLayout.atRest] (which
 * measures the placements that keep it, [LabelPlacement.request]) at a time may use it.
 */
class LabelRequest(
    val id: String,
    /** The map.json label point: used only when the outline has no inside. */
    val anchor: Offset,
    /** The province outline ([MapGeometry.provinceRings]). */
    val rings: List<IntArray>,
    /** Advance width of the drawn text in em. */
    val widthEm: Float,
    val sea: Boolean,
    /** Unit anchors of this province (coast nodes too): a unit there holds the name on its axis ([ProvinceLabelLayout.atRest]). */
    val ownUnits: List<Offset>,
    /** Line box height in em. */
    val lineEm: Float = LINE_EM,
    /** The visual centre of the outline ([visualCentre]); null with no inside. */
    val centre: Offset? = visualCentre(rings),
    /** The province is a supply centre: a unit in it carries the centre's badge ([PieceReach.OnCentre]). */
    val ring: Boolean = false,
    /**
     * Advance widths in em of the shorter forms of the name ([shorterProvinceNames]), longest
     * first: a name too long for its province takes the first that fits ([ProvinceLabelLayout.place]).
     */
    val shorter: FloatArray = FloatArray(0),
    /** The supply-centre dot of this province ([MapModel.scAnchors]), null for a province with no centre. */
    val dot: Offset? = null,
    /** On Japan the name belongs inside the visible province, even when a token covers its centre. */
    internal val interiorOutline: List<IntArray>? = null,
    internal val hasDescenders: Boolean = false,
    internal val labelSites: List<MapLabelJson> = emptyList(),
) {
    internal val stayInside get() = interiorOutline != null
    internal var interiorSites: List<InteriorLabelSite> = emptyList()

    /** Which form of the name this request measures: 0 the full name, k the k-th of [shorter]. */
    var form: Int = 0
        private set

    /** The long axis through [centre] ([longAxis]), in degrees. */
    internal val tilt: Float get() = outline.tilt

    /** The outline's long axis and edge tables: shared by the forms of one name ([withForm]). */
    private class Outline(rings: List<IntArray>, centre: Offset?) {
        val tilt: Float by lazy(LazyThreadSafetyMode.NONE) { centre?.let { longAxis(rings, it) } ?: 0f }
        val edges = HashMap<Float, ProvinceLabelLayout.AlongEdges>(4)
    }

    private var outline = Outline(rings, centre)
    private val edges get() = outline.edges

    /** Advance width in em of form [k] of the name: 0 the full name ([widthEm] of form 0), else [shorter]. */
    fun widthOf(k: Int): Float = if (k == 0) fullWidthEm else shorter[k - 1]

    private var fullWidthEm = widthEm

    /** This request for form [k] of the name, sharing the outline's tables: used by one thread at a time, as this one. */
    internal fun withForm(k: Int): LabelRequest {
        if (k == form) return this
        val r = LabelRequest(id, anchor, rings, widthOf(k), sea, ownUnits, lineEm, centre, ring, shorter, dot, interiorOutline, hasDescenders, labelSites)
        r.form = k
        r.fullWidthEm = fullWidthEm
        r.outline = outline
        return r
    }

    // The angle asked last and its edges: nearly every call asks the same angle as the one before,
    // and a map lookup boxes the key.
    private var lastBits = 0
    private var last: ProvinceLabelLayout.AlongEdges? = null

    /** The outline's edges for lines at [angleDeg], built on first use. */
    internal fun along(angleDeg: Float): ProvinceLabelLayout.AlongEdges {
        val bits = angleDeg.toRawBits()
        last?.let { if (bits == lastBits) return it }
        return edges.getOrPut(angleDeg) { ProvinceLabelLayout.AlongEdges(rings, angleDeg) }.also {
            last = it
            lastBits = bits
        }
    }
}

/** A name's precomputed position and obstacle box inside its province. */
internal data class InteriorLabelSite(
    val center: Offset,
    val angle: Float,
    val size: Float,
    val box: ProvinceLabelLayout.Box,
)

/** Where a name stands ([LabelPlacement.place]). */
enum class NamePlace {
    /** At the visual centre of its province. */
    Centre,

    /**
     * Moved off the centre inside its province: a marker, a token or another name is at the
     * centre. On a board at rest also a name with a place that a piece there covers, stepped aside
     * ([ProvinceLabelLayout.atRest]); while moved it may keep less than [ProvinceLabelLayout.INSIDE_SHARE]
     * of its ink inside its province, never less than [ProvinceLabelLayout.ASIDE_MIN_SHARE].
     */
    Moved,

    /**
     * No free place in the province: at the visual centre at the smallest size. In the layout it
     * may touch another name (architecture §2.4 rule 10); on a board it lies on no name, and where
     * a piece or a name covers it there it steps aside ([NoRoomAside]), or with no spot clear of
     * the pieces near it stays under them ([Covered]).
     */
    NoRoom,

    /**
     * A [NoRoom] name on a board at rest where a piece covers it at its visual centre: at the
     * smallest size at the first place of [LabelPlacement.aside] clear of every piece
     * ([ProvinceLabelLayout.atRest]).
     */
    NoRoomAside,

    /**
     * On a board at rest, centred on the axis of its province's unit token, or of its empty
     * supply centre's dot: level, just below the token and its badge (or the dot), else just
     * above ([ProvinceLabelLayout.atRest]).
     */
    Seated,

    /**
     * On a board at rest, drawn under the pieces: no form of the name at any size has a place
     * clear of them near its token, dot or place ([ProvinceLabelLayout.atRest]). It lies on no
     * other name. The pieces are drawn over the names.
     */
    Covered,
}

/**
 * Where a province name stands and how large it is, fixed in map space: the name scales with the
 * map while it zooms and only its alpha changes, the same for every name ([ProvinceLabelLayout.alpha]).
 * [size] is the font size in map pixels; [center] is the name's pivot, the middle of its capitals.
 * It does not depend on where the map is panned to.
 */
data class LabelPlacement(
    val id: String,
    val center: Offset,
    val angleDeg: Float,
    val size: Float,
    val place: NamePlace,
    /** Half sizes of the name's layout box (ink and halo), for [NamePlace.NoRoom] names; else 0. */
    val halfW: Float = 0f,
    val halfH: Float = 0f,
    /**
     * Where a [NamePlace.NoRoom] name may step on a board whose pieces cover it ([ProvinceLabelLayout.atRest]), best first.
     * The layout works them out as they are read, with the outline of the name's request
     * ([ProvinceLabelLayout.AsidePlaces]): read them only where that request may be used
     * ([LabelRequest]), never while a [ProvinceLabelLayout.place] of the same requests runs.
     * Comparing two placements that are not the same object compares these lists too, which
     * works them all out.
     */
    val aside: List<Offset> = emptyList(),
    /** The request the name was placed for: [ProvinceLabelLayout.atRest] measures a name with a place by it when it steps aside. */
    val request: LabelRequest? = null,
    /** Which form of the name is drawn ([LabelRequest.form]): 0 the full name, k the k-th shorter one. */
    val form: Int = 0,
    /**
     * The short form a name takes on a board where its own form has no clear place
     * ([ProvinceLabelLayout.atRest]), or -1: the shortest form of a name that has shorter ones.
     * It is drawn at [floor] only; the map bakes it too, at that size.
     */
    val spare: Int = -1,
    /** The smallest size of a name in this layout ([ProvinceLabelLayout.floorSize]): a seated name may shrink to it. */
    val floor: Float = size,
    /** The places of the name centred on each of its unit anchors and its dot, worked out once per layout for [ProvinceLabelLayout.atRest]. */
    val seats: List<SeatPlaces> = emptyList(),
    /** Undo just the final enlargement before moving a name away from an order line. */
    val beforeGrowth: LabelPlacement? = null,
)

/**
 * The places of a name centred on the piece of [kind] at [at], best first, each with its tight
 * box, before a board's pieces are known ([ProvinceLabelLayout.atRest]).
 */
class SeatPlaces internal constructor(val at: Offset, val kind: ObstacleKind, internal val places: List<Pair<LabelPlacement, ProvinceLabelLayout.Box>>)

/** What may stand at a [LabelObstacle]. */
enum class ObstacleKind {
    /** A unit token at a unit anchor of a province that is no supply centre ([PieceReach.Token]). */
    Token,

    /** A unit token with its supply-centre badge at a unit anchor of a supply centre ([PieceReach.OnCentre]). */
    Ring,

    /** An empty supply-centre dot at its SC anchor ([PieceSizes.REACH_DOT]). */
    Mark,

    /**
     * A dislodged unit's pink disc beside a unit anchor, shifted along [LabelObstacle.direction]
     * by [PieceSizes.DISLODGED_SHIFT] tokens ([dislodgedCenter]).
     */
    Dislodged,
}

/** An obstacle on the map at [at] in [province] (a base id); [direction] is a unit vector, for [ObstacleKind.Dislodged] only. */
class LabelObstacle(val at: Offset, val province: String, val kind: ObstacleKind, val direction: Offset = Offset.Zero)

/** The line box of EB Garamond: hhea ascent 1007 + descent 298 per 1000 units. */
const val LINE_EM = 1.305f

/** Width of the paper halo stroke around the glyphs, in em (2.5 dp on a 12 sp name). */
const val HALO_EM = 2.5f / 12f

/**
 * Province names in map space (Paradox style). Each name gets one font size in map pixels from
 * the room its province has around the name, so a pinch scales it with the map and nothing is
 * measured again when the fingers lift. Every name fades in over the same zoom band, [FADE_FROM]
 * to [FADE_FULL], to [NAME_OPACITY] (architecture §2.4).
 *
 * - place: the visual centre of the province ([LabelRequest.centre]).
 * - angle: level. Only when a level name at the smallest size does not fit at the centre
 *   ([insideShare] under [FIT_SHARE]) does it turn towards the province's long axis
 *   ([LabelRequest.tilt]), never steeper than [MAX_TILT] either way (steep text reads badly).
 * - size: `clamp(min(WIDTH_SHARE · chord along / widthEm, HEIGHT_SHARE · chord across), floor, max)`
 *   at the centre, [FLOOR_DP] and [MAX_DP] on screen at [FLOOR_ZOOM] (times the font scale): at
 *   most 14 / 9 apart, so neighbours read as one family (owner report 2026-12-06).
 * - form (owner report 2026-12-06): a name with no place in its province at the smallest size,
 *   clear of the other provinces' pieces, takes the first of its shorter forms that has one
 *   ([LabelRequest.shorter], [shorterProvinceNames]: "West Germany" → "W. Germany" → "W. Ger.");
 *   so does a name that finds no place among the other names after the passes. A name with no
 *   free place in any form keeps the longest form that fits at its centre ([LabelPlacement.form]).
 * - a name fits where at least [INSIDE_SHARE] of its ink lies in its own province ([FIT_SHARE] of
 *   the estimate), it stays on the map, clear of other provinces' tokens, the supply-centre
 *   markers and the names placed before it. A name takes the largest size that fits its province
 *   at the centre; where something is in the way it shrinks there, then moves off the centre inside
 *   its province (largest size first, then nearest the centre). Only where no such place is left
 *   may it touch a marker, then cover a name with no free place.
 * - no free place: the name stands at the centre at the smallest size ([NamePlace.NoRoom]); the
 *   other names are placed round it where they can.
 * - clearance (rule 9): tokens with their colour-blind marks and, on a supply centre, their
 *   badges ([PieceReach]), dislodged units' discs and the centre dots are checked at their size at
 *   [CLEAR_ZOOM] = [FADE_FROM], where names start to show: pieces shrink towards their anchors as
 *   the zoom grows, so a name clear there stays clear at every zoom it shows at. Every unit anchor
 *   of another province may hold a token: a name with a place keeps clear of them all.
 * - on the board at rest ([atRest], android spec §2): a name whose province holds a unit is
 *   centred on that token's axis, below it or else above; an empty centre's name sits under its
 *   dot; with no place clear of the pieces even in its short form at the smallest size, the name
 *   stays under the pieces, on no other name ([NamePlace.Covered]). Other names stay or step
 *   aside from a piece; no name hides.
 */
object ProvinceLabelLayout {
    /** The zoom the name sprites are baked for ([NAME_ZOOMS]): the largest zoom of the map. */
    const val MAX_LABEL_ZOOM = 4f

    /**
     * The reference zoom [FLOOR_DP] and [MAX_DP] are measured at. The names show only from
     * [FADE_FROM] and in full at [FADE_FULL], so on screen they are larger than these sizes.
     */
    const val FLOOR_ZOOM = 3f

    /** The smallest name on screen at [FLOOR_ZOOM], times the font scale. */
    const val FLOOR_DP = 9f

    /** The largest name on screen at [FLOOR_ZOOM], times the font scale. */
    const val MAX_DP = 14f

    /** Extra room is assigned only after the base layout has a place for every name. */
    internal const val FREE_GROWTH = 16f / MAX_DP
    private val GROWTH_STEPS = floatArrayOf(FREE_GROWTH, 15f / MAX_DP)

    /**
     * The steepest a name turns, in degrees either way: a name turned further reads badly. A name
     * that would need more takes a shorter form instead ([LabelRequest.shorter]).
     */
    const val MAX_TILT = 30f
    const val WIDTH_SHARE = 0.85f
    const val HEIGHT_SHARE = 0.6f

    /** The share of a name's ink that must lie inside its own province (architecture §2.4 rule 7). */
    const val INSIDE_SHARE = 0.85f

    /**
     * The [insideShare] a name needs to fit: above [INSIDE_SHARE], because [insideShare] measures
     * an estimated ink box on a few lines and the real glyphs differ by a few per cent.
     */
    const val FIT_SHARE = 0.9f

    /**
     * The ink of a name above and below its pivot (the middle of the capitals), in em, before the
     * halo: EB Garamond's ascenders reach about 0.78 em over the baseline, its descenders 0.27 em
     * under it, and the capitals are 0.65 em high ([CAP_EM]); a few hundredths more for the
     * accents, so the real ink is inside this box.
     */
    private const val INK_UP_EM = 0.5f
    private const val INK_DOWN_EM = 0.64f

    /** Lines across a name that [insideShare] measures. */
    private const val INSIDE_ROWS = 8

    /** Province names start to fade in close to the closest zoom (owner decision 2026-11-30). */
    const val FADE_FROM = 3.4f

    /** Names stay fully visible from this zoom through [MapViewport.MAX_ZOOM]. */
    const val FADE_FULL = 4f

    /** Alpha of a fully shown province name, its paper halo included (the halo is in the same sprite). */
    const val NAME_OPACITY = 0.78f

    /** Space kept around a name, in em. */
    private const val PAD_EM = 0.05f
    private const val SIZE_STEP = 0.9f

    fun smoothstep(a: Float, b: Float, x: Float): Float {
        if (b <= a) return if (x >= b) 1f else 0f
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** How far every province name has faded in at [zoom], 0 to 1: a smooth function of the zoom, so no threshold flickers. */
    fun fadeIn(zoom: Float): Float = smoothstep(FADE_FROM, FADE_FULL, zoom)

    /** Alpha of every province name at [zoom]: 0 below [FADE_FROM], [NAME_OPACITY] from [FADE_FULL]. */
    fun alpha(zoom: Float): Float = NAME_OPACITY * fadeIn(zoom)

    /**
     * The zoom the names are kept clear of the pieces at: [FADE_FROM], where the names start to
     * show. Pieces shrink in map pixels towards their anchors as the zoom grows, so a name clear
     * of them here stays clear at every zoom it shows at.
     */
    const val CLEAR_ZOOM = FADE_FROM

    /** The gap between a token, its badge or a dot and a name centred on it ([NamePlace.Seated]), in dp at [CLEAR_ZOOM]. */
    const val SEAT_GAP_DP = 1f

    /** The smallest font size of any name in map pixels: [FLOOR_DP] on screen at [FLOOR_ZOOM]. */
    fun floorSize(fitDp: Float, fontScale: Float): Float = FLOOR_DP * fontScale / (fitDp * FLOOR_ZOOM)

    /** The largest font size of any name in map pixels: [MAX_DP] on screen at [FLOOR_ZOOM]. */
    fun maxSize(fitDp: Float, fontScale: Float): Float = MAX_DP * fontScale / (fitDp * FLOOR_ZOOM)

    /** Width of a unit token in map pixels at [zoom] ([PieceSizes.TOKEN_DP] grown by zoom ^ [PieceSizes.GROWTH]). */
    fun tokenMap(zoom: Float, fitDp: Float): Float = PieceSizes.TOKEN_DP * PieceSizes.screenScale(zoom) / (fitDp * zoom)

    /** Radius of an empty supply-centre dot in map pixels at [zoom], as large as the human's own ([PieceSizes.REACH_DOT]). */
    fun dotMap(zoom: Float, fitDp: Float): Float = PieceSizes.REACH_DOT * PieceSizes.MARK_DP * PieceSizes.screenScale(zoom) / (fitDp * zoom)

    /**
     * The share of the ink of [r]'s name at [size], with its pivot at [at] and turned by [angleDeg],
     * that lies inside its province: the inside length of [INSIDE_ROWS] lines along the name.
     */
    fun insideShare(r: LabelRequest, at: Offset, size: Float, angleDeg: Float): Float = insideShare(r, at, size, angleDeg, 0f)

    /**
     * [insideShare], but it may stop early with a share under [need] once the rows measured so far
     * already lose more than 1 - [need] of the whole: the result is then only known to miss [need].
     */
    private fun insideShare(r: LabelRequest, at: Offset, size: Float, angleDeg: Float, need: Float): Float =
        rowsInside(r.along(angleDeg), r.widthEm, at, size, angleDeg, need)

    /**
     * The share of a name [widthEm] wide at [size], with its pivot at [at] and turned by
     * [angleDeg], that lies inside the outline of [province] ([insideShare] measures a name in its own).
     */
    internal fun shareIn(province: LabelRequest, widthEm: Float, at: Offset, size: Float, angleDeg: Float): Float =
        rowsInside(province.along(angleDeg), widthEm, at, size, angleDeg, 0f)

    /**
     * The share of the body of a name [widthEm] wide at [size] (its letters from the top of the
     * capitals to the baseline, no halo), with its pivot at [at] and turned by [angleDeg], that
     * lies inside the outline of [province]. Whose name a reader takes it for: [shareIn] also
     * counts the halo and the room kept for ascenders and descenders, rows mostly empty of ink.
     */
    internal fun bodyShareIn(province: LabelRequest, widthEm: Float, at: Offset, size: Float, angleDeg: Float): Float =
        rowsInside(province.along(angleDeg), widthEm * size / 2f, -CAP_EM / 2f * size, CAP_EM / 2f * size, at, angleDeg, 0f)

    private fun rowsInside(edges: AlongEdges, widthEm: Float, at: Offset, size: Float, angleDeg: Float, need: Float): Float =
        rowsInside(edges, widthEm * size / 2f + HALO_EM / 2f * size, -(INK_UP_EM + HALO_EM / 2f) * size, (INK_DOWN_EM + HALO_EM / 2f) * size, at, angleDeg, need)

    private fun rowsInside(edges: AlongEdges, hw: Float, top: Float, bottom: Float, at: Offset, angleDeg: Float, need: Float): Float {
        if (hw <= 0f) return 1f
        val a = angleDeg * DEG
        val ux = cos(a)
        val uy = sin(a)
        val total = INSIDE_ROWS * 2f * hw
        val mayLose = (1f - need) * total
        var lost = 0f
        // The outer rows first: they leave the province first.
        for (t in 0 until INSIDE_ROWS) {
            val j = if (t % 2 == 0) t / 2 else INSIDE_ROWS - 1 - t / 2
            val v = top + (bottom - top) * (j + 0.5f) / INSIDE_ROWS
            lost += 2f * hw - edges.insideLength(Offset(at.x - uy * v, at.y + ux * v), -hw, hw)
            if (lost > mayLose) return (total - lost) / total
        }
        return (total - lost) / total
    }

    /**
     * Places every name of [requests] for a map of [mapW] × [mapH] map pixels shown at [fitDp] dp
     * per map pixel at zoom 1. [obstacles] are every unit anchor and supply-centre marker of the map:
     * any province may be occupied in a game.
     */
    fun place(
        requests: List<LabelRequest>,
        obstacles: List<LabelObstacle>,
        mapW: Float,
        mapH: Float,
        fitDp: Float,
        fontScale: Float = 1f,
    ): List<LabelPlacement> {
        if (!(fitDp > 0f && fitDp.isFinite())) return emptyList()
        val n = requests.size
        // Names, tokens and markers are told apart by the index of their province from here on.
        val idOf = HashMap<String, Int>(2 * n)
        requests.forEachIndexed { i, r -> idOf[r.id] = i }
        require(idOf.size == n) { "province ids must be unique" }
        val grid = Grid(mapW, mapH, CELL_DP / fitDp)
        val index = Obstacles(obstacles, grid, Reach(fitDp)) { idOf[it] ?: -1 }
        val floor = floorSize(fitDp, fontScale)
        val maxS = max(floor, maxSize(fitDp, fontScale))
        // A bad font scale or a tiny fit gives sizes no search can step through.
        if (!(floor > 0f && maxS.isFinite())) return emptyList()
        val ctx = Ctx(index, mapW, mapH, fitDp, floor, fontScale, requests)
        // What each province needs whatever the others do, on several threads at once.
        val prep = inParts(requests.indices.toList()) { part -> part.map { prepareForms(requests[it], it, maxS, ctx) } }.toMutableList()
        // Big provinces first: they have the room for big names.
        val order = requests.indices.sortedByDescending { prep[it].area }
        // A name that finds no place goes first in the next pass, so a neighbour with more room
        // moves round it. After that, a name that still finds no place is pinned at its centre at
        // the smallest size before every other name in the next pass; until no new name is pinned.
        // The others keep clear of a pinned name where they can, and may cover it where they cannot.
        val pinned = BooleanArray(n) { prep[it].hopeless() }
        var anyPinned = pinned.any { it }
        var first = emptyList<Int>()
        var promotions = 0
        while (true) {
            val placed = Placed(grid, n)
            val out = arrayOfNulls<LabelPlacement>(n)
            for (i in order) if (pinned[i]) placed[i] = prep[i].noRoom.second
            val failed = BooleanArray(n)
            var anyFailed = false
            var newPins = false
            val isFirst = BooleanArray(n)
            for (i in first) isFirst[i] = true
            for (i in first + order.filter { !isFirst[it] }) {
                if (pinned[i]) continue
                val p = prep[i]
                val r = p.request
                var q: LabelPlacement? = null
                for (tier in 0 until 4) {
                    // A tier that cannot differ from an earlier one is skipped.
                    if (tier >= 2 && !anyPinned) break
                    val soft = if (tier >= 2) pinned else null
                    val marks = tier % 2 == 1
                    if (marks && !p.centre.marked && !p.nearMarked && !p.wideMarked) continue
                    q = search(r, i, p, p.centre, placed, soft, marks, ctx)
                        ?: search(r, i, p, p.near(), placed, soft, marks, ctx)
                        ?: search(r, i, p, p.wide(r, floor), placed, soft, marks, ctx)
                    if (q != null) break
                }
                if (q == null && p.hopeless()) {
                    // No place of the province fits whatever the other names do: no pass can help.
                    pinned[i] = true
                    newPins = true
                } else if (q == null) {
                    failed[i] = true
                    anyFailed = true
                } else {
                    out[i] = q
                }
            }
            if (newPins) anyPinned = true
            if (!anyFailed && !newPins) return withSpares(requests.indices.map { out[it] ?: prep[it].noRoom.first }, ctx)
            if (!anyFailed) continue
            val next = order.filter { isFirst[it] || failed[it] }
            // Another promotion only helps while it changes who goes first.
            if (promotions < PROMOTIONS && next != first) {
                promotions++
                first = next
                continue
            }
            // A name that still finds no place takes its next shorter form, if it has one, and the
            // names are placed again; only a name with no shorter form left is pinned.
            var shortened = false
            for (i in order) {
                val r = prep[i].request
                if (failed[i] && r.form < r.shorter.size) {
                    prep[i] = prepare(r.withForm(r.form + 1), i, maxS, ctx)
                    if (prep[i].hopeless()) {
                        prep[i] = prepareNoRoom(r, i, maxS, ctx)
                        pinned[i] = true
                        anyPinned = true
                    }
                    shortened = true
                }
            }
            if (shortened) {
                first = next
                continue
            }
            for (i in order) if (failed[i]) {
                prep[i] = prepareNoRoom(prep[i].request, i, maxS, ctx)
                pinned[i] = true
            }
            anyPinned = true
            // The names just pinned stand at their centres; a pass again only if one covers a placed name.
            val covers = order.any { i -> failed[i] && prep[i].noRoom.second.any { b -> placed.hits(i, b) } }
            if (!covers) return withSpares(requests.indices.map { out[it] ?: prep[it].noRoom.first }, ctx)
        }
    }

    internal const val JAPAN_INSIDE_SHARE = 0.9f
    private const val JAPAN_TYPE_DP = 8.5f
    // Japanese names grow with the map until their screen size reaches this limit.
    internal const val JAPAN_DETAIL_GROWTH = 1.4f
    private const val TYPE_LIMIT = MAX_LABEL_ZOOM * JAPAN_DETAIL_GROWTH

    internal fun labelScale(zoom: Float): Float = TYPE_LIMIT / zoom.coerceAtLeast(TYPE_LIMIT)

    private val japanAngles = listOf(-15f, 15f, -MAX_TILT, MAX_TILT)
    private val japanLastAngles = listOf(-45f, 45f)

    private fun belongsInside(r: LabelRequest, at: Offset, size: Float, angle: Float): Boolean =
        r.along(angle).chord(at) > 0f &&
            bodyShareIn(r, r.widthEm, at, size, angle) >= JAPAN_INSIDE_SHARE

    internal fun japanBox(r: LabelRequest, at: Offset, angle: Float, size: Float): Box {
        // The capitals sit at the pivot. Leave room for the halo, ascenders and
        // any descender, but don't count the entire blank line box as printed ink.
        // The maxima for these 81 English names in EB Garamond, before the halo.
        val top = 0.42f
        val below = if (r.hasDescenders) 0.65f else 0.39f
        val drop = (below - top) * size / 2f
        val a = angle * DEG
        val center = Offset(at.x - sin(a) * drop, at.y + cos(a) * drop)
        return Box(center, (r.widthEm / 2f + HALO_EM / 2f + 0.02f) * size,
            ((top + below) / 2f + HALO_EM / 2f) * size, angle)
    }

    /** Prefer ink with room for a painted border and turn only when it leaves more room. */
    private fun interiorScore(r: LabelRequest, site: InteriorLabelSite): Float {
        val box = site.box
        val gap = 0.13f * site.size
        val share = rowsInside(r.along(site.angle), box.hw + gap, -box.hh - gap, box.hh + gap, box.c, site.angle, 0f)
        // The visual centre belongs to the visible outline, not the current viewport.
        // Prefer a small displacement to a letter set against a coastline.
        val distance = (site.center - (r.centre ?: r.anchor)).getDistance() / site.size
        return share - 0.045f * distance - abs(site.angle) / 45f * 0.06f
    }

    private fun interiorSite(r: LabelRequest, at: Offset, angle: Float, size: Float, mapW: Float, mapH: Float): InteriorLabelSite? {
        val box = japanBox(r, at, angle, size)
        if (!box.inside(mapW, mapH) || !belongsInside(r, at, size, angle)) return null
        return InteriorLabelSite(at, angle, size, box)
    }

    // Keep the regular, font-scaled layout for rasterisation. The display pass
    // can fit a full name to the visible shore and the actual pieces on the board.
    private fun prepareInteriorNames(placed: List<LabelPlacement>, ctx: Ctx): List<LabelPlacement> {
        // One type size for the entire board, including fallback positions. The scale
        // is bounded by the smallest readable label and the narrowest inhabited shore.
        val typeDp = (JAPAN_TYPE_DP * ctx.fontScale).coerceIn(7f, 9f)
        // Leave room for the fleet on Izu and a level name in narrow coastal
        // provinces at close zoom. Preserve the legibility floor on small phones.
        val dpToMap = 1f / (FLOOR_ZOOM * ctx.fitDp)
        val typeSize = max(7f * dpToMap, min(typeDp * dpToMap, ctx.mapW / 153f))
        return inParts(placed) { part ->
            part.map { p ->
                val base = requireNotNull(p.request)
                val shore = requireNotNull(base.interiorOutline)
                val r = if (shore === base.rings) base else LabelRequest(
                    base.id, base.anchor, shore, base.widthEm, base.sea, base.ownUnits,
                    ring = base.ring, dot = base.dot, interiorOutline = shore, hasDescenders = base.hasDescenders, labelSites = base.labelSites,
                )
                val center = r.centre ?: r.anchor
                // Try the centre first, then look for a level name near it or beside a piece.
                val near = spots(center, 0f, r.along(0f).chord(center), chord(r.rings, center, 90f))
                fun sites(reach: Reach, size: Float): List<InteriorLabelSite> {
                    val rows = buildList {
                        add(center)
                        fun eitherSide(at: Offset, radius: Float) {
                            for (space in listOf(0.74f, 0.95f)) {
                                val gap = radius + size * space
                                add(Offset(at.x, at.y + gap))
                                add(Offset(at.x, at.y - gap))
                                add(Offset(at.x + gap + r.widthEm * size / 2f, at.y))
                                add(Offset(at.x - gap - r.widthEm * size / 2f, at.y))
                            }
                        }
                        r.dot?.let { eitherSide(it, reach.mark) }
                        val piece = PieceReach.of(r.ring)
                        for (unit in r.ownUnits) {
                            // The emblem projects above the token, and its supply badge below it.
                            val gap = size * 0.64f + reach.gap
                            add(Offset(unit.x, unit.y - piece.up * reach.big - gap))
                            add(Offset(unit.x, unit.y + piece.down * reach.big + gap))
                            eitherSide(unit, reach.big / 2f)
                        }
                    }
                    val wide = wideSpots(r, center, 0f, size, 0f, 0f)
                    return (rows.asSequence() + near.asSequence() + wide.asSequence()).distinct()
                        .mapNotNull { interiorSite(r, it, 0f, size, ctx.mapW, ctx.mapH) }.take(64)
                        .map { it to interiorScore(r, it) }.sortedByDescending { it.second }.map { it.first }.toList()
                }
                r.interiorSites = sites(ctx.obstacles.reach, typeSize)
                p.copy(request = r, floor = typeSize)
            }
        }
    }

    private fun arrangeInteriorNames(
        placements: List<LabelPlacement>,
        pieces: List<LabelObstacle>,
        mapW: Float,
        mapH: Float,
        fitDp: Float,
    ): List<LabelPlacement> {
        val grid = Grid(mapW, mapH, CELL_DP / fitDp)
        val reach = Reach(fitDp, FADE_FROM, MapViewport.MAX_MANUAL_ZOOM)
        val board = JapanObstacles(pieces, reach)
        val names = Placed(grid, placements.size)
        val candidates = placements.map { requireNotNull(it.request).interiorSites }
        val clear = candidates.map { sites -> sites.filter { board.clear(it.box) } }
        val out = placements.toMutableList()
        val blocked = ArrayList<Int>()
        fun take(i: Int, site: InteriorLabelSite, covered: Boolean) {
            out[i] = placements[i].copy(
                center = site.center, size = site.size, angleDeg = site.angle,
                place = if (covered) NamePlace.Covered else NamePlace.Moved,
            )
            names[i] = listOf(site.box)
        }
        // Put every clear name in place before any that has to share space with a symbol.
        for (i in placements.indices.sortedBy { clear[it].size }) {
            val site = clear[i].firstOrNull { !names.hits(i, it.box) }
                ?: interiorGap(placements[i], mapW, mapH) { board.clear(it.box) && !names.hits(i, it.box) }
            if (site == null) blocked += i else take(i, site, covered = false)
        }
        for (i in blocked) {
            val sites = candidates[i]
            val site = sites.firstOrNull { !names.hits(i, it.box) && !board.touchesDot(it.box) }
                ?: sites.firstOrNull { !names.hits(i, it.box) }
                ?: interiorGap(placements[i], mapW, mapH) { !names.hits(i, it.box) }
                ?: sites.lastOrNull()
            if (site != null) take(i, site, covered = true)
            else {
                val p = placements[i]
                val r = p.request!!
                // An exceptionally tight board can leave no complete gap at all.
                // Keep its full name readable at the centre of its own province.
                val center = r.centre ?: r.anchor
                take(i, InteriorLabelSite(center, 0f, p.floor, japanBox(r, center, 0f, p.floor)), covered = true)
            }
        }
        return out
    }

    internal fun interiorGuide(
        p: LabelPlacement, mapW: Float, mapH: Float, angleAllowed: (Float) -> Boolean,
        free: (InteriorLabelSite) -> Boolean,
    ): InteriorLabelSite? {
        val r = p.request ?: return null
        if (r.labelSites.isEmpty()) return null
        // Small offsets accommodate different device font metrics without moving to another seat.
        val d = p.floor * 0.1f
        for (shift in listOf(Offset.Zero, Offset(d, 0f), Offset(-d, 0f), Offset(0f, d), Offset(0f, -d))) {
            for (guide in r.labelSites) {
                if (!angleAllowed(guide.angle)) continue
                val at = Offset(guide.x, guide.y) + shift
                val site = interiorSite(r, at, guide.angle, p.floor, mapW, mapH) ?: continue
                if (free(site)) return site
            }
        }
        return null
    }

    /** Search small spaces missed by the coarse sites, including the angled tip of a province. */
    internal fun interiorGap(
        p: LabelPlacement, mapW: Float, mapH: Float, borderGapEm: Float = 0f,
        guideAngle: (Float) -> Boolean = { true }, free: (InteriorLabelSite) -> Boolean,
    ): InteriorLabelSite? {
        val r = p.request ?: return null
        val center = r.centre ?: return null
        val size = p.floor
        fun fits(site: InteriorLabelSite): Boolean {
            val box = site.box
            if (!free(site)) return false
            if (borderGapEm == 0f) return true
            val pad = size * borderGapEm
            val hh = box.hh + pad
            return rowsInside(r.along(site.angle), box.hw + pad, -hh, hh, box.c, site.angle, 0.9999f) >= 0.9999f
        }
        interiorGuide(p, mapW, mapH, guideAngle, ::fits)?.let { return it }
        val vertices = r.rings.flatMap { ring -> (0 until ring.size / 2).map { Offset(ring[2 * it].toFloat(), ring[2 * it + 1].toFloat()) } }
        if (vertices.isEmpty()) return null
        val x0 = vertices.minOf { it.x }
        val x1 = vertices.maxOf { it.x }
        val y0 = vertices.minOf { it.y }
        val y1 = vertices.maxOf { it.y }
        val step = max(p.floor * 0.05f, kotlin.math.sqrt((x1 - x0) * (y1 - y0) / 6000f))
        val points = buildList {
            for (y in 0..((y1 - y0) / step).toInt()) for (x in 0..((x1 - x0) / step).toInt()) {
                add(Offset(x0 + x * step, y0 + y * step))
            }
        }.sortedBy { (it - center).getDistanceSquared() }
        for (angles in listOf(listOf(0f), japanAngles, japanLastAngles)) {
            var best: InteriorLabelSite? = null
            var bestScore = Float.NEGATIVE_INFINITY
            for (angle in angles) {
                var considered = 0
                for (at in points) {
                    val site = interiorSite(r, at, angle, size, mapW, mapH) ?: continue
                    if (!fits(site)) continue
                    val score = interiorScore(r, site)
                    if (score > bestScore + 1e-4f) {
                        if (score >= 0.9999f) return site
                        best = site
                        bestScore = score
                    }
                    if (++considered == 12) break
                }
            }
            if (best != null) return best
        }
        return null
    }

    internal class JapanObstacles(pieces: List<LabelObstacle>, reach: Reach) {
        private val tokens = pieces.filter { it.kind == ObstacleKind.Token || it.kind == ObstacleKind.Ring }
        private val token = reach.big
        private val dots = pieces.filter { it.kind == ObstacleKind.Mark }.map { it.at }
        private val dotRadius = reach.mark
        private class MovingDisc(val from: Offset, val to: Offset, val radius: Float, val smaller: Float) {
            fun touches(box: Box): Boolean = box.touchesMovingDisc(from, to, radius, smaller)
        }

        private val shrink = reach.small / token
        private val discs = pieces.filter { it.kind == ObstacleKind.Dislodged }.map { piece ->
            MovingDisc(piece.at + piece.direction * reach.discFar, piece.at + piece.direction * reach.discNear,
                reach.disc, reach.disc * shrink)
        }
        private val marks = tokens.map {
            val shift = Offset(PieceSizes.POWER_MARK_AT * token, -PieceSizes.POWER_MARK_AT * token)
            val radius = PieceSizes.POWER_MARK_RADIUS * 1.08f * token + reach.gap
            MovingDisc(it.at + shift, it.at + shift * shrink, radius, radius * shrink)
        }
        private val badges = tokens.filter { it.kind == ObstacleKind.Ring }.map {
            val radius = scBadgeRadius(dotRadius / PieceSizes.MARK_OWN, own = true)
            MovingDisc(scBadgeCentre(it.at, token), scBadgeCentre(it.at, reach.small), radius, radius * shrink)
        }

        fun touchesDot(box: Box): Boolean = dots.any { box.touchesDisc(it, dotRadius) }

        fun clear(box: Box): Boolean =
            tokens.none { box.overlapsSquare(it.at, token / 2f) } &&
                marks.none { it.touches(box) } &&
                badges.none { it.touches(box) } &&
                discs.none { it.touches(box) } &&
                !touchesDot(box)
    }

    private class Ctx(val obstacles: Obstacles, val mapW: Float, val mapH: Float, val fitDp: Float, val floor: Float, val fontScale: Float, requests: List<LabelRequest>) {
        val reach get() = obstacles.reach

        /** The land provinces, read only once the names are placed ([withSpares]). */
        val land = lazy(LazyThreadSafetyMode.NONE) { Land(requests) }
    }

    /**
     * Places a name may stand at, nearest the centre first, with what is known of each. Whether a
     * candidate (a size at a place) fits its province, stays on the map and clears the tokens and
     * markers does not depend on the other names, so it is worked out at most once for every pass
     * of [place]. A place that fails at the smallest size is dropped for every size: a larger name
     * at the same place covers the smaller one's box.
     */
    private class Spots(val at: List<Offset>, sizes: Int) {
        /** Per place: whether the smallest name fits there. */
        val floor = ByteArray(at.size)
        val state = ByteArray(at.size * sizes)
        val boxes = arrayOfNulls<List<Box>>(at.size * sizes)

        /** Whether a place here touches a marker only ([MARKED]). */
        var marked = false

        /** Per place, for one [search]: whether the smallest name there is clear of the placed names. */
        val free = ByteArray(at.size)
    }

    /**
     * What [place] works out once per name: its angle, the sizes from the largest that fits its
     * centre down to the floor, its [centre] as the first place, the chords [along] and [across]
     * the name there and its no-room placement with that placement's boxes.
     */
    private class Prep(
        /** The request of the form of the name this is worked out for ([LabelRequest.withForm]). */
        val request: LabelRequest,
        val area: Float,
        val angle: Float,
        val sizes: FloatArray,
        /** [insideShare] at the centre per size of [sizes]. */
        val centreShare: FloatArray,
        val centre: Spots,
        private val along: Float,
        private val across: Float,
        noRoomOf: () -> Pair<LabelPlacement, List<Box>>,
    ) {
        /** The no-room placement and its boxes ([noRoom]), worked out on first use: most names never need it. */
        val noRoom by lazy(noRoomOf)

        private var close: Spots? = null
        private var far: Spots? = null

        /** Places near the centre ([spots]), made on first use. */
        fun near(): Spots = close ?: Spots(centre.at.firstOrNull()?.let { spots(it, angle, along, across) }.orEmpty(), sizes.size).also { close = it }

        /** Whether a place of [near] touches a marker only; false before [near] is made. */
        val nearMarked get() = close?.marked == true

        /**
         * Whether no place of this name fits its province clear of the tokens, the markers aside:
         * true only once a search has looked at every place of [centre], [near] and [wide].
         */
        fun hopeless(): Boolean {
            val w = far ?: return false
            val c = close ?: return false
            return centre.floor.all { it == BAD } && c.floor.all { it == BAD } && w.floor.all { it == BAD }
        }

        /** Whether a place of [wide] touches a marker only; false before [wide] is made. */
        val wideMarked get() = far?.marked == true

        /** Places over the whole province ([wideSpots]), made on first use. */
        fun wide(r: LabelRequest, floor: Float): Spots =
            far ?: Spots(wideSpots(r, centre.at.firstOrNull(), angle, floor, ALONG_REACH * along, ACROSS_REACH * across), sizes.size).also { far = it }
    }

    /**
     * [prepare] for the longest form of [r]'s name with a place in its province at the smallest
     * size clear of the other provinces' pieces, the other names aside ([Prep.hopeless]): the full
     * name first, then each of [LabelRequest.shorter]; the shortest when none has.
     */
    private fun prepareForms(r: LabelRequest, self: Int, maxS: Float, ctx: Ctx): Prep {
        var p = prepare(r, self, maxS, ctx)
        var k = 0
        while (p.hopeless() && k < r.shorter.size) {
            k++
            p = prepare(r.withForm(k), self, maxS, ctx)
        }
        return if (p.hopeless()) prepareNoRoom(r, self, maxS, ctx) else p
    }

    /**
     * [prepare] for a name with no free place ([NamePlace.NoRoom]): a shorter form does not clear
     * the pieces round it, so it keeps the longest form of [r]'s name that fits its province at
     * its visual centre at the smallest size ([FIT_SHARE], level or turned up to [MAX_TILT]), else
     * the shortest.
     */
    private fun prepareNoRoom(r: LabelRequest, self: Int, maxS: Float, ctx: Ctx): Prep {
        val c = r.centre
        val k = if (c == null) 0 else (0..r.shorter.size).firstOrNull { k ->
            val f = r.withForm(k)
            val tilt = f.tilt.coerceIn(-MAX_TILT, MAX_TILT)
            insideShare(f, c, ctx.floor, 0f) >= FIT_SHARE || (tilt != 0f && insideShare(f, c, ctx.floor, tilt) >= FIT_SHARE)
        } ?: r.shorter.size
        return prepare(r.withForm(k), self, maxS, ctx)
    }

    private fun prepare(r: LabelRequest, self: Int, maxS: Float, ctx: Ctx): Prep {
        val floor = ctx.floor
        val c = r.centre
        // No outline inside, or no width to measure: the name has no room.
        if (c == null || !r.widthEm.isFinite()) {
            return Prep(r, 0f, 0f, FloatArray(0), FloatArray(0), Spots(emptyList(), 0), 0f, 0f) { noRoom(r, c ?: r.anchor, 0f, ctx) }
        }
        // Level first; turned towards the long axis, never steeper than [MAX_TILT], only when level
        // does not fit at the smallest size.
        val level = insideShare(r, c, floor, 0f)
        val tilt = r.tilt.coerceIn(-MAX_TILT, MAX_TILT)
        val angle = if (level >= FIT_SHARE) 0f else tilt.takeIf { it != 0f && insideShare(r, c, floor, it) > level } ?: 0f
        val along = r.along(angle).chord(c)
        // One chord across: a band table for it would cost more than the plain chord, which gives the same.
        val across = chord(r.rings, c, angle + 90f)
        val fit = min(WIDTH_SHARE * along / r.widthEm, HEIGHT_SHARE * across).coerceIn(floor, maxS)
        // From the largest size whose name fits the province at the centre down to the floor: a
        // name never leaves its centre only to be larger.
        val sizes = ArrayList<Float>()
        val shares = ArrayList<Float>()
        var s = fit
        while (true) {
            val share = if (s == floor && angle == 0f) level else insideShare(r, c, s, angle)
            if (sizes.isNotEmpty() || s <= floor || share >= FIT_SHARE) {
                sizes += s
                shares += share
            }
            if (s <= floor) break
            s = max(floor, s * SIZE_STEP)
        }
        val p = Prep(r, along * across, angle, sizes.toFloatArray(), shares.toFloatArray(), Spots(listOf(c), sizes.size), along, across) { noRoom(r, c, angle, ctx) }
        // Whether the centre fits at each size does not depend on the other names: worked out here,
        // in parallel. A name whose centre fails at the smallest size looks at all its places now,
        // so a name with none ([Prep.hopeless]) is pinned before the first pass.
        val floorAt = p.sizes.lastIndex
        p.centre.floor[0] = fits(r, self, p, p.centre, floorAt, 0, ctx)
        if (p.centre.floor[0] != BAD) {
            for (si in 0 until floorAt) fits(r, self, p, p.centre, si, 0, ctx)
        } else {
            for (spots in listOf(p.near(), p.wide(r, floor))) {
                for (ci in spots.at.indices) spots.floor[ci] = fits(r, self, p, spots, floorAt, ci, ctx)
            }
            // Such a name may find no free place: reading the lazy no-room placement works it out
            // here, in parallel.
            if (p.hopeless()) p.noRoom
        }
        return p
    }

    /**
     * The placement of [r]'s name with no free place (architecture §2.4 rule 10) and its boxes: at
     * its visual centre [centre] at the smallest size, turned by [angleDeg], with the places it
     * may step to on a board where a piece covers it there ([asideSpots], [atRest]).
     */
    private fun noRoom(r: LabelRequest, centre: Offset, angleDeg: Float, ctx: Ctx): Pair<LabelPlacement, List<Box>> {
        val floor = ctx.floor
        val name = nameBox(r, centre, angleDeg, floor)
        val hw = halfW(r, floor)
        val hh = halfH(r, floor)
        // Worked out as read ([AsidePlaces]): only a name a piece covers on a board reads them, and
        // working them all out here took most of a layout's time.
        val aside = asideSpots(r, centre, angleDeg, floor, ctx.reach, ctx.mapW, ctx.mapH)
        val p = LabelPlacement(r.id, centre, angleDeg, floor, NamePlace.NoRoom, hw, hh, aside, request = r, form = r.form)
        return p to listOf(name)
    }

    /**
     * The places near [centre] a name with no free place may step to, best first: points of a
     * grid in the name's frame whose name box lies on the map and keeps at least [ASIDE_MIN_SHARE]
     * of the name inside its province, so it still reads as that province's name; first those with
     * [ASIDE_SHARE] inside, nearest first; then the others, most of the name inside first.
     */
    internal fun asideSpots(r: LabelRequest, centre: Offset, angleDeg: Float, floor: Float, reach: Reach, mapW: Float, mapH: Float): List<Offset> =
        AsidePlaces(r, centre, angleDeg, floor, reach, mapW, mapH)

    /**
     * [asideSpots], worked out as it is read. Walking it ([iterator]) works out a place's share
     * only when the walk gets there, so a name that finds a clear spot near looks at a few places,
     * not the whole grid; [size] and [get] work out every place. The order is the same either
     * way. It reads [r]'s outline: not thread-safe ([LabelRequest]).
     */
    internal class AsidePlaces(
        private val r: LabelRequest,
        private val centre: Offset,
        private val angleDeg: Float,
        private val nameSize: Float,
        private val reach: Reach,
        private val mapW: Float,
        private val mapH: Float,
    ) : AbstractList<Offset>() {
        private val ux = cos(angleDeg * DEG)
        private val uy = sin(angleDeg * DEG)

        /** The grid's offsets along and across the name, built on the first read. */
        private val grid by lazy(LazyThreadSafetyMode.NONE) {
            val hw = halfW(r, nameSize)
            val hh = halfH(r, nameSize)
            val offsets = Offsets()
            if (hw.isFinite() && hh.isFinite() && hh > 0f && r.rings.isNotEmpty()) {
                // Far enough to step past a few pieces in a row, in steps of the name's half height.
                val room = ASIDE_PIECES * 2f * reach.ring
                val step = ASIDE_STEP * hh
                val nu = ((hw + room) / step).toInt().coerceAtMost(ASIDE_MAX_STEPS)
                val nv = ((hh + room) / step).toInt().coerceAtMost(ASIDE_MAX_STEPS)
                for (j in -nu..nu) for (k in -nv..nv) if (j != 0 || k != 0) offsets.add(j * step, k * step)
            }
            offsets
        }

        /** Grid indices, nearest the centre first, then in grid order ([framed]'s order). */
        private val order by lazy(LazyThreadSafetyMode.NONE) {
            val g = grid
            val keys = LongArray(g.size) { (hypot(g.u[it], g.v[it]).toRawBits().toLong() shl 32) or it.toLong() }
            keys.sort()
            IntArray(g.size) { (keys[it] and 0xffffffffL).toInt() }
        }

        /** Per grid index: the place's share, or -1 where it is off the map or under [ASIDE_MIN_SHARE]; NaN until worked out. */
        private val shares by lazy(LazyThreadSafetyMode.NONE) { FloatArray(grid.size) { Float.NaN } }
        private var all: List<Offset>? = null

        private fun at(i: Int): Offset {
            val g = grid
            return Offset(centre.x + g.u[i] * ux - g.v[i] * uy, centre.y + g.u[i] * uy + g.v[i] * ux)
        }

        private fun share(i: Int): Float {
            val shares = shares
            val known = shares[i]
            if (!known.isNaN()) return known
            val p = at(i)
            val s = if (!nameBox(r, p, angleDeg, nameSize).inside(mapW, mapH) || shareBound(r, p, nameSize, angleDeg) < ASIDE_MIN_SHARE - SHARE_SLACK) -1f
            else insideShare(r, p, nameSize, angleDeg, ASIDE_MIN_SHARE).takeIf { it >= ASIDE_MIN_SHARE } ?: -1f
            shares[i] = s
            return s
        }

        private fun walk(): Iterator<Offset> = iterator {
            for (i in order) if (share(i) >= ASIDE_SHARE) yield(at(i))
            // A stable sort: at the same share the nearer place stays first.
            yieldAll(order.filter { share(it) >= ASIDE_MIN_SHARE && share(it) < ASIDE_SHARE }.sortedByDescending { share(it) }.map { at(it) })
        }

        private fun whole(): List<Offset> = all ?: walk().asSequence().toList().also { all = it }

        override val size: Int get() = whole().size

        override fun get(index: Int): Offset = whole()[index]

        override fun iterator(): Iterator<Offset> = all?.iterator() ?: walk()
    }

    /**
     * At least [insideShare] of [r]'s name at [size] at [at] turned by [angleDeg], from the same
     * rows measured by [AlongEdges.most]: far cheaper, so a place it puts well under a share
     * needs no [insideShare].
     */
    private fun shareBound(r: LabelRequest, at: Offset, size: Float, angleDeg: Float): Float {
        val edges = r.along(angleDeg)
        val hw = r.widthEm * size / 2f + HALO_EM / 2f * size
        if (hw <= 0f) return 1f
        val top = -(INK_UP_EM + HALO_EM / 2f) * size
        val bottom = (INK_DOWN_EM + HALO_EM / 2f) * size
        val a = angleDeg * DEG
        val ux = cos(a)
        val uy = sin(a)
        var inside = 0f
        for (j in 0 until INSIDE_ROWS) {
            val v = top + (bottom - top) * (j + 0.5f) / INSIDE_ROWS
            inside += edges.most(Offset(at.x - uy * v, at.y + ux * v), -hw, hw)
        }
        return inside / (INSIDE_ROWS * 2f * hw)
    }

    /** A share this much under the least is surely under it, whatever the rounding of [shareBound]. */
    private const val SHARE_SLACK = 1e-3f

    /** How many ring widths a name with no free place may step aside past its half sizes ([asideSpots]). */
    internal const val ASIDE_PIECES = 2f

    /** The share of a stepped-aside name ([asideSpots]) inside its province that is good enough. */
    internal const val ASIDE_SHARE = 0.5f

    /** The least share of a stepped-aside name ([asideSpots]) inside its province. */
    const val ASIDE_MIN_SHARE = 0.25f

    /** The grid step of [asideSpots], in half heights of the name's box. */
    internal const val ASIDE_STEP = 1f
    internal const val ASIDE_MAX_STEPS = 60

    /**
     * The names of [placed] as drawn on a board at rest with [pieces] on it ([boardPieces]). Each
     * name stands where only the board puts it, never where the map is panned to (android spec §2),
     * no name is ever hidden (rule 10 of 15.11), and no name lies on another: under a piece is
     * the last resort, on a name never.
     *
     * The land rule ([Land]) holds for every shown name: all other land provinces together hold
     * at most [ASIDE_SHARE] of its letters ([bodyShareIn]), and its own province at least
     * [ASIDE_MIN_SHARE], except on its token's axis over the sea (a fleet on the coast holds its
     * name there).
     *
     * A province with a unit (its own [ObstacleKind.Token] or [ObstacleKind.Ring]) or an empty
     * supply centre (its [ObstacleKind.Mark]) has its name centred on the axis of that token or
     * dot, level ([NamePlace.Seated]): the badge at the token's corner does not move the axis. The
     * places it may take, best first ([seatPlaces]): those with at least [ASIDE_SHARE] of the name
     * inside its province, in its own form at its size, then its own form at the smallest size
     * ([LabelPlacement.floor]), then its short form ([LabelPlacement.spare]). At the same form and
     * size, a place with the entire name inside comes first. Either way, prefer below the token
     * (with its badge and mark, or the dot, [SEAT_GAP_DP] off) when both places fit equally well by
     * that rule. Then the places over the sea the land rule allows, most inside first.
     * The names with the fewest places clear of the pieces go first; each takes its first place
     * clear of the pieces and the names seated before it. A name with none left takes the
     * nearest clear place within [NEAR_DP] of its token or dot ([NamePlace.Moved]); in large
     * text it then tries the sizes down to the smallest at text 100 % ([smaller]), on the axis
     * and near it. With none, it goes under the pieces ([NamePlace.Covered]) but on no name: its
     * first seat place clear of the names, else the last resort.
     *
     * Every other name stays at its place in the layout where that is clear of every piece and
     * every name placed before. Else it tries its smaller size and short form there, then the
     * places of [asideSpots] in each ([LabelPlacement.aside] for a name with no free place) clear
     * of the pieces and the names ([NamePlace.Moved], [NamePlace.NoRoomAside]); then the same in
     * [smaller] sizes. With none it goes under the pieces after the seated names (the last resort).
     *
     * The last resort, under the pieces and on no name: near its token, dot or place, else in its
     * province, in its forms and sizes, then smaller ones, under the land rule. Free names in this
     * pass reserve a place with some of their own province before any takes space on a neighbour.
     * Only where no such spot is left (the crowded debug maps `wwii`, `civilwar`, `atlanticcolonies`; never on
     * `classical` in the tests) does it give up the land rule, and then looks up to 4 × [NEAR_DP]
     * away: a name on a name is worse than a name over a neighbour.
     * [mapW], [mapH] and [fitDp] are those of the layout.
     */
    fun atRest(placed: List<LabelPlacement>, pieces: List<LabelObstacle>, mapW: Float, mapH: Float, fitDp: Float): List<LabelPlacement> {
        if (!(fitDp > 0f && fitDp.isFinite())) return placed
        if (placed.isNotEmpty() && placed.all { it.request?.stayInside == true }) {
            return arrangeInteriorNames(placed, pieces, mapW, mapH, fitDp)
        }
        val idOf = HashMap<String, Int>(2 * placed.size)
        placed.forEachIndexed { i, p -> idOf[p.id] = i }
        val reach = Reach(fitDp)
        val grid = Grid(mapW, mapH, CELL_DP / fitDp)
        val board = Obstacles(pieces, grid, reach) { idOf[it] ?: -1 }
        val land = lazy(LazyThreadSafetyMode.NONE) { Land(placed.mapNotNull { it.request }) }
        // Each province's seat: its unit's token, else its empty centre's dot.
        val seatOf = HashMap<String, LabelObstacle>()
        for (o in pieces) {
            if (o.kind == ObstacleKind.Token || o.kind == ObstacleKind.Ring) seatOf[o.province] = o
            else if (o.kind == ObstacleKind.Mark && o.province !in seatOf) seatOf[o.province] = o
        }
        val out = placed.toMutableList()
        val names = Placed(grid, placed.size)
        fun clearOfPieces(b: Box) = b.inside(mapW, mapH) && !board.hitsAnyPiece(b) && !board.touchesMark(b)
        fun take(i: Int, p: LabelPlacement, box: Box) {
            out[i] = p
            names[i] = listOf(box)
        }

        // Seated names, the fewest places clear of the pieces first (a stable sort keeps the layout's order among equals).
        class Seat(val i: Int, val seat: LabelObstacle, val places: List<Pair<LabelPlacement, Box>>) {
            val clear = places.filter { clearOfPieces(it.second) }
        }
        val seated = BooleanArray(placed.size)
        val seats = placed.indices.mapNotNull { i ->
            val p = placed[i]
            val r = p.request ?: return@mapNotNull null
            val seat = seatOf[p.id] ?: return@mapNotNull null
            seated[i] = true
            val known = p.seats.firstOrNull { it.at == seat.at && it.kind == seat.kind }?.places
            Seat(i, seat, known ?: seatPlaces(p, r, seat, reach, land, mapW, mapH))
        }
        val unseated = ArrayList<Seat>()
        for (s in seats.sortedBy { it.clear.size }) {
            val pick = s.clear.firstOrNull { !names.hits(s.i, it.second) }
            if (pick == null) unseated += s else take(s.i, pick.first, pick.second)
        }

        // The other names: at their place where no piece and no name placed before is over it.
        fun boxOf(p: LabelPlacement, at: Offset): Box? {
            val r = p.request ?: return null
            val noRoom = p.place == NamePlace.NoRoom
            return Box(at, if (noRoom) p.halfW else halfW(r, p.size), if (noRoom) p.halfH else halfH(r, p.size), p.angleDeg)
        }
        val blocked = ArrayList<Int>()
        // Free names that go under the pieces: after the seated names have found their places.
        val underLast = ArrayList<Int>()
        val near = NEAR_DP / (fitDp * MAX_LABEL_ZOOM)
        // The smallest size at text 100 %: a name in large text may go down to it before it goes under the pieces.
        val base = floorSize(fitDp, 1f)
        fun clearDotInk(b: Box, size: Float): Boolean {
            val drop = seatDrop(size)
            val at = Offset(b.cx - b.uy * drop, b.cy + b.ux * drop)
            return !board.touchesMark(Box(at, b.hw, seatHalfH(size), b.ux, b.uy))
        }
        // The last resort of a name with no place clear of the pieces: under them, but on no other
        // name. The first of [spots] (centres and angles) that no placed name overlaps in any of
        // its forms and sizes and, if [onLand], that keeps the land rule ([Land]).
        fun underPieces(i: Int, p: LabelPlacement, forms: List<Pair<LabelRequest, Float>>, onLand: Boolean, keepDotsClear: Boolean = true, minOwnShare: Float = 0f, minInside: Boolean = false, spots: (rf: LabelRequest, size: Float, hw: Float, hh: Float) -> Sequence<Pair<Offset, Float>>): Pair<LabelPlacement, Box>? {
            for ((rf, size) in forms) {
                val hw = halfW(rf, size)
                val hh = halfH(rf, size)
                for ((at, angle) in spots(rf, size, hw, hh)) {
                    val b = Box(at, hw, hh, angle)
                    if (b.inside(mapW, mapH) && !names.hits(i, b)) {
                        // The name-to-name box is symmetric. A dot only has to clear the
                        // actual vertical ink band and its halo, as at a seated name.
                        if (keepDotsClear && !clearDotInk(b, size)) continue
                        if (minInside && insideShare(rf, at, size, angle) < ASIDE_MIN_SHARE) continue
                        if (onLand && !land.value.ok(rf, at, size, angle, onAxis = false)) continue
                        if (minOwnShare > 0f && bodyShareIn(rf, rf.widthEm, at, size, angle) < minOwnShare) continue
                        val same = at == p.center && angle == p.angleDeg && rf.form == p.form && size == p.size
                        val noRoom = p.place == NamePlace.NoRoom
                        val q = if (same) p.copy(place = NamePlace.Covered)
                        else p.copy(center = at, angleDeg = angle, size = size, form = rf.form, request = rf, place = NamePlace.Covered, halfW = if (noRoom) hw else p.halfW, halfH = if (noRoom) hh else p.halfH)
                        return q to b
                    }
                }
            }
            return null
        }
        // [p]'s layout place, then the places beside it inside its province, best first ([asideSpots]).
        fun inProvince(p: LabelPlacement): Sequence<Pair<Offset, Float>> = sequenceOf(p.center to p.angleDeg) +
            asideSpots(p.request!!, p.center, p.angleDeg, p.floor, reach, mapW, mapH).asSequence().map { it to p.angleDeg }
        // The centres, on a grid of a quarter of the name's height, of a name box [hw] by [hh] at
        // each of [angles] that comes within [within] of [anchor], nearest first.
        val neighbourhoods = LinkedHashMap<Pair<Float, Int>, List<Offset>>()
        fun around(anchor: Offset, angles: List<Float>, hw: Float, hh: Float, within: Float, distanceFirst: Boolean = false): Sequence<Pair<Offset, Float>> {
            val step = hh / 2f
            val n = ((hw + within) / step).toInt() + 1
            val grid = neighbourhoods.getOrPut(step to n) {
                if (neighbourhoods.size == 12) neighbourhoods.remove(neighbourhoods.keys.first())
                val shifts = ArrayList<Offset>()
                for (j in -n..n) for (k in -n..n) shifts += Offset(j * step, k * step)
                shifts.apply { sortBy { it.getDistanceSquared() } }
            }
            val turns = angles.map { a -> Triple(a, cos(a * DEG), sin(a * DEG)) }
            fun place(shift: Offset, turn: Triple<Float, Float, Float>): Pair<Offset, Float>? {
                val at = anchor + shift
                return if (Box(at, hw, hh, turn.second, turn.third).touchesDisc(anchor, within)) at to turn.first else null
            }
            return if (distanceFirst) grid.asSequence().flatMap { shift ->
                turns.asSequence().mapNotNull { place(shift, it) }
            } else turns.asSequence().flatMap { turn ->
                grid.asSequence().mapNotNull { place(it, turn) }
            }
        }
        // Under the pieces, on no name and under the land rule: near [anchor], else in its
        // province; in its forms and sizes, then smaller ones. Where none is left (crowded debug
        // maps only), the same without the land rule, then up to 4 × [near] from [anchor].
        fun lastResort(i: Int, p: LabelPlacement, anchor: Offset, angles: List<Float>, localOnly: Boolean = false, localExhausted: Boolean = false): Pair<LabelPlacement, Box>? {
            val all = listOf(variants(p, p.request!!), smaller(p, p.request, base))
            // An empty centre sits below the text. Try every nearby alternative before covering its dot.
            fun nearPlace(onLand: Boolean, keepDotsClear: Boolean) = run {
                // A smaller or shorter name can fit by its piece even when
                // the original size can only fit farther away in the province.
                all.firstNotNullOfOrNull { forms ->
                    underPieces(i, p, forms, onLand, keepDotsClear) { _, _, hw, hh -> around(anchor, angles, hw, hh, near) }
                } ?: all.firstNotNullOfOrNull { forms ->
                    underPieces(i, p, forms, onLand, keepDotsClear) { _, _, _, _ -> inProvince(p) }
                        ?: underPieces(i, p, forms, onLand, keepDotsClear, minInside = true) { _, _, hw, hh ->
                            around(p.center, angles, hw, hh, ASIDE_PIECES * 2f * reach.ring)
                        }
                }
            }
            fun distantPlace(keepDotsClear: Boolean) = all.firstNotNullOfOrNull { forms ->
                underPieces(i, p, forms, onLand = false, keepDotsClear) { _, _, hw, hh ->
                    around(anchor, angles, hw, hh, 4f * near)
                }
            }
            // A long name can fill a diagonal gap between nearby labels. Pick
            // the nearest usable form before moving it away from its province.
            fun tiltedPlace(onLand: Boolean, minOwnShare: Float = 0f): Pair<LabelPlacement, Box>? {
                val extra = listOf(-10f, 10f, -20f, 20f, -MAX_TILT, MAX_TILT)
                val tilted = (angles + extra).distinct()
                return all.flatten().mapNotNull { form ->
                    underPieces(i, p, listOf(form), onLand, minOwnShare = minOwnShare) { _, _, hw, hh ->
                        around(anchor, tilted, hw, hh, 4f * near, distanceFirst = true)
                    }
                }.minByOrNull { (q, _) -> (q.center - anchor).getDistanceSquared() }
            }
            val nearOwn = if (localExhausted) null else nearPlace(onLand = true, keepDotsClear = true)
            if (localOnly) return nearOwn ?: tiltedPlace(onLand = true)
                ?: tiltedPlace(onLand = false, minOwnShare = ASIDE_MIN_SHARE)
            return nearOwn ?: nearPlace(onLand = false, keepDotsClear = true)
                ?: (if (localExhausted) null else tiltedPlace(onLand = true)) ?: tiltedPlace(onLand = false)
                ?: nearPlace(onLand = true, keepDotsClear = false) ?: nearPlace(onLand = false, keepDotsClear = false)
                ?: distantPlace(keepDotsClear = false)
        }
        fun levelThenTurned(p: LabelPlacement) = if (p.angleDeg == 0f) listOf(0f) else listOf(0f, p.angleDeg)
        for (i in placed.indices) {
            if (seated[i]) continue
            val p = placed[i]
            // A placement the layout did not make has no request to measure it by: it stays.
            val box = boxOf(p, p.center) ?: continue
            if (clearOfPieces(box) && !names.hits(i, box)) names[i] = listOf(box) else blocked += i
        }
        for (i in blocked) {
            val p = placed[i]
            val noRoom = p.place == NamePlace.NoRoom
            val forms = variants(p, p.request!!)
            // [p] in form [rf] at size [s] at [at], with its box.
            fun variant(rf: LabelRequest, s: Float, at: Offset): Pair<LabelPlacement, Box> {
                val hw = halfW(rf, s)
                val hh = halfH(rf, s)
                val place = if (at == p.center) p.place else if (noRoom) NamePlace.NoRoomAside else NamePlace.Moved
                val q = p.copy(center = at, size = s, form = rf.form, request = rf, place = place, halfW = if (noRoom) hw else p.halfW, halfH = if (noRoom) hh else p.halfH)
                return q to Box(at, hw, hh, p.angleDeg)
            }
            fun inside(rf: LabelRequest, s: Float, at: Offset) = land.value.ok(rf, at, s, p.angleDeg, onAxis = false)
            // Its place in a smaller size or its short form, then a place aside clear of everything;
            // then the same in sizes under its smallest (large text only).
            fun clearIn(forms: List<Pair<LabelRequest, Float>>, skipOwn: Boolean) =
                forms.drop(if (skipOwn) 1 else 0).map { (rf, s) -> variant(rf, s, p.center) }.firstOrNull { (_, b) -> clearOfPieces(b) && !names.hits(i, b) }
                    ?: forms.firstNotNullOfOrNull { (rf, s) ->
                        val aside = if (noRoom && rf.form == p.form && s == p.size) p.aside else asideSpots(rf, p.center, p.angleDeg, s, reach, mapW, mapH)
                        aside.asSequence().map { variant(rf, s, it) }.firstOrNull { (q, b) -> clearOfPieces(b) && !names.hits(i, b) && inside(rf, s, q.center) }
                    }
            val pick = clearIn(forms, skipOwn = true) ?: clearIn(smaller(p, p.request, base), skipOwn = false)
            if (pick != null) take(i, pick.first, pick.second) else underLast += i
        }
        // A name with no seat clear of the pieces and the seated names takes the nearest clear
        // place near its token or dot with at least half of it inside its province; else its
        // first seat anyway, under the pieces.
        for (s in unseated) {
            val p = placed[s.i]
            // Level first, then along the province as the layout turned it.
            val angles = levelThenTurned(p)
            fun nearIn(forms: List<Pair<LabelRequest, Float>>) = angles.firstNotNullOfOrNull { angle ->
                forms.firstNotNullOfOrNull { (rf, size) ->
                    val hw = halfW(rf, size)
                    val hh = halfH(rf, size)
                    // Nearest first: past this no box comes within [near] of the seat.
                    val nearest = asideSpots(rf, s.seat.at, angle, size, reach, mapW, mapH).asSequence().takeWhile { (it - s.seat.at).getDistance() <= near + hypot(hw, hh) }
                    nearest.map { at -> at to Box(at, hw, hh, angle) }.firstOrNull { (at, b) ->
                        b.touchesDisc(s.seat.at, near) && clearOfPieces(b) && !names.hits(s.i, b) && land.value.ok(rf, at, size, angle, onAxis = false)
                    }?.let { (at, b) -> LabelPlacement(p.id, at, angle, size, NamePlace.Moved, request = rf, form = rf.form, spare = p.spare, floor = p.floor) to b }
                }
            }
            // Its forms and sizes near the seat; then, in large text, smaller ones on the axis and near it.
            val small = smaller(p, p.request!!, base)
            // A round supply dot has room for a tangent label even if the horizontal slots are full.
            // Try each side with a bounded offset. Keep the normal province and ink clearance rules.
            fun besideDot(): Pair<LabelPlacement, Box>? {
                if (s.seat.kind != ObstacleKind.Mark) return null
                for ((rf, size) in variants(p, p.request!!)) {
                    val hw = halfW(rf, size)
                    val hh = seatHalfH(size)
                    for (angle in floatArrayOf(0f, -15f, 15f, -MAX_TILT, MAX_TILT)) {
                        val c = cos(angle * DEG)
                        val t = sin(angle * DEG)
                        for (side in listOf(1f, -1f)) {
                            val dy = side * (reach.mark + reach.gap + hh)
                            for (step in intArrayOf(0, 1, -1, 2, -2, 3, -3)) {
                                val dx = hw * step / 3f
                                val center = s.seat.at + Offset(dx * c - dy * t, dx * t + dy * c)
                                val box = Box(center, hw, hh, c, t)
                                if (!box.touchesDisc(s.seat.at, near) || !clearOfPieces(box) || names.hits(s.i, box)) continue
                                val at = center + Offset(t * seatDrop(size), -c * seatDrop(size))
                                if (!land.value.ok(rf, at, size, angle, onAxis = false)) continue
                                if (insideShare(rf, at, size, angle) < ASIDE_MIN_SHARE) continue
                                return p.copy(center = at, angleDeg = angle, size = size, place = NamePlace.Moved, request = rf, form = rf.form) to box
                            }
                        }
                    }
                }
                return null
            }
            val pick = nearIn(variants(p, p.request))
                ?: seatPlaces(p, small, s.seat, reach, land, mapW, mapH).firstOrNull { (_, b) -> clearOfPieces(b) && !names.hits(s.i, b) }
                ?: nearIn(small)
                ?: besideDot()
            // Under the pieces, on no name: a seat place, a place near the seat, a place in the province.
            val under = pick
                ?: s.places.firstOrNull { !names.hits(s.i, it.second) && !board.touchesMark(it.second) }?.let { (q, b) -> q.copy(place = NamePlace.Covered) to b }
                ?: lastResort(s.i, p, s.seat.at, angles)
            when {
                under != null -> take(s.i, under.first, under.second)
                s.places.isNotEmpty() -> s.places.first().let { (q, b) -> take(s.i, q.copy(place = NamePlace.Covered), b) }
                else -> take(s.i, p.copy(place = NamePlace.Covered), boxOf(p, p.center)!!)
            }
        }
        // Let the unseated names take nearby places before a name can use its neighbour's space.
        fun anglesFor(p: LabelPlacement) = listOf(p.angleDeg) + levelThenTurned(p).filter { it != p.angleDeg }
        val remote = ArrayList<Int>()
        for (i in underLast) {
            val p = placed[i]
            val pick = lastResort(i, p, p.center, anglesFor(p), localOnly = true)
            if (pick != null) take(i, pick.first, pick.second) else remote += i
        }
        for (i in remote) {
            val p = placed[i]
            val pick = lastResort(i, p, p.center, anglesFor(p), localExhausted = true)
            if (pick != null) take(i, pick.first, pick.second) else take(i, p.copy(place = NamePlace.Covered), boxOf(p, p.center)!!)
        }
        // A far fallback can return when one unseated neighbour moves to a
        // clear position in its own province. Prefer keeping the neighbour's size.
        data class Repair(val neighbour: Int, val label: LabelPlacement, val box: Box, val target: Box,
            val angle: Float, val scaleKept: Float)
        val adjusted = BooleanArray(placed.size)
        for (i in remote) {
            if (adjusted[i]) continue
            val p = out[i]
            val r = p.request ?: continue
            val anchor = r.centre ?: r.anchor
            if ((p.center - anchor).getDistanceSquared() <= 4f * near * near) continue
            if (bodyShareIn(r, r.widthEm, p.center, p.size, p.angleDeg) >= ASIDE_MIN_SHARE) continue
            val local = ProvinceHitTester(mapOf(r.id to r.rings))
            val byNeighbour = HashMap<Int, List<Pair<LabelPlacement, Box>>>()
            fun available(j: Int, neighbour: LabelPlacement): List<Pair<LabelPlacement, Box>> {
                val nr = neighbour.request ?: return emptyList()
                if (bodyShareIn(nr, nr.widthEm, neighbour.center, neighbour.size, neighbour.angleDeg) < ASIDE_SHARE) return emptyList()
                val radius = near / 2f
                val localNeighbour = ProvinceHitTester(mapOf(nr.id to nr.rings))
                val sizes = listOf(neighbour.size) + smaller(neighbour, nr, base)
                    .filter { (rf, size) ->
                        rf.form == nr.form && size < neighbour.size && size >= neighbour.size * SIZE_STEP - SHARE_SLACK
                    }.map { it.second }
                return sizes.flatMap { size ->
                    val w = halfW(nr, size)
                    val h = halfH(nr, size)
                    around(neighbour.center, listOf(neighbour.angleDeg), w, h, radius, distanceFirst = true)
                        .takeWhile { (xy, _) -> (xy - neighbour.center).getDistanceSquared() <= radius * radius }
                        .map { (xy, a) -> Box(xy, w, h, a) }
                        .filter { b ->
                            clearOfPieces(b) && !names.hits(j, b) && localNeighbour.hit(b.cx, b.cy) != null &&
                                bodyShareIn(nr, nr.widthEm, b.c, size, neighbour.angleDeg) >= ASIDE_SHARE
                        }.map { b -> neighbour.copy(center = b.c, size = size, place = NamePlace.Moved) to b }.toList()
                }
            }
            val hw = halfW(r, p.size)
            val hh = halfH(r, p.size)
            val angles = (-6..6).map { it * 5f }
            var best: Repair? = null
            for ((at, angle) in around(anchor, angles, hw, hh, near, distanceFirst = true)) {
                if ((at - anchor).getDistanceSquared() > 4f * near * near) break
                if (local.hit(at.x, at.y) == null) continue
                val box = Box(at, hw, hh, angle)
                if (!box.inside(mapW, mapH) || !clearDotInk(box, p.size)) continue
                if (bodyShareIn(r, r.widthEm, at, p.size, angle) < ASIDE_MIN_SHARE) continue
                if (!names.hits(i, box)) {
                    take(i, p.copy(center = box.c, angleDeg = angle), box)
                    adjusted[i] = true
                    best = null
                    break
                }
                val j = names.singleOverlap(i, box) ?: continue
                if (seated[j] || adjusted[j]) continue
                val neighbour = out[j]
                val (label, other) = byNeighbour.getOrPut(j) { available(j, neighbour) }
                    .firstOrNull { (_, b) -> !b.overlaps(box) } ?: continue
                val scaleKept = label.size / neighbour.size
                if (scaleKept > (best?.scaleKept ?: 0f)) {
                    best = Repair(j, label, other, box, angle, scaleKept)
                    if (scaleKept == 1f) break
                }
            }
            best?.let { repair ->
                take(repair.neighbour, repair.label, repair.box)
                take(i, p.copy(center = repair.target.c, angleDeg = repair.angle), repair.target)
                adjusted[repair.neighbour] = true
                adjusted[i] = true
            }
        }
        // A busy board can leave a covered name beside a narrow clear gap.
        // Check those gaps after every other name has a place, without displacing any of them.
        if (pieces.any { it.kind == ObstacleKind.Token || it.kind == ObstacleKind.Ring }) {
            val shifts = listOf(Offset.Zero) + (1..3).flatMap { ring ->
                val step = near * ring / 6f
                (-1..1).flatMap { y ->
                    (-1..1).filter { x -> x != 0 || y != 0 }.map { x -> Offset(x * step, y * step) }
                }
            }
            for (i in out.indices) {
                val p = out[i]
                if (p.place != NamePlace.Covered) continue
                val r = p.request ?: continue
                val hw = halfW(r, p.size)
                val hh = halfH(r, p.size)
                val angles = listOf(p.angleDeg, 0f, -15f, 15f, -MAX_TILT, MAX_TILT).distinct()
                val origins = listOf(p.center, placed[i].center).distinct()
                val marker = seatOf[p.id]?.at
                val free = origins.asSequence().flatMap { at ->
                    shifts.asSequence().flatMap { shift -> angles.asSequence().map { a -> Box(at + shift, hw, hh, a) to a } }
                }.firstOrNull { (b, a) ->
                    (marker == null || b.touchesDisc(marker, near)) &&
                        clearOfPieces(b) && !names.hits(i, b) &&
                        insideShare(r, b.c, p.size, a) >= ASIDE_MIN_SHARE &&
                        land.value.ok(r, b.c, p.size, a, onAxis = false)
                }
                if (free != null) {
                    val (b, angle) = free
                    take(i, p.copy(center = b.c, angleDeg = angle, place = NamePlace.Moved), b)
                }
            }
        }
        // Allocate spare space last. Growing during the first pass can displace
        // a neighbour or force it to use a shorter form. Keep the chosen side of
        // a token or dot, and the original gap to that piece.
        for ((i, p) in out.withIndex()) {
            val original = placed[i]
            if (p.form != original.form || p.size != original.size) continue
            val r = p.request ?: continue
            val seat = when (p.place) {
                NamePlace.Seated -> seatOf[p.id]?.takeIf { s ->
                    original.seats.any { it.at == s.at && it.kind == s.kind }
                } ?: continue
                NamePlace.Centre, NamePlace.Moved -> if (p.center == original.center) null else continue
                else -> continue
            }
            for (factor in GROWTH_STEPS) {
                val size = p.size * factor
                val at = if (seat == null) p.center else {
                    val (top, bottom) = seatSpan(seat, reach)
                    seatPivot(seat.at, top, bottom, reach.gap, size, below = p.center.y > seat.at.y)
                }
                val box = if (seat != null) seatBox(r, at, size) else nameBox(r, at, p.angleDeg, size)
                if (!clearOfPieces(box) || names.hits(i, box)) continue
                if (insideShare(r, at, size, p.angleDeg, 0.98f) < 0.98f) continue
                take(i, p.copy(center = at, size = size, beforeGrowth = p), box)
                break
            }
        }
        return out
    }

    /** Moves only names crossed by a stroke or sign. Take the first nearby gap that keeps all the clearances. */
    internal fun clearResultNames(
        placed: List<LabelPlacement>,
        pieces: List<LabelObstacle>,
        model: MapModel,
        fitDp: Float,
        lines: List<ResultNameLine>,
        signs: List<ResultNameLine>,
    ): List<LabelPlacement> {
        if (lines.isEmpty() && signs.isEmpty()) return placed
        val w = model.width.toFloat()
        val h = model.height.toFloat()
        val grid = Grid(w, h, CELL_DP / fitDp)
        val board = Obstacles(pieces, grid, Reach(fitDp)) { -1 }
        val names = Placed(grid, placed.size)
        val land = lazy(LazyThreadSafetyMode.NONE) { Land(placed.mapNotNull { it.request }) }
        val seats = pieces.filter { it.kind != ObstacleKind.Dislodged }.associateBy { it.province }
        val near = NEAR_DP / (fitDp * MAX_LABEL_ZOOM)
        val directions = (-1..1).flatMap { y -> (-1..1).map { x -> Offset(x.toFloat(), y.toFloat()) } }
            .filter { it != Offset.Zero }.map { it / it.getDistance() }
        val shifts = listOf(0.5f, 1.25f, 2f).flatMap { distance -> directions.map { it * distance } }
        // Only try side positions here. The two seats on the vertical axis have fixed gaps.
        val sides by lazy(LazyThreadSafetyMode.NONE) {
            (0 until 16).filter { it % 8 != 4 }.map {
                val angle = it * 22.5f * DEG
                Offset(cos(angle), sin(angle))
            }
        }
        fun ink(b: Box, size: Float): Box {
            val drop = seatDrop(size)
            return Box(Offset(b.cx - b.uy * drop, b.cy + b.ux * drop), b.hw, seatHalfH(size), b.ux, b.uy)
        }
        // Reserve the base sizes first. A larger neighbour must not block
        // the only escape route for a name that an order crosses.
        val base = placed.map { it.beforeGrowth ?: it }
        for ((i, p) in base.withIndex()) {
            p.request?.let { names[i] = listOf(if (it.stayInside) japanBox(it, p.center, p.angleDeg, p.size) else nameBox(it, p.center, p.angleDeg, p.size)) }
        }
        fun clear(b: Box) = lines.none { it.touches(b) } && signs.none { it.touches(b) }
        val adjusted = base.mapIndexed { i, p ->
            val r = p.request ?: return@mapIndexed p
            val box = if (r.stayInside) japanBox(r, p.center, p.angleDeg, p.size) else nameBox(r, p.center, p.angleDeg, p.size)
            val initial = if (r.stayInside) box else ink(box, p.size)
            if (clear(initial)) return@mapIndexed p
            val seat = seats[p.id]
            val candidates = sequence {
                for (shift in shifts) yield(p.center + shift * (initial.hh * 2f))
                // The other standard seat keeps the name on its own piece's axis.
                if (seat != null && p.place == NamePlace.Seated) {
                    val (top, bottom) = seatSpan(seat, board.reach)
                    val below = p.center.y > seat.at.y
                    val current = seatPivot(seat.at, top, bottom, board.reach.gap, p.size, below)
                    if (p.center == current) yield(seatPivot(seat.at, top, bottom, board.reach.gap, p.size, !below))
                }
                // Keep looking around the same piece when both standard seats are blocked.
                val origin = seat?.at ?: p.center
                val radius = max((p.center - origin).getDistance(), initial.hh * 3f)
                for (dir in sides) for (step in 4..8) yield(origin + dir * (radius * (step * 0.25f)))
                // A narrow gap can fall between the standard distances.
                for (distance in listOf(0.875f, 1.625f)) for (dir in directions) {
                    yield(p.center + dir * (distance * initial.hh * 2f))
                }
            }
            for (at in candidates) {
                val b = Box(at + (box.c - p.center), box.hw, box.hh, box.ux, box.uy)
                if (!b.inside(w, h) || (seat != null && !b.touchesDisc(seat.at, near))) continue
                if (names.hits(i, b) || model.provinceAt(at) != p.id) continue
                val text = if (r.stayInside) b else ink(b, p.size)
                if (board.hitsAnyPiece(text) || board.touchesMark(text)) continue
                if (!clear(text)) continue
                val own = if (r.stayInside) belongsInside(r, at, p.size, p.angleDeg)
                    else insideShare(r, at, p.size, p.angleDeg) >= ASIDE_MIN_SHARE &&
                        land.value.ok(r, at, p.size, p.angleDeg, onAxis = false)
                if (!own) continue
                names[i] = listOf(b)
                return@mapIndexed p.copy(center = at)
            }
            p
        }
        // A name that stayed put can keep its larger size if it still fits.
        return adjusted.mapIndexed { i, p ->
            val large = placed[i]
            if (large.beforeGrowth !== p) return@mapIndexed p
            val box = nameBox(requireNotNull(large.request), large.center, large.angleDeg, large.size)
            if (!clear(ink(box, large.size)) || names.hits(i, box)) return@mapIndexed p
            names[i] = listOf(box)
            large
        }
    }

    /**
     * How far, in dp at [MAX_LABEL_ZOOM], the box of a name whose token or dot has no clear seat
     * may stand from the token's or dot's centre ([atRest]): a token with its badge reaches 21 dp
     * from its centre there, so at most about half a token (11 dp) of map lies between the piece
     * and its name, and the name still reads as that piece's. Any side will do, so a long name
     * may stand beside its token.
     */
    const val NEAR_DP = 32f

    /** How many times seat places were worked out ([seatPlaces]): once per seat in a layout, never on a board. */
    internal var seatsWorkedOut = 0

    /**
     * The forms and sizes a name may take on a board, best first: its own form at its size, its
     * own form at the smallest size ([LabelPlacement.floor]), its short form
     * ([LabelPlacement.spare]) at the smallest size. Each as the request in that form, and the size.
     */
    private fun variants(p: LabelPlacement, r: LabelRequest): List<Pair<LabelRequest, Float>> {
        val own = r.withForm(p.form)
        val out = ArrayList<Pair<LabelRequest, Float>>(3)
        out += own to p.size
        if (p.floor < p.size) out += own to p.floor
        if (p.spare >= 0 && p.spare != p.form) out += r.withForm(p.spare) to p.floor
        return out
    }

    /**
     * The sizes under the smallest a name in large text ([LabelPlacement.floor] above [base], the
     * smallest size at text 100 %) may still take on a board where it has no place in [variants]:
     * steps of [SIZE_STEP] down to [base], each in its own form, then its short form. Empty at
     * text 100 %. The sprites are drawn smaller than they are baked: no new sprite.
     */
    private fun smaller(p: LabelPlacement, r: LabelRequest, base: Float): List<Pair<LabelRequest, Float>> {
        if (!(base < p.floor * 0.999f)) return emptyList()
        val sizes = ArrayList<Float>()
        var s = p.floor * SIZE_STEP
        while (s > base * 1.001f) {
            sizes += s
            s *= SIZE_STEP
        }
        sizes += base
        val own = r.withForm(p.form)
        val spare = if (p.spare >= 0 && p.spare != p.form) r.withForm(p.spare) else null
        return sizes.flatMap { listOfNotNull(own to it, spare?.let { f -> f to it }) }
    }

    /**
     * The land provinces of a layout with their bounds: no name may lie mostly in another land
     * province than its own ([ok]). The sea may hold it: a fleet on the coast holds its name there.
     */
    internal class Land(requests: List<LabelRequest>) {
        private val land = requests.filter { !it.sea }
        private val bounds = FloatArray(4 * land.size).also { b ->
            land.forEachIndexed { k, r ->
                var x0 = Float.MAX_VALUE
                var y0 = Float.MAX_VALUE
                var x1 = -Float.MAX_VALUE
                var y1 = -Float.MAX_VALUE
                for (ring in r.rings) {
                    var j = 0
                    while (j + 1 < ring.size) {
                        x0 = min(x0, ring[j].toFloat())
                        x1 = max(x1, ring[j].toFloat())
                        y0 = min(y0, ring[j + 1].toFloat())
                        y1 = max(y1, ring[j + 1].toFloat())
                        j += 2
                    }
                }
                b[4 * k] = x0
                b[4 * k + 1] = y0
                b[4 * k + 2] = x1
                b[4 * k + 3] = y1
            }
        }

        /**
         * Whether [r]'s name at [size] at [at] turned by [angleDeg] reads as its province's, by the
         * body of its letters ([bodyShareIn]): at least [ASIDE_SHARE] of it inside its province,
         * or no more than [ASIDE_SHARE] inside all other land provinces together and, unless it
         * sits on its piece's axis ([onAxis]: a fleet on the coast holds its name over the sea),
         * at least [ASIDE_MIN_SHARE] inside its own.
         */
        fun ok(r: LabelRequest, at: Offset, size: Float, angleDeg: Float, onAxis: Boolean): Boolean {
            val own = bodyShareIn(r, r.widthEm, at, size, angleDeg)
            if (own >= ASIDE_SHARE) return true
            if (!onAxis && own < ASIDE_MIN_SHARE) return false
            val reach = r.widthEm * size / 2f + CAP_EM * size
            var other = 0f
            for (k in land.indices) {
                val o = land[k]
                if (o.id == r.id) continue
                if (at.x + reach < bounds[4 * k] || at.x - reach > bounds[4 * k + 2] || at.y + reach < bounds[4 * k + 1] || at.y - reach > bounds[4 * k + 3]) continue
                other += bodyShareIn(o, r.widthEm, at, size, angleDeg)
                if (other > ASIDE_SHARE) return false
            }
            return true
        }
    }

    /**
     * The top and the bottom, in map pixels, of the piece [seat] at [CLEAR_ZOOM]: a unit's token
     * with its mark (and its badge on a centre, [PieceReach]), or an empty centre's dot.
     */
    private fun seatSpan(seat: LabelObstacle, reach: Reach): Pair<Float, Float> {
        if (seat.kind == ObstacleKind.Mark) return (seat.at.y - reach.mark) to (seat.at.y + reach.mark)
        val p = PieceReach.of(seat.kind == ObstacleKind.Ring)
        return (seat.at.y - p.up * reach.big) to (seat.at.y + p.down * reach.big)
    }

    /**
     * The places of [p]'s name ([r] its request) centred on [seat], best first ([atRest]), each
     * with its tight box ([seatBox]): those on the map that read as the province's ([Land]).
     * The layout works them out once per seat ([LabelPlacement.seats]); a board works out only a
     * seat the layout did not foresee.
     */
    private fun seatPlaces(p: LabelPlacement, r: LabelRequest, seat: LabelObstacle, reach: Reach, land: Lazy<Land>, mapW: Float, mapH: Float): List<Pair<LabelPlacement, Box>> {
        seatsWorkedOut++
        return seatPlaces(p, variants(p, r), seat, reach, land, mapW, mapH)
    }

    /** [seatPlaces] of [p]'s name in the forms and sizes of [forms] ([variants]). */
    private fun seatPlaces(p: LabelPlacement, forms: List<Pair<LabelRequest, Float>>, seat: LabelObstacle, reach: Reach, land: Lazy<Land>, mapW: Float, mapH: Float): List<Pair<LabelPlacement, Box>> {
        val (top, bottom) = seatSpan(seat, reach)
        class Place(val placement: LabelPlacement, val box: Box, val share: Float, val below: Boolean, val k: Int)
        val inside = ArrayList<Place>()
        val coast = ArrayList<Place>()
        forms.forEachIndexed { k, (rf, s) ->
            for (below in listOf(true, false)) {
                val at = seatPivot(seat.at, top, bottom, reach.gap, s, below)
                val box = seatBox(rf, at, s)
                if (!box.inside(mapW, mapH)) continue
                val share = bodyShareIn(rf, rf.widthEm, at, s, 0f)
                val place = Place(LabelPlacement(p.id, at, 0f, s, NamePlace.Seated, request = rf, form = rf.form, spare = p.spare, floor = p.floor), box, share, below, k)
                if (share >= ASIDE_SHARE) inside += place else if (land.value.ok(rf, at, s, 0f, onAxis = true)) coast += place
            }
        }
        // Keep the form and size order. Within each, prefer a fully contained name to a hanging
        // one, then prefer below. Over the sea, put the most inside first.
        inside.sortWith(compareBy<Place>({ it.k }, { it.share < 1f }, { !it.below }))
        coast.sortWith(compareBy<Place>({ -it.share }, { !it.below }, { it.k }))
        return (inside + coast).map { it.placement to it.box }
    }

    /**
     * [placed] with each name's smallest size ([LabelPlacement.floor]), short form
     * ([LabelPlacement.spare]) and seated places ([LabelPlacement.seats]). The short form is the
     * shortest form of a name that has shorter ones, kept only where a board may crowd the name
     * ([mayBeCrowded]): its sprite costs pixels.
     */
    private fun withSpares(placed: List<LabelPlacement>, ctx: Ctx): List<LabelPlacement> {
        if (placed.isNotEmpty() && placed.all { it.request?.stayInside == true }) return prepareInteriorNames(placed, ctx)
        val all = placed.map { p ->
            val r = p.request
            val spare = if (r != null && r.form < r.shorter.size) r.shorter.size else -1
            withSeats(p.copy(floor = ctx.floor, spare = spare), ctx)
        }
        // The boxes of every name in its own form at the places a board may seat it.
        val grid = Grid(ctx.mapW, ctx.mapH, CELL_DP / ctx.fitDp)
        val seated = Placed(grid, all.size)
        all.forEachIndexed { i, p -> seated[i] = p.seats.flatMap { s -> s.places.filter { it.first.form == p.form }.map { it.second } } }
        return all.mapIndexed { i, p -> if (p.spare < 0 || mayBeCrowded(i, p, ctx, seated)) p else withSeats(p.copy(spare = -1), ctx) }
    }

    /**
     * Whether a board may leave [p]'s name (the [i]-th) in its own form no clear place: at one of
     * its seats every place in its own form meets a piece another province may hold, or its
     * place in the layout ([p] itself) meets a place another name may be seated at ([seated]).
     */
    private fun mayBeCrowded(i: Int, p: LabelPlacement, ctx: Ctx, seated: Placed): Boolean {
        val r = p.request ?: return false
        val pieces = ctx.obstacles
        val seatCrowded = p.seats.any { s ->
            s.places.none { (q, b) -> q.form == p.form && !pieces.hitsPiece(i, b) && !pieces.touchesMark(b) }
        }
        if (seatCrowded) return true
        val box = if (p.place == NamePlace.NoRoom) Box(p.center, p.halfW, p.halfH, p.angleDeg) else nameBox(r, p.center, p.angleDeg, p.size)
        return seated.hits(i, box)
    }

    /** [p] with its places centred on each of its unit anchors and its dot ([LabelPlacement.seats]). */
    private fun withSeats(p: LabelPlacement, ctx: Ctx): LabelPlacement {
        val r = p.request ?: return p
        val seats = r.ownUnits.map { LabelObstacle(it, r.id, if (r.ring) ObstacleKind.Ring else ObstacleKind.Token) } +
            listOfNotNull(r.dot?.let { LabelObstacle(it, r.id, ObstacleKind.Mark) })
        return p.copy(seats = seats.map { SeatPlaces(it.at, it.kind, seatPlaces(p, r, it, ctx.reach, ctx.land, ctx.mapW, ctx.mapH)) })
    }

    /**
     * The places near [centre] a name may move to: points of a grid in the name's own frame, up to
     * [ALONG_REACH] of the chord [along] either side along the name and [ACROSS_REACH] of the chord
     * [across] either side across it, nearest the centre first.
     */
    private fun spots(centre: Offset, angleDeg: Float, along: Float, across: Float): List<Offset> {
        val du = along * ALONG_REACH / ALONG_STEPS
        val dv = across * ACROSS_REACH / ACROSS_STEPS
        val offsets = Offsets()
        for (j in -ALONG_STEPS..ALONG_STEPS) for (k in -ACROSS_STEPS..ACROSS_STEPS) {
            if (j != 0 || k != 0) offsets.add(j * du, k * dv)
        }
        return framed(centre, angleDeg, offsets)
    }

    /**
     * The places of a name that finds none near its centre: a grid over the whole province in the
     * name's frame, steps of [WIDE_STEP_EM] of the smallest size [floor] (coarser on a province that
     * would need more than [WIDE_MAX] of them), outside the rectangle [nearU] × [nearV] (half sizes
     * along and across the name) that [spots] already covers, nearest the centre first. Points
     * outside the province fail [fits] at the smallest size once and are not looked at again.
     */
    private fun wideSpots(r: LabelRequest, centre: Offset?, angleDeg: Float, floor: Float, nearU: Float, nearV: Float): List<Offset> {
        if (centre == null) return emptyList()
        val a = angleDeg * DEG
        val ux = cos(a)
        val uy = sin(a)
        var u0 = Float.MAX_VALUE
        var u1 = -Float.MAX_VALUE
        var v0 = Float.MAX_VALUE
        var v1 = -Float.MAX_VALUE
        for (ring in r.rings) for (k in 0 until ring.size / 2) {
            val dx = ring[2 * k] - centre.x
            val dy = ring[2 * k + 1] - centre.y
            val u = dx * ux + dy * uy
            val v = -dx * uy + dy * ux
            u0 = min(u0, u); u1 = max(u1, u); v0 = min(v0, v); v1 = max(v1, v)
        }
        if (u1 <= u0 || v1 <= v0) return emptyList()
        val step = max(WIDE_STEP_EM * floor, kotlin.math.sqrt((u1 - u0) * (v1 - v0) / WIDE_MAX))
        // [insideShare] can reach [FIT_SHARE] only where every row lies across the outline's bounds
        // and the bounds leave enough of each row: other points are dropped without a test. A
        // larger size only narrows this, so the floor's bounds hold for every size.
        val hw = r.widthEm * floor / 2f + HALO_EM / 2f * floor
        val top = -(INK_UP_EM + HALO_EM / 2f) * floor
        val bottom = (INK_DOWN_EM + HALO_EM / 2f) * floor
        val rowLo = top + (bottom - top) * 0.5f / INSIDE_ROWS
        val rowHi = top + (bottom - top) * (INSIDE_ROWS - 0.5f) / INSIDE_ROWS
        val offsets = Offsets()
        var u = -kotlin.math.floor(-u0 / step) * step
        while (u <= u1) {
            val rowShare = (min(u1, u + hw) - max(u0, u - hw)) / (2f * hw)
            var v = -kotlin.math.floor(-v0 / step) * step
            while (v <= v1) {
                val inBounds = rowShare >= FIT_SHARE && v + rowLo >= v0 && v + rowHi <= v1
                if (inBounds && (abs(u) > nearU || abs(v) > nearV)) offsets.add(u, v)
                v += step
            }
            u += step
        }
        return framed(centre, angleDeg, offsets)
    }

    /** Offsets along and across a name, kept in primitive arrays. */
    private class Offsets {
        var u = FloatArray(64)
        var v = FloatArray(64)
        var size = 0

        fun add(du: Float, dv: Float) {
            if (size == u.size) {
                u = u.copyOf(2 * size)
                v = v.copyOf(2 * size)
            }
            u[size] = du
            v[size++] = dv
        }
    }

    /** [offsets] (along, across the name) from [centre] as map points, nearest first (stable). */
    private fun framed(centre: Offset, angleDeg: Float, offsets: Offsets): List<Offset> {
        val a = angleDeg * DEG
        val ux = cos(a)
        val uy = sin(a)
        val n = offsets.size
        val u = offsets.u
        val v = offsets.v
        // Distance in the high bits, index in the low: one sort of longs orders by distance, then index.
        val keys = LongArray(n) { (hypot(u[it], v[it]).toRawBits().toLong() shl 32) or it.toLong() }
        keys.sort()
        return List(n) {
            val i = (keys[it] and 0xffffffffL).toInt()
            Offset(centre.x + u[i] * ux - v[i] * uy, centre.y + u[i] * uy + v[i] * ux)
        }
    }

    private const val ALONG_REACH = 0.3f
    private const val ALONG_STEPS = 2
    private const val ACROSS_REACH = 0.7f
    private const val ACROSS_STEPS = 6
    private const val WIDE_STEP_EM = 0.4f
    private const val WIDE_MAX = 200f
    private const val PROMOTIONS = 3

    /**
     * The largest name of [p] that fits at one of the places [spots] (nearest the centre first)
     * and is clear of the names [placed] so far (but the [soft] ones), or null. With [marks] it
     * may touch a supply-centre marker.
     */
    private fun search(r: LabelRequest, self: Int, p: Prep, spots: Spots, placed: Placed, soft: BooleanArray?, marks: Boolean, ctx: Ctx): LabelPlacement? {
        val at = spots.at
        val floorAt = p.sizes.lastIndex
        val worst = if (marks) MARKED else GOOD
        // A larger name at a place covers the smallest one's box: where the smallest does not fit
        // or meets a placed name, no size does.
        // Per place, worked out when first reached in this search: 1 free at the smallest size, 2 not.
        spots.free.fill(0)
        fun tryAt(si: Int, ci: Int): LabelPlacement? {
            if (spots.free[ci] == 0.toByte()) {
                if (spots.floor[ci] == UNKNOWN) spots.floor[ci] = fits(r, self, p, spots, floorAt, ci, ctx)
                val ok = spots.floor[ci] <= worst && !placed.hits(self, nameBox(r, at[ci], p.angle, p.sizes[floorAt]), soft)
                spots.free[ci] = if (ok) 1 else 2
            }
            if (spots.free[ci] != 1.toByte()) return null
            val k = si * at.size + ci
            if (spots.state[k] != UNKNOWN && spots.state[k] > worst) return null
            if (si != floorAt && placed.hits(self, nameBox(r, at[ci], p.angle, p.sizes[si]), soft)) return null
            if (fits(r, self, p, spots, si, ci, ctx) > worst) return null
            val boxes = spots.boxes[k]!!
            if (boxes.any { placed.hits(self, it, soft) }) return null
            placed[self] = boxes
            val where = if (spots === p.centre) NamePlace.Centre else NamePlace.Moved
            return LabelPlacement(r.id, at[ci], p.angle, p.sizes[si], where, request = r, form = r.form)
        }
        for (si in p.sizes.indices) for (ci in at.indices) tryAt(si, ci)?.let { return it }
        return null
    }

    /**
     * Whether size [si] of [p] at place [ci] of [spots] fits: [GOOD] when it fits its province
     * ([FIT_SHARE]), stays on the map and clears the tokens and markers, [MARKED] when it touches
     * a marker only, else [BAD]. Caches the answer and the name's boxes.
     */
    private fun fits(r: LabelRequest, self: Int, p: Prep, spots: Spots, si: Int, ci: Int, ctx: Ctx): Byte {
        val k = si * spots.at.size + ci
        if (spots.state[k] != UNKNOWN) return spots.state[k]
        val at = spots.at[ci]
        val s = p.sizes[si]
        val name = nameBox(r, at, p.angle, s)
        // The cheap tests first: a name whose pivot is outside its province does not count as
        // standing in it; then its own box against the map edges and the other tokens.
        if (r.along(p.angle).chord(at) <= 0f || !name.inside(ctx.mapW, ctx.mapH) || ctx.obstacles.hitsPiece(self, name) ||
            (if (spots === p.centre) p.centreShare[si] else insideShare(r, at, s, p.angle, FIT_SHARE)) < FIT_SHARE
        ) {
            spots.state[k] = BAD
            return BAD
        }
        val boxes = listOf(name)
        val state = clearOfMap(self, boxes, ctx.obstacles, ctx.mapW, ctx.mapH)
        spots.state[k] = state
        if (state == MARKED) spots.marked = true
        if (state != BAD) spots.boxes[k] = boxes
        return state
    }

    // Ordered: a search that takes MARKED takes GOOD too.
    private const val UNKNOWN: Byte = 0
    private const val GOOD: Byte = 1
    private const val MARKED: Byte = 2
    private const val BAD: Byte = 3

    /** Side of the cells the placed names and the obstacles are bucketed in, in dp at zoom 1. */
    private const val CELL_DP = 16f
    /**
     * The names placed so far, also bucketed by map cell, so a test looks only at the names near a
     * box. A name placed again replaces its boxes: the old ones stay in their cells but no longer count.
     */
    internal class Placed(private val grid: Grid, names: Int) {
        private class Entry(val id: Int, val box: Box) {
            var live = true
        }

        private val byId = arrayOfNulls<List<Entry>>(names)
        private val cells = arrayOfNulls<ArrayList<Entry>>(grid.size)

        /** Places the name of province [id] (an index, as in [place]). */
        operator fun set(id: Int, boxes: List<Box>) {
            byId[id]?.forEach { it.live = false }
            val mine = ArrayList<Entry>(boxes.size)
            for (b in boxes) {
                val e = Entry(id, b)
                mine += e
                for (j in grid.row(b.cy - b.ey)..grid.row(b.cy + b.ey)) {
                    for (i in grid.col(b.cx - b.ex)..grid.col(b.cx + b.ex)) {
                        val k = j * grid.cols + i
                        (cells[k] ?: ArrayList<Entry>().also { cells[k] = it }).add(e)
                    }
                }
            }
            byId[id] = mine
        }

        /** The only name in [b]'s way. Null if none or if moving one name cannot free the box. */
        fun singleOverlap(self: Int, b: Box): Int? {
            var only: Int? = null
            for (j in grid.row(b.cy - b.ey)..grid.row(b.cy + b.ey)) {
                for (i in grid.col(b.cx - b.ex)..grid.col(b.cx + b.ex)) {
                    val list = cells[j * grid.cols + i] ?: continue
                    for (e in list) if (e.live && e.id != self && e.box.overlaps(b)) {
                        if (only != null && only != e.id) return null
                        only = e.id
                    }
                }
            }
            return only
        }

        /** Whether [b] overlaps a box of a placed name other than [self] and not one of [skip]. */
        fun hits(self: Int, b: Box, skip: BooleanArray? = null): Boolean {
            for (j in grid.row(b.cy - b.ey)..grid.row(b.cy + b.ey)) {
                for (i in grid.col(b.cx - b.ex)..grid.col(b.cx + b.ex)) {
                    val list = cells[j * grid.cols + i] ?: continue
                    for (k in list.indices) {
                        val e = list[k]
                        if (e.live && e.id != self && (skip == null || !skip[e.id]) && e.box.overlaps(b)) return true
                    }
                }
            }
            return false
        }
    }

    /** Cells over the map; places past an edge fall in the edge cells. */
    internal class Grid(mapW: Float, mapH: Float, private val cell: Float) {
        val cols = max(1, ceil(mapW / cell).toInt())
        val rows = max(1, ceil(mapH / cell).toInt())
        val size = cols * rows

        fun col(x: Float): Int = (x / cell).toInt().coerceIn(0, cols - 1)

        fun row(y: Float): Int = (y / cell).toInt().coerceIn(0, rows - 1)
    }

    /**
     * Half sizes of the pieces in map pixels from [CLEAR_ZOOM] to [MAX_LABEL_ZOOM] (the names
     * show from [FADE_FROM], inside this band), from [PieceSizes]: the largest, at [CLEAR_ZOOM],
     * except where a dislodged disc moves, which [Obstacles] covers whole.
     */
    internal class Reach(fitDp: Float, fromZoom: Float = CLEAR_ZOOM, toZoom: Float = MAX_LABEL_ZOOM) {
        /** A token's width at [CLEAR_ZOOM]; [PieceReach] scales by it. */
        val big = tokenMap(fromZoom, fitDp)
        val small = tokenMap(toZoom, fitDp)

        /** The farthest a unit's piece with its badge reaches from its anchor ([PieceReach.OnCentre]). */
        val ring = PieceReach.OnCentre.let { maxOf(it.left, it.right, it.up, it.down) } * big

        /** A dislodged disc's centre lies [discNear] to [discFar] from its anchor: it follows the token size. */
        val discNear = PieceSizes.DISLODGED_SHIFT * small
        val discFar = PieceSizes.DISLODGED_SHIFT * big

        /** The disc's radius with the outer half of its ink edge. */
        val disc = (PieceSizes.DISLODGED_RADIUS + PieceSizes.DISLODGED_STROKE / 2f) * big
        val mark = dotMap(fromZoom, fitDp)

        /** The gap between a seated name and its token or dot ([SEAT_GAP_DP]). */
        val gap = SEAT_GAP_DP / (fitDp * fromZoom)
    }

    /** The unit pieces and supply-centre markers bucketed by the cell of their anchor. */
    internal class Obstacles(all: List<LabelObstacle>, private val grid: Grid, val reach: Reach, owner: (String) -> Int) {
        /** A piece as an unturned box around ([cx], [cy]) of half sizes [hx] × [hy]; a marker at its centre. */
        private class Ob(val owner: Int, val kind: ObstacleKind, val cx: Float, val cy: Float, val hx: Float, val hy: Float)

        private val cells = arrayOfNulls<ArrayList<Ob>>(grid.size)

        /**
         * The farthest a piece ([pieceFar]) or a marker ([markFar]) of this set reaches from its
         * anchor, which buckets it: a test looks only as far round a box. A layout has no
         * dislodged discs, which reach farthest.
         */
        private var pieceFar = 0f
        private var markFar = 0f

        init {
            for (o in all) {
                val ob = when (o.kind) {
                    ObstacleKind.Token, ObstacleKind.Ring -> {
                        // The token, its colour-blind mark at the top right and, on a centre, its badge at the bottom left.
                        val p = PieceReach.of(o.kind == ObstacleKind.Ring)
                        val t = reach.big
                        Ob(owner(o.province), o.kind, o.at.x + (p.right - p.left) / 2f * t, o.at.y + (p.down - p.up) / 2f * t, (p.left + p.right) / 2f * t, (p.up + p.down) / 2f * t)
                    }
                    ObstacleKind.Mark -> Ob(owner(o.province), o.kind, o.at.x, o.at.y, reach.mark, reach.mark)
                    ObstacleKind.Dislodged -> {
                        // The disc slides along its direction as the token shrinks: one box over the whole slide.
                        val d = o.direction
                        val mid = (reach.discNear + reach.discFar) / 2f
                        val half = (reach.discFar - reach.discNear) / 2f
                        Ob(owner(o.province), o.kind, o.at.x + d.x * mid, o.at.y + d.y * mid, abs(d.x) * half + reach.disc, abs(d.y) * half + reach.disc)
                    }
                }
                val k = grid.row(o.at.y) * grid.cols + grid.col(o.at.x)
                (cells[k] ?: ArrayList<Ob>().also { cells[k] = it }).add(ob)
                val far = max(abs(ob.cx - o.at.x) + ob.hx, abs(ob.cy - o.at.y) + ob.hy) + FAR_MARGIN
                // A piece at no real place must not make every other piece unseen.
                if (far.isFinite()) {
                    if (o.kind == ObstacleKind.Mark) markFar = max(markFar, far) else pieceFar = max(pieceFar, far)
                }
            }
        }

        private inline fun any(b: Box, r: Float, test: (Ob) -> Boolean): Boolean {
            for (j in grid.row(b.cy - b.ey - r)..grid.row(b.cy + b.ey + r)) {
                for (i in grid.col(b.cx - b.ex - r)..grid.col(b.cx + b.ex + r)) {
                    val list = cells[j * grid.cols + i] ?: continue
                    for (k in list.indices) if (test(list[k])) return true
                }
            }
            return false
        }

        /**
         * Whether a token (with its mark and badge) of a province other than [self], or any
         * dislodged disc, touches [b]. A name stands in its province only while no unit is there
         * ([atRest] centres it on the unit's token otherwise); a dislodged disc may stand over the
         * own province's name like any other.
         */
        fun hitsPiece(self: Int, b: Box): Boolean = any(b, pieceFar) { o ->
            when (o.kind) {
                ObstacleKind.Token, ObstacleKind.Ring -> o.owner != self && b.overlapsRect(o.cx, o.cy, o.hx, o.hy)
                ObstacleKind.Dislodged -> b.overlapsRect(o.cx, o.cy, o.hx, o.hy)
                ObstacleKind.Mark -> false
            }
        }

        /** Whether any token, its mark or badge, or any dislodged disc touches [b]. */
        fun hitsAnyPiece(b: Box): Boolean = hitsPiece(Int.MIN_VALUE, b)

        /** Whether a supply-centre marker touches [b]. */
        fun touchesMark(b: Box): Boolean = any(b, markFar) { o -> o.kind == ObstacleKind.Mark && b.touchesDisc(Offset(o.cx, o.cy), o.hx) }
    }

    /** Rounding room of [Obstacles]' reach, in map pixels. */
    private const val FAR_MARGIN = 0.5f

    /**
     * [GOOD] when every one of [boxes] lies on the map and clear of the pieces and markers;
     * [MARKED] when one touches a marker but none leaves the map or touches a piece; else [BAD].
     */
    private fun clearOfMap(self: Int, boxes: List<Box>, obstacles: Obstacles, mapW: Float, mapH: Float): Byte {
        for (b in boxes) if (!b.inside(mapW, mapH)) return BAD
        var state = GOOD
        for (b in boxes) {
            if (obstacles.hitsPiece(self, b)) return BAD
            if (state == GOOD && obstacles.touchesMark(b)) state = MARKED
        }
        return state
    }

    private fun halfW(r: LabelRequest, size: Float) = r.widthEm * size / 2f + (HALO_EM / 2f + PAD_EM + SIDE_INK_EM) * size

    /**
     * How far a glyph's ink may reach past the ends of the advance, in em: EB Garamond's J hooks
     * 0.08 em left of it, a final f 0.1 em right; the halo and [PAD_EM] cover all but this.
     */
    private const val SIDE_INK_EM = 0.05f

    /** Half the height of a name's box: its ink below the pivot, the deeper half ([INK_DOWN_EM]), and the halo. */
    private fun halfH(r: LabelRequest, size: Float) = INK_DOWN_EM * size + (HALO_EM / 2f + PAD_EM) * size

    /** The box of a name of [size] at [at] turned by [angleDeg], no token band. */
    private fun nameBox(r: LabelRequest, at: Offset, angleDeg: Float, size: Float) = Box(at, halfW(r, size), halfH(r, size), angleDeg)

    /** Half the height of a level name's tight box ([seatBox]): its ink above and below the pivot and the halo; [SEAT_GAP_DP] keeps the space. */
    private fun seatHalfH(size: Float) = ((INK_UP_EM + INK_DOWN_EM) / 2f + HALO_EM / 2f) * size

    /** How far below the pivot the centre of a level name's tight box lies: the ink reaches further down than up. */
    private fun seatDrop(size: Float) = (INK_DOWN_EM - INK_UP_EM) / 2f * size

    /** The tight box of [r]'s level name of [size] with its pivot at [at]: the box of a name centred on a token or dot. */
    internal fun seatBox(r: LabelRequest, at: Offset, size: Float) = Box(Offset(at.x, at.y + seatDrop(size)), halfW(r, size), seatHalfH(size), 1f, 0f)

    /**
     * The pivot of a level name of [size] centred on [seat]'s axis, just below it ([below]) or
     * just above: its tight box ([seatBox]) [gap] map pixels from the seat's bottom [bottom] or
     * top [top].
     */
    internal fun seatPivot(seat: Offset, top: Float, bottom: Float, gap: Float, size: Float, below: Boolean): Offset {
        val h = seatHalfH(size)
        val boxCentre = if (below) bottom + gap + h else top - gap - h
        return Offset(seat.x, boxCentre - seatDrop(size))
    }

    /** Length of the chord of [rings] through [p] at [angleDeg] (even-odd); 0 when [p] is outside. */
    fun chord(rings: List<IntArray>, p: Offset, angleDeg: Float): Float {
        val (lo, hi) = chordEnds(rings, p, angleDeg) ?: return 0f
        return hi - lo
    }
    /** Signed distances from [p] along [angleDeg] to the polygon edges around it, or null outside. */
    private fun chordEnds(rings: List<IntArray>, p: Offset, angleDeg: Float): Pair<Float, Float>? {
        val a = angleDeg * DEG
        val c = cos(a)
        val s = sin(a)
        var lo = Float.NEGATIVE_INFINITY
        var hi = Float.POSITIVE_INFINITY
        var crossings = 0
        for (ring in rings) {
            val n = ring.size / 2
            for (k in 0 until n) {
                val ax = ring[2 * k] - p.x
                val ay = ring[2 * k + 1] - p.y
                val bx = ring[(2 * k + 2) % ring.size] - p.x
                val by = ring[(2 * k + 3) % ring.size] - p.y
                // Coordinates in the frame of the line: u along it, v across it.
                val av = -ax * s + ay * c
                val bv = -bx * s + by * c
                if ((av > 0f) == (bv > 0f)) continue
                val au = ax * c + ay * s
                val bu = bx * c + by * s
                val u = au + (bu - au) * av / (av - bv)
                if (u > 0f) {
                    crossings++
                    if (u < hi) hi = u
                } else if (u > lo) {
                    lo = u
                }
            }
        }
        if (crossings % 2 == 0 || lo == Float.NEGATIVE_INFINITY || hi == Float.POSITIVE_INFINITY) return null
        return lo to hi
    }

    /**
     * The edges of [rings] bucketed by band across [angleDeg], for chords along that angle: a chord
     * meets only the edges of its own band. The test per edge is [chordEnds]'s, so results match it.
     */
    internal class AlongEdges(private val rings: List<IntArray>, angleDeg: Float) {
        private val c: Float
        private val s: Float
        private val v0: Float
        private val band: Float
        private val ringOf: Array<IntArray>
        private val edgeOf: Array<IntArray>

        /** Per band, the least and the most coordinate along the angle of its edges' end points. */
        private val uLo: FloatArray
        private val uHi: FloatArray

        init {
            val a = angleDeg * DEG
            c = cos(a)
            s = sin(a)
            var lo = Float.POSITIVE_INFINITY
            var hi = Float.NEGATIVE_INFINITY
            for (ring in rings) for (k in 0 until ring.size / 2) {
                val v = -ring[2 * k] * s + ring[2 * k + 1] * c
                lo = min(lo, v)
                hi = max(hi, v)
            }
            val bands = if (lo > hi) 1 else max(1, min(64, rings.sumOf { it.size / 2 } / 8))
            v0 = if (lo > hi) 0f else lo - EDGE_MARGIN
            band = if (lo > hi) 1f else max(1e-3f, (hi - lo + 2f * EDGE_MARGIN) / bands)
            // Two sweeps over the edges, counting then filling, so no list boxes an index.
            val count = IntArray(bands)
            forEachEdgeBand(bands, false) { bi, _, _, _, _ -> count[bi]++ }
            val rs = Array(bands) { IntArray(count[it]) }
            val es = Array(bands) { IntArray(count[it]) }
            val ulo = FloatArray(bands) { Float.POSITIVE_INFINITY }
            val uhi = FloatArray(bands) { Float.NEGATIVE_INFINITY }
            count.fill(0)
            forEachEdgeBand(bands, true) { bi, ri, k, uMin, uMax ->
                rs[bi][count[bi]] = ri
                es[bi][count[bi]++] = k
                ulo[bi] = min(ulo[bi], uMin)
                uhi[bi] = max(uhi[bi], uMax)
            }
            ringOf = rs
            edgeOf = es
            uLo = ulo
            uHi = uhi
        }

        /** [f] for every band an edge may cross, with the edge's least and most coordinate along the angle when [alongToo]. */
        private inline fun forEachEdgeBand(bands: Int, alongToo: Boolean, f: (band: Int, ring: Int, edge: Int, uMin: Float, uMax: Float) -> Unit) {
            for (ri in rings.indices) {
                val ring = rings[ri]
                for (k in 0 until ring.size / 2) {
                    val ax = ring[2 * k]
                    val ay = ring[2 * k + 1]
                    val bx = ring[(2 * k + 2) % ring.size]
                    val by = ring[(2 * k + 3) % ring.size]
                    val va = -ax * s + ay * c
                    val vb = -bx * s + by * c
                    val ua = if (alongToo) ax * c + ay * s else 0f
                    val ub = if (alongToo) bx * c + by * s else 0f
                    for (bi in bandOf(min(va, vb) - EDGE_MARGIN, bands)..bandOf(max(va, vb) + EDGE_MARGIN, bands)) f(bi, ri, k, min(ua, ub), max(ua, ub))
                }
            }
        }

        private fun bandOf(v: Float, bands: Int): Int = ((v - v0) / band).toInt().coerceIn(0, bands - 1)

        /** [chordEnds] along the angle through [p]. */
        fun ends(p: Offset): Pair<Float, Float>? = withEnds(p, null) { lo, hi -> lo to hi }

        /** [chord] along the angle through [p]. */
        fun chord(p: Offset): Float = withEnds(p, 0f) { lo, hi -> hi - lo }

        private var crossings = FloatArray(16)

        /**
         * At least [insideLength] of the same segment: the part of it over its band's edges, as
         * spans inside the outline lie between crossings, and crossings lie on the edges.
         */
        fun most(p: Offset, u0: Float, u1: Float): Float {
            val vp = -p.x * s + p.y * c
            if (vp < v0 || vp > v0 + band * ringOf.size) return 0f
            val bi = bandOf(vp, ringOf.size)
            val pu = p.x * c + p.y * s
            return max(0f, min(u1, uHi[bi] + BAND_U_MARGIN - pu) - max(u0, uLo[bi] - BAND_U_MARGIN - pu))
        }

        /**
         * How much of the segment from [u0] to [u1] along the angle (measured from [p]) lies
         * inside the outline (even-odd): the line's crossings sorted pair up into inside spans.
         * Only the crossings inside the segment are sorted; those before and after it are only
         * counted, since a span there adds nothing and the count before tells whether the
         * segment starts inside. The spans and their sum are those of sorting them all. A
         * segment wholly before or after its band's edges has every crossing on one side: 0.
         */
        fun insideLength(p: Offset, u0: Float, u1: Float): Float {
            // An empty or reversed segment: no span fits in it.
            if (!(u1 > u0)) return 0f
            val vp = -p.x * s + p.y * c
            if (vp < v0 || vp > v0 + band * ringOf.size) return 0f
            val bi = bandOf(vp, ringOf.size)
            val pu = p.x * c + p.y * s
            if (pu + u1 < uLo[bi] - BAND_U_MARGIN || pu + u0 > uHi[bi] + BAND_U_MARGIN) return 0f
            val ringIds = ringOf[bi]
            val edges = edgeOf[bi]
            if (crossings.size < edges.size) crossings = FloatArray(edges.size)
            var before = 0
            var after = 0
            var m = 0
            for (e in edges.indices) {
                val ring = rings[ringIds[e]]
                val k = edges[e]
                val ax = ring[2 * k] - p.x
                val ay = ring[2 * k + 1] - p.y
                val bx = ring[(2 * k + 2) % ring.size] - p.x
                val by = ring[(2 * k + 3) % ring.size] - p.y
                val av = -ax * s + ay * c
                val bv = -bx * s + by * c
                if ((av > 0f) == (bv > 0f)) continue
                val au = ax * c + ay * s
                val bu = bx * c + by * s
                val x = au + (bu - au) * av / (av - bv)
                if (x <= u0) before++ else if (x >= u1) after++ else crossings[m++] = x
            }
            sortFew(crossings, m)
            var len = 0f
            var k = 0
            if (before % 2 == 1) {
                // The segment starts inside: the span opened before it ends at the first crossing in it, or past it.
                if (m == 0) return if (after > 0) u1 - u0 else 0f
                len += crossings[0] - u0
                k = 1
            }
            while (k < m) {
                val lo = crossings[k]
                val hi = if (k + 1 < m) crossings[k + 1] else if (after > 0) u1 else break
                if (hi > lo) len += hi - lo
                k += 2
            }
            return len
        }

        /**
         * Sorts the first [m] of [a]. A name's segment meets few edges: an insertion sort skips the
         * set-up of [FloatArray.sort], which cost more than the sorting. Equal values (0 and -0
         * too) may come in another order, which gives the same spans.
         */
        private fun sortFew(a: FloatArray, m: Int) {
            if (m > FEW) {
                a.sort(0, m)
                return
            }
            for (i in 1 until m) {
                val x = a[i]
                var j = i - 1
                while (j >= 0 && a[j] > x) {
                    a[j + 1] = a[j]
                    j--
                }
                a[j + 1] = x
            }
        }

        // Inline, so a chord costs no Pair and no boxed floats.
        private inline fun <R> withEnds(p: Offset, none: R, f: (Float, Float) -> R): R {
            val vp = -p.x * s + p.y * c
            if (vp < v0 || vp > v0 + band * ringOf.size) return none
            val bi = bandOf(vp, ringOf.size)
            // Wholly before or after the band's edges: every crossing on one side.
            val pu = p.x * c + p.y * s
            if (pu < uLo[bi] - BAND_U_MARGIN || pu > uHi[bi] + BAND_U_MARGIN) return none
            val ringIds = ringOf[bi]
            val edges = edgeOf[bi]
            var lo = Float.NEGATIVE_INFINITY
            var hi = Float.POSITIVE_INFINITY
            var crossings = 0
            for (e in edges.indices) {
                val ring = rings[ringIds[e]]
                val k = edges[e]
                val ax = ring[2 * k] - p.x
                val ay = ring[2 * k + 1] - p.y
                val bx = ring[(2 * k + 2) % ring.size] - p.x
                val by = ring[(2 * k + 3) % ring.size] - p.y
                val av = -ax * s + ay * c
                val bv = -bx * s + by * c
                if ((av > 0f) == (bv > 0f)) continue
                val au = ax * c + ay * s
                val bu = bx * c + by * s
                val u = au + (bu - au) * av / (av - bv)
                if (u > 0f) {
                    crossings++
                    if (u < hi) hi = u
                } else if (u > lo) {
                    lo = u
                }
            }
            if (crossings % 2 == 0 || lo == Float.NEGATIVE_INFINITY || hi == Float.POSITIVE_INFINITY) return none
            return f(lo, hi)
        }
    }

    /**
     * Rounding room around an edge's band, in map pixels: an edge farther than this across from a
     * point has both ends on one side of it in [chordEnds]'s own arithmetic too.
     */
    private const val EDGE_MARGIN = 0.5f

    /**
     * Rounding room of [AlongEdges.insideLength]'s band test, in map pixels: a crossing lies on its
     * edge up to far less than this.
     */
    private const val BAND_U_MARGIN = 1f

    /** Up to this many crossings [AlongEdges.insideLength] sorts by insertion. */
    private const val FEW = 32
    internal const val DEG = (kotlin.math.PI / 180.0).toFloat()

    /** A box of half sizes [hw] × [hh] around [c], rotated by [angleDeg]. */
    internal class Box(val c: Offset, val hw: Float, val hh: Float, val ux: Float, val uy: Float) {
        constructor(c: Offset, hw: Float, hh: Float, angleDeg: Float) : this(c, hw, hh, cos(angleDeg * DEG), sin(angleDeg * DEG))

        // The centre unpacked once: the tests below run tens of thousands of times per layout.
        val cx: Float = c.x
        val cy: Float = c.y

        private fun extentOn(ax: Float, ay: Float): Float = hw * abs(ux * ax + uy * ay) + hh * abs(-uy * ax + ux * ay)

        /** Half extents of the axis-aligned bounds: a cheap first test before the exact one. */
        val ex = extentOn(1f, 0f)
        val ey = extentOn(0f, 1f)

        private fun separatedOn(o: Box, dx: Float, dy: Float, ax: Float, ay: Float): Boolean =
            abs(dx * ax + dy * ay) >= extentOn(ax, ay) + o.extentOn(ax, ay)

        fun overlaps(o: Box): Boolean {
            val dx = o.cx - cx
            val dy = o.cy - cy
            if (abs(dx) >= ex + o.ex || abs(dy) >= ey + o.ey) return false
            return !(separatedOn(o, dx, dy, ux, uy) || separatedOn(o, dx, dy, -uy, ux) || separatedOn(o, dx, dy, o.ux, o.uy) || separatedOn(o, dx, dy, -o.uy, o.ux))
        }

        /** [overlaps] of an unturned square of half size [h] around [p], without building it. */
        fun overlapsSquare(p: Offset, h: Float): Boolean = overlapsRect(p.x, p.y, h, h)

        /** [overlaps] of an unturned box of half sizes [hx] × [hy] around ([x], [y]), without building it. */
        fun overlapsRect(x: Float, y: Float, hx: Float, hy: Float): Boolean {
            val dx = x - cx
            val dy = y - cy
            if (abs(dx) >= ex + hx || abs(dy) >= ey + hy) return false
            return !(separatedFromRect(hx, hy, dx, dy, ux, uy) || separatedFromRect(hx, hy, dx, dy, -uy, ux) ||
                separatedFromRect(hx, hy, dx, dy, 1f, 0f) || separatedFromRect(hx, hy, dx, dy, -0f, 1f))
        }

        // The unturned box's extentOn written out: cos 0 = 1, sin 0 = 0, so the sums match [overlaps] bit for bit.
        private fun separatedFromRect(hx: Float, hy: Float, dx: Float, dy: Float, ax: Float, ay: Float): Boolean =
            abs(dx * ax + dy * ay) >= extentOn(ax, ay) + (hx * abs(1f * ax + 0f * ay) + hy * abs(-0f * ax + 1f * ay))

        fun touchesDisc(p: Offset, r: Float): Boolean {
            val px = p.x
            val py = p.y
            val dx = px - cx
            val dy = py - cy
            if (abs(dx) >= ex + r || abs(dy) >= ey + r) return false
            val u = (dx * ux + dy * uy).coerceIn(-hw, hw)
            val v = (-dx * uy + dy * ux).coerceIn(-hh, hh)
            val qx = cx + u * ux - v * uy
            val qy = cy + u * uy + v * ux
            return (px - qx) * (px - qx) + (py - qy) * (py - qy) < r * r
        }

        /** Both the centre and radius interpolate as the piece shrinks in map coordinates. */
        fun touchesMovingDisc(from: Offset, to: Offset, radius: Float, smaller: Float): Boolean {
            val shift = to - from
            val travel = shift.getDistance()
            if (!touchesDisc((from + to) / 2f, radius + travel / 2f)) return false
            if (touchesDisc(from, radius) || touchesDisc(to, smaller)) return true
            // Distance from a moving point to this box minus its radius is convex.
            val x = from.x - cx
            val y = from.y - cy
            val u = x * ux + y * uy
            val v = -x * uy + y * ux
            val du = shift.x * ux + shift.y * uy
            val dv = -shift.x * uy + shift.y * ux
            val dr = smaller - radius
            fun gap(t: Float): Float {
                val onU = max(0f, abs(u + du * t) - hw)
                val onV = max(0f, abs(v + dv * t) - hh)
                return hypot(onU, onV) - (radius + dr * t)
            }
            var low = 0f
            var high = 1f
            repeat(12) {
                val a = (low * 2f + high) / 3f
                val b = (low + high * 2f) / 3f
                if (gap(a) < gap(b)) high = b else low = a
            }
            val uncertainty = (travel + abs(dr)) * (high - low) / 2f
            return gap((low + high) / 2f) <= uncertainty
        }

        fun inside(w: Float, h: Float): Boolean {
            return cx - ex >= 0f && cy - ey >= 0f && cx + ex <= w && cy + ey <= h
        }
    }
}

/**
 * The name requests of [model]: [text] gives the drawn text of a province, [widthEm] its advance
 * width in em for a sea (true) or land name (letter spacing included), [shorter] the shorter forms
 * of its name, longest first ([shorterProvinceNames]; the form a placement draws is
 * [LabelPlacement.form]).
 */
fun provinceLabelRequests(
    model: MapModel,
    text: (MapProvinceJson) -> String,
    widthEm: (String, Boolean) -> Float,
    shorter: (MapProvinceJson) -> List<String> = { emptyList() },
): List<LabelRequest> {
    val units = model.unitAnchors.entries.groupBy({ it.key.substringBefore('/') }, { it.value })
    return model.json.provinces.map { p ->
        val sea = p.kind == "sea"
        val japan = model.mapId == "sengoku8"
        val paint = if (japan && !sea) model.paintOutline(p.id) else null
        val rings = model.geometry.provinceRings[p.id].orEmpty()
        val name = text(p)
        LabelRequest(
            p.id, Offset(p.label.x, p.label.y), rings, widthEm(name, sea), sea, units[p.id].orEmpty(),
            centre = model.geometry.visualCentres[p.id],
            ring = p.id in model.json.anchors.sc,
            shorter = if (japan) FloatArray(0) else shorter(p).map { widthEm(it, sea) }.toFloatArray(),
            dot = model.json.anchors.sc[p.id]?.let { Offset(it[0], it[1]) },
            interiorOutline = if (japan) paint ?: rings else null,
            hasDescenders = japan && name.any { it in "fgjpqy" },
            labelSites = p.labelSites,
        )
    }
}

/**
 * Every unit piece and supply-centre marker of [model]: any province may hold a unit in a game,
 * with a badge on a supply centre ([PieceReach.OnCentre]). Dislodged units' discs are not reserved: on the board at rest a
 * name steps aside from a real one ([ProvinceLabelLayout.atRest]).
 */
fun provinceLabelObstacles(model: MapModel): List<LabelObstacle> {
    val centres = model.json.anchors.sc.keys
    return model.unitAnchors.map { (n, at) ->
        val base = n.substringBefore('/')
        LabelObstacle(at, base, if (base in centres) ObstacleKind.Ring else ObstacleKind.Token)
    } + model.json.anchors.sc.map { (n, v) -> LabelObstacle(Offset(v[0], v[1]), n, ObstacleKind.Mark) }
}

/**
 * The pieces on a board of [model] ([ProvinceLabelLayout.atRest]): a token, or a token with a badge on a supply
 * centre, at the node of each of [units], a pink disc beside the node of each of [dislodged], and
 * the mark of each supply centre no unit stands on.
 */
fun boardPieces(model: MapModel, units: List<String>, dislodged: List<String>): List<LabelObstacle> {
    val centres = model.json.anchors.sc.keys
    val held = units.mapTo(HashSet()) { it.substringBefore('/') }
    return units.mapNotNull { n ->
        val base = n.substringBefore('/')
        model.unitAnchor(n)?.let { LabelObstacle(it, base, if (base in centres) ObstacleKind.Ring else ObstacleKind.Token) }
    } + dislodged.mapNotNull { n -> model.unitAnchor(n)?.let { LabelObstacle(it, n.substringBefore('/'), ObstacleKind.Dislodged, model.dislodgedDirection(n)) } } +
        model.json.anchors.sc.filterKeys { it !in held }.map { (n, v) -> LabelObstacle(Offset(v[0], v[1]), n, ObstacleKind.Mark) }
}

/** Letter spacing of province names in em: seas are spaced wider. */
fun provinceLetterSpacingEm(sea: Boolean, mapId: String = ""): Float = when {
    mapId == "sengoku8" -> 0f // Same natural spacing on land and at sea.
    sea -> 0.06f
    else -> 0.02f
}
