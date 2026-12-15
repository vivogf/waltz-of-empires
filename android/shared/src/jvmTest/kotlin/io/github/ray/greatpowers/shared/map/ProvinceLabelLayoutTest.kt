package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import org.jetbrains.skia.Data
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Map-space province names (ProvinceLabelLayout): the visual centre, level first and tilt only when
 * needed, the 9 dp floor at 3×, no leader lines; on every shipped map, in en and ru, on three screens.
 */
class ProvinceLabelLayoutTest {
    /** Map areas in dp: the OPPO A17 in landscape, the 2400 × 1080 emulator's map area, a tablet. */
    private val screens = mapOf("oppo" to (806f to 360f), "emulator" to (537f to 327f), "tablet" to (1280f to 760f))

    private val maps = File("src/commonMain/composeResources/files/maps").listFiles()!!.filter { File(it, "map.json").exists() }.map { it.name }.sorted()

    private val font by lazy {
        Font(FontMgr.default.makeFromData(Data.makeFromBytes(File("src/commonMain/composeResources/font/ebgaramond_regular.ttf").readBytes()))!!, 100f)
    }

    private fun strings(file: String): Map<String, String> =
        Regex("<string name=\"([^\"]+)\">(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
            .findAll(File(file).readText()).associate { it.groupValues[1] to it.groupValues[2].replace("\\'", "'") }

    private val en by lazy { strings("src/commonMain/composeResources/values/strings.xml") }
    private val ru by lazy { en + strings("src/commonMain/composeResources/values-ru/strings.xml") }

    /** The text the app draws for [p] in [lang] (rememberMapLabels, drawnProvinceLabel). */
    private fun text(mapId: String, p: MapProvinceJson, lang: Map<String, String>): String {
        val full = (if (mapId in PROVINCE_NAMES_MAPS) lang[provinceNameKey(p.id)] else null) ?: p.name
        val short = lang[provinceShortKey(mapId, p.id)]?.let { mapOf(p.id to it) }.orEmpty()
        return drawnProvinceLabel(p, full, short)
    }

    private fun widthEm(text: String, sea: Boolean): Float =
        font.measureTextWidth(text) / 100f + provinceLetterSpacingEm(sea) * text.length

    private fun fitDp(model: MapModel, screen: Pair<Float, Float>) = minOf(screen.first / model.width, screen.second / model.height)

    @Test
    fun everyMapPlacesItsNamesAtTheVisualCentreLevelFirst() {
        val report = StringBuilder("map screen lang: at centre / moved / no free place, tilted, size dp at 3x min..max\n")
        for (mapId in maps) {
            val model = ShippedMap.modelOf(mapId)
            for ((lang, strings) in listOf("en" to en, "ru" to ru)) {
                val reqs = provinceLabelRequests(model, { text(mapId, it, strings) }, ::widthEm)
                val req = reqs.associateBy { it.id }
                for ((screen, area) in screens) {
                    val fitDp = fitDp(model, area)
                    val placed = ProvinceLabelLayout.place(reqs, provinceLabelObstacles(model), model.width.toFloat(), model.height.toFloat(), fitDp)
                    assertEquals(reqs.size, placed.size, "$mapId $screen $lang: every province has a name")
                    val floor = ProvinceLabelLayout.floorSize(fitDp, 1f)
                    val max = ProvinceLabelLayout.maxSize(fitDp, 1f)
                    for (p in placed) {
                        val r = req.getValue(p.id)
                        val where = "$mapId $screen $lang ${p.id}"
                        assertTrue(p.size >= floor * (1f - 1e-4f) && p.size <= max * (1f + 1e-4f), "$where: size ${p.size} outside $floor..$max")
                        when (p.place) {
                            NamePlace.Centre -> assertEquals(r.centre, p.center, "$where: not at its visual centre")
                            NamePlace.NoRoom -> {
                                assertEquals(r.centre ?: r.anchor, p.center, "$where: no-room name off its visual centre")
                                assertEquals(floor, p.size, floor * 1e-4f, "$where: no-room name not at the smallest size")
                            }
                            NamePlace.NoRoomAside -> assertEquals(floor, p.size, floor * 1e-4f, "$where: no-room name not at the smallest size")
                            NamePlace.Moved -> Unit
                            // Only the board at rest seats a name or leaves it under the pieces (atRest).
                            NamePlace.Seated, NamePlace.Covered -> error("$where: ${p.place} in the static layout")
                        }
                        // Level first: a name that fits level at its visual centre at the smallest size is level.
                        val c = r.centre
                        if (c != null && ProvinceLabelLayout.insideShare(r, c, floor, 0f) >= ProvinceLabelLayout.FIT_SHARE) {
                            assertEquals(0f, p.angleDeg, "$where: tilted although it fits level")
                        }
                    }
                    val dp3 = placed.map { it.size * fitDp * 3f }
                    report.append(
                        "$mapId $screen $lang: ${placed.count { it.place == NamePlace.Centre }} / ${placed.count { it.place == NamePlace.Moved }} / " +
                            "${placed.count { it.place == NamePlace.NoRoom }} of ${placed.size}, tilted ${placed.count { it.angleDeg != 0f }}, " +
                            "${"%.1f".format(dp3.min())}..${"%.1f".format(dp3.max())} dp\n",
                    )
                }
            }
        }
        println(report)
        File("build/reports").mkdirs()
        File("build/reports/province-labels.txt").writeText(report.toString())
    }

    @Test
    fun placementsCarryNoLeaderLine() {
        val fields = LabelPlacement::class.java.declaredFields.map { it.name }
        assertTrue(fields.none { it == "tie" || it.contains("leader", ignoreCase = true) }, "leader fields: $fields")
        val members = ProvinceLabelLayout::class.java.declaredMethods.map { it.name }
        assertTrue(members.none { it.contains("leader", ignoreCase = true) }, "leader functions: $members")
    }

    private fun rect(x0: Int, y0: Int, x1: Int, y1: Int) = intArrayOf(x0, y0, x1, y0, x1, y1, x0, y1)

    private fun request(id: String, rings: List<IntArray>, widthEm: Float, units: List<Offset> = emptyList()) =
        LabelRequest(id, Offset.Zero, rings, widthEm, sea = false, ownUnits = units)

    @Test
    fun visualCentreIsTheInsidePointFarthestFromTheBorder() {
        // A square: its middle.
        val sq = visualCentre(listOf(rect(0, 0, 100, 100)))!!
        assertEquals(50f, sq.x, 1f)
        assertEquals(50f, sq.y, 1f)
        // An L: the corner square, not the bounding box's middle (which is outside).
        val l = listOf(intArrayOf(0, 0, 300, 0, 300, 100, 100, 100, 100, 300, 0, 300))
        val c = visualCentre(l)!!
        assertTrue(ProvinceLabelLayout.chord(l, c, 0f) > 0f, "L centre $c outside")
        assertTrue(c.x in 40f..70f && c.y in 40f..70f, "L centre $c")
        // A square with a hole in the middle: off the hole.
        val holed = listOf(rect(0, 0, 300, 300), rect(100, 100, 200, 200))
        val h = visualCentre(holed)!!
        assertTrue(ProvinceLabelLayout.chord(holed, h, 0f) > 0f, "holed centre $h in the hole")
        // Two islands: the bigger one.
        val islands = listOf(rect(0, 0, 50, 50), rect(200, 0, 400, 200))
        val i = visualCentre(islands)!!
        assertEquals(300f, i.x, 2f)
        assertEquals(100f, i.y, 2f)
        // No area, no centre.
        assertEquals(null, visualCentre(emptyList()))
    }

    @Test
    fun badNumbersEndTheLayout() {
        val r = request("a", listOf(rect(0, 0, 4000, 1000)), Float.NaN)
        val p = ProvinceLabelLayout.place(listOf(r), emptyList(), 5000f, 5000f, 0.1f).single()
        assertEquals(NamePlace.NoRoom, p.place)
        assertEquals(r.centre, p.center)
        val wide = request("w", listOf(rect(0, 0, 4000, 1000)), Float.POSITIVE_INFINITY)
        assertEquals(NamePlace.NoRoom, ProvinceLabelLayout.place(listOf(wide), emptyList(), 5000f, 5000f, 0.1f).single().place)
        val ok = request("b", listOf(rect(0, 0, 4000, 1000)), 4f)
        assertTrue(ProvinceLabelLayout.place(listOf(ok), emptyList(), 5000f, 5000f, Float.NaN).isEmpty())
        assertTrue(ProvinceLabelLayout.place(listOf(ok), emptyList(), 5000f, 5000f, Float.POSITIVE_INFINITY).isEmpty())
        assertTrue(ProvinceLabelLayout.place(listOf(ok), emptyList(), 5000f, 5000f, 1e-40f).isEmpty())
        assertTrue(ProvinceLabelLayout.place(listOf(ok), emptyList(), 5000f, 5000f, 0.1f, fontScale = Float.NaN).isEmpty())
    }

    @Test
    fun aNameThatFitsLevelStaysLevelAtTheCentre() {
        val fitDp = 0.1f
        val r = request("a", listOf(rect(0, 0, 4000, 1000)), 4f)
        val p = ProvinceLabelLayout.place(listOf(r), emptyList(), 5000f, 5000f, fitDp).single()
        assertEquals(NamePlace.Centre, p.place)
        assertEquals(0f, p.angleDeg)
        assertEquals(r.centre, p.center)
        assertTrue(p.size > ProvinceLabelLayout.floorSize(fitDp, 1f), "a roomy name stays above the floor")
    }

    @Test
    fun aNameTiltsAlongTheLongAxisOnlyWhenLevelDoesNotFit() {
        val fitDp = 0.1f
        // A long thin strip at 25°: a level name sticks out, a tilted one fits.
        val strip = listOf(intArrayOf(130, 100, 3725, 1790, 3695, 1853, 100, 163))
        val r = request("s", strip, 8f)
        val floor = ProvinceLabelLayout.floorSize(fitDp, 1f)
        assertTrue(ProvinceLabelLayout.insideShare(r, r.centre!!, floor, 0f) < ProvinceLabelLayout.FIT_SHARE)
        val p = ProvinceLabelLayout.place(listOf(r), emptyList(), 5000f, 5000f, fitDp).single()
        assertEquals(25f, p.angleDeg, 5f)
        assertTrue(p.place != NamePlace.NoRoom, "the tilted name fits")
        assertTrue(ProvinceLabelLayout.insideShare(r, p.center, p.size, p.angleDeg) >= ProvinceLabelLayout.FIT_SHARE)
        // A strip at 45°: the name turns no further than the limit (owner report 2026-12-06).
        val steep = request("t", listOf(intArrayOf(0, 70, 70, 0, 4070, 4000, 4000, 4070)), 8f)
        val q = ProvinceLabelLayout.place(listOf(steep), emptyList(), 5000f, 5000f, fitDp).single()
        assertEquals(ProvinceLabelLayout.MAX_TILT, abs(q.angleDeg), 1e-3f)
    }

    @Test
    fun aMarkerAtTheCentreMovesTheNameInsideItsProvince() {
        val fitDp = 0.1f
        val r = request("a", listOf(rect(0, 0, 4000, 2000)), 4f)
        val c = r.centre!!
        val p = ProvinceLabelLayout.place(listOf(r), listOf(LabelObstacle(c, "a", ObstacleKind.Mark)), 5000f, 5000f, fitDp).single()
        assertEquals(NamePlace.Moved, p.place)
        assertTrue(ProvinceLabelLayout.insideShare(r, p.center, p.size, p.angleDeg) >= ProvinceLabelLayout.FIT_SHARE)
    }

    @Test
    fun aNameWithNoFreePlaceIsSmallestAtItsVisualCentre() {
        val fitDp = 0.1f
        // A province far too small for its name.
        val r = request("t", listOf(rect(1000, 1000, 1100, 1060)), 20f)
        val p = ProvinceLabelLayout.place(listOf(r), emptyList(), 5000f, 5000f, fitDp).single()
        assertEquals(NamePlace.NoRoom, p.place)
        assertEquals(r.centre, p.center)
        assertEquals(ProvinceLabelLayout.floorSize(fitDp, 1f), p.size, 1e-4f)
    }

    @Test
    fun theFloorIsNineDpOnScreenAtThreeTimes() {
        for (fitDp in floatArrayOf(0.05f, 0.1f, 0.3f)) for (fs in floatArrayOf(1f, 2f)) {
            assertEquals(9f * fs, ProvinceLabelLayout.floorSize(fitDp, fs) * fitDp * 3f, 1e-3f)
        }
        assertEquals(3f, ProvinceLabelLayout.FLOOR_ZOOM)
    }

    @Test
    fun namesKeepClearOfThePiecesAtTheirSizeWhereTheyStartToShow() {
        // The places of all names depend on this zoom: moving it moves names on every map.
        // Was 2.2×, below the old fade; queue 8 keeps names clear where they show, from 3.4×.
        assertEquals(ProvinceLabelLayout.FADE_FROM, ProvinceLabelLayout.CLEAR_ZOOM)
        // Pieces shrink in map pixels as the zoom grows (screen size grows slower than the zoom):
        // clear here means clear wherever a name shows.
        assertTrue(PieceSizes.GROWTH < 1f)
        assertTrue(ProvinceLabelLayout.CLEAR_ZOOM <= ProvinceLabelLayout.FADE_FROM)
    }

    @Test
    fun twoNamesAtOneCentreDoNotOverlap() {
        val fitDp = 0.1f
        // Two provinces side by side: each name stays in its own half.
        val a = request("a", listOf(rect(0, 0, 2000, 1000)), 4f)
        val b = request("b", listOf(rect(2000, 0, 4000, 1000)), 4f)
        val placed = ProvinceLabelLayout.place(listOf(a, b), emptyList(), 5000f, 5000f, fitDp)
        val boxes = placed.map { p -> ProvinceLabelLayout.Box(p.center, 4f * p.size / 2f, LINE_EM * p.size / 2f, p.angleDeg) }
        assertTrue(!boxes[0].overlaps(boxes[1]))
        assertNotNull(placed.firstOrNull { it.id == "b" })
        assertTrue(placed.all { abs(it.angleDeg) < 1e-6f })
    }
}
