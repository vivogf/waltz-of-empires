package io.github.ray.greatpowers.shared.map

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.geometry.Offset
import io.github.ray.greatpowers.shared.ui.glide
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking

class MapRotationTest {
    @Test
    fun untouchedClassicalEnglandReturnsToItsColdOpeningAfterRotation() {
        val model = ShippedMap.modelOf("classical")
        fun viewport() = MapViewport(model.width, model.height, model.defaultFocus("England"), table = true)
        val board = viewport().apply { resize(2400f, 1080f) }
        val landscape = board.current()
        board.resize(0f, 1080f)
        assertEquals(landscape, board.current())
        board.resize(1080f, 1080f)
        board.resize(1080f, 2400f)
        assertEquals(viewport().apply { resize(1080f, 2400f) }.current(), board.current())
        board.resize(2400f, 2400f)
        board.resize(2400f, 1080f)
        assertEquals(landscape, board.current())
        for (unit in ShippedMap.start.units.filter { it.nation == "England" }) {
            val anchor = checkNotNull(model.unitAnchor(unit.province))
            assertTrue(board.visibleMapRect().contains(anchor), "${unit.province} is out of view after rotation")
        }
    }

    @Test
    fun rotatedPortraitOpeningCanStillClearTheHud() {
        val model = ShippedMap.modelOf("veyrnel")
        val units = model.json.powers.getValue("Avelmar").home.map { checkNotNull(model.unitAnchor(it)) }
        fun viewport() = MapViewport(model.width, model.height, model.defaultFocus("Avelmar"), table = true)
        fun portrait(board: MapViewport): MapViewState {
            board.resize(360f, 800f)
            board.setPortraitPan(120f, 44f, units, 19f)
            board.clearPortraitOpening(units)
            return board.current()
        }
        val board = viewport()
        val cold = portrait(viewport())
        board.resize(800f, 360f)
        assertEquals(cold, portrait(board))
        board.resize(800f, 360f)
        assertEquals(cold, portrait(board))
    }

    @Test
    fun manualZoomAndWholeMapKeepTheirCameraOnResize() {
        val board = MapViewport(4096, 3835, Offset(2048f, 1917.5f), table = true)
        board.resize(2400f, 1080f)
        board.gesture(Offset(1200f, 540f), Offset(130f, -55f), 2f)
        board.settle()
        val chosenZoom = board.zoom
        val centre = centre(board)
        board.resize(2300f, 1080f)
        assertCamera(board, centre, chosenZoom, chosenZoom)
        board.resize(1080f, 2400f)
        assertCamera(board, centre, chosenZoom, chosenZoom)
        board.resize(2400f, 1080f)
        assertCamera(board, centre, chosenZoom, chosenZoom)

        board.fitWhole()
        board.resize(1080f, 2400f)
        assertCamera(board, Offset(2048f, 1917.5f), board.minZoom, board.minZoom)
    }

    @Test
    fun programmaticCameraKeepsItsCentreAndRelativeZoomOnRotation() {
        val board = MapViewport(4096, 3835, Offset(1000f, 1000f), table = true)
        board.resize(2400f, 1080f)
        val centre = Offset(2048f, 2250f)
        val scale = board.fitScale * 3f
        board.moveTo(3f, 1200f - centre.x * scale, 540f - centre.y * scale)
        board.settle()
        board.resize(1080f, 2400f)
        assertCamera(board, centre, 3f, board.minZoom)
        board.resize(2400f, 1080f)
        assertCamera(board, centre, 3f, board.minZoom)
    }

    @Test
    fun aGlideCannotReplayAnOldViewportAfterARoundTripResize() = runBlocking {
        val board = MapViewport(4096, 3835, Offset(2048f, 1917.5f), table = true)
        board.resize(2400f, 1080f)
        val to = board.current().copy(zoom = 3f, offsetX = -200f, offsetY = -200f)
        val clock = BroadcastFrameClock()
        val moving = async(Dispatchers.Unconfined + clock, start = CoroutineStart.UNDISPATCHED) { glide(board, to, 300) }
        try {
            clock.sendFrame(0L)
            clock.sendFrame(100_000_000L)
            assertTrue(board.moving)
            board.resize(1080f, 2400f)
            board.resize(2400f, 1080f)
            val afterResize = board.current()
            clock.sendFrame(1_000_000_000L)
            assertFalse(moving.await())
            assertEquals(afterResize, board.current())
            assertNull(board.aim)
        } finally {
            moving.cancel()
        }
    }

    private fun centre(board: MapViewport) = board.current().viewToMap(Offset(board.viewWidth / 2f, board.viewHeight / 2f))

    private fun assertCamera(board: MapViewport, expected: Offset, zoom: Float, userZoom: Float) {
        assertEquals(zoom, board.zoom)
        assertEquals(userZoom, board.userZoom)
        assertEquals(expected.x, centre(board).x, 0.01f)
        assertEquals(expected.y, centre(board).y, 0.01f)
    }
}
