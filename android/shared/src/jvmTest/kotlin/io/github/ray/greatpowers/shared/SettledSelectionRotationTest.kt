package io.github.ray.greatpowers.shared

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.map.MapViewState
import io.github.ray.greatpowers.shared.map.MapViewport
import io.github.ray.greatpowers.shared.map.ShippedMap
import io.github.ray.greatpowers.shared.map.targetDotCenter
import io.github.ray.greatpowers.shared.model.AdvanceDto
import io.github.ray.greatpowers.shared.model.OrderTreeDto
import io.github.ray.greatpowers.shared.testing.Fixtures
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.ArcRoomSpec
import io.github.ray.greatpowers.shared.ui.CameraRequest
import io.github.ray.greatpowers.shared.ui.HudRects
import io.github.ray.greatpowers.shared.ui.LocalArcRoom
import io.github.ray.greatpowers.shared.ui.LocalHudRects
import io.github.ray.greatpowers.shared.ui.LocalMapCovers
import io.github.ray.greatpowers.shared.ui.MapCovers
import io.github.ray.greatpowers.shared.ui.PORTRAIT_HEADER_RECT
import io.github.ray.greatpowers.shared.ui.SelectionCamera
import io.github.ray.greatpowers.shared.ui.SelectionCameraLog
import io.github.ray.greatpowers.shared.ui.SelectionCameraState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SettledSelectionRotationTest {
    @Test
    fun settledNorthSeaMoveKeepsAllTargetsInsideThePortraitBoard() = runAt(TestScreen.LARGE) {
        withSettledNorthSea { viewport, hud, covers, targets ->
            val landscape = checkNotNull(SelectionCameraLog.last)
            val userZoom = viewport.userZoom
            val projected = rotate(viewport, hud, covers)
            val london = dot("lon", projected)
            assertTrue(london.x < portraitMap.left, "raw rotation must reproduce the clipped London dot: $london")
            waitForIdle()
            val portrait = checkNotNull(SelectionCameraLog.last)
            val final = viewport.current()
            val clipped = (targets + "nth").filterNot { portraitMap.contains(dot(it, final)) }
            assertTrue(clipped.isEmpty(), "completed North Sea selection clipped in portrait: $clipped, view=$final")
            assertTrue(landscape !== portrait && portrait.free.width < portrait.free.height, "expected a new portrait plan")
            assertTrue(portrait.free.top >= 295f && portrait.free.bottom <= 2266f, "plan ignored the portrait HUD: ${portrait.free}")
            assertEquals(userZoom, viewport.userZoom)
            assertFalse(viewport.moving)
        }
    }

    @Test
    fun settledSelectionReplansWhenThePortraitRailIsNarrowerThanTheBoard() = runAt(TestScreen.LARGE) {
        withSettledNorthSea { viewport, hud, covers, targets ->
            val landscape = checkNotNull(SelectionCameraLog.last)
            mainClock.autoAdvance = false
            try {
                val projected = rotate(viewport, hud, covers, railWidth = 880f)
                assertTrue(dot("lon", projected).x < portraitMap.left, "the projected view should still clip London")
                repeat(45) { mainClock.advanceTimeByFrame() }
                val portrait = checkNotNull(SelectionCameraLog.last)
                assertTrue(landscape !== portrait && portrait.free.width < portrait.free.height, "narrow rail blocked the portrait plan")
                val final = viewport.current()
                val clipped = (targets + "nth").filterNot { portraitMap.contains(dot(it, final)) }
                assertTrue(clipped.isEmpty(), "portrait targets are still clipped: $clipped")
                assertFalse(viewport.moving)
            } finally {
                mainClock.autoAdvance = true
            }
        }
    }

    @Test
    fun settledSelectionUsesThePortraitRailMeasuredAcrossFrames() = runAt(TestScreen.LARGE) {
        withSettledNorthSea { viewport, hud, covers, _ ->
            val landscape = checkNotNull(SelectionCameraLog.last)
            val rail = Rect(0f, 2040f, 1080f, 2400f)
            mainClock.autoAdvance = false
            try {
                rotate(viewport, hud, covers, railWidth = null)
                repeat(2) { mainClock.advanceTimeByFrame() }
                assertTrue(landscape === SelectionCameraLog.last, "the old vertical rail should not release portrait framing")
                runOnUiThread { hud.rects["rail"] = rail }
                repeat(45) { mainClock.advanceTimeByFrame() }
                val portrait = checkNotNull(SelectionCameraLog.last)
                assertTrue(landscape !== portrait && portrait.free.bottom <= rail.top, "the measured bottom rail should constrain the plan")
                assertTrue(portrait.free.contains(dot("lon", viewport.current())), "London should clear the measured rail")
                assertFalse(viewport.moving)
            } finally {
                mainClock.autoAdvance = true
            }
        }
    }

    @Test
    fun manualPanAfterASettledSelectionOwnsTheNextRotation() = runAt(TestScreen.LARGE) {
        withSettledNorthSea { viewport, hud, covers, _ ->
            runOnUiThread {
                viewport.touch()
                viewport.gesture(Offset(1200f, 540f), Offset(-160f, 100f), 1f)
                viewport.settle()
            }
            assertManualCameraSurvives(viewport, hud, covers)
        }
    }

    @Test
    fun wholeMapAfterASettledSelectionOwnsTheNextRotation() = runAt(TestScreen.LARGE) {
        withSettledNorthSea { viewport, hud, covers, _ ->
            runOnUiThread { viewport.fitWhole() }
            assertManualCameraSurvives(viewport, hud, covers)
            assertEquals(viewport.minZoom, viewport.zoom)
        }
    }

    private fun ComposeUiTest.withSettledNorthSea(
        block: ComposeUiTest.(MapViewport, HudRects, MapCovers, Set<String>) -> Unit,
    ) {
        val model = ShippedMap.modelOf("classical")
        val state = CoreJson.decodeFromString(
            AdvanceDto.serializer(), Fixtures.read("advance_classical_england_s1901m.json"),
        ).state
        val legal = CoreJson.decodeFromString(
            OrderTreeDto.serializer(), Fixtures.read("legal_orders_classical_england_f1901m.json"),
        )
        val targets = checkNotNull(legal.tree["nth"]?.get("Move")).children.keys
        assertEquals(11, targets.size)
        val request = CameraRequest("nth", listOf("nth") + targets)
        val viewport = MapViewport(model.width, model.height, model.defaultFocus("England"), table = true)
        viewport.resize(2400f, 1080f)
        // The captured S21 landscape frame: North Sea at x=662 and y=540, scale 2400/4096.
        val scale = 2400f / model.width
        viewport.moveTo(scale / viewport.fitScale, 0f, 540f - checkNotNull(model.unitAnchor("nth")).y * scale)
        viewport.settle()
        val hud = HudRects().apply {
            rects["phase-pill"] = Rect(0f, 0f, 1240f, 90f)
            rects["rail"] = Rect(2240f, 0f, 2400f, 1080f)
        }
        val covers = MapCovers().apply { report("order-line", Rect(0f, 946f, 1224f, 1080f)) }
        val status = SelectionCameraState()
        var selection by mutableStateOf<CameraRequest?>(null)
        setContent {
            CompositionLocalProvider(
                LocalHudRects provides hud,
                LocalMapCovers provides covers,
                LocalArcRoom provides ArcRoomSpec(halfSpan = 0.dp),
            ) {
                SelectionCamera(
                    model, state, viewport, selection, instant = false, status = status, targetNodes = targets,
                    waitForPortraitHud = true,
                )
            }
        }
        runOnUiThread { selection = request }
        waitForIdle()
        assertTrue(status.still == request || status.moved == request, "landscape selection was not processed")
        assertEquals(null, viewport.aim, "the landscape camera must have completed before rotation")
        assertFalse(viewport.moving)
        assertTrue(Rect(24f, 110f, 2216f, 924f).contains(dot("lon", viewport.current())), "London was clipped in landscape")
        block(viewport, hud, covers, targets)
    }

    private fun ComposeUiTest.assertManualCameraSurvives(viewport: MapViewport, hud: HudRects, covers: MapCovers) {
        val oldPlan = checkNotNull(SelectionCameraLog.last)
        val projected = rotate(viewport, hud, covers)
        waitForIdle()
        assertEquals(projected, viewport.current())
        assertTrue(oldPlan === SelectionCameraLog.last, "the selection took back a manually controlled camera")
    }

    private fun ComposeUiTest.rotate(
        viewport: MapViewport, hud: HudRects, covers: MapCovers, railWidth: Float? = 1080f,
    ): MapViewState = runOnUiThread {
        covers.report("order-line", Rect(0f, 2125f, 842f, 2266f))
        hud.rects.remove("phase-pill")
        hud.rects[PORTRAIT_HEADER_RECT] = Rect(0f, 0f, 1080f, 295f)
        if (railWidth != null) {
            val railLeft = (1080f - railWidth) / 2f
            hud.rects["rail"] = Rect(railLeft, 2266f, railLeft + railWidth, 2400f)
        }
        viewport.resize(1080f, 2400f)
        viewport.current()
    }

    private fun dot(name: String, view: MapViewState): Offset = checkNotNull(targetDotCenter(ShippedMap.model, name, view))

    private val portraitMap = Rect(24f, 319f, 1056f, 2100f)
}
