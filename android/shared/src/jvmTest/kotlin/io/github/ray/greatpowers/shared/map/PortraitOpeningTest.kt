package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PortraitOpeningTest {
    // S21 portrait board: screenshot 1080×2400, upper HUD to y=360, lower HUD from y=2268.
    private val width = 360f
    private val height = 800f
    private val top = 120f
    private val bottom = 44f
    private val pieceReach = PieceSizes.TOKEN_DP * maxOf(PieceSizes.REACH_MARK, PieceSizes.REACH_BADGE) + 2f

    private fun homes(model: MapModel, power: String) =
        model.json.powers.getValue(power).home.map { requireNotNull(model.unitAnchor(it)) }

    private fun opening(model: MapModel, power: String) =
        MapViewport(model.width, model.height, model.defaultFocus(power), table = true).apply { resize(width, height) }

    private fun assertClear(viewport: MapViewport, own: List<Offset>) {
        val view = viewport.current()
        val reach = pieceReach * PieceSizes.screenScale(view.zoom)
        for (anchor in own) {
            val p = view.mapToView(anchor.x, anchor.y)
            assertTrue(p.y - reach >= top - 0.01f && p.y + reach <= height - bottom + 0.01f, "$p under HUD")
        }
    }

    @Test
    fun avelmarOpensAllThreeStartingArmiesClearOfThePortraitHud() {
        val model = ShippedMap.modelOf("veyrnel")
        val own = homes(model, "Avelmar")
        assertEquals(listOf("car", "for", "gra"), model.json.powers.getValue("Avelmar").home)
        val viewport = opening(model, "Avelmar")
        val old = viewport.current()
        assertTrue(own.count { old.mapToView(it.x, it.y).y < top } >= 2)
        viewport.setPortraitPan(top, bottom, model.json.powers.keys.flatMap { homes(model, it) }, pieceReach)
        viewport.clearPortraitOpening(own)

        assertClear(viewport, own)
        assertEquals(old.zoom, viewport.zoom)
        assertEquals(old.offsetX, viewport.offsetX)
        val topmost = own.minBy { it.y }
        val reach = pieceReach * PieceSizes.screenScale(viewport.zoom)
        assertEquals(top + reach, viewport.current().mapToView(topmost.x, topmost.y).y, 0.01f)
    }

    @Test
    fun aPortraitSwipeCanUncoverTheNorthernArmiesAndStopsThere() {
        val model = ShippedMap.modelOf("veyrnel")
        val viewport = opening(model, "Avelmar")
        val own = homes(model, "Avelmar")
        val centre = Offset(width / 2f, height / 2f)
        viewport.setPortraitPan(top, bottom, own, pieceReach)
        viewport.gesture(centre, Offset(0f, 2000f), 1f)
        viewport.settle()
        assertClear(viewport, own)
        val offset = viewport.offsetY
        viewport.gesture(centre, Offset(0f, 2000f), 1f)
        viewport.settle()
        assertEquals(offset, viewport.offsetY)
        val reach = pieceReach * PieceSizes.screenScale(viewport.zoom)
        assertEquals(top + reach, own.minOf { viewport.current().mapToView(it.x, it.y).y }, 0.01f)
    }

    @Test
    fun sengokuClansKeepTheirOpeningViewsWhenTheirUnitsAlreadyFit() {
        val model = ShippedMap.modelOf("sengoku8")
        val all = model.json.powers.keys.flatMap { homes(model, it) }
        for (clan in model.json.powers.keys) {
            val viewport = opening(model, clan)
            val first = viewport.current()
            val own = homes(model, clan)
            viewport.setPortraitPan(top, bottom, all, pieceReach)
            viewport.clearPortraitOpening(own)
            assertClear(viewport, own)
            assertEquals(first, viewport.current(), clan)
        }
    }

    @Test
    fun theOpeningCorrectionDoesNotTakeOverAfterATouchOrRotation() {
        val model = ShippedMap.modelOf("veyrnel")
        val viewport = opening(model, "Avelmar")
        val own = homes(model, "Avelmar")
        viewport.setPortraitPan(top, bottom, own, pieceReach)
        viewport.touch()
        val touched = viewport.current()
        viewport.clearPortraitOpening(own)
        assertEquals(touched, viewport.current())

        viewport.resize(height, width)
        val landscape = viewport.current()
        viewport.clearPortraitOpening(own)
        assertEquals(landscape, viewport.current())
    }
}
