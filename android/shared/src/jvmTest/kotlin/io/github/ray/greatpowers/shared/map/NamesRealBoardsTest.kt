package io.github.ray.greatpowers.shared.map

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Province names on boards like those of a real game (architecture §2.4 rules 9 and 10, android
 * spec §2): [BOARDS] seeded boards per map, each with a unit on a random node of 40 % of the
 * provinces that have unit nodes and 0 to 3 of those units dislodged, on a random node of their
 * province. On every board no shown name touches a piece ([BoardInk]: tokens with their marks and
 * badges, dislodged discs, empty centres' dots) at [ZOOMS] but those few left under the pieces
 * ([NamePlace.Covered]: no name is hidden); stepped-aside names never land on each other and stay in their province. Also the
 * rule-10 counts of the static layout and the time [ProvinceLabelLayout.atRest] takes.
 *
 * Writes build/reports/province-names-real-boards.txt.
 */
class NamesRealBoardsTest {
    @Test
    fun noShownNameTouchesAPieceOnARealBoard() {
        val r = results
        assertTrue(r.touching.isEmpty(), "shown names touching a piece (${r.touching.size}):\n" + r.touching.take(40).joinToString("\n"))
    }

    @Test
    fun fewNamesStayUnderThePiecesOnARealBoard() {
        // No name is ever hidden (owner, rule 10 of 15.11): one with no clear place stays under the pieces.
        for (row in results.rows.filter { it.mapId == "classical" && it.fs == 1f }) {
            assertTrue(row.coveredMean <= CLASSICAL_COVERED, "${row.name}: ${"%.2f".format(row.coveredMean)} covered names per board, more than $CLASSICAL_COVERED")
        }
        for (row in results.rows.filter { it.mapId == "classical" && it.fs == 2f }) {
            assertTrue(row.coveredMean <= LARGE_TEXT_COVERED, "${row.name}: ${"%.2f".format(row.coveredMean)} covered names per board, more than $LARGE_TEXT_COVERED")
        }
        for (row in results.rows.filter { it.mapId != "classical" && it.fs == 1f }) {
            assertTrue(row.coveredMean <= CROWDED_COVERED, "${row.name}: ${"%.2f".format(row.coveredMean)} covered names per board, more than $CROWDED_COVERED")
        }
    }

    @Test
    fun twoNamesSteppingAsideNeverLandOnEachOther() {
        val r = results
        assertTrue(r.landed.isEmpty(), "stepped-aside names over each other (${r.landed.size}):\n" + r.landed.take(40).joinToString("\n"))
    }

    @Test
    fun noNameLiesOnAnotherNameOnARealBoard() {
        // Before: three last-ditch branches of atRest put a name at its place without looking at
        // the names placed before (review q8-names-recheck: wwii, 1 board in 60).
        val r = results
        assertTrue(r.onNames.isEmpty(), "names over each other (${r.onNames.size}):\n" + r.onNames.take(40).joinToString("\n"))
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
            BoardInk.layout(NameInk.model(mapId), "ru", 1f).placed.count { it.place == NamePlace.NoRoom }
        }
        println("rule-10 names, ru fs1 phone fit: $counts")
        for ((mapId, limit) in limits) assertTrue(counts.getValue(mapId) <= limit, "$mapId: ${counts.getValue(mapId)} names with no free place, more than $limit")
    }

    /** One map × language × font scale over all its boards. */
    class Row(val mapId: String, val lang: String, val fs: Float, val names: Int, val ruleTen: Int, val coveredMean: Double, val coveredMax: Int, val seatedMean: Double, val movedMean: Double, val restMsMean: Double, val restMsMax: Double) {
        val name get() = "$mapId $lang fs=${fs.toInt()}"
    }

    class Results(val rows: List<Row>, val touching: List<String>, val strays: List<String>, val landed: List<String>, val onNames: List<String>)

    companion object {
        const val BOARDS = 300

        /** Classical names under the pieces per board, on average, at most (measured 0.04 ru, 0.23 en on 2026-12-13). */
        const val CLASSICAL_COVERED = 0.3

        /**
         * The same at text 200 % (measured 0.06 on 2026-12-13): a name in large text goes down to
         * the 100 % size before it goes under the pieces.
         */
        const val LARGE_TEXT_COVERED = 0.2

        /**
         * The same on the other maps, debug maps only (measured at most 14.22, civilwar, on
         * 2026-12-13): the land rule sums all other land and keeps a quarter of a moved name at home.
         */
        const val CROWDED_COVERED = 15.5

        /** The zooms checked: from where a name is first seen to the largest zoom. */
        private val ZOOMS = listOf(69, 70, 74, 80).map { it * 0.05f }.filter { ProvinceLabelLayout.alpha(it) >= ProvinceNameClearanceTest.SEEN_ALPHA }

        val results: Results by lazy { run() }

        private val rows: List<Triple<String, String, Float>> =
            NameInk.maps.map { Triple(it, "ru", 1f) } + Triple("classical", "en", 1f) + Triple("classical", "ru", 2f)

        private fun run(): Results {
            val touching = mutableListOf<String>()
            val strays = mutableListOf<String>()
            val landed = mutableListOf<String>()
            val onNames = mutableListOf<String>()
            val out = mutableListOf<Row>()
            val report = StringBuilder(
                "$BOARDS boards per map (seed mapId.hashCode() * 31 + 7): 40 % of the provinces held on a random node, 0-3 of them dislodged; zooms ${ZOOMS.map { "%.2f".format(it) }}\n" +
                    "row: names; no free place; under the pieces per board mean / max; seated per board mean; stepped aside per board mean; atRest ms per board mean / max; names over each other\n",
            )
            for ((mapId, lang, fs) in rows) {
                val model = NameInk.model(mapId)
                val layout = BoardInk.layout(model, lang, fs)
                val placed = layout.placed
                val row = "$mapId $lang fs=${fs.toInt()}"
                val covered = ArrayList<Int>()
                val seated = ArrayList<Int>()
                val moved = ArrayList<Int>()
                val times = ArrayList<Double>()
                val onNamesBefore = onNames.size
                for ((b, board) in BoardInk.boards(model, BOARDS, mapId.hashCode() * 31 + 7).withIndex()) {
                    val t0 = System.nanoTime()
                    val rest = BoardInk.rest(layout, board.first, board.second)
                    times += (System.nanoTime() - t0) / 1e6
                    val names = rest.names
                    covered += names.count { it.place == NamePlace.Covered }
                    seated += names.count { it.place == NamePlace.Seated }
                    val stepped = names.indices.filter { names[it].place == NamePlace.Moved }
                    moved += stepped.size
                    for (i in stepped) {
                        val p = names[i]
                        val share = ProvinceLabelLayout.insideShare(layout.request(i).withForm(p.form), p.center, p.size, p.angleDeg)
                        if (share < ProvinceLabelLayout.ASIDE_MIN_SHARE - 1e-3f) strays += "$row board $b ${p.id}: ${"%.2f".format(share)} inside"
                        for (j in stepped) if (j > i && rest.ink(p).overlaps(rest.ink(names[j]))) landed += "$row board $b ${p.id}~${names[j].id}"
                    }
                    val inks = names.map { rest.ink(it) }
                    for (i in names.indices) for (j in i + 1 until names.size) if (inks[i].overlaps(inks[j])) onNames += "$row board $b ${names[i].id} (${names[i].place})~${names[j].id} (${names[j].place})"
                    for (z in ZOOMS) touching += rest.touching(z).map { "$row board $b ${"%.2f".format(z)}x $it" }
                }
                val r = Row(mapId, lang, fs, placed.size, placed.count { it.place == NamePlace.NoRoom }, covered.average(), covered.max(), seated.average(), moved.average(), times.average(), times.max())
                out += r
                report.append("${r.name}: ${r.names}; ${r.ruleTen}; ${"%.2f".format(r.coveredMean)} / ${r.coveredMax}; ${"%.1f".format(r.seatedMean)}; ${"%.2f".format(r.movedMean)}; ${"%.3f".format(r.restMsMean)} / ${"%.3f".format(r.restMsMax)}; ${onNames.size - onNamesBefore}\n")
            }
            report.append("\natRest worst case, ru fs1: a unit on every province's main anchor and a dislodged unit at every unit node (ms, 2 warm-up runs, then 5)\n")
            for (mapId in listOf("classical", "wwii", "civilwar")) {
                val model = NameInk.model(mapId)
                val layout = BoardInk.layout(model, "ru", 1f)
                val nodes = model.json.anchors.unit.keys
                val main = nodes.groupBy { it.substringBefore('/') }.map { (base, l) -> if (base in nodes) base else l.first() }
                val pieces = boardPieces(model, main, nodes.toList())
                val ms = List(7) {
                    val t0 = System.nanoTime()
                    ProvinceLabelLayout.atRest(layout.placed, pieces, model.width.toFloat(), model.height.toFloat(), layout.fitDp)
                    (System.nanoTime() - t0) / 1e6
                }.drop(2)
                report.append("$mapId: ${ms.joinToString(" ") { "%.1f".format(it) }}\n")
            }
            report.append("\nshown names touching a piece: ${touching.size}; stepped-aside names over each other: ${landed.size}; names over each other: ${onNames.size}\n")
            File("build/reports").mkdirs()
            File("build/reports/province-names-real-boards.txt").writeText(report.toString())
            println(report)
            return Results(out, touching, strays, landed, onNames)
        }
    }
}
