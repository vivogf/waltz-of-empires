package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import io.github.ray.greatpowers.shared.orders.baseOf
import io.github.ray.greatpowers.shared.ui.OrderNumbers
import io.github.ray.greatpowers.shared.ui.freeMapArea
import io.github.ray.greatpowers.shared.ui.ResultMark
import io.github.ray.greatpowers.shared.ui.ResultNote
import io.github.ray.greatpowers.shared.ui.ResultsView
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Picking an order in the turn results (android.md §3) on real boards of the test game: a tap on
 * a line or a token picks its order, a tap on empty map picks none ([pickResult]); a pick lights
 * up the orders of its move ([linkedResults]); ‹ › step and wrap, a second tap drops the pick
 * ([ResultsView.tap], [ResultsView.stepOrder]); the panel's notes come from the core's report.
 * Planned in map pixels (fit 1) at the sizes of the 1600 × 720 phone, at three zooms.
 */
class ResultSelectionTest {
    private val model = ShippedMap.model
    private val fitPhone = 720f / model.height

    /** Token, line width and finger reach in map pixels on the phone at zoom [z] (density 2). */
    private class Sizes(val token: Float, val w: Float, val reach: Float)

    private fun sizes(z: Float) = Sizes(
        tokenContentPx(PieceSizes.TOKEN_DP * 2f, z) / fitPhone,
        RESULT_LINE_WIDTH.value * 2f / z / fitPhone,
        RESULT_TAP_REACH.value * 2f / z / fitPhone,
    )

    private val zooms = listOf(1.5f, 2.5f, MapViewport.MAX_ZOOM)

    private fun pick(turn: HistoryTurn, at: Offset, s: Sizes): Int? {
        val shapes = planResults(model, turn.layer, 1f, s.token, s.w, "England")
        val destroyed = destroyedPlaces(model, turn.layer, 1f, s.token, s.w, "England")
        return pickResult(model, turn.layer, shapes, destroyed, at, 1f, s.token, s.reach)
    }

    private fun HistoryTurn.index(vararg order: String): Int =
        layer.marks.indexOfFirst { it.order == order.toList() }.also { assertTrue(it >= 0, "no order ${order.toList()}") }

    /** The point at share [t] of polyline [pts]'s length. */
    private fun along(pts: List<Offset>, t: Float): Pair<Offset, Offset> {
        val total = pts.zipWithNext { a, b -> (b - a).getDistance() }.sum()
        var left = total * t
        for ((a, b) in pts.zipWithNext()) {
            val l = (b - a).getDistance()
            if (l >= left && l > 0f) return (a + (b - a) * (left / l)) to (b - a) / l
            left -= l
        }
        return pts.last() to Offset(1f, 0f)
    }

    @Test
    fun aTapOnALinePicksItsOrderWithinAFingersReach() {
        val bur = F1901.index("bur", "Move", "bel")
        val convoy = F1901.index("nth", "Convoy", "yor", "den")
        for (z in zooms) {
            val s = sizes(z)
            val shapes = planResults(model, F1901.layer, 1f, s.token, s.w, "England")
            for (i in listOf(bur, convoy)) {
                val line = shapes.single { it.index == i }.points
                val (mid, dir) = along(line, 0.5f)
                val side = Offset(-dir.y, dir.x)
                assertEquals(i, pick(F1901, mid, s), "on the line at zoom $z")
                assertTrue(pick(F1901, mid + side * (s.reach * 3f), s) != i, "three reaches off the line still picks it at zoom $z")
                // Beside the line within the reach, on a side where no other line is nearer.
                val beside = listOf(side, -side).map { mid + it * (s.reach * 0.8f) }
                    .firstOrNull { p -> shapes.none { it.index != i && distanceToLine(p, it.points) < distanceToLine(p, line) } }
                if (beside != null) assertEquals(i, pick(F1901, beside, s), "beside the line at zoom $z")
            }
        }
    }

    @Test
    fun aSupportJoinAndItsCrossingMoveEachKeepATapTarget() {
        val marks = listOf(
            ResultMark(listOf("bel", "Move", "eng"), "England", "success", false),
            ResultMark(listOf("lon", "Support", "bel", "eng"), "England", "success", false),
        )
        val layer = ResultsLayer(emptyList(), emptyList(), emptyMap(), marks, emptyList())
        val join = Offset(64.5f, 64.5f)
        val move = ResultShape(0, ResultKind.Move, listOf(Offset(24f, 64.5f), Offset(104f, 64.5f)),
            null, null, null, false)
        val support = ResultShape(1, ResultKind.SupportMove, listOf(Offset(64.5f, 25f), join),
            null, null, join, false)
        fun tap(at: Offset) = pickResult(model, layer, listOf(move, support), emptyList(),
            at, 1f, token = 30f, reach = 48f, lineWidth = 5f)

        assertEquals(1, tap(join), "centre of the support join over its move")
        assertEquals(1, tap(Offset(65f, 65f)), "the same tap rounded to screen pixels")
        assertEquals(1, tap(join + Offset(5f, 0f)), "the painted edge of the support join")
        assertEquals(0, tap(join + Offset(7f, 0f)), "the visible move beside the join")
    }

    @Test
    fun aTapOnATokenPicksTheOrderOfTheUnitShownThere() {
        // Fall 1901: Munich held; the army of Yorkshire stands in Denmark after its convoy.
        val hold = F1901.index("mun", "Hold")
        val moved = F1901.index("yor", "Move", "den")
        // Spring 1903: Austria's army from Vienna stands in Tyrolia; the German army it dislodged waits beside it.
        val arrived = S1903.index("vie", "Move", "tyr")
        val dislodged = S1903.index("tyr", "Move", "ven")
        for (z in zooms) {
            val s = sizes(z)
            assertEquals(hold, pick(F1901, model.unitAnchor("mun")!!, s), "Munich at zoom $z")
            assertEquals(moved, pick(F1901, model.unitAnchor("den")!!, s), "Denmark at zoom $z")
            assertEquals(arrived, pick(S1903, model.unitAnchor("tyr")!!, s), "Tyrolia's token at zoom $z")
            val disc = assertNotNull(dislodgedCenter(model, S1903.layer.retreating.single { baseOf(it.province) == "tyr" }.province, 1f, s.token))
            assertEquals(dislodged, pick(S1903, disc, s), "Tyrolia's dislodged disc at zoom $z")
        }
    }

    @Test
    fun aTapOnEmptyMapPicksNothing() {
        // Finland and the Barents Sea stand empty in Fall 1901, far from every line.
        for (z in zooms) {
            val s = sizes(z)
            val shapes = planResults(model, F1901.layer, 1f, s.token, s.w, "England")
            for (p in listOf("fin", "bar")) {
                val at = model.unitAnchor(p)!!
                assertTrue(F1901.layer.units.none { baseOf(it.province) == p })
                assertTrue(shapes.all { distanceToLine(at, it.points) > s.reach }, "a line passes near $p at zoom $z")
                assertNull(pick(F1901, at, s), "$p at zoom $z")
            }
        }
    }

    @Test
    fun aPickLightsUpTheOrdersOfItsMove() {
        val marks = F1904.layer.marks
        fun set(turn: HistoryTurn, vararg orders: List<String>) = orders.mapTo(HashSet()) { o -> turn.layer.marks.indexOfFirst { it.order == o } }
        // Tyrolia into Venice with the support of Trieste; Apulia into Venice with Rome's: two moves.
        val tyr = F1904.index("tyr", "Move", "ven")
        val tri = F1904.index("tri", "Support", "tyr", "ven")
        assertEquals(set(F1904, listOf("tyr", "Move", "ven"), listOf("tri", "Support", "tyr", "ven")), linkedResults(marks, tyr))
        assertEquals(linkedResults(marks, tyr), linkedResults(marks, tri))
        assertEquals(set(F1904, listOf("apu", "Move", "ven"), listOf("rom", "Support", "apu", "ven")), linkedResults(marks, F1904.index("apu", "Move", "ven")))
        // The English Channel into Belgium with two supports.
        assertEquals(
            set(F1904, listOf("eng", "Move", "bel"), listOf("bur", "Support", "eng", "bel"), listOf("ruh", "Support", "eng", "bel")),
            linkedResults(marks, F1904.index("ruh", "Support", "eng", "bel")),
        )
        // Serbia and Budapest moved into each other: two moves, each alone.
        assertEquals(setOf(F1904.index("ser", "Move", "bud")), linkedResults(marks, F1904.index("ser", "Move", "bud")))
        // The convoy to Denmark and the army it carried, from either.
        val convoy = setOf(F1901.index("nth", "Convoy", "yor", "den"), F1901.index("yor", "Move", "den"))
        assertEquals(convoy, linkedResults(F1901.layer.marks, F1901.index("nth", "Convoy", "yor", "den")))
        assertEquals(convoy, linkedResults(F1901.layer.marks, F1901.index("yor", "Move", "den")))
        // A hold stands alone.
        assertEquals(setOf(F1901.index("mun", "Hold")), linkedResults(F1901.layer.marks, F1901.index("mun", "Hold")))
        // The target outlined: the move's, the supported move's, the convoy's, a hold's own province.
        assertEquals("ven", resultTarget(listOf("tri", "Support", "tyr", "ven")))
        assertEquals("den", resultTarget(listOf("nth", "Convoy", "yor", "den")))
        assertEquals("spa", resultTarget(listOf("wes", "Move", "spa/sc")))
        assertEquals("mun", resultTarget(listOf("mun", "Hold")))
    }

    @Test
    fun aSecondTapDropsThePickAndTheStepsWrap() {
        val v = F1904.view
        val n = v.marks.size
        assertTrue(n > 3)
        assertNull(v.selected)
        val a = v.tap(2)
        assertEquals(2, a.selected)
        assertNull(a.tap(2).selected, "the same order again drops the pick")
        assertEquals(3, a.tap(3).selected, "another order takes the pick")
        assertNull(a.tap(null).selected, "a tap on nothing drops the pick")
        // › from no pick starts at the first order, ‹ at the last; both wrap.
        assertEquals(0, v.stepOrder(1).selected)
        assertEquals(n - 1, v.stepOrder(-1).selected)
        assertEquals(0, v.stepOrder(-1).stepOrder(1).selected)
        assertEquals(n - 1, v.stepOrder(1).stepOrder(-1).selected)
        assertEquals(3, a.stepOrder(1).selected)
        // A pick leaves «До хода»; another part drops the pick.
        assertFalse(a.copy(before = true).stepOrder(1).before)
        assertFalse(v.copy(before = true).tap(1).before)
        assertNull(S1903Retreat.view.tap(0).withPart(0).selected)
        // The pick says what the map outlines and keeps in sight.
        val tyr = v.marks.indexOfFirst { it.order == listOf("tri", "Support", "tyr", "ven") }
        val f = assertNotNull(v.tap(tyr).selection)
        assertEquals("tri", f.start)
        assertEquals("ven", f.target)
        assertEquals(listOf("tri", "tyr", "ven"), v.tap(tyr).selectedFocus)
    }

    @Test
    fun thePanelExplainsFromTheReport() {
        val v = BusyF1904.view
        fun notes(vararg order: String): List<ResultNote> = v.notes(v.marks.indexOfFirst { it.order == order.toList() })
        // Tyrolia bounced in Venice: the score there and its own strength.
        val tyr = notes("tyr", "Move", "ven")
        assertEquals("ven", tyr.filterIsInstance<ResultNote.Score>().single().province)
        assertTrue(tyr.any { it is ResultNote.Numbers && it.numbers is OrderNumbers.Strength }, "$tyr")
        // Greece moved on Serbia and was dislodged by the army from Albania.
        assertTrue(ResultNote.DislodgedBy("alb") in notes("gre", "Move", "ser"))
        // A cut support says by whom.
        val cut = notes("mos", "Support", "arm", "sev").filterIsInstance<ResultNote.Numbers>().map { it.numbers }
        assertTrue(cut.any { it is OrderNumbers.Support && it.result == "cut" && it.by != null }, "$cut")
        // An uncontested move adds nothing.
        assertEquals(emptyList(), notes("mid", "Move", "por"))
    }

    @Test
    fun aNamePillSlidesOffAPanelItsPlaceIsClearOf() {
        // The order card at the bottom left; Venice just right of it, its pill centred under it.
        val card = Rect(16f, 404f, 736f, 584f)
        val pill = Rect(700f, 450f, 860f, 480f)
        assertEquals(Offset(739f, 450f), clearOfCovers(pill, Offset(780f, 430f), listOf(card), 3f), "slides right")
        assertEquals(Offset(-149f, 450f), clearOfCovers(Rect(-100f, 450f, 60f, 480f), Offset(10f, 430f), listOf(Rect(14f, 404f, 736f, 584f)), 3f), "slides left")
        assertEquals(Offset(700f, 371f), clearOfCovers(Rect(700f, 390f, 860f, 420f), Offset(720f, 370f), listOf(card), 3f), "slides up")
        // A place under the card keeps its pill; a pill clear of every panel stays.
        assertEquals(pill.topLeft, clearOfCovers(pill, Offset(500f, 430f), listOf(card), 3f))
        assertEquals(Offset(900f, 100f), clearOfCovers(Rect(900f, 100f, 1000f, 130f), Offset(950f, 90f), listOf(card), 3f))
    }

    @Test
    fun aBrokenOrderLightsUpTheAttackThatBrokeIt() {
        val marks = BusyF1904.view.marks
        fun i(vararg o: String) = marks.indexOfFirst { it.order == o.toList() }.also { assertTrue(it >= 0, "no order ${o.toList()}") }
        // Moscow's support cut by Ukraine's attack, Bulgaria's by Rumania's.
        assertEquals(setOf(i("mos", "Support", "arm", "sev"), i("arm", "Move", "sev"), i("bla", "Support", "arm", "sev"), i("ukr", "Move", "mos")), linkedResults(marks, i("mos", "Support", "arm", "sev")))
        assertTrue(i("rum", "Move", "bul") in linkedResults(marks, i("bul", "Support", "gre", "ser")))
        // Greece's army, dislodged by the one from Albania.
        assertTrue(i("alb", "Move", "gre") in linkedResults(marks, i("gre", "Move", "ser")))
        // A support that held lights up only its own move.
        assertEquals(setOf(i("tri", "Support", "tyr", "ven"), i("tyr", "Move", "ven")), linkedResults(marks, i("tri", "Support", "tyr", "ven")))
    }

    @Test
    fun aSupportToHoldLightsUpTheOrderOfTheUnitItHolds() {
        fun mark(vararg o: String) = ResultMark(o.toList(), "Italy", "success", false)
        // Piedmont supports Trieste to hold, but Trieste itself supports Tyrolia into Venice.
        val marks = listOf(mark("pie", "Support", "tri"), mark("tri", "Support", "tyr", "ven"), mark("tyr", "Move", "ven"), mark("rom", "Hold"))
        assertEquals(setOf(0, 1), linkedResults(marks, 0))
        val asCore = listOf(mark("pie", "Support", "tri", "tri"), mark("tri", "Support", "tyr", "ven"), mark("tyr", "Move", "ven"))
        assertEquals(setOf(0, 1), linkedResults(asCore, 0))
    }

    @Test
    fun theResultsCameraFramesBesideALowCard() {
        // The phone: a top bar to 130 px, the order card at the bottom left, the bottom panel.
        val view = Rect(0f, 0f, 1600f, 720f)
        val safe = Rect(16f, 16f, 1584f, 704f)
        val covers = listOf(Rect(0f, 0f, 1012f, 130f), Rect(16f, 404f, 736f, 584f), Rect(0f, 600f, 1600f, 720f))
        // Order entry: the band above the card is too low, so the height is free of every panel.
        assertEquals(Rect(16f, 16f, 1584f, 704f), freeMapArea(view, safe, covers, 8f))
        // The results: the card takes the left instead, and the top and bottom bands stay.
        assertEquals(Rect(744f, 138f, 1584f, 592f), freeMapArea(view, safe, covers, 8f, sideways = true))
        // A band high enough is kept as it was.
        val high = listOf(Rect(0f, 0f, 1012f, 64f), Rect(16f, 500f, 736f, 584f))
        assertEquals(freeMapArea(view, safe, high, 8f), freeMapArea(view, safe, high, 8f, sideways = true))
    }

    @Test
    fun namePillAvoidsTheWingEvenWhenItMissesTheShaft() {
        val tip = Offset(100f, 50f)
        val shaft = listOf(Offset(10f, 50f), tip)
        val pill = Rect(72f, 58f, 120f, 86f)
        assertEquals(0f, PillObstacles(emptyList(), lines = listOf(shaft)).cost(pill).second)
        for (failed in listOf(false, true)) {
            val arrow = ResultHead(tip, Offset(1f, 0f), 20f, open = failed)
            val move = ResultShape(0, ResultKind.Move, shaft, arrow, null, null, failed)
            assertTrue(PillObstacles(emptyList(), lines = move.nameObstacles()).cost(pill).second > 0f)
        }
    }

    @Test
    fun aPillClearsItsOwnPieceAndPrefersASideFreeOfOtherPieces() {
        val token = 40f
        val at = Offset(500f, 300f)
        val size = Size(120f, 30f)
        val own = pieceBox(at, PieceReach.OnCentre, token)
        // Alone: under the badge when the other end lies higher, above the mark when it lies lower.
        val under = endNamePill(at, size, above = false, token, PieceReach.OnCentre, PillObstacles(emptyList()), 6f)
        assertFalse(under.overlaps(own), "$under on its own piece $own")
        assertTrue(under.top > at.y)
        val over = endNamePill(at, size, above = true, token, PieceReach.OnCentre, PillObstacles(emptyList()), 6f)
        assertFalse(over.overlaps(own), "$over on its own piece $own")
        assertTrue(over.bottom < at.y)
        // A unit right above: the pill takes a side that is free of it, and of its own piece.
        val north = pieceBox(Offset(500f, 240f), PieceReach.Token, token)
        val moved = endNamePill(at, size, above = true, token, PieceReach.OnCentre, PillObstacles(listOf(north)), 6f)
        assertFalse(moved.overlaps(north), "$moved on the unit above $north")
        assertFalse(moved.overlaps(own))
        // No side free: the side that covers the least of the others; here a big piece over the
        // side away from the line sends the pill to a side the small ones barely touch.
        val big = Rect(400f, 200f, 600f, 268f)
        val all = listOf(big, pieceBox(Offset(500f, 372f), PieceReach.Token, token), pieceBox(Offset(640f, 300f), PieceReach.Token, token), pieceBox(Offset(360f, 300f), PieceReach.Token, token))
        fun covered(r: Rect) = all.sumOf { o -> r.intersect(o).let { if (it.isEmpty) 0.0 else (it.width * it.height).toDouble() } }
        val least = endNamePill(at, size, above = true, token, PieceReach.OnCentre, PillObstacles(all), 6f)
        assertTrue(covered(least) < covered(over), "$least covers ${covered(least)}, above covers ${covered(over)}")
        // A linked line weighs above a piece: with every side on one or the other, the pill takes a piece.
        val line = listOf(Offset(300f, 230f), Offset(700f, 230f))
        val pieces = listOf(Rect(300f, 300f, 700f, 420f))
        val onPiece = endNamePill(at, size, above = true, token, PieceReach.OnCentre, PillObstacles(pieces, lines = listOf(line), lineReach = 5f), 6f)
        assertEquals(0f, PillObstacles(pieces, lines = listOf(line), lineReach = 5f).cost(onPiece).second, "$onPiece on the line")
        // A HUD panel under the place's side: the pill is judged where it slides to, off the panel.
        val card = Rect(300f, 330f, 700f, 500f)
        val slid = endNamePill(at, size, above = false, token, PieceReach.OnCentre, PillObstacles(listOf(pieceBox(Offset(500f, 270f), PieceReach.Token, token))), 6f, listOf(card))
        assertFalse(slid.overlaps(card), "$slid under the panel")
    }

    @Test
    fun aLinkedMoveKeepsItsLineInTheCornerOfAShortScreen() {
        // West Belgica supports Menapia into the Channel. The first row above it cuts the move.
        val lines = listOf(
            listOf(Offset(1187f, 350f), Offset(796f, 424f)),
            listOf(Offset(1174f, 451f), Offset(1110f, 451f), Offset(968f, 391f)),
        )
        checkCornerName(Offset(1198f, 448f), Size(247f, 48f), 40f, lines)
    }

    @Test
    fun aTwoLineNameClearsTheLongMoveAtTheLowerEdge() {
        // Rio de Janeiro to the Southwest Atlantic, with the results strip below.
        val move = listOf(Offset(1130f, 63f), Offset(1247f, 546f))
        checkCornerName(Offset(1254f, 576f), Size(208f, 88f), 43f, listOf(move))
    }

    private fun checkCornerName(at: Offset, size: Size, token: Float, lines: List<List<Offset>>) {
        val panels = listOf(Rect(16f, 121f, 736f, 464f), Rect(0f, 480f, 1168f, 600f))
        val screen = Rect(0f, 0f, 1280f, 600f)
        val obstacles = PillObstacles(emptyList(), lines = lines, lineReach = 10f)
        val pill = endNamePill(at, size, false, token, PieceReach.Token, obstacles, 6f, panels, screen)
        assertEquals(pill, screen.intersect(pill))
        assertFalse(panels.any { it.overlaps(pill) })
        assertFalse(pill.overlaps(pieceBox(at, PieceReach.Token, token)))
        assertEquals(0f, obstacles.cost(pill).second, "$pill covers its order")
    }

    @Test
    fun aNameMovedByTheBottomPanelClearsItsOwnBadge() {
        // Castile is beside the order card, with the bottom panel just below its badge.
        val at = Offset(780f, 416f)
        val token = 44.7f
        val panels = listOf(Rect(16f, 284f, 736f, 464f), Rect(0f, 480f, 1168f, 600f))
        val screen = Rect(0f, 0f, 1280f, 600f)
        val obstacles = PillObstacles(emptyList(), lines = listOf(listOf(at, Offset(1130f, 250f))), lineReach = 10f)
        val pill = endNamePill(at, Size(157f, 39f), false, token, PieceReach.OnCentre, obstacles, 6f, panels, screen)
        assertFalse(pill.overlaps(pieceBox(at, PieceReach.OnCentre, token)), "$pill on its own piece")
        assertFalse(panels.any { it.overlaps(pill) }, "$pill under a panel")
        assertEquals(pill, screen.intersect(pill))
        assertEquals(0f, obstacles.cost(pill).second, "$pill covers its line")
    }

    @Test
    fun movingTheNameOfTierraDelFuegoKeepsTheNearbyIslandVisible() {
        val at = Offset(1002f, 416f)
        val dot = Rect(1178f, 355f, 1212f, 389f)
        val panels = listOf(Rect(16f, 240f, 736f, 464f), Rect(0f, 480f, 1168f, 600f))
        val line = listOf(Offset(999f, 392f), Offset(956f, 79f))
        val obstacles = PillObstacles(listOf(dot), lines = listOf(line), lineReach = 10f)
        val screen = Rect(0f, 0f, 1280f, 600f)
        val pill = endNamePill(
            at, Size(250f, 39f), false, 43f, PieceReach.Token,
            obstacles, 6f, panels, screen, preferClearPieces = true,
        )
        assertFalse(pill.overlaps(pieceBox(at, PieceReach.Token, 43f)))
        assertFalse(pill.overlaps(dot))
        assertFalse(panels.any { it.overlaps(pill) })
        assertEquals(pill, screen.intersect(pill))
        assertEquals(0f, obstacles.cost(pill).second)
    }

    @Test
    fun aDestroyedUnitIsHitWhereItIsDrawn() {
        // The busy Fall 1904: Greece is destroyed. A tap tests the places drawn at the zoom step.
        val layer = F1904.layer
        assertTrue(layer.destroyed.isNotEmpty())
        val fit = 0.4f
        val tokenPx = PieceSizes.TOKEN_DP * 2f
        val widthPx = RESULT_LINE_WIDTH.value * 2f
        val off = (0..60).map { 1f + it * 0.05f }.filter { z ->
            val zq = planZoom(z)
            plannedDestroyed(ShippedMap.model, layer, fit, z, tokenPx, widthPx, "England") !=
                destroyedPlaces(ShippedMap.model, layer, fit, tokenContentPx(tokenPx, zq), widthPx / zq, "England")
        }
        assertTrue(off.isEmpty(), "hit-tested off the drawn place at zooms $off")
    }
}
