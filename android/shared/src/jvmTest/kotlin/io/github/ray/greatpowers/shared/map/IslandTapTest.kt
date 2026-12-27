package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Physical taps on the real MapView at PHONE zoom 4 for the Balearic (`bal`) and Canary (`cis`)
 * islands, occupied then free: the unit anchor, the visible badge centre ([scBadgeCentre]), the
 * placement-corrected land/SC point and one point just across the gameplay province border.
 * The token/dot/badge sizes use production sizes at the screen's own density (`pxPerDp`), not
 * ComposeUiTest's shadowed density. Footprint samples are diagnostic only: a stroke on a painted
 * edge may legitimately map into a neighbouring province.
 */
@OptIn(ExperimentalTestApi::class)
class IslandTapTest {
    private val pxPerDp = TestScreen.PHONE.density.density
    private val blankTiles: suspend (TileKey) -> ImageBitmap = { ImageBitmap(512, 512) }

    private fun ComposeUiTest.waitDrawn() {
        waitUntil(timeoutMillis = 30_000) {
            onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0
        }
        waitForIdle()
    }

    @Test
    fun balearesDispatchAtFullZoomAndFit() = runAt(TestScreen.PHONE) {
        val owner = "Carthage"
        val emptyBoard = AmBotGame.start.copy(
            human = "Rome",
            units = emptyList(),
            dislodged = emptyList(),
            supplyCenters = mapOf("bal" to owner),
            control = mapOf("bal" to owner),
        )
        val occupiedBoard = emptyBoard.copy(units = listOf(UnitDto("bal", owner, "Fleet")))
        checkIsland(AmBotGame.model, "bal", occupiedBoard, emptyBoard)
    }

    @Test
    fun canariesDispatchAtFullZoomAndFit() = runAt(TestScreen.PHONE) {
        val wwii = ShippedMap.modelOf("wwii")
        val owner = "France"
        val emptyBoard = ShippedMap.start.copy(
            variant = wwii.mapId,
            human = "Britain",
            units = emptyList(),
            dislodged = emptyList(),
            supplyCenters = mapOf("cis" to owner),
            control = mapOf("cis" to owner),
        )
        val occupiedBoard = emptyBoard.copy(units = listOf(UnitDto("cis", owner, "Fleet")))
        checkIsland(wwii, "cis", occupiedBoard, emptyBoard)
    }

    private fun ComposeUiTest.checkIsland(
        model: MapModel,
        id: String,
        occupied: StateDto,
        free: StateDto,
    ) {
        val screenW = TestScreen.PHONE.size.width
        val screenH = TestScreen.PHONE.size.height
        val zoom = MapViewport.MAX_ZOOM
        val unit = assertNotNull(model.unitAnchor(id), "$id has no unit anchor")
        val land = model.scAnchors().getValue(id)
        assertEquals(id, model.provinceAt(unit), "$id unit anchor $unit is outside $id")
        assertEquals(id, model.provinceAt(land), "$id corrected land point $land is outside $id")

        val vp = MapViewport(model.width, model.height)
        var board by mutableStateOf(occupied)
        var called = false
        var picked: String? = null
        setContent {
            MapView(
                model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles,
                onSelect = { called = true; picked = it },
            )
        }
        waitDrawn()

        val focus = Offset((unit.x + land.x) / 2f, (unit.y + land.y) / 2f)
        runOnIdle {
            val s = vp.fitScale * zoom
            vp.moveTo(zoom, screenW / 2f - focus.x * s, screenH / 2f - focus.y * s)
            vp.settle()
        }
        waitForIdle()
        waitDrawn()
        var view = vp.current()
        assertEquals(zoom, view.zoom, 0.001f)

        fun onScreen(p: Offset, margin: Float = 2f) =
            p.x in margin..(screenW - margin) && p.y in margin..(screenH - margin)

        fun tap(at: Offset) {
            called = false
            picked = null
            onNodeWithTag(MAP_TAG).performTouchInput { click(at) }
            waitForIdle()
        }

        fun checkTap(label: String, at: Offset, expected: String?) {
            tap(at)
            assertTrue(called, "$id $label: tap at $at did not reach onSelect")
            assertEquals(expected, picked, "$id $label: onSelect at $at")
        }

        fun checkIslandTap(label: String, at: Offset, atView: MapViewState) {
            assertTrue(onScreen(at), "$id $label is off screen at $at")
            assertEquals(id, model.provinceAt(atView.viewToMap(at)), "$id $label lookup at $at")
            checkTap(label, at, id)
        }

        fun diagnose(prefix: String, samples: List<Pair<String, Offset>>, atView: MapViewState) {
            val outside = mutableListOf<String>()
            for ((name, at) in samples) {
                if (!onScreen(at, 0f)) {
                    outside += "$name off screen at $at"
                    continue
                }
                tap(at)
                if (!called || picked != id) {
                    val mapped = model.provinceAt(atView.viewToMap(at))
                    outside += "$name -> ${picked ?: "none"} (lookup ${mapped ?: "none"})"
                }
            }
            if (outside.isNotEmpty()) {
                println("IslandTapTest $id $prefix outside $id (diagnostic only): ${outside.joinToString("; ")}")
            }
        }

        val grow = view.zoom.pow(PieceSizes.GROWTH)
        val token = PieceSizes.TOKEN_DP * pxPerDp * grow
        val dot = PieceSizes.MARK_DP * pxPerDp * grow
        val anchorScreen = view.mapToView(unit.x, unit.y)
        val badgeScreen = scBadgeCentre(anchorScreen, token)
        val landScreen = view.mapToView(land.x, land.y)
        assertTrue(onScreen(anchorScreen), "$id occupied anchor off screen at $anchorScreen")
        assertTrue(onScreen(badgeScreen), "$id occupied badge off screen at $badgeScreen")
        assertTrue(onScreen(landScreen), "$id occupied land point off screen at $landScreen")

        checkIslandTap("occupied vessel centre", anchorScreen, view)
        checkIslandTap("occupied badge centre", badgeScreen, view)
        checkIslandTap("occupied corrected land point", landScreen, view)

        val half = token / 2f
        diagnose(
            "occupied token footprint",
            listOf(
                "token-nw" to Offset(anchorScreen.x - half, anchorScreen.y - half),
                "token-n" to Offset(anchorScreen.x, anchorScreen.y - half),
                "token-ne" to Offset(anchorScreen.x + half, anchorScreen.y - half),
                "token-e" to Offset(anchorScreen.x + half, anchorScreen.y),
                "token-se" to Offset(anchorScreen.x + half, anchorScreen.y + half),
                "token-s" to Offset(anchorScreen.x, anchorScreen.y + half),
                "token-sw" to Offset(anchorScreen.x - half, anchorScreen.y + half),
                "token-w" to Offset(anchorScreen.x - half, anchorScreen.y),
            ),
            view,
        )

        board = free
        waitForIdle()
        view = vp.current()
        val freeGrow = view.zoom.pow(PieceSizes.GROWTH)
        val freeDot = PieceSizes.MARK_DP * pxPerDp * freeGrow
        val freeAnchorScreen = view.mapToView(unit.x, unit.y)
        val freeLandScreen = view.mapToView(land.x, land.y)
        checkIslandTap("free empty-dot centre", freeLandScreen, view)
        checkIslandTap("free unit anchor", freeAnchorScreen, view)
        diagnose(
            "free dot footprint",
            listOf(
                "dot-w" to Offset(freeLandScreen.x - freeDot, freeLandScreen.y),
                "dot-e" to Offset(freeLandScreen.x + freeDot, freeLandScreen.y),
                "dot-n" to Offset(freeLandScreen.x, freeLandScreen.y - freeDot),
                "dot-s" to Offset(freeLandScreen.x, freeLandScreen.y + freeDot),
            ),
            view,
        )

        val borderMap = assertNotNull(
            findBorderProbe(model, id, view, screenW, screenH),
            "$id: no gameplay border probe found",
        )
        var borderScreen = view.mapToView(borderMap.x, borderMap.y)
        if (!onScreen(borderScreen)) {
            runOnIdle {
                val s = vp.fitScale * zoom
                vp.moveTo(zoom, screenW / 2f - borderMap.x * s, screenH / 2f - borderMap.y * s)
                vp.settle()
            }
            waitForIdle()
            waitDrawn()
            view = vp.current()
            borderScreen = view.mapToView(borderMap.x, borderMap.y)
        }
        assertTrue(onScreen(borderScreen), "$id gameplay border probe off screen at $borderScreen")
        val borderProvince = assertNotNull(
            model.provinceAt(view.viewToMap(borderScreen)),
            "$id gameplay border probe ${view.viewToMap(borderScreen)} is outside every province",
        )
        assertTrue(borderProvince != id, "$id gameplay border probe stayed in $id at $borderScreen")
        checkTap("just across gameplay border", borderScreen, borderProvince)

        // Fit: occupied again, whole map at zoom 1, and tap both pieces when they are on screen.
        board = occupied
        waitForIdle()
        runOnIdle { vp.fitWhole() }
        waitForIdle()
        waitDrawn()
        val fitView = vp.current()
        assertEquals(1f, fitView.zoom, 0.001f)
        val fitToken = PieceSizes.TOKEN_DP * pxPerDp * fitView.zoom.pow(PieceSizes.GROWTH)
        val fitAnchorScreen = fitView.mapToView(unit.x, unit.y)
        val fitBadgeScreen = scBadgeCentre(fitAnchorScreen, fitToken)
        if (onScreen(fitAnchorScreen)) {
            checkIslandTap("fit vessel centre", fitAnchorScreen, fitView)
        } else {
            println("IslandTapTest $id fit vessel centre off screen at $fitAnchorScreen")
        }
        if (onScreen(fitBadgeScreen)) {
            checkIslandTap("fit badge centre", fitBadgeScreen, fitView)
        } else {
            println("IslandTapTest $id fit badge centre off screen at $fitBadgeScreen")
        }
    }

    /**
     * A map point just outside the gameplay ring of [id] (never the paint ring), preferring one
     * whose neighbour is visible in [view]. The returned point is safe to tap in the neighbour.
     */
    private fun findBorderProbe(
        model: MapModel,
        id: String,
        view: MapViewState,
        screenW: Float,
        screenH: Float,
    ): Offset? {
        val rings = model.geometry.provinceRings[id].orEmpty()
        val margin = 24f
        val maxX = model.width.toFloat() - 40f
        val maxY = model.height.toFloat() - 40f
        var fallback: Offset? = null
        for (ring in rings) {
            val n = ring.size / 2
            if (n < 2) continue
            for (i in 0 until n) {
                val j = (i + 1) % n
                val ax = ring[2 * i].toFloat()
                val ay = ring[2 * i + 1].toFloat()
                val dx = ring[2 * j].toFloat() - ax
                val dy = ring[2 * j + 1].toFloat() - ay
                val len = hypot(dx, dy)
                if (len < 0.5f) continue
                val nx = -dy / len
                val ny = dx / len
                for (t in floatArrayOf(0.5f, 0.25f, 0.75f)) {
                    val mx = ax + dx * t
                    val my = ay + dy * t
                    val mid = view.mapToView(mx, my)
                    val near = mid.x in margin..(screenW - margin) && mid.y in margin..(screenH - margin)
                    if (!near && fallback != null) continue
                    for (step in floatArrayOf(6f, 10f)) {
                        for (sign in floatArrayOf(1f, -1f)) {
                            val q = Offset(mx + nx * sign * step, my + ny * sign * step)
                            val got = model.provinceAt(q) ?: continue
                            if (got == id) continue
                            val qs = view.mapToView(q.x, q.y)
                            if (qs.x in margin..(screenW - margin) && qs.y in margin..(screenH - margin)) return q
                            if (fallback == null && q.x in 40f..maxX && q.y in 40f..maxY) fallback = q
                        }
                    }
                }
            }
        }
        return fallback
    }
}
