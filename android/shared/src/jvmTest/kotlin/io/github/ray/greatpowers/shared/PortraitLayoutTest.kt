package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.map.ShippedMap
import io.github.ray.greatpowers.shared.model.AdvanceDto
import io.github.ray.greatpowers.shared.orders.Draft
import io.github.ray.greatpowers.shared.orders.OrderEntry
import io.github.ray.greatpowers.shared.orders.OrdersUiState
import io.github.ray.greatpowers.shared.testing.Fixtures
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.fixtureVariants
import io.github.ray.greatpowers.shared.ui.AppAccessibility
import io.github.ray.greatpowers.shared.ui.AppTheme
import io.github.ray.greatpowers.shared.ui.EdgePad
import io.github.ray.greatpowers.shared.ui.GameScreen
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.Glass
import io.github.ray.greatpowers.shared.ui.HomeCardFrame
import io.github.ray.greatpowers.shared.ui.HomeScreen
import io.github.ray.greatpowers.shared.ui.HomeUiState
import io.github.ray.greatpowers.shared.ui.HudGrid
import io.github.ray.greatpowers.shared.ui.LocalEdgePad
import io.github.ray.greatpowers.shared.ui.LocalOverlayBounds
import io.github.ray.greatpowers.shared.ui.LocalPortraitHud
import io.github.ray.greatpowers.shared.ui.LocalTestInsets
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.MenuSheet
import io.github.ray.greatpowers.shared.ui.NewGameScreen
import io.github.ray.greatpowers.shared.ui.OrderLine
import io.github.ray.greatpowers.shared.ui.OrderPanelActions
import io.github.ray.greatpowers.shared.ui.OrdersSheet
import io.github.ray.greatpowers.shared.ui.Overlay
import io.github.ray.greatpowers.shared.ui.OverlayBounds
import io.github.ray.greatpowers.shared.ui.RESULTS_NEXT_TAG
import io.github.ray.greatpowers.shared.ui.RESULTS_PANEL_TAG
import io.github.ray.greatpowers.shared.ui.ReadyFab
import io.github.ray.greatpowers.shared.ui.ResultsStrip
import io.github.ray.greatpowers.shared.ui.ResultsView
import io.github.ray.greatpowers.shared.ui.SettingsScreen
import io.github.ray.greatpowers.shared.ui.SheetContent
import io.github.ray.greatpowers.shared.ui.SheetSide
import io.github.ray.greatpowers.shared.ui.TurnResultsModel
import io.github.ray.greatpowers.shared.ui.UnitColumn
import io.github.ray.greatpowers.shared.ui.VariantsLoad
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Verifies portrait layouts (`maxHeight > maxWidth`) at 360×740 dp and 411×860 dp:
 * - HomeScreen primary buttons visible above the fold; side sheet leaves a scrim peek.
 * - NewGameScreen PowerStep and LevelStep fit inside screen bounds.
 * - GameScreen with sidePanel, startCard, topAction, bottomLine (OrderLine), and GamePlayScreen-
 *   style side() (UnitColumn + ReadyFab) renders cleanly with zero overlaps and 48 dp+ targets.
 * - GameScreen with ResultsStrip fits inside portrait width without overlapping the bottom bar.
 */
@OptIn(ExperimentalTestApi::class)
class PortraitLayoutTest {
    private val portraitScreens = listOf(
        "360x740" to Size(720f, 1480f),
        "411x860" to Size(822f, 1720f),
    )
    private val densityValue = 2f

    private fun runPortrait(
        size: Size,
        locale: String = "ru",
        block: ComposeUiTest.() -> Unit,
    ) {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(locale))
        try {
            runSkikoComposeUiTest(size, Density(densityValue, 1f)) { block() }
        } finally {
            Locale.setDefault(previous)
        }
    }

    private fun ComposeUiTest.boundsOf(tag: String, useUnmergedTree: Boolean = false): Rect =
        onNodeWithTag(tag, useUnmergedTree = useUnmergedTree).fetchSemanticsNode().boundsInRoot

    private fun assertInsideScreen(case: String, tag: String, rect: Rect, screen: Size) {
        assertTrue(rect.width > 0f && rect.height > 0f, "$case: $tag has zero size $rect")
        assertTrue(rect.left >= -1f && rect.top >= -1f, "$case: $tag starts offscreen $rect")
        assertTrue(rect.right <= screen.width + 1f, "$case: $tag overflows right edge $rect (screenW=${screen.width})")
        assertTrue(rect.bottom <= screen.height + 1f, "$case: $tag overflows bottom edge $rect (screenH=${screen.height})")
    }

    private fun assertTapTarget(case: String, tag: String, rect: Rect) {
        val minPx = 48f * densityValue - 1f
        assertTrue(rect.width >= minPx && rect.height >= minPx, "$case: $tag tap target too small: ${rect.width / densityValue}x${rect.height / densityValue} dp")
    }

    @Test
    fun homeAndSideSheetFitInPortrait() {
        for ((name, size) in portraitScreens) for (locale in listOf("en", "ru")) {
            runPortrait(size, locale) {
                val case = "Home $name $locale"
                setContent {
                    AppAccessibility(MemoryAppSettings()) {
                        AppTheme {
                            CompositionLocalProvider(LocalOverlayBounds provides remember { OverlayBounds() }) {
                                HomeCardFrame {
                                    HomeScreen(
                                        HomeUiState.Loading,
                                        Modifier.widthIn(max = 860.dp).fillMaxWidth(),
                                        onNewGame = {},
                                        onFriends = {},
                                        onContinue = {},
                                        onSavedGames = {},
                                        onTutorial = {},
                                        onSettings = {},
                                        onRules = {},
                                        onAuthors = {},
                                        continueLabel = "Классика · Англия · Весна 1902",
                                    )
                                }
                            }
                        }
                    }
                }
                mainClock.advanceTimeBy(500)
                waitForIdle()
                for (tag in listOf("home-title", "btn:continue", "btn:new-game", "btn:friends")) {
                    val r = boundsOf(tag)
                    assertInsideScreen(case, tag, r, size)
                }
            }

            runPortrait(size, locale) {
                val case = "SideSheet $name $locale"
                val settings = MemoryAppSettings()
                setContent {
                    AppAccessibility(settings) {
                        AppTheme {
                            CompositionLocalProvider(LocalOverlayBounds provides remember { OverlayBounds() }) {
                                Box(Modifier.fillMaxSize()) {
                                    MenuSheet(Overlay.Settings, SheetSide.Right, onClose = {}) {
                                        SettingsScreen(settings, onBack = {}, SheetContent)
                                    }
                                }
                            }
                        }
                    }
                }
                mainClock.advanceTimeBy(500)
                waitForIdle()
                val sheet = boundsOf("sheet:settings")
                assertInsideScreen(case, "sheet:settings", sheet, size)
                val peekDp = sheet.left / densityValue
                assertTrue(peekDp >= 24f - 0.5f, "$case: side sheet left scrim peek too narrow: $peekDp dp")
            }
        }
    }

    @Test
    fun newGamePowerAndLevelStepsFitInPortrait() {
        val variants = fixtureVariants()
        for ((name, size) in portraitScreens) for (locale in listOf("en", "ru")) {
            runPortrait(size, locale) {
                val case = "NewGame $name $locale"
                setContent {
                    AppAccessibility(MemoryAppSettings()) {
                        AppTheme {
                            CompositionLocalProvider(LocalOverlayBounds provides remember { OverlayBounds() }) {
                                MenuSheet(Overlay.NewGame, SheetSide.Bottom, onClose = {}) {
                                    NewGameScreen(
                                        VariantsLoad.Loaded(variants),
                                        picked = "classical",
                                        onPick = {},
                                        modifier = SheetContent,
                                        onStart = {},
                                        onBack = {},
                                        onRules = {},
                                    )
                                }
                            }
                        }
                    }
                }
                mainClock.advanceTimeBy(500)
                waitForIdle()
                for (tag in listOf("choose-power", "btn:rules", "power:England", "btn:power-continue")) {
                    val node = onNodeWithTag(tag).fetchSemanticsNode()
                    val r = Rect(node.positionInRoot, Size(node.size.width.toFloat(), node.size.height.toFloat()))
                    assertTrue(r.width > 0f && r.height > 0f, "$case PowerStep: $tag zero size $r")
                    assertTrue(r.left >= -1f && r.right <= size.width + 1f, "$case PowerStep: $tag overflows X $r (screenW=${size.width})")
                }
                onNodeWithTag("power:England").performSemanticsAction(SemanticsActions.OnClick)
                onNodeWithTag("btn:power-continue").performSemanticsAction(SemanticsActions.OnClick)
                mainClock.advanceTimeBy(500)
                waitForIdle()
                for (tag in listOf("levels", "btn:start")) {
                    val node = onNodeWithTag(tag).fetchSemanticsNode()
                    val r = Rect(node.positionInRoot, Size(node.size.width.toFloat(), node.size.height.toFloat()))
                    assertTrue(r.width > 0f && r.height > 0f, "$case LevelStep: $tag zero size $r")
                    assertTrue(r.left >= -1f && r.right <= size.width + 1f, "$case LevelStep: $tag overflows X $r (screenW=${size.width})")
                }
            }
        }
    }

    @Test
    fun gameScreenStackedHudHasNoOverlapsInPortrait() {
        for ((name, size) in portraitScreens) {
            runPortrait(size, "ru") {
                val case = "GameScreen $name"
                val orders = OrdersUiState(
                    entry = OrderEntry(Scenarios.tree("f-start")),
                    selected = "lon",
                    draft = Draft("lon", chip = "Move"),
                )
                setContent {
                    AppAccessibility(MemoryAppSettings()) {
                        AppTheme {
                            GameScreen(
                                GameUiState.Ready("g1", ShippedMap.start),
                                Modifier.fillMaxSize(),
                                onHome = {},
                                onRules = {},
                                onSettings = {},
                                onHudHidden = {},
                                scores = true,
                                topAction = {
                                    Glass(Modifier.fillMaxWidth().heightIn(min = HudGrid.ROW).testTag("test:top-action")) {
                                        Text("Status 1/7 · 12:34", modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
                                    }
                                },
                                startCard = {
                                    Glass(Modifier.fillMaxWidth().testTag("test:start-card")) {
                                        Text("Paused notice", modifier = Modifier.padding(10.dp))
                                    }
                                },
                                bottomLine = {
                                    OrderLine(orders, OrderPanelActions())
                                },
                                side = {
                                    // Mirrors GamePlayScreen.kt's side() structure verbatim.
                                    if (LocalPortraitHud.current) {
                                        val outerPad = LocalEdgePad.current
                                        val unitPad = EdgePad(left = outerPad.left, top = outerPad.top, bottom = outerPad.bottom)
                                        val readyPad = EdgePad(right = outerPad.right, bottom = outerPad.bottom)
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Box(Modifier.weight(1f)) {
                                                CompositionLocalProvider(LocalEdgePad provides unitPad) {
                                                    UnitColumn(
                                                        orders,
                                                        ShippedMap.start,
                                                        sheetOpen = true,
                                                        onOrders = {},
                                                        onSelect = {},
                                                        modifier = Modifier.fillMaxWidth(),
                                                    )
                                                }
                                            }
                                            CompositionLocalProvider(LocalEdgePad provides readyPad) {
                                                ReadyFab(orders, enabled = true, onReady = {})
                                            }
                                        }
                                    } else {
                                        Column(Modifier.fillMaxHeight().width(IntrinsicSize.Max)) {
                                            UnitColumn(
                                                orders,
                                                ShippedMap.start,
                                                sheetOpen = true,
                                                onOrders = {},
                                                onSelect = {},
                                                modifier = Modifier.fillMaxWidth().weight(1f),
                                            )
                                            ReadyFab(orders, enabled = true, onReady = {}, modifier = Modifier.fillMaxWidth())
                                        }
                                    }
                                },
                                sidePanel = {
                                    OrdersSheet(orders, OrderPanelActions(), onClose = {})
                                },
                            )
                        }
                    }
                }
                mainClock.advanceTimeBy(500)
                waitForIdle()
                val topBar = boundsOf("top-bar")
                val phaseLabel = boundsOf("phase-label", useUnmergedTree = true)
                val hideHud = boundsOf("btn:hide-hud")
                val scoresBtn = boundsOf("btn:scores")
                val topAction = boundsOf("test:top-action")
                val startCard = boundsOf("test:start-card")
                val promptPill = boundsOf("prompt-pill")
                val sidePanel = boundsOf("sheet:orders")
                val rail = boundsOf("rail")
                val menu = boundsOf("btn:menu")
                val ready = boundsOf("btn:ready")
                val ordersHandle = boundsOf("orders-handle")

                for ((tag, rect) in listOf(
                    "top-bar" to topBar,
                    "phase-label" to phaseLabel,
                    "btn:hide-hud" to hideHud,
                    "btn:scores" to scoresBtn,
                    "test:top-action" to topAction,
                    "test:start-card" to startCard,
                    "prompt-pill" to promptPill,
                    "sheet:orders" to sidePanel,
                    "rail" to rail,
                    "btn:menu" to menu,
                    "btn:ready" to ready,
                    "orders-handle" to ordersHandle,
                )) {
                    assertInsideScreen(case, tag, rect, size)
                }

                assertTrue(hideHud.bottom <= topBar.bottom + 1f, "$case: btn:hide-hud overhangs top-bar ($hideHud vs $topBar)")
                assertTrue(scoresBtn.bottom <= topBar.bottom + 1f, "$case: btn:scores overhangs top-bar ($scoresBtn vs $topBar)")
                assertTrue(!menu.overlaps(hideHud) && !menu.overlaps(scoresBtn), "$case: menu overlaps a top-bar control")
                for (tag in listOf("bar-armies", "bar-fleets", "bar-centres")) {
                    val count = boundsOf(tag, useUnmergedTree = true)
                    assertInsideScreen(case, tag, count, size)
                }
                assertTrue(rail.height <= 68f * densityValue, "$case: bottom bar too tall: ${rail.height / densityValue} dp")
                assertTrue(topAction.width >= 120f * densityValue, "$case: topAction crushed to ${topAction.width / densityValue} dp")
                assertTrue(topBar.bottom <= topAction.top + 1f, "$case: top-bar overlaps top-action ($topBar vs $topAction)")
                assertTrue(topAction.bottom <= startCard.top + 1f, "$case: top-action overlaps start-card ($topAction vs $startCard)")
                assertTrue(promptPill.bottom <= sidePanel.top + 1f, "$case: bottomLine overlaps sidePanel ($promptPill vs $sidePanel)")
                assertTrue(sidePanel.bottom <= rail.top + 1f, "$case: sidePanel overlaps bottom bar ($sidePanel vs $rail)")
                assertTapTarget(case, "btn:hide-hud", hideHud)
                assertTapTarget(case, "btn:scores", scoresBtn)
                assertTapTarget(case, "btn:menu", menu)
                assertTapTarget(case, "btn:ready", ready)
                assertTapTarget(case, "orders-handle", ordersHandle)
            }
        }
    }

    @Test
    fun onlinePortraitHudPreservesInsetAndButtonTaps() {
        val sizes = listOf(360 to 1f, 360 to 1.15f, 360 to 2f, 320 to 1f, 411 to 1f)
        for ((width, fontScale) in sizes) for (mirrored in listOf(false, true)) {
            val size = Size(width * densityValue, 1480f)
            val compact = width == 360 && fontScale <= 1.15f
            val case = "online portrait, width=$width, fontScale=$fontScale, mirrored=$mirrored"
            var openedScores = false
            var openedMenu = false
            var hidden = false
            runSkikoComposeUiTest(size, Density(densityValue, fontScale)) {
                setContent {
                    CompositionLocalProvider(LocalTestInsets provides WindowInsets(top = 56)) {
                        AppTheme {
                            GameScreen(
                                GameUiState.Ready("g1", ShippedMap.start),
                                Modifier.fillMaxSize(),
                                onHome = {},
                                onHudHidden = { hidden = it },
                                scores = true,
                                scoresOpen = false,
                                onScoresOpen = { openedScores = it },
                                menuOpen = false,
                                onMenuOpen = { openedMenu = it },
                                mirrored = mirrored,
                                topAction = {
                                    Box(Modifier.fillMaxWidth().heightIn(min = HudGrid.ROW).testTag("test:top-action"))
                                },
                            )
                        }
                    }
                }
                val bar = boundsOf("top-bar")
                val action = boundsOf("test:top-action")
                val scores = boundsOf("btn:scores")
                val menu = boundsOf("btn:menu")
                val hide = boundsOf("btn:hide-hud")
                val phase = boundsOf("phase-label", useUnmergedTree = true)
                assertTrue(bar.top >= 55f, "$case: HUD covered the top inset")
                assertTrue(scores.top >= bar.top - 1f && scores.bottom <= bar.bottom + 1f, "$case: scores outside the bar")
                assertTrue(action.top >= bar.bottom - 1f, "$case: status overlaps the bar")
                val power = boundsOf("power-badge", useUnmergedTree = true)
                val centres = boundsOf("bar-centres", useUnmergedTree = true)
                val armies = boundsOf("bar-armies", useUnmergedTree = true)
                val fleets = boundsOf("bar-fleets", useUnmergedTree = true)
                if (compact) {
                    val maxHeight = if (fontScale == 1f) 130f else 136f
                    val height = (action.bottom - bar.top) / densityValue
                    assertTrue(height <= maxHeight, "$case: compact header is $height dp")
                }
                if (width == 360 && fontScale == 1f) {
                    assertTrue(phase.bottom <= power.top + 1f, "$case: date must sit above the country")
                    assertTrue(power.right <= centres.left + 1f, "$case: centres must follow the country")
                    assertTrue(centres.right <= armies.left + 1f, "$case: armies must follow centres")
                    assertTrue(armies.right <= fleets.left + 1f, "$case: fleets must follow armies")
                    for ((tag, count) in listOf("centres" to centres, "armies" to armies, "fleets" to fleets)) {
                        assertTrue(kotlin.math.abs(count.center.y - power.center.y) <= densityValue,
                            "$case: $tag is on a different row from the country")
                    }
                    for ((tag, button) in listOf("eye" to hide, "menu" to menu)) {
                        assertTrue(kotlin.math.abs(button.center.y - bar.center.y) <= 2f * densityValue,
                            "$case: $tag is not centered over both rows")
                    }
                }
                assertTrue(centres.left >= scores.left - 1f && centres.right <= scores.right + 1f &&
                    centres.top >= scores.top - 1f && centres.bottom <= scores.bottom + 1f,
                    "$case: the centres count is outside its score tap target")
                assertTrue(if (mirrored) menu.right <= hide.left + 1f else hide.right <= menu.left + 1f,
                    "$case: menu must sit nearer the edge than the eye")
                for ((tag, rect) in listOf("date" to phase, "country" to power, "centres" to centres,
                    "armies" to armies, "fleets" to fleets, "eye" to hide, "menu" to menu)) {
                    assertInsideScreen(case, tag, rect, size)
                }
                val phaseLayout = mutableListOf<TextLayoutResult>()
                onNodeWithTag("phase-label", useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(phaseLayout) }
                assertTrue(!phaseLayout.single().hasVisualOverflow, "$case: phase label is truncated")
                assertTrue(!scores.overlaps(menu) && !scores.overlaps(hide), "$case: scores overlaps a control")
                for ((tag, rect) in listOf("btn:scores" to scores, "btn:menu" to menu, "btn:hide-hud" to hide)) {
                    assertTapTarget(case, tag, rect)
                }
                onNodeWithTag("btn:scores").performTouchInput { click(centres.center - scores.topLeft) }
                runOnIdle { assertTrue(openedScores, "$case: scores did not open") }
                onNodeWithTag("btn:menu").performTouchInput { click() }
                runOnIdle { assertTrue(openedMenu, "$case: menu did not open") }
                onNodeWithTag("btn:hide-hud").performTouchInput { click() }
                runOnIdle { assertTrue(hidden, "$case: hide did not fire") }
            }
        }
    }

    @Test
    fun menuPopupOpensBelowTopMenuButtonAndStatusInPortrait() {
        for ((name, size) in portraitScreens) {
            runPortrait(size, "ru") {
                val case = "MenuPopup $name"
                setContent {
                    AppAccessibility(MemoryAppSettings()) {
                        AppTheme {
                            GameScreen(
                                GameUiState.Ready("g1", ShippedMap.start),
                                Modifier.fillMaxSize(),
                                onHome = {},
                                onRules = {},
                                onSettings = {},
                                menuOpen = true,
                                topAction = {
                                    Glass(Modifier.fillMaxWidth().heightIn(min = HudGrid.ROW).testTag("test:top-action")) {
                                        Text("Status 1/7 · 12:34", modifier = Modifier.padding(8.dp))
                                    }
                                },
                            )
                        }
                    }
                }
                mainClock.advanceTimeBy(500)
                waitForIdle()
                val menuSheet = boundsOf("sheet:menu")
                val menuBtn = boundsOf("btn:menu")
                val topAction = boundsOf("test:top-action")
                assertInsideScreen(case, "sheet:menu", menuSheet, size)
                onNodeWithTag("rail").assertDoesNotExist()
                assertTrue(menuBtn.bottom <= topAction.top + 1f, "$case: menu button overlaps status ($menuBtn vs $topAction)")
                assertTrue(menuSheet.top >= topAction.bottom - 1f, "$case: menu panel overlaps status ($menuSheet vs $topAction)")
                assertTrue(kotlin.math.abs(menuSheet.right - menuBtn.right) <= 1f, "$case: menu panel and button use different right edges")
            }
        }
    }

    @Test
    fun gameScreenWithResultsStripFitsInPortrait() {
        val advance = CoreJson.decodeFromString(AdvanceDto.serializer(), Fixtures.read("advance_classical_england_s1901m.json"))
        val powers = ShippedMap.model.json.powers.keys.toList()
        val results = TurnResultsModel.from(advance.phases, ShippedMap.start.human, powers)
        val view = ResultsView.of(results, advance.phases, ShippedMap.start, ShippedMap.start.human)

        for ((name, size) in portraitScreens) for (locale in listOf("en", "ru")) {
            runPortrait(size, locale) {
                val case = "ResultsStrip $name $locale"
                setContent {
                    AppAccessibility(MemoryAppSettings()) {
                        AppTheme {
                            GameScreen(
                                GameUiState.Ready("g1", ShippedMap.start),
                                Modifier.fillMaxSize(),
                                onHome = {},
                                onRules = {},
                                onSettings = {},
                                bottomLine = {
                                    ResultsStrip(
                                        view,
                                        powers,
                                        ShippedMap.model.powerColors,
                                        onPart = {},
                                        onFilter = {},
                                        onStep = {},
                                        onNext = {},
                                        onOrderChoose = {},
                                    )
                                },
                            )
                        }
                    }
                }
                mainClock.advanceTimeBy(500)
                waitForIdle()
                val strip = boundsOf(RESULTS_PANEL_TAG)
                val next = boundsOf(RESULTS_NEXT_TAG)
                val menu = boundsOf("btn:menu")
                for ((tag, rect) in listOf(
                    RESULTS_PANEL_TAG to strip,
                    RESULTS_NEXT_TAG to next,
                    "btn:menu" to menu,
                )) {
                    assertInsideScreen(case, tag, rect, size)
                }
                onNodeWithTag("rail").assertDoesNotExist()
                assertTrue(kotlin.math.abs(strip.bottom - size.height) <= 1f, "$case: results strip leaves a bottom gap ($strip)")
                assertTapTarget(case, RESULTS_NEXT_TAG, next)
                assertTapTarget(case, "btn:menu", menu)
            }
        }
    }
}
