package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import org.jetbrains.skia.Data
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import java.io.File
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Independent audit of the placed names (architecture §2.4 rules 4–8, 10, 11, 14), from the
 * renderer's side: ink boxes of the real glyphs (Skia) with the halo, the province outlines tested
 * with this file's own point-in-polygon and border distance, every map × en/ru × font scale.
 *
 * - Visual centre: a name at its centre stands on a point no more than [POLE_TOLERANCE] map pixels
 *   less deep in its province than the deepest point of a brute-force grid.
 * - Level first: a name that fits level at its visual centre at the smallest size is level; a tilted
 *   name does not fit level there.
 * - Size: at least 9 dp × font scale on screen at 3×.
 * - Ink: at least 85 % of the ink box inside the own province, except the names with no free place.
 * - No free place: smallest size at the visual centre; every province has a name in the layout.
 *   Never hidden: on a board at rest with no clear spot near it stays under the piece (ProvinceNameClearanceTest).
 * - Overlaps: no two names' ink boxes meet from 2.2× to 4×, with no units and with a unit in every
 *   province, except where a name with no free place is one of them. Names stay clear of other
 *   provinces' tokens and rings, those with no free place too (rule 9: on the board at rest they
 *   step aside from a piece over them, [ProvinceLabelLayout.atRest]).
 *   A name with no clear spot near on that board stays under the piece and is reported.
 *   Names that touch a supply-centre marker are reported: a name may do that only where its
 *   province has no clear place.
 *
 * Writes build/reports/province-labels-audit.txt.
 */
class ProvinceLabelAuditTest {
    private val maps = File("src/commonMain/composeResources/files/maps").listFiles()!!.filter { File(it, "map.json").exists() }.map { it.name }.sorted()
    private val font by lazy { Font(FontMgr.default.makeFromData(Data.makeFromBytes(File("src/commonMain/composeResources/font/ebgaramond_regular.ttf").readBytes()))!!, 100f) }
    private fun strings(file: String): Map<String, String> =
        Regex("<string name=\"([^\"]+)\">(.*?)</string>", RegexOption.DOT_MATCHES_ALL).findAll(File(file).readText()).associate { it.groupValues[1] to it.groupValues[2].replace("\\'", "'") }
    private val en by lazy { strings("src/commonMain/composeResources/values/strings.xml") }
    private val ru by lazy { en + strings("src/commonMain/composeResources/values-ru/strings.xml") }
    private fun text(mapId: String, p: MapProvinceJson, lang: Map<String, String>): String {
        val full = (if (mapId in PROVINCE_NAMES_MAPS) lang[provinceNameKey(p.id)] else null) ?: p.name
        val short = lang[provinceShortKey(mapId, p.id)]?.let { mapOf(p.id to it) }.orEmpty()
        return drawnProvinceLabel(p, full, short)
    }
    private fun widthEm(t: String, sea: Boolean) = font.measureTextWidth(t) / 100f + provinceLetterSpacingEm(sea) * t.length

    private class Ink(val id: String, val box: ProvinceLabelLayout.Box)

    @Test
    fun audit() {
        val out = StringBuilder(
            "map lang fs: names; at centre / moved / no free place; tilted; min size dp at 3x; min ink share inside (names with a place); " +
                "no-free-place names; pairs with a no-free-place name; no-free-place names touching a supply centre; " +
                "other names touching a supply centre\n",
        )
        val failures = mutableListOf<String>()
        val zooms = (44..80).map { it * 0.05f }
        for (mapId in maps) {
            val model = MapModel(MapJsonCodec.decode(File("src/commonMain/composeResources/files/maps/$mapId/map.json").readText()), mapId)
            val fitDp = minOf(806f / model.width, 360f / model.height)
            val rings = model.json.provinces.associate { it.id to model.geometry.provinceRings[it.id].orEmpty() }
            // The deepest point of each province on a grid, for the visual-centre check.
            val deepest = rings.mapValues { (_, r) -> gridDepth(r) }
            val units = model.json.anchors.unit.entries.groupBy({ it.key.substringBefore('/') }, { Offset(it.value[0], it.value[1]) })
            // Unit states: none, one on each province's main anchor, one on each province's last anchor (a coast),
            // one on a middle coast of each province with three or more unit nodes (the main anchor elsewhere).
            val main = units.mapValues { (id, l) -> model.json.anchors.unit[id]?.let { Offset(it[0], it[1]) } ?: l.first() }
            val middle = units.mapValues { (id, l) -> l.firstOrNull { it != main.getValue(id) && it != l.last() } ?: main.getValue(id) }
            val states = listOf(emptyMap(), main, units.mapValues { it.value.last() }, middle)
            val scs = model.json.anchors.sc.map { (n, v) -> n to Offset(v[0], v[1]) }
            for (fs in listOf(1f, 1.3f, 2f, 2.6f)) for ((lang, strs) in listOf("en" to en, "ru" to ru)) {
                val row = "$mapId $lang fs=$fs"
                val texts = model.json.provinces.associate { it.id to text(mapId, it, strs) }
                // The shorter forms the app draws where a province is too small (MapLabelTexts.shorterProvince).
                val shorter = model.json.provinces.associate { it.id to shorterProvinceNames(texts.getValue(it.id), strs[provinceShortKey(mapId, it.id)]) }
                val reqs = provinceLabelRequests(model, { texts.getValue(it.id) }, ::widthEm) { shorter.getValue(it.id) }
                val placed = ProvinceLabelLayout.place(reqs, provinceLabelObstacles(model), model.width.toFloat(), model.height.toFloat(), fitDp, fs)
                // Each name measured in the form it is drawn in.
                val formOf = placed.associate { it.id to it.form }
                val req = reqs.associate { it.id to it.withForm(formOf.getValue(it.id)) }
                fun drawn(id: String) = formOf.getValue(id).let { if (it == 0) texts.getValue(id) else shorter.getValue(id)[it - 1] }
                val floor = ProvinceLabelLayout.floorSize(fitDp, fs)
                // Never hidden: every province has a name, drawn at 4x.
                if (placed.map { it.id }.toSet() != model.json.provinces.map { it.id }.toSet()) failures += "$row: provinces without a name"
                if (ProvinceLabelLayout.alpha(4f) <= 0f) failures += "$row: names hidden at 4x"
                val noRoom = placed.filter { it.place == NamePlace.NoRoom || it.place == NamePlace.NoRoomAside }.map { it.id }.toSet()
                // Ink box of each name relative to its pivot, in em: Skia glyph bounds plus the halo.
                val inkEm = placed.associate { p ->
                    val t = drawn(p.id)
                    val r = req.getValue(p.id)
                    val b = font.measureText(t)
                    val adv = r.widthEm * 100f
                    val ls = provinceLetterSpacingEm(r.sea) * 100f * (t.length - 1).coerceAtLeast(0)
                    val h = HALO_EM * 100f / 2f
                    p.id to floatArrayOf((b.left - adv / 2f - h) / 100f, (b.top + CAP_EM * 50f - h) / 100f, (b.right + ls - adv / 2f + h) / 100f, (b.bottom + CAP_EM * 50f + h) / 100f)
                }
                fun inkBox(id: String, size: Float, at: Offset, angle: Float): ProvinceLabelLayout.Box {
                    val e = inkEm.getValue(id)
                    val cx = (e[0] + e[2]) / 2f * size
                    val cy = (e[1] + e[3]) / 2f * size
                    val a = angle * (Math.PI / 180).toFloat()
                    val c = Offset(at.x + cx * cos(a) - cy * sin(a), at.y + cx * sin(a) + cy * cos(a))
                    return ProvinceLabelLayout.Box(c, (e[2] - e[0]) / 2f * size, (e[3] - e[1]) / 2f * size, angle)
                }
                var minDp = Float.MAX_VALUE
                var minShare = 1f
                var tilted = 0
                val tiltedRealFits = mutableListOf<String>()
                for (p in placed) {
                    val r = req.getValue(p.id)
                    val own = rings.getValue(p.id)
                    // Size on screen at 3x.
                    val dp3 = p.size * fitDp * 3f
                    minDp = min(minDp, dp3)
                    if (dp3 < 9f * fs * (1f - 1e-4f)) failures += "$row ${p.id}: ${"%.2f".format(dp3)} dp at 3x"
                    // The visual centre: as deep as the grid's deepest point, within the tolerance.
                    val c = r.centre
                    if (c != null && depth(own, c) < deepest.getValue(p.id) - POLE_TOLERANCE) {
                        failures += "$row ${p.id}: visual centre ${depth(own, c)} px deep, grid ${deepest.getValue(p.id)} px"
                    }
                    if (p.place == NamePlace.Centre && p.center != c) failures += "$row ${p.id}: at-centre name off its visual centre"
                    if (p.id in noRoom) {
                        if (p.place == NamePlace.NoRoom && p.center != (c ?: r.anchor)) failures += "$row ${p.id}: no-free-place name off its visual centre"
                        if (kotlin.math.abs(p.size - floor) > floor * 1e-4f) failures += "$row ${p.id}: no-free-place name at ${p.size}, floor $floor"
                    }
                    // Level first, tilt only when level does not fit at the smallest size.
                    if (p.angleDeg != 0f) tilted++
                    if (c != null) {
                        val fitsLevel = ProvinceLabelLayout.insideShare(r, c, floor, 0f) >= ProvinceLabelLayout.FIT_SHARE
                        if (fitsLevel && p.angleDeg != 0f) failures += "$row ${p.id}: tilted ${p.angleDeg} although it fits level"
                        // Reported, not failed: the layout judges "fits level" by its own ink box, taller than
                        // most real glyphs, so a few tilted names would keep 85 % of their real ink level.
                        if (p.angleDeg != 0f && inkShare(own, inkBox(p.id, floor, c, 0f)) >= INK_INSIDE) tiltedRealFits += p.id
                    }
                    // Ink inside the own province.
                    if (p.id !in noRoom) {
                        val share = inkShare(own, inkBox(p.id, p.size, p.center, p.angleDeg))
                        minShare = min(minShare, share)
                        if (share < INK_INSIDE) failures += "$row ${p.id}: ${"%.1f".format(share * 100)} % of the ink inside"
                    }
                }
                // Overlaps at draw time, as drawn on the board at rest: below the own token when the layout says
                // that token covers it, a name with no free place aside from the pieces over it.
                val issues = sortedSetOf<String>()
                for (unitAt in states) {
                    val board = unitAt.map { (n, at) -> LabelObstacle(at, n, if (n in model.json.anchors.sc) ObstacleKind.Ring else ObstacleKind.Token) }
                    val restBoard = ProvinceLabelLayout.restBoard(placed, board, unitAt, model.width.toFloat(), model.height.toFloat(), fitDp)
                    val rest = restBoard.names
                    for (z in zooms) {
                    val mark = PieceSizes.MARK_DP * z.pow(PieceSizes.GROWTH) / (fitDp * z)
                    fun piece(n: String, at: Offset) = ProvinceLabelLayout.Box(at, ProvinceLabelLayout.pieceMap(z, fitDp, n in model.json.anchors.sc) / 2f, ProvinceLabelLayout.pieceMap(z, fitDp, n in model.json.anchors.sc) / 2f, 0f)
                    val shown = rest.map { p ->
                        val shifted = ProvinceLabelLayout.shownAt(p, unitAt[p.id], z, fitDp)
                        if (shifted == null) unitAt[p.id]?.let { u -> if (inkBox(p.id, p.size, p.center, p.angleDeg).overlaps(piece(p.id, u))) issues += "own-token ${p.id}" }
                        Ink(p.id, if (shifted != null) inkBox(p.id, p.size, shifted, 0f) else inkBox(p.id, p.size, p.center, p.angleDeg))
                    }
                    for (i in shown.indices) for (j in i + 1 until shown.size) if (shown[i].box.overlaps(shown[j].box)) issues += "name ${shown[i].id}~${shown[j].id}"
                    for (s in shown) {
                        for ((n, at) in scs) if (s.box.touchesDisc(at, mark)) issues += "sc ${s.id}~$n"
                        // A name with no clear spot near stays under the piece (rule 10: never hidden).
                        for ((n, at) in unitAt) if (n != s.id && s.box.overlaps(piece(n, at))) issues += (if (s.id in restBoard.underPiece) "under " else "token ") + "${s.id}~$n"
                    }
                    }
                }
                val exempt = issues.filter { i ->
                    val ids = i.substringAfter(' ').split('~')
                    // Rule 10 exempts names with no free place from other names and marks, never from pieces (rule 9).
                    when {
                        i.startsWith("name ") -> ids.any { it in noRoom }
                        i.startsWith("sc ") -> ids.first() in noRoom
                        i.startsWith("under ") -> true
                        else -> false
                    }
                }
                val marked = issues.filter { it.startsWith("sc ") && it !in exempt }
                val blamed = issues - exempt.toSet() - marked.toSet()
                if (blamed.isNotEmpty()) failures += "$row: $blamed"
                out.append(
                    "$row: ${placed.size}; ${placed.count { it.place == NamePlace.Centre }} / ${placed.count { it.place == NamePlace.Moved }} / ${noRoom.size}; " +
                        "tilted $tilted (real level ink fits: ${tiltedRealFits.sorted()}); ${"%.2f".format(minDp)} dp; ${"%.1f".format(minShare * 100)} %; no free place ${noRoom.sorted()}; " +
                        "pairs ${exempt.filter { it.startsWith("name ") }.map { it.removePrefix("name ") }}; touching ${exempt.filter { it.startsWith("sc ") }}; " +
                        "under a piece with no clear spot ${exempt.filter { it.startsWith("under ") }.map { it.removePrefix("under ") }}; " +
                        "marks ${marked.map { it.removePrefix("sc ") }}\n",
                )
            }
        }
        File("build/reports").mkdirs()
        File("build/reports/province-labels-audit.txt").writeText(out.toString())
        println(out)
        assertTrue(maps.size == 11, "maps: $maps")
        assertTrue(failures.isEmpty(), "label audit:\n" + failures.joinToString("\n"))
    }

    /** Whether [p] lies inside [rings] (even-odd, a ray to the right). */
    private fun inside(rings: List<IntArray>, p: Offset): Boolean {
        var odd = false
        for (ring in rings) {
            val n = ring.size / 2
            for (k in 0 until n) {
                val ax = ring[2 * k].toFloat()
                val ay = ring[2 * k + 1].toFloat()
                val bx = ring[(2 * k + 2) % ring.size].toFloat()
                val by = ring[(2 * k + 3) % ring.size].toFloat()
                if ((ay > p.y) != (by > p.y) && p.x < ax + (p.y - ay) * (bx - ax) / (by - ay)) odd = !odd
            }
        }
        return odd
    }

    /** Distance from [p] to the nearest edge of [rings], negative outside. */
    private fun depth(rings: List<IntArray>, p: Offset): Float {
        var d = Float.MAX_VALUE
        for (ring in rings) {
            val n = ring.size / 2
            for (k in 0 until n) {
                val ax = ring[2 * k].toFloat()
                val ay = ring[2 * k + 1].toFloat()
                val bx = ring[(2 * k + 2) % ring.size].toFloat()
                val by = ring[(2 * k + 3) % ring.size].toFloat()
                val dx = bx - ax
                val dy = by - ay
                val l = dx * dx + dy * dy
                val t = if (l == 0f) 0f else (((p.x - ax) * dx + (p.y - ay) * dy) / l).coerceIn(0f, 1f)
                d = min(d, hypot(p.x - ax - t * dx, p.y - ay - t * dy))
            }
        }
        return if (inside(rings, p)) d else -d
    }

    /** The largest [depth] on a grid over the bounds of [rings], about 48 steps across the shorter side. */
    private fun gridDepth(rings: List<IntArray>): Float {
        if (rings.isEmpty()) return 0f
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (r in rings) for (k in 0 until r.size / 2) {
            x0 = min(x0, r[2 * k].toFloat()); x1 = max(x1, r[2 * k].toFloat())
            y0 = min(y0, r[2 * k + 1].toFloat()); y1 = max(y1, r[2 * k + 1].toFloat())
        }
        val step = max(1f, min(x1 - x0, y1 - y0) / 48f)
        var best = 0f
        var y = y0 + step / 2f
        while (y < y1) {
            var x = x0 + step / 2f
            while (x < x1) {
                best = max(best, depth(rings, Offset(x, y)))
                x += step
            }
            y += step
        }
        return best
    }

    /** Share of the ink box [b] inside [rings], on a 40 × 10 grid of cell middles. */
    private fun inkShare(rings: List<IntArray>, b: ProvinceLabelLayout.Box): Float {
        val ux = b.ux
        val uy = b.uy
        var inside = 0
        val nx = 40
        val ny = 10
        for (i in 0 until nx) for (j in 0 until ny) {
            val u = -b.hw + 2f * b.hw * (i + 0.5f) / nx
            val v = -b.hh + 2f * b.hh * (j + 0.5f) / ny
            if (inside(rings, Offset(b.c.x + u * ux - v * uy, b.c.y + u * uy + v * ux))) inside++
        }
        return inside / (nx * ny).toFloat()
    }

    private companion object {
        /** Ink share the rule asks for (architecture §2.4 rule 7). */
        const val INK_INSIDE = 0.85f

        /**
         * How much less deep than the grid's deepest point a visual centre may be, in map pixels:
         * the layout searches to 1 px; 1 map px is about 0.3 dp at 3x on wwii.
         */
        const val POLE_TOLERANCE = 1f
    }
}
