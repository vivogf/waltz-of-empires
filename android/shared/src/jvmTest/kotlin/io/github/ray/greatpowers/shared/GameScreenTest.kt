package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilExactlyOneExists
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasAnyAncestor
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.engine.CoreEngine
import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.GameHandleDto
import io.github.ray.greatpowers.shared.model.NewGameConfig
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.testing.Fixtures
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.TutorialFakeEngine
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapViewStateKey
import io.github.ray.greatpowers.shared.map.MapViewport
import io.github.ray.greatpowers.shared.map.ShippedMap
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.testing.FakeCoreEngine
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.fitWholeMap
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.GameScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.GreatPowersApp
import io.github.ray.greatpowers.shared.ui.HomeStateHolder
import io.github.ray.greatpowers.shared.ui.LocalTestInsets
import io.github.ray.greatpowers.shared.ui.hudRect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class GameScreenTest {
    @Test
    fun portraitMenuUsesSafeTopCornerWithoutAnEmptyBottomRail() {
        val layouts = listOf(false to LayoutDirection.Ltr, true to LayoutDirection.Ltr, false to LayoutDirection.Rtl)
        for ((mirrored, direction) in layouts) runSkikoComposeUiTest(Size(360f, 720f), Density(1f)) {
            val anchorOnLeft = mirrored != (direction == LayoutDirection.Rtl)
            var selected = ""
            setContent {
                CompositionLocalProvider(
                    LocalTestInsets provides WindowInsets(left = 12, top = 30, right = 20, bottom = 28),
                    LocalLayoutDirection provides direction,
                ) {
                    GameScreen(
                        GameUiState.Ready("g1", ShippedMap.start),
                        Modifier.fillMaxSize(),
                        mirrored = mirrored,
                        onHome = { selected = "home" },
                        onRules = { selected = "rules" },
                        onSettings = { selected = "settings" },
                        onHistory = { selected = "history" },
                    )
                }
            }
            waitUntilAtLeastOneExists(hasTestTag("btn:menu"), 10_000)
            val button = onNodeWithTag("btn:menu")
            val anchor = button.fetchSemanticsNode().boundsInRoot
            val bar = onNodeWithTag("top-bar").fetchSemanticsNode().boundsInRoot
            assertTrue(anchor.top >= 29f && anchor.bottom <= bar.bottom + 1f, "Menu outside top bar: $anchor, bar $bar")
            assertTrue(anchor.width >= 48f && anchor.height >= 48f, "Menu tap target: $anchor")
            assertEquals(if (anchorOnLeft) 12f else 340f, if (anchorOnLeft) anchor.left else anchor.right, 1f)
            onNodeWithTag("rail").assertDoesNotExist()

            button.performClick()
            waitForIdle()
            val panel = onNodeWithTag("sheet:menu").fetchSemanticsNode().boundsInRoot
            assertTrue(panel.top >= anchor.bottom - 1f && panel.bottom <= 693f, "Menu panel outside the safe space below the button: $panel")
            assertEquals(if (anchorOnLeft) anchor.left else anchor.right, if (anchorOnLeft) panel.left else panel.right, 1f)
            for (tag in listOf("menu:home", "menu:history", "btn:rules", "menu:settings")) {
                onNodeWithTag(tag).assertExists()
            }
            onNodeWithTag("menu:history").performClick()
            waitForIdle()
            onNodeWithTag("sheet:menu").assertDoesNotExist()
            runOnIdle { assertEquals("history", selected) }
        }
    }

    @Test
    fun newGameOpensTheMapWithTheStartState() = runComposeUiTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repo = GameRepository(FakeCoreEngine())
        val home = HomeStateHolder(repo, scope)
        val game = GameStateHolder(repo, scope)
        setContent { GreatPowersApp(home, AppNavigator(), game = game) }
        onNodeWithTag("btn:new-game").performClick()
        waitUntilAtLeastOneExists(hasTestTag("variant:classical"), 10_000)
        onNodeWithTag("variant:classical").performClick()
        onNodeWithTag("power:England").performClick()
        onNodeWithTag("btn:power-continue").performClick()
        onNodeWithTag("level:normal").performClick()
        onNodeWithTag("btn:start").performClick()
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        waitUntilExactlyOneExists(hasTestTag("phase-label") and hasText("Spring 1901", substring = true), 5_000)
        waitUntilExactlyOneExists(hasTestTag("unit:stp"), 5_000)
        waitUntil(timeoutMillis = 10_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        val ready = game.state.value
        assertTrue(ready is GameUiState.Ready)
        assertEquals(22, (ready as GameUiState.Ready).game.units.size)
        onNodeWithTag("province:par").performTouchInput { click() }
        waitForIdle()
        assertEquals("par", game.selected.value)
        onNodeWithTag("province:par").assertIsSelected()
        scope.cancel()
    }

    /**
     * VAL-UI-002, VAL-MAP-025/026: the map area is the whole screen even with the side panel
     * over it; zoom 1 fits the whole map into the screen; a game opens at cover-width centred
     * on the human's home centres (clamped to the pan bounds); the fit action returns to zoom 1.
     */
    @Test
    fun mapFillsTheScreenAndOpensAtCoverWidthOnTheHomeCentres() = runAt(TestScreen.LARGE) {
        setContent {
            GameScreen(
                GameUiState.Ready("g1", ShippedMap.start),
                Modifier.fillMaxSize(),
                side = { Box(Modifier.fillMaxHeight()) { Box(Modifier.align(Alignment.BottomCenter).size(100.dp, 44.dp).testTag("btn:ready")) } },
            )
        }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        waitForIdle()
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        val map = onNodeWithTag(MAP_TAG).fetchSemanticsNode()
        val ready = onNodeWithTag("btn:ready").fetchSemanticsNode().boundsInRoot
        assertEquals(root, map.boundsInRoot)
        assertTrue(ready.right <= root.right && ready.bottom <= root.bottom && ready.left > root.center.x, "Ready $ready not at the bottom right")
        val w = ShippedMap.json.width
        val h = ShippedMap.json.height
        val v = map.config[MapViewStateKey]
        val fit = minOf(root.width / w, root.height / h)
        assertEquals(fit, v.fitScale, fit * 0.01f)
        // Cover-width: the map exactly as wide as the screen.
        assertEquals(root.width / (w * fit), v.zoom, 1e-3f)
        assertEquals(root.width, w * v.fitScale * v.zoom, 1f)
        // Centred on the home centres where the pan bounds allow it.
        val focus = ShippedMap.model.defaultFocus(ShippedMap.start.human)
        val s = v.fitScale * v.zoom
        val wantY = (root.height / 2f - focus.y * s).coerceIn(root.height - h * s, 0f)
        assertEquals(0f, v.offsetX, 1f)
        assertEquals(wantY, v.offsetY, 1f)
        fitWholeMap()
        val fitted = onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapViewStateKey]
        // The farthest zoom of the map on its table, centred.
        assertEquals(MapViewport.TABLE_MIN_ZOOM, fitted.zoom)
        assertEquals(root.width, w * fitted.fitScale * fitted.zoom + 2 * fitted.offsetX, 1f)
    }

    /**
     * VAL-MAP-025/026: the pan bounds are the map and its table margin, with the HUD (phase pill,
     * menu, orders handle, Ready) over it. At the farthest zoom a drag leaves the whole map
     * centred; at 2× a long drag in any direction stops at the margin; a pinch back to the
     * farthest zoom re-centres.
     * Provinces under the HUD at the farthest zoom are reached at 2× after a pan or by their semantics node.
     */
    @Test
    fun panBoundsAreTheMapNotTheHud() = runAt(TestScreen.LARGE) {
        setContent {
            GameScreen(
                GameUiState.Ready("g1", ShippedMap.start),
                Modifier.fillMaxSize(),
                onHome = {},
                bottomLine = { Box(Modifier.size(200.dp, 44.dp).hudRect("prompt-pill").testTag("prompt-pill")) },
                side = { Box(Modifier.fillMaxHeight()) { Box(Modifier.align(Alignment.BottomCenter).size(100.dp, 44.dp).hudRect("btn:ready").testTag("btn:ready")) } },
            )
        }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        waitForIdle()
        fitWholeMap()
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        fun view() = onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapViewStateKey]
        fun drag(to: Offset) {
            onNodeWithTag(MAP_TAG).performTouchInput { swipe(center, center + to, 300) }
            waitForIdle()
        }
        fun assertCentredFit(what: String) {
            val v = view()
            assertEquals(MapViewport.TABLE_MIN_ZOOM, v.zoom, 0.001f, what)
            val w = ShippedMap.json.width * v.fitScale * v.zoom
            val h = ShippedMap.json.height * v.fitScale * v.zoom
            assertEquals((root.width - w) / 2f, v.offsetX, 8f, "$what: not centred horizontally $v")
            assertEquals((root.height - h) / 2f, v.offsetY, 8f, "$what: not centred vertically $v")
        }
        assertCentredFit("fit")
        for (d in listOf(Offset(0f, -800f), Offset(0f, 800f), Offset(-800f, 0f), Offset(800f, 0f))) {
            drag(d)
            assertCentredFit("fit after drag $d")
        }
        // Pinch out to about 2×.
        onNodeWithTag(MAP_TAG).performTouchInput {
            pinch(center - Offset(150f, 0f), center - Offset(330f, 0f), center + Offset(150f, 0f), center + Offset(330f, 0f), 400)
        }
        waitForIdle()
        val zoomed = view().zoom
        assertTrue(zoomed in 1.6f..2.4f, "pinch zoom $zoomed")
        for (d in listOf(Offset(0f, -1000f), Offset(0f, 1000f), Offset(-1500f, 0f), Offset(1500f, 0f))) {
            repeat(3) { drag(d) }
            val v = view()
            val w = ShippedMap.json.width * v.fitScale * v.zoom
            val h = ShippedMap.json.height * v.fitScale * v.zoom
            // Past the map's edge only its table margin shows, never more.
            val m = MapViewport.TABLE_MARGIN_SHARE * minOf(ShippedMap.json.width, ShippedMap.json.height) * v.fitScale * v.zoom
            if (w + 2 * m > root.width) {
                assertTrue(v.offsetX <= m + 8f && v.offsetX + w >= root.width - m - 8f, "x band at ${v.zoom}× after $d: $v")
            } else {
                assertEquals((root.width - w) / 2f, v.offsetX, 8f, "narrow map not centred after $d: $v")
            }
            assertTrue(v.offsetY <= m + 8f && v.offsetY + h >= root.height - m - 8f, "y band at ${v.zoom}× after $d: $v")
            // A long drag does reach the margin: the frame comes into view.
            if (d.y > 0f) assertEquals(m, v.offsetY, 8f, "the top margin after $d: $v")
            if (d.y < 0f) assertEquals(root.height - h - m, v.offsetY, 8f, "the bottom margin after $d: $v")
        }
        // Leave the map panned down, then pinch back in past the farthest zoom: the whole map, centred.
        drag(Offset(0f, 1000f))
        onNodeWithTag(MAP_TAG).performTouchInput {
            pinch(center - Offset(400f, 0f), center - Offset(60f, 0f), center + Offset(400f, 0f), center + Offset(60f, 0f), 400)
        }
        waitForIdle()
        assertCentredFit("after the pinch back")
    }

    /**
     * VAL-TOP-001/004/005: the top bar counts the human's centres «N из M», M the map's solo
     * target. Through the app in Russian: a new classical game as England reads «3 из 18»; the
     * Fall 1901 capture makes it «4 из 18» once the turn resolves; a new game and then a loaded
     * save show their own counts.
     */
    @Test
    fun theTopBarCountsTheCentresOfTheSoloTargetInRussian() = runAt(locale = "ru") {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repo = GameRepository(acceptingSubmit(FakeCoreEngine()))
        val home = HomeStateHolder(repo, scope)
        val game = GameStateHolder(repo, scope, settings = MemoryAppSettings(false))
        setContent { GreatPowersApp(home, AppNavigator(), game = game) }
        onNodeWithTag("btn:new-game").performClick()
        waitUntilAtLeastOneExists(hasTestTag("variant:classical"), 10_000)
        onNodeWithTag("variant:classical").performClick()
        onNodeWithTag("power:England").performClick()
        onNodeWithTag("btn:power-continue").performClick()
        onNodeWithTag("level:normal").performClick()
        onNodeWithTag("btn:start").performClick()
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        awaitCentres("3 из 18")
        // The mark of a supply centre, not the crown.
        waitUntil(timeoutMillis = 1_000) {
            onAllNodes(
                hasTestTag("icon:sc-mark") and hasAnyAncestor(hasTestTag("bar-centres")),
                useUnmergedTree = true,
            ).fetchSemanticsNodes().size == 1
        }
        // Spring 1901 → Fall 1901 Movement: no centre changes hands.
        endTurn(game)
        waitUntilExactlyOneExists(hasTestTag("phase-label") and hasText("1901", substring = true) and hasText("Осень", substring = true), 10_000)
        awaitCentres("3 из 18")
        // Fall 1901 Movement → Adjustment: England takes Norway.
        endTurn(game)
        awaitCentres("4 из 18")
        // A new game starts over; the Fall 1901 save opens with its own count on the first frame.
        game.newGame()
        awaitCentres("3 из 18")
        game.load(Fixtures.read("save_classical_england_f1901a.json"))
        waitUntil(timeoutMillis = 10_000) { (game.state.value as? GameUiState.Ready)?.game?.phase?.type == "Adjustment" }
        assertEquals(18, (game.state.value as GameUiState.Ready).soloScs, "the loaded game's solo target is in the first Ready state")
        awaitCentres("4 из 18")
        scope.cancel()
    }

    /** VAL-TOP-001/006: English «N of M»; N is the human power's own count (Russia starts with 4). */
    @Test
    fun theTopBarReadsNOfMInEnglishForTheHumansPower() = runAt {
        var state by mutableStateOf(GameUiState.Ready("g1", ShippedMap.start, soloScs = 18))
        setContent { GameScreen(state, Modifier.fillMaxSize()) }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        awaitCentres("3 of 18")
        state = GameUiState.Ready("g1", ShippedMap.start.copy(human = "Russia"), soloScs = 18)
        awaitCentres("4 of 18")
    }

    /** VAL-TOP-002: civilwar counts against 34 and the tutorial's `pure` map against 4, through the state holder. */
    @Test
    fun civilwarAndPureCountAgainstTheirOwnSoloTargets() = runAt {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val civil = GameStateHolder(GameRepository(AnyVariantEngine(centres = 7)), scope, settings = MemoryAppSettings(false))
        civil.newGame(NewGameConfig(variant = "civilwar", seed = 1, human = "Union", botLevel = "random"))
        val pure = GameStateHolder(GameRepository(TutorialFakeEngine()), scope, settings = MemoryAppSettings(false))
        pure.newGame(NewGameConfig(variant = "pure", seed = 1, human = "England", botLevel = "easy"))
        var shown by mutableStateOf(civil)
        setContent { GamePlayScreen(shown, Modifier.fillMaxSize(), onHome = {}) }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        awaitCentres("7 of 34")
        shown = pure
        awaitCentres("1 of 4")
        assertEquals(1, (pure.state.value as GameUiState.Ready).game.scCounts["England"])
        scope.cancel()
    }

    /**
     * VAL-TOP-003: every one of the 15 variants of `core/testdata/golden/variants.json` counts
     * against that file's `soloSCs`; the holder asks the core for its variants once.
     */
    @Test
    fun everyVariantGetsItsGoldenSoloTarget() {
        val golden = Json.parseToJsonElement(File("../../core/testdata/golden/variants.json").readText())
            .jsonObject.getValue("variants").jsonArray.map { it.jsonObject }
        assertEquals(15, golden.size)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = AnyVariantEngine(centres = 2)
        val game = GameStateHolder(GameRepository(engine), scope, settings = MemoryAppSettings(false))
        try {
            for (v in golden) {
                val id = v.getValue("id").jsonPrimitive.content
                val human = v.getValue("nations").jsonArray.first().jsonPrimitive.content
                game.newGame(NewGameConfig(variant = id, seed = 1, human = human, botLevel = "random"))
                awaitReady { (game.state.value as? GameUiState.Ready)?.game?.variant == id }
                assertEquals(v.getValue("soloSCs").jsonPrimitive.int, (game.state.value as GameUiState.Ready).soloScs, id)
            }
            assertEquals(1, engine.variantsCalls, "Variants is loaded once")
        } finally {
            scope.cancel()
        }
    }

    /**
     * VAL-TOP-004: the count follows the state after a retreat phase (F-RETREAT: the retreat to
     * Belgium takes it, 3 → 4) and after a build phase (F-BUILD, Russia keeps 6).
     */
    @Test
    fun theCountFollowsRetreatAndBuildPhases() = runAt {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = GameStateHolder(GameRepository(ScenarioFakeEngine()), scope, settings = MemoryAppSettings(false)).apply { pickGuardMs = 0 }
        game.load(Scenarios.save("f-retreat"))
        setContent { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null }
        awaitCentres("3 of 18")
        runOnIdle {
            game.selectDislodged("hol")
            game.chooseType("Retreat")
            game.pick("bel")
        }
        endTurn(game)
        awaitCentres("4 of 18")
        game.load(Scenarios.save("f-build"))
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null && (game.state.value as? GameUiState.Ready)?.game?.human == "Russia" }
        awaitCentres("6 of 18")
        endTurn(game)
        waitUntil(timeoutMillis = 10_000) { (game.state.value as? GameUiState.Ready)?.game?.phase?.type == "Movement" }
        awaitCentres("6 of 18")
        scope.cancel()
    }

    /**
     * VAL-TOP-004: a turn in which the human loses a centre shows N − 1. With the turn animation
     * on, the bar keeps the old count while the turn plays and shows the new one (still against
     * 18) when the animation ends.
     */
    @Test
    fun aLostCentreLowersTheCountAfterTheAnimation() = runAt {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val accepting = acceptingSubmit(FakeCoreEngine())
        val losing = object : CoreEngine by accepting {
            override suspend fun advance(gameId: String): String = lose(accepting.advance(gameId), "England", "lvp")
        }
        val game = GameStateHolder(GameRepository(losing), scope, settings = MemoryAppSettings(true))
        game.manualAnimTime = 0
        game.newGame()
        setContent { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null }
        awaitCentres("3 of 18")
        runOnIdle { game.ready() }
        waitUntil(timeoutMillis = 10_000) { game.playback.value != null }
        waitForIdle()
        awaitCentres("3 of 18")
        runOnIdle { game.finishAnimation() }
        awaitCentres("2 of 18")
        scope.cancel()
    }

    private fun ComposeUiTest.awaitCentres(text: String) {
        waitUntil(timeoutMillis = 10_000) {
            onAllNodes(
                hasText(text) and hasAnyAncestor(hasTestTag("bar-centres")),
                useUnmergedTree = true,
            ).fetchSemanticsNodes().size == 1
        }
    }

    /** Ready, then waits until the turn is resolved, closes the results panel: the next phase's orders are open. */
    private fun ComposeUiTest.endTurn(game: GameStateHolder) {
        val before = (game.state.value as GameUiState.Ready).game.phase
        runOnIdle { game.ready() }
        waitUntil(timeoutMillis = 10_000) { !game.orders.value.busy && (game.state.value as? GameUiState.Ready)?.game?.phase != before }
        runOnIdle { game.dismissResults() }
        waitForIdle()
    }

    private fun awaitReady(timeoutMs: Long = 10_000, cond: () -> Boolean) {
        val start = System.nanoTime()
        while (!cond()) {
            if ((System.nanoTime() - start) / 1_000_000 > timeoutMs) throw AssertionError("not ready in ${timeoutMs}ms")
            Thread.sleep(10)
        }
    }

    /** The fixture engine with every submitted order accepted (its scripted Submit rejects one). */
    private fun acceptingSubmit(engine: FakeCoreEngine): CoreEngine =
        object : CoreEngine by engine {
            override suspend fun submit(gameId: String, nation: String, orders: String): String {
                engine.submit(gameId, nation, orders)
                val n = Json.parseToJsonElement(orders).jsonObject.getValue("orders").jsonArray.size
                val results = (0 until n).joinToString(",") { """{"order":["x"],"ok":true}""" }
                return """{"accepted":$n,"results":[$results]}"""
            }
        }

    /** [advance] (Advance output JSON) with [nation]'s centre [province] gone neutral. */
    private fun lose(advance: String, nation: String, province: String): String {
        val out = Json.parseToJsonElement(advance).jsonObject
        val state = out.getValue("state").jsonObject
        val centres = state.getValue("supplyCenters").jsonObject - province
        val counts = state.getValue("scCounts").jsonObject.toMutableMap()
        counts[nation] = JsonPrimitive(counts.getValue(nation).jsonPrimitive.int - 1)
        val changed = JsonObject(state + mapOf("supplyCenters" to JsonObject(centres), "scCounts" to JsonObject(counts)))
        return JsonObject(out + ("state" to changed)).toString()
    }

    /**
     * NewGame opens an empty board on any map: no units, the human owning [centres] centres.
     * Its order tree is empty; Variants replays the core's fixture (counted).
     */
    private class AnyVariantEngine(private val centres: Int, private val base: FakeCoreEngine = FakeCoreEngine()) : CoreEngine by base {
        var variantsCalls = 0
        private var state: StateDto? = null

        override suspend fun variants(): String {
            variantsCalls++
            return base.variants()
        }

        override suspend fun newGame(config: String): String {
            val c = CoreJson.decodeFromString(NewGameConfig.serializer(), config)
            val s = ShippedMap.start.copy(
                variant = c.variant, human = c.human, units = emptyList(), dislodged = emptyList(),
                supplyCenters = emptyMap(), control = emptyMap(), scCounts = mapOf(c.human to centres),
                adjustments = emptyMap(), pendingOrders = emptyMap(),
            )
            state = s
            return CoreJson.encodeToString(GameHandleDto.serializer(), GameHandleDto("g1", s))
        }

        override suspend fun legalOrders(gameId: String, nation: String): String {
            val phase = CoreJson.encodeToString(PhaseDto.serializer(), state!!.phase)
            return """{"nation":"$nation","phase":$phase,"maxOrders":0,"mustDisband":0,"tree":{}}"""
        }

        override suspend fun deleteGame(gameId: String): String = "{}"
    }
}
