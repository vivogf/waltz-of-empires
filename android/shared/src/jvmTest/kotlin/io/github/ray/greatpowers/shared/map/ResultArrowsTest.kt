package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.orders.baseOf
import io.github.ray.greatpowers.shared.ui.ResultMark
import io.github.ray.greatpowers.shared.ui.ResultsFilter
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.round
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The geometry of the turn results on the classic map ([planResults]), from the map data only,
 * on the test game's Fall 1904 (android.md §1): head-to-head arcs, moves that converge on one
 * province, supports that join their own move, crosses on failed orders, the destroyed unit.
 * Planned in map pixels (fit 1) at the token sizes of a phone at the opening and the closest zoom.
 */
class ResultArrowsTest {
    private val model = ShippedMap.model

    /**
     * Token width and line width in map pixels on the 1600 × 720 phone (fit 720/3835): at the
     * zoom where the map covers the screen's width (where a game opens), at the review shots'
     * scale (0.62 screen px per map px) and at the closest zoom.
     */
    private val tokens = listOf(1600f / model.width * model.height / 720f, 0.62f * model.height / 720f, MapViewport.MAX_ZOOM).map(::sizes)

    /** Token width and line width in map pixels on the 1600 × 720 phone at zoom [z]. */
    private fun sizes(z: Float): Pair<Float, Float> {
        val fit = 720f / model.height
        return tokenContentPx(PieceSizes.TOKEN_DP * 2f, z) / fit to 2.5f * 2f / z / fit
    }

    private fun plan(layer: ResultsLayer, token: Float, w: Float) = planResults(model, layer, 1f, token, w)

    private fun List<ResultShape>.of(vararg order: String): ResultShape =
        single { s -> F1904.layer.marks[s.index].order == order.toList() }

    private fun length(pts: List<Offset>): Float = pts.zipWithNext { a, b -> (b - a).getDistance() }.sum()

    /** Distance from [p] to polyline [pts]. */
    private fun distance(p: Offset, pts: List<Offset>): Float = pts.zipWithNext { a, b ->
        val v = b - a
        val l2 = v.x * v.x + v.y * v.y
        val t = if (l2 == 0f) 0f else (((p - a).x * v.x + (p - a).y * v.y) / l2).coerceIn(0f, 1f)
        (a + v * t - p).getDistance()
    }.min()

    /** Share of the polyline's length from its start to the point nearest [p]. */
    private fun fraction(p: Offset, pts: List<Offset>): Float {
        var best = Float.MAX_VALUE
        var at = 0f
        var run = 0f
        for ((a, b) in pts.zipWithNext()) {
            val v = b - a
            val l = v.getDistance()
            val t = if (l == 0f) 0f else (((p - a).x * v.x + (p - a).y * v.y) / (l * l)).coerceIn(0f, 1f)
            val d = (a + v * t - p).getDistance()
            if (d < best) { best = d; at = run + t * l }
            run += l
        }
        return at / run
    }

    private fun side(a: Offset, b: Offset, p: Offset): Float = (b - a).let { v -> v.x * (p - a).y - v.y * (p - a).x }

    private fun angle(u: Offset, v: Offset): Double =
        Math.toDegrees(acos(((u.x * v.x + u.y * v.y) / (u.getDistance() * v.getDistance())).toDouble().coerceIn(-1.0, 1.0)))

    @Test
    fun serbiaAndBudapestMoveHeadToHeadOnTwoArcs() {
        val v = F1904.view
        // Both armies stay where they stood.
        for (p in listOf("ser", "bud")) {
            assertEquals(v.board.units.single { baseOf(it.province) == p }, v.after.units.single { baseOf(it.province) == p })
        }
        for ((token, w) in tokens) {
            val shapes = plan(F1904.layer, token, w)
            val sb = shapes.of("ser", "Move", "bud")
            val bs = shapes.of("bud", "Move", "ser")
            val sh = assertNotNull(sb.head)
            val bh = assertNotNull(bs.head)
            assertTrue(sh.open && bh.open, "both bounced: open heads")
            assertTrue((sh.tip - bh.tip).getDistance() > token * 0.5f, "the heads overlap at token $token")
            val sx = assertNotNull(sb.cross)
            val bx = assertNotNull(bs.cross)
            assertTrue((sx - bx).getDistance() > token * 0.5f, "the crosses overlap at token $token")
            // The arcs bulge to opposite sides of the straight line between the armies.
            val a = model.unitAnchor("ser")!!
            val b = model.unitAnchor("bud")!!
            val m1 = sb.points[sb.points.size / 2]
            val m2 = bs.points[bs.points.size / 2]
            assertTrue(side(a, b, m1) * side(a, b, m2) < 0f, "the arcs are on one side")
            assertTrue(abs(side(a, b, m1)) / (b - a).getDistance() > token * 0.3f, "the Serbian arc is nearly straight")
            // Each head points at its own target and stands inside it.
            assertEquals("bud", model.provinceAt(sh.tip))
            assertEquals("ser", model.provinceAt(bh.tip))
        }
    }

    @Test
    fun tyroliaAndApuliaConvergeOnVeniceAndTheirSupportsJoinTheirOwnMoves() {
        for ((token, w) in tokens) {
            val shapes = plan(F1904.layer, token, w)
            val tyr = shapes.of("tyr", "Move", "ven")
            val apu = shapes.of("apu", "Move", "ven")
            // Venice stood empty: both aim at its centre's dot.
            assertTrue(F1904.view.board.units.none { baseOf(it.province) == "ven" })
            val ven = model.scAnchors().getValue("ven")
            for (m in listOf(tyr, apu)) {
                val h = assertNotNull(m.head)
                assertTrue(h.open, "a bounce has an open head")
                assertNotNull(m.cross, "a bounce has a cross")
                assertEquals("ven", model.provinceAt(h.tip), "the head of ${m.index} ends outside Venice at token $token")
                // It points into Venice, at the dot, and leaves a gap there.
                assertTrue(angle(h.direction, ven - h.tip) < 30.0, "the head of ${m.index} points away from the dot")
                assertTrue((h.tip - ven).getDistance() > w, "no gap at the dot of Venice at token $token")
            }
            assertTrue(angle(tyr.head!!.tip - ven, apu.head!!.tip - ven) > 60.0, "both heads come from one side")
            // Both supports joined their own move's line and succeeded; both moves bounced.
            val rom = shapes.of("rom", "Support", "apu", "ven")
            val tri = shapes.of("tri", "Support", "tyr", "ven")
            for ((s, m, other) in listOf(Triple(rom, apu, tyr), Triple(tri, tyr, apu))) {
                assertEquals(ResultKind.SupportMove, s.kind)
                val j = assertNotNull(s.join)
                assertTrue(distance(j, m.points) < 1f, "support ${s.index} does not join its move")
                assertTrue(distance(j, other.points) > token * 0.3f, "support ${s.index} joins the other move")
                assertEquals(j, s.points.last())
                assertNull(s.cross, "a support that succeeded has no cross")
                assertFalse(s.failed)
            }
            assertTrue(tyr.failed && apu.failed)
        }
    }

    @Test
    fun aFailedMovesCrossSitsOnTheFirstThirdOfItsLine() {
        for ((token, w) in tokens) {
            val shapes = plan(F1904.layer, token, w)
            val failed = shapes.filter { it.kind == ResultKind.Move && it.failed }
            assertTrue(failed.size >= 6, "F1904 has bounced moves")
            for (s in failed) {
                if (touching(F1904.layer, F1904.layer.marks[s.index].order, token, w)) continue
                val x = assertNotNull(s.cross)
                val order = F1904.layer.marks[s.index].order
                if (s.crossSize < 1f) {
                    // A line too short for a full cross beside its head: a smaller one, on its first
                    // two thirds or just behind its start.
                    assertTrue(distance(x, s.points) < token * 0.21f, "the cross of $order is off its line")
                    assertTrue(fraction(x, s.points) <= 0.6f, "the small cross of $order at ${fraction(x, s.points)} of the line")
                    continue
                }
                assertTrue(distance(x, s.points) < 1f, "the cross of ${s.index} is off its line")
                // A token beside the line or the head pushes the cross along it, never off its first two thirds.
                val f = fraction(x, s.points)
                assertTrue(f in 0.149f..0.6f, "the cross of $order at $f of the line")
            }
            // On a long line, with nothing in the way, the cross stands on the first third at full
            // size. At the opening zoom Apulia's line into Venice is a token long: too short for that.
            for (o in listOf(listOf("apu", "Move", "ven"), listOf("ser", "Move", "bud"), listOf("bud", "Move", "ser"))) {
                val s = shapes.of(*o.toTypedArray())
                if (o[0] == "apu" && token == tokens.first().first) continue
                val f = fraction(s.cross!!, s.points)
                assertTrue(f in 0.27f..0.36f && s.crossSize == 1f, "the cross of $o at $f of the line, size ${s.crossSize}, at token $token")
            }
            // A move that succeeded: a filled head and no cross.
            val ok = shapes.of("alb", "Move", "gre")
            assertFalse(ok.head!!.open)
            assertNull(ok.cross)
            assertEquals("gre", model.provinceAt(ok.head!!.tip))
        }
    }

    @Test
    fun aCutSupportHasACrossOnItsDashedLine() {
        val (token, w) = tokens.first()
        val shapes = plan(F1904.layer, token, w)
        val cut = shapes.of("bul", "Support", "gre", "ser")
        assertEquals("supportCut", F1904.layer.marks[cut.index].result)
        assertEquals(ResultKind.SupportMove, cut.kind)
        val x = assertNotNull(cut.cross)
        assertTrue(distance(x, cut.points) < 1f, "the cross is off the dashed line")
        // The move it supported failed on its own: its own cross, on its own line.
        val move = shapes.of("gre", "Move", "ser")
        assertTrue(distance(cut.join!!, move.points) < 1f)
        assertTrue(distance(move.cross!!, move.points) < 1f)
        for (hold in shapes.filter { it.kind == ResultKind.SupportHold }) {
            assertNull(hold.head)
            assertEquals(token * HOLD_RING_RADIUS, (hold.points.last() - assertNotNull(hold.held)).getDistance(), 0.01f)
        }
    }

    @Test
    fun theDestroyedArmyOfGreeceIsListedWhereItStood() {
        val v = F1904.view
        val gre = v.destroyed.single()
        assertEquals("gre", baseOf(gre.province))
        assertEquals("Turkey", gre.nation)
        // Albania's army took Greece: the destroyed one stands beside it, clear of its token.
        for ((token, w) in tokens) {
            val at = destroyedPlaces(model, F1904.layer, 1f, token, w).single().second
            assertEquals("gre", model.provinceAt(at), "the destroyed army left Greece")
            assertTrue((at - model.unitAnchor("alb")!!).getDistance() > token, "the destroyed army stands on Albania's")
        }
    }

    /** The round pieces the map draws under the results: centre, radius (map px), what it is. */
    private fun pieces(layer: ResultsLayer, token: Float, w: Float): List<Triple<Offset, Float, String>> {
        val sc = model.scAnchors()
        val units = layer.units.map { u ->
            val ring = baseOf(u.province) in sc
            Triple(model.unitAnchor(u.province)!!, token * if (ring) PieceSizes.RING_OUTER / 2f else 0.5f, "unit ${u.province}")
        }
        val disc = token * (PieceSizes.DISLODGED_RADIUS + PieceSizes.DISLODGED_STROKE / 2f)
        val waiting = layer.retreating.map { d -> Triple(dislodgedCenter(model, d.province, 1f, token)!!, disc, "dislodged ${d.province}") }
        val destroyed = destroyedPlaces(model, layer, 1f, token, w).map { (u, at) -> Triple(at, disc, "destroyed ${u.province}") }
        return units + waiting + destroyed
    }

    /**
     * Whether the piece a move leaves and the piece it goes to already overlap at this token size
     * (Belgium's dislodged disc and Holland's ring in Fall 1904 at the opening zoom): no line fits
     * between them, so only its head shows.
     */
    private fun touching(layer: ResultsLayer, order: List<String>, token: Float, w: Float): Boolean {
        if (order.getOrNull(1)?.startsWith("Move") != true) return false
        val all = pieces(layer, token, w)
        val from = layer.retreating.firstOrNull { baseOf(it.province) == baseOf(order[0]) }?.let { dislodgedCenter(model, it.province, 1f, token) }
            ?: model.unitAnchor(order[0])!!
        val to = layer.units.firstOrNull { baseOf(it.province) == baseOf(order[2]) }?.let { model.unitAnchor(it.province) } ?: return false
        val a = all.firstOrNull { it.first == from } ?: return false
        val b = all.first { it.first == to }
        return (a.first - b.first).getDistance() < a.second + b.second
    }

    private val scenes = listOf("F1901" to F1901, "S1903" to S1903, "S1903 retreat" to S1903Retreat, "S1904 retreat" to S1904Retreat, "F1904" to F1904)

    @Test
    fun noLineStartsHeadOrCrossLandsOnAToken() {
        val bad = mutableListOf<String>()
        for ((name, turn) in scenes) for ((token, w) in tokens) {
            val layer = turn.layer
            val all = pieces(layer, token, w)
            for (s in planResults(model, layer, 1f, token, w)) {
                val order = layer.marks[s.index].order
                if (touching(layer, order, token, w)) continue
                val arrival = if (!s.failed && order[1].startsWith("Move")) {
                    layer.units.firstOrNull { baseOf(it.province) == baseOf(order[2]) }
                } else null
                // After a retreat the other army or fleet holds the origin.
                // Check the round cap against that unit's visible outline too.
                val holder = if (s.kind == ResultKind.Retreat && arrival != null) {
                    layer.units.firstOrNull { baseOf(it.province) == baseOf(order[0]) }
                } else null
                fun check(what: String, p: Offset) = all.forEach { (c, r, piece) ->
                    val contact = when (what) {
                        "head" -> arrival
                        "start" -> holder
                        else -> null
                    }
                    val radius = if (contact != null && piece == "unit ${contact.province}") {
                        val d = p - c
                        val cap = if (what == "start") resultLineWidth(w, layer.marks[s.index].own) / 2f + w * EDGE_SHARE else 0f
                        if (d == Offset.Zero) token * 0.5f else tokenEdge(contact.type == "Fleet", token, d / d.getDistance()) + cap - 0.001f
                    } else r
                    if ((p - c).getDistance() < radius) bad += "$name token ${token.toInt()}: $order $what on $piece"
                }
                check("start", s.points.first())
                s.head?.let { h ->
                    val back = h.tip - h.direction * h.length
                    val n = Offset(-h.direction.y, h.direction.x) * (h.length * 0.6f)
                    check("head", h.tip); check("head", back); check("head", back + n); check("head", back - n)
                }
                s.cross?.let { check("cross", it) }
            }
        }
        assertTrue(bad.isEmpty(), "${bad.size} clashes:\n" + bad.distinct().joinToString("\n"))
    }

    /** The badges of the units on centres in [layer]: centre, radius (map px), what it is; England's own centres have the wider badge. */
    private fun badges(layer: ResultsLayer, token: Float): List<Triple<Offset, Float, String>> {
        val sc = model.scAnchors()
        val dot = token * PieceSizes.MARK_DP / PieceSizes.TOKEN_DP
        return layer.units.filter { baseOf(it.province) in sc }.map { u ->
            val own = layer.centres[baseOf(u.province)] == "England"
            Triple(scBadgeCentre(model.unitAnchor(u.province)!!, token), scBadgeRadius(dot, own), "badge ${u.province}")
        }
    }

    @Test
    fun noLineStartsHeadOrCrossLandsOnABadge() {
        val bad = mutableListOf<String>()
        var checked = 0
        for ((name, turn) in scenes) for ((token, w) in tokens) {
            val layer = turn.layer
            val all = badges(layer, token)
            for (s in planResults(model, layer, 1f, token, w, human = "England")) {
                val order = layer.marks[s.index].order
                if (touching(layer, order, token, w)) continue
                checked++
                fun check(what: String, p: Offset) = all.forEach { (c, r, piece) ->
                    if ((p - c).getDistance() < r) bad += "$name token ${token.toInt()}: $order $what on $piece"
                }
                check("start", s.points.first())
                s.head?.let { h ->
                    val back = h.tip - h.direction * h.length
                    val n = Offset(-h.direction.y, h.direction.x) * (h.length * 0.6f)
                    check("head", h.tip); check("head", back); check("head", back + n); check("head", back - n)
                }
                s.cross?.let { check("cross", it) }
            }
        }
        assertTrue(checked > 100, "lines checked: $checked")
        assertTrue(bad.isEmpty(), "${bad.size} clashes:\n" + bad.distinct().joinToString("\n"))
    }

    /**
     * Review fix: the ring of a centre that changed owner reaches beyond the badge (or the dot) it
     * goes around ([changeRingOuter]). No line starts, and no head, cross or destroyed unit lies,
     * on it. Every Fall of the test game, England the player: its Retreat part, where the centres
     * change hands, and its busy Movement part with those changes drawn too.
     */
    @Test
    fun noLineStartsHeadOrCrossLandsOnAChangeRing() {
        val layers = (1902..1904).flatMap { y ->
            val retreat = HistoryTurn(PhaseDto(y, "Fall", "Movement"), 1)
            val movement = HistoryTurn(PhaseDto(y, "Fall", "Movement"))
            listOf("$y retreat" to retreat.layer, "$y movement" to movement.layer.copy(centreChanges = retreat.layer.centreChanges))
        }
        val bad = mutableListOf<String>()
        var checked = 0
        var ringed = 0
        for ((scene, layer) in layers) for ((token, w) in tokens) {
            val dot = token * PieceSizes.MARK_DP / PieceSizes.TOKEN_DP
            val rings = changeRings(model, layer, "England").map { r ->
                if (r.onBadge) Triple(scBadgeCentre(r.at, token), changeRingOuter(changeRingRadius(scBadgeRadius(dot, r.own), w), w), "ring ${r.province}")
                else Triple(r.at, changeRingOuter(token * CHANGE_RING, w), "ring ${r.province}")
            }
            if (rings.isEmpty()) continue
            ringed += rings.size
            val name = "$scene token ${token.toInt()}"
            for (s in planResults(model, layer, 1f, token, w, human = "England")) {
                val order = layer.marks[s.index].order
                if (touching(layer, order, token, w)) continue
                checked++
                fun check(what: String, p: Offset) = rings.forEach { (c, r, ring) ->
                    if ((p - c).getDistance() < r) bad += "$name: $order $what on $ring"
                }
                check("start", s.points.first())
                s.head?.let { h ->
                    val back = h.tip - h.direction * h.length
                    val n = Offset(-h.direction.y, h.direction.x) * (h.length * 0.6f)
                    check("head", h.tip); check("head", back); check("head", back + n); check("head", back - n)
                }
                s.cross?.let { check("cross", it) }
            }
            val disc = token * (PieceSizes.DISLODGED_RADIUS + PieceSizes.DISLODGED_STROKE / 2f)
            for ((u, at) in destroyedPlaces(model, layer, 1f, token, w, "England")) for ((c, r, ring) in rings) {
                if ((at - c).getDistance() < r + disc) bad += "$name: destroyed ${u.province} on $ring"
            }
        }
        assertTrue(ringed > 20 && checked > 100, "rings $ringed, lines checked $checked")
        assertTrue(bad.isEmpty(), "${bad.size} clashes:\n" + bad.distinct().joinToString("\n"))
    }

    @Test
    fun aDestroyedUnitClearsEveryToken() {
        for ((name, turn) in scenes) for ((token, w) in tokens) {
            val all = pieces(turn.layer, token, w)
            val mine = all.filter { it.third.startsWith("destroyed") }
            for ((at, r, what) in mine) for ((c, r2, other) in all) {
                if (other == what) continue
                assertTrue((at - c).getDistance() >= r + r2, "$name token ${token.toInt()}: $what covers $other")
            }
        }
        assertTrue(pieces(S1903Retreat.layer, tokens.first().first, tokens.first().second).any { it.third == "destroyed tyr" })
    }

    @Test
    fun threeMovesIntoBelgiumArriveAtLeastFiftyDegreesApart() {
        for ((token, w) in tokens) {
            val shapes = planResults(model, F1901.layer, 1f, token, w).filter { F1901.layer.marks[it.index].order.let { o -> o[1] == "Move" && o[2] == "bel" } }
            assertEquals(3, shapes.size)
            for ((i, a) in shapes.withIndex()) for (b in shapes.drop(i + 1)) {
                val deg = angle(a.head!!.direction, b.head!!.direction)
                assertTrue(deg >= 49.0, "${F1901.layer.marks[a.index].order} and ${F1901.layer.marks[b.index].order} arrive $deg° apart at token $token")
            }
        }
    }

    @Test
    fun aSupportJoinsTheMiddleOfItsMove() {
        for ((token, w) in tokens) {
            val shapes = plan(F1904.layer, token, w)
            for ((sup, move) in listOf(listOf("rom", "Support", "apu", "ven") to listOf("apu", "Move", "ven"), listOf("tri", "Support", "tyr", "ven") to listOf("tyr", "Move", "ven"))) {
                val s = shapes.of(*sup.toTypedArray())
                val m = shapes.of(*move.toTypedArray())
                val f = fraction(s.join!!, m.points)
                assertTrue(f in 0.45f..0.65f, "$sup joins at $f of its move")
            }
        }
    }

    @Test
    fun eachSupportJoinsItsOwnArcFromItsOwnSideInAnyMarkOrder() {
        val units = listOf("par" to "France", "bur" to "Germany", "bel" to "France", "gas" to "Germany")
            .map { UnitDto(it.first, it.second, "Army") }
        val marks = listOf(
            ResultMark(listOf("par", "Move", "bur"), "France", "bounce", own = true),
            ResultMark(listOf("bur", "Move", "par"), "Germany", "bounce", own = false),
            ResultMark(listOf("bel", "Support", "par", "bur"), "France", "success", own = true),
            ResultMark(listOf("gas", "Support", "bur", "par"), "Germany", "success", own = false),
        )
        var permutations = listOf(emptyList<ResultMark>())
        for (mark in marks) permutations = permutations.flatMap { previous ->
            (0..previous.size).map { i -> previous.toMutableList().apply { add(i, mark) } }
        }
        assertEquals(24, permutations.distinct().size)
        val (token, w) = sizes(4f)
        val a = model.unitAnchor("par")!!
        val b = model.unitAnchor("bur")!!
        for (ordering in permutations) {
            val layer = ResultsLayer(units, emptyList(), ShippedMap.start.supplyCenters, ordering, emptyList())
            val shapes = plan(layer, token, w).associateBy { ordering[it.index] }
            fun checkSupport(mark: ResultMark, ownMove: ResultMark, opposite: ResultMark) {
                val support = shapes.getValue(mark)
                val move = shapes.getValue(ownMove)
                val other = shapes.getValue(opposite)
                assertTrue(move.failed && assertNotNull(move.head).open)
                assertNotNull(move.cross)
                assertEquals(ResultKind.SupportMove, support.kind)
                assertFalse(support.failed)
                assertNull(support.cross)
                val join = assertNotNull(support.join)
                assertEquals(join, support.points.last())
                assertTrue(distance(join, move.points) < 1f && distance(join, other.points) > w, "$mark on wrong shaft")
                val supporter = model.unitAnchor(mark.order.first())!!
                assertTrue(side(a, b, supporter) * side(a, b, join) > 0f, "$mark crosses the answering move in $ordering")
            }
            checkSupport(marks[2], marks[0], marks[1])
            checkSupport(marks[3], marks[1], marks[0])
        }
    }

    @Test
    fun theDestroyedListFollowsTheFilter() {
        val v = F1904.view
        // A unit the core disbands with no order (a forced disband): an English fleet in Wales.
        val wales = UnitDto("wal", "England", "Fleet")
        val forced = v.copy(reports = v.reports.map { if (it == v.report) it.copy(disbanded = it.disbanded + wales) else it })
        fun under(f: ResultsFilter) = forced.copy(filter = f).destroyed.map { baseOf(it.province) }.toSet()
        assertEquals(setOf("gre", "wal"), under(ResultsFilter.All))
        assertTrue("wal" in under(ResultsFilter.Mine), "the player's forced disband vanished under «Мои»")
        assertTrue("wal" in under(ResultsFilter.Power("England")))
        assertFalse("wal" in under(ResultsFilter.Power("Turkey")))
        assertTrue("gre" in under(ResultsFilter.Power("Turkey")), "Turkey's destroyed army vanished under Turkey's filter")
    }

    private fun synthetic(units: List<String>, vararg orders: Pair<List<String>, String>) = ResultsLayer(
        units.map { UnitDto(it, "Russia", if (it in setOf("ion", "eas")) "Fleet" else "Army") }, emptyList(), emptyMap(),
        orders.map { (o, r) -> ResultMark(o, "Russia", r, false) }, emptyList(),
    )

    @Test
    fun fourMovesIntoAnEmptyProvinceKeepTheirHeadsApart() {
        val layer = synthetic(
            listOf("war", "bud", "ukr", "vie"),
            listOf("war", "Move", "gal") to "bounce", listOf("bud", "Move", "gal") to "bounce",
            listOf("ukr", "Move", "gal") to "bounce", listOf("vie", "Move", "gal") to "bounce",
        )
        val gal = model.unitAnchor("gal")!!
        for ((token, w) in tokens) {
            val heads = planResults(model, layer, 1f, token, w).map { it.head!! }
            assertEquals(4, heads.size)
            for (h in heads) assertTrue((h.tip - gal).getDistance() >= h.length, "a head ends ${(h.tip - gal).getDistance()} from Galicia's centre at token $token")
            for ((i, a) in heads.withIndex()) for (b in heads.drop(i + 1)) {
                assertTrue((a.tip - b.tip).getDistance() >= a.length, "two heads overlap at token $token")
                // Warsaw and Ukraine lie on one side of Galicia: they arrive 50° apart all the same.
                val deg = angle(a.direction, b.direction)
                assertTrue(deg >= 49.0, "two moves into Galicia arrive $deg° apart at token $token")
            }
        }
    }


    @Test
    fun nearbyMovesRemainSelectableAtTheNearestScreenPixel() {
        val board = model
        val fit = MapViewport.fitScale(board.width, board.height, 1280f, 600f)
        val token = tokenContentPx(PieceSizes.TOKEN_DP * 2f, 1f)
        val layer = ResultsLayer(
            listOf(UnitDto("ber", "Italy", "Army"), UnitDto("kie", "Italy", "Army")),
            emptyList(), emptyMap(),
            listOf(listOf("kie", "Move", "ber"), listOf("mun", "Move", "kie")).map { ResultMark(it, "Italy", "success", own = false) },
            emptyList(), emptySet(), emptyList(),
        )
        val w = RESULT_LINE_WIDTH.value * 2f
        val shapes = planResults(board, layer, fit, token, w)
        assertEquals(2, shapes.size)
        val origin = Offset((1280f - board.width * fit) / 2f, (600f - board.height * fit) / 2f)
        assertTrue((shapes[0].head!!.tip - shapes[1].head!!.tip).getDistance() > w * EDGE_SHARE)
        for (shape in shapes) {
            val screen = origin + shape.head!!.tip
            val tap = Offset(round(screen.x), round(screen.y)) - origin
            assertEquals(shape.index, pickResult(board, layer, shapes, emptyList(), tap, fit, token, RESULT_TAP_REACH.value * 2f, w))
        }
    }

    @Test
    fun atlanticChainedMovesRemainSelectableAtTheNearestScreenPixel() {
        val board = ShippedMap.modelOf("atlanticcolonies")
        val fit = MapViewport.fitScale(board.width, board.height, 1280f, 600f)
        val token = tokenContentPx(PieceSizes.TOKEN_DP * 2f, 1f)
        val layer = ResultsLayer(
            listOf(UnitDto("sma", "Italy", "Army"), UnitDto("mci", "Italy", "Army")),
            emptyList(), emptyMap(),
            listOf(listOf("mer", "Move", "sma"), listOf("sma", "Move", "mci")).map { ResultMark(it, "Italy", "success", own = false) },
            emptyList(), emptySet(), emptyList(),
        )
        val w = RESULT_LINE_WIDTH.value * 2f
        val shapes = planResults(board, layer, fit, token, w)
        assertEquals(2, shapes.size)
        val origin = Offset((1280f - board.width * fit) / 2f, (600f - board.height * fit) / 2f)
        for (shape in shapes) {
            val tip = shape.head!!.tip
            val dest = layer.marks[shape.index].order[2]
            assertEquals(dest, board.provinceAt(tip / fit), "the tip of ${shape.index} left $dest")
            val screen = origin + tip
            val tap = Offset(round(screen.x), round(screen.y)) - origin
            assertEquals(shape.index, pickResult(board, layer, shapes, emptyList(), tap, fit, token, RESULT_TAP_REACH.value * 2f, w))
        }
    }

    @Test
    fun unusedConvoysMeetBetweenThePortsEvenWhenTheArmyStayedPut() {
        val board = ShippedMap.modelOf("atlanticcolonies")
        val fit = MapViewport.fitScale(board.width, board.height, 1280f, 600f)
        val token = tokenContentPx(PieceSizes.TOKEN_DP * 2f, 1f)
        val layer = ResultsLayer(
            listOf(UnitDto("alg", "Italy", "Army"), UnitDto("bse", "Italy", "Fleet"), UnitDto("sgi", "Italy", "Fleet")),
            emptyList(), emptyMap(),
            listOf(ResultMark(listOf("alg", "Hold"), "Italy", "success", own = false)) +
                listOf("bse", "sgi").map { ResultMark(listOf(it, "Convoy", "alg", "nmo"), "Italy", "convoyUnused", own = false) },
            emptyList(), emptySet(), emptyList(),
        )
        val shapes = planResults(board, layer, fit, token, RESULT_LINE_WIDTH.value * 2f)
        val ports = listOf(board.unitAnchor("alg")!!, board.scAnchors()["nmo"] ?: board.unitAnchor("nmo")!!).map { it * fit }
        val convoys = shapes.filter { it.kind == ResultKind.Convoy }
        assertEquals(2, convoys.size)
        for (convoy in convoys) {
            assertTrue(convoy.unused && !convoy.failed)
            assertTrue(distance(convoy.join!!, ports) < 0.01f, "join outside the route between ports")
        }
    }

    @Test
    fun eachFleetOfAConvoyChainJoinsTheMoveNearestToIt() {
        val layer = synthetic(
            listOf("syr", "ion", "eas"),
            listOf("tun", "Move", "syr") to "success", listOf("ion", "Convoy", "tun", "syr") to "success", listOf("eas", "Convoy", "tun", "syr") to "success",
        )
        for ((token, w) in tokens) {
            val shapes = planResults(model, layer, 1f, token, w)
            val move = shapes.single { it.kind == ResultKind.Move }
            val ion = shapes.single { layer.marks[it.index].order[0] == "ion" }
            val eas = shapes.single { layer.marks[it.index].order[0] == "eas" }
            assertTrue(fraction(ion.join!!, move.points) < fraction(eas.join!!, move.points), "the eastern fleet joins west of the Ionian one")
            for ((s, fleet) in listOf(ion to "ion", eas to "eas")) {
                val at = model.unitAnchor(fleet)!!
                assertTrue((s.join!! - at).getDistance() <= distance(at, move.points) + token * 0.25f, "$fleet joins far from its nearest point on the move")
            }
        }
    }

    @Test
    fun aThirdMoveIntoAHeadToHeadPairKeepsTheirArcs() {
        val layer = synthetic(
            listOf("ser", "bud", "gal"),
            listOf("ser", "Move", "bud") to "bounce", listOf("bud", "Move", "ser") to "bounce", listOf("gal", "Move", "bud") to "bounce",
        )
        assertTwoArcs(layer, "ser", "bud")
    }

    @Test
    fun aConvoyedMoveHeadToHeadAlsoBendsIntoTwoArcs() {
        val layer = synthetic(
            listOf("bre", "pic"),
            listOf("bre", "MoveViaConvoy", "pic") to "bounce", listOf("pic", "Move", "bre") to "bounce",
        )
        assertTwoArcs(layer, "bre", "pic")
    }

    private fun assertTwoArcs(layer: ResultsLayer, from: String, to: String) {
        for ((token, w) in tokens) {
            val shapes = planResults(model, layer, 1f, token, w)
            val there = shapes.single { layer.marks[it.index].order.let { o -> o[0] == from && o[2] == to } }
            val back = shapes.single { layer.marks[it.index].order.let { o -> o[0] == to && o[2] == from } }
            val a = model.unitAnchor(from)!!
            val b = model.unitAnchor(to)!!
            val m1 = there.points[there.points.size / 2]
            val m2 = back.points[back.points.size / 2]
            assertTrue(side(a, b, m1) * side(a, b, m2) < 0f, "the arcs $from-$to are on one side at token $token")
            for (m in listOf(m1, m2)) assertTrue(abs(side(a, b, m)) / (b - a).getDistance() > w, "the arcs $from-$to touch at token $token")
        }
    }

    @Test
    fun aSupportDoesNotRunAlongAMove() {
        // Rome supports Tuscany into Venice from behind Tuscany, beside Venice's move into Rome.
        // At the opening zoom Tuscany's move is shorter than its tokens: no line keeps clear there.
        for ((token, w) in tokens.drop(1)) {
            val shapes = planResults(model, S1903.layer, 1f, token, w)
            val sup = shapes.single { S1903.layer.marks[it.index].order == listOf("rom", "Support", "tus", "ven") }
            val moves = shapes.filter { it.kind == ResultKind.Move || it.kind == ResultKind.Retreat }
            // It meets its move's line at a clear angle, not along it.
            val move = moves.single { S1903.layer.marks[it.index].order == listOf("tus", "Move", "ven") }
            val tangent = move.points.last() - move.points.first()
            val last = sup.points.last() - sup.points[sup.points.size - 2]
            val meet = angle(tangent, last).let { if (it > 90.0) 180.0 - it else it }
            assertTrue(meet >= 40.0, "the support meets its move at $meet° at token $token")
            val l = length(sup.points)
            var run = 0f
            for ((a, b) in sup.points.zipWithNext()) {
                run += (b - a).getDistance()
                if (run < l * 0.2f || run > l * 0.7f) continue
                for (m in moves) {
                    val d = distance(b, m.points)
                    // At least a line's width of map between the two lines.
                    assertTrue(d > w * 2f, "the support runs along ${S1903.layer.marks[m.index].order} $d away at token $token")
                }
            }
        }
    }

    /**
     * Whether the square of half side [half] around [c] and the triangle [tri] overlap: no line
     * across the axes of the square or the sides of the triangle separates them.
     */
    private fun overlaps(c: Offset, half: Float, tri: List<Offset>): Boolean {
        val box = listOf(Offset(-half, -half), Offset(half, -half), Offset(half, half), Offset(-half, half)).map { c + it }
        val axes = listOf(Offset(1f, 0f), Offset(0f, 1f)) + tri.indices.map { k -> (tri[(k + 1) % 3] - tri[k]).let { Offset(-it.y, it.x) } }
        return axes.all { a ->
            fun span(ps: List<Offset>) = ps.map { it.x * a.x + it.y * a.y }.let { it.min()..it.max() }
            val p = span(box)
            val q = span(tri)
            p.start <= q.endInclusive && q.start <= p.endInclusive
        }
    }

    @Test
    fun aCrossNeverCoversTheHeadOfItsLine() {
        // Every Movement turn of the test game with its Retreat part (Spring 1901 has no state
        // before it in the fixture), at the opening zoom and the review scale.
        val turns = (1901..1904).flatMap { y -> listOf("Spring", "Fall").map { PhaseDto(y, it, "Movement") } }.drop(1)
            .flatMap { p -> listOf(0, 1).map { HistoryTurn(p, it) } }
        val bad = mutableListOf<String>()
        var crossed = 0
        // Also at the farthest zooms (the table's and the phone's), where lines are shortest.
        val far = listOf(MapViewport.TABLE_MIN_ZOOM, MapViewport.MIN_ZOOM).map(::sizes)
        for (turn in turns) for ((token, w) in tokens.take(2) + far) {
            val layer = turn.layer
            for (s in planResults(model, layer, 1f, token, w)) {
                val h = s.head ?: continue
                val x = s.cross ?: continue
                val order = layer.marks[s.index].order
                if (touching(layer, order, token, w)) continue
                crossed++
                // The drawn cross: arms 1.8 w out along both axes, an ink rim 2.1 w + 2 edges wide (edge 0.3 w).
                val half = (1.8f * w + (2.1f * w + 0.6f * w) / 2f) * s.crossSize
                val back = h.tip - h.direction * h.length
                val n = Offset(-h.direction.y, h.direction.x) * (h.length * 0.6f)
                if (overlaps(x, half, listOf(h.tip, back + n, back - n))) bad += "${turn.phase.year} ${turn.phase.season} part ${turn.view.part} token ${token.toInt()}: $order (line ${length(s.points) / token} tokens)"
                assertTrue(s.crossSize >= 0.4f, "the cross of $order is too small to read: ${s.crossSize}")
            }
        }
        assertTrue(crossed > 20, "the test game has failed moves: $crossed")
        assertTrue(bad.isEmpty(), "${bad.size} crosses on their heads:\n" + bad.distinct().joinToString("\n"))
    }

    @Test
    fun aShortLineFirstShrinksItsCrossThenItsHead() {
        val layer = HistoryTurn(PhaseDto(1901, "Fall", "Movement"), 0).layer
        fun line(order: String, z: Float, height: Float = 720f): Pair<ResultShape, Float> {
            val (token, w) = sizes(z)
            val scale = 720f / height
            return planResults(model, layer, 1f, token * scale, w * scale)
                .single { layer.marks[it.index].order == order.split(' ') } to (w * scale)
        }
        // On a 600 px tall view at the farthest zoom, the English Channel's move into Belgium
        // needs the smallest cross (0.4), but its head keeps all four line widths.
        val (eng, w1) = line("eng Move bel", MapViewport.MIN_ZOOM, height = 600f)
        assertNotNull(eng.cross, "eng-bel has no cross")
        assertEquals(0.4f, eng.crossSize, "the cross of eng-bel")
        assertEquals(4f, eng.head!!.length / w1, 0.01f, "the head of eng-bel")
        // At the phone's farthest zoom Burgundy's move into Belgium is shorter still: the head
        // shrinks to its shortest (0.45 of 2.5 line widths) to make room for the smallest cross.
        val (bur, w2) = line("bur Move bel", MapViewport.MIN_ZOOM)
        assertNotNull(bur.cross, "bur-bel has no cross")
        assertEquals(0.4f, bur.crossSize, "the cross of bur-bel")
        assertEquals(2.5f * 0.45f, bur.head!!.length / w2, 0.01f, "the head of bur-bel")
    }

    @Test
    fun aCrossBetweenTokensThatNearlyTouchStaysOffThem() {
        // Rome and Apulia bounce head to head: their tokens nearly touch at the opening zoom, and
        // each line is little more than its head. A cross there would cover a token or a badge.
        val units = listOf(UnitDto("rom", "Italy", "Army"), UnitDto("apu", "France", "Army"))
        fun bounce(a: String, b: String) = ResultMark(listOf(a, "Move", b), "Italy", "bounce", false)
        val h2h = ResultsLayer(units, emptyList(), ShippedMap.start.supplyCenters, listOf(bounce("rom", "apu"), bounce("apu", "rom")), emptyList())
        val bad = mutableListOf<String>()
        var crosses = 0
        for (z in listOf(1.5f, 1600f / model.width * model.height / 720f, 2.5f, MapViewport.MAX_ZOOM)) {
            val (token, w) = sizes(z)
            val dot = token * PieceSizes.MARK_DP / PieceSizes.TOKEN_DP
            val rome = scBadgeCentre(model.unitAnchor("rom")!!, token) to scBadgeRadius(dot, own = true)
            for (s in planResults(model, h2h, 1f, token, w, human = "Italy")) {
                val x = s.cross ?: continue
                crosses++
                val order = h2h.marks[s.index].order
                for (u in units) if ((x - model.unitAnchor(u.province)!!).getDistance() < token * 0.5f) bad += "zoom $z: $order cross on ${u.province}"
                if ((x - rome.first).getDistance() < rome.second) bad += "zoom $z: $order cross on Rome's badge"
            }
        }
        assertTrue(crosses > 4, "crosses: $crosses")
        assertTrue(bad.isEmpty(), bad.joinToString("\n"))
    }

    /**
     * The cut supports to judge: those of every turn of the test game, and between every two
     * tokens closer than 1.8 token widths at the opening zoom (a support to hold of one by the
     * other, and a support of one into its nearest other neighbour). Each with its layer.
     */
    private fun cutSupports(): List<Pair<String, ResultsLayer>> {
        val turns = (1901..1904).flatMap { y -> listOf("Spring", "Fall").map { PhaseDto(y, it, "Movement") } }.drop(1)
            .flatMap { p -> listOf(0, 1).map { HistoryTurn(p, it) } }
        val history = turns.map { "${it.phase.year} ${it.phase.season} part ${it.view.part}" to it.layer }
        val anchors = model.json.provinces.map { it.id }.filter { '/' !in it }.mapNotNull { p -> model.unitAnchor(p)?.let { p to it } }
        val t = tokens.first().first
        val close = buildList {
            for ((i, a) in anchors.withIndex()) for (b in anchors.drop(i + 1)) if ((a.second - b.second).getDistance() < 1.8f * t) add(a to b)
        }
        val synthetic = close.flatMap { (a, b) ->
            val units = listOf(UnitDto(a.first, "Italy", "Army"), UnitDto(b.first, "France", "Army"))
            val c = anchors.filter { it.first != a.first && it.first != b.first }.minBy { (it.second - b.second).getDistance() }.first
            listOf(
                "${a.first} S ${b.first}" to ResultsLayer(units, emptyList(), ShippedMap.start.supplyCenters, listOf(ResultMark(listOf(a.first, "Support", b.first, b.first), "Italy", "cut", false)), emptyList()),
                "${a.first} S ${b.first}-$c" to ResultsLayer(units, emptyList(), ShippedMap.start.supplyCenters, listOf(ResultMark(listOf(a.first, "Support", b.first, c), "Italy", "cut", false)), emptyList()),
            )
        }
        // Supports of a move between close tokens where the line is shortest (review round 2).
        val moves = listOf("lon yor lvp", "yor wal lvp", "ruh bel hol").map { it.split(' ') }.map { (a, b, c) ->
            val units = listOf(UnitDto(a, "Italy", "Army"), UnitDto(b, "France", "Army"), UnitDto(c, "Russia", "Army"))
            "$a S $b-$c" to ResultsLayer(units, emptyList(), ShippedMap.start.supplyCenters, listOf(ResultMark(listOf(a, "Support", b, c), "Italy", "cut", false)), emptyList())
        }
        return history + synthetic + moves
    }

    /**
     * A cut support always reads as failed, at the table's and the phone's farthest zoom and
     * close up. A cut hold has a cross on its line or its ring. A cut move support
     * also has a hollow join. A cross never stands on a token.
     */
    @Test
    fun aCutSupportAlwaysReadsAsFailed() {
        val bare = mutableListOf<String>()
        val onToken = mutableListOf<String>()
        var cut = 0
        for ((name, layer) in cutSupports()) for (z in listOf(MapViewport.TABLE_MIN_ZOOM, MapViewport.MIN_ZOOM, 2.5f)) {
            val (token, w) = sizes(z)
            for (s in planResults(model, layer, 1f, token, w, human = "Italy")) {
                if (!s.failed || (s.kind != ResultKind.SupportHold && s.kind != ResultKind.SupportMove)) continue
                cut++
                val order = layer.marks[s.index].order
                val sign = s.cross != null || (s.kind == ResultKind.SupportMove && s.join != null)
                if (!sign) bare += "$name zoom $z: $order"
                val x = s.cross ?: continue
                for (u in layer.units) if ((x - model.unitAnchor(u.province)!!).getDistance() < token * 0.5f) onToken += "$name zoom $z: $order cross on ${u.province}, size ${s.crossSize}"
            }
        }
        assertTrue(cut > 100, "cut supports: $cut")
        assertTrue(bare.isEmpty() && onToken.isEmpty(), "${bare.size} cut supports read as successful:\n" + bare.joinToString("\n") + "\n${onToken.size} crosses on tokens:\n" + onToken.joinToString("\n"))
    }

    @Test
    fun aCompletedRetreatJoinsTheVisibleUnitsAlongItsProvinceAxis() {
        val layer = S1904Retreat.layer
        assertEquals("Retreat", S1904Retreat.view.report.phase.type)
        val (token, w) = tokens.first()
        val s = planResults(model, layer, 1f, token, w).single { layer.marks[it.index].order == listOf("ser", "Move", "alb") }
        assertEquals(ResultKind.Retreat, s.kind)
        val from = model.unitAnchor("ser")!!
        val to = model.unitAnchor("alb")!!
        val axis = (to - from) / (to - from).getDistance()
        val cap = resultLineWidth(w, layer.marks[s.index].own) / 2f + w * EDGE_SHARE
        val dot = token * PieceSizes.MARK_DP / PieceSizes.TOKEN_DP
        val radius = scBadgeRadius(dot, false)
        val marker = if (layer.centreChanges.any { it.province == "ser" }) changeRingOuter(changeRingRadius(radius, w), w) else radius
        val holder = layer.units.single { baseOf(it.province) == "ser" }
        val gapToToken = (s.points.first() - from).getDistance() - tokenEdge(holder.type == "Fleet", token, axis)
        val gapToBadge = (s.points.first() - scBadgeCentre(from, token)).getDistance() - marker
        assertEquals(cap, minOf(gapToToken, gapToBadge), 0.01f, "the line must touch the visible edge at Serbia")
        val start = s.points.first() - from
        assertEquals(0f, start.x * axis.y - start.y * axis.x, 0.01f, "the shaft must start on the Serbia–Albania axis")
        assertTrue((s.head!!.direction - axis).getDistance() < 0.001f, "the retreat leaves Serbia along the Albania axis")
        assertEquals("alb", model.provinceAt(s.head!!.tip))
        // A unit dislodged in a Movement phase starts beside its province, but its move was no retreat.
        val bel = planResults(model, F1904.layer, 1f, token, w).of("bel", "Move", "hol")
        assertEquals(ResultKind.Move, bel.kind)
    }

    @Test
    fun directAndConvoyedMovesKeepTheOrderingPowersColourAfterSuccessOrFailure() {
        val civilWar = ShippedMap.modelOf("civilwar")
        for (type in listOf("Move", "MoveViaConvoy")) {
            for (result in listOf("success", "bounce")) {
                val union = ResultMark(listOf("mai", type, "nsc"), "Union", result, own = true)
                val confederacy = union.copy(nation = "Confederacy", own = false)
                val layer = ResultsLayer(emptyList(), emptyList(), emptyMap(), listOf(union), emptyList())
                val kind = planResults(civilWar, layer, 1f, 8f, 1f).single().kind
                assertEquals(ResultKind.Move, kind, "$type $result")
                assertEquals(Color(0xFF2B4C9B), resultLineColour(civilWar, union, kind), "$type $result")
                assertEquals(Color(0xFFC23B3B), resultLineColour(civilWar, confederacy, kind), "$type $result")
            }
        }
        val unknown = ResultMark(listOf("mai", "Move", "nsc"), "", "success", own = false)
        assertEquals(ResultColors.Move, resultLineColour(civilWar, unknown, ResultKind.Move))
    }

    @Test
    fun retreatsUsePinkAndOtherOrdersKeepTheIssuingPowersColour() {
        val order = ResultMark(listOf("rom", "Support", "nap", "nap"), "Italy", "success", own = false)
        for (kind in ResultKind.entries) {
            val expected = if (kind == ResultKind.Retreat) Color(0xFFC6279F) else Color(0xFF3E9A4A)
            assertEquals(expected, resultLineColour(model, order, kind), kind.name)
            assertEquals(kind.colour, resultLineColour(model, order.copy(nation = ""), kind), kind.name)
        }
    }

    @Test
    fun iranToPakistanTouchesBothVisibleShieldsAtEachZoom() {
        val model = ShippedMap.modelOf("coldwar")
        val enemy = "USSR"
        val units = listOf(UnitDto("irn", enemy, "Army"), UnitDto("pak", "NATO", "Army"))
        val centres = mapOf("irn" to "NATO")
        val layer = ResultsLayer(units, emptyList(), centres,
            listOf(ResultMark(listOf("irn", "Move", "pak"), "NATO", "success", false)),
            emptyList(), startBeside = setOf("irn"))
        val fit = MapViewport.fitScale(model.width, model.height, 1280f, 600f)
        val src = assertNotNull(model.unitAnchor("irn")) * fit
        val dst = assertNotNull(model.unitAnchor("pak")) * fit
        val axis = dst - src
        val dir = axis / axis.getDistance()
        val tokenPx = PieceSizes.TOKEN_DP * 2f
        for (zoom in listOf(1f, 2f, 4f, 8f)) {
            val shape = plannedResults(model, layer, fit, zoom, tokenPx, RESULT_LINE_WIDTH.value * 2f, "").single()
            assertEquals(ResultKind.Retreat, shape.kind, "zoom $zoom")
            val head = assertNotNull(shape.head)
            val token = tokenContentPx(tokenPx, zoom)
            val badgeR = scBadgeRadius(token * PieceSizes.MARK_DP / PieceSizes.TOKEN_DP, false)
            val tol = 0.04f / zoom
            val width = RESULT_LINE_WIDTH.value * 2f / zoom
            val cap = 0.5f * resultLineWidth(width, false) + width * EDGE_SHARE
            val wantSrc = src + dir * (tokenEdge(false, token, dir) + cap)
            val wantTip = dst - dir * tokenEdge(false, token, -dir)
            assertTrue((shape.points.first() - wantSrc).getDistance() < tol, "source contact $zoom ${shape.points.first()} $wantSrc")
            assertTrue((head.tip - wantTip).getDistance() < tol, "target contact $zoom ${head.tip} $wantTip")
            for (p in shape.points) {
                val rel = p - src
                assertTrue(abs(rel.x * dir.y - rel.y * dir.x) < tol, "collinear $zoom $p")
                assertTrue(rel.x * dir.x + rel.y * dir.y in 0f..axis.getDistance(), "on axis $zoom $p")
            }
            assertTrue((shape.points.first() - scBadgeCentre(src, token)).getDistance() > badgeR, "source badge $zoom")
        }
    }

    @Test
    fun aRetreatUsesTheArrivalCoastAndKeepsItsHeadVisibleAtLowZoom() {
        fun check(map: String, a: UnitDto, b: UnitDto, zoom: Float) {
            val board = ShippedMap.modelOf(map)
            val source = baseOf(a.province)
            val dest = baseOf(b.province)
            val order = ResultMark(listOf(source, "Move", b.province), b.nation, "success", true)
            val centres = listOf(source, dest).filter { it in board.scAnchors() }.associateWith { b.nation }
            val layer = ResultsLayer(listOf(a, b), emptyList(), centres, listOf(order), emptyList(), startBeside = setOf(source))
            val fit = MapViewport.fitScale(board.width, board.height, 1280f, 600f)
            val width = RESULT_LINE_WIDTH.value * 2f
            val tokenPx = PieceSizes.TOKEN_DP * 2f
            val shape = plannedResults(board, layer, fit, zoom, tokenPx, width, b.nation).single()
            val h = assertNotNull(shape.head)
            assertTrue(h.length * zoom >= width - 0.01f, "visible retreat head at $source")
            assertEquals(dest, board.provinceAt(h.tip / fit))
            if ('/' in b.province) {
                val token = tokenContentPx(tokenPx, planZoom(zoom))
                val at = assertNotNull(board.unitAnchor(b.province)) * fit
                val toward = at - h.tip
                assertTrue((toward / toward.getDistance() - h.direction).getDistance() < 0.001f)
                assertEquals(tokenEdge(true, token, -h.direction), toward.getDistance(), 0.01f)
            }
        }
        check("civilwar", UnitDto("pan", "Confederacy", "Army"), UnitDto("cri/nc", "Union", "Fleet"), 4.4f)
        check("coldwar", UnitDto("wge", "USSR", "Fleet"), UnitDto("yug", "NATO", "Army"), 1f)
    }

    @Test
    fun aTightRetreatCanPassBesideTheTokensWithoutLosingContact() {
        val board = ShippedMap.modelOf("civilwar")
        val units = listOf(UnitDto("nyc", "Confederacy", "Army"), UnitDto("mas", "Union", "Army"))
        val mark = ResultMark(listOf("nyc", "Move", "mas"), "Union", "success", true)
        val centres = listOf("nyc", "mas").filter { it in board.scAnchors() }.associateWith { "Union" }
        val layer = ResultsLayer(units, emptyList(), centres, listOf(mark), emptyList(), startBeside = setOf("nyc"))
        val fit = MapViewport.fitScale(board.width, board.height, 1280f, 600f)
        val zoom = 8f
        val token = tokenContentPx(PieceSizes.TOKEN_DP * 2f, zoom)
        val width = RESULT_LINE_WIDTH.value * 2f / zoom
        val shape = planResults(board, layer, fit, token, width, "Union").single()
        val head = assertNotNull(shape.head)
        val start = assertNotNull(board.unitAnchor("nyc")) * fit
        val end = assertNotNull(board.unitAnchor("mas")) * fit
        val axis = end - start
        val tail = shape.points.first() - start
        val cap = resultLineWidth(width, true) / 2f + width * EDGE_SHARE
        assertEquals(tokenEdge(false, token, tail / tail.getDistance()) + cap, tail.getDistance(), 0.01f)
        assertTrue(head.direction.x * axis.x + head.direction.y * axis.y > 0f)
        assertTrue(head.length * zoom >= 5f)
        assertEquals("mas", board.provinceAt(head.tip / fit))
        assertTrue((head.tip - end + head.direction * tokenEdge(false, token, -head.direction)).getDistance() < 0.01f)
    }

    @Test
    fun aRetreatToAnIslandCoveredByAFleetTouchesBothFleets() {
        fun check(map: String, from: String, to: String, zoom: Float) {
            val board = ShippedMap.modelOf(map)
            val (owner, opponent) = board.json.powers.keys.take(2)
            val units = listOf(UnitDto(from, opponent, "Fleet"), UnitDto(to, owner, "Fleet"))
            val mark = ResultMark(listOf(from, "Move", to), owner, "success", true)
            val centres = listOf(from, to).filter { it in board.scAnchors() }.associateWith { owner }
            val layer = ResultsLayer(units, emptyList(), centres, listOf(mark), emptyList(), startBeside = setOf(from))
            val fit = MapViewport.fitScale(board.width, board.height, 1280f, 600f)
            val token = tokenContentPx(PieceSizes.TOKEN_DP * 2f, zoom)
            val width = RESULT_LINE_WIDTH.value * 2f / zoom
            val shapes = planResults(board, layer, fit, token, width, owner)
            val shape = shapes.single()
            assertEquals(ResultKind.Retreat, shape.kind)
            val head = assertNotNull(shape.head)
            val source = assertNotNull(board.unitAnchor(from)) * fit
            val target = assertNotNull(board.unitAnchor(to)) * fit
            val tail = shape.points.first() - source
            val cap = resultLineWidth(width, true) / 2f + width * EDGE_SHARE
            assertEquals(tokenEdge(true, token, tail / tail.getDistance()) + cap, tail.getDistance(), 0.01f, map)
            assertEquals(tokenEdge(true, token, -head.direction), (target - head.tip).getDistance(), 0.01f, map)
            assertEquals(shape.index, pickResult(board, layer, shapes, emptyList(), head.tip, fit, token, 0f, width))
        }
        check("southamerica4", "spa", "ijf", 8f)
        check("atlanticcolonies", "mat", "ber", 1f)
    }
}
