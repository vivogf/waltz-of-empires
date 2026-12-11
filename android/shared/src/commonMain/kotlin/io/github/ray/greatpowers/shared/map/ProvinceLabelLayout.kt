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
    /** Unit anchors of this province (coast nodes too): a unit there can push the name below its token. */
    val ownUnits: List<Offset>,
    /** Line box height in em. */
    val lineEm: Float = LINE_EM,
    /** The visual centre of the outline ([visualCentre]); null with no inside. */
    val centre: Offset? = visualCentre(rings),
    /** The province is a supply centre: a unit in it stands in a K3 ring ([PieceSizes.RING_OUTER]). */
    val ring: Boolean = false,
    /**
     * Advance widths in em of the shorter forms of the name ([shorterProvinceNames]), longest
     * first: a name too long for its province takes the first that fits ([ProvinceLabelLayout.place]).
     */
    val shorter: FloatArray = FloatArray(0),
) {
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
        val r = LabelRequest(id, anchor, rings, widthOf(k), sea, ownUnits, lineEm, centre, ring, shorter)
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
     * No free place in the province: at the visual centre at the smallest size, never hidden. It
     * may touch another name (architecture §2.4 rule 10); on a board where a piece covers it there
     * it steps aside ([NoRoomAside]), or with no clear spot near stays under the piece.
     */
    NoRoom,

    /**
     * A [NoRoom] name on a board at rest where a piece covers it at its visual centre: at the
     * smallest size at the first place of [LabelPlacement.aside] clear of every piece
     * ([ProvinceLabelLayout.atRest]).
     */
    NoRoomAside,
}

/**
 * Where a province name stands and how large it is, fixed in map space: the name scales with the
 * map while it zooms and only its alpha changes, the same for every name ([ProvinceLabelLayout.alpha]).
 * [size] is the font size in map pixels. [below] are the unit anchors of the province whose token
 * covers the name: with a unit there the name stands level just below the token ([ProvinceLabelLayout.belowAt]).
 */
data class LabelPlacement(
    val id: String,
    val center: Offset,
    val angleDeg: Float,
    val size: Float,
    val place: NamePlace,
    val below: List<Offset> = emptyList(),
    /** The province is a supply centre: the piece the name stands below is a ring ([LabelRequest.ring]). */
    val ring: Boolean = false,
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
)

/** What may stand at a [LabelObstacle]. */
enum class ObstacleKind {
    /** A unit token at a unit anchor of a province that is no supply centre. */
    Token,

    /** A unit token in its K3 ring ([PieceSizes.RING_OUTER]) at a unit anchor of a supply centre. */
    Ring,

    /** An empty supply-centre mark at its SC anchor. */
    Mark,

    /**
     * A dislodged unit's red disc beside a unit anchor, shifted along [LabelObstacle.direction]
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
 * - clearance (rule 9): tokens, rings, dislodged units' discs and markers are checked at their
 *   size at [CLEAR_ZOOM], below [FADE_FROM], so no smaller in map pixels than at any zoom a name
 *   shows at. Every unit anchor of another province may hold a token or ring: a name with a
 *   place keeps clear of them all. A
 *   dislodged disc is rare (owner decision 2026-11-15), and a name with no free place cannot keep
 *   clear of anything, so on the board at rest a name steps aside only while a piece actually
 *   stands over it, or stays under it with no clear spot near ([atRest]). A name its own
 *   province's unit covers stands just below that unit's token or ring ([LabelPlacement.below], [shownAt]).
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

    /** Province names are fully shown only at the closest zoom ([MapViewport.MAX_ZOOM]). */
    const val FADE_FULL = 4f

    /** Alpha of a fully shown province name, its paper halo included (the halo is in the same sprite). */
    const val NAME_OPACITY = 0.6f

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
     * The zoom the names are kept clear of the pieces at: where the paper map is last fully shown,
     * below [FADE_FROM]. Pieces shrink in map pixels as the zoom grows, so a name clear of them
     * here stays clear at every zoom it shows at; the layout did not change when the fade moved
     * to [FADE_FROM].
     */
    const val CLEAR_ZOOM = CROSSFADE_B_FULL_ZOOM

    /** The gap between a unit's token or ring and the top of the name's line box below it, in dp. */
    const val BELOW_GAP_DP = 0.5f

    /** The smallest font size of any name in map pixels: [FLOOR_DP] on screen at [FLOOR_ZOOM]. */
    fun floorSize(fitDp: Float, fontScale: Float): Float = FLOOR_DP * fontScale / (fitDp * FLOOR_ZOOM)

    /** The largest font size of any name in map pixels: [MAX_DP] on screen at [FLOOR_ZOOM]. */
    fun maxSize(fitDp: Float, fontScale: Float): Float = MAX_DP * fontScale / (fitDp * FLOOR_ZOOM)

    /** Width of a unit token in map pixels at [zoom] ([PieceSizes.TOKEN_DP] grown by zoom ^ [PieceSizes.GROWTH]). */
    fun tokenMap(zoom: Float, fitDp: Float): Float = PieceSizes.TOKEN_DP * zoom.pow(PieceSizes.GROWTH) / (fitDp * zoom)

    /** Width of a unit's piece in map pixels at [zoom]: its K3 ring on a supply centre ([ring]), else its token. */
    fun pieceMap(zoom: Float, fitDp: Float, ring: Boolean): Float = tokenMap(zoom, fitDp) * (if (ring) PieceSizes.RING_OUTER else 1f)

    private fun markerMap(zoom: Float, fitDp: Float): Float = PieceSizes.MARK_DP * zoom.pow(PieceSizes.GROWTH) / (fitDp * zoom)

    /**
     * The share of the ink of [r]'s name at [size], with its pivot at [at] and turned by [angleDeg],
     * that lies inside its province: the inside length of [INSIDE_ROWS] lines along the name.
     */
    fun insideShare(r: LabelRequest, at: Offset, size: Float, angleDeg: Float): Float = insideShare(r, at, size, angleDeg, 0f)

    /**
     * [insideShare], but it may stop early with a share under [need] once the rows measured so far
     * already lose more than 1 - [need] of the whole: the result is then only known to miss [need].
     */
    private fun insideShare(r: LabelRequest, at: Offset, size: Float, angleDeg: Float, need: Float): Float {
        val edges = r.along(angleDeg)
        val hw = r.widthEm * size / 2f + HALO_EM / 2f * size
        if (hw <= 0f) return 1f
        val top = -(INK_UP_EM + HALO_EM / 2f) * size
        val bottom = (INK_DOWN_EM + HALO_EM / 2f) * size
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
        val ctx = Ctx(index, mapW, mapH, fitDp, floor)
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
            if (!anyFailed && !newPins) return requests.indices.map { out[it] ?: prep[it].noRoom.first }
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
            if (!covers) return requests.indices.map { out[it] ?: prep[it].noRoom.first }
        }
    }

    /** What [search] needs of [place]'s arguments. */
    private class Ctx(val obstacles: Obstacles, val mapW: Float, val mapH: Float, val fitDp: Float, val floor: Float) {
        val reach get() = obstacles.reach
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
        val below = arrayOfNulls<List<Offset>>(at.size * sizes)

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
        val below = belowUnits(r, name, ctx.fitDp)
        val hw = halfW(r, floor)
        val hh = halfH(r, floor)
        // Worked out as read ([AsidePlaces]): only a name a piece covers on a board reads them, and
        // working them all out here took most of a layout's time.
        val aside = asideSpots(r, centre, angleDeg, floor, ctx.reach, ctx.mapW, ctx.mapH)
        val p = LabelPlacement(r.id, centre, angleDeg, floor, NamePlace.NoRoom, below, r.ring, hw, hh, aside, form = r.form)
        return p to footprint(r, name, below, centre, floor, ctx.fitDp)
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
     * The names of [placed] as drawn on a board at rest with [pieces] on it ([boardPieces]) and
     * the own units [unitAt] (base id to unit anchor). The layout keeps a name with a place clear
     * of other provinces' tokens and rings but not of dislodged discs, and a name with no free place
     * (rule 10) clear of nothing; so on a board a piece may stand over a name at its place or over
     * the band below its own unit. Such a name steps aside to the first spot near it that is on the
     * map, clear of every piece and keeps at least [ASIDE_MIN_SHARE] of it inside its province: a
     * name with no free place to one of [LabelPlacement.aside] ([NamePlace.NoRoomAside]); a name
     * with a place to one of [asideSpots] at its own size, clear of the other names with a place
     * (where they stand on this board) and of the supply-centre marks where such a spot exists
     * ([NamePlace.Moved]). With no clear spot it stays at its place under
     * the piece: a name is never hidden (architecture §2.4 rules 9 and 10).
     * [mapW], [mapH] and [fitDp] are those of the layout.
     */
    fun atRest(placed: List<LabelPlacement>, pieces: List<LabelObstacle>, unitAt: Map<String, Offset>, mapW: Float, mapH: Float, fitDp: Float): List<LabelPlacement> =
        restBoard(placed, pieces, unitAt, mapW, mapH, fitDp).names

    /** The names of a board at rest ([atRest]) and the ids of those left at their place under a piece. */
    internal class RestBoard(val names: List<LabelPlacement>, val underPiece: Set<String>)

    /** [atRest], also telling which names found no clear spot. */
    internal fun restBoard(placed: List<LabelPlacement>, pieces: List<LabelObstacle>, unitAt: Map<String, Offset>, mapW: Float, mapH: Float, fitDp: Float): RestBoard {
        if (pieces.isEmpty() || !(fitDp > 0f && fitDp.isFinite())) return RestBoard(placed, emptySet())
        val idOf = HashMap<String, Int>(2 * placed.size)
        placed.forEachIndexed { i, p -> idOf[p.id] = i }
        val reach = Reach(fitDp)
        val grid = Grid(mapW, mapH, CELL_DP / fitDp)
        val board = Obstacles(pieces, grid, reach) { idOf[it] ?: -1 }
        val under = HashSet<String>()
        // The names with a place where the layout put them, built only when one has to step aside.
        val others by lazy(LazyThreadSafetyMode.NONE) {
            Placed(grid, placed.size).also { names ->
                placed.forEachIndexed { i, p ->
                    val r = p.request
                    if (p.place != NamePlace.NoRoom && r != null) {
                        val hw = halfW(r, p.size)
                        val hh = halfH(r, p.size)
                        names[i] = placementBoxes(p, Box(p.center, hw, hh, p.angleDeg), p.below.filter { it == unitAt[p.id] }, p.center, fitDp, hw, hh)
                    }
                }
            }
        }
        val names = placed.mapIndexed { self, p ->
            val noRoom = p.place == NamePlace.NoRoom
            val r = p.request
            // A placement the layout did not make has no request to measure it by.
            if (!noRoom && r == null) return@mapIndexed p
            val unit = unitAt[p.id]
            val hw = if (noRoom) p.halfW else halfW(r!!, p.size)
            val hh = if (noRoom) p.halfH else halfH(r!!, p.size)
            fun boxesAt(at: Offset): Pair<List<Box>, List<Offset>> {
                val name = Box(at, hw, hh, p.angleDeg)
                // At its place a name with a place stands below its own unit where its layout says so.
                val below = if (!noRoom && at == p.center) p.below.filter { it == unit }
                else if (unit != null && name.overlapsSquare(unit, pieceMap(CLEAR_ZOOM, fitDp, p.ring) / 2f)) listOf(unit) else emptyList()
                return placementBoxes(p, name, below, at, fitDp, hw, hh) to below
            }
            fun clear(boxes: List<Box>) = boxes.none { !it.inside(mapW, mapH) || board.hitsPiece(self, it) }
            if (clear(boxesAt(p.center).first)) return@mapIndexed p
            val aside = if (noRoom) p.aside else asideSpots(r!!, p.center, p.angleDeg, p.size, reach, mapW, mapH)
            // Rule 10 lets a name with no free place touch other names and marks. A name with a place
            // takes the first spot clear of the other names and the marks, else the first clear of
            // the names, else the first clear of the pieces only.
            var marked: Pair<LabelPlacement, List<Box>>? = null
            var touching: Pair<LabelPlacement, List<Box>>? = null
            for (at in aside) {
                val (boxes, below) = boxesAt(at)
                if (!clear(boxes)) continue
                val q = p.copy(center = at, place = if (noRoom) NamePlace.NoRoomAside else NamePlace.Moved, below = below)
                if (noRoom) return@mapIndexed q
                if (boxes.any { others.hits(self, it) }) {
                    if (touching == null) touching = q to boxes
                } else if (boxes.any { board.touchesMark(it) }) {
                    if (marked == null) marked = q to boxes
                } else {
                    others[self] = boxes
                    return@mapIndexed q
                }
            }
            (marked ?: touching)?.let { (q, boxes) ->
                // The names placed after it keep clear of where it now stands.
                others[self] = boxes
                return@mapIndexed q
            }
            // Farther off it would read as another province's name: it stays, under the piece.
            under += p.id
            p
        }
        return RestBoard(names, under)
    }

    /** [footprint] of the placed name [p] with box [name] at [at] and the own units it stands [below]. */
    private fun placementBoxes(p: LabelPlacement, name: Box, below: List<Offset>, at: Offset, fitDp: Float, hw: Float, hh: Float): List<Box> {
        if (below.isEmpty()) return listOf(name)
        val h = LINE_EM * p.size
        return listOf(name) + below.map { u ->
            val low = belowAt(at, h, u, pieceMap(CLEAR_ZOOM, fitDp, p.ring), gapMap(CLEAR_ZOOM, fitDp))
            val high = belowAt(at, h, u, pieceMap(MAX_LABEL_ZOOM, fitDp, p.ring), gapMap(MAX_LABEL_ZOOM, fitDp))
            Box((low + high) / 2f, hw, hh + (low.y - high.y) / 2f, 1f, 0f)
        }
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
            return LabelPlacement(r.id, at[ci], p.angle, p.sizes[si], where, spots.below[k]!!, r.ring, request = r, form = r.form)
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
        val below = belowUnits(r, name, ctx.fitDp)
        val boxes = footprint(r, name, below, at, s, ctx.fitDp)
        val state = clearOfMap(self, boxes, ctx.obstacles, ctx.mapW, ctx.mapH)
        spots.state[k] = state
        if (state == MARKED) spots.marked = true
        if (state != BAD) {
            spots.boxes[k] = boxes
            spots.below[k] = below
        }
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
    internal class Reach(fitDp: Float) {
        private val big = tokenMap(CLEAR_ZOOM, fitDp)
        private val small = tokenMap(MAX_LABEL_ZOOM, fitDp)
        val token = big / 2f
        val ring = pieceMap(CLEAR_ZOOM, fitDp, ring = true) / 2f

        /** A dislodged disc's centre lies [discNear] to [discFar] from its anchor: it follows the token size. */
        val discNear = PieceSizes.DISLODGED_SHIFT * small
        val discFar = PieceSizes.DISLODGED_SHIFT * big

        /** The disc's radius with the outer half of its ink edge. */
        val disc = (PieceSizes.DISLODGED_RADIUS + PieceSizes.DISLODGED_STROKE / 2f) * big
        val mark = markerMap(CLEAR_ZOOM, fitDp)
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
                    ObstacleKind.Token -> Ob(owner(o.province), o.kind, o.at.x, o.at.y, reach.token, reach.token)
                    ObstacleKind.Ring -> Ob(owner(o.province), o.kind, o.at.x, o.at.y, reach.ring, reach.ring)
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
         * Whether a token or ring of a province other than [self], or any dislodged disc, touches
         * [b]. The own province's unit pushes the name below it instead ([footprint]); a dislodged
         * disc may stand over the own province's name like any other.
         */
        fun hitsPiece(self: Int, b: Box): Boolean = any(b, pieceFar) { o ->
            when (o.kind) {
                ObstacleKind.Token, ObstacleKind.Ring -> o.owner != self && b.overlapsRect(o.cx, o.cy, o.hx, o.hy)
                ObstacleKind.Dislodged -> b.overlapsRect(o.cx, o.cy, o.hx, o.hy)
                ObstacleKind.Mark -> false
            }
        }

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

    /**
     * The boxes a name can cover from [CLEAR_ZOOM] up: the name's own box [name] and, for each
     * unit anchor of its province it stands [below] ([belowUnits]), the band below that unit's piece
     * it slides through as the piece shrinks in map pixels up to [MAX_LABEL_ZOOM] ([belowAt]).
     */
    private fun footprint(r: LabelRequest, name: Box, below: List<Offset>, at: Offset, size: Float, fitDp: Float): List<Box> {
        if (below.isEmpty()) return listOf(name)
        val out = ArrayList<Box>(1 + below.size)
        out += name
        val h = r.lineEm * size
        for (u in below) {
            val low = belowAt(at, h, u, pieceMap(CLEAR_ZOOM, fitDp, r.ring), gapMap(CLEAR_ZOOM, fitDp))
            val high = belowAt(at, h, u, pieceMap(MAX_LABEL_ZOOM, fitDp, r.ring), gapMap(MAX_LABEL_ZOOM, fitDp))
            // Below a piece the name is level; the band's own half width is the level name's.
            out += Box((low + high) / 2f, halfW(r, size), halfH(r, size) + (low.y - high.y) / 2f, 1f, 0f)
        }
        return out
    }

    /**
     * The unit anchors of [r] whose piece (token or ring) at [CLEAR_ZOOM], no smaller than at any
     * zoom the name shows at, covers the name with box [name]. The name stands below such a piece
     * at every zoom, so it never jumps while the map zooms.
     */
    private fun belowUnits(r: LabelRequest, name: Box, fitDp: Float): List<Offset> {
        if (r.ownUnits.isEmpty()) return emptyList()
        val half = pieceMap(CLEAR_ZOOM, fitDp, r.ring) / 2f
        return r.ownUnits.filter { u -> name.overlapsSquare(u, half) }
    }

    /**
     * Where a name [h] map pixels high (its line box) from [at] stands below a piece [piece] wide
     * at [unit], level: the top of its line box [gap] below the piece's bottom.
     */
    fun belowAt(at: Offset, h: Float, unit: Offset, piece: Float, gap: Float): Offset = Offset(at.x, unit.y + (piece + h) / 2f + gap)

    /**
     * Where the name of [p] is drawn at [zoom] when its own province has a unit at [unit]: just
     * below that unit's token or ring when the piece covers the name ([LabelPlacement.below]),
     * level; else null (the name stands at [LabelPlacement.center], turned by its angle).
     */
    fun shownAt(p: LabelPlacement, unit: Offset?, zoom: Float, fitDp: Float): Offset? {
        if (unit == null || unit !in p.below) return null
        return belowAt(p.center, LINE_EM * p.size, unit, pieceMap(zoom, fitDp, p.ring), gapMap(zoom, fitDp))
    }

    /** [BELOW_GAP_DP] in map pixels at [zoom]: the gap between a piece and the name below it. */
    fun gapMap(zoom: Float, fitDp: Float): Float = BELOW_GAP_DP / (fitDp * zoom)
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
    val units = model.json.anchors.unit.entries.groupBy({ it.key.substringBefore('/') }, { Offset(it.value[0], it.value[1]) })
    return model.json.provinces.map { p ->
        val sea = p.kind == "sea"
        LabelRequest(
            p.id, Offset(p.label.x, p.label.y), model.geometry.provinceRings[p.id].orEmpty(), widthEm(text(p), sea), sea, units[p.id].orEmpty(),
            centre = model.geometry.visualCentres[p.id], ring = p.id in model.json.anchors.sc,
            shorter = shorter(p).map { widthEm(it, sea) }.toFloatArray(),
        )
    }
}

/**
 * Every unit piece and supply-centre marker of [model]: any province may hold a unit in a game, in
 * a K3 ring on a supply centre. Dislodged units' discs are not reserved: on the board at rest a
 * name steps aside from a real one ([ProvinceLabelLayout.atRest]).
 */
fun provinceLabelObstacles(model: MapModel): List<LabelObstacle> {
    val centres = model.json.anchors.sc.keys
    return model.json.anchors.unit.map { (n, v) ->
        val at = Offset(v[0], v[1])
        val base = n.substringBefore('/')
        LabelObstacle(at, base, if (base in centres) ObstacleKind.Ring else ObstacleKind.Token)
    } + model.json.anchors.sc.map { (n, v) -> LabelObstacle(Offset(v[0], v[1]), n, ObstacleKind.Mark) }
}

/**
 * The pieces on a board of [model] ([ProvinceLabelLayout.atRest]): a token, or a ring on a supply
 * centre, at the node of each of [units], a red disc beside the node of each of [dislodged], and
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
fun provinceLetterSpacingEm(sea: Boolean): Float = if (sea) 0.06f else 0.02f


