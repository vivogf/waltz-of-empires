package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.ray.greatpowers.shared.ui.ease
import io.github.ray.greatpowers.shared.ui.freeMapArea
import kotlin.math.abs
import kotlin.math.max
import io.github.ray.greatpowers.shared.ui.FAN_HALF_SPAN
import io.github.ray.greatpowers.shared.ui.fanDepth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The selection camera's framing rule (architecture §13 "Selection camera", VAL-UI-030/031). */
class SelectionFramingTest {
    @Test
    fun aLongOrderCanStraddleTwoFreeAreasWithoutChangingZoom() {
        val safe = Rect(16f, 16f, 1264f, 584f)
        val panels = listOf(
            Rect(0f, 0f, 986f, 64f), Rect(1168f, 0f, 1280f, 96f),
            Rect(16f, 112f, 736f, 464f), Rect(0f, 480f, 1168f, 600f),
        )
        fun shift(points: List<Offset>) = SelectionFraming.resultShift(points, safe, panels, 16f)
        for (points in listOf(
            listOf(Offset(860.7f, 288f), Offset(800f, -69.8f)),
            listOf(Offset(510f, 521.4f), Offset(522.8f, 419.3f), Offset(80.3f, 502f)),
            listOf(Offset(851.8f, 32f), Offset(985.4f, 584f)),
        )) {
            val move = shift(points)
            for (p in points) {
                val a = p + move
                assertTrue(a.x in 16f..1264f && a.y in 16f..584f && panels.none { it.contains(a) }, "$a still blocked")
            }
        }
        // Rio to the South Atlantic leaves just 16 px to share between the two ends.
        val longMove = shift(listOf(Offset(851.8f, 32f), Offset(985.4f, 584f)))
        assertTrue(32f + longMove.y >= 23.9f && 584f + longMove.y <= 576.1f, "edge-clipped token: $longMove")
        assertEquals(Offset.Zero, shift(listOf(Offset(900f, 300f), Offset(1050f, 350f))))
        assertEquals(Offset.Zero, shift(listOf(Offset(800f, -50f), Offset(800f, 600f))))
    }

    @Test
    fun aRetreatAcrossThePacificKeepsBothFleetsClearOfTheCard() {
        val safe = Rect(16f, 16f, 1264f, 584f)
        val panels = listOf(
            Rect(0f, 480f, 1168f, 600f), Rect(16f, 352f, 976f, 464f),
            Rect(0f, 0f, 854f, 64f), Rect(1168f, 0f, 1280f, 96f),
        )
        val base = MapViewState(1.1629316f, 734.5851f, 48.03149f, 0.3125f)
        val alaska = Offset(180.1f, 308f)
        val bering = Offset(3987.9f, 479.3f)
        val pacific = Offset(854.9f, 1435.7f)
        for (start in listOf(alaska, pacific)) for (user in listOf(0.9f, 1.008f)) {
            val to = SelectionFraming.fitRetreat(base, start, bering, user, safe, panels, 16f)
            assertTrue(to.zoom in user..base.zoom && to.zoom < base.zoom, "zoom ${to.zoom}")
            for (p in listOf(start, bering)) {
                val at = to.mapToView(p.x, p.y)
                assertTrue(safe.contains(at) && panels.none { it.inflate(15f).contains(at) }, "$at blocked")
            }
        }
        // This distance cannot fit at the last pinch. A result must never override it.
        assertEquals(base, SelectionFraming.fitRetreat(base, alaska, bering, base.zoom, safe, panels, 16f))
    }

    @Test
    fun aRetreatCanSlideClearOfACardThatCoversOnlyTheMiddleOfItsPath() {
        val safe = Rect(16f, 16f, 1264f, 584f)
        val card = Rect(450f, 260f, 720f, 420f)
        val base = MapViewState(2f, 0f, 0f, 1f)
        val a = Offset(100f, 150f)
        val b = Offset(510f, 150f)
        for (user in listOf(1f, base.zoom)) {
            val moved = SelectionFraming.fitRetreat(base, a, b, user, safe, listOf(card), 16f)
            assertEquals(base.zoom, moved.zoom)
            val y = moved.mapToView(a.x, a.y).y
            assertTrue(y < card.top || y > card.bottom, "line at $y under card")
            assertEquals(moved, SelectionFraming.fitRetreat(moved, a, b, user, safe, listOf(card), 16f))
        }
    }

    @Test
    fun anAutoFramedRetreatClearsTheBadgeWithoutOverridingAPinch() {
        val safe = Rect(16f, 16f, 1264f, 584f)
        val card = Rect(16f, 284f, 600f, 464f)
        val start = Offset(1094f, 961f)
        val end = Offset(1000f, 1000f)
        fun view(zoom: Float, x: Float, y: Float) =
            MapViewState(zoom, x - end.x * zoom, y - end.y * zoom, 1f)
        // At density 2 the badge extends past the initial 32 px margin at this zoom.
        val base = view(3.2f, 634f, 300f)
        val width = PieceSizes.TOKEN_DP * 2f * PieceSizes.screenScale(base.zoom)
        val left = PieceReach.OnCentre.left * width
        assertTrue(634f - left < card.right)
        val framed = SelectionFraming.fitRetreat(base, start, end, 1f, safe, listOf(card), 16f)
        assertEquals(base.zoom, framed.zoom)
        assertTrue(framed.mapToView(end.x, end.y).x - left >= card.right)
        assertTrue(abs(framed.offsetX - base.offsetX) <= width)
        val small = Rect(16f, 284f, 216f, 464f)
        for (zoom in listOf(4f, 8f)) {
            val manual = view(zoom, 250f, 400f)
            assertEquals(manual, SelectionFraming.fitRetreat(manual, start, end, zoom, safe, listOf(small), 16f))
        }
    }

    @Test
    fun aTurnIntoASplitCoastLeavesRoomForTheChevronBesideTheCard() {
        // Measured at 1280 x 600 for the North Sea fleet entering Northumbria's east coast.
        val safe = Rect(16f, 16f, 1264f, 584f)
        val card = Rect(16f, 284f, 736f, 464f)
        val base = MapViewState(3.1169522f, 0f, 0f, 1f)
        val start = Offset(934.9f, 174.6f) / base.zoom
        val end = Offset(800f, 398.7f) / base.zoom
        val leftWing = Offset(739.78f, 359.65f) / base.zoom
        val radius = 6.76f
        val framed = SelectionFraming.fitRetreat(base, start, end, .9f, safe, listOf(card), 16f, splitCoast = true)
        assertEquals(base.zoom, framed.zoom)
        assertTrue(framed.mapToView(leftWing.x, leftWing.y).x - radius >= card.right)
        assertEquals(framed, SelectionFraming.fitRetreat(framed, start, end, .9f, safe, listOf(card), 16f, splitCoast = true))
    }

    // A 1000 × 1000 map in a 2000 × 1000 view: fit 1.0, the map 1000 px wide and centred at 1×.
    private val fit = 1f
    private val free = Rect(40f, 100f, 1960f, 900f)
    private fun at1() = MapViewState(1f, 500f, 0f, fit)

    private fun plan(now: MapViewState, source: Rect, targets: List<Offset> = emptyList(), unit: Offset = source.center, userZoom: Float = 1f, minSide: Float = 48f, sameUnit: Boolean = false, arc: ArcRoom = ArcRoom.None) =
        SelectionFraming.plan(now, 2000f, 1000f, 1000, 1000, source, targets, unit, free, minSide, userZoom, sameUnit, arc)!!

    private fun near(a: Offset, b: Offset, px: Float = 1f) = abs(a.x - b.x) <= px && abs(a.y - b.y) <= px

    // A 20 × 60 province with its unit at (500, 510) and one target anchor up-right of it.
    private val src = Rect(490f, 480f, 510f, 540f)
    private val unit = Offset(500f, 510f)
    private val tgt = listOf(Offset(530f, 495f))

    @Test
    fun theSelectedUnitGoesToTheCentreOfTheFreeArea() {
        // zSide = 48 / 20 = 2.4; the target needs far less room.
        val p = plan(at1(), src, tgt, unit)
        assertEquals(2.4f, p.zSide, 1e-4f)
        assertEquals("side", p.limit)
        val t = assertNotNull(p.target)
        assertEquals(2.4f, t.zoom, 1e-4f)
        assertTrue(near(t.mapToView(unit.x, unit.y), free.center), "unit at ${t.mapToView(unit.x, unit.y)}, free centre ${free.center}")
        assertTrue(SelectionFraming.shows(t, src, tgt, free, 24f))
    }

    @Test
    fun everyTargetFitsAroundTheCentredUnit() {
        // A target 300 px below the unit: zFit = (400 - 24) / 300 with the unit at the centre. From
        // 2× (the camera's own zoom) the camera comes down to zFit.
        val s = Rect(495f, 490f, 515f, 510f)
        val u = Offset(505f, 500f)
        val far = listOf(Offset(505f, 800f), Offset(450f, 480f))
        val p = plan(MapViewState(2f, 1000f - 505f * 2f, 500f - 500f * 2f, fit), s, far, u)
        assertEquals("fit", p.limit)
        assertEquals(376f / 300f, p.zWant, 1e-3f)
        val t = assertNotNull(p.target)
        assertEquals(free.center.y, t.mapToView(u.x, u.y).y, 1f)
        assertTrue(SelectionFraming.shows(t, s, far, free, 24f))
    }

    @Test
    fun aTinyProvinceDoesNotZoomInHarderThanTheAutoCap() {
        // A 4 px province wants 12×; the camera stops at AUTO_MAX_ZOOM, a pinch still reaches 4×.
        val p = plan(at1(), Rect(500f, 500f, 504f, 504f))
        assertEquals("auto-max", p.limit)
        assertEquals(SelectionFraming.AUTO_MAX_ZOOM, p.target!!.zoom)
        // A province as large as the map: 1.0×.
        val wide = plan(at1(), Rect(0f, 0f, 1000f, 1000f), unit = Offset(500f, 500f))
        assertEquals(1f, wide.zWant)
        assertEquals("min", wide.limit)
    }

    @Test
    fun theCameraNeverZoomsOutBelowThePlayersZoom() {
        // The player pinched to 3.5×; the set wants 2.4×: the zoom stays and the unit is centred
        // as far as the pan bounds allow.
        val now = MapViewState(3.5f, -100f, -100f, fit)
        val p = plan(now, Rect(100f, 100f, 120f, 160f), userZoom = 3.5f)
        val t = assertNotNull(p.target)
        assertEquals(3.5f, t.zoom)
        val u = t.mapToView(110f, 130f)
        assertTrue((abs(u.x - free.center.x) <= 1f || t.offsetX == 0f) && (abs(u.y - free.center.y) <= 1f || t.offsetY == 0f), "unit at $u")
    }

    @Test
    fun theCameraUndoesItsOwnZoomButNotThePlayers() {
        // At 3× set by the camera (the player's zoom is 1×) a wide set comes back to its wanted zoom.
        val s = Rect(490f, 490f, 510f, 510f)
        val u = Offset(500f, 500f)
        val ring = listOf(Offset(300f, 500f), Offset(700f, 500f), Offset(500f, 300f), Offset(500f, 700f))
        val now = MapViewState(3f, 1000f - 500f * 3f, 500f - 500f * 3f, fit)
        val p = plan(now, s, ring, u)
        assertEquals(376f / 200f, p.zWant, 1e-3f)
        assertEquals(376f / 200f, p.target!!.zoom, 1e-3f)
        // The same view after the player pinched to 3×: the zoom stays.
        val kept = plan(now, s, ring, u, userZoom = 3f)
        assertEquals(3f, kept.zoom)
        assertTrue(kept.target.let { it == null || it.zoom == 3f })
    }

    @Test
    fun aSetInViewWithTheUnitInTheMiddleDoesNotMove() {
        val first = plan(at1(), src, tgt, unit).target!!
        // Again from the framed view: no move.
        assertNull(plan(first, src, tgt, unit).target)
        // A neighbour 30 px away with the same kind of set: no move either (no jump between neighbours).
        val p = plan(first, Rect(520f, 500f, 540f, 560f), listOf(Offset(560f, 515f)), Offset(530f, 530f))
        assertNull(p.target, "moved to ${p.target}")
    }

    @Test
    fun aSetTooTallForThePlayersZoomDoesNotMoveACalmUnit() {
        // The player pinched to 3.5×; targets 300 map px above and below need 2100 px, the free
        // area has 800: no pan fits the set, so with the unit 100 px off the centre (in the calm
        // part of its home) the map stays.
        val s = Rect(490f, 490f, 510f, 510f)
        val u = Offset(500f, 500f)
        val tall = listOf(Offset(500f, 200f), Offset(500f, 800f))
        val now = MapViewState(3.5f, free.center.x + 100f - 500f * 3.5f, free.center.y - 500f * 3.5f, fit)
        val p = plan(now, s, tall, u, userZoom = 3.5f)
        assertNull(p.target, "moved to ${p.target}")
    }

    @Test
    fun aUnitNearTheEdgeOfTheFreeAreaIsCentredNotLeftAtTheEdge() {
        // The old least-pan rule left the unit near the bottom-left; it now goes to the free centre.
        val z = 2.4f
        val now = MapViewState(z, 1000f - unit.x * z, 820f - unit.y * z, fit)
        val t = assertNotNull(plan(now, src, tgt, unit).target)
        assertEquals(z, t.zoom, 1e-3f)
        assertTrue(near(t.mapToView(unit.x, unit.y), free.center), "unit at ${t.mapToView(unit.x, unit.y)}")
    }

    @Test
    fun choosingAnOrderTypeDoesNotMoveTheMapWhileTheNewSetIsInView() {
        // The unit sits off the calm zone (as after a pan); a type is chosen and its targets are in view.
        val z = 2.4f
        val now = MapViewState(z, 1000f - unit.x * z, 820f - unit.y * z, fit)
        val support = listOf(Offset(470f, 480f), Offset(530f, 495f))
        assertNull(plan(now, src, support, unit, sameUnit = true).target)
        // A new selection of the same view would centre the unit.
        assertNotNull(plan(now, src, support, unit).target)
        // A target of the new set off the free area: the camera moves.
        assertNotNull(plan(now, src, support + Offset(500f, 700f), unit, sameUnit = true).target)
    }

    @Test
    fun theUnitKeepsTheArcRoomOnItsSide() {
        // The arc takes 300 px right of the unit: the unit goes to the centre of the free area less that band.
        val arc = ArcRoom(ArcSide.Right, 300f)
        assertEquals(Rect(40f, 100f, 1660f, 900f), arc.home(free))
        val t = assertNotNull(plan(at1(), src, tgt, unit, arc = arc).target)
        val u = t.mapToView(unit.x, unit.y)
        assertTrue(near(u, Offset(850f, 500f)), "unit at $u")
        assertTrue(u.x + 300f <= free.right)
        // A unit in view but too close to the right edge for the arc is moved, even when only its type changed.
        val z = t.zoom
        val tight = MapViewState(z, 1800f - unit.x * z, 500f - unit.y * z, fit)
        assertNotNull(plan(tight, src, tgt, unit, sameUnit = true, arc = arc).target)
        // A top arc cuts at most half of the height.
        assertEquals(Rect(40f, 500f, 1960f, 900f), ArcRoom(ArcSide.Top, 900f).home(free))
        // The half span insets the cross axis at both ends, at most a quarter each.
        assertEquals(Rect(340f, 220f, 1960f, 780f), ArcRoom(ArcSide.Left, 300f, 120f).home(free))
        assertEquals(Rect(904f, 100f, 1096f, 900f), ArcRoom(ArcSide.Bottom, 0f, 5000f).home(free))
        // Non-finite or empty free areas give no plan.
        for (bad in listOf(Rect(Float.NaN, 100f, 1960f, 900f), Rect(40f, 100f, Float.POSITIVE_INFINITY, 900f), Rect(40f, 100f, 40f, 900f))) {
            assertNull(SelectionFraming.plan(at1(), 2000f, 1000f, 1000, 1000, src, tgt, unit, bad, 48f, 1f))
        }
        // With a tall arc the unit goes to the centre of that home, and the arc box stays in the free area.
        val tall = ArcRoom(ArcSide.Left, 300f, 120f)
        val tt = assertNotNull(plan(at1(), src, tgt, unit, arc = tall).target)
        val v = tt.mapToView(unit.x, unit.y)
        assertTrue(v.x - 300f >= free.left && v.y - 120f >= free.top && v.y + 120f <= free.bottom, "unit at $v")
    }

    @Test
    fun whenNothingPansTheCameraZoomsInRatherThanStay() {
        // At 1.0× the map cannot pan; the unit sits at the bottom with a target outside the free
        // area. The kept zoom would leave it there, so the camera zooms in, step by step, to the
        // first zoom where the pan bound lets the target into the free area (about 2.5×).
        val s = Rect(480f, 840f, 520f, 880f)
        val tg = listOf(Offset(500f, 950f))
        val p = plan(at1(), s, tg, Offset(500f, 860f))
        assertEquals(1.2f, p.zWant, 1e-3f)
        val t = assertNotNull(p.target)
        assertTrue(t.zoom in 2.3f..SelectionFraming.AUTO_MAX_ZOOM + 1e-3f, "zoom ${t.zoom}")
        assertTrue(SelectionFraming.shows(t, s, tg, free, 24f))
        assertTrue(t.mapToView(500f, 860f).y < 860f, "unit not moved up: ${t.mapToView(500f, 860f)}")
        // Planned again from there, the camera stays.
        assertNull(plan(t, s, tg, Offset(500f, 860f)).target)
    }

    @Test
    fun thePanIsClampedToTheMapBounds() {
        // A province in the map's top-left corner: whatever zoom the camera picks, the view stays
        // inside the pan bounds.
        val t = assertNotNull(plan(at1(), Rect(0f, 0f, 20f, 20f)).target)
        val s = t.fitScale * t.zoom
        assertEquals(MapViewport.clampOffset(t.offsetX, 1000f * s, 2000f), t.offsetX, 0.01f)
        assertEquals(0f, t.offsetY, 0.01f)
    }
    @Test
    fun theFreeAreaTakesEachPanelAsABandOnItsNearestEdge() {
        val view = Rect(0f, 0f, 2000f, 1000f)
        val safe = Rect(20f, 0f, 1980f, 1000f)
        // A top bar, a bottom bar and a right side panel.
        val bars = listOf(Rect(0f, 0f, 2000f, 80f), Rect(0f, 900f, 2000f, 1000f), Rect(1500f, 80f, 2000f, 900f))
        assertEquals(Rect(20f, 88f, 1492f, 892f), freeMapArea(view, safe, bars, 8f))
        // Floating corner buttons take the band that costs the least share of its axis: a wide
        // top-left pill a top band, small right corner buttons a right band.
        val corners = listOf(Rect(16f, 16f, 600f, 120f), Rect(1850f, 16f, 1980f, 150f), Rect(1650f, 820f, 1980f, 980f))
        assertEquals(Rect(20f, 128f, 1642f, 1000f), freeMapArea(view, safe, corners, 8f))
        // A tall side card is a side band, even when it is deeper from the side than from the top;
        // a cover never makes the free area larger.
        val hud = listOf(Rect(0f, 0f, 2000f, 80f), Rect(0f, 900f, 2000f, 1000f))
        val base = freeMapArea(view, safe, hud, 8f)
        val card = Rect(40f, 180f, 840f, 860f)
        assertEquals(Rect(848f, 88f, 1980f, 892f), freeMapArea(view, safe, hud + card, 8f))
        assertTrue(base.contains(freeMapArea(view, safe, hud + card, 8f).center))
        // Bands that would leave less than 40% of an axis are ignored on that axis.
        assertEquals(Rect(20f, 0f, 1980f, 1000f), freeMapArea(view, safe, listOf(Rect(0f, 0f, 2000f, 350f), Rect(0f, 650f, 2000f, 1000f)), 8f))
        assertEquals(safe, freeMapArea(view, safe, emptyList(), 8f))
    }

    @Test
    fun theEaseStartsSoftlyAndLandsGently() {
        assertEquals(0f, ease(0f))
        assertEquals(1f, ease(1f))
        assertTrue(ease(0.1f) < 0.1f, "soft start: ${ease(0.1f)}")
        assertEquals(0.78f, ease(0.5f), 0.03f)
        var last = 0f
        for (i in 1..100) {
            val e = ease(i / 100f)
            assertTrue(e >= last)
            last = e
        }
    }

    /**
     * Classical F-START on the OPPO map area (1612 × 720 px, 2 px per dp) with the HUD bands of the
     * floating controls: one selection after another, as a player goes through the units. Each move
     * puts the unit at the free centre (or the pan bound stops it, or the whole set needs it off the
     * centre but in its home), zooms at most to the auto cap and
     * shows the province and every target anchor when the zoom is the wanted one.
     */
    @Test
    fun classicalUnitsOneAfterAnotherStayCentredAndCalm() = unitsOneAfterAnotherStayCentredAndCalm(
        ShippedMap.model,
        listOf(
            "lon" to listOf("wal", "yor", "nth", "eng"),
            "edi" to listOf("cly", "nth", "nrg", "yor"),
            "lvp" to listOf("cly", "edi", "yor", "wal"),
            "bel" to listOf("hol", "ruh", "bur", "pic", "eng", "nth"),
            "hol" to listOf("bel", "ruh", "kie", "nth", "hel"),
            "kie" to listOf("den", "hel", "hol", "ruh", "mun", "ber", "bal"),
            "nth" to listOf("edi", "yor", "lon", "eng", "bel", "hol", "hel", "den", "ska", "nwy", "nrg"),
            "ven" to listOf("tyr", "pie", "tus", "rom", "apu", "tri"),
        ),
    )

    /** The same on the Ancient Mediterranean map: its 15 starting units, each with every province it borders. */
    @Test
    fun ancientMediterraneanUnitsOneAfterAnotherStayCentredAndCalm() {
        val model = AmBotGame.model
        val ids = model.json.provinces.map { it.id }
        val sets = AmBotGame.start.units.map { it.province }.map { src -> src to ids.filter { it != src && model.geometry.sharedBorder(src, it).isNotEmpty() } }
        unitsOneAfterAnotherStayCentredAndCalm(model, sets)
    }

    private fun unitsOneAfterAnotherStayCentredAndCalm(model: MapModel, sets: List<Pair<String, List<String>>>) {
        val dp = 2f
        val w = 1612f
        val h = 720f
        val fit = MapViewport.fitScale(model.width, model.height, w, h)
        val safe = Rect(8f * dp, 8f * dp, w - 8f * dp, h - 8f * dp)
        val hud = listOf(
            Rect(8f * dp, 8f * dp, 260f * dp, 56f * dp),
            Rect(w - 64f * dp, 8f * dp, w - 8f * dp, 64f * dp),
            Rect(w / 2f - 70f * dp, h - 48f * dp, w / 2f + 70f * dp, h - 4f * dp),
            Rect(w - 130f * dp, h - 64f * dp, w - 8f * dp, h - 8f * dp),
        )
        val area = freeMapArea(Rect(0f, 0f, w, h), safe, hud, 8f * dp)
        val arc = ArcRoom(ArcSide.Right, 140f * dp, 60f * dp)
        val home = arc.home(area)
        var now = MapViewState(1f, (w - model.width * fit) / 2f, 0f, fit)
        val zooms = mutableListOf<Float>()
        for ((src, targets) in sets) {
            val source = model.provincePaths.getValue(src).getBounds()
            val anchors = targets.map { model.unitAnchor(it)!! }
            val unit = model.unitAnchor(src)!!
            val p = SelectionFraming.plan(now, w, h, model.width, model.height, source, anchors, unit, area, 48f * dp, 1f, arc = arc)!!
            val t = p.target ?: now
            val u = t.mapToView(unit.x, unit.y)
            println("%s: %.2fx -> %.2fx (zSide %.2f zFit %.2f %s) unit at (%.0f, %.0f), home centre %s, %s".format(src, now.zoom, t.zoom, p.zSide, p.zFit, p.limit, u.x, u.y, home.center, if (p.target == null) "still" else "moved"))
            assertTrue(t.zoom in 1f..SelectionFraming.AUTO_MAX_ZOOM + 1e-3f, "$src: zoom ${t.zoom}")
            val s = t.fitScale * t.zoom
            val clampedX = t.offsetX >= -0.5f || t.offsetX <= w - model.width * s + 0.5f
            val clampedY = t.offsetY >= -0.5f || t.offsetY <= h - model.height * s + 0.5f
            if (p.target != null) {
                // Off the centre only as far as it takes to bring the whole set into the free area
                // (rule 3), and still in the home on that axis: a unit the map edge holds out of its
                // home on one axis may still shift on the other.
                val shows = SelectionFraming.shows(t, source, anchors, area, 24f * dp)
                val shiftedX = shows && u.x in home.left..home.right
                val shiftedY = shows && u.y in home.top..home.bottom
                assertTrue(clampedX || shiftedX || abs(u.x - home.center.x) <= 1f, "$src: unit x ${u.x}, centre ${home.center.x}")
                assertTrue(clampedY || shiftedY || abs(u.y - home.center.y) <= 1f, "$src: unit y ${u.y}, centre ${home.center.y}")
            } else {
                assertTrue(abs(u.x - home.center.x) <= home.width * 0.3f && abs(u.y - home.center.y) <= home.height * 0.3f, "$src: stayed with the unit at $u")
            }
            if (abs(t.zoom - p.zWant) < 1e-3f && !clampedX && !clampedY) {
                assertTrue(SelectionFraming.shows(t, source, anchors, area, 24f * dp), "$src: set not shown in $area")
            }
            zooms += t.zoom
            now = t
        }
        // The camera zooms in for a selection: not every one of them stays near 1×.
        assertTrue(zooms.count { it >= 1.5f } >= sets.size / 2, "zooms $zooms")
    }

    /**
     * Units at the edges of the classical map on the OPPO map area with the fan rooms the HUD
     * provides ([fanDepth]: labels on at font scale 1, 1.3 and 2, labels off; [FAN_HALF_SPAN]),
     * fan on the right or (left hand)
     * on the left, from 1.0× and from the opening view (cover width, not a player's zoom): the
     * camera never goes past the auto cap, may pan past the map edge, puts every unit in its home
     * so the whole fan room is in the free area, and a second plan from the result does not move
     * again. Without overscroll the pan bounds cut the fan room of units at the map edge.
     */
    @Test
    fun classicalEdgeUnitsGetTheWholeFanRoom() = edgeUnitsGetTheWholeFanRoom(
        ShippedMap.model,
        "England",
        // The 22 starting units, then more units at the map's edges.
        listOf(
            "lon", "edi", "lvp", "bre", "par", "mar", "kie", "ber", "mun", "ven", "rom", "nap", "vie", "bud", "tri", "con", "ank", "smy", "mos", "stp", "sev", "war",
            "arm", "syr", "nwy", "por", "spa", "naf", "tun", "cly", "bel", "den", "bul",
        ),
    )

    /** The same on the Ancient Mediterranean map: its 15 starting units, then every other supply centre. */
    @Test
    fun ancientMediterraneanEdgeUnitsGetTheWholeFanRoom() {
        val starts = AmBotGame.start.units.map { it.province }
        edgeUnitsGetTheWholeFanRoom(AmBotGame.model, AmBotGame.PLAYER, starts + (AmBotGame.model.scAnchors().keys.sorted() - starts.toSet()))
    }

    private fun edgeUnitsGetTheWholeFanRoom(model: MapModel, player: String, units: List<String>) {
        val dp = 2f
        val w = 1612f
        val h = 720f
        val fit = MapViewport.fitScale(model.width, model.height, w, h)
        val safe = Rect(8f * dp, 8f * dp, w - 8f * dp, h - 8f * dp)
        val hud = listOf(
            Rect(8f * dp, 8f * dp, 200f * dp, 40f * dp),
            Rect(w - 56f * dp, 8f * dp, w - 8f * dp, 56f * dp),
            Rect(w - 100f * dp, 64f * dp, w - 8f * dp, h - 8f * dp),
            Rect(8f * dp, h - 40f * dp, 400f * dp, h - 8f * dp),
        )
        val area = freeMapArea(Rect(0f, 0f, w, h), safe, hud, 8f * dp)
        val opening = MapViewport(model.width, model.height, model.defaultFocus(player)).apply { resize(w, h) }
        assertEquals(1f, opening.userZoom)
        val starts = listOf("1x" to MapViewState(1f, (w - model.width * fit) / 2f, 0f, fit), "open" to opening.current())
        var cutWithout = 0
        var cases = 0
        for (depth in listOf(fanDepth(true, 1f), fanDepth(true, 1.3f), fanDepth(true, 2f), fanDepth(false)).map { it.value }) for (side in listOf(ArcSide.Right, ArcSide.Left)) for ((name, start) in starts) for (src in units) {
            cases++
            val span = FAN_HALF_SPAN.value
            val arc = ArcRoom(side, depth * dp, span * dp)
            val home = arc.home(area)
            // The span cap (0.45 of the axis) leaves the half span whole on this screen.
            assertEquals(span * dp, (home.top - area.top), 0.5f, "half span cut: $area $home")
            val source = model.provincePaths.getValue(src).getBounds()
            val unit = model.unitAnchor(src) ?: source.center
            val anchors = model.provincePaths.keys.filter { it != src && it.length == 3 }
                .map { model.unitAnchor(it) ?: model.provincePaths.getValue(it).getBounds().center }
                .filter { (it - unit).getDistance() < 500f }.take(6)
            fun plan(now: MapViewState, over: Boolean = true) =
                SelectionFraming.plan(now, w, h, model.width, model.height, source, anchors, unit, area, 48f * dp, 1f, arc = arc, overscroll = over)!!
            val p = plan(start)
            val t = p.target ?: start
            val u = t.mapToView(unit.x, unit.y)
            val label = "$depth dp $side $name $src: %.2fx -> %.2fx unit (%.0f,%.0f)".format(start.zoom, t.zoom, u.x, u.y)
            assertTrue(t.zoom <= SelectionFraming.AUTO_MAX_ZOOM + 1e-3f, "$label: above the cap")
            assertTrue(home.contains(u), "$label: unit outside its home $home")
            val box = when (side) {
                ArcSide.Right -> Rect(u.x, u.y - span * dp, u.x + depth * dp, u.y + span * dp)
                else -> Rect(u.x - depth * dp, u.y - span * dp, u.x, u.y + span * dp)
            }
            assertTrue(box.left >= area.left - 0.5f && box.right <= area.right + 0.5f && box.top >= area.top - 0.5f && box.bottom <= area.bottom + 0.5f, "$label: fan room $box outside $area")
            // The slack is what the end view uses past the map's bounds, no more.
            val s = fit * t.zoom
            assertEquals(MapViewport.clampOffset(t.offsetX, model.width * s, w, p.slack.left, p.slack.right), t.offsetX, 0.01f)
            assertEquals(MapViewport.clampOffset(t.offsetY, model.height * s, h, p.slack.top, p.slack.bottom), t.offsetY, 0.01f)
            assertNull(plan(t).target, "$label: moves again")
            val q = plan(start, over = false)
            assertEquals(PanSlack.None, q.slack)
            if (!home.contains((q.target ?: start).mapToView(unit.x, unit.y))) cutWithout++
        }
        println("without overscroll the unit misses its home in $cutWithout of $cases cases")
        assertTrue(cutWithout > 0, "the map edge cases need overscroll")
    }

    /** The widest strip of table [v] shows past each edge of a [mapW] × [mapH] map in a [w] × [h] view: left, top, right, bottom. */
    private fun strips(v: MapViewState, w: Float, h: Float, mapW: Int, mapH: Int): List<Float> {
        val s = v.fitScale * v.zoom
        return listOf(max(0f, v.offsetX), max(0f, v.offsetY), max(0f, w - (v.offsetX + mapW * s)), max(0f, h - (v.offsetY + mapH * s)))
    }

    /**
     * On a table the camera shows no more table past any edge than the view showed: the centring
     * strip on an axis where the map is narrower than the view counts, so the overscroll slack
     * does not push the map against one side and double the strip on the other.
     */
    @Test
    fun onATableTheCameraShowsNoMoreTableOnAnySideThanTheView() {
        // At 1.5× the 1000 px map is 1500 px wide in the 2000 px view: 250 px of table each side.
        val now = MapViewState(1.5f, 250f, -250f, fit)
        val start = strips(now, 2000f, 1000f, 1000, 1000)
        val u = Offset(990f, 120f)
        val p = SelectionFraming.plan(
            now, 2000f, 1000f, 1000, 1000, Rect(960f, 90f, 1000f, 150f), listOf(Offset(900f, 60f), Offset(950f, 200f)), u, free, 48f, 1.5f,
            arc = ArcRoom(ArcSide.Right, 300f, 200f), overscroll = true, tableRoom = PanSlack(start[0], start[1], start[2], start[3]),
        )!!
        val end = strips(p.target ?: now, 2000f, 1000f, 1000, 1000)
        println("start strips $start, end ${p.target} strips $end, slack ${p.slack}")
        for (i in 0..3) assertTrue(end[i] <= start[i] + 1f, "side $i: the camera shows ${end[i]} px of table, the view ${start[i]} px")
    }
}
