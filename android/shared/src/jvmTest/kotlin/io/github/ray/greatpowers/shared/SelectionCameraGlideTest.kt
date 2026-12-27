package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.map.MapViewState
import io.github.ray.greatpowers.shared.map.MapViewStateKey
import io.github.ray.greatpowers.shared.map.ShippedMap
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.fitWholeMap
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.CameraRequest
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.HudRects
import io.github.ray.greatpowers.shared.ui.LocalHudRects
import io.github.ray.greatpowers.shared.ui.PORTRAIT_HEADER_RECT
import io.github.ray.greatpowers.shared.ui.SelectionCamera
import io.github.ray.greatpowers.shared.ui.coversMap
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.SelectionCameraLog
import io.github.ray.greatpowers.shared.ui.newGameConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import io.github.ray.greatpowers.shared.map.MapViewport
import io.github.ray.greatpowers.shared.map.PanSlack
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The selection camera in a JVM UI test: a move cut off by a new request, and the pan past the
 * map's edge while a unit at the edge is selected.
 */
@OptIn(ExperimentalTestApi::class)
class SelectionCameraGlideTest {
    @Test
    fun anOrderTypeChosenDuringTheMoveDoesNotFreezeTheCamera() = runAt {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val game = GameStateHolder(GameRepository(ScenarioFakeEngine()), scope, { 0L }, settings = MemoryAppSettings(true))
                .apply { pickGuardMs = 0 }
            game.newGame(newGameConfig("England", "normal", seed = 1))
            setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) } } }
            waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
            fitWholeMap()
            waitUntil(timeoutMillis = 10_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
            waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null }
            waitForIdle()
            val starts = SelectionCameraLog.starts
            val trace = java.util.Collections.synchronizedList(mutableListOf<Pair<Long, io.github.ray.greatpowers.shared.map.MapViewState>>())
            SelectionCameraLog.trace = trace
            mainClock.autoAdvance = false
            try {
                runOnUiThread { game.select("lon") }
                // The camera starts two frames after the selection and moves for 300 ms.
                repeat(9) { mainClock.advanceTimeByFrame() }
                assertTrue(SelectionCameraLog.starts > starts, "the camera did not start")
                val mid = synchronized(trace) { trace.last().second }
                assertTrue(mid.zoom in 1.01f..1.4f, "not cut early in the move: ${mid.zoom}x")
                runOnUiThread { game.chooseType("Support") }
                repeat(60) { mainClock.advanceTimeByFrame() }
                println("cut at zoom ${mid.zoom}")
            } finally {
                mainClock.autoAdvance = true
                SelectionCameraLog.trace = null
            }
            waitForIdle()
            val v = onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapViewStateKey]
            val plan = SelectionCameraLog.last!!
            val lon = ShippedMap.model.unitAnchor("lon")!!
            val u = v.mapToView(lon.x, lon.y)
            println("ended at zoom ${v.zoom}, unit $u, home ${plan.home}")
            assertTrue(v.zoom > 1.5f, "the camera froze at ${v.zoom}x")
            assertTrue(plan.home.contains(u), "unit $u out of its home ${plan.home}")
        } finally {
            scope.cancel()
        }
    }

    /**
     * The fan opens to the right of the unit, so St Petersburg (at the map's north-east) needs
     * the map to pan past its edge. The camera does that only while the unit is selected and
     * glides back into the map's bounds on deselection.
     */
    @Test
    fun theMapPansPastItsEdgeOnlyWhileAUnitIsSelected() = runAt(TestScreen.PHONE) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val game = GameStateHolder(GameRepository(ScenarioFakeEngine()), scope, { 0L }, settings = MemoryAppSettings(true))
            game.newGame(newGameConfig("England", "normal", seed = 1))
            waitUntil(timeoutMillis = 5_000) { game.state.value is GameUiState.Ready }
            val state = (game.state.value as GameUiState.Ready).game
            val model = ShippedMap.model
            val viewport = MapViewport(model.width, model.height)
            var request by mutableStateOf<CameraRequest?>(null)
            setContent {
                Box(Modifier.fillMaxSize().onSizeChanged { viewport.resize(it.width.toFloat(), it.height.toFloat()) }) {
                    SelectionCamera(model, state, viewport, request, instant = false)
                    // The HUD of mockup E: top bar, unit tile column on the right, description line.
                    Spacer(Modifier.align(Alignment.TopStart).size(400.dp, 32.dp).coversMap())
                    Spacer(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(92.dp).coversMap())
                    Spacer(Modifier.align(Alignment.BottomStart).size(400.dp, 32.dp).coversMap())
                }
            }
            waitForIdle()
            fun inBounds(): Boolean {
                val v = viewport.current()
                val s = v.fitScale * v.zoom
                return abs(MapViewport.clampOffset(v.offsetX, model.width * s, viewport.viewWidth) - v.offsetX) < 0.5f &&
                    abs(MapViewport.clampOffset(v.offsetY, model.height * s, viewport.viewHeight) - v.offsetY) < 0.5f
            }
            assertTrue(inBounds())
            request = CameraRequest("stp", listOf("stp", "mos", "fin", "lvn"))
            waitUntil(timeoutMillis = 2_000) { SelectionCameraLog.lastSource == "stp" }
            waitUntil(timeoutMillis = 5_000) { SelectionCameraLog.lastSource == "stp" && !viewport.moving && viewport.current() == SelectionCameraLog.last?.target }
            val plan = SelectionCameraLog.last!!
            // The fleet stands on the south coast: the camera frames its anchor.
            val fleet = state.units.first { it.province.startsWith("stp") }.province
            val u = model.unitAnchor(fleet)!!.let { viewport.current().mapToView(it.x, it.y) }
            println("stp: zoom ${viewport.zoom}, unit $u, home ${plan.home}, slack ${plan.slack}")
            assertTrue(plan.home.contains(u), "unit $u out of its home ${plan.home}")
            assertTrue(!inBounds(), "the map did not pan past its edge")
            assertEquals(plan.slack, viewport.slack)
            // Deselection: the map glides back into its bounds over several frames and the slack goes.
            val back = java.util.Collections.synchronizedList(mutableListOf<Pair<Long, io.github.ray.greatpowers.shared.map.MapViewState>>())
            SelectionCameraLog.trace = back
            request = null
            waitUntil(timeoutMillis = 5_000) { back.isNotEmpty() && !viewport.moving }
            SelectionCameraLog.trace = null
            println("back: ${back.size} frames, first ${back.first().second}, last ${back.last().second}")
            assertTrue(back.size >= 5, "jumped back in ${back.size} frames")
            assertTrue(inBounds(), "still past the edge: ${viewport.current()}")
            assertEquals(PanSlack.None, viewport.slack)
            request = CameraRequest("stp", listOf("stp", "mos", "fin", "lvn"))
            waitUntil(timeoutMillis = 5_000) { !viewport.moving && !inBounds() && viewport.current() == SelectionCameraLog.last?.target }
            // From past the edge to a unit inside the bounds: the map glides, it does not jump
            // back into the bounds on the first frame.
            val trace = java.util.Collections.synchronizedList(mutableListOf<Pair<Long, io.github.ray.greatpowers.shared.map.MapViewState>>())
            SelectionCameraLog.trace = trace
            val from = viewport.current()
            val starts = SelectionCameraLog.starts
            request = CameraRequest("mos", listOf("mos", "stp", "lvn", "war", "ukr", "sev"))
            waitUntil(timeoutMillis = 5_000) { SelectionCameraLog.starts > starts && trace.isNotEmpty() && !viewport.moving }
            SelectionCameraLog.trace = null
            val first = synchronized(trace) { trace.first().second }
            println("mos: from $from, first frame $first, ${trace.size} frames, slack ${viewport.slack}")
            assertTrue(abs(first.offsetY - from.offsetY) < 40f && abs(first.offsetX - from.offsetX) < 40f, "jumped: $from -> $first")
            assertEquals(SelectionCameraLog.last!!.slack, viewport.slack)
            request = null
            waitUntil(timeoutMillis = 5_000) { !viewport.moving && inBounds() }
            assertEquals(PanSlack.None, viewport.slack)
            println("deselected: ${viewport.current()}")
            // A finger stops the select move half-way: the player can still pan to the planned view.
            request = null
            waitUntil(timeoutMillis = 5_000) { !viewport.moving && inBounds() }
            mainClock.autoAdvance = false
            try {
                request = CameraRequest("stp", listOf("stp", "mos", "fin", "lvn"))
                repeat(5) { mainClock.advanceTimeByFrame() }
                runOnUiThread { viewport.touch() }
                repeat(3) { mainClock.advanceTimeByFrame() }
            } finally {
                mainClock.autoAdvance = true
            }
            waitForIdle()
            val planned = SelectionCameraLog.last!!.target!!
            runOnUiThread {
                viewport.gesture(Offset(500f, 300f), Offset(planned.offsetX - viewport.offsetX, planned.offsetY - viewport.offsetY), 1f)
                viewport.settle()
            }
            assertEquals(planned.offsetY, viewport.offsetY, 0.5f, "pan to the planned view clamped: ${viewport.current()}")
            request = null
            waitUntil(timeoutMillis = 5_000) { !viewport.moving && inBounds() }
            request = CameraRequest("stp", listOf("stp", "mos", "fin", "lvn"))
            waitUntil(timeoutMillis = 5_000) { !viewport.moving && !inBounds() && viewport.current() == SelectionCameraLog.last?.target }
            // A finger cuts the way back: no room is left past the edge once the player pans in.
            request = CameraRequest("stp", listOf("stp", "mos", "fin", "lvn"))
            waitUntil(timeoutMillis = 5_000) { SelectionCameraLog.lastSource == "stp" && !viewport.moving && !inBounds() }
            mainClock.autoAdvance = false
            try {
                request = null
                repeat(4) { mainClock.advanceTimeByFrame() }
                runOnUiThread {
                    viewport.touch()
                    viewport.gesture(Offset(500f, 300f), Offset(0f, 1f), 1f)
                }
                repeat(3) { mainClock.advanceTimeByFrame() }
                runOnUiThread { viewport.settle() }
            } finally {
                mainClock.autoAdvance = true
            }
            waitForIdle()
            runOnUiThread { viewport.gesture(Offset(500f, 300f), Offset(0f, -5000f), 1f); viewport.settle() }
            runOnUiThread { viewport.gesture(Offset(500f, 300f), Offset(0f, 5000f), 1f); viewport.settle() }
            assertTrue(inBounds(), "past the edge with nothing selected: ${viewport.current()}")
            assertEquals(PanSlack.None, viewport.slack)
            // A finger stops the camera before it plans for a unit that needs no room: the last
            // unit's room past the edge goes once the player pans.
            runOnUiThread { viewport.fitWhole(); viewport.settle() }
            request = CameraRequest("stp", listOf("stp", "mos", "fin", "lvn"))
            waitUntil(timeoutMillis = 5_000) { !viewport.moving && !inBounds() && viewport.current() == SelectionCameraLog.last?.target }
            mainClock.autoAdvance = false
            try {
                request = CameraRequest("mos", listOf("mos", "stp", "lvn", "war", "ukr", "sev"))
                mainClock.advanceTimeByFrame()
                runOnUiThread { viewport.touch() }
                repeat(4) { mainClock.advanceTimeByFrame() }
            } finally {
                mainClock.autoAdvance = true
            }
            waitForIdle()
            runOnUiThread { viewport.gesture(Offset(500f, 300f), Offset(0f, 5000f), 1f); viewport.settle() }
            runOnUiThread { viewport.gesture(Offset(500f, 300f), Offset(0f, -5000f), 1f); viewport.settle() }
            runOnUiThread { viewport.gesture(Offset(500f, 300f), Offset(0f, 5000f), 1f); viewport.settle() }
            assertTrue(inBounds(), "mos keeps stp's room past the edge: ${viewport.current()}, slack ${viewport.slack}")
            assertEquals(PanSlack.None, viewport.slack)
            assertEquals(PanSlack.None, viewport.selectionSlack)
            // Two requests for the new unit inside the wait: the second one drops the room too.
            runOnUiThread { viewport.fitWhole(); viewport.settle() }
            request = CameraRequest("stp", listOf("stp", "mos", "fin", "lvn"))
            waitUntil(timeoutMillis = 5_000) { !viewport.moving && !inBounds() && viewport.current() == SelectionCameraLog.last?.target }
            mainClock.autoAdvance = false
            try {
                request = CameraRequest("mos", listOf("mos", "stp", "lvn", "war", "ukr", "sev"))
                mainClock.advanceTimeByFrame()
                request = CameraRequest("mos", listOf("mos", "stp", "lvn"))
                mainClock.advanceTimeByFrame()
                runOnUiThread { viewport.touch() }
                repeat(4) { mainClock.advanceTimeByFrame() }
            } finally {
                mainClock.autoAdvance = true
            }
            waitForIdle()
            runOnUiThread { viewport.gesture(Offset(500f, 300f), Offset(0f, 5000f), 1f); viewport.settle() }
            runOnUiThread { viewport.gesture(Offset(500f, 300f), Offset(0f, -5000f), 1f); viewport.settle() }
            runOnUiThread { viewport.gesture(Offset(500f, 300f), Offset(0f, 5000f), 1f); viewport.settle() }
            assertTrue(inBounds(), "mos keeps stp's room after two requests: ${viewport.current()}, slack ${viewport.slack}")
            // stp, then mos and stp again inside the wait: stp keeps its own room.
            runOnUiThread { viewport.fitWhole(); viewport.settle() }
            request = CameraRequest("stp", listOf("stp", "mos", "fin", "lvn"))
            waitUntil(timeoutMillis = 5_000) { !viewport.moving && !inBounds() && viewport.current() == SelectionCameraLog.last?.target }
            val stpView = viewport.current()
            mainClock.autoAdvance = false
            try {
                request = CameraRequest("mos", listOf("mos", "stp", "lvn", "war", "ukr", "sev"))
                mainClock.advanceTimeByFrame()
                request = CameraRequest("stp", listOf("stp", "mos", "fin", "lvn"))
                mainClock.advanceTimeByFrame()
                runOnUiThread { viewport.touch() }
                repeat(4) { mainClock.advanceTimeByFrame() }
            } finally {
                mainClock.autoAdvance = true
            }
            waitForIdle()
            runOnUiThread { viewport.gesture(Offset(500f, 300f), Offset(0f, -5000f), 1f); viewport.settle() }
            runOnUiThread {
                viewport.gesture(Offset(500f, 300f), Offset(stpView.offsetX - viewport.offsetX, stpView.offsetY - viewport.offsetY), 1f)
                viewport.settle()
            }
            assertEquals(stpView.offsetY, viewport.offsetY, 0.5f, "stp lost its own room: ${viewport.current()}")
        } finally {
            scope.cancel()
        }
    }

    /**
     * On the game map's table the player may zoom out to 0.9x, but the camera's own floor stays
     * fit-screen (1.0x): a framing set wider than the map area never makes it zoom out to show
     * the table.
     */
    @Test
    fun onATableTheCameraNeverZoomsOutPastFitScreen() = runAt(TestScreen.PHONE) {
        tableCamera { viewport, ask ->
            assertEquals(MapViewport.TABLE_MIN_ZOOM, viewport.zoom)
            assertEquals(MapViewport.TABLE_MIN_ZOOM, viewport.userZoom)
            SelectionCameraLog.last = null
            SelectionCameraLog.lastSource = null
            // London with targets in every corner of the map: the set needs less than fit-screen.
            ask(CameraRequest("lon", listOf("lon", "stp", "smy", "tun", "por")))
            waitUntil(timeoutMillis = 5_000) { SelectionCameraLog.lastSource == "lon" && !viewport.moving }
            waitForIdle()
            val plan = SelectionCameraLog.last!!
            println("lon on a table: zFit ${plan.zFit}, zWant ${plan.zWant}, target ${plan.target}, now ${viewport.current()}")
            assertTrue(plan.zFit < MapViewport.MIN_ZOOM, "the set fits at ${plan.zFit}x: no test of the floor")
            assertTrue(plan.zWant >= MapViewport.MIN_ZOOM, "planned zWant ${plan.zWant}x below fit-screen")
            plan.target?.let { assertTrue(it.zoom >= MapViewport.MIN_ZOOM, "planned zoom ${it.zoom}x below fit-screen") }
            assertTrue(viewport.zoom >= MapViewport.MIN_ZOOM, "the camera settled at ${viewport.zoom}x")
        }
    }

    @Test
    fun activeSelectionReframesAtNewSizeButDoesNotTakeCameraBackAfterFit() = runAt(TestScreen.PHONE) {
        val hud = HudRects()
        val london = checkNotNull(ShippedMap.model.unitAnchor("lon"))
        tableCamera(hud = hud) { viewport, ask ->
            val starts = SelectionCameraLog.starts
            mainClock.autoAdvance = false
            try {
                ask(CameraRequest("lon", listOf("lon", "eng", "nth", "wal", "yor")))
                repeat(8) { mainClock.advanceTimeByFrame() }
                assertTrue(viewport.moving, "the initial selection should still be moving")
                assertEquals(starts + 1, SelectionCameraLog.starts)
                val landscape = checkNotNull(SelectionCameraLog.last)

                val width = viewport.viewWidth
                val height = viewport.viewHeight
                val header = Rect(0f, 0f, height, width * 0.55f)
                runOnUiThread {
                    viewport.resize(height, width)
                    hud.rects[PORTRAIT_HEADER_RECT] = header
                    assertTrue(header.contains(viewport.current().mapToView(london.x, london.y)), "London should start behind the portrait panel")
                }
                repeat(8) { mainClock.advanceTimeByFrame() }
                assertEquals(starts + 2, SelectionCameraLog.starts, "a covering portrait panel must start a replacement glide")
                val portrait = checkNotNull(SelectionCameraLog.last)
                val aim = checkNotNull(viewport.aim)
                assertTrue(portrait !== landscape, "the source selection needs a new portrait plan")
                assertTrue(portrait.free.top >= header.bottom, "the portrait plan should leave room for the panel")
                assertEquals(viewport.fitScale, aim.fitScale)
                assertTrue(portrait.free.contains(aim.mapToView(london.x, london.y)), "the new target should uncover London")

                runOnUiThread {
                    viewport.fitWhole()
                    viewport.resize(width, height)
                    hud.rects.remove(PORTRAIT_HEADER_RECT)
                }
                repeat(40) { mainClock.advanceTimeByFrame() }
                assertEquals(starts + 2, SelectionCameraLog.starts, "resize should respect the manual fit")
                assertEquals(viewport.minZoom, viewport.zoom)
                assertTrue(!viewport.moving)
            } finally {
                mainClock.autoAdvance = true
            }
        }
    }

    @Test
    fun activeSelectionKeepsTheReprojectedViewWhenTheNewPortraitAreaIsClear() = runAt(TestScreen.PHONE) {
        tableCamera { viewport, ask ->
            val starts = SelectionCameraLog.starts
            val nodes = listOf("lon", "eng", "nth", "wal", "yor")
            mainClock.autoAdvance = false
            try {
                ask(CameraRequest("lon", nodes))
                repeat(8) { mainClock.advanceTimeByFrame() }
                assertTrue(viewport.moving, "the initial selection should still be moving")
                assertEquals(starts + 1, SelectionCameraLog.starts)
                val landscape = checkNotNull(SelectionCameraLog.last)
                val projected = runOnUiThread {
                    viewport.resize(viewport.viewHeight, viewport.viewWidth)
                    viewport.current()
                }
                repeat(40) { mainClock.advanceTimeByFrame() }
                val portrait = checkNotNull(SelectionCameraLog.last)
                assertTrue(portrait !== landscape, "the source selection needs a new portrait plan")
                assertTrue(landscape.free.width > landscape.free.height && portrait.free.width < portrait.free.height)
                assertEquals(null, portrait.target, "the new plan should keep a view which already fits")
                assertEquals(starts + 1, SelectionCameraLog.starts, "the valid view should not be animated again")
                assertEquals(projected, viewport.current())
                for (node in nodes) {
                    val point = checkNotNull(ShippedMap.model.unitAnchor(node))
                    assertTrue(portrait.free.contains(projected.mapToView(point.x, point.y)), "$node left the free area")
                }
            } finally {
                mainClock.autoAdvance = true
            }
        }
    }

    /** «Show the whole map» while the camera moves ends the move: the map stays at 0.9x, centred. */
    @Test
    fun showTheWholeMapDuringACameraMoveWins() = runAt(TestScreen.PHONE) {
        tableCamera { viewport, ask ->
            val starts = SelectionCameraLog.starts
            val trace = java.util.Collections.synchronizedList(mutableListOf<Pair<Long, io.github.ray.greatpowers.shared.map.MapViewState>>())
            SelectionCameraLog.trace = trace
            mainClock.autoAdvance = false
            try {
                ask(CameraRequest("lon", listOf("lon", "eng", "nth", "wal", "yor")))
                repeat(8) { mainClock.advanceTimeByFrame() }
                assertTrue(SelectionCameraLog.starts > starts && trace.isNotEmpty(), "the camera did not start")
                assertTrue(viewport.moving, "the move ended before the fit")
                runOnUiThread { viewport.fitWhole() }
                repeat(40) { mainClock.advanceTimeByFrame() }
            } finally {
                mainClock.autoAdvance = true
                SelectionCameraLog.trace = null
            }
            waitForIdle()
            val v = viewport.current()
            println("fit during the move: $v after ${trace.size} camera frames")
            assertEquals(MapViewport.TABLE_MIN_ZOOM, v.zoom, 0.001f)
            assertEquals((viewport.viewWidth - viewport.fitWidth * v.zoom) / 2f, v.offsetX, 2f, "not centred across")
            assertEquals((viewport.viewHeight - viewport.fitHeight * v.zoom) / 2f, v.offsetY, 2f, "not centred down")
            assertTrue(!viewport.moving, "still moving")
        }
    }

    /**
     * From the default view (no table in sight) the camera shows no table of its own, neither by
     * zooming out until the map no longer covers the view nor by panning past a map edge: for a
     * unit at each edge of the classical map, no frame of the move and not the end view shows
     * more table than the start view.
     */
    @Test
    fun fromTheDefaultViewTheCameraShowsNoTable() = cameraShowsNoMoreTable(farthest = false)

    /** From the farthest zoom (0.9x) no frame of the move shows more table past a side than the start view did there. */
    @Test
    fun fromTheFarthestZoomTheCameraShowsNoMoreTableOnASide() = cameraShowsNoMoreTable(farthest = true)

    /**
     * Between 0.9x and 1.0x the map is narrower than the view, and a drag to a corner pulls it
     * off centre: the first frame of the move must not snap it back to the centre, which would
     * show table on the side the player pulled the map to.
     */
    @Test
    fun fromAMapDraggedToACornerAt095xTheCameraShowsNoMoreTableOnASide() = cameraShowsNoMoreTable(farthest = true) { viewport ->
        val c = Offset(viewport.viewWidth / 2f, viewport.viewHeight / 2f)
        viewport.gesture(c, Offset.Zero, 0.95f / viewport.zoom)
        viewport.gesture(c, Offset(5_000f, 5_000f), 1f)
        viewport.settle()
    }

    private fun cameraShowsNoMoreTable(farthest: Boolean, prepare: (MapViewport) -> Unit = {}) = runAt(TestScreen.PHONE) {
        val cases = listOf(
            "edi" to listOf("edi", "cly", "lvp", "yor", "nth", "nwg"),
            "stp" to listOf("stp", "bot", "fin", "lvn"),
            "nap" to listOf("nap", "rom", "apu", "tys", "ion"),
            "smy" to listOf("smy", "con", "ank", "arm", "syr", "eas", "aeg"),
        )
        val failures = mutableListOf<String>()
        for ((unit, set) in cases) {
            tableCamera(focus = if (farthest) null else ShippedMap.model.unitAnchor(unit)) { viewport, ask ->
                runOnIdle { prepare(viewport) }
                waitForIdle()
                fun sides(v: MapViewState): List<Float> {
                    val s = v.fitScale * v.zoom
                    return listOf(v.offsetX, v.offsetY, viewport.viewWidth - (v.offsetX + viewport.mapWidth * s), viewport.viewHeight - (v.offsetY + viewport.mapHeight * s)).map { maxOf(0f, it) }
                }
                val start = viewport.current()
                val trace = java.util.Collections.synchronizedList(mutableListOf<Pair<Long, MapViewState>>())
                SelectionCameraLog.trace = trace
                SelectionCameraLog.lastSource = null
                ask(CameraRequest(unit, set))
                waitUntil(timeoutMillis = 5_000) { SelectionCameraLog.lastSource == unit && !viewport.moving }
                waitForIdle()
                SelectionCameraLog.trace = null
                val end = viewport.current()
                val first = sides(start)
                fun extra(v: MapViewState) = sides(v).zip(first).maxOf { (a, b) -> a - b }
                val worst = maxOf(synchronized(trace) { trace.maxOfOrNull { extra(it.second) } } ?: 0f, extra(end))
                println("$unit from ${if (farthest) "0.9x" else "the default view"}: $start -> $end, ${trace.size} frames, table start $first, most past a side $worst px")
                if (worst > 1f) failures += "$unit: the camera showed $worst px more table on a side than the start view $first"
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test
    fun choosingMoveWithoutAPromptOverTheTargetKeepsThePlayersPan() = runAt(TestScreen.SMALL) {
        var picking by mutableStateOf(false)
        val target = requireNotNull(ShippedMap.model.unitAnchor("mos"))
        tableCamera(targetNodes = { if (picking) setOf("mos") else emptySet() }) { viewport, ask ->
            ask(CameraRequest("war", listOf("war", "mos")))
            waitForIdle()
            runOnUiThread {
                viewport.touch()
                viewport.gesture(Offset.Zero, Offset(3000f, 0f), 2.5f / viewport.zoom)
                viewport.settle()
            }
            waitForIdle()
            val chosen = viewport.current()
            assertTrue(chosen.mapToView(target.x, target.y).x > viewport.viewWidth)
            picking = true
            waitForIdle()
            assertEquals(chosen, viewport.current())
        }
    }

    /**
     * A classical game and a bare [SelectionCamera] over a map viewport on a table, opened at 0.9x,
     * or with a [focus] at the default view around it.
     */
    private fun androidx.compose.ui.test.ComposeUiTest.tableCamera(
        focus: Offset? = null,
        targetNodes: () -> Set<String> = { emptySet() },
        hud: HudRects? = null,
        block: androidx.compose.ui.test.ComposeUiTest.(MapViewport, (CameraRequest?) -> Unit) -> Unit,
    ) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val game = GameStateHolder(GameRepository(ScenarioFakeEngine()), scope, { 0L }, settings = MemoryAppSettings(true))
            game.newGame(newGameConfig("England", "normal", seed = 1))
            waitUntil(timeoutMillis = 5_000) { game.state.value is GameUiState.Ready }
            val state = (game.state.value as GameUiState.Ready).game
            val model = ShippedMap.model
            val viewport = MapViewport(model.width, model.height, focus = focus, table = true)
            var request by mutableStateOf<CameraRequest?>(null)
            setContent {
                Box(Modifier.fillMaxSize().onSizeChanged { viewport.resize(it.width.toFloat(), it.height.toFloat()) }) {
                    CompositionLocalProvider(LocalHudRects provides hud) {
                        SelectionCamera(model, state, viewport, request, instant = false, targetNodes = targetNodes())
                    }
                }
            }
            waitForIdle()
            block(viewport) { request = it }
        } finally {
            scope.cancel()
        }
    }
}
