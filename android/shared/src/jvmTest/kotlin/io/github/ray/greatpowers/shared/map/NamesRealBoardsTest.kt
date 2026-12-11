package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import java.io.File
import kotlin.math.pow
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Province names on boards like those of a real game (architecture §2.4 rules 9 and 10, owner
 * decision 2026-11-15): [BOARDS] seeded boards per map, each with a unit on a random node of 40 %
 * of the provinces that have unit nodes and 0 to 3 of those units dislodged, on a random node of
 * their province. On every board no name is hidden; a piece covers a name only where the name has
 * no clear spot to step to; on classical a piece covers at most [CLASSICAL_COVERED] names per board
 * on average. Also the rule-10 counts of the static layout, which no longer reserves the dislodged
 * positions, and the time [ProvinceLabelLayout.atRest] takes.
 *
 * "Covered" means the name's ink box ([NameInk], halo included) overlaps a piece's square bounds
 * at one of [ZOOMS] where the name is seen ([ProvinceNameClearanceTest.SEEN_ALPHA]); its own unit
 * counts too.
 *
 * Writes build/reports/province-names-real-boards.txt.
 */
class NamesRealBoardsTest {
    @Test
    fun noNameIsHiddenOnARealBoard() {
        val r = results
        assertTrue(r.hidden.isEmpty(), "hidden names (${r.hidden.size}):\n" + r.hidden.take(40).joinToString("\n"))
    }

    @Test
    fun aPieceCoversAboutOneNameInTenClassicalBoards() {
        for (row in results.rows.filter { it.mapId == "classical" && it.fs == 1f }) {
            assertTrue(row.coveredMean <= CLASSICAL_COVERED, "${row.name}: ${"%.2f".format(row.coveredMean)} covered names per board, more than $CLASSICAL_COVERED")
        }
        // The crowded maps: about 9 per board in the experiment; a name must still step aside where it can.
        for (row in results.rows.filter { it.mapId in setOf("wwii", "civilwar", "atlanticcolonies") && it.fs == 1f }) {
            assertTrue(row.coveredMean <= CROWDED_COVERED, "${row.name}: ${"%.2f".format(row.coveredMean)} covered names per board, more than $CROWDED_COVERED")
        }
    }

    @Test
    fun aPieceCoversOnlyANameWithNoClearSpot() {
        val r = results
        assertTrue(r.covers.isEmpty(), "pieces over names that have a clear spot (${r.covers.size}):\n" + r.covers.take(40).joinToString("\n"))
    }

    @Test
    fun twoNamesSteppingAsideNeverLandOnEachOther() {
        val r = results
        assertTrue(r.landed.isEmpty(), "stepped-aside names over each other (${r.landed.size}):\n" + r.landed.take(40).joinToString("\n"))
    }

    @Test
    fun aSteppedAsideNameRarelyTouchesASupplyCentreMark() {
        // A name with a place takes a spot over a mark only where every spot clear of the pieces and
        // the other names touches one: 7 times on all these boards (57 before the marks counted).
        val r = results
        assertTrue(r.marked.size <= MARKED_STEPS, "stepped-aside names newly over a supply-centre mark (${r.marked.size}):\n" + r.marked.take(40).joinToString("\n"))
    }

    @Test
    fun aSteppedAsideNameStaysInItsProvince() {
        val r = results
        assertTrue(r.strays.isEmpty(), "stepped-aside names mostly outside their province (${r.strays.size}):\n" + r.strays.take(40).joinToString("\n"))
    }

    @Test
    fun theStaticLayoutLeavesFewNamesWithNoFreePlace() {
        // Russian, font scale 1, the phone's fit (VAL-NAMESC-006).
        val limits = mapOf("classical" to 8, "wwii" to 80, "civilwar" to 85)
        val counts = limits.keys.associateWith { mapId ->
            val (_, placed) = layout(mapId, "ru", 1f)
            placed.count { it.place == NamePlace.NoRoom }
        }
        println("rule-10 names, ru fs1 phone fit: $counts")
        for ((mapId, limit) in limits) assertTrue(counts.getValue(mapId) <= limit, "$mapId: ${counts.getValue(mapId)} names with no free place, more than $limit")
    }

    /** One map × language × font scale over all its boards. */
    class Row(val mapId: String, val lang: String, val fs: Float, val names: Int, val ruleTen: Int, val coveredMean: Double, val coveredMax: Int, val movedMean: Double, val restMsMean: Double, val restMsMax: Double) {
        val name get() = "$mapId $lang fs=${fs.toInt()}"
    }

    class Results(val rows: List<Row>, val hidden: List<String>, val covers: List<String>, val strays: List<String>, val landed: List<String>, val marked: List<String>)

    private class Board(val units: List<String>, val dislodged: List<String>)

    companion object {
        const val BOARDS = 300

        /** Classical names a piece covers per board, on average, at most (measured 0.10 in the experiment). */
        const val CLASSICAL_COVERED = 0.2

        /** The same on wwii, civilwar and atlanticcolonies (measured 8.4 to 9.6 in the experiment). */
        const val CROWDED_COVERED = 11.0

        /** Stepped-aside names newly over a supply-centre mark, on all boards of all rows, at most. */
        const val MARKED_STEPS = 10

        /** The zooms checked: from where a name is first seen to the largest zoom. */
        private val ZOOMS = listOf(47, 50, 60, 70, 80).map { it * 0.05f }.filter { ProvinceLabelLayout.alpha(it) >= ProvinceNameClearanceTest.SEEN_ALPHA }

        val results: Results by lazy { run() }

        private val rows: List<Triple<String, String, Float>> =
            NameInk.maps.map { Triple(it, "ru", 1f) } + Triple("classical", "en", 1f) + Triple("classical", "ru", 2f)

        /** Requests and static layout of [mapId] in [lang] at font scale [fs] on the phone fit. */
        private fun layout(mapId: String, lang: String, fs: Float): Pair<List<LabelRequest>, List<LabelPlacement>> {
            val model = NameInk.model(mapId)
            val strs = if (lang == "en") NameInk.en else NameInk.ru
            val reqs = NameInk.requests(model, strs)
            return reqs to ProvinceLabelLayout.place(reqs, provinceLabelObstacles(model), model.width.toFloat(), model.height.toFloat(), NameInk.fitDp(model), fs)
        }

        private fun boardsFor(model: MapModel, seed: Int): List<Board> {
            val rnd = Random(seed)
            val nodes = model.json.anchors.unit.keys.groupBy { it.substringBefore('/') }
            val provinces = nodes.keys.sorted()
            return List(BOARDS) {
                val held = provinces.shuffled(rnd).take(Math.round(0.4 * provinces.size).toInt())
                val units = held.map { p -> nodes.getValue(p).random(rnd) }
                val k = rnd.nextInt(0, 4)
                val dislodged = held.shuffled(rnd).take(k).map { p -> nodes.getValue(p).random(rnd) }
                Board(units, dislodged)
            }
        }

        private fun run(): Results {
            val hidden = mutableListOf<String>()
            val covers = mutableListOf<String>()
            val strays = mutableListOf<String>()
            val landed = mutableListOf<String>()
            val marked = mutableListOf<String>()
            val out = mutableListOf<Row>()
            val report = StringBuilder(
                "$BOARDS boards per map (seed mapId.hashCode() * 31 + 7): 40 % of the provinces held on a random node, 0-3 of them dislodged; zooms ${ZOOMS.map { "%.2f".format(it) }}\n" +
                    "row: names; no free place; covered per board mean / max (by a disc, all boards); placed names stepped aside per board mean (of them touching another name, all boards); atRest ms per board mean / max\n",
            )
            for ((mapId, lang, fs) in rows) {
                val model = NameInk.model(mapId)
                val fitDp = NameInk.fitDp(model)
                val w = model.width.toFloat()
                val h = model.height.toFloat()
                val centres = model.json.anchors.sc.keys
                val strs = if (lang == "en") NameInk.en else NameInk.ru
                val byId = model.json.provinces.associateBy { it.id }
                val (reqs, placed) = layout(mapId, lang, fs)
                // Each name measured in the form it is drawn in ([LabelPlacement.form]).
                val form = placed.associate { it.id to it.form }
                val req = reqs.associate { it.id to it.withForm(form.getValue(it.id)) }
                val ink = placed.associate { p -> p.id to NameInk.inkEm(NameInk.text(mapId, byId.getValue(p.id), strs, p), req.getValue(p.id).sea, req.getValue(p.id).widthEm) }
                fun inkAt(p: LabelPlacement, unit: Offset?, z: Float): ProvinceLabelLayout.Box {
                    val below = ProvinceLabelLayout.shownAt(p, unit, z, fitDp)
                    return if (below != null) NameInk.box(ink.getValue(p.id), p.size, below, 0f) else NameInk.box(ink.getValue(p.id), p.size, p.center, p.angleDeg)
                }
                val row = "$mapId $lang fs=${fs.toInt()}"
                val covered = ArrayList<Int>()
                val moved = ArrayList<Int>()
                val times = ArrayList<Double>()
                var byDisc = 0
                var touching = 0
                for ((b, board) in boardsFor(model, mapId.hashCode() * 31 + 7).withIndex()) {
                    val unitAt = board.units.associate { it.substringBefore('/') to model.unitAnchor(it)!! }
                    val pieces = boardPieces(model, board.units, board.dislodged)
                    val t0 = System.nanoTime()
                    val restBoard = ProvinceLabelLayout.restBoard(placed, pieces, unitAt, w, h, fitDp)
                    times += (System.nanoTime() - t0) / 1e6
                    val rest = restBoard.names
                    // Shown: every province's name, at its size; the map draws every name it gets.
                    if (rest.map { it.id } != placed.map { it.id } || rest.indices.any { rest[it].size != placed[it].size }) hidden += "$row board $b: names missing or resized"
                    var movedHere = 0
                    for ((i, p) in rest.withIndex()) if (p.center != placed[i].center) {
                        if (placed[i].place != NamePlace.NoRoom) {
                            movedHere++
                            val box = NameInk.box(ink.getValue(p.id), p.size, p.center, p.angleDeg)
                            if (rest.indices.any { j -> j != i && rest[j].place != NamePlace.NoRoom && rest[j].place != NamePlace.NoRoomAside && NameInk.box(ink.getValue(rest[j].id), rest[j].size, rest[j].center, rest[j].angleDeg).overlaps(box) }) touching++
                        }
                        val share = ProvinceLabelLayout.insideShare(req.getValue(p.id), p.center, p.size, p.angleDeg)
                        if (share < ProvinceLabelLayout.ASIDE_MIN_SHARE - 1e-3f) strays += "$row board $b ${p.id}: ${"%.2f".format(share)} inside"
                    }
                    moved += movedHere
                    // Names with a place that stepped aside: never over each other, never newly over an empty centre's mark.
                    val steppedIdx = rest.indices.filter { rest[it].center != placed[it].center && placed[it].place != NamePlace.NoRoom }
                    val empty = model.json.anchors.sc.filterKeys { it !in unitAt }.map { (n, v) -> n to Offset(v[0], v[1]) }
                    for (i in steppedIdx) {
                        val p = rest[i]
                        for (j in steppedIdx) if (j > i) {
                            val q = rest[j]
                            if (ZOOMS.any { z -> inkAt(p, unitAt[p.id], z).overlaps(inkAt(q, unitAt[q.id], z)) }) landed += "$row board $b ${p.id}~${q.id}"
                        }
                        for ((n, at) in empty) {
                            fun touches(x: LabelPlacement) = ZOOMS.any { z -> inkAt(x, unitAt[x.id], z).touchesDisc(at, PieceSizes.MARK_DP * z.pow(PieceSizes.GROWTH) / (fitDp * z)) }
                            if (touches(p) && !touches(placed[i])) marked += "$row board $b ${p.id}~$n"
                        }
                    }
                    var coveredHere = 0
                    for (p in rest) {
                        val unit = unitAt[p.id]
                        var disc = false
                        val hit = ZOOMS.any { z ->
                            val tok = PieceSizes.TOKEN_DP * z.pow(PieceSizes.GROWTH) / (fitDp * z)
                            val below = ProvinceLabelLayout.shownAt(p, unit, z, fitDp)
                            val box = if (below != null) NameInk.box(ink.getValue(p.id), p.size, below, 0f) else NameInk.box(ink.getValue(p.id), p.size, p.center, p.angleDeg)
                            val discHalf = (PieceSizes.DISLODGED_RADIUS + PieceSizes.DISLODGED_STROKE / 2f) * tok
                            val onDisc = board.dislodged.any { n -> dislodgedCenter(model, n, 1f, tok)?.let { box.overlapsSquare(it, discHalf) } == true }
                            if (onDisc) disc = true
                            onDisc || unitAt.any { (id, at) -> box.overlapsSquare(at, (if (id in centres) PieceSizes.RING_OUTER else 1f) * tok / 2f) }
                        }
                        if (hit) {
                            coveredHere++
                            if (disc) byDisc++
                            if (p.id !in restBoard.underPiece) covers += "$row board $b ${p.id}"
                        }
                    }
                    covered += coveredHere
                }
                val r = Row(mapId, lang, fs, placed.size, placed.count { it.place == NamePlace.NoRoom }, covered.average(), covered.max(), moved.average(), times.average(), times.max())
                out += r
                report.append("${r.name}: ${r.names}; ${r.ruleTen}; ${"%.2f".format(r.coveredMean)} / ${r.coveredMax} ($byDisc); ${"%.2f".format(r.movedMean)} ($touching); ${"%.3f".format(r.restMsMean)} / ${"%.3f".format(r.restMsMax)}\n")
            }
            report.append("\natRest worst case, ru fs1: a unit on every province's main anchor and a dislodged unit at every unit node (ms, 2 warm-up runs, then 5)\n")
            for (mapId in listOf("classical", "wwii", "civilwar")) {
                val model = NameInk.model(mapId)
                val (_, placed) = layout(mapId, "ru", 1f)
                val nodes = model.json.anchors.unit.keys
                val main = nodes.groupBy { it.substringBefore('/') }.map { (base, l) -> if (base in nodes) base else l.first() }
                val unitAt = main.associate { it.substringBefore('/') to model.unitAnchor(it)!! }
                val pieces = boardPieces(model, main, nodes.toList())
                val ms = List(7) {
                    val t0 = System.nanoTime()
                    ProvinceLabelLayout.atRest(placed, pieces, unitAt, model.width.toFloat(), model.height.toFloat(), NameInk.fitDp(model))
                    (System.nanoTime() - t0) / 1e6
                }.drop(2)
                report.append("$mapId: ${ms.joinToString(" ") { "%.1f".format(it) }}\n")
            }
            File("build/reports").mkdirs()
            File("build/reports/province-names-real-boards.txt").writeText(report.toString())
            println(report)
            report.append("\nstepped-aside names over each other: ${landed.size}; newly over a mark: ${marked.size}\n")
            File("build/reports/province-names-real-boards.txt").writeText(report.toString())
            return Results(out, hidden, covers, strays, landed, marked)
        }
    }
}
