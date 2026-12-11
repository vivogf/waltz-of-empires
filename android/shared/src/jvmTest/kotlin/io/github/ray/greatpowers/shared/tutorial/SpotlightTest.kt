package io.github.ray.greatpowers.shared.tutorial

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.boundingRect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import io.github.ray.greatpowers.shared.map.MapViewState
import androidx.compose.ui.geometry.center
import kotlin.test.assertTrue

/** The spotlight shape and the coach-mark placement (VAL-UI-019 b, c). */
class SpotlightTest {
    private val safe = Rect(0f, 0f, 2400f, 1080f)
    private val card = Size(900f, 500f)

    @Test
    fun spotlightCoversTheElementWithinTheLimit() {
        val unit = Rect(1000f, 500f, 1037f, 537f)
        val s = spotlightOf(unit, minPad = 26f, maxPad = 63f, minSide = 137f).boundingRect
        assertTrue(s.left <= unit.left && s.top <= unit.top && s.right >= unit.right && s.bottom >= unit.bottom, "$s misses $unit")
        for (d in listOf(unit.left - s.left, unit.top - s.top, s.right - unit.right, s.bottom - unit.bottom)) {
            assertTrue(d in 26f..63f, "margin $d")
        }
        val ready = Rect(2000f, 900f, 2400f, 1047f)
        val r = spotlightOf(ready, minPad = 26f, maxPad = 63f, minSide = 137f).boundingRect
        assertEquals(26f, ready.left - r.left)
    }

    @Test
    fun cardNeverCoversTheSpotlight() {
        val spots = listOf(
            Rect(100f, 100f, 200f, 200f), Rect(2200f, 900f, 2390f, 1070f), Rect(1100f, 450f, 1300f, 650f),
            Rect(10f, 900f, 110f, 1000f), Rect(2250f, 20f, 2350f, 120f),
        )
        for (spot in spots) {
            val at = CoachMarkLayout.place(card, spot, safe, emptyList(), 40f)
            val r = Rect(at, card)
            assertTrue(r.left >= safe.left && r.top >= safe.top && r.right <= safe.right && r.bottom <= safe.bottom, "$r outside")
            assertEquals(0f, CoachMarkLayout.overlapArea(r, spot), "card $r over spot $spot")
        }
    }

    @Test
    fun cardKeepsClearOfControlsWhenItCan() {
        val spot = Rect(1100f, 450f, 1300f, 650f)
        // The right of the spotlight is taken by the HUD: the card goes to the left.
        val hud = listOf(Rect(1300f, 0f, 2400f, 1080f))
        val r = Rect(CoachMarkLayout.place(card, spot, safe, hud, 40f), card)
        assertEquals(0f, CoachMarkLayout.overlapArea(r, hud[0]), "card $r over the HUD")
        assertEquals(0f, CoachMarkLayout.overlapArea(r, spot))
    }

    @Test
    fun onASmallScreenTheCardNarrowsBesideATopSpotlight() {
        // The Berlin target dot at the top centre of a 1280 × 720 phone (ru, VAL-UI-019 c).
        val small = Rect(24f, 24f, 1256f, 696f)
        val spot = Rect(588f, 48f, 692f, 152f)
        val card = { w: Float -> 200f + 150_000f / w }
        val r = CoachMarkLayout.arrange(600f, 440f, card, spot, small, emptyList(), 32f)
        assertEquals(0f, CoachMarkLayout.overlapArea(r, spot), "card $r over spot $spot")
        assertTrue(r.left >= small.left && r.top >= small.top && r.right <= small.right && r.bottom <= small.bottom, "$r outside $small")
        assertTrue(r.height >= card(r.width) - 0.5f, "card $r cut: needs ${card(r.width)}")
    }

    @Test
    fun aWelcomeCardScrollsALittleRatherThanCoverTheNextStepsUnit() {
        // A band across the middle of the screen holds the next step's unit: a whole card covers it.
        val screen = Rect(0f, 0f, 1000f, 500f)
        val keep = Rect(0f, 240f, 1000f, 260f)
        val r = CoachMarkLayout.arrange(600f, 440f, { 280f }, null, screen, emptyList(), 16f, keep = keep, hud = emptyList())
        assertEquals(0f, CoachMarkLayout.overlapArea(r, keep), "card $r over the next step's unit")
        assertTrue(r.height >= 0.75f * 280f, "card $r shows too little of its text")
        // Showing less than three quarters is worse than covering the unit.
        val tall = CoachMarkLayout.arrange(600f, 440f, { 400f }, null, screen, emptyList(), 16f, keep = keep, hud = emptyList())
        assertEquals(400f, tall.height, "card $tall scrolls")
    }

    @Test
    fun aCardThatFitsNowhereTakesTheLargestBandAndScrolls() {
        val spot = Rect(900f, 300f, 1400f, 700f)
        val r = CoachMarkLayout.arrange(900f, 400f, { 2000f }, spot, safe, emptyList(), 40f)
        assertEquals(0f, CoachMarkLayout.overlapArea(r, spot), "card $r over spot $spot")
        assertTrue(r.height <= safe.height)
    }

    private val view = Size(2400f, 1000f)

    @Test
    fun aClearElementKeepsTheMapStill() {
        val now = MapViewState(1.5f, -200f, -300f, 1f)
        assertNull(revealTransform(Rect(500f, 500f, 560f, 560f), now, view, 2400, 1000, listOf(Rect(0f, 0f, 400f, 120f)), 30f))
    }

    @Test
    fun anElementBelowTheViewIsPannedIntoTheCentre() {
        val now = MapViewState(1.5f, 0f, 0f, 1f)
        val el = Rect(450f, 1030f, 520f, 1100f)
        val at = revealTransform(el, now, view, 2400, 1000, emptyList(), 30f)!!
        assertEquals(1.5f, at.zoom)
        val c = at.mapToView(now.viewToMap(el.center).x, now.viewToMap(el.center).y)
        assertTrue(c.y in 30f + 35f..970f - 35f, "centre $c")
    }

    @Test
    fun anElementUnderThePillAtTheMapEdgeIsZoomedClear() {
        // At 1x the map fills the height and cannot pan; Berlin's dot lies under the prompt pill.
        val now = MapViewState(1f, 700f, 0f, 1f)
        val pill = Rect(850f, 26f, 1680f, 196f)
        val el = Rect(1132f, 45f, 1269f, 182f)
        val at = revealTransform(el, now, view, 1000, 1000, listOf(pill), 30f)!!
        assertTrue(at.zoom > 1f, "zoom ${at.zoom}")
        val m = now.viewToMap(el.center)
        val r = Rect(at.mapToView(m.x, m.y) - el.size.center, el.size)
        assertTrue(!r.overlaps(pill) && r.top >= 30f && r.bottom <= 970f, "$r still under $pill")
    }

    @Test
    fun withoutSpotlightTheCardLeavesTheNextElementInSight() {
        val lon = Rect(700f, 400f, 800f, 500f)
        val at = CoachMarkLayout.place(card, null, safe, emptyList(), 40f, keep = lon)
        assertEquals(0f, CoachMarkLayout.overlapArea(Rect(at, card), lon))
    }

    @Test
    fun aWelcomeCardTallerThanTheGapBetweenHudRowsScrollsBetweenThem() {
        // Landscape at the largest text: a pill at the top, the orders handle at the bottom.
        val pill = Rect(60f, 30f, 820f, 150f)
        val handle = Rect(1028f, 917f, 1501f, 1054f)
        val unit = Rect(400f, 500f, 460f, 560f)
        val r = CoachMarkLayout.arrange(1000f, 700f, { 1000f }, null, safe, listOf(pill, handle, unit), 24f, hud = listOf(pill, handle))
        assertEquals(0f, CoachMarkLayout.overlapArea(r, handle), "$r covers the handle")
        assertEquals(0f, CoachMarkLayout.overlapArea(r, pill), "$r covers the pill")
        assertTrue(r.height >= 700f, "$r too short")
    }

    @Test
    fun aWelcomeCardThatFitsKeepsItsHeight() {
        val handle = Rect(1028f, 917f, 1501f, 1054f)
        val r = CoachMarkLayout.arrange(900f, 600f, { 500f }, null, safe, listOf(handle), 24f)
        assertEquals(500f, r.height)
        assertEquals(0f, CoachMarkLayout.overlapArea(r, handle))
    }

    @Test
    fun withoutSpotlightTheCardIsCentred() {
        val at = CoachMarkLayout.place(card, null, safe, emptyList(), 40f)
        assertEquals(Offset(750f, 290f), at)
    }

    /**
     * VAL-UI-019 a: the ru welcome card on emulator-5582 (overlay-safe area minus the margin, HUD
     * from the device) is too tall at its normal width for any gap between the HUD controls. It
     * must still cover no HUD control, keep London clear and show its whole text.
     */
    @Test
    fun aLongWelcomeCardNeverCoversAHudControl() {
        val safe5582 = Rect(159.5f, 94.5f, 2368.5f, 985.5f)
        val pill = Rect(154f, 89f, 820f, 215f)
        val menu = Rect(2237f, 89f, 2374f, 226f)
        val handle = Rect(1031f, 854f, 1500f, 991f)
        val ready = Rect(1966f, 830f, 2374f, 991f)
        val hud = listOf(pill, menu, handle, ready)
        val london = Rect(759f, 173f, 963f, 378f)
        val units = listOf(Rect(1110f, 30f, 1270f, 190f), Rect(1460f, 190f, 1620f, 350f), Rect(1540f, 560f, 1700f, 720f))
        val ru = { w: Float -> 250f + 432_000f / w }
        for (text in listOf(ru, { w: Float -> 150f + 427_000f / w })) {
            val r = CoachMarkLayout.arrange(787.5f, 577.5f, text, null, safe5582, hud + units, 42f, keep = london, hud = hud)
            assertTrue(safe5582.left <= r.left && safe5582.top <= r.top && safe5582.right >= r.right && safe5582.bottom >= r.bottom, "$r outside $safe5582")
            for (h in hud) assertEquals(0f, CoachMarkLayout.overlapArea(r, h), "$r covers the HUD control $h")
            assertEquals(0f, CoachMarkLayout.overlapArea(r, london), "$r covers London")
            assertTrue(r.height >= text(r.width) - 0.5f, "$r cut: needs ${text(r.width)}")
        }
    }

    @Test
    fun aCardBesideATargetDotKeepsOffThePromptPillAndTheMenu() {
        // Step 2, Paris picked on emulator-5582: the prompt pill on top, handle and Ready below.
        val safe5582 = Rect(159.5f, 94.5f, 2368.5f, 985.5f)
        val hud = listOf(
            Rect(154f, 89f, 823f, 215f), Rect(2237f, 89f, 2374f, 226f), Rect(945f, 89f, 1583f, 237f),
            Rect(1028f, 854f, 1501f, 991f), Rect(1966f, 844f, 2374f, 991f),
        )
        val spot = Rect(395f, 450f, 590f, 630f)
        val text = { w: Float -> 220f + 380_000f / w }
        val r = CoachMarkLayout.arrange(787.5f, 577.5f, text, spot, safe5582, hud, 42f, hud = hud)
        for (h in hud) assertEquals(0f, CoachMarkLayout.overlapArea(r, h), "$r covers the HUD control $h")
        assertEquals(0f, CoachMarkLayout.overlapArea(r, spot))
        assertTrue(r.height >= text(r.width) - 0.5f, "$r cut")
    }

    @Test
    fun aCardTooTallForAnyClearPlaceScrollsClearOfTheHud() {
        // Step 3 on emulator-5582: the orders sheet is open under the spotlit order row.
        val safe5582 = Rect(159.5f, 94.5f, 2368.5f, 985.5f)
        val sheet = Rect(669f, 654f, 1860f, 991f)
        val hud = listOf(Rect(154f, 89f, 823f, 215f), Rect(2237f, 89f, 2374f, 226f), sheet, Rect(1966f, 844f, 2374f, 991f))
        val spot = Rect(700f, 790f, 1830f, 900f)
        val text = { w: Float -> 300f + 460_000f / w }
        val r = CoachMarkLayout.arrange(787.5f, 577.5f, text, spot, safe5582, hud, 42f, hud = hud)
        for (h in hud) assertEquals(0f, CoachMarkLayout.overlapArea(r, h), "$r covers the HUD control $h")
        assertEquals(0f, CoachMarkLayout.overlapArea(r, spot), "$r covers the spotlight")
        assertTrue(safe5582.left <= r.left && safe5582.top <= r.top && safe5582.right >= r.right && safe5582.bottom >= r.bottom, "$r outside")
        assertTrue(r.width >= 577.5f && r.height >= safe5582.height / 3f, "$r too small")
    }

    /**
     * VAL-TUT-006 (characterization): the ru step-2 card at the OPPO geometry (1612 × 720 at
     * density 2, an 85 px cutout band on the left, so the safe area starts at 85 + 24) lies inside
     * the safe area and off the London spotlight, whether London sits left of the card's normal
     * width or close to the cutout. The emulator failure under ru was not here: the app content
     * was offset by the cutout inset after a language relaunch (MainActivity).
     */
    @Test
    fun aRussianStepTwoCardStaysInsideTheSafeAreaNextToTheCutout() {
        val safeOppo = Rect(109f, 24f, 1588f, 696f)
        val hud = listOf(Rect(85f, 0f, 1212f, 80f), Rect(1524f, 0f, 1612f, 720f))
        // Measured ru step-2 card: 600 px wide, 532 px tall; narrower cards wrap to more lines.
        val ru = { w: Float -> 200f + 199_200f / w }
        for (spot in listOf(Rect(507f, 150f, 611f, 254f), Rect(550f, 150f, 654f, 254f), Rect(130f, 150f, 234f, 254f), Rect(700f, 300f, 804f, 404f))) {
            val r = CoachMarkLayout.arrange(600f, 440f, ru, spot, safeOppo, hud, 32f, hud = hud)
            assertTrue(safeOppo.left <= r.left && safeOppo.top <= r.top && safeOppo.right >= r.right && safeOppo.bottom >= r.bottom, "$r outside $safeOppo (spot $spot)")
            assertEquals(0f, CoachMarkLayout.overlapArea(r, spot), "card $r over spot $spot")
        }
    }

    @Test
    fun aHudControlLosesToTheKeptElement() {
        // No place clears both the menu and the kept element: the card covers the kept element.
        val small = Rect(0f, 0f, 1000f, 600f)
        val menu = Rect(900f, 0f, 1000f, 100f)
        val keep = Rect(0f, 0f, 520f, 600f)
        val r = CoachMarkLayout.arrange(480f, 400f, { 600f }, null, small, listOf(menu), 20f, keep = keep, hud = listOf(menu))
        assertEquals(0f, CoachMarkLayout.overlapArea(r, menu), "$r covers the menu")
    }
}
