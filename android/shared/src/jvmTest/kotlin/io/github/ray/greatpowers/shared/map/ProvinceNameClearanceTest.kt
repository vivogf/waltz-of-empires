package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import java.io.File
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Architecture §2.4 rules 9 and 10 (owner decision 2026-11-15): on the board at rest no unit
 * token, K3 ring or dislodged unit's red disc covers a province name at any zoom from 2.2× to 4×
 * where the name's alpha is at least [SEEN_ALPHA], except a name with no clear spot to step to,
 * which stays at its place under the piece (never hidden); and a name its own province's unit
 * covers stands just below that unit's piece.
 *
 * The audit checks every shipped map in en and ru at font scale 1 and 2, from 2.2× to 4× in steps
 * of 0.05, in these unit states: no units; a unit on every province's main anchor; a unit on every
 * province's last anchor (a coast); a unit on a middle coast of every province with three or more
 * unit nodes (one state per middle coast); main and last again with a dislodged unit at every unit
 * node as well. Pieces are drawn as squares around their circles: a token [PieceSizes.TOKEN_DP]
 * wide, a ring [PieceSizes.RING_OUTER] tokens wide on a supply centre, a red disc of radius
 * [PieceSizes.DISLODGED_RADIUS] plus half its edge where [dislodgedCenter] draws it. Names are the
 * Skia ink boxes with the halo ([NameInk]), where the map draws them ([ProvinceLabelLayout.shownAt]).
 * Names are placed for each state as the map draws them at rest ([ProvinceLabelLayout.atRest]):
 * names with no free place ([NamePlace.NoRoom], [NamePlace.NoRoomAside]) are checked like all
 * others; a name stepped aside keeps [ProvinceLabelLayout.ASIDE_MIN_SHARE] of its box in its
 * province; a piece may cover only a name [ProvinceLabelLayout.restBoard] left under a piece
 * (counted in the report).
 *
 * Writes build/reports/province-names-clearance.txt.
 */
class ProvinceNameClearanceTest {
    @Test
    fun noTokenOrRingCoversAName() {
        val a = audit
        assertTrue(a.names > 0 && a.zooms > 0, "nothing checked")
        assertTrue(a.pieceCovers.isEmpty(), "tokens or rings over names that have a clear spot (${a.pieceCovers.size}):\n" + a.pieceCovers.take(60).joinToString("\n"))
    }

    @Test
    fun noDislodgedDiscCoversAName() {
        val a = audit
        assertTrue(a.discCovers.isEmpty(), "dislodged discs over names that have a clear spot (${a.discCovers.size}):\n" + a.discCovers.take(60).joinToString("\n"))
    }

    @Test
    fun aNameThatStepsAsideStaysInItsProvince() {
        val a = audit
        assertTrue(a.strays.isEmpty(), "stepped-aside names mostly outside their province (${a.strays.size}):\n" + a.strays.take(60).joinToString("\n"))
    }

    @Test
    fun anOwnPieceHoldsItsNameJustBelowIt() {
        val a = audit
        assertTrue(a.pushed > 0, "no name stood below its own unit: the check saw nothing")
        assertTrue(a.gaps.isEmpty(), "names not just below their own piece (${a.gaps.size}):\n" + a.gaps.take(60).joinToString("\n"))
    }

    private val fitDp = 0.1f

    private fun rect(x0: Int, y0: Int, x1: Int, y1: Int) = intArrayOf(x0, y0, x1, y0, x1, y1, x0, y1)

    /** The name box the layout reserves, wide enough for [widthEm] and the halo, at a share of [size]. */
    private fun nameBox(p: LabelPlacement, widthEm: Float, at: Offset = p.center) =
        ProvinceLabelLayout.Box(at, (widthEm + HALO_EM) * p.size / 2f, (LINE_EM / 2f) * p.size, p.angleDeg)

    /** A level strip about half as high as a 4 em name at the smallest size: it has no free place. */
    private fun narrow() = LabelRequest("t", Offset.Zero, listOf(rect(1000, 1000, 1600, 1020)), 4f, sea = false, ownUnits = emptyList())

    private fun tokenAt(z: Float) = PieceSizes.TOKEN_DP * z.pow(PieceSizes.GROWTH) / (fitDp * z)

    @Test
    fun aRingOfAnotherProvinceKeepsTheNameClearAt2_2x() {
        val r = LabelRequest("a", Offset.Zero, listOf(rect(0, 0, 4000, 1000)), 4f, sea = false, ownUnits = emptyList())
        val c = r.centre!!
        // A ring of province "b" just beside the centre: clear of a token there, not of the ring at 2.2x.
        val ringHalf = PieceSizes.RING_OUTER * tokenAt(2.2f) / 2f
        val free = ProvinceLabelLayout.place(listOf(r), emptyList(), 5000f, 5000f, fitDp).single()
        val box = nameBox(free, 4f)
        val ringAt = Offset(c.x, c.y - box.hh - ringHalf * 0.9f)
        val p = ProvinceLabelLayout.place(listOf(r), listOf(LabelObstacle(ringAt, "b", ObstacleKind.Ring)), 5000f, 5000f, fitDp).single()
        assertTrue(!nameBox(p, 4f).overlapsSquare(ringAt, ringHalf), "the name ${p.center} touches the ring at $ringAt")
    }

    @Test
    fun anOwnRingPushesTheNameJustBelowItAtEveryZoom() {
        val r0 = LabelRequest("a", Offset.Zero, listOf(rect(0, 0, 4000, 4000)), 4f, sea = false, ownUnits = emptyList())
        val c = r0.centre!!
        val r = LabelRequest("a", Offset.Zero, r0.rings, 4f, sea = false, ownUnits = listOf(c), ring = true)
        val p = ProvinceLabelLayout.place(listOf(r), listOf(LabelObstacle(c, "a", ObstacleKind.Ring)), 5000f, 5000f, fitDp).single()
        assertTrue(c in p.below, "the own ring at the centre covers the name: it stands below it")
        for (z in (44..80).map { it * 0.05f }) {
            val at = ProvinceLabelLayout.shownAt(p, c, z, fitDp)!!
            val bottom = c.y + PieceSizes.RING_OUTER * tokenAt(z) / 2f
            val top = at.y - LINE_EM * p.size / 2f
            val dp = 1f / (fitDp * z)
            assertTrue(top >= bottom - 1e-3f && top <= bottom + dp + 1e-3f, "at ${z}x the name top $top, ring bottom $bottom, 1 dp = $dp")
        }
    }

    @Test
    fun theLayoutDoesNotReserveDislodgedPositions() {
        for (mapId in NameInk.maps) {
            val kinds = provinceLabelObstacles(NameInk.model(mapId)).map { it.kind }.toSet()
            assertTrue(ObstacleKind.Dislodged !in kinds, "$mapId: the static layout keeps names clear of a dislodged disc at every node")
        }
    }

    @Test
    fun aDislodgedDiscOverANameWithAPlaceMovesItAsideAtRest() {
        val r = LabelRequest("a", Offset.Zero, listOf(rect(0, 0, 4000, 1000)), 4f, sea = false, ownUnits = emptyList())
        val c = r.centre!!
        val placed = ProvinceLabelLayout.place(listOf(r), emptyList(), 5000f, 5000f, fitDp)
        val p = placed.single()
        assertEquals(NamePlace.Centre, p.place)
        // A dislodged unit of the name's own province, its disc on the centre at every zoom.
        val dir = Offset(1f, 0f)
        val anchor = Offset(c.x - PieceSizes.DISLODGED_SHIFT * tokenAt(3f), c.y)
        val moved = ProvinceLabelLayout.atRest(placed, listOf(LabelObstacle(anchor, "a", ObstacleKind.Dislodged, dir)), emptyMap(), 5000f, 5000f, fitDp).single()
        assertEquals(NamePlace.Moved, moved.place)
        assertEquals(p.size, moved.size)
        assertTrue(ProvinceLabelLayout.insideShare(r, moved.center, moved.size, moved.angleDeg) >= ProvinceLabelLayout.ASIDE_MIN_SHARE - 1e-3f, "the name left its province")
        val box = NameInk.box(floatArrayOf(-2f - HALO_EM / 2f, -0.6f, 2f + HALO_EM / 2f, 0.6f), moved.size, moved.center, moved.angleDeg)
        for (z in (44..80).map { it * 0.05f }) {
            val t = tokenAt(z)
            val disc = anchor + dir * (PieceSizes.DISLODGED_SHIFT * t)
            val half = (PieceSizes.DISLODGED_RADIUS + PieceSizes.DISLODGED_STROKE / 2f) * t
            assertTrue(!box.overlapsSquare(disc, half), "at ${z}x the disc at $disc covers the name at ${moved.center}")
        }
        // With the disc gone the name is back at its place.
        assertEquals(placed, ProvinceLabelLayout.atRest(placed, emptyList(), emptyMap(), 5000f, 5000f, fitDp))
    }

    @Test
    fun aNameWithAPlaceStepsAsideClearOfTheOtherNames() {
        val r = LabelRequest("a", Offset.Zero, listOf(rect(0, 0, 4000, 1000)), 4f, sea = false, ownUnits = emptyList())
        val c = r.centre!!
        val alone = ProvinceLabelLayout.place(listOf(r), emptyList(), 5000f, 5000f, fitDp)
        val dir = Offset(1f, 0f)
        val disc = listOf(LabelObstacle(Offset(c.x - PieceSizes.DISLODGED_SHIFT * tokenAt(3f), c.y), "a", ObstacleKind.Dislodged, dir))
        val first = ProvinceLabelLayout.atRest(alone, disc, emptyMap(), 5000f, 5000f, fitDp).single()
        assertEquals(NamePlace.Moved, first.place)
        // Another province's name of the same size where the first step would go.
        val rb = LabelRequest("b", Offset.Zero, listOf(rect(4500, 4500, 4600, 4600)), 4f, sea = false, ownUnits = emptyList())
        val b = LabelPlacement("b", first.center, 0f, first.size, NamePlace.Moved, request = rb)
        val rest = ProvinceLabelLayout.atRest(alone + b, disc, emptyMap(), 5000f, 5000f, fitDp)
        val moved = rest[0]
        assertEquals(NamePlace.Moved, moved.place)
        assertEquals(b, rest[1])
        assertTrue(!nameBox(moved, 4f).overlaps(nameBox(b, 4f)), "the name at ${moved.center} meets the name of b at ${b.center}")
        assertTrue(ProvinceLabelLayout.insideShare(r, moved.center, moved.size, moved.angleDeg) >= ProvinceLabelLayout.ASIDE_MIN_SHARE - 1e-3f, "the name left its province")
    }

    @Test
    fun aNameWithAPlaceTakesTheFirstSpotClearOfPiecesWhenEverySpotMeetsAName() {
        val r = LabelRequest("a", Offset.Zero, listOf(rect(0, 0, 4000, 1000)), 4f, sea = false, ownUnits = emptyList())
        val c = r.centre!!
        val alone = ProvinceLabelLayout.place(listOf(r), emptyList(), 5000f, 5000f, fitDp)
        val dir = Offset(1f, 0f)
        val disc = listOf(LabelObstacle(Offset(c.x - PieceSizes.DISLODGED_SHIFT * tokenAt(3f), c.y), "a", ObstacleKind.Dislodged, dir))
        val first = ProvinceLabelLayout.atRest(alone, disc, emptyMap(), 5000f, 5000f, fitDp).single()
        // Another province's name so large that it meets the name at every spot it may step to.
        val rb = LabelRequest("b", Offset.Zero, listOf(rect(4500, 4500, 4600, 4600)), 4f, sea = false, ownUnits = emptyList())
        val b = LabelPlacement("b", c, 0f, 20f * first.size, NamePlace.Moved, request = rb)
        val rest = ProvinceLabelLayout.restBoard(alone + b, disc, emptyMap(), 5000f, 5000f, fitDp)
        assertEquals(first, rest.names[0], "not the first spot clear of the pieces")
        assertTrue("a" !in rest.underPiece, "the name stayed under the disc")
    }
    @Test
    fun aNameWithNoFreePlaceStepsAsideOnlyWhileAnotherProvincesTokenCoversIt() {
        // A strip about half as high as its name, with another province's anchor on its centre.
        val r = narrow()
        val c = r.centre!!
        val placed = ProvinceLabelLayout.place(listOf(r), listOf(LabelObstacle(c, "u", ObstacleKind.Token)), 5000f, 5000f, fitDp)
        val p = placed.single()
        assertEquals(NamePlace.NoRoom, p.place)
        assertEquals(c, p.center, "rule 10: at the visual centre")
        assertEquals(ProvinceLabelLayout.floorSize(fitDp, 1f), p.size, 1e-4f)
        // An empty board: the name stays at its centre.
        assertEquals(placed, ProvinceLabelLayout.atRest(placed, emptyList(), emptyMap(), 5000f, 5000f, fitDp))
        // A token of "u" on the anchor: the name steps aside, clear of it, and is still shown.
        val moved = ProvinceLabelLayout.atRest(placed, listOf(LabelObstacle(c, "u", ObstacleKind.Token)), emptyMap(), 5000f, 5000f, fitDp).single()
        assertEquals(NamePlace.NoRoomAside, moved.place)
        assertEquals(p.size, moved.size)
        assertTrue(ProvinceLabelLayout.insideShare(r, moved.center, moved.size, moved.angleDeg) >= ProvinceLabelLayout.ASIDE_MIN_SHARE - 1e-3f, "the name left its province")
        assertTrue(!nameBox(moved, 4f).overlapsSquare(c, tokenAt(2.2f) / 2f), "the name ${moved.center} still touches the token at $c")
        // A dislodged disc beside the anchor counts too.
        val dir = Offset(1f, 0f)
        val anchor = Offset(c.x - PieceSizes.DISLODGED_SHIFT * tokenAt(3f), c.y)
        val aside = ProvinceLabelLayout.atRest(placed, listOf(LabelObstacle(anchor, "t", ObstacleKind.Dislodged, dir)), emptyMap(), 5000f, 5000f, fitDp).single()
        assertEquals(NamePlace.NoRoomAside, aside.place)
    }

    @Test
    fun aNameWithNoClearPlaceNearItsProvinceIsDrawnUnderThePiece() {
        val r = narrow()
        val placed = ProvinceLabelLayout.place(listOf(r), emptyList(), 5000f, 5000f, fitDp)
        val p = placed.single()
        assertTrue(p.aside.isNotEmpty(), "no places to step to")
        // A token of another province on the centre and on every place the name may step to.
        val pieces = (p.aside + p.center).map { LabelObstacle(it, "u", ObstacleKind.Token) }
        val rest = ProvinceLabelLayout.restBoard(placed, pieces, emptyMap(), 5000f, 5000f, fitDp)
        assertEquals(setOf("t"), rest.underPiece)
        val shown = rest.names.single()
        // Never hidden (rule 10): it stays at its visual centre, at the smallest size, under the piece.
        assertEquals(NamePlace.NoRoom, shown.place)
        assertEquals(p.center, shown.center)
        assertEquals(p.size, shown.size)
        // Every place it may step to keeps a share of the name in its province.
        for (at in p.aside) {
            val share = ProvinceLabelLayout.insideShare(r, at, p.size, p.angleDeg)
            assertTrue(share >= ProvinceLabelLayout.ASIDE_MIN_SHARE - 1e-3f, "aside place $at keeps only $share of the name inside")
        }
    }

    /** What the map audit found; strings name map, language, font scale, state, zoom and ids. */
    class Audit(val names: Int, val zooms: Int, val pushed: Int, val pieceCovers: List<String>, val discCovers: List<String>, val gaps: List<String>, val strays: List<String>)

    companion object {
        /** Below this alpha a name is not seen; from it on no piece may cover it. */
        const val SEEN_ALPHA = 0.05f

        val audit: Audit by lazy { runAudit() }

        private fun runAudit(): Audit {
            val pieceCovers = mutableListOf<String>()
            val discCovers = mutableListOf<String>()
            val gaps = mutableListOf<String>()
            val strays = mutableListOf<String>()
            var names = 0
            var pushed = 0
            val report = StringBuilder("map lang fs: names; no free place in the layout; most stepped aside on one board (no free place / with a place); under a piece per state (none-main-last-middle..-main+dislodged-last+dislodged); below own piece (cases); token/ring covers; disc covers; gap faults; ink gap below the piece dp min..max\n")
            val zooms = (44..80).map { it * 0.05f }.filter { ProvinceLabelLayout.alpha(it) >= SEEN_ALPHA }
            for (mapId in NameInk.maps) {
                val model = NameInk.model(mapId)
                val fitDp = NameInk.fitDp(model)
                val centres = model.json.anchors.sc.keys
                val anchors = model.json.anchors.unit
                val byProvince = anchors.entries.groupBy({ it.key.substringBefore('/') }, { Offset(it.value[0], it.value[1]) })
                val main = byProvince.mapValues { (id, l) -> anchors[id]?.let { Offset(it[0], it[1]) } ?: l.first() }
                val last = byProvince.mapValues { it.value.last() }
                // Coasts between the main anchor and the last one, of provinces with three or more nodes.
                val middles = byProvince.mapValues { (id, l) -> l.filter { it != main.getValue(id) && it != last.getValue(id) } }
                val middleStates = (0 until (middles.values.maxOfOrNull { it.size } ?: 0)).map { k ->
                    "middle${k + 1}" to (middles.mapValues { (id, m) -> if (m.isEmpty()) main.getValue(id) else m[minOf(k, m.lastIndex)] } to false)
                }
                // State name to (base province -> unit anchor, dislodged units at every node).
                val states = listOf("none" to (emptyMap<String, Offset>() to false), "main" to (main to false), "last" to (last to false)) + middleStates +
                    listOf("main+dislodged" to (main to true), "last+dislodged" to (last to true))
                for (fs in listOf(1f, 2f)) for ((lang, strs) in listOf("en" to NameInk.en, "ru" to NameInk.ru)) {
                    val row = "$mapId $lang fs=$fs"
                    val byId = model.json.provinces.associateBy { it.id }
                    val reqs = NameInk.requests(model, strs)
                    val placed = ProvinceLabelLayout.place(reqs, provinceLabelObstacles(model), model.width.toFloat(), model.height.toFloat(), fitDp, fs)
                    // Each name measured in the form it is drawn in ([LabelPlacement.form]).
                    val form = placed.associate { it.id to it.form }
                    val req = reqs.associate { it.id to it.withForm(form.getValue(it.id)) }
                    names += placed.size
                    val ink = placed.associate { p -> p.id to NameInk.inkEm(NameInk.text(mapId, byId.getValue(p.id), strs, p), req.getValue(p.id).sea, req.getValue(p.id).widthEm) }
                    var rowPushed = 0
                    val rowPieces = sortedSetOf<String>()
                    val rowDiscs = sortedSetOf<String>()
                    val rowGaps = sortedSetOf<String>()
                    var inkGapMin = Float.MAX_VALUE
                    var inkGapMax = -Float.MAX_VALUE
                    var rowAside = 0
                    var rowMoved = 0
                    val rowUnder = mutableListOf<Int>()
                    val rowUnderPieces = sortedSetOf<String>()
                    val rowUnderDiscs = sortedSetOf<String>()
                    for ((state, s) in states) {
                        val (unitAt, dislodged) = s
                        val board = unitAt.map { (id, at) -> LabelObstacle(at, id, if (id in centres) ObstacleKind.Ring else ObstacleKind.Token) } +
                            (if (!dislodged) emptyList() else anchors.keys.map { n -> LabelObstacle(Offset(anchors.getValue(n)[0], anchors.getValue(n)[1]), n.substringBefore('/'), ObstacleKind.Dislodged, model.dislodgedDirection(n)) })
                        val restBoard = ProvinceLabelLayout.restBoard(placed, board, unitAt, model.width.toFloat(), model.height.toFloat(), fitDp)
                        val rest = restBoard.names
                        val under = restBoard.underPiece
                        assertEquals(placed.map { it.id }, rest.map { it.id }, "$row $state: a name is missing")
                        rowAside = maxOf(rowAside, rest.count { it.place == NamePlace.NoRoomAside })
                        rowMoved = maxOf(rowMoved, rest.indices.count { rest[it].place == NamePlace.Moved && rest[it].center != placed[it].center })
                        rowUnder += under.size
                        for ((i, p) in rest.withIndex()) if (p.center != placed[i].center) {
                            val share = ProvinceLabelLayout.insideShare(req.getValue(p.id), p.center, p.size, p.angleDeg)
                            if (share < ProvinceLabelLayout.ASIDE_MIN_SHARE - 1e-3f) strays += "$row $state ${p.id}: ${"%.2f".format(share)} inside"
                        }
                        for (z in zooms) {
                            val tok = PieceSizes.TOKEN_DP * z.pow(PieceSizes.GROWTH) / (fitDp * z)
                            val dp = 1f / (fitDp * z)
                            val pieces = unitAt.map { (id, at) ->
                                val half = (if (id in centres) PieceSizes.RING_OUTER else 1f) * tok / 2f
                                Triple(id, at, half)
                            }
                            val discHalf = (PieceSizes.DISLODGED_RADIUS + PieceSizes.DISLODGED_STROKE / 2f) * tok
                            val discs = if (!dislodged) emptyList() else anchors.keys.mapNotNull { node -> dislodgedCenter(model, node, 1f, tok)?.let { node to it } }
                            for (p in rest) {
                                val unit = unitAt[p.id]
                                val below = ProvinceLabelLayout.shownAt(p, unit, z, fitDp)
                                val box = if (below != null) NameInk.box(ink.getValue(p.id), p.size, below, 0f) else NameInk.box(ink.getValue(p.id), p.size, p.center, p.angleDeg)
                                if (below != null && unit != null) {
                                    rowPushed++
                                    val bottom = unit.y + (if (p.id in centres) PieceSizes.RING_OUTER else 1f) * tok / 2f
                                    val top = below.y - LINE_EM * p.size / 2f
                                    if (top < bottom - 0.01f || top > bottom + dp + 0.01f) rowGaps += "$state ${p.id} at ${"%.2f".format(z)}x: top ${"%.2f".format((top - bottom) / dp)} dp below the piece"
                                    val inkGap = (box.cy - box.ey - bottom) / dp
                                    inkGapMin = minOf(inkGapMin, inkGap)
                                    inkGapMax = maxOf(inkGapMax, inkGap)
                                }
                                // Only a name with no clear spot near may stay under a piece.
                                val faults = if (p.id in under) rowUnderPieces else rowPieces
                                val discFaults = if (p.id in under) rowUnderDiscs else rowDiscs
                                for ((id, at, half) in pieces) if (box.overlapsSquare(at, half)) faults += "$state ${p.id}~$id"
                                for ((node, at) in discs) if (box.overlapsSquare(at, discHalf)) discFaults += "$state ${p.id}~$node"
                            }
                        }
                    }
                    pushed += rowPushed
                    pieceCovers += rowPieces.map { "$row $it" }
                    discCovers += rowDiscs.map { "$row $it" }
                    gaps += rowGaps.map { "$row $it" }
                    val noRoom = placed.count { it.place == NamePlace.NoRoom }
                    val aside = rowAside
                    val inkGaps = if (inkGapMin == Float.MAX_VALUE) "-" else "${"%.2f".format(inkGapMin)}..${"%.2f".format(inkGapMax)}"
                    report.append(
                        "$row: ${placed.size}; $noRoom; $aside / $rowMoved; ${rowUnder.joinToString("-")}; $rowPushed; " +
                            "${rowPieces.size + rowUnderPieces.size} of which ${rowPieces.size} not under a piece ${rowPieces.take(6)}; " +
                            "${rowDiscs.size + rowUnderDiscs.size} of which ${rowDiscs.size} not under a piece ${rowDiscs.take(6)}; ${rowGaps.size}; $inkGaps\n",
                    )
                }
            }
            File("build/reports").mkdirs()
            File("build/reports/province-names-clearance.txt").writeText(report.toString())
            println(report)
            return Audit(names, zooms.size, pushed, pieceCovers, discCovers, gaps, strays)
        }
    }
}
