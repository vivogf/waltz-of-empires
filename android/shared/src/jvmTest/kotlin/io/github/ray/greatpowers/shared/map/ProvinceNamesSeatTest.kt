package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import kotlin.math.pow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Province names on the board at rest (android spec §2, queue 8 «names»): a name whose province
 * holds a unit sits on its token's axis, below it or above; an empty supply centre's name sits
 * under its dot; a fleet on a split coast takes its name to the coast it stands on; no name the
 * map draws touches a piece unless no clear place is left for it, and then it is never hidden but
 * stands under the pieces ([NamePlace.Covered]); a tight name takes its short form.
 *
 * The pieces are measured here as the map draws them ([BoardInk]), not from the layout's own
 * reach, and the names by their real glyph ink with the halo ([NameInk]).
 */
class ProvinceNamesSeatTest {
    private val model = NameInk.model("classical")
    private val fitDp = NameInk.fitDp(model)
    private val start = ShippedMap.start

    /** One dp on screen at [zoom], in map pixels. */
    private fun dp(zoom: Float) = 1f / (fitDp * zoom)

    @Test
    fun anOccupiedProvincesNameSitsOnItsTokensAxis() {
        for (lang in LANGS) for (fs in FONT_SCALES) {
            val b = BoardInk.rest(model, lang, fs, start.units.map { it.province }, emptyList())
            for (u in start.units) {
                val id = u.province.substringBefore('/')
                val p = b.names.single { it.id == id }
                val at = model.unitAnchor(u.province)!!
                assertEquals(NamePlace.Seated, p.place, "$lang fs$fs $id: seated on its unit")
                assertTrue(abs(p.center.x - at.x) <= dp(4f), "$lang fs$fs $id: name x ${p.center.x}, token x ${at.x}")
                assertEquals(0f, p.angleDeg, "$lang fs$fs $id: level")
            }
        }
    }

    @Test
    fun anEmptyCentresNameSitsUnderItsDot() {
        val dot = model.json.anchors.sc.getValue("ser").let { Offset(it[0], it[1]) }
        for (lang in LANGS) for (fs in FONT_SCALES) {
            val b = BoardInk.rest(model, lang, fs, start.units.map { it.province }, emptyList())
            val p = b.names.single { it.id == "ser" }
            assertEquals(NamePlace.Seated, p.place, "$lang fs$fs: Serbia is seated on its dot")
            assertTrue(abs(p.center.x - dot.x) <= dp(4f), "$lang fs$fs: Serbia's name and dot on one axis")
            val ink = b.ink(p)
            assertTrue(ink.cy - ink.ey > dot.y, "$lang fs$fs: Serbia's name below its dot")
        }
    }

    @Test
    fun hollandsDotIsNeverInsideItsName() {
        // Before: at 4× the dot stood in the middle of "Holland" (owner report, queue 8).
        val dot = model.json.anchors.sc.getValue("hol").let { Offset(it[0], it[1]) }
        for (lang in LANGS) for (fs in FONT_SCALES) {
            val b = BoardInk.rest(model, lang, fs, start.units.map { it.province }, emptyList())
            val p = b.names.single { it.id == "hol" }
            for (z in ZOOMS) assertTrue(!b.ink(p).touchesDisc(dot, BoardInk.dotRadius(z, fitDp)), "$lang fs$fs ${z}x: the Holland dot touches its name")
        }
    }

    @Test
    fun aFleetOnASplitCoastTakesItsNameToThatCoast() {
        val fleet = start.units.single { it.province.startsWith("stp/") }
        val at = model.unitAnchor(fleet.province)!!
        val req = NameInk.requests(model, NameInk.en).single { it.id == "stp" }
        for (lang in LANGS) for (fs in FONT_SCALES) {
            val b = BoardInk.rest(model, lang, fs, start.units.map { it.province }, emptyList())
            val p = b.names.single { it.id == "stp" }
            assertTrue(abs(p.center.x - at.x) <= dp(4f), "$lang fs$fs: the St Petersburg name is not on the fleet's axis")
            // Just below or above the fleet: within its piece and a line of the name.
            val near = PieceSizes.TOKEN_DP * 3.4f.pow(PieceSizes.GROWTH) * dp(3.4f) + 2f * LINE_EM * p.size
            assertTrue(abs(p.center.y - at.y) <= near, "$lang fs$fs: the St Petersburg name is ${abs(p.center.y - at.y)} px from the fleet")
            assertTrue((p.center - req.centre!!).getDistance() > near, "$lang fs$fs: the name stayed at the province's middle")
        }
    }

    @Test
    fun noShownNameTouchesAPiece() {
        val boards = listOf(start.units.map { it.province } to emptyList<String>()) + BoardInk.boards(model, 120, 8)
        val bad = ArrayList<String>()
        for (lang in LANGS) for (fs in FONT_SCALES) {
            val layout = BoardInk.layout(model, lang, fs)
            for ((k, board) in boards.withIndex()) {
                val b = BoardInk.rest(layout, board.first, board.second)
                for (z in ZOOMS) bad += b.touching(z).map { "$lang fs$fs board $k ${z}x $it" }
            }
        }
        assertTrue(bad.isEmpty(), "names touching a piece (${bad.size}):\n" + bad.take(40).joinToString("\n"))
    }

    @Test
    fun aTightNameTakesItsShortFormOrStaysUnderThePieces() {
        val boards = listOf(start.units.map { it.province } to emptyList<String>()) + BoardInk.boards(model, 120, 8)
        val strays = ArrayList<String>()
        var short = 0
        var covered = 0
        val coveredIds = HashMap<String, Int>()
        for (lang in LANGS) for (fs in FONT_SCALES) {
            val layout = BoardInk.layout(model, lang, fs)
            for (board in boards) {
                val b = BoardInk.rest(layout, board.first, board.second)
                for ((i, p) in b.names.withIndex()) {
                    val was = layout.placed[i]
                    if (p.place == NamePlace.Covered) {
                        covered++
                        coveredIds.merge("$lang fs$fs ${p.id} ${was.place}", 1, Int::plus)
                        continue
                    }
                    if (p.form != was.form) {
                        assertEquals(was.spare, p.form, "${p.id}: only its spare form")
                        short++
                    }
                    // A seated name stands on its piece's axis, as the old name below its own unit did, over the
                    // sea for a unit on the coast: only names stepped aside keep the old share inside.
                    if (p.center == was.center || p.place == NamePlace.Seated) continue
                    val share = ProvinceLabelLayout.insideShare(layout.request(i).withForm(p.form), p.center, p.size, p.angleDeg)
                    if (share < ProvinceLabelLayout.ASIDE_MIN_SHARE - 1e-3f) strays += "$lang fs$fs ${p.id}: ${"%.2f".format(share)} inside"
                }
            }
        }
        println("under the pieces: " + coveredIds.entries.sortedByDescending { it.value }.take(30))
        println("seat test, classical ${boards.size} boards × ${LANGS.size} langs × ${FONT_SCALES.size} font scales: $short in a short form, $covered under the pieces")
        assertTrue(strays.isEmpty(), "names mostly outside their province (${strays.size}):\n" + strays.take(40).joinToString("\n"))
        // Hardly a name stays under the pieces: about one in 200 (179 of 36 300 on 2026-12-13).
        val shown = boards.size * LANGS.size * FONT_SCALES.size * model.json.provinces.size
        assertTrue(covered <= shown / 150, "$covered names under the pieces of $shown")
    }

    @Test
    fun noShownNameLiesMostlyInOtherLand() {
        // Before: on mid-game boards "Rome" sat 62–71 % in Venice and "Venice" 53–77 % in Tuscany
        // (review q8-names-adv F1); at text 200 % «Tyr.» stood under the pieces 63–79 % in Trieste
        // or Vienna, "Rome" 3 % in Rome and "Venice" 0 % in Venice (review q8-names-recheck F1, F2).
        // Measured by the letters' body, not the halo. Over the sea is fine: a fleet on the coast
        // holds its name there, on its axis; a name anywhere else keeps a quarter of it at home.
        val boards = listOf(start.units.map { it.province } to emptyList<String>()) + BoardInk.history() + BoardInk.boards(model, 120, 8)
        val bad = ArrayList<String>()
        for (lang in LANGS) for (fs in FONT_SCALES + 2f) {
            val layout = BoardInk.layout(model, lang, fs)
            for ((k, board) in boards.withIndex()) {
                val b = BoardInk.rest(layout, board.first, board.second)
                for (p in b.names) {
                    val (own, other) = layout.bodyShares(p)
                    if (other > HALF + 1e-3f) bad += "$lang fs$fs board $k ${p.id} (${p.place}): ${"%.2f".format(other)} in other land, own ${"%.2f".format(own)}"
                    else if (p.place != NamePlace.Seated && own < ProvinceLabelLayout.ASIDE_MIN_SHARE - 1e-3f) bad += "$lang fs$fs board $k ${p.id} (${p.place}): own ${"%.2f".format(own)}"
                }
            }
        }
        val by = bad.groupingBy { it.split(' ').let { w -> "${w[0]} ${w[1]} ${w[4]} ${w[5]}" } }.eachCount().entries.sortedByDescending { it.value }
        assertTrue(bad.isEmpty(), "names mostly off their province (${bad.size}): $by\n" + bad.take(40).joinToString("\n"))
    }

    @Test
    fun noShownNameLiesOnAnotherName() {
        // Before: on the Spring 1903 retreat board (dislodged units in Tyrolia and Venice) «Тироль»
        // stood under the pieces right over «Венеция» (ru, 130 %). Under a piece is the last
        // resort; on another name never.
        val boards = listOf(start.units.map { it.province } to emptyList<String>()) + BoardInk.history() + BoardInk.boards(model, 120, 8)
        val bad = ArrayList<String>()
        for (lang in LANGS) for (fs in FONT_SCALES + 2f) {
            val layout = BoardInk.layout(model, lang, fs)
            for ((k, board) in boards.withIndex()) {
                val names = BoardInk.rest(layout, board.first, board.second).names
                val ink = names.map { layout.ink(it) }
                for (a in names.indices) for (b in a + 1 until names.size) {
                    if (ink[a].overlaps(ink[b])) bad += "$lang fs$fs board $k ${names[a].id} (${names[a].place}) on ${names[b].id} (${names[b].place})"
                }
            }
        }
        val pairs = bad.groupingBy { it.split(' ').let { w -> "${w[0]} ${w[1]} ${w[4]}~${w[7]}" } }.eachCount().entries.sortedByDescending { it.value }
        assertTrue(bad.isEmpty(), "names on names (${bad.size}): $pairs\n" + bad.take(60).joinToString("\n"))
    }

    @Test
    fun aNameThatLeavesItsPieceStaysNearIt() {
        // A name with no clear place on its token's or dot's axis steps no farther than NEAR_DP
        // (32 dp at 4×) from it, measured to its glyph ink; under the pieces it may also stand
        // in its province, never farther than COVERED_DP. Review q8-names-scrutiny saw 75–138 dp
        // jumps; a NEAR_DP of 120 passed every test (review q8-names-recheck F3).
        val boards = listOf(start.units.map { it.province } to emptyList<String>()) + BoardInk.history() + BoardInk.boards(model, 120, 8)
        val centres = model.json.anchors.sc
        val bad = ArrayList<String>()
        var farMoved = 0f
        var farCovered = 0f
        for (lang in LANGS) for (fs in FONT_SCALES + 2f) {
            val layout = BoardInk.layout(model, lang, fs)
            for ((k, board) in boards.withIndex()) {
                val seatAt = HashMap<String, Offset>()
                for (n in board.first) seatAt[n.substringBefore('/')] = model.unitAnchor(n)!!
                for ((id, v) in centres) if (id !in seatAt) seatAt[id] = Offset(v[0], v[1])
                for (p in BoardInk.rest(layout, board.first, board.second).names) {
                    val seat = seatAt[p.id] ?: continue
                    if (p.place != NamePlace.Moved && p.place != NamePlace.Covered) continue
                    val d = distance(layout.ink(p), seat) / dp(ProvinceLabelLayout.MAX_LABEL_ZOOM)
                    val cap = if (p.place == NamePlace.Moved) NEAR_DP + MOVED_MARGIN_DP else COVERED_DP
                    if (p.place == NamePlace.Moved) farMoved = maxOf(farMoved, d) else farCovered = maxOf(farCovered, d)
                    if (d > cap) bad += "$lang fs$fs board $k ${p.id} (${p.place}): ${"%.1f".format(d)} dp from its piece"
                }
            }
        }
        println("farthest from its piece at 4×: moved ${"%.1f".format(farMoved)} dp, covered ${"%.1f".format(farCovered)} dp")
        assertTrue(bad.isEmpty(), "names far from their piece (${bad.size}):\n" + bad.take(40).joinToString("\n"))
    }

    /** How far [box] is from the point [p], in map pixels (0 inside it). */
    private fun distance(box: ProvinceLabelLayout.Box, p: Offset): Float {
        val dx = p.x - box.c.x
        val dy = p.y - box.c.y
        val u = abs(dx * box.ux + dy * box.uy) - box.hw
        val v = abs(-dx * box.uy + dy * box.ux) - box.hh
        return kotlin.math.hypot(maxOf(u, 0f), maxOf(v, 0f))
    }

    @Test
    fun noProvinceStaysUnderThePiecesOnManyBoards() {
        // The mean caps hide where the names under the pieces gather: Tuscany stood under them on
        // 39 % of boards at ru 130 % (review q8-names-recheck F5).
        val boards = listOf(start.units.map { it.province } to emptyList<String>()) + BoardInk.history() + BoardInk.boards(model, 120, 8)
        val bad = ArrayList<String>()
        for (lang in LANGS) for (fs in FONT_SCALES) {
            val layout = BoardInk.layout(model, lang, fs)
            val covered = HashMap<String, Int>()
            for (board in boards) for (p in BoardInk.rest(layout, board.first, board.second).names) {
                if (p.place == NamePlace.Covered) covered.merge(p.id, 1, Int::plus)
            }
            for ((id, n) in covered) if (n > boards.size * PROVINCE_COVERED) bad += "$lang fs$fs $id: under the pieces on $n of ${boards.size} boards"
        }
        assertTrue(bad.isEmpty(), bad.joinToString("\n"))
    }

    @Test
    fun aFullSeatBeatsAHangingSeatOfTheSameSizeUnlessItIsBlocked() {
        val dot = Offset(200f, 200f)
        val size = 20f
        val fit = 1f
        // The province narrows to the right below the dot. A label on its axis fits wholly
        // above the dot, while the right quarter of the same label hangs over the lower edge.
        val outline = intArrayOf(100, 70, 300, 70, 300, 200, 220, 200, 220, 330, 100, 330)
        val request = LabelRequest("test", dot, listOf(outline), 4f, false, emptyList())
        val placed = LabelPlacement(request.id, dot, 0f, size, NamePlace.Centre, request = request)
        val ownDot = LabelObstacle(dot, request.id, ObstacleKind.Mark)
        val reach = ProvinceLabelLayout.Reach(fit)
        fun seat(below: Boolean) = ProvinceLabelLayout.seatPivot(
            dot, dot.y - reach.mark, dot.y + reach.mark, reach.gap, size, below,
        )
        val above = seat(false)
        val below = seat(true)
        assertEquals(1f, ProvinceLabelLayout.bodyShareIn(request, request.widthEm, above, size, 0f))
        val lowerShare = ProvinceLabelLayout.bodyShareIn(request, request.widthEm, below, size, 0f)
        assertTrue(lowerShare >= ProvinceLabelLayout.ASIDE_SHARE && lowerShare < 1f)

        val clear = ProvinceLabelLayout.atRest(listOf(placed), listOf(ownDot), 400f, 400f, fit).single()
        assertEquals(NamePlace.Seated, clear.place)
        assertEquals(above, clear.center)

        val otherDot = LabelObstacle(above, "other", ObstacleKind.Mark)
        val blocked = ProvinceLabelLayout.atRest(listOf(placed), listOf(ownDot, otherDot), 400f, 400f, fit).single()
        assertEquals(NamePlace.Seated, blocked.place)
        assertEquals(below, blocked.center)
    }

    @Test
    fun aNameStandsBelowItsPieceWhereBelowIsClear() {
        // Before: on the 1901 board these stood above although the place below was clear and
        // mostly inside the province (review q8-names-scrutiny M2): a 90 % share above beat it.
        // Venice stays above its army: below it 66–77 % of the name lies in Tuscany. The full size
        // takes priority over a particular side for Marseilles and Sevastopol
        // ([aNameKeepsItsFullSizeAndGrowsAwayFromThePiece]).
        val units = start.units.map { it.province }
        for (lang in LANGS) {
            val b = BoardInk.rest(model, lang, 1f, units, emptyList())
            for (id in listOf("rum", "kie", "stp")) {
                val p = b.names.single { it.id == id }
                val node = units.firstOrNull { it.substringBefore('/') == id }
                val seat = node?.let { model.unitAnchor(it)!! } ?: model.json.anchors.sc.getValue(id).let { Offset(it[0], it[1]) }
                assertEquals(NamePlace.Seated, p.place, "$lang $id: seated")
                assertTrue(p.center.y > seat.y, "$lang $id: the name stands above its ${if (node != null) "token" else "dot"}")
            }
        }
    }

    @Test
    fun aNameKeepsItsFullSizeAndGrowsAwayFromThePiece() {
        // Before: "below first" put «Марсель» below its army at the smallest size and «Севастополь»
        // (text 130 %) at 42 px instead of 65 on 191 of 318 boards, though each fit whole above
        // (review q8-names-recheck F6). Below wins only among places of the same form and size.
        val units = start.units.map { it.province }
        for ((lang, fs, id) in listOf(Triple("ru", 1f, "mar"), Triple("ru", 1.3f, "sev"))) {
            val layout = BoardInk.layout(model, lang, fs)
            val own = layout.placed.single { it.id == id }
            val p = BoardInk.rest(layout, units, emptyList()).names.single { it.id == id }
            assertEquals(NamePlace.Seated, p.place, "$lang $fs $id: seated")
            assertEquals(own.form, p.form, "$lang $fs $id: its own form")
            val base = p.beforeGrowth ?: p
            assertEquals(own.size, base.size, "$lang $fs $id: keep full size when choosing the seat")
            if (id == "sev") {
                // Growth keeps the chosen side and the same distance from the edge of the token.
                val seat = requireNotNull(model.unitAnchor(id))
                assertEquals(own.size * (16f / 14f), p.size, 0.001f)
                assertEquals(seat.x, p.center.x)
                val direction = if (base.center.y > seat.y) 1f else -1f
                assertTrue((p.center.y - base.center.y) * direction > 0f)
                println("$id token=${seat.y}, base=${base.center.y}, grown=${p.center.y}")
                val prior = ProvinceLabelLayout.seatBox(requireNotNull(base.request), base.center, base.size)
                val grown = ProvinceLabelLayout.seatBox(requireNotNull(p.request), p.center, p.size)
                assertEquals(prior.cy - direction * prior.hh, grown.cy - direction * grown.hh, 0.001f, "gap to fleet")
            } else {
                assertEquals(own.size, p.size, "$lang $fs $id: its own size")
            }
        }
    }

    @Test
    fun aNameTakesItsSmallerSizeBeforeItsShortForm() {
        val units = start.units.map { it.province }
        fun check(board: MapModel, lang: String, fs: Float, id: String) {
            val layout = BoardInk.layout(board, lang, fs)
            val own = layout.placed.single { it.id == id }
            val p = BoardInk.rest(layout, units, emptyList()).names.single { it.id == id }
            assertTrue(p.place != NamePlace.Covered, "$lang $fs $id: ${p.place}")
            assertTrue(p.size < own.size, "$lang $fs $id: smaller than its own size")
            assertEquals(own.form, p.form, "$lang $fs $id: its own form")
        }

        // The old Danish landing is a tight seat. Preserve it as a test case
        // even when the shipped dot moves to a less cramped spot.
        val tightDenmark = MapModel(
            model.json.copy(anchors = model.json.anchors.copy(sc = model.json.anchors.sc + ("den" to listOf(1599.5f, 1826.1f)))),
            model.mapId,
        )
        check(tightDenmark, "ru", 1f, "den")
        check(model, "en", 1.3f, "pic")
    }

    @Test
    fun denmarksNameFitsAtFullSizeBelowItsFreeCentre() {
        val layout = BoardInk.layout(model, "ru", 1f)
        val own = layout.placed.single { it.id == "den" }
        val rest = BoardInk.rest(layout, start.units.map { it.province }, emptyList())
        val p = rest.names.single { it.id == "den" }
        val dot = model.scAnchors().getValue("den")
        assertEquals(NamePlace.Seated, p.place)
        assertEquals(own.size, p.size)
        assertEquals(own.form, p.form)
        assertEquals(dot.x, p.center.x)
        assertTrue(p.center.y > dot.y)
        for (z in ZOOMS) assertTrue(rest.touching(z).none { it.startsWith("den~") }, "Denmark at ${z}×")
    }

    @Test
    fun aFleetsNameOverTheSeaTakesTheSideMoreInsideItsProvince() {
        // Brest's fleet has no place on its axis with half the name in Brittany. Above it 20 % of
        // «Брест» is in Brittany, below it 0 %: all over the sea. More inside wins over "below
        // first" (review q8-names-recheck, mutant "coast order").
        val units = start.units.map { it.province }
        val layout = BoardInk.layout(model, "ru", 1f)
        val p = BoardInk.rest(layout, units, emptyList()).names.single { it.id == "bre" }
        val seat = model.unitAnchor(units.single { it.substringBefore('/') == "bre" })!!
        assertEquals(NamePlace.Seated, p.place)
        assertTrue(p.center.y < seat.y, "bre: the name stands above its fleet")
    }

    @Test
    fun aNameNeighboursCrowdTakesItsShortFormRatherThanCover() {
        // Before: these hid on the 1901 board (review q8-names-scrutiny M1): crowding by other
        // names and pieces never gave a name its short form. At 200 % Piedmont and Tuscany are
        // already short and small in the layout; they stay under Marseilles' name and Rome's army.
        val units = start.units.map { it.province }
        val cases = listOf(Triple("en", 1.3f, "pic"), Triple("ru", 1.3f, "ruh")) +
            listOf("lvp", "sil").map { Triple("ru", 2f, it) }
        val bad = ArrayList<String>()
        for ((lang, fs, id) in cases) {
            val b = BoardInk.rest(model, lang, fs, units, emptyList())
            val p = b.names.single { it.id == id }
            if (p.place == NamePlace.Covered) bad += "$lang fs$fs $id: ${p.place}"
        }
        assertTrue(bad.isEmpty(), "crowded names with no clear place: $bad")
    }

    @Test
    fun aBoardReadsTheSeatsTheLayoutWorkedOut() {
        // The layout works out the places at each unit node and dot once; a board only reads them
        // (review q8-names-adv F6: working them out on every board took 0.39 ms instead of 0.11).
        val layout = BoardInk.layout(model, "ru", 1f)
        val boards = listOf(start.units.map { it.province } to emptyList<String>()) + BoardInk.history() + BoardInk.boards(model, 40, 3)
        val before = ProvinceLabelLayout.seatsWorkedOut
        for ((units, dislodged) in boards) BoardInk.rest(layout, units, dislodged)
        assertEquals(before, ProvinceLabelLayout.seatsWorkedOut, "seat places worked out on a board")
    }

    @Test
    fun theBoardAloneDecidesWhereANameStands() {
        // The pan offset is no input of atRest: the same board gives the same names, so a drag never moves them.
        val layout = BoardInk.layout(model, "ru", 1f)
        val units = start.units.map { it.province }
        val a = BoardInk.rest(layout, units, emptyList()).names
        val b = BoardInk.rest(layout, units.reversed(), emptyList()).names
        assertEquals(a.map { it.center to it.form }, b.map { it.center to it.form })
    }

    companion object {
        val LANGS = listOf("ru", "en")
        val FONT_SCALES = listOf(1f, 1.3f)

        /** Where the names start to show ([ProvinceLabelLayout.FADE_FROM]) and the largest zoom. */
        val ZOOMS = listOf(ProvinceLabelLayout.FADE_FROM, ProvinceLabelLayout.MAX_LABEL_ZOOM)

        /** No other land province may hold more than half of a name. */
        const val HALF = 0.5f

        /**
         * How far a name may step from its piece, in dp at 4×: the spec's value, not the layout's
         * [ProvinceLabelLayout.NEAR_DP], so a change there has to change this too.
         */
        const val NEAR_DP = 32f

        /**
         * How far past [NEAR_DP] a moved name's glyph ink may reach from its
         * piece: the layout measures a padded box, the ink differs by a few dp.
         */
        const val MOVED_MARGIN_DP = 8f

        /** The share of boards on which one province's name may stand under the pieces, text 100 % and 130 %. */
        const val PROVINCE_COVERED = 0.2

        /** How far from its piece a name under the pieces may stand, in dp at 4× (measured at most 25 on 2026-12-13). */
        const val COVERED_DP = 40f
    }
}

/**
 * Boards and pieces as the map draws them ([MapView], [drawUnitToken], [drawScBadge]), for the
 * name tests: the token square, its colour-blind mark, a badge as large as the human's own
 * centre's, the empty centres' dots with the own ring and the dislodged discs.
 */
internal object BoardInk {
    /** The static layout of [model] in [lang] at font scale [fs] on the audit fit ([NameInk.fitDp]). */
    class Layout(
        val model: MapModel,
        val lang: String,
        val requests: List<LabelRequest>,
        val placed: List<LabelPlacement>,
        private val boardLabels: MapLabelTexts? = null,
        val fitDp: Float = NameInk.fitDp(model),
    ) {
        private val byId = model.json.provinces.associateBy { it.id }
        private val reqOf = requests.associateBy { it.id }

        fun request(i: Int) = reqOf.getValue(placed[i].id)

        private val land = requests.filter { !it.sea }.map { it to bounds(it.rings) }

        /**
         * The shares of [p]'s name body ([ProvinceLabelLayout.bodyShareIn]: its letters, not the
         * halo) inside its own province and inside all other land provinces together.
         */
        fun bodyShares(p: LabelPlacement): Pair<Float, Float> {
            val own = reqOf.getValue(p.id)
            val w = own.widthOf(p.form)
            val reach = (w / 2f + 1f) * p.size
            val other = land.filter { (o, b) ->
                o.id != p.id && p.center.x + reach > b[0] && p.center.x - reach < b[2] && p.center.y + reach > b[1] && p.center.y - reach < b[3]
            }.sumOf { (o, _) -> ProvinceLabelLayout.bodyShareIn(o, w, p.center, p.size, p.angleDeg).toDouble() }.toFloat()
            return ProvinceLabelLayout.bodyShareIn(own, w, p.center, p.size, p.angleDeg) to other
        }

        private fun bounds(rings: List<IntArray>): FloatArray {
            val b = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
            for (ring in rings) for (k in 0 until ring.size / 2) {
                val x = ring[2 * k].toFloat()
                val y = ring[2 * k + 1].toFloat()
                b[0] = minOf(b[0], x); b[1] = minOf(b[1], y); b[2] = maxOf(b[2], x); b[3] = maxOf(b[3], y)
            }
            return b
        }

        /** The real ink box of [p], in the form it draws ([LabelPlacement.form]). */
        fun ink(p: LabelPlacement): ProvinceLabelLayout.Box {
            val r = reqOf.getValue(p.id).withForm(p.form)
            val province = byId.getValue(p.id)
            val text = if (boardLabels == null) {
                NameInk.text(model.mapId, province, if (lang == "en") NameInk.en else NameInk.ru, p)
            } else {
                (listOf(boardLabels.drawnProvince(province)) + boardLabels.shorterProvince(province))[p.form]
            }
            return NameInk.box(NameInk.inkEm(text, r.sea, r.widthEm, model.mapId), p.size, p.center, p.angleDeg)
        }
    }

    fun layout(model: MapModel, lang: String, fs: Float): Layout {
        val reqs = NameInk.requests(model, if (lang == "en") NameInk.en else NameInk.ru)
        return Layout(model, lang, reqs, ProvinceLabelLayout.place(reqs, provinceLabelObstacles(model), model.width.toFloat(), model.height.toFloat(), NameInk.fitDp(model), fs))
    }

    /** A board at rest: the names [ProvinceLabelLayout.atRest] gives for [units] and [dislodged] (nodes). */
    class Rest(val layout: Layout, val units: List<String>, val dislodged: List<String>, val names: List<LabelPlacement>) {
        fun ink(p: LabelPlacement) = layout.ink(p)

        /** The shown names that touch a piece at [zoom], as "name~piece". */
        fun touching(zoom: Float): List<String> {
            val model = layout.model
            val fitDp = layout.fitDp
            val tok = PieceSizes.TOKEN_DP * PieceSizes.screenScale(zoom) / (fitDp * zoom)
            val mark = PieceSizes.MARK_DP * PieceSizes.screenScale(zoom) / (fitDp * zoom)
            val centres = model.json.anchors.sc
            val held = units.mapTo(HashSet()) { it.substringBefore('/') }
            val out = ArrayList<String>()
            for (p in names) {
                if (p.place == NamePlace.Covered) continue
                val box = ink(p)
                for (n in units) {
                    val at = model.unitAnchor(n)!!
                    if (box.overlapsSquare(at, tok / 2f)) out += "${p.id}~token $n"
                    val cb = Offset(at.x + PieceSizes.POWER_MARK_AT * tok, at.y - PieceSizes.POWER_MARK_AT * tok)
                    if (box.touchesDisc(cb, PieceSizes.POWER_MARK_RADIUS * 1.08f * tok)) out += "${p.id}~mark $n"
                    if (n.substringBefore('/') in centres && box.touchesDisc(scBadgeCentre(at, tok), scBadgeRadius(mark, own = true))) out += "${p.id}~badge $n"
                }
                for (n in dislodged) {
                    val at = dislodgedCenter(model, n, 1f, tok)!!
                    if (box.touchesDisc(at, (PieceSizes.DISLODGED_RADIUS + PieceSizes.DISLODGED_STROKE / 2f) * tok)) out += "${p.id}~disc $n"
                }
                for ((n, v) in centres) if (n !in held && box.touchesDisc(Offset(v[0], v[1]), mark * PieceSizes.MARK_OWN)) out += "${p.id}~dot $n"
            }
            return out
        }
    }

    fun rest(layout: Layout, units: List<String>, dislodged: List<String>): Rest {
        val m = layout.model
        val names = ProvinceLabelLayout.atRest(layout.placed, boardPieces(m, units, dislodged), m.width.toFloat(), m.height.toFloat(), layout.fitDp)
        return Rest(layout, units, dislodged, names)
    }

    fun rest(model: MapModel, lang: String, fs: Float, units: List<String>, dislodged: List<String>) = rest(layout(model, lang, fs), units, dislodged)

    /**
     * The boards of a whole bot game of the web version (`results/web-classical-history.json`):
     * units and dislodged units (nodes) after each step.
     */
    fun history(): List<Pair<List<String>, List<String>>> {
        val text = BoardInk::class.java.getResource("/results/web-classical-history.json")!!.readText()
        return Json.parseToJsonElement(text).jsonObject.getValue("steps").jsonArray.map { step ->
            val st = step.jsonObject.getValue("state").jsonObject
            fun nodes(key: String) = st.getValue(key).jsonArray.map { it.jsonObject.getValue("province").jsonPrimitive.content }
            nodes("units") to nodes("dislodged")
        }
    }

    /** The radius of an empty centre's dot at [zoom] with the human's own ring, in map pixels. */
    fun dotRadius(zoom: Float, fitDp: Float) = PieceSizes.MARK_DP * PieceSizes.MARK_OWN * zoom.pow(PieceSizes.GROWTH) / (fitDp * zoom)

    /**
     * [count] seeded boards of [model]: a unit on a random node of 40 % of the provinces that have
     * unit nodes, 0 to 3 of them dislodged.
     */
    fun boards(model: MapModel, count: Int, seed: Int): List<Pair<List<String>, List<String>>> {
        val rnd = Random(seed)
        val nodes = model.json.anchors.unit.keys.groupBy { it.substringBefore('/') }
        val provinces = nodes.keys.sorted()
        return List(count) {
            val held = provinces.shuffled(rnd).take(Math.round(0.4 * provinces.size).toInt())
            val units = held.map { p -> nodes.getValue(p).random(rnd) }
            val dislodged = held.shuffled(rnd).take(rnd.nextInt(0, 4)).map { p -> nodes.getValue(p).random(rnd) }
            units to dislodged
        }
    }
}
