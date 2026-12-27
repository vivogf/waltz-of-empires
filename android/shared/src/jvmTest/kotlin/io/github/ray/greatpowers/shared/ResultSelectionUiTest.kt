package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.engine.CoreEngine
import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.map.AmBotGame
import io.github.ray.greatpowers.shared.map.BusyF1904
import io.github.ray.greatpowers.shared.map.F1901
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapModel
import io.github.ray.greatpowers.shared.map.MapResultFocusKey
import io.github.ray.greatpowers.shared.map.MapResultsKey
import io.github.ray.greatpowers.shared.map.MapViewState
import io.github.ray.greatpowers.shared.map.MapViewport
import io.github.ray.greatpowers.shared.map.MapViewStateKey
import io.github.ray.greatpowers.shared.map.PieceSizes
import io.github.ray.greatpowers.shared.map.RESULT_LINE_WIDTH
import io.github.ray.greatpowers.shared.map.ResultsLayer
import io.github.ray.greatpowers.shared.map.ShippedMap
import io.github.ray.greatpowers.shared.map.RESULT_TAP_REACH
import io.github.ray.greatpowers.shared.map.pickResult
import io.github.ray.greatpowers.shared.map.plannedDestroyed
import io.github.ray.greatpowers.shared.map.plannedResults
import io.github.ray.greatpowers.shared.map.tokenContentPx
import io.github.ray.greatpowers.shared.testing.FakeCoreEngine
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.model.NewGameConfig
import io.github.ray.greatpowers.shared.model.ReplayDto
import io.github.ray.greatpowers.shared.ui.AppMapCovers
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.ResultsFilter
import io.github.ray.greatpowers.shared.ui.ResultsView
import io.github.ray.greatpowers.shared.ui.SelectionCameraLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import io.github.ray.greatpowers.shared.map.PieceReach
import io.github.ray.greatpowers.shared.map.pieceBox
import io.github.ray.greatpowers.shared.orders.baseOf
import kotlin.math.pow
import io.github.ray.greatpowers.shared.map.PILLS_APART
import io.github.ray.greatpowers.shared.map.ResultFocus
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Picking an order in the turn results on the Game screen (android.md §3), on the busy Fall 1904
 * resolved by the core and opened from the game's history: a tap on a line or a token picks it,
 * outlines its target and dims the other lines; the panel names it in full with its result and
 * the report's notes; a second tap drops it; ‹ › step through the orders and the camera frames
 * each without zooming past 2.5×; «До хода» keeps the camera and the pick. Phone screen.
 */
@OptIn(ExperimentalTestApi::class)
class ResultSelectionUiTest {
    private val model = ShippedMap.model

    /** The settled view of order entry before the last [open] opened the history: the default view. */
    private var entryView: MapViewState? = null

    /** The game a test opens: its map, its player, its new-game config (null: the default) and an engine serving a history turn. */
    private class TestGame(val model: MapModel, val player: String, val config: NewGameConfig?, val engine: (replay: String?) -> CoreEngine)

    /** The classical game from 1901, England the player. */
    private val classic = TestGame(model, "England", null) { replay ->
        val base = FakeCoreEngine()
        object : CoreEngine by base {
            override suspend fun replay(gameId: String, turn: Int): String = replay ?: base.replay(gameId, turn)
        }
    }

    /** The Ancient Mediterranean bot game ([AmBotGame]), Rome the player. */
    private val ancient = TestGame(AmBotGame.model, AmBotGame.PLAYER, AmBotGame.config, AmBotGame::engine)

    /**
     * Opens a new [on] game and its history, whose only turn is [replay] ([BusyF1904] by default);
     * with null, only the game, in order entry. Keeps the opening view in [entryView].
     */
    private fun ComposeUiTest.open(scope: CoroutineScope, replay: String? = BusyF1904.replayJson, on: TestGame = classic): GameStateHolder {
        val game = GameStateHolder(GameRepository(on.engine(replay)), scope, settings = MemoryAppSettings(false)).apply { pickGuardMs = 0 }
        if (on.config == null) game.newGame() else game.newGame(on.config)
        setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        waitUntil(timeoutMillis = 10_000) { game.orders.value.entry != null }
        entryView = settled()
        if (replay == null) return game
        game.openHistory()
        waitUntil(timeoutMillis = 10_000) { game.resultsView.value != null }
        waitForIdle()
        return game
    }

    @Test
    fun theOrderListChoosesARowAndKeepsAnExistingPick() = runAt(TestScreen.SHORT, "ru", 2f) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val game = open(scope)
            val index = assertNotNull(game.resultsView.value).marks.indexOfLast { it.order[1] == "Support" }
            assertTrue(index > 0)
            val listButton = onNodeWithTag("btn:results-orders")
            fun selectRow() {
                listButton.assertIsDisplayed().performTouchInput { click() }
                onNodeWithTag("results-order-list").performScrollToIndex(index)
                onNodeWithTag("results-order-choice:$index").assertIsDisplayed().performClick()
                waitUntil(timeoutMillis = 10_000) {
                    game.resultsView.value?.let { it.selected == index && !it.before } == true
                }
                onNodeWithTag("results-order-picker").assertDoesNotExist()
            }

            selectRow()
            assertEquals(index, mapConfig[MapResultFocusKey].first())
            runOnIdle { game.toggleResultsBefore() }
            assertTrue(assertNotNull(game.resultsView.value).before)
            selectRow()
            assertFalse(assertNotNull(game.resultsView.value).before)
            assertEquals(index, game.resultsView.value?.selected)

            listButton.performClick()
            onNodeWithTag("btn:results-orders-close").performClick()
            onNodeWithTag("results-order-picker").assertDoesNotExist()
            assertEquals(index, game.resultsView.value?.selected)
        } finally {
            scope.cancel()
        }
    }

    /** Which strips of table past the map's edges [v] shows on [screen], in px; empty when none. */
    private fun tableShown(v: MapViewState, screen: TestScreen = TestScreen.PHONE, model: MapModel = this.model): String {
        val k = v.fitScale * v.zoom
        val strips = listOf(
            "W" to v.offsetX, "N" to v.offsetY,
            "E" to screen.size.width - (v.offsetX + model.width * k), "S" to screen.size.height - (v.offsetY + model.height * k),
        )
        return strips.filter { it.second > 0.5f }.joinToString(",") { "${it.first}${it.second.toInt()}" }
    }

    private val ComposeUiTest.mapConfig get() = onNodeWithTag(MAP_TAG).fetchSemanticsNode().config

    /** The map's settled transform once the camera stands still. */
    private fun ComposeUiTest.settled(): MapViewState {
        var last: MapViewState? = null
        waitUntil(timeoutMillis = 10_000) {
            waitForIdle()
            val now = mapConfig.getOrNull(MapViewStateKey)
            (now != null && now == last).also { last = now }
        }
        return last!!
    }

    private fun ComposeUiTest.text(tag: String): String =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString(" ").orEmpty()

    private fun ResultsView.index(vararg order: String): Int = marks.indexOfFirst { it.order == order.toList() }.also { assertTrue(it >= 0, "${order.toList()} not in ${marks.map { m -> m.order }}") }

    /** The screen point at [share] of the drawn line of order [index], at transform [v]. */
    private fun lineAt(view: ResultsView, index: Int, v: MapViewState, share: Float): Offset {
        val layer = ResultsLayer(view.after.units, view.retreating, view.centresBefore, view.marks, view.centreChanges, view.retreatStarts, view.destroyed)
        val density = TestScreen.PHONE.density.density
        val shape = plannedResults(model, layer, v.fitScale, v.zoom, PieceSizes.TOKEN_DP * density, RESULT_LINE_WIDTH.value * density, "England").single { it.index == index }
        val pts = shape.points
        val total = pts.zipWithNext { a, b -> (b - a).getDistance() }.sum()
        var left = total * share
        for ((a, b) in pts.zipWithNext()) {
            val l = (b - a).getDistance()
            if (l >= left && l > 0f) return Offset(v.offsetX, v.offsetY) + (a + (b - a) * (left / l)) * v.zoom
            left -= l
        }
        return Offset(v.offsetX, v.offsetY) + pts.last() * v.zoom
    }

    /** A screen point right of the panel where no line or token is within a finger's reach. */
    private fun emptyAt(view: ResultsView, v: MapViewState): Offset {
        val layer = ResultsLayer(view.after.units, view.retreating, view.centresBefore, view.marks, view.centreChanges, view.retreatStarts, view.destroyed)
        val density = TestScreen.PHONE.density.density
        val tokenPx = PieceSizes.TOKEN_DP * density
        val widthPx = RESULT_LINE_WIDTH.value * density
        val shapes = plannedResults(model, layer, v.fitScale, v.zoom, tokenPx, widthPx, "England")
        val destroyed = plannedDestroyed(model, layer, v.fitScale, v.zoom, tokenPx, widthPx, "England")
        for (y in 120..380 step 20) for (x in 800..1560 step 20) {
            val at = Offset(x.toFloat(), y.toFloat())
            val content = (at - Offset(v.offsetX, v.offsetY)) / v.zoom
            val reach = RESULT_TAP_REACH.value * density / v.zoom
            if (pickResult(model, layer, shapes, destroyed, content, v.fitScale, tokenContentPx(tokenPx, v.zoom), reach) == null) return at
        }
        error("no empty point")
    }

    private fun ComposeUiTest.tapMap(at: Offset) {
        onNodeWithTag(MAP_TAG).performTouchInput { click(at) }
        waitForIdle()
    }

    @Test
    fun aTapPicksAnOrderAndASecondTapDropsIt() = runAt(TestScreen.PHONE) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = open(scope)
        val v0 = game.resultsView.value!!
        val tri = v0.index("tri", "Support", "tyr", "ven")
        val tyr = v0.index("tyr", "Move", "ven")
        // Picked from the panel first, so the camera frames Venice.
        repeat(tri + 1) { onNodeWithTag("btn:order-next").performClick() }
        waitForIdle()
        assertEquals(tri, game.resultsView.value!!.selected)
        assertEquals(listOf(tri, tyr), mapConfig[MapResultFocusKey].let { listOf(it[0]) + it.drop(1).sorted() })
        assertEquals(true, onNodeWithTag("province:ven", useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected), "Venice is outlined")
        assertTrue("Venice" in text("order-title") && "Trieste" in text("order-title"), text("order-title"))
        // Both ends are named on the map too, so they read before the map's names appear.
        onNodeWithTag("result-name:ven", useUnmergedTree = true).assertExists()
        onNodeWithTag("result-name:tri", useUnmergedTree = true).assertExists()
        val view = settled()
        // A tap on Tyrolia's line, near its start (away from where Trieste's support joins it), picks the move.
        tapMap(lineAt(game.resultsView.value!!, tyr, view, 0.3f))
        assertEquals(tyr, game.resultsView.value!!.selected)
        assertEquals(listOf(tyr, tri), mapConfig[MapResultFocusKey])
        // A second tap on it drops the pick; the map stays where it was.
        val now = settled()
        tapMap(lineAt(game.resultsView.value!!, tyr, now, 0.3f))
        assertNull(game.resultsView.value!!.selected)
        assertNull(mapConfig.getOrNull(MapResultFocusKey))
        assertEquals(now, settled())
        // A tap on Trieste's token picks the order of the army there, as does its node for a screen reader.
        val t = model.unitAnchor("tri")!!
        tapMap(now.mapToView(t.x, t.y))
        assertEquals(tri, game.resultsView.value!!.selected)
        onNodeWithTag("province:tri", useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        assertNull(game.resultsView.value!!.selected, "the node of the picked unit drops the pick")
        onNodeWithTag("province:tri", useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        assertEquals(tri, game.resultsView.value!!.selected)
        // A tap away from every line and token picks nothing and drops the pick.
        tapMap(emptyAt(game.resultsView.value!!, settled()))
        assertNull(game.resultsView.value!!.selected)
        scope.cancel()
    }

    @Test
    fun pickingAnOrderFromTheMapReplacesTheLegend() = runAt(TestScreen.SMALL) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val game = open(scope)
            onNodeWithTag("btn:results-legend").performClick()
            onNodeWithTag("results-legend").assertExists()
            onNodeWithTag("province:tyr", useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
            waitForIdle()
            assertEquals(game.resultsView.value!!.index("tyr", "Move", "ven"), game.resultsView.value!!.selected)
            onNodeWithTag("results-legend").assertDoesNotExist()
            assertTrue("Tyrolia" in text("order-title"), text("order-title"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun stepsWrapAndTheCameraNeverZoomsPastTwoAndAHalf() = runAt(TestScreen.PHONE) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = open(scope)
        val n = game.resultsView.value!!.marks.size
        onNodeWithTag("btn:order-prev").performClick()
        waitForIdle()
        assertEquals(n - 1, game.resultsView.value!!.selected, "‹ from no pick goes to the last order")
        onNodeWithTag("btn:order-next").performClick()
        waitForIdle()
        assertEquals(0, game.resultsView.value!!.selected, "› wraps to the first")
        // Every pick is framed at most 2.5×, Venice's tight orders too.
        val starts = SelectionCameraLog.starts
        for (i in 0 until n) {
            if (i > 0) onNodeWithTag("btn:order-next").performClick()
            val view = settled()
            // The number of android.md §3, not the constant against itself.
            assertTrue(view.zoom <= 2.5f + 1e-3f, "order $i framed at ${view.zoom}")
            SelectionCameraLog.last?.let { assertTrue(it.zoom <= 2.5f + 1e-3f, "order $i planned at ${it.zoom}") }
        }
        assertTrue(SelectionCameraLog.starts > starts, "the camera never moved")
        scope.cancel()
    }

    @Test
    fun beforeTheTurnKeepsTheCameraAndThePick() = runAt(TestScreen.PHONE) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = open(scope)
        val v0 = game.resultsView.value!!
        val tyr = v0.index("tyr", "Move", "ven")
        repeat(tyr + 1) { onNodeWithTag("btn:order-next").performClick() }
        val view = settled()
        val drawn = mapConfig[MapResultsKey]
        assertTrue(drawn.isNotEmpty())
        onNodeWithTag("btn:results-before").performClick()
        assertEquals(view, settled(), "«До хода» moved the map")
        assertEquals(emptyList(), mapConfig[MapResultsKey], "the board before the turn draws no results")
        assertEquals(tyr, mapConfig[MapResultFocusKey][0], "the pick stays outlined")
        // The target's outline and both names stay, to compare the board before with the pick.
        assertEquals(true, onNodeWithTag("province:ven", useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected))
        onNodeWithTag("result-name:ven", useUnmergedTree = true).assertExists()
        onNodeWithTag("result-name:tyr", useUnmergedTree = true).assertExists()
        assertEquals(true, onNodeWithTag("btn:results-before").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected))
        // The army of Tyrolia stands where it started; a tap there does not pick under «До хода».
        val t = model.unitAnchor("tyr")!!
        tapMap(view.mapToView(t.x, t.y))
        assertEquals(tyr, game.resultsView.value!!.selected)
        onNodeWithTag("btn:results-before").performClick()
        assertEquals(view, settled(), "back to the results moved the map")
        assertEquals(drawn, mapConfig[MapResultsKey])
        assertEquals(tyr, mapConfig[MapResultFocusKey][0], "the pick is back")
        assertTrue("Venice" in text("order-title"), text("order-title"))
        scope.cancel()
    }

    @Test
    fun aScreenReaderReachesTheStepsAndHearsEachPick() = runAt(TestScreen.PHONE, "ru") {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = open(scope)
        for (tag in listOf("btn:order-prev", "btn:order-next", "btn:results-before")) {
            val c = onNodeWithTag(tag).fetchSemanticsNode().config
            assertEquals(Role.Button, c.getOrNull(SemanticsProperties.Role), tag)
            assertNotNull(c.getOrNull(SemanticsActions.OnClick), tag)
        }
        assertEquals("Предыдущий приказ", onNodeWithTag("btn:order-prev").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single())
        assertEquals("Следующий приказ", onNodeWithTag("btn:order-next").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single())
        val text = onNodeWithTag("order-text").fetchSemanticsNode().config
        assertEquals(LiveRegionMode.Polite, text.getOrNull(SemanticsProperties.LiveRegion))
        // The picked order reads in full names, with its result and the report's numbers.
        val tyr = game.resultsView.value!!.index("tyr", "Move", "ven")
        onNodeWithTag("btn:order-next").performSemanticsAction(SemanticsActions.OnClick)
        repeat(tyr) { onNodeWithTag("btn:order-next").performSemanticsAction(SemanticsActions.OnClick) }
        waitForIdle()
        val said = onNodeWithTag("order-text").fetchSemanticsNode().config[SemanticsProperties.Text].joinToString(" ")
        assertTrue("Тироль" in said && "Венеция" in said && "отскок" in said, said)
        assertTrue("сила 2" in said && "Венеция 2 : 2" in said, said)
        scope.cancel()
    }

    /** What hides the map on screen: the panels and cards over it and the HUD buttons, in root pixels. */
    private fun ComposeUiTest.covers(): List<Rect> =
        AppMapCovers.rects.toList() + listOf("btn:menu", "phase-pill").flatMap { tag ->
            onAllNodesWithTag(tag).fetchSemanticsNodes().map { it.boundsInRoot }
        }

    /**
     * Steps through every pick on [screen]: both ends on screen and off the panels; the name pills
     * off the panels, apart, and off the linked lines and the pick's own head and cross; the zoom
     * never below the default view's; the overview at the default view's zoom.
     */
    private fun sweep(locale: String, font: Float, replay: String, screen: TestScreen = TestScreen.PHONE, on: TestGame = classic) = runAt(screen, locale, font) {
        val model = on.model
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = open(scope, replay, on)
        val overview = settled()
        val floor = entryView!!.zoom
        val w = screen.size.width
        val h = screen.size.height
        val n = game.resultsView.value!!.marks.size
        val hidden = ArrayList<String>()
        println("ZOOM $screen $locale $font overview ${overview.zoom} default $floor")
        if (abs(overview.zoom - floor) > 0.01f) hidden += "the overview at ${overview.zoom}×, the default view at $floor×"
        for (i in 0 until n) {
            onNodeWithTag("btn:order-next").performClick()
            val view = settled()
            val v = game.resultsView.value!!
            val f = assertNotNull(v.selection)
            println("ZOOM $screen $locale $font ${v.marks[i].order} ${view.zoom}")
            if (view.zoom < floor - 0.01f) hidden += "${v.marks[i].order}: framed at ${view.zoom}×, below the default $floor× (${tableShown(view, screen, model)})"
            val covers = covers()
            for (node in listOf(f.start, f.target).distinct()) {
                val province = node.substringBefore('/')
                val a = model.unitAnchor(node) ?: model.unitAnchor(province) ?: continue
                val at = view.mapToView(a.x, a.y)
                val off = at.x !in 0f..w || at.y !in 0f..h
                val under = covers.filter { it.contains(at) }
                if (off || under.isNotEmpty()) hidden += "${v.marks[i].order}: $node at $at ${if (off) "off screen" else "under $under"}"
                val pill = onNodeWithTag("result-name:$province", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                val over = covers.filter { it.overlaps(pill) }
                if (over.isNotEmpty()) hidden += "${v.marks[i].order}: the name of $node at $pill under $over"
            }
            pillsApart(f)?.let { hidden += "${v.marks[i].order}: $it" }
            hidden += pillsOffTheirLines(v, f, view, screen, on)
        }
        println("SWEEP $screen $locale $font: ${hidden.size} problems in $n picks")
        assertTrue(hidden.isEmpty(), "${hidden.size} problems in $n picks:\n${hidden.joinToString("\n")}")
        scope.cancel()
    }

    /**
     * What lies under the name pills of [f] in [view] on [screen]: a line of a linked order, or the
     * picked order's own head or cross. Empty when the pills keep off them.
     */
    private fun ComposeUiTest.pillsOffTheirLines(v: ResultsView, f: ResultFocus, view: MapViewState, screen: TestScreen, on: TestGame): List<String> {
        val layer = ResultsLayer(v.after.units, v.retreating, v.centresBefore, v.marks, v.centreChanges, v.retreatStarts, v.destroyed)
        val density = screen.density.density
        val w = RESULT_LINE_WIDTH.value * density
        val shapes = plannedResults(on.model, layer, view.fitScale, view.zoom, PieceSizes.TOKEN_DP * density, w, on.player)
        fun at(p: Offset) = Offset(view.offsetX, view.offsetY) + p * view.zoom
        val own = shapes.firstOrNull { it.index == f.selected }
        val order = v.marks[f.selected].order
        val out = ArrayList<String>()
        for (end in listOf(f.start, f.target).map { it.substringBefore('/') }.distinct()) {
            val pill = onNodeWithTag("result-name:$end", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            for (s in shapes.filter { it.index in f.linked }) {
                val pts = s.points.map(::at)
                val onLine = pts.zipWithNext().any { (a, b) ->
                    val n = (b - a).getDistance().toInt().coerceAtLeast(1)
                    (0..n).any { k -> pill.contains(a + (b - a) * (k.toFloat() / n)) }
                }
                val line = v.marks[s.index].order.toString()
                if (onLine) out += "$order: the $end pill $pill on the line of $line"
            }
            own?.head?.let { h ->
                // The head's triangle: its tip, and its base [length] back, 0.6 length to each side.
                val back = h.tip - h.direction * h.length
                val n = Offset(-h.direction.y, h.direction.x) * (h.length * 0.6f)
                val corners = listOf(h.tip, back + n, back - n).map(::at)
                val inside = (0..12).any { i -> (0..12 - i).any { j -> pill.contains(corners[0] + (corners[1] - corners[0]) * (i / 12f) + (corners[2] - corners[0]) * (j / 12f)) } }
                if (inside) out += "$order: the $end pill $pill on its own head"
            }
            own?.cross?.let { c ->
                val box = Rect(at(c), 3.15f * w * own.crossSize)
                if (pill.overlaps(box)) out += "$order: the $end pill $pill on its own cross $box"
            }
        }
        return out
    }

    /** Null when the two name pills of [f] lie at least [PILLS_APART] apart, else what is wrong. */
    private fun ComposeUiTest.pillsApart(f: ResultFocus): String? {
        val ends = listOf(f.start, f.target).map { it.substringBefore('/') }.distinct()
        if (ends.size < 2) return null
        val (a, b) = ends.map { onNodeWithTag("result-name:$it", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot }
        val gap = PILLS_APART * TestScreen.PHONE.density.density
        return if (a.inflate(gap).overlaps(b)) "the pills $a and $b lie closer than $gap px" else null
    }

    @Test
    fun everyPickKeepsItsEndsInSightInEnglish() = sweep("en", 1f, BusyF1904.replayJson)

    @Test
    fun everyPickKeepsItsEndsInSightInRussianAtLargeText() = sweep("ru", 1.3f, BusyF1904.replayJson)

    @Test
    fun everyPickOfTheConvoyTurnKeepsItsEndsInSight() = sweep("ru", 1.3f, F1901.replayJson)

    @Test
    fun everyPickKeepsItsEndsInSightOnASmallPhone() = sweep("en", 1f, BusyF1904.replayJson, TestScreen.SMALL)

    @Test
    fun everyPickKeepsItsEndsInSightOnASmallPhoneInRussianAtLargeText() = sweep("ru", 1.3f, BusyF1904.replayJson, TestScreen.SMALL)

    @Test
    fun everyPickKeepsItsEndsInSightOnAShortPhoneInRussianAtLargeText() = sweep("ru", 1.3f, BusyF1904.replayJson, TestScreen.SHORT)

    /** The busy Spring of year 6 of the Ancient Mediterranean bot game ([AmBotGame]), Rome the player. */
    @Test
    fun everyPickOnTheAncientMediterraneanKeepsItsEndsInSightInEnglish() = sweep("en", 1f, AmBotGame.Turn("Spring 6").replayJson, on = ancient)

    /** Fall of year 2 of the Ancient Mediterranean: the Sahara's move to Bayuda crosses most of the map. */
    @Test
    fun everyPickOnTheAncientMediterraneanKeepsItsEndsInSightInRussianAtLargeText() = sweep("ru", 1.3f, AmBotGame.Turn("Fall 2").replayJson, on = ancient)

    /** Fall of year 5 of the Ancient Mediterranean: the crowded Nile and Sicily on a small phone. */
    @Test
    fun everyPickOnTheAncientMediterraneanKeepsItsEndsInSightOnASmallPhone() = sweep("en", 1f, AmBotGame.Turn("Fall 5").replayJson, TestScreen.SMALL, ancient)

    /** The busy Spring of year 6 of the Ancient Mediterranean on a short phone in Russian at 130 %. */
    @Test
    fun everyPickOnTheAncientMediterraneanKeepsItsEndsInSightOnAShortPhoneInRussianAtLargeText() = sweep("ru", 1.3f, AmBotGame.Turn("Spring 6").replayJson, TestScreen.SHORT, ancient)

    /**
     * The overview of an Ancient Mediterranean turn whose orders span the whole map stays at the
     * default view's zoom: the camera does not zoom in to cut the set a little less.
     */
    @Test
    fun theOverviewOfAWideTurnOnTheAncientMediterraneanKeepsTheDefaultZoom() {
        for ((season, screen, locale) in listOf(Triple("Fall 3", TestScreen.SHORT, "ru"), Triple("Fall 6", TestScreen.SMALL, "en"))) {
            runAt(screen, locale, if (locale == "ru") 1.3f else 1f) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                open(scope, AmBotGame.Turn(season).replayJson, ancient)
                val overview = settled()
                assertEquals(entryView!!.zoom, overview.zoom, 0.01f, "$season on $screen: the overview at ${overview.zoom}×")
                scope.cancel()
            }
        }
    }

    @Test
    fun afterTheResultsOrderEntryShowsNoTableAndFramesAsAFreshGame() {
        // A fresh game: Edinburgh selected in order entry.
        var fresh = 0f
        runAt(TestScreen.PHONE) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val game = open(scope, null)
            runOnIdle { game.select("edi") }
            fresh = settled().zoom
            scope.cancel()
        }
        // The same after a visit to the results that stepped through every pick.
        runAt(TestScreen.PHONE) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val game = open(scope)
            repeat(game.resultsView.value!!.marks.size) {
                onNodeWithTag("btn:order-next").performClick()
                settled()
            }
            runOnIdle { game.dismissResults() }
            val closed = settled()
            assertEquals("", tableShown(closed), "the table after the results at $closed")
            runOnIdle { game.select("edi") }
            val after = settled()
            assertEquals(fresh, after.zoom, 0.01f, "Edinburgh framed at ${after.zoom}× after the results, ${fresh}× fresh")
            scope.cancel()
        }
    }

    /**
     * A pinch in the results is the player's: the view keeps its zoom when they close, with no
     * table, and the first selection after them keeps the default view's floor. A unit selected
     * as the results close is framed at the floor too, even from a view pinched out onto the table.
     */
    @Test
    fun aPinchInTheResultsIsKeptAfterThemAndEntryKeepsTheFloor() = runAt(TestScreen.PHONE) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = open(scope)
        val floor = entryView!!.zoom
        settled()
        repeat(3) { onNodeWithTag(MAP_TAG).performTouchInput { pinch(Offset(760f, 360f), Offset(300f, 360f), Offset(840f, 360f), Offset(1300f, 360f), 300) } }
        val pinched = settled()
        assertEquals(MapViewport.MAX_MANUAL_ZOOM, pinched.zoom, 0.01f, "the pinch in the results")
        runOnIdle { game.dismissResults() }
        val closed = settled()
        assertEquals(pinched.zoom, closed.zoom, 0.01f, "the pinch after the results: $closed")
        assertEquals("", tableShown(closed), "the table after the results at $closed")
        runOnIdle { game.select("edi") }
        val first = settled()
        assertEquals(pinched.zoom, first.zoom, 0.01f, "the player keeps their zoom when framing a unit")
        assertEquals("", tableShown(first), "the table when Edinburgh is framed at $first")
        // Back to the results, pinched out onto the table; then the results close and Edinburgh is
        // selected at once: that first request frames it from the pinched-out view.
        runOnIdle { game.openHistory() }
        waitUntil(timeoutMillis = 10_000) { game.resultsView.value != null }
        settled()
        repeat(3) { onNodeWithTag(MAP_TAG).performTouchInput { pinch(Offset(300f, 360f), Offset(760f, 360f), Offset(1300f, 360f), Offset(840f, 360f), 300) } }
        val out = settled()
        assertTrue(tableShown(out) != "", "the pinch out shows no table: $out")
        runOnIdle {
            game.dismissResults()
            game.select("edi")
        }
        val back = settled()
        assertEquals("edi", game.orders.value.selected?.let(::baseOf))
        assertTrue(back.zoom >= floor - 0.01f, "Edinburgh framed at ${back.zoom}× right after the results, below the default $floor×")
        assertEquals("", tableShown(back), "the table when Edinburgh is framed after the results at $back")
        scope.cancel()
    }

    @Test
    fun aPickKeptThroughAFilterKeepsItsEndsInSight() = runAt(TestScreen.PHONE) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = open(scope)
        val marks = game.resultsView.value!!.marks
        val lost = ArrayList<String>()
        // Each order, then the filter of its power, which keeps it: its ends stay in sight.
        for (i in marks.indices) {
            game.chooseResultsFilter(ResultsFilter.All)
            game.tapResult(game.resultsView.value!!.marks.indexOfFirst { it.order == marks[i].order && it.nation == marks[i].nation })
            settled()
            game.chooseResultsFilter(ResultsFilter.Power(marks[i].nation))
            val v = settled()
            val f = assertNotNull(game.resultsView.value!!.selection, "${marks[i].order} dropped by its own power's filter")
            for (node in listOf(f.start, f.target)) {
                val a = model.unitAnchor(node) ?: model.unitAnchor(node.substringBefore('/')) ?: continue
                val at = v.mapToView(a.x, a.y)
                if (at.x !in 0f..1600f || at.y !in 0f..720f) lost += "${marks[i].order}: $node off screen at $at"
            }
        }
        assertTrue(lost.isEmpty(), lost.joinToString("\n"))
        scope.cancel()
    }

    @Test
    fun choosingContestedDropsThePickSoTheConflictCardShows() = runAt(TestScreen.PHONE) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = open(scope)
        // Holland's move into Belgium is in the first conflict, so «Спорные» would still show it.
        game.tapResult(game.resultsView.value!!.index("hol", "Move", "bel"))
        waitForIdle()
        game.chooseResultsFilter(ResultsFilter.Contested)
        waitForIdle()
        assertNull(game.resultsView.value!!.selected)
        onNodeWithTag("results-conflict").assertExists()
        onNodeWithTag("btn:conflict-next").assertExists()
        scope.cancel()
    }

    @Test
    fun theSamePickAfterADropIsFramedAgain() = runAt(TestScreen.PHONE) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = open(scope)
        onNodeWithTag("btn:order-next").performClick()
        val first = settled()
        val f = assertNotNull(game.resultsView.value!!.selection)
        // The player drags the map far off, then drops the pick and takes the same order again.
        repeat(3) { onNodeWithTag(MAP_TAG).performTouchInput { swipe(Offset(1300f, 150f), Offset(900f, 650f), 300) } }
        val away = settled()
        assertTrue(away != first)
        tapMap(emptyAt(game.resultsView.value!!, away))
        assertNull(game.resultsView.value!!.selected)
        val starts = SelectionCameraLog.starts
        onNodeWithTag("btn:order-next").performClick()
        val back = settled()
        assertEquals(0, game.resultsView.value!!.selected)
        assertTrue(SelectionCameraLog.starts > starts, "the camera did not frame the same pick again")
        for (node in listOf(f.start, f.target)) {
            val a = model.unitAnchor(node) ?: model.unitAnchor(node.substringBefore('/'))!!
            val at = back.mapToView(a.x, a.y)
            assertTrue(at.x in 0f..1600f && at.y in 0f..720f, "$node off screen at $at")
        }
        scope.cancel()
    }

    @Test
    fun aFingerBesideALinePicksIt() = runAt(TestScreen.PHONE) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = open(scope)
        val v = game.resultsView.value!!
        val tyr = v.index("tyr", "Move", "ven")
        // Venice framed by picking the move, then the pick dropped.
        repeat(tyr + 1) { onNodeWithTag("btn:order-next").performClick() }
        settled()
        game.tapResult(null)
        waitForIdle()
        assertNull(game.resultsView.value!!.selected)
        // A point 20 dp (40 px) or 40 dp (80 px) across Tyrolia's line, on the side away from Trieste's support.
        fun beside(now: MapViewState, px: Float): Offset {
            val on = lineAt(v, tyr, now, 0.5f)
            val next = lineAt(v, tyr, now, 0.55f)
            val dir = (next - on) / (next - on).getDistance()
            val across = Offset(-dir.y, dir.x)
            val tri = model.unitAnchor("tri")!!.let { now.mapToView(it.x, it.y) }
            val side = if (((on + across * 40f) - tri).getDistance() > ((on - across * 40f) - tri).getDistance()) across else -across
            return on + side * px
        }
        tapMap(beside(settled(), 40f))
        assertEquals(tyr, game.resultsView.value!!.selected, "a tap 20 dp beside the line missed it")
        // Dropped where the camera framed it; then a tap twice as far off picks something else or nothing.
        game.tapResult(null)
        waitForIdle()
        tapMap(beside(settled(), 80f))
        assertTrue(game.resultsView.value!!.selected != tyr, "a tap 40 dp off the line picked it")
        scope.cancel()
    }

    @Test
    fun underContestedAPickIsNamedInThePanel() = runAt(TestScreen.PHONE) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = open(scope)
        game.chooseResultsFilter(ResultsFilter.Contested)
        waitForIdle()
        onNodeWithTag("results-conflict").assertExists()
        val v = game.resultsView.value!!
        // The first conflict is drawn alone: Belgium and Holland trading places.
        game.tapResult(v.index("hol", "Move", "bel"))
        waitForIdle()
        assertTrue("Holland" in text("order-title") && "Belgium" in text("order-title"), "${v.marks.map { it.order }} ${text("order-title")}")
        assertEquals(LiveRegionMode.Polite, onNodeWithTag("order-text").fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion))
        // Dropping the pick brings the conflict back.
        game.tapResult(null)
        waitForIdle()
        onNodeWithTag("results-conflict").assertExists()
        scope.cancel()
    }

    @Test
    fun onADivergedTurnAPickIsNamedInThePanel() = runAt(TestScreen.PHONE) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val diverged = CoreJson.encodeToString(ReplayDto.serializer(), ReplayDto(0, 1, BusyF1904.reports, null, diverged = true))
        val game = open(scope, diverged)
        assertTrue(game.resultsView.value!!.diverged)
        onNodeWithTag("results-diverged").assertExists()
        game.tapResult(game.resultsView.value!!.index("tyr", "Move", "ven"))
        waitForIdle()
        assertTrue("Tyrolia" in text("order-title") && "Venice" in text("order-title"), text("order-title"))
        scope.cancel()
    }

    @Test
    fun aFilterKeepsAPickItStillShowsAndDropsOneItHides() = runAt(TestScreen.PHONE) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = open(scope)
        val v = game.resultsView.value!!
        // Austria's attack on Venice: «Мои» (England) hides it.
        game.tapResult(v.index("tyr", "Move", "ven"))
        game.chooseResultsFilter(ResultsFilter.Mine)
        assertNull(game.resultsView.value!!.selected)
        // England's own move into Belgium stays picked under «Мои» and back under «Все».
        game.chooseResultsFilter(ResultsFilter.All)
        game.tapResult(game.resultsView.value!!.index("eng", "Move", "bel"))
        game.chooseResultsFilter(ResultsFilter.Mine)
        assertEquals(listOf("eng", "Move", "bel"), game.resultsView.value!!.selectedMark?.order)
        game.chooseResultsFilter(ResultsFilter.All)
        assertEquals(listOf("eng", "Move", "bel"), game.resultsView.value!!.selectedMark?.order)
        // «Спорные» drops even a pick its first conflict shows, so the conflict card opens.
        game.tapResult(game.resultsView.value!!.index("hol", "Move", "bel"))
        game.chooseResultsFilter(ResultsFilter.Contested)
        assertNull(game.resultsView.value!!.selected)
        scope.cancel()
    }

    @Test
    fun aFilterLeavesTheBoardBeforeTheTurn() = runAt(TestScreen.PHONE) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = open(scope)
        // «До хода», then «Спорные»: the conflict card has no «До хода» chip, so the map must
        // show the turn again, and a tap on it must pick.
        game.toggleResultsBefore()
        waitForIdle()
        assertTrue(game.resultsView.value!!.before)
        game.chooseResultsFilter(ResultsFilter.Contested)
        waitForIdle()
        onNodeWithTag("results-conflict").assertExists()
        val v = game.resultsView.value!!
        assertFalse(v.before, "«До хода» kept under «Спорные»")
        game.tapResult(v.index("hol", "Move", "bel"))
        assertEquals(listOf("hol", "Move", "bel"), game.resultsView.value!!.selectedMark?.order)
        // The same for a filter whose card keeps the chip: a filter change shows the turn.
        game.chooseResultsFilter(ResultsFilter.All)
        game.toggleResultsBefore()
        game.chooseResultsFilter(ResultsFilter.Mine)
        assertFalse(game.resultsView.value!!.before, "«До хода» kept under «Мои»")
        scope.cancel()
    }

    @Test
    fun aPickedOrdersNamesLieOnNoPiece() = runAt(TestScreen.PHONE, "ru") {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = open(scope)
        val view = game.resultsView.value!!
        game.tapResult(view.index("tyr", "Move", "ven"))
        val v = settled()
        val token = PieceSizes.TOKEN_DP * TestScreen.PHONE.density.density * v.zoom.pow(PieceSizes.GROWTH)
        val centres = model.scAnchors().keys
        val pieces = view.after.units.associate { u ->
            val at = model.unitAnchor(u.province)!!
            baseOf(u.province) to pieceBox(v.mapToView(at.x, at.y), PieceReach.of(baseOf(u.province) in centres), token)
        }
        // Venice has a side free of the pieces and of the linked lines. Tyrolia, between Munich,
        // Vienna and its own line at this zoom, has none: its pill keeps off the line
        // (aPickedOrdersNamesLieOnNoLinkedLine) and may lie on a piece.
        val pill = onNodeWithTag("result-name:ven", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        for ((p, box) in pieces) assertFalse(pill.overlaps(box), "the ven pill $pill lies on the piece in $p $box at ${v.zoom}×")
        scope.cancel()
    }

    @Test
    fun aPickedOrdersNamesLieOnNoLinkedLine() = runAt(TestScreen.PHONE, "ru") {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = open(scope)
        val view = game.resultsView.value!!
        game.tapResult(view.index("tyr", "Move", "ven"))
        val v = settled()
        val f = assertNotNull(game.resultsView.value!!.selection)
        val layer = ResultsLayer(view.after.units, view.retreating, view.centresBefore, view.marks, view.centreChanges, view.retreatStarts, view.destroyed)
        val density = TestScreen.PHONE.density.density
        val w = RESULT_LINE_WIDTH.value * density
        val shapes = plannedResults(model, layer, v.fitScale, v.zoom, PieceSizes.TOKEN_DP * density, w, "England").filter { it.index in f.linked }
        assertEquals(f.linked, shapes.mapTo(HashSet()) { it.index })
        fun screen(p: Offset) = Offset(v.offsetX, v.offsetY) + p * v.zoom
        val hits = ArrayList<String>()
        for (end in listOf("tyr", "ven")) {
            val pill = onNodeWithTag("result-name:$end", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            for (s in shapes) {
                val order = view.marks[s.index].order
                val pts = s.points.map(::screen)
                val onLine = pts.zipWithNext().any { (a, b) ->
                    val n = ((b - a).getDistance() / 1f).toInt().coerceAtLeast(1)
                    (0..n).any { k -> pill.inflate(w).contains(a + (b - a) * (k.toFloat() / n)) }
                }
                if (onLine) hits += "the $end pill $pill on the line of $order"
                for ((what, at) in listOf("cross" to s.cross, "join" to s.join, "head" to s.head?.tip)) {
                    if (at != null && pill.inflate(w * 3f).contains(screen(at))) hits += "the $end pill $pill on the $what of $order at ${screen(at)}"
                }
            }
        }
        assertTrue(hits.isEmpty(), hits.joinToString("\n") + " at ${v.zoom}×")
        scope.cancel()
    }
}

