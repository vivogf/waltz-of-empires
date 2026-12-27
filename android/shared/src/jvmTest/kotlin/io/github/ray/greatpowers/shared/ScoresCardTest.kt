package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.powerNameKey
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.ClassicalTutorialFakeEngine
import io.github.ray.greatpowers.shared.testing.fixtureVariants
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.BUILD_COUNT_TAG
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.GreatPowersApp
import io.github.ray.greatpowers.shared.ui.HomeStateHolder
import io.github.ray.greatpowers.shared.ui.HudPrefs
import io.github.ray.greatpowers.shared.ui.LocalHudPrefs
import io.github.ray.greatpowers.shared.ui.LocalTestInsets
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.Overlay
import io.github.ray.greatpowers.shared.ui.RESULTS_NEXT_TAG
import io.github.ray.greatpowers.shared.ui.RESULTS_PANEL_TAG
import io.github.ray.greatpowers.shared.ui.ScoresCard
import io.github.ray.greatpowers.shared.ui.TutorialStateHolder
import io.github.ray.greatpowers.shared.ui.newGameConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The power scores card: a tap on the top bar's centre count (`btn:scores`, a 48 dp tap cell
 * over the 32 dp bar) opens a glass table of every power under the bar on its side
 * (`scores-card`, one `scores-row:<Nation>` each); a second tap, Back, a map tap outside it,
 * the menu, the orders sheet and hiding the HUD close it (in the app a tap outside the card,
 * on the map or another control, only closes it, as for the menu). Each row reads whole to TalkBack. At
 * font ×2 it keeps inside the overlay-safe area under the top row, scrolls to its last row and
 * cuts or ellipsizes no text.
 */
@OptIn(ExperimentalTestApi::class)
class ScoresCardTest {
    private val classical = fixtureVariants().single { it.id == "classical" }

    private fun ComposeUiTest.open(
        scenario: String = "f-start",
        prefs: HudPrefs = HudPrefs(),
        insets: WindowInsets? = null,
        rtl: Boolean = false,
        scope: CoroutineScope,
    ): GameStateHolder {
        val game = GameStateHolder(GameRepository(ScenarioFakeEngine()), scope, settings = MemoryAppSettings(false)).apply { pickGuardMs = 0 }
        if (scenario == "f-start") game.newGame(newGameConfig("England", "normal", seed = 1)) else game.load(Scenarios.save(scenario))
        setContent {
            CompositionLocalProvider(
                LocalHudPrefs provides prefs,
                LocalTestInsets provides insets,
                LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
            ) {
                MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) } }
            }
        }
        settle(game)
        return game
    }

    private fun ComposeUiTest.settle(game: GameStateHolder) {
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null && (game.state.value as? GameUiState.Ready)?.soloScs != null }
        waitForIdle()
    }

    private fun scoped(block: (CoroutineScope) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            block(scope)
        } finally {
            scope.cancel()
        }
    }

    private fun ComposeUiTest.has(tag: String): Boolean = onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.bounds(tag: String): Rect = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.tap(tag: String) {
        onNodeWithTag(tag).performClick()
        waitForIdle()
    }

    /** The rows' nations, top to bottom. */
    private fun ComposeUiTest.rows(): List<String> =
        onAllNodes(SemanticsMatcher("scores row") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("scores-row:") == true })
            .fetchSemanticsNodes().sortedBy { it.positionInRoot.y }.map { it.config[SemanticsProperties.TestTag].removePrefix("scores-row:") }

    private fun ComposeUiTest.description(tag: String): String =
        onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString(" ")

    private fun ComposeUiTest.text(tag: String): String =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty()

    @Test
    fun theCountOpensEveryPowerAndASecondTapClosesIt() = runAt(TestScreen.PHONE) {
        scoped { scope ->
            open(scope = scope)
            assertFalse(has("scores-card"))
            tap("btn:scores")
            waitUntilAtLeastOneExists(hasTestTag("scores-card"), 5_000)
            // Russia leads with 4 centres; the six 3-centre powers follow by name.
            assertEquals(listOf("Russia", "Austria", "England", "France", "Germany", "Italy", "Turkey"), rows())
            assertEquals("To win: 18 centres", text("scores-title"))
            assertEquals("15", text("scores-to-win:England"))
            assertFalse(has("scores-adjust:England"), "an adjustment column outside the Adjustment phase")
            tap("btn:scores")
            waitUntilDoesNotExist(hasTestTag("scores-card"), 5_000)
        }
    }

    @Test fun theCountIsA48dpButtonOverTheBar() = countButton(rtl = false)

    /** Right to left the bar starts on the right: the count still has a full tap target. */
    @Test fun theCountIsA48dpButtonOverTheBarRightToLeft() = countButton(rtl = true)

    private fun countButton(rtl: Boolean) = runAt(TestScreen.PHONE) {
        scoped { scope ->
            open(rtl = rtl, scope = scope)
            val d = TestScreen.PHONE.density.density
            val button = onNodeWithTag("btn:scores").fetchSemanticsNode()
            val cell = button.boundsInRoot
            assertTrue(cell.width >= 48 * d - 0.5f && cell.height >= 48 * d - 0.5f, "tap cell $cell")
            assertEquals(Role.Button, button.config[SemanticsProperties.Role])
            assertTrue(button.config[SemanticsProperties.ContentDescription].single().contains("3 of 18"), "${button.config[SemanticsProperties.ContentDescription]}")
            val count = bounds("bar-centres")
            assertTrue(cell.left <= count.left + 0.5f && cell.right >= count.right - 0.5f &&
                cell.top <= count.top + 0.5f && cell.bottom >= count.bottom - 0.5f,
                "cell $cell does not cover the count $count")
            assertFalse(cell.overlaps(bounds("btn:hide-hud")), "the cell $cell takes the hide button's ${bounds("btn:hide-hud")}")
        }
    }

    @Test fun rowsReadWholeInEnglish() = rowsReadWhole(
        "en",
        start = mapOf(
            "England" to "England (you): 3 centres, 3 units, 15 to win",
            "Russia" to "Russia: 4 centres, 4 units, 14 to win",
        ),
        adjustment = mapOf(
            "Austria" to "Austria (you): 2 centres, 4 units, 16 to win, 2 disbands",
            "Italy" to "Italy: 4 centres, 3 units, 14 to win, 1 build",
            "England" to "England: 3 centres, 3 units, 15 to win",
        ),
    )

    @Test fun rowsReadWholeInRussian() = rowsReadWhole(
        "ru",
        start = mapOf(
            "England" to "Англия (вы): 3 центра, 3 отряда, до победы 15",
            "Russia" to "Россия: 4 центра, 4 отряда, до победы 14",
        ),
        adjustment = mapOf(
            "Austria" to "Австрия (вы): 2 центра, 4 отряда, до победы 16, 2 роспуска",
            "Italy" to "Италия: 4 центра, 3 отряда, до победы 14, 1 постройка",
            "England" to "Англия: 3 центра, 3 отряда, до победы 15",
        ),
    )

    private fun rowsReadWhole(locale: String, start: Map<String, String>, adjustment: Map<String, String>) {
        runAt(TestScreen.PHONE, locale) {
            scoped { scope ->
                open(scope = scope)
                tap("btn:scores")
                for ((nation, want) in start) assertEquals(want, description("scores-row:$nation"))
            }
        }
        // F-DISBAND, Fall 1901 Adjustment: Austria (the human) disbands 2, Italy builds 1.
        runAt(TestScreen.PHONE, locale) {
            scoped { scope ->
                open("f-disband", scope = scope)
                tap("btn:scores")
                for ((nation, want) in adjustment) assertEquals(want, description("scores-row:$nation"))
                assertEquals("\u22122", text("scores-adjust:Austria"))
                assertEquals("+1", text("scores-adjust:Italy"))
                assertEquals("", text("scores-adjust:England"))
            }
        }
    }

    @Test
    fun anEliminatedPowerIsAGreyRowWithADash() = listOf("en" to "Italy: eliminated", "ru" to "Италия: вне игры").forEach { (locale, want) ->
        runAt(TestScreen.PHONE, locale) {
            val start = CoreJson.decodeFromString(
                StateDto.serializer(),
                Json.parseToJsonElement(Scenarios.read("f-start.load.json")).jsonObject.getValue("state").toString(),
            )
            val s = start.copy(
                units = start.units.filter { it.nation != "Italy" },
                supplyCenters = start.supplyCenters.filterValues { it != "Italy" },
                scCounts = start.scCounts + ("Italy" to 0),
            )
            setContent { MaterialTheme { ScoresCard(s, classical.nations, 18, emptyMap()) } }
            waitForIdle()
            assertEquals(want, description("scores-row:Italy"))
            assertEquals("\u2014", text("scores-to-win:Italy"))
            assertEquals("Italy", rows().last())
        }
    }

    @Test
    fun backAndAMapTapOutsideCloseTheCard() = runAt(TestScreen.PHONE) {
        scoped { scope ->
            val repo = GameRepository(ScenarioFakeEngine())
            val game = GameStateHolder(repo, scope, settings = MemoryAppSettings(false)).apply { pickGuardMs = 0 }
            val navigator = AppNavigator()
            game.newGame(newGameConfig("England", "normal", seed = 1))
            navigator.setMode(AppMode.Game)
            setContent { GreatPowersApp(HomeStateHolder(repo, scope), navigator, game = game) }
            settle(game)
            tap("btn:scores")
            assertTrue(has("scores-card"))
            assertEquals(Overlay.Scores, navigator.top)
            runOnIdle { assertTrue(navigator.back()) }
            waitUntilDoesNotExist(hasTestTag("scores-card"), 5_000)
            assertEquals(AppMode.Game, navigator.mode, "Back left the game")
            // A tap on the map beside the card closes it and selects nothing.
            tap("btn:scores")
            assertTrue(has("scores-card"))
            val card = bounds("scores-card")
            val rail = bounds("rail")
            onRoot().performTouchInput { click(Offset((card.right + rail.left) / 2f, card.center.y)) }
            waitUntilDoesNotExist(hasTestTag("scores-card"), 5_000)
            assertNull(game.selected.value, "the closing tap selected a province")
            // The second tap of the count closes it as well.
            tap("btn:scores")
            assertTrue(has("scores-card"))
            tap("btn:scores")
            waitUntilDoesNotExist(hasTestTag("scores-card"), 5_000)
            assertTrue(navigator.nav.value.overlays.isEmpty(), "${navigator.nav.value.overlays}")
        }
    }

    /**
     * In the app the card is a dismissable overlay, like the menu: while it is open, a tap on
     * another HUD control (the menu button, Ready) only closes the card; the next tap acts.
     */
    @Test
    fun inTheAppATapOnAnotherControlOnlyClosesTheCard() = runAt(TestScreen.PHONE) {
        scoped { scope ->
            val engine = ScenarioFakeEngine()
            val repo = GameRepository(engine)
            val game = GameStateHolder(repo, scope, settings = MemoryAppSettings(false)).apply { pickGuardMs = 0 }
            val navigator = AppNavigator()
            game.newGame(newGameConfig("England", "normal", seed = 1))
            navigator.setMode(AppMode.Game)
            setContent { GreatPowersApp(HomeStateHolder(repo, scope), navigator, game = game) }
            settle(game)
            tap("btn:scores")
            assertTrue(has("scores-card"))
            tap("btn:menu")
            waitUntilDoesNotExist(hasTestTag("scores-card"), 5_000)
            assertFalse(has("sheet:menu"), "the closing tap also opened the menu")
            tap("btn:menu")
            assertTrue(has("sheet:menu"))
            tap("btn:menu")
            waitUntilDoesNotExist(hasTestTag("sheet:menu"), 5_000)
            tap("btn:scores")
            assertTrue(has("scores-card"))
            tap("btn:ready")
            waitUntilDoesNotExist(hasTestTag("scores-card"), 5_000)
            assertEquals(0, engine.advanceCalls, "the closing tap also ended the turn")
            assertFalse(has("ready-confirm"), "the closing tap also asked to end the turn")
        }
    }

    /**
     * A card opened during the last turn's animation closes when the game ends: the results'
     * Next and then New game act on their first tap.
     */
    @Test
    fun theCardClosesWhenTheGameEnds() = runAt(TestScreen.PHONE) {
        scoped { scope ->
            val repo = GameRepository(ScenarioFakeEngine())
            val game = GameStateHolder(repo, scope, settings = MemoryAppSettings(true)).apply {
                pickGuardMs = 0
                manualAnimTime = 0
            }
            val navigator = AppNavigator(AppMode.Game)
            game.load(Scenarios.save("f-cap"))
            setContent { GreatPowersApp(HomeStateHolder(repo, scope), navigator, game = game) }
            settle(game)
            tap("btn:ready")
            tap("btn:ready-confirm")
            waitUntil(timeoutMillis = 10_000) { game.playback.value != null }
            waitUntilAtLeastOneExists(hasTestTag("btn:skip-anim"), 5_000)
            tap("btn:scores")
            assertTrue(has("scores-card"))
            // The animation ends by itself.
            runOnIdle { game.finishAnimation() }
            waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
            waitForIdle()
            assertFalse(has("scores-card"), "the card stays over the finished game")
            assertTrue(Overlay.Scores !in navigator.nav.value.overlays, "${navigator.nav.value.overlays}")
            tap(RESULTS_NEXT_TAG)
            waitUntilAtLeastOneExists(hasTestTag("btn:new-game"), 5_000)
            tap("btn:new-game")
            waitUntilAtLeastOneExists(hasTestTag("sheet:newgame"), 5_000)
        }
    }

    @Test fun theBottomLineKeepsClearOfTheLastRowPhoneEn() = bottomLine(TestScreen.PHONE, "en")
    @Test fun theBottomLineKeepsClearOfTheLastRowPhoneRu() = bottomLine(TestScreen.PHONE, "ru")
    @Test fun theBottomLineKeepsClearOfTheLastRowShortEn() = bottomLine(TestScreen.SHORT, "en")
    @Test fun theBottomLineKeepsClearOfTheLastRowShortRu() = bottomLine(TestScreen.SHORT, "ru")

    /**
     * Font ×2: the build count line (F-DISBAND, Adjustment) and the order line of a selected
     * unit (F-START, London; on the short screen the line gives way to the fan) leave the card's
 * last row clear once it is scrolled to.
     */
    private fun bottomLine(screen: TestScreen, locale: String) {
        for ((scenario, lineTag) in listOf("f-disband" to BUILD_COUNT_TAG, "f-start" to "order-line-glass")) {
            runAt(screen, locale, fontScale = 2f) {
                scoped { scope ->
                    val game = open(scenario, scope = scope)
                    if (scenario == "f-start") {
                        runOnIdle { game.select("lon") }
                        waitUntil(timeoutMillis = 5_000) { game.orders.value.selected == "lon" }
                        waitForIdle()
                        // On the short screen the order line gives way to the fan at this size.
                        if (screen == TestScreen.SHORT) assertFalse(has(lineTag)) else assertTrue(has(lineTag))
                        if (!has(lineTag)) return@scoped
                    }
                    tap("btn:scores")
                    waitUntilAtLeastOneExists(hasTestTag("scores-card"), 5_000)
                    val last = rows().last()
                    onNodeWithTag("scores-row:$last").performScrollTo()
                    waitForIdle()
                    val row = bounds("scores-row:$last")
                    val line = bounds(lineTag)
                    val at = "$screen $locale ×2 $scenario: last row $row, card ${bounds("scores-card")}, line $line"
                    assertTrue(row.bottom <= line.top + 0.5f, "$at: the line covers the last row")
                    assertTrue(bounds("scores-card").bottom <= line.top + 0.5f, "$at: the card runs under the line")
                }
            }
        }
    }
    /**
     * The bare game screen (no app navigator, so no outside-tap layer): the menu, the orders
     * sheet and the card close one another, and hiding the HUD closes the card.
     */
    @Test
    fun onTheBareGameScreenTheMenuTheOrdersSheetAndHidingTheHudCloseTheCard() = runAt(TestScreen.PHONE) {
        scoped { scope ->
            val game = open(scope = scope)
            tap("btn:scores")
            tap("btn:menu")
            assertTrue(has("sheet:menu"))
            waitUntilDoesNotExist(hasTestTag("scores-card"), 5_000)
            tap("btn:menu")
            waitUntilDoesNotExist(hasTestTag("sheet:menu"), 5_000)
            // The card opened from the count closes the menu too.
            tap("btn:menu")
            tap("btn:scores")
            assertTrue(has("scores-card"))
            waitUntilDoesNotExist(hasTestTag("sheet:menu"), 5_000)
            // The orders sheet and the card take turns in the same way.
            tap("orders-handle")
            assertTrue(game.sheetOpen.value)
            waitUntilDoesNotExist(hasTestTag("scores-card"), 5_000)
            tap("btn:scores")
            assertTrue(has("scores-card"))
            waitUntil(timeoutMillis = 5_000) { !game.sheetOpen.value }
            // Hidden, the HUD takes the card along; shown again, it stays closed.
            tap("btn:hide-hud")
            assertFalse(has("scores-card"))
            tap("btn:show-hud")
            assertFalse(has("scores-card"))
            assertTrue(has("btn:scores"))
        }
    }

    @Test
    fun theTutorialHasNoScoresButton() = runAt(TestScreen.PHONE) {
        scoped { scope ->
            val repo = GameRepository(ClassicalTutorialFakeEngine())
            val home = HomeStateHolder(repo, scope)
            val settings = MemoryAppSettings(false)
            val tutorial = TutorialStateHolder(repo, scope, settings).apply { game.pickGuardMs = 0 }
            setContent { GreatPowersApp(home, AppNavigator(), game = GameStateHolder(repo, scope, settings = settings), settings = settings, tutorial = tutorial) }
            home.load()
            waitUntilAtLeastOneExists(hasTestTag("btn:tutorial"), 5_000)
            onNodeWithTag("btn:tutorial").performClick()
            waitUntilAtLeastOneExists(hasTestTag("coach-mark"), 10_000)
            waitForIdle()
            assertTrue(has("bar-centres"))
            assertFalse(has("btn:scores"), "the tutorial's coach marks point at the frame; the count stays a plain count")
        }
    }

    @Test fun largeTextOnAPhoneInRussian() = largeText(TestScreen.PHONE, "ru")
    @Test fun largeTextOnAPhoneInEnglish() = largeText(TestScreen.PHONE, "en")
    @Test fun largeTextOnAShortScreenInRussian() = largeText(TestScreen.SHORT, "ru")
    @Test fun largeTextOnAShortScreenInEnglish() = largeText(TestScreen.SHORT, "en")

    /**
     * Font ×2 with seven powers and a 24 dp cutout inset on the left: the card lies inside the
     * overlay-safe area, under the top row and beside the rail; its texts wrap, never cut or
     * ellipsized; the last row scrolls fully into the card.
     */
    private fun largeText(screen: TestScreen, locale: String) = runAt(screen, locale, fontScale = 2f) {
        scoped { scope ->
            val d = screen.density.density
            open(insets = WindowInsets(left = 24.dp), scope = scope)
            tap("btn:scores")
            waitUntilAtLeastOneExists(hasTestTag("scores-card"), 5_000)
            val root = onRoot().fetchSemanticsNode().boundsInRoot
            val card = bounds("scores-card")
            val under = maxOf(bounds("top-bar-glass").bottom, bounds("btn:scores").bottom)
            val at = "$screen $locale ×2: card $card"
            assertTrue(card.left >= 24 * d - 0.5f, "$at: in the cutout inset")
            assertTrue(card.top >= under - 0.5f, "$at: over the top row (ends at $under)")
            assertTrue(card.bottom <= root.bottom + 0.5f, "$at: below the screen $root")
            assertTrue(card.right <= bounds("rail").left + 0.5f, "$at: over the rail ${bounds("rail")}")
            val cut = mutableListOf<String>()
            fun walk(n: SemanticsNode) {
                textLayout(n)?.let { l -> problem(n, l, card)?.let { cut += it } }
                n.children.forEach(::walk)
            }
            walk(onNodeWithTag("scores-card", useUnmergedTree = true).fetchSemanticsNode())
            assertTrue(cut.isEmpty(), "$at: texts not shown in full:\n" + cut.joinToString("\n"))
            val last = rows().last()
            onNodeWithTag("scores-row:$last").performScrollTo()
            waitForIdle()
            val row = onNodeWithTag("scores-row:$last").fetchSemanticsNode()
            val shown = row.boundsInRoot
            assertTrue(shown.top >= card.top - 0.5f && shown.bottom <= card.bottom + 0.5f, "$at: last row $shown")
            assertEquals(row.size.height.toFloat(), shown.height, 1f, "$at: last row clipped")
        }
    }

    @Test fun oneLinePerPowerAtLargeTextOnAPhoneInEnglish() = oneLinePerPower("en")
    @Test fun oneLinePerPowerAtLargeTextOnAPhoneInRussian() = oneLinePerPower("ru")

    /**
     * Font ×2 on a common FHD+ landscape phone (914 × 411 dp, the emulator's): the title, the
     * column heads and every power keep to one line each, the numbers beside the name, in a
     * Movement phase (three columns) and an Adjustment phase (four); the card keeps to at most
     * 45 % of the map beside the rail.
     */
    private fun oneLinePerPower(locale: String) {
        for (scenario in listOf("f-start", "f-disband")) {
            runAt(TestScreen.LARGE, locale, fontScale = 2f) {
                scoped { scope ->
                    open(scenario, scope = scope)
                    tap("btn:scores")
                    waitUntilAtLeastOneExists(hasTestTag("scores-card"), 5_000)
                    val d = TestScreen.LARGE.density.density
                    // One line of body text at ×2: 22 sp line height.
                    val line = 22f * 2f * d
                    val at = "LARGE $locale ×2 $scenario"
                    val card = bounds("scores-card")
                    val map = onRoot().fetchSemanticsNode().boundsInRoot.width - bounds("rail").width
                    assertTrue(card.width <= map * 0.45f + 0.5f, "$at: card ${card.width / d} dp wide, map ${map / d} dp")
                    assertTrue(bounds("scores-title").height <= line * 1.2f, "$at: the title takes ${bounds("scores-title").height / line} lines")
                    assertTrue(bounds("scores-head").height <= line * 1.2f, "$at: the column heads take ${bounds("scores-head").height / line} lines")
                    // The rows' whole heights: those scrolled out of the card count too.
                    fun height(tag: String) = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().size.height.toFloat()
                    val tall = rows().map { it to height("scores-row:$it") }.filter { (_, h) -> h > line * 1.2f }
                    assertTrue(tall.isEmpty(), "$at: card ${card.width / d} dp; rows on more than one line: ${tall.map { (n, h) -> "$n ${h / line}" }}")
                    println("$at: card ${card.width / d} x ${card.height / d} dp, rows " + rows().joinToString { "$it ${onNodeWithTag("scores-row:$it").fetchSemanticsNode().size.height / d}" } + " dp")
                    val shot = java.io.File("build/scores-shots/large-x2-$locale-$scenario.png").apply { parentFile.mkdirs() }
                    javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", shot)
                    for (nation in rows()) {
                        onNodeWithTag("scores-row:$nation").performScrollTo()
                        waitForIdle()
                        val row = bounds("scores-row:$nation")
                        val centres = bounds("scores-centres:$nation")
                        assertTrue(centres.top < row.top + line / 2, "$at: $nation's numbers $centres under its name, row $row")
                    }
                }
            }
        }
    }

    @Test fun theLongestNamesOfEveryMapWrapWholeInEnglish() = longestNames("en")
    @Test fun theLongestNamesOfEveryMapWrapWholeInRussian() = longestNames("ru")

    /**
     * Every map's powers in the card at font ×2, the longest name the human's, in the narrowest
     * room the card gets (the short screen's) and on the FHD+ phone: no text ends in an
     * ellipsis or breaks inside a word.
     */
    private fun longestNames(locale: String) {
        val dir = java.io.File((ScoresCardTest::class.java.getResource("/scores/scores_classical.json") ?: error("no scores fixtures")).toURI()).parentFile
        for (room in listOf(300.dp, 412.dp)) {
            runAt(TestScreen.LARGE, locale, fontScale = 2f) {
                var variant by mutableStateOf(fixtureVariants().first())
                var human by mutableStateOf("")
                setContent {
                    MaterialTheme {
                        Box(Modifier.width(room)) {
                            val v = variant
                            val s = Json.parseToJsonElement(java.io.File(dir, "scores_${v.id}.json").readText()).jsonObject.getValue("states").jsonArray.last()
                            val state = CoreJson.decodeFromJsonElement(StateDto.serializer(), s).copy(human = human)
                            ScoresCard(state, v.nations, v.soloSCs, emptyMap(), Modifier.widthIn(max = room))
                        }
                    }
                }
                for (v in fixtureVariants()) {
                    variant = v
                    val names = v.nations.associateWith { n -> powerNameOf(n, locale) }
                    human = names.maxBy { it.value.length }.key
                    waitForIdle()
                    val card = bounds("scores-card")
                    val cut = mutableListOf<String>()
                    fun walk(n: SemanticsNode) {
                        textLayout(n)?.let { l -> problem(n, l, card)?.let { cut += it } }
                        n.children.forEach(::walk)
                    }
                    walk(onNodeWithTag("scores-card", useUnmergedTree = true).fetchSemanticsNode())
                    assertTrue(cut.isEmpty(), "${v.id} $locale ×2 in $room: texts not shown in full:\n" + cut.joinToString("\n"))
                }
            }
        }
    }

    /** The power's name in [locale] from the strings file (as `power_<Nation>` holds it). */
    private fun powerNameOf(nation: String, locale: String): String {
        val dir = if (locale == "ru") "values-ru" else "values"
        val xml = java.io.File("src/commonMain/composeResources/$dir/strings.xml").readText()
        return Regex("<string name=\"${Regex.escape(powerNameKey(nation))}\">([^<]*)</string>").find(xml)?.groupValues?.get(1) ?: nation
    }
    private fun textLayout(n: SemanticsNode): TextLayoutResult? {
        val get = n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action ?: return null
        val l = mutableListOf<TextLayoutResult>()
        return if (get(l) && l.isNotEmpty()) l[0] else null
    }

    /** Why the text of [n] is not shown in full (scrolled out of the [card] is fine), or null. */
    private fun problem(n: SemanticsNode, layout: TextLayoutResult, card: Rect): String? {
        val text = layout.layoutInput.text.text
        val last = layout.lineCount - 1
        val ellipsis = (0..last).any { layout.isLineEllipsized(it) }
        val brokenWord = (0 until last).any {
            val e = layout.getLineEnd(it)
            e in 1 until text.length && text[e - 1].isLetterOrDigit() && text[e].isLetterOrDigit()
        }
        val shownEnd = layout.getLineEnd(last, visibleEnd = true)
        val b = n.boundsInRoot
        val cutW = b.width > 0f && b.width < n.size.width - 1f
        val outside = b.width > 0f && (b.left < card.left - 0.5f || b.right > card.right + 0.5f)
        if (!layout.didOverflowHeight && !ellipsis && !brokenWord && shownEnd >= text.trimEnd().length && !cutW && !outside) return null
        return "'$text' lines=${layout.lineCount} ellipsis=$ellipsis brokenWord=$brokenWord overflowH=${layout.didOverflowHeight} shown=$shownEnd/${text.length} visible=$b size=${n.size}"
    }

    @Test
    fun leftHandedPutsTheCardOnTheRight() = runAt(TestScreen.PHONE) {
        scoped { scope ->
            open(prefs = HudPrefs(leftHanded = true), scope = scope)
            tap("btn:scores")
            waitUntilAtLeastOneExists(hasTestTag("scores-card"), 5_000)
            val root = onRoot().fetchSemanticsNode().boundsInRoot
            val card = bounds("scores-card")
            val cell = bounds("btn:scores")
            assertTrue(cell.center.x > root.center.x, "count cell $cell")
            assertTrue(card.center.x > root.center.x && card.right >= root.right - 32f, "card $card in $root")
            assertTrue(card.left >= bounds("rail").right - 0.5f, "card $card over the rail ${bounds("rail")}")
        }
    }
}
