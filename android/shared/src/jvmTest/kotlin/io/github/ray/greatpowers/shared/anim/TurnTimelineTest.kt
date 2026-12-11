package io.github.ray.greatpowers.shared.anim

import androidx.compose.ui.geometry.Offset
import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.map.ShippedMap
import io.github.ray.greatpowers.shared.model.AdvanceDto
import io.github.ray.greatpowers.shared.model.BounceDto
import io.github.ray.greatpowers.shared.model.DislodgedDto
import io.github.ray.greatpowers.shared.model.GameHandleDto
import io.github.ray.greatpowers.shared.model.MoveDto
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.PhaseReportDto
import io.github.ray.greatpowers.shared.model.ReportOrderDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.testing.Scenarios
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * VAL-ANIM-022 outcome → fixture (each animation below runs on that fixture):
 * move → f-move; bounce off a holding unit → f-bounce; stand-off → f-bounce-standoff;
 * dislodgement and disband after a dislodgement with no retreat → f-dislodge;
 * convoyed move and SC ownership change → f-convoy-sc; retreat → f-retreat (retreat-bel);
 * build → f-build-a; adjustment disband → f-disband (gal-alb);
 * multi-phase order → f-multi; chained simultaneous moves settled by origin → f-perf
 * (plus hand-built three-chain and convoyed-swap reports, no new fixtures).
 */
class TurnTimelineTest {
    private val map = ShippedMap.model

    @Test
    fun moveSlidesFromLvpToWalAndHoldsStay() {
        val (before, adv) = board("f-move")
        val tl = timeline(before, adv.phases)
        val lvp = anchor("lvp")
        val wal = anchor("wal")
        assertEquals(lvp, tl.sample(0).origin("lvp").at)
        val mid = tl.sample(TurnTimeline.MOTION_MS / 2).origin("lvp").at
        val gap = (wal - lvp).getDistance()
        val d0 = (mid - lvp).getDistance()
        val d1 = (mid - wal).getDistance()
        assertTrue(d0 > gap * 0.3f && d1 > gap * 0.3f, "centre left both anchors: d0=$d0 d1=$d1 gap=$gap")
        assertTrue(abs(d0 + d1 - gap) < 2f, "not on the lvp–wal segment: d0=$d0 d1=$d1 gap=$gap")
        assertEquals(wal, tl.sample(tl.durationMs).origin("lvp").at)
        val holds = adv.phases[0].orders.filter { it.result == "success" && it.order.getOrNull(1) == "Hold" }.map { it.order[0] }
        assertTrue(holds.containsAll(listOf("edi", "lon")))
        for (t in listOf(0, 200, 450, 800, tl.durationMs)) {
            val sample = tl.sample(t)
            for (id in holds) assertEquals(anchor(id), sample.origin(id).at, "$id moved at $t")
        }
    }

    @Test
    fun bounceGoesHalfwayAndShowsAMarker() {
        val (before, adv) = board("f-bounce")
        val tl = timeline(before, adv.phases)
        val lvp = anchor("lvp")
        val yor = anchor("yor")
        val mid = tl.sample(TurnTimeline.MOTION_MS / 2)
        val half = Offset((lvp.x + yor.x) / 2f, (lvp.y + yor.y) / 2f)
        assertTrue((mid.origin("lvp").at - half).getDistance() < 2f, "not halfway: ${mid.origin("lvp").at}")
        assertTrue(mid.bumps.any { it.province == "yor" && it.alpha > 0.5f })
        val end = tl.sample(tl.durationMs)
        assertEquals(lvp, end.origin("lvp").at)
        assertTrue(end.bumps.isEmpty())
        assertTrue(tl.sample(0).bumps.all { it.alpha == 0f })
    }

    @Test
    fun standoffBouncesBothUnitsTowardWal() {
        val (before, adv) = board("f-bounce-standoff")
        val tl = timeline(before, adv.phases)
        val wal = anchor("wal")
        val mid = tl.sample(TurnTimeline.MOTION_MS / 2)
        for (id in listOf("lvp", "lon")) {
            val start = anchor(id)
            val at = mid.origin(id).at
            val toward = (at - start).getDistance()
            val rest = (wal - at).getDistance()
            val gap = (wal - start).getDistance()
            assertTrue(toward > gap * 0.3f && rest > gap * 0.3f, "$id not between: toward=$toward rest=$rest")
        }
        assertTrue(mid.bumps.any { it.province == "wal" && it.alpha > 0.5f })
        val end = tl.sample(tl.durationMs)
        assertEquals(anchor("lvp"), end.origin("lvp").at)
        assertEquals(anchor("lon"), end.origin("lon").at)
        assertTrue(end.bumps.isEmpty())
    }

    @Test
    fun dislodgeShakesThenSlidesAndFades() {
        val (before, adv) = board("f-dislodge")
        val tl = timeline(before, adv.phases)
        val den = anchor("den")
        val swe = anchor("swe")
        val shakeAt = (TurnTimeline.MOTION_MS * 0.125f).toInt()
        val shaken = tl.sample(shakeAt).origin("den").at
        assertTrue(abs(shaken.x - den.x - TurnTimeline.SHAKE_MAP_PX) < 1.5f, "shake x ${shaken.x} home ${den.x}")
        assertTrue(abs(shaken.y - den.y) < 1.5f)
        val moving = tl.sample(TurnTimeline.MOTION_MS / 2).origin("swe").at
        val gap = (den - swe).getDistance()
        assertTrue(abs((moving - swe).getDistance() + (den - moving).getDistance() - gap) < 2f)
        val slide = TurnTimeline.MOTION_MS + TurnTimeline.DISLODGE_MS / 2
        val pushed = tl.sample(slide).origin("den")
        val goal = den + map.dislodgedDirection("den") * 80f
        val homeGap = (goal - den).getDistance()
        assertTrue((pushed.at - den).getDistance() > homeGap * 0.3f, "did not leave den")
        assertTrue(!pushed.dislodged)
        assertTrue(pushed.sliding, "the token is flagged while it slides")
        assertTrue(tl.sample(slide).tokens.filter { it.origin != "den" }.none { it.sliding }, "only the loser slides")
        val parked = tl.sample(TurnTimeline.MOTION_MS + TurnTimeline.DISLODGE_MS).origin("den")
        assertTrue(parked.dislodged)
        assertTrue(!parked.sliding)
        assertTrue((parked.at - goal).getDistance() < 2f, "not at the dislodged point: ${parked.at}")
        val fade = TurnTimeline.MOTION_MS + TurnTimeline.DISLODGE_MS
        val a1 = tl.sample(fade + TurnTimeline.FADE_MS / 3).origin("den").alpha
        val a2 = tl.sample(fade + TurnTimeline.FADE_MS * 2 / 3).origin("den").alpha
        assertTrue(a1 in 0.2f..0.9f && a2 in 0.05f..0.7f && a2 < a1, "fade $a1 then $a2")
        val end = tl.sample(tl.durationMs)
        assertTrue(end.tokens.none { it.origin == "den" })
        assertEquals(den, end.origin("swe").at)
    }

    @Test
    fun convoyPassesEngThenNthAndSouthOfTheWalNwyLine() {
        val (before, adv) = board("f-convoy-sc")
        val tl = timeline(before, adv.phases)
        val wal = anchor("wal")
        val eng = anchor("eng")
        val nth = anchor("nth")
        val nwy = anchor("nwy")
        var bestEng = Float.MAX_VALUE
        var atEng = Offset.Zero
        var bestNth = Float.MAX_VALUE
        var engTime = -1
        var nthTime = -1
        for (t in 0..TurnTimeline.MOTION_MS) {
            val p = tl.sample(t).origin("wal").at
            val de = (p - eng).getDistance()
            val dn = (p - nth).getDistance()
            if (de < bestEng) {
                bestEng = de
                atEng = p
                engTime = t
            }
            if (dn < bestNth) {
                bestNth = dn
                nthTime = t
            }
        }
        assertTrue(bestEng < 2f, "never reached eng, closest $bestEng")
        assertTrue(bestNth < 2f, "never reached nth, closest $bestNth")
        assertTrue(engTime < nthTime, "eng at $engTime nth at $nthTime")
        assertTrue(southOf(wal, nwy, atEng), "eng sample $atEng is not south of wal–nwy")
        assertEquals(nwy, tl.sample(tl.durationMs).origin("wal").at)
        val wipe = (0..tl.durationMs step 20).map { tl.sample(it) }.filter { it.segment == "wipe" }
        assertTrue(wipe.any { s -> s.wipes.any { it.province == "nwy" && it.toNation == "England" && it.progress in 0.15f..0.85f } })
        assertTrue(tl.sample(tl.durationMs).wipes.any { it.province == "nwy" && it.progress == 1f })
        assertTrue(wipe.all { it.reportIndex == 1 })
    }

    @Test
    fun retreatSlidesFromTheDislodgedAnchorToBel() {
        val before = handle("f-retreat").state
        val adv = nestedAdvance("f-retreat.advance-retreat-bel.json")
        val tl = timeline(before, adv.phases)
        val hol = anchor("hol")
        val bel = anchor("bel")
        val from = hol + map.dislodgedDirection("hol") * 80f
        // Germany already occupies hol, so the retreating England army is the other token.
        fun england(s: AnimSample) = s.tokens.first { it.origin == "hol" && it.nation == "England" }
        assertTrue((england(tl.sample(0)).at - from).getDistance() < 2f)
        val mid = england(tl.sample(TurnTimeline.RETREAT_MS / 2)).at
        val gap = (bel - from).getDistance()
        val d0 = (mid - from).getDistance()
        val d1 = (bel - mid).getDistance()
        assertTrue(d0 > gap * 0.3f && d1 > gap * 0.3f, "not between hol and bel: d0=$d0 d1=$d1")
        assertEquals(bel, england(tl.sample(tl.durationMs)).at)
    }

    /**
     * VAL-BUILD-001 (turn layer, dislodge slide): with the production wiring (the disc place is the
     * province anchor, the draw layer applies the live-zoom offset), the loser's shift fraction
     * glides 0→1 over the dislodge step, so the drawn token moves anchor→disc smoothly instead of
     * sitting on the attacker and teleporting at the end. The fraction is zoom-independent, so a
     * pinch scales the glide without changing its shape.
     */
    @Test
    fun theDislodgeSlideGlidesTheShiftFractionFromZeroToOne() {
        val (before, adv) = board("f-dislodge")
        val tl = TurnTimeline(adv.phases, before.units, before.dislodged, map::unitAnchor, map::unitAnchor)
        val den = anchor("den")
        fun shiftAt(t: Int) = tl.sample(t).tokens.first { it.origin == "den" }.shift
        assertEquals(0f, shiftAt(TurnTimeline.MOTION_MS), 0.01f, "slide starts at the anchor")
        assertEquals(0.5f, shiftAt(TurnTimeline.MOTION_MS + TurnTimeline.DISLODGE_MS / 2), 0.02f, "halfway out")
        assertEquals(1f, shiftAt(TurnTimeline.MOTION_MS + TurnTimeline.DISLODGE_MS), 0.01f, "parked at the disc")
        // The drawn place (anchor + dir * shift * offset) advances monotonically along the direction.
        val dir = map.dislodgedDirection("den")
        var last = -1f
        for (t in TurnTimeline.MOTION_MS..(TurnTimeline.MOTION_MS + TurnTimeline.DISLODGE_MS) step 50) {
            val tok = tl.sample(t).tokens.first { it.origin == "den" }
            val along = (tok.at - den).x * dir.x + (tok.at - den).y * dir.y + tok.shift
            assertTrue(along >= last - 0.01f, "slide went backwards at t=$t: $along < $last")
            last = along
        }
    }

    /**
     * VAL-BUILD-001 (turn layer, retreat): with the production wiring, a retreating disc fades its
     * shift fraction 1→0 as it glides to the new province, so it arrives exactly on the destination
     * anchor with no snap (the offset is gone when it becomes a standing token).
     */
    @Test
    fun theRetreatFadesTheShiftFractionToZeroOnArrival() {
        val before = handle("f-retreat").state
        val adv = nestedAdvance("f-retreat.advance-retreat-bel.json")
        val tl = TurnTimeline(adv.phases, before.units, before.dislodged, map::unitAnchor, map::unitAnchor)
        val hol = anchor("hol")
        val bel = anchor("bel")
        fun england(s: AnimSample) = s.tokens.first { it.origin == "hol" && it.nation == "England" }
        val start = england(tl.sample(0))
        assertEquals(1f, start.shift, 0.01f, "retreat starts at the disc offset")
        assertEquals(hol, start.at, "the timeline stores the anchor, not the shifted disc")
        val mid = england(tl.sample(TurnTimeline.RETREAT_MS / 2))
        assertTrue(mid.shift in 0.4f..0.6f, "halfway faded: ${mid.shift}")
        val end = england(tl.sample(tl.durationMs))
        assertEquals(0f, end.shift, 0.01f, "no offset on arrival")
        assertEquals(bel, end.at, "arrives exactly on bel, no snap")
        assertTrue(!end.dislodged, "a standing token after the retreat")
    }

    /**
     * A Retreat phase disbands the dislodged unit, never the attacker that now stands in its
     * province. F-RETREAT: England's army in hol was dislodged by Germany's army, which is in hol.
     */
    @Test
    fun retreatPhaseDisbandFadesTheDislodgedUnitNotTheAttacker() {
        val before = handle("f-retreat").state
        val ordered = nestedAdvance("f-retreat.advance-disband.json")
        // The core's answer when the player gives the dislodged unit no order: the same disband, no order line.
        val unordered = ordered.phases.map { it.copy(orders = emptyList()) }
        for (reports in listOf(ordered.phases, unordered)) {
            val tl = timeline(before, reports)
            fun hol(s: AnimSample, nation: String) = s.tokens.firstOrNull { it.origin == "hol" && it.nation == nation }
            val mid = (0..tl.durationMs step 10).map { tl.sample(it) }.first { it.segment == "disband" && hol(it, "England")!!.alpha < 0.9f }
            assertEquals(1f, hol(mid, "Germany")!!.alpha, "the attacker faded")
            assertTrue(hol(mid, "England")!!.dislodged)
            val end = tl.sample(tl.durationMs)
            assertEquals(1f, hol(end, "Germany")!!.alpha, "the attacker is gone at the end")
            assertEquals(anchor("hol"), hol(end, "Germany")!!.at)
            assertTrue(hol(end, "England") == null, "the dislodged unit is still drawn at the end")
        }
    }

    /**
     * Two dislodged units retreat to the same province: both bounce, and both are disbanded. The
     * bounce moves the dislodged units from their discs; the attackers in hol and pic stay still.
     */
    @Test
    fun retreatClashBouncesAndFadesTheDislodgedUnits() {
        val report = PhaseReportDto(
            phase = PhaseDto(1901, "Fall", "Retreat"),
            orders = listOf(
                ReportOrderDto("England", listOf("hol", "Move", "bel"), "bounce"),
                ReportOrderDto("England", listOf("pic", "Move", "bel"), "bounce"),
            ),
            moves = emptyList(),
            bounces = listOf(BounceDto("bel", listOf("England"))),
            dislodged = emptyList(),
            retreats = emptyList(),
            disbanded = listOf(UnitDto("hol", "England", "Army"), UnitDto("pic", "England", "Army")),
            built = emptyList(),
            scChanges = emptyList(),
            botThinkMs = emptyMap(),
        )
        val units = listOf(UnitDto("hol", "Germany", "Army"), UnitDto("pic", "France", "Army"))
        val pushed = listOf(DislodgedDto("hol", "England", "Army", "ruh"), DislodgedDto("pic", "England", "Army", "par"))
        val tl = TurnTimeline(listOf(report), units, pushed, map::unitAnchor) { node ->
            val at = map.unitAnchor(node) ?: return@TurnTimeline null
            at + map.dislodgedDirection(node) * 80f
        }
        fun token(s: AnimSample, id: String, nation: String) = s.tokens.firstOrNull { it.origin == id && it.nation == nation }
        val start = tl.sample(0)
        val mid = tl.sample(TurnTimeline.MOTION_MS / 2)
        for (id in listOf("hol", "pic")) {
            val from = token(start, id, "England")!!.at
            val half = (anchor("bel") - from).getDistance() / 2f
            assertTrue((token(mid, id, "England")!!.at - from).getDistance() > half * 0.8f, "$id dislodged unit did not bounce")
        }
        assertEquals(anchor("hol"), token(mid, "hol", "Germany")!!.at, "the attacker in hol bounced")
        assertEquals(anchor("pic"), token(mid, "pic", "France")!!.at, "the attacker in pic bounced")
        assertTrue(mid.bumps.any { it.province == "bel" && it.alpha > 0.5f })
        val end = tl.sample(tl.durationMs)
        assertEquals(1f, token(end, "hol", "Germany")!!.alpha)
        assertEquals(1f, token(end, "pic", "France")!!.alpha)
        assertTrue(end.tokens.none { it.nation == "England" }, "a dislodged unit is still drawn at the end")
    }

    @Test
    fun buildFadesInAtEdi() {
        val (before, adv) = board("f-build-a")
        val tl = timeline(before, adv.phases)
        val first = tl.sample(0).tokens.find { it.origin == "build:edi" }
        assertTrue(first == null || first.alpha == 0f)
        val a = tl.sample(TurnTimeline.BUILD_MS / 3).origin("build:edi").alpha
        val b = tl.sample(TurnTimeline.BUILD_MS * 2 / 3).origin("build:edi").alpha
        assertTrue(a in 0.15f..0.6f && b in 0.4f..0.9f && b > a, "build alpha $a then $b")
        val end = tl.sample(tl.durationMs).origin("build:edi")
        assertEquals(1f, end.alpha)
        assertEquals(anchor("edi"), end.at)
    }

    @Test
    fun adjustmentDisbandFadesGalAndAlbOnly() {
        val before = handle("f-disband").state
        val adv = nestedAdvance("f-disband.advance-gal-alb.json")
        val tl = timeline(before, adv.phases)
        val fade = TurnTimeline.FADE_MS
        val a1 = tl.sample(fade / 3)
        val a2 = tl.sample(fade * 2 / 3)
        for (id in listOf("gal", "alb")) {
            assertTrue(a2.origin(id).alpha < a1.origin(id).alpha, "$id did not fade")
            assertTrue(a1.origin(id).alpha < 0.95f)
        }
        for (id in listOf("vie", "bud")) {
            assertEquals(1f, a1.origin(id).alpha)
            assertEquals(1f, a2.origin(id).alpha)
            assertEquals(1f, tl.sample(tl.durationMs).origin(id).alpha)
        }
        val end = tl.sample(tl.durationMs)
        assertTrue(end.tokens.none { it.origin == "gal" || it.origin == "alb" })
    }

    @Test
    fun multiPhaseReportsPlayInOrder() {
        val (before, adv) = board("f-multi")
        val tl = timeline(before, adv.phases)
        assertEquals(3, adv.phases.size)
        val seen = ArrayList<String>()
        var last = -1
        var t = 0
        while (t <= tl.durationMs) {
            val s = tl.sample(t)
            if (!s.done) {
                assertTrue(s.reportIndex >= last, "report went backwards at $t")
                val key = "${s.reportIndex}:${s.segment}"
                if (seen.lastOrNull() != key) seen += key
                last = s.reportIndex
            }
            t += 50
        }
        val motion = seen.indexOfFirst { it == "0:motion" }
        val wipe = seen.indexOfFirst { it == "1:wipe" }
        val build = seen.indexOfFirst { it == "2:build" }
        assertTrue(motion in 0 until wipe && wipe < build, "order $seen")
        assertTrue(seen.none { it.startsWith("0:") && seen.indexOf(it) > wipe })
    }

    @Test
    fun chainedMovesSettleEachUnitOnItsOwnTarget() {
        val (before, adv) = board("f-perf")
        val tl = timeline(before, adv.phases)
        // Fall 1901: Germany A ber→kie and F kie→den both succeed in one Motion step. The
        // second mover must leave from the step-start kie Fleet, not from the ber Army that
        // just arrived in kie. Provinces flip only at the settle boundary, so mid-flight
        // both travel their own path.
        val mid = tl.sample(TurnTimeline.MOTION_MS / 2)
        assertEquals("ber", mid.origin("ber").province)
        assertEquals("kie", mid.origin("kie").province)
        val berGap = (anchor("kie") - anchor("ber")).getDistance()
        val kieGap = (anchor("den") - anchor("kie")).getDistance()
        assertTrue(
            (mid.origin("ber").at - anchor("ber")).getDistance() > berGap * 0.3f &&
                (anchor("kie") - mid.origin("ber").at).getDistance() > berGap * 0.3f,
            "ber not mid-flight: ${mid.origin("ber").at}",
        )
        assertTrue(
            (mid.origin("kie").at - anchor("kie")).getDistance() > kieGap * 0.3f &&
                (anchor("den") - mid.origin("kie").at).getDistance() > kieGap * 0.3f,
            "kie not mid-flight: ${mid.origin("kie").at}",
        )
        // A following step (the dislodge slide of the same turn) samples the settled board.
        val slide = tl.sample(TurnTimeline.MOTION_MS + TurnTimeline.DISLODGE_MS / 2)
        assertEquals("Army", slide.origin("ber").type)
        assertEquals("kie", slide.origin("ber").province)
        assertEquals(anchor("kie"), slide.origin("ber").at)
        assertEquals("Fleet", slide.origin("kie").type)
        assertEquals("den", slide.origin("kie").province)
        assertEquals(anchor("den"), slide.origin("kie").at)
        val end = tl.sample(tl.durationMs)
        assertEquals("kie", end.origin("ber").province)
        assertEquals(anchor("kie"), end.origin("ber").at)
        assertEquals("den", end.origin("kie").province)
        assertEquals(anchor("den"), end.origin("kie").at)
    }

    @Test
    fun chainOfThreeResolvesEachSourceOnTheStepStartBoard() {
        // A ber→kie, F kie→den and F den→swe all succeed in one Motion step: every source is
        // another mover's destination, and no mover may capture a token that already moved.
        val report = PhaseReportDto(
            phase = PhaseDto(1901, "Fall", "Movement"),
            orders = listOf(
                ReportOrderDto("Germany", listOf("ber", "Move", "kie"), "success"),
                ReportOrderDto("Germany", listOf("den", "Move", "swe"), "success"),
                ReportOrderDto("Germany", listOf("kie", "Move", "den"), "success"),
            ),
            moves = listOf(
                MoveDto("ber", "kie", "Germany", "Army"),
                MoveDto("den", "swe", "Germany", "Fleet"),
                MoveDto("kie", "den", "Germany", "Fleet"),
            ),
            bounces = emptyList(),
            dislodged = emptyList(),
            retreats = emptyList(),
            disbanded = emptyList(),
            built = emptyList(),
            scChanges = emptyList(),
            botThinkMs = emptyMap(),
        )
        val units = listOf(
            UnitDto("ber", "Germany", "Army"),
            UnitDto("kie", "Germany", "Fleet"),
            UnitDto("den", "Germany", "Fleet"),
        )
        val tl = timeline(units, listOf(report))
        val end = tl.sample(tl.durationMs)
        assertEquals("Army", end.origin("ber").type)
        assertEquals("kie", end.origin("ber").province)
        assertEquals(anchor("kie"), end.origin("ber").at)
        assertEquals("Fleet", end.origin("kie").type)
        assertEquals("den", end.origin("kie").province)
        assertEquals(anchor("den"), end.origin("kie").at)
        assertEquals("Fleet", end.origin("den").type)
        assertEquals("swe", end.origin("den").province)
        assertEquals(anchor("swe"), end.origin("den").at)
    }

    @Test
    fun convoyedSwapExchangesTheTwoProvinces() {
        // A lvp→yor and A yor→lvp, both convoyed, succeed in one Motion step. Each source
        // must resolve to its own step-start token, or the swap collapses into two idle units.
        val report = PhaseReportDto(
            phase = PhaseDto(1901, "Fall", "Movement"),
            orders = listOf(
                ReportOrderDto("England", listOf("lvp", "MoveViaConvoy", "yor"), "success"),
                ReportOrderDto("England", listOf("yor", "MoveViaConvoy", "lvp"), "success"),
            ),
            moves = listOf(
                MoveDto("lvp", "yor", "England", "Army", via = listOf("iri", "eng", "nth")),
                MoveDto("yor", "lvp", "England", "Army", via = listOf("nth", "eng", "iri")),
            ),
            bounces = emptyList(),
            dislodged = emptyList(),
            retreats = emptyList(),
            disbanded = emptyList(),
            built = emptyList(),
            scChanges = emptyList(),
            botThinkMs = emptyMap(),
        )
        val units = listOf(UnitDto("lvp", "England", "Army"), UnitDto("yor", "England", "Army"))
        val tl = timeline(units, listOf(report))
        val mid = tl.sample(TurnTimeline.MOTION_MS / 2)
        assertTrue((mid.origin("lvp").at - anchor("lvp")).getDistance() > 1f, "lvp did not leave")
        assertTrue((mid.origin("yor").at - anchor("yor")).getDistance() > 1f, "yor did not leave")
        val end = tl.sample(tl.durationMs)
        assertEquals("yor", end.origin("lvp").province)
        assertEquals(anchor("yor"), end.origin("lvp").at)
        assertEquals("lvp", end.origin("yor").province)
        assertEquals(anchor("lvp"), end.origin("yor").at)
    }

    @Test
    fun lateFramesDoNotReposeCompletedSteps() {
        val (before, adv) = board("f-multi")
        var reads = 0
        val count = { reads++ }
        val tl = TurnTimeline(
            adv.phases,
            before.units,
            before.dislodged,
            { node -> count(); map.unitAnchor(node) },
            { node -> count(); val at = map.unitAnchor(node) ?: return@TurnTimeline null; at + map.dislodgedDirection(node) * 80f },
        )
        assertTrue(adv.phases[0].moves.isNotEmpty(), "fixture must have moves")
        // One sample inside the motion step, then one per frame for two seconds of the
        // following step: the motion step is settled and must not be re-posed per frame.
        val during = TurnTimeline.MOTION_MS + 100
        tl.sample(TurnTimeline.MOTION_MS / 2)
        tl.sample(during)
        tl.sample(during) // warm-up: settled boards and move paths are cached now
        reads = 0
        repeat(120) { tl.sample(during) }
        // After warm-up a late frame reads anchors only for the live step's own few units
        // (measured: 2 per frame on this fixture). Re-posing the settled motion step with
        // its move paths every frame read 11 per frame — the bound catches that defect.
        assertTrue(reads <= 120 * 6, "120 late frames read anchors $reads times; completed steps must not be re-posed")
    }

    private fun board(name: String): Pair<StateDto, AdvanceDto> = handle(name).state to CoreJson.decodeFromString(AdvanceDto.serializer(), Scenarios.advance(name))

    private fun handle(name: String) = CoreJson.decodeFromString(GameHandleDto.serializer(), Scenarios.read("$name.load.json"))

    private fun nestedAdvance(file: String): AdvanceDto {
        val raw = Json.parseToJsonElement(Scenarios.read(file)).jsonObject.getValue("advance").toString()
        return CoreJson.decodeFromString(AdvanceDto.serializer(), raw)
    }

    private fun timeline(before: StateDto, reports: List<PhaseReportDto>) =
        TurnTimeline(reports, before.units, before.dislodged, map::unitAnchor) { node ->
            val at = map.unitAnchor(node) ?: return@TurnTimeline null
            at + map.dislodgedDirection(node) * 80f
        }

    private fun timeline(units: List<UnitDto>, reports: List<PhaseReportDto>) =
        TurnTimeline(reports, units, emptyList(), map::unitAnchor) { node ->
            val at = map.unitAnchor(node) ?: return@TurnTimeline null
            at + map.dislodgedDirection(node) * 80f
        }

    private fun anchor(id: String) = map.unitAnchor(id) ?: error("no anchor $id")

    private fun AnimSample.origin(id: String) = tokens.first { it.origin == id }

    /** True when [p] is south of the infinite line [a]–[b]. Map Y grows downward. */
    private fun southOf(a: Offset, b: Offset, p: Offset): Boolean {
        val lineY = a.y + (b.y - a.y) * ((p.x - a.x) / (b.x - a.x))
        return p.y > lineY + 1f
    }
}
