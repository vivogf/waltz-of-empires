package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.text.TextLayoutResult
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.testing.FakeCoreEngine
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.ClassicalTutorialFakeEngine
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.testing.tapMapNode
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.AppTextScale
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.GreatPowersApp
import io.github.ray.greatpowers.shared.ui.HomeStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.Overlay
import io.github.ray.greatpowers.shared.ui.RESULTS_NEXT_TAG
import io.github.ray.greatpowers.shared.ui.RESULTS_PANEL_TAG
import io.github.ray.greatpowers.shared.ui.TextSize
import io.github.ray.greatpowers.shared.ui.TutorialStateHolder
import io.github.ray.greatpowers.shared.ui.newGameConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Every overlay text of the one-screen UI is shown in full at the largest in-app text size and
 * at system font scale 1.3, in English and Russian (VAL-A11Y-003/004): no text is cut by its own
 * layout (height overflow, ellipsis, a last line that ends before the text, a line break inside
 * a word) or by a parent's
 * clip, except along the axis of a scrolling container. Map content (province, unit and target
 * nodes) is out of the sweep. The top-centre pills also keep clear of the phase pill and the
 * menu button. PNGs of failing states go to `build/overlay-text-fit/`.
 */
@OptIn(ExperimentalTestApi::class)
class OverlayTextFitTest {
    private val out = File("build/overlay-text-fit").apply { mkdirs() }

    private class Sweep(val screen: TestScreen, val locale: String, val fontScale: Float, val size: TextSize) {
        val bad = mutableListOf<String>()
        var texts = 0
        override fun toString() = "$screen $locale font $fontScale ${size.id}"
    }

    // ---- the sweep of one state ----

    private fun ComposeUiTest.check(sweep: Sweep, state: String) {
        waitForIdle()
        val root = onRoot(useUnmergedTree = true).fetchSemanticsNode()
        val screen = root.boundsInRoot
        val before = sweep.bad.size
        fun walk(n: SemanticsNode, hScroll: Boolean, vScroll: Boolean) {
            val tag = n.config.getOrNull(SemanticsProperties.TestTag)
            if (tag != null && MAP_CONTENT.any { tag.startsWith(it) }) return
            val h = hScroll || SemanticsProperties.HorizontalScrollAxisRange in n.config
            val v = vScroll || SemanticsProperties.VerticalScrollAxisRange in n.config
            textLayout(n)?.let { layout ->
                sweep.texts++
                problem(n, layout, screen, h, v)?.let { sweep.bad += "$sweep $state: $it" }
            }
            n.children.forEach { walk(it, h, v) }
        }
        walk(root, hScroll = false, vScroll = false)
        if (sweep.bad.size > before) {
            File(out, "report.txt").appendText(sweep.bad.drop(before).joinToString("\n", postfix = "\n"))
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, "$sweep-$state.png".replace(Regex("[^A-Za-z0-9.-]+"), "-")))
        }
    }

    private fun textLayout(n: SemanticsNode): TextLayoutResult? {
        val get = n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action ?: return null
        val l = mutableListOf<TextLayoutResult>()
        return if (get(l) && l.isNotEmpty()) l[0] else null
    }

    /** Why the text of [n] is not shown in full, or null. */
    private fun problem(n: SemanticsNode, layout: TextLayoutResult, screen: Rect, hScroll: Boolean, vScroll: Boolean): String? {
        val text = layout.layoutInput.text.text
        if (text.isBlank()) return null
        val last = layout.lineCount - 1
        val shownEnd = layout.getLineEnd(last, visibleEnd = true)
        val ellipsis = (0..last).any { layout.isLineEllipsized(it) }
        // didOverflowWidth and line positions are no test: Skiko keeps the paragraph's max width
        // after Text shrinks to its glyphs, so a centred line reports offsets past the text box;
        // a text measured at unbounded width (an arc chip label) is never cut across.
        val linesFit = !layout.layoutInput.constraints.hasBoundedWidth ||
            (0..last).all { layout.getLineRight(it) - layout.getLineLeft(it) <= layout.size.width + 1f }
        // A line that ends inside a word (letter|letter) means the word did not fit its box.
        val brokenWord = layout.layoutInput.constraints.hasBoundedWidth && (0 until last).any {
            val e = layout.getLineEnd(it)
            e in 1 until text.length && text[e - 1].isLetterOrDigit() && text[e].isLetterOrDigit()
        }
        val b = n.boundsInRoot
        val size = n.size
        val inView = b.width > 0f && b.height > 0f
        // A text scrolled fully out of view is reachable by scrolling; only a visible one counts.
        if (!inView && (hScroll || vScroll)) return null
        val cutH = b.height < size.height - 1f && !vScroll
        val cutW = b.width < size.width - 1f && !hScroll
        val offScreen = !hScroll && !vScroll && (b.left < screen.left - 0.5f || b.top < screen.top - 0.5f || b.right > screen.right + 0.5f || b.bottom > screen.bottom + 0.5f)
        if (!layout.didOverflowHeight && !ellipsis && linesFit && !brokenWord && shownEnd >= text.trimEnd().length && !cutH && !cutW && !offScreen) return null
        val tag = n.config.getOrNull(SemanticsProperties.TestTag) ?: ""
        val widest = (0..last).maxOf { layout.getLineRight(it) - layout.getLineLeft(it) }
        return "'$text' [$tag] widest=$widest box=${layout.size} lines=${layout.lineCount} overflowH=${layout.didOverflowHeight} ellipsis=$ellipsis linesFit=$linesFit brokenWord=$brokenWord " +
            "shown=$shownEnd/${text.length} visible=$b size=$size clippedH=$cutH clippedW=$cutW offScreen=$offScreen"
    }

    /** The top-centre pill [tag] keeps clear of the phase pill and the menu button and lies on screen. */
    private fun ComposeUiTest.pillApart(sweep: Sweep, state: String, tag: String) {
        val pill = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val screen = onRoot().fetchSemanticsNode().boundsInRoot
        for (other in listOf("phase-pill", "btn:menu")) {
            val o = onNodeWithTag(other).fetchSemanticsNode().boundsInRoot
            if (pill.overlaps(o)) sweep.bad += "$sweep $state: $tag $pill overlaps $other $o"
        }
        if (pill.left < screen.left || pill.right > screen.right || pill.bottom > screen.bottom) sweep.bad += "$sweep $state: $tag $pill off screen"
    }

    // ---- the states ----

    private fun ComposeUiTest.settle(game: GameStateHolder) {
        waitUntil(timeoutMillis = 10_000) { game.state.value is GameUiState.Ready && !game.orders.value.busy }
        waitForIdle()
        waitUntil(timeoutMillis = 10_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitForIdle()
    }

    private fun ComposeUiTest.click(tag: String) {
        if (tag.startsWith("target:")) onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick) else onNodeWithTag(tag).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.load(game: GameStateHolder, scenario: String) {
        game.load(Scenarios.save(scenario))
        waitUntil(timeoutMillis = 10_000) {
            (game.state.value as? GameUiState.Ready)?.game?.let { it.phase == Scenarios.tree(scenario).phase && it.human == Scenarios.tree(scenario).nation } == true
        }
        settle(game)
    }

    /** The Game HUD: each phase idle, the arc, the prompt line, the sheet, the menu, Skip, game over. */
    private fun gameStates(sweep: Sweep) = runAt(sweep.screen, sweep.locale, sweep.fontScale) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val game = GameStateHolder(GameRepository(ScenarioFakeEngine()), scope, settings = MemoryAppSettings()).apply { pickGuardMs = 0 }
            game.newGame(newGameConfig("England", "normal", seed = 1))
            setContent { AppTextScale(sweep.size) { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) } } } }
            waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
            waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null }
            settle(game)
            check(sweep, "game idle")
            tapMapNode("unit:lon")
            check(sweep, "arc lon")
            click("order-type:Move")
            check(sweep, "move pick")
            pillApart(sweep, "move pick", "prompt-pill")
            click("target:nth")
            check(sweep, "after an order")
            tapMapNode("unit:lvp")
            click("order-type:Support")
            check(sweep, "support pick")
            pillApart(sweep, "support pick", "prompt-pill")
            click("btn:cancel-order")
            click("orders-handle")
            waitUntilAtLeastOneExists(hasTestTag("sheet:orders"), 5_000)
            check(sweep, "orders sheet")
            click("orders-handle")
            click("btn:menu")
            waitUntilAtLeastOneExists(hasTestTag("sheet:menu"), 5_000)
            check(sweep, "menu")
            click("btn:menu")
            // Turn playback held at its start: the Skip pill.
            game.manualAnimTime = 0
            click("btn:ready")
            click("btn:ready-confirm")
            waitUntil(timeoutMillis = 10_000) { game.playback.value != null }
            waitUntilAtLeastOneExists(hasTestTag("btn:skip-anim"), 5_000)
            check(sweep, "skip")
            game.manualAnimTime = null
            game.finishAnimation()
            settle(game)
            // The turn results panel of that turn.
            waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 5_000)
            check(sweep, "turn results")
            click(RESULTS_NEXT_TAG)
            settle(game)
            for (scenario in listOf("f-retreat", "f-build", "f-disband")) {
                load(game, scenario)
                check(sweep, "$scenario idle")
            }
            load(game, "f-solo")
            tapMapNode("unit:ukr"); click("order-type:Move"); click("target:rum")
            click("btn:ready")
            click("btn:ready-confirm")
            waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 10_000)
            click(RESULTS_NEXT_TAG)
            waitUntilAtLeastOneExists(hasTestTag("game-over"), 10_000)
            settle(game)
            check(sweep, "game over")
        } finally {
            scope.cancel()
        }
    }

    private class View(val name: String, val tag: String, val open: (AppNavigator, GameStateHolder) -> Unit)

    private val views = listOf(
        View("home", "btn:new-game") { _, _ -> },
        View("saves", Overlay.SavedGames.tag) { n, _ -> n.push(Overlay.SavedGames) },
        View("settings", Overlay.Settings.tag) { n, _ -> n.push(Overlay.Settings) },
        View("authors", Overlay.Authors.tag) { n, _ -> n.push(Overlay.Authors) },
        View("rules", Overlay.Rules.tag) { n, _ -> n.openRules("classical") },
        View("new game map", "variant:classical") { n, _ -> n.push(Overlay.NewGame) },
        View("new game power", "power:England") { n, _ ->
            n.push(Overlay.NewGame)
            n.pickVariant("classical")
        },
        View("new game level", "btn:start") { n, _ ->
            n.push(Overlay.NewGame)
            n.pickVariant("classical")
            n.setNewGame(n.newGame.value.copy(power = "England", level = "normal"))
        },
    )

    /** Home and the sheets over it, then the tutorial's coach mark. */
    private fun appStates(sweep: Sweep) {
        for (view in views) runAt(sweep.screen, sweep.locale, sweep.fontScale) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val settings = MemoryAppSettings().apply { setTextSize(sweep.size) }
                val repo = GameRepository(FakeCoreEngine())
                val navigator = AppNavigator()
                val game = GameStateHolder(repo, scope)
                view.open(navigator, game)
                setContent { GreatPowersApp(HomeStateHolder(repo, scope), navigator, game = game, settings = settings) }
                waitUntilAtLeastOneExists(hasTestTag(view.tag), 10_000)
                check(sweep, view.name)
            } finally {
                scope.cancel()
            }
        }
        runAt(sweep.screen, sweep.locale, sweep.fontScale) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val repo = GameRepository(ClassicalTutorialFakeEngine())
                val home = HomeStateHolder(repo, scope)
                val settings = MemoryAppSettings(false).apply { setTextSize(sweep.size) }
                val tutorial = TutorialStateHolder(repo, scope, settings).apply { game.pickGuardMs = 0 }
                val game = GameStateHolder(repo, scope, settings = settings)
                setContent { GreatPowersApp(home, AppNavigator(), game = game, settings = settings, tutorial = tutorial) }
                home.load()
                waitUntilAtLeastOneExists(hasTestTag("btn:tutorial"), 5_000)
                onNodeWithTag("btn:tutorial").performClick()
                waitUntilAtLeastOneExists(hasTestTag("coach-mark"), 10_000)
                waitUntil(timeoutMillis = 10_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
                check(sweep, "coach mark")
            } finally {
                scope.cancel()
            }
        }
    }

    private fun sweep(screen: TestScreen, locale: String, fontScale: Float, size: TextSize) {
        val sweep = Sweep(screen, locale, fontScale, size)
        appStates(sweep)
        gameStates(sweep)
        println("OverlayTextFitTest $sweep: ${sweep.texts} texts checked, ${sweep.bad.size} cut")
        assertTrue(sweep.bad.isEmpty(), "texts not shown in full:\n" + sweep.bad.joinToString("\n"))
    }

    // VAL-A11Y-003: the largest in-app size on the emulator's landscape safe area.
    @Test fun largestTextRu() = sweep(TestScreen.EMULATOR, "ru", 1f, TextSize.Largest)
    @Test fun largestTextEn() = sweep(TestScreen.EMULATOR, "en", 1f, TextSize.Largest)

    // VAL-A11Y-004: system font scale 1.3 at the default in-app size.
    @Test fun systemFontScaleRu() = sweep(TestScreen.EMULATOR, "ru", 1.3f, TextSize.Normal)
    @Test fun systemFontScaleEn() = sweep(TestScreen.EMULATOR, "en", 1.3f, TextSize.Normal)

    private companion object {
        /** Map nodes: their labels belong to the map and may run under its edges. */
        val MAP_CONTENT = listOf("province:", "unit:", "unit-dislodged:", "target:")
    }
}
