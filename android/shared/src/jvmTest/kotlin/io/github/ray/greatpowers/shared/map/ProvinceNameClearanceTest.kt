package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import java.io.File
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Architecture §2.4 rules 9 and 10 with the board at rest of android spec §2 (queue 8): no shown
 * province name touches a unit token, its colour-blind mark, a supply-centre badge, a dislodged
 * unit's pink disc or an empty centre's dot at any zoom from where names show to 4× ([SEEN_ALPHA]);
 * a name with no such place stays under the pieces ([NamePlace.Covered]); a name its province's unit or empty
 * centre seats ([NamePlace.Seated]) stands on that piece's axis just below or above it.
 *
 * The audit checks every shipped map in en and ru at font scale 1 and 2, in steps of 0.05 zoom,
 * in these unit states: no units; a unit on every province's main anchor; a unit on every
 * province's last node (a coast); a unit on a middle coast of every province with three or more
 * unit nodes (one state per middle coast); main and last again with a dislodged unit at every
 * unit node as well. Pieces as the map draws them ([BoardInk]); names as the Skia ink boxes with
 * the halo ([NameInk]), in the form and at the size [ProvinceLabelLayout.atRest] gives. A name
 * stepped aside keeps [ProvinceLabelLayout.ASIDE_MIN_SHARE] of its box in its province.
 *
 * Writes build/reports/province-names-clearance.txt.
 */
class ProvinceNameClearanceTest {
    @Test
    fun noShownNameTouchesAPiece() {
        val a = audit
        assertTrue(a.names > 0 && a.zooms > 0, "nothing checked")
        assertTrue(a.pieceCovers.isEmpty(), "pieces over shown names (${a.pieceCovers.size}):\n" + a.pieceCovers.take(60).joinToString("\n"))
    }

    @Test
    fun noDislodgedDiscCoversAName() {
        val a = audit
        assertTrue(a.discCovers.isEmpty(), "dislodged discs over shown names (${a.discCovers.size}):\n" + a.discCovers.take(60).joinToString("\n"))
    }

    @Test
    fun aNameThatStepsAsideStaysInItsProvince() {
        val a = audit
        assertTrue(a.strays.isEmpty(), "stepped-aside names mostly outside their province (${a.strays.size}):\n" + a.strays.take(60).joinToString("\n"))
    }

    @Test
    fun aSeatedNameStandsJustBelowOrAboveItsPiece() {
        val a = audit
        assertTrue(a.pushed > 0, "no name was seated: the check saw nothing")
        assertTrue(a.gaps.isEmpty(), "seated names off their piece (${a.gaps.size}):\n" + a.gaps.take(60).joinToString("\n"))
    }

    private val fitDp = 0.1f

    private fun rect(x0: Int, y0: Int, x1: Int, y1: Int) = intArrayOf(x0, y0, x1, y0, x1, y1, x0, y1)

    /** The name box the layout reserves, wide enough for [widthEm] and the halo, at a share of [size]. */
    private fun nameBox(p: LabelPlacement, widthEm: Float, at: Offset = p.center) =
        ProvinceLabelLayout.Box(at, (widthEm + HALO_EM) * p.size / 2f, (LINE_EM / 2f) * p.size, p.angleDeg)

    /** A level strip about half as high as a 4 em name at the smallest size: it has no free place. */
    private fun narrow() = LabelRequest("t", Offset.Zero, listOf(rect(1000, 1000, 1600, 1020)), 4f, sea = false, ownUnits = emptyList())

    private fun tokenAt(z: Float) = PieceSizes.TOKEN_DP * z.pow(PieceSizes.GROWTH) / (fitDp * z)

    /** The badge of a unit on a supply centre at [at], as large as the human's own centre's, at [z]. */
    private fun badgeAt(at: Offset, z: Float) = scBadgeCentre(at, tokenAt(z)) to scBadgeRadius(PieceSizes.MARK_DP * z.pow(PieceSizes.GROWTH) / (fitDp * z), own = true)

    @Test
    fun theBadgeOfAnotherProvincesUnitKeepsTheNameClear() {
        // Was a K3 ring square; the badge reaches 13.2 dp left and 12.3 dp down, beyond the token (queue 8).
        val r = LabelRequest("a", Offset.Zero, listOf(rect(0, 0, 4000, 1000)), 4f, sea = false, ownUnits = emptyList())
        val c = r.centre!!
        val free = ProvinceLabelLayout.place(listOf(r), emptyList(), 5000f, 5000f, fitDp).single()
        val box = nameBox(free, 4f)
        // A unit of "b" on its centre above and right of the name: its token clears the name, its badge
        // at the token's bottom left (radius 0.45 token) not.
        val z = ProvinceLabelLayout.CLEAR_ZOOM
        val unit = Offset(c.x + box.hw + 0.6f * tokenAt(z), c.y - box.hh - 0.55f * tokenAt(z))
        assertTrue(!box.overlapsSquare(unit, tokenAt(z) / 2f), "the setup: the token alone is clear of the name")
        val (bc, br) = badgeAt(unit, z)
        assertTrue(box.touchesDisc(bc, br), "the setup: the badge touches the name at its centre")
        val p = ProvinceLabelLayout.place(listOf(r), listOf(LabelObstacle(unit, "b", ObstacleKind.Ring)), 5000f, 5000f, fitDp).single()
        for (zz in listOf(z, ProvinceLabelLayout.MAX_LABEL_ZOOM)) {
            val (c2, r2) = badgeAt(unit, zz)
            assertTrue(!nameBox(p, 4f).touchesDisc(c2, r2), "at ${zz}x the name ${p.center} touches the badge at $c2")
        }
    }

    @Test
    fun anOwnUnitSeatsItsNameJustBelowItAtEveryZoom() {
        val r0 = LabelRequest("a", Offset.Zero, listOf(rect(0, 0, 4000, 4000)), 4f, sea = false, ownUnits = emptyList())
        val c = r0.centre!!
        val r = LabelRequest("a", Offset.Zero, r0.rings, 4f, sea = false, ownUnits = listOf(c), ring = true)
        val placed = ProvinceLabelLayout.place(listOf(r), listOf(LabelObstacle(c, "a", ObstacleKind.Ring)), 5000f, 5000f, fitDp)
        val p = ProvinceLabelLayout.atRest(placed, listOf(LabelObstacle(c, "a", ObstacleKind.Ring)), 5000f, 5000f, fitDp).single()
        assertEquals(NamePlace.Seated, p.place)
        assertEquals(c.x, p.center.x, "on the token's axis: the badge does not move it")
        assertEquals(0f, p.angleDeg)
        val box = NameInk.box(floatArrayOf(-2f - HALO_EM / 2f, -CAP_EM / 2f - HALO_EM / 2f, 2f + HALO_EM / 2f, CAP_EM / 2f + HALO_EM / 2f), p.size, p.center, 0f)
        fun bottom(z: Float) = badgeAt(c, z).let { (bc, br) -> maxOf(c.y + tokenAt(z) / 2f, bc.y + br) }
        val top = box.cy - box.ey
        // Just below where names start to show: the gap and the layout's room for accents over the capitals.
        val near = bottom(ProvinceLabelLayout.CLEAR_ZOOM) + ProvinceLabelLayout.SEAT_GAP_DP / (fitDp * ProvinceLabelLayout.CLEAR_ZOOM) + SEAT_SLACK_EM * p.size
        assertTrue(top <= near, "the name top $top, more than just below the piece ($near)")
        for (z in (68..80).map { it * 0.05f }) assertTrue(top >= bottom(z), "at ${z}x the name top $top, piece bottom ${bottom(z)}")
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
        val moved = ProvinceLabelLayout.atRest(placed, listOf(LabelObstacle(anchor, "a", ObstacleKind.Dislodged, dir)), 5000f, 5000f, fitDp).single()
        assertEquals(NamePlace.Moved, moved.place)
        assertEquals(p.size, moved.size)
        assertTrue(ProvinceLabelLayout.insideShare(r, moved.center, moved.size, moved.angleDeg) >= ProvinceLabelLayout.ASIDE_MIN_SHARE - 1e-3f, "the name left its province")
        val box = NameInk.box(floatArrayOf(-2f - HALO_EM / 2f, -0.6f, 2f + HALO_EM / 2f, 0.6f), moved.size, moved.center, moved.angleDeg)
        for (z in (68..80).map { it * 0.05f }) {
            val t = tokenAt(z)
            val disc = anchor + dir * (PieceSizes.DISLODGED_SHIFT * t)
            val half = (PieceSizes.DISLODGED_RADIUS + PieceSizes.DISLODGED_STROKE / 2f) * t
            assertTrue(!box.overlapsSquare(disc, half), "at ${z}x the disc at $disc covers the name at ${moved.center}")
        }
        // With the disc gone the name returns to its place and can use the spare space.
        val back = ProvinceLabelLayout.atRest(placed, emptyList(), 5000f, 5000f, fitDp).single()
        assertEquals(p.copy(size = p.size * ProvinceLabelLayout.FREE_GROWTH, beforeGrowth = p), back)
    }

    @Test
    fun aNameWithAPlaceStepsAsideClearOfTheOtherNames() {
        val r = LabelRequest("a", Offset.Zero, listOf(rect(0, 0, 4000, 1000)), 4f, sea = false, ownUnits = emptyList())
        val c = r.centre!!
        val alone = ProvinceLabelLayout.place(listOf(r), emptyList(), 5000f, 5000f, fitDp)
        val dir = Offset(1f, 0f)
        val disc = listOf(LabelObstacle(Offset(c.x - PieceSizes.DISLODGED_SHIFT * tokenAt(3f), c.y), "a", ObstacleKind.Dislodged, dir))
        val first = ProvinceLabelLayout.atRest(alone, disc, 5000f, 5000f, fitDp).single()
        assertEquals(NamePlace.Moved, first.place)
        // Another province's name of the same size where the first step would go.
        val rb = LabelRequest("b", Offset.Zero, listOf(rect(4500, 4500, 4600, 4600)), 4f, sea = false, ownUnits = emptyList())
        val b = LabelPlacement("b", first.center, 0f, first.size, NamePlace.Moved, request = rb)
        val rest = ProvinceLabelLayout.atRest(alone + b, disc, 5000f, 5000f, fitDp)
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
        val first = ProvinceLabelLayout.atRest(alone, disc, 5000f, 5000f, fitDp).single()
        // Another province's name so large that it meets the name at every spot it may step to.
        val rb = LabelRequest("b", Offset.Zero, listOf(rect(4500, 4500, 4600, 4600)), 4f, sea = false, ownUnits = emptyList())
        val b = LabelPlacement("b", c, 0f, 20f * first.size, NamePlace.Moved, request = rb)
        val rest = ProvinceLabelLayout.atRest(alone + b, disc, 5000f, 5000f, fitDp)
        assertEquals(first, rest[0], "not the first spot clear of the pieces")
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
        assertEquals(placed, ProvinceLabelLayout.atRest(placed, emptyList(), 5000f, 5000f, fitDp))
        // A token of "u" on the anchor: the name steps aside, clear of it, and is still shown.
        val moved = ProvinceLabelLayout.atRest(placed, listOf(LabelObstacle(c, "u", ObstacleKind.Token)), 5000f, 5000f, fitDp).single()
        assertEquals(NamePlace.NoRoomAside, moved.place)
        assertEquals(p.size, moved.size)
        assertTrue(ProvinceLabelLayout.insideShare(r, moved.center, moved.size, moved.angleDeg) >= ProvinceLabelLayout.ASIDE_MIN_SHARE - 1e-3f, "the name left its province")
        assertTrue(!nameBox(moved, 4f).overlapsSquare(c, tokenAt(ProvinceLabelLayout.CLEAR_ZOOM) / 2f), "the name ${moved.center} still touches the token at $c")
        // A dislodged disc beside the anchor counts too.
        val dir = Offset(1f, 0f)
        val anchor = Offset(c.x - PieceSizes.DISLODGED_SHIFT * tokenAt(3f), c.y)
        val aside = ProvinceLabelLayout.atRest(placed, listOf(LabelObstacle(anchor, "t", ObstacleKind.Dislodged, dir)), 5000f, 5000f, fitDp).single()
        assertEquals(NamePlace.NoRoomAside, aside.place)
    }

    @Test
    fun aNameWithNoClearPlaceNearItsProvinceIsDrawnUnderThePieces() {
        // A name is never hidden (owner, rule 10 of 15.11): with no clear place it stays where it
        // belongs, under the pieces (queue 8 review, decision on q8-names-adv F2).
        val r = narrow()
        val placed = ProvinceLabelLayout.place(listOf(r), emptyList(), 5000f, 5000f, fitDp)
        val p = placed.single()
        assertTrue(p.aside.isNotEmpty(), "no places to step to")
        // A token of another province on the centre and on every place the name may step to.
        val pieces = (p.aside + p.center).map { LabelObstacle(it, "u", ObstacleKind.Token) }
        val covered = ProvinceLabelLayout.atRest(placed, pieces, 5000f, 5000f, fitDp).single()
        assertEquals(NamePlace.Covered, covered.place)
        assertEquals(p.copy(place = NamePlace.Covered), covered, "not at its own place, form and size")
        // Every place it may step to keeps a share of the name in its province.
        for (at in p.aside) {
            val share = ProvinceLabelLayout.insideShare(r, at, p.size, p.angleDeg)
            assertTrue(share >= ProvinceLabelLayout.ASIDE_MIN_SHARE - 1e-3f, "aside place $at keeps only $share of the name inside")
        }
    }

    /** What the map audit found; strings name map, language, font scale, state, zoom and ids. */
    class Audit(val names: Int, val zooms: Int, val pushed: Int, val pieceCovers: List<String>, val discCovers: List<String>, val gaps: List<String>, val strays: List<String>)

    companion object {
        /** Below this alpha a name is not seen; from it on no piece may touch it. */
        const val SEEN_ALPHA = 0.05f

        val audit: Audit by lazy { runAudit() }

        private fun runAudit(): Audit {
            val pieceCovers = mutableListOf<String>()
            val discCovers = mutableListOf<String>()
            val gaps = mutableListOf<String>()
            val strays = mutableListOf<String>()
            var names = 0
            var pushed = 0
            val report = StringBuilder("map lang fs: names; no free place in the layout; most stepped aside on one board (no free place / with a place); covered per state (none-main-last-middle..-main+dislodged-last+dislodged); seated; piece covers; disc covers; gap faults; ink gap to the piece at ${ProvinceLabelLayout.CLEAR_ZOOM}x dp min..max\n")
            val zooms = (68..80).map { it * 0.05f }.filter { ProvinceLabelLayout.alpha(it) >= SEEN_ALPHA }
            for (mapId in NameInk.maps) {
                val model = NameInk.model(mapId)
                val nodes = model.json.anchors.unit.keys.groupBy { it.substringBefore('/') }
                val main = nodes.mapValues { (id, l) -> if (id in model.json.anchors.unit) id else l.first() }
                val last = nodes.mapValues { it.value.last() }
                // Coasts between the main anchor and the last one, of provinces with three or more nodes.
                val middles = nodes.mapValues { (id, l) -> l.filter { it != main.getValue(id) && it != last.getValue(id) } }
                val middleStates = (0 until (middles.values.maxOfOrNull { it.size } ?: 0)).map { k ->
                    "middle${k + 1}" to (middles.map { (id, m) -> if (m.isEmpty()) main.getValue(id) else m[minOf(k, m.lastIndex)] } to false)
                }
                // State name to (unit nodes, dislodged units at every node).
                val states = listOf("none" to (emptyList<String>() to false), "main" to (main.values.toList() to false), "last" to (last.values.toList() to false)) + middleStates +
                    listOf("main+dislodged" to (main.values.toList() to true), "last+dislodged" to (last.values.toList() to true))
                for (fs in listOf(1f, 2f)) for (lang in listOf("en", "ru")) {
                    val row = "$mapId $lang fs=$fs"
                    val layout = BoardInk.layout(model, lang, fs)
                    val placed = layout.placed
                    val fitDp = layout.fitDp
                    names += placed.size
                    var rowPushed = 0
                    val rowPieces = sortedSetOf<String>()
                    val rowDiscs = sortedSetOf<String>()
                    val rowGaps = sortedSetOf<String>()
                    var inkGapMin = Float.MAX_VALUE
                    var inkGapMax = -Float.MAX_VALUE
                    var rowAside = 0
                    var rowMoved = 0
                    val rowCovered = mutableListOf<Int>()
                    for ((state, s) in states) {
                        val (units, dislodged) = s
                        val b = BoardInk.rest(layout, units, if (dislodged) model.json.anchors.unit.keys.toList() else emptyList())
                        val rest = b.names
                        assertEquals(placed.map { it.id }, rest.map { it.id }, "$row $state: a name is missing")
                        rowAside = maxOf(rowAside, rest.count { it.place == NamePlace.NoRoomAside })
                        rowMoved = maxOf(rowMoved, rest.count { it.place == NamePlace.Moved })
                        rowCovered += rest.count { it.place == NamePlace.Covered }
                        // A seated name stands on its piece's axis, over the sea for a unit on the coast (ProvinceNamesSeatTest).
                        for ((i, p) in rest.withIndex()) if (p.place != NamePlace.Covered && p.place != NamePlace.Seated && p.center != placed[i].center) {
                            val share = ProvinceLabelLayout.insideShare(layout.request(i).withForm(p.form), p.center, p.size, p.angleDeg)
                            if (share < ProvinceLabelLayout.ASIDE_MIN_SHARE - 1e-3f) strays += "$row $state ${p.id}: ${"%.2f".format(share)} inside"
                        }
                        for (z in zooms) for (t in b.touching(z)) (if ("~disc " in t) rowDiscs else rowPieces) += "$state ${"%.2f".format(z)}x $t"
                        // Seated names: on their piece's axis, just below or above it where names start to show.
                        val z = ProvinceLabelLayout.CLEAR_ZOOM
                        val tok = ProvinceLabelLayout.tokenMap(z, fitDp)
                        val mark = PieceSizes.MARK_DP * z.pow(PieceSizes.GROWTH) / (fitDp * z)
                        val dp = 1f / (fitDp * z)
                        val unitOf = units.associate { it.substringBefore('/') to model.unitAnchor(it)!! }
                        for (p in rest) if (p.place == NamePlace.Seated) {
                            rowPushed++
                            val unit = unitOf[p.id]
                            val at = unit ?: model.json.anchors.sc.getValue(p.id).let { Offset(it[0], it[1]) }
                            val (top, bottom) = if (unit != null) {
                                val badge = if (p.id in model.json.anchors.sc) scBadgeCentre(at, tok).let { it.y + scBadgeRadius(mark, own = true) } else at.y
                                (at.y - PieceSizes.REACH_MARK * tok) to maxOf(at.y + tok / 2f, badge)
                            } else (at.y - mark * PieceSizes.MARK_OWN) to (at.y + mark * PieceSizes.MARK_OWN)
                            val box = b.ink(p)
                            val gap = if (box.cy > at.y) (box.cy - box.ey - bottom) / dp else (top - box.cy - box.ey) / dp
                            inkGapMin = minOf(inkGapMin, gap)
                            inkGapMax = maxOf(inkGapMax, gap)
                            if (kotlin.math.abs(p.center.x - at.x) > dp || gap > ProvinceLabelLayout.SEAT_GAP_DP + 0.1f + SEAT_SLACK_EM * p.size / dp) rowGaps += "$state ${p.id}: ${"%.2f".format(gap)} dp off, x ${"%.2f".format((p.center.x - at.x) / dp)} dp"
                        }
                    }
                    pushed += rowPushed
                    pieceCovers += rowPieces.map { "$row $it" }
                    discCovers += rowDiscs.map { "$row $it" }
                    gaps += rowGaps.map { "$row $it" }
                    val noRoom = placed.count { it.place == NamePlace.NoRoom }
                    val inkGaps = if (inkGapMin == Float.MAX_VALUE) "-" else "${"%.2f".format(inkGapMin)}..${"%.2f".format(inkGapMax)}"
                    report.append(
                        "$row: ${placed.size}; $noRoom; $rowAside / $rowMoved; ${rowCovered.joinToString("-")}; $rowPushed; " +
                            "${rowPieces.size} ${rowPieces.take(6)}; ${rowDiscs.size} ${rowDiscs.take(6)}; ${rowGaps.size}; $inkGaps\n",
                    )
                }
            }
            File("build/reports").mkdirs()
            File("build/reports/province-names-clearance.txt").writeText(report.toString())
            println(report)
            return Audit(names, zooms.size, pushed, pieceCovers, discCovers, gaps, strays)
        }

        /**
         * How much further than [ProvinceLabelLayout.SEAT_GAP_DP] a seated name's ink may stand from its piece
         * where names start to show, in em: the layout's room for accents over the capitals and for
         * descenders, 0.35 em, which a name without them leaves empty.
         */
        const val SEAT_SLACK_EM = 0.35f
    }
}
