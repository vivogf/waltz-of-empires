package io.github.ray.greatpowers.shared

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.material3.MaterialTheme
import io.github.ray.greatpowers.shared.data.SaveIndexEntry
import io.github.ray.greatpowers.shared.data.SavedGame
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.fixtureVariants
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.AppAccessibility
import io.github.ray.greatpowers.shared.ui.AppTheme
import io.github.ray.greatpowers.shared.ui.AuthorsScreen
import io.github.ray.greatpowers.shared.ui.DebugBotsScreen
import io.github.ray.greatpowers.shared.ui.DebugBotsUiState
import io.github.ray.greatpowers.shared.ui.DebugSheet
import io.github.ray.greatpowers.shared.ui.HomeCardFrame
import io.github.ray.greatpowers.shared.ui.HomeScreen
import io.github.ray.greatpowers.shared.ui.HomeUiState
import io.github.ray.greatpowers.shared.ui.LocalOverlayBounds
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.MenuSheet
import io.github.ray.greatpowers.shared.ui.NewGameScreen
import io.github.ray.greatpowers.shared.ui.Overlay
import io.github.ray.greatpowers.shared.ui.OverlayBounds
import io.github.ray.greatpowers.shared.ui.RulesScreen
import io.github.ray.greatpowers.shared.ui.ScrollCueKey
import io.github.ray.greatpowers.shared.ui.pickerVariants
import io.github.ray.greatpowers.shared.ui.SavedGamesScreen
import io.github.ray.greatpowers.shared.ui.SettingsScreen
import io.github.ray.greatpowers.shared.ui.SheetContent
import io.github.ray.greatpowers.shared.ui.SheetSide
import io.github.ray.greatpowers.shared.ui.TextSize
import io.github.ray.greatpowers.shared.ui.VariantsLoad
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The menus at large text (the owner's grid rule for sheets): on landscape screens down to the
 * OPPO's safe area and a 300 dp tall one, at text ×1, ×2 (system) and ×2.6 (system 2.0 times the
 * in-app Largest 1.3), both hands, in Russian: the Home card, every New game step, Saved games,
 * Settings, Authors, Rules and Debug bots keep every control reachable (on screen, inside its sheet, whole, at once or
 * after a scroll), every tap target at least 48 dp, and no text breaks inside a word. No text or
 * control of a sheet is cut by an edge unless it sits in a list that scrolls: sideways, or down
 * with the scroll cue showing. At text ×1 on the OPPO with hidden bars nothing is cut at all but
 * in the long lists (maps, saves, settings, authors, rules), and the powers of every map, the
 * level step and Debug bots show whole without a scroll. A segmented control keeps one height for
 * all its segments and its words at full size while they fit a segment on some row.
 */
@OptIn(ExperimentalTestApi::class)
class MenuLayoutTest {
    private val screens = listOf(TestScreen.PHONE, TestScreen.SMALL, TestScreen.OPPO_SAFE, TestScreen.OPPO_IMMERSIVE, TestScreen.SHORT)

    /** System font scale and in-app text size for ×1, ×2 and ×2.6. */
    private val sizes = listOf(1f to TextSize.Normal, 2f to TextSize.Normal, 2f to TextSize.Largest)

    private val variants = fixtureVariants()

    private val LONG_TOKEN = 24

    private val saves = listOf(
        SavedGame(SaveIndexEntry(saveId = "a", variant = "classical", human = "England", phase = PhaseDto(1902, "Spring", "Movement"), phaseLabel = "Spring 1902 Movement", updatedAt = "2026-11-04T18:30:00Z")),
        SavedGame(SaveIndexEntry(saveId = "b", variant = "atlanticcolonies", human = "Netherlands", phase = PhaseDto(1765, "Fall", "Retreat"), phaseLabel = "Fall 1765 Retreat", updatedAt = "2026-11-03T09:00:00Z")),
        SavedGame(SaveIndexEntry(saveId = "c", updatedAt = "2026-11-02T09:00:00Z"), damaged = true),
        // The longest phase line: a retreat in the fall.
        SavedGame(SaveIndexEntry(saveId = "d", variant = "classical", human = "Turkey", phase = PhaseDto(1901, "Fall", "Retreat"), phaseLabel = "Fall 1901 Retreat", updatedAt = "2026-11-01T09:00:00Z")),
    )

    @Test
    fun menusKeepTheirControlsAndWordsAtEveryTextSize() {
        val failures = mutableListOf<String>()
        for (screen in screens) for ((system, inApp) in sizes) for (left in listOf(false, true)) runAt(screen, "ru", fontScale = system) {
            val case = "$screen x${system * inApp.scale} left=$left"
            // Text ×1 on the OPPO with hidden bars: the owner's phone at its everyday text size.
            val strict = screen == TestScreen.OPPO_IMMERSIVE && system * inApp.scale == 1f
            var labelSize = TextUnit.Unspecified
            var hintSize = TextUnit.Unspecified
            val settings = MemoryAppSettings().apply { setTextSize(inApp); setLeftHanded(left) }
            var page by mutableStateOf("home")
            var started = false
            setContent {
                AppAccessibility(settings) {
                    AppTheme {
                        labelSize = MaterialTheme.typography.titleMedium.fontSize
                        hintSize = MaterialTheme.typography.bodySmall.fontSize
                        CompositionLocalProvider(LocalOverlayBounds provides remember { OverlayBounds() }) {
                            Box(Modifier.fillMaxSize()) {
                                when (page) {
                                    "home" -> HomeCardFrame {
                                        HomeScreen(
                                            HomeUiState.Loading, Modifier.widthIn(max = 860.dp).fillMaxWidth(),
                                            onNewGame = {}, onContinue = {}, onSavedGames = {}, onTutorial = {}, onSettings = {}, onRules = {}, onAuthors = {},
                                            continueLabel = "Классика · Англия · Весна 1902",
                                        )
                                    }
                                    "new" -> MenuSheet(Overlay.NewGame, SheetSide.Bottom, onClose = {}) {
                                        NewGameScreen(VariantsLoad.Loaded(variants), null, onPick = {}, modifier = SheetContent, onStart = { started = true }, onBack = {}, onRules = {}, includeRandom = true)
                                    }
                                    "saves" -> MenuSheet(Overlay.SavedGames, SheetSide.Right, onClose = {}) { SavedGamesScreen(saves, SheetContent, onBack = {}) }
                                    "settings" -> MenuSheet(Overlay.Settings, SheetSide.Right, onClose = {}) { SettingsScreen(settings, onBack = {}, SheetContent) }
                                    "authors" -> MenuSheet(Overlay.Authors, SheetSide.Bottom, onClose = {}) { AuthorsScreen(variants, onBack = {}, SheetContent) }
                                    "rules" -> MenuSheet(Overlay.Rules, SheetSide.Bottom, onClose = {}) { RulesScreen(variants.first { it.id == "classical" }, onBack = {}, SheetContent) }
                                    "debug" -> DebugSheet(onClose = {}) {
                                        DebugBotsScreen(DebugBotsUiState.Done(PhaseDto(1905, "Fall", "Movement"), 1905, "England, France"), onRun = {}, modifier = SheetContent, onBack = {})
                                    }
                                }
                            }
                        }
                    }
                }
            }
            fun show(p: String) {
                page = p
                mainClock.advanceTimeBy(500)
                waitForIdle()
            }
            /**
             * [atOnce]: controls whole on screen with no scroll at strict ×1; [list]: a long list
             * that scrolls by design, cut at strict ×1 too; [edges]: false skips the cut check.
             */
            fun check(where: String, frame: String, controls: List<String>, atOnce: List<String> = emptyList(), list: Boolean = false, edges: Boolean = true) {
                mainClock.advanceTimeBy(500)
                waitForIdle()
                fun guard(what: () -> List<String>) {
                    failures += try { what() } catch (e: Throwable) { listOf("$case $where: ${e::class.simpleName}: ${e.message?.lineSequence()?.take(3)?.joinToString(" ")}") }
                }
                for (t in controls) guard { reachable("$case $where", frame, t) }
                guard { words("$case $where") }
                guard { targets("$case $where", frame) }
                if (edges) guard { cuts("$case $where", frame, strict = strict && !list) }
                if (strict) for (t in atOnce) guard { inSight("$case $where", frame, t) }
            }
            try {
                show("home")
                val home = listOf("btn:continue", "btn:new-game", "btn:saved-games", "btn:tutorial", "btn:settings", "btn:rules", "btn:authors")
                check("home", "home-card", home, atOnce = home)
                show("new")
                check("new game: map", "sheet:newgame", listOf("btn:back", "variant:classical", "variant:atlanticcolonies"), list = true)
                // Every map's powers at strict ×1 (classical has the most); classical elsewhere.
                for (v in if (strict) pickerVariants(variants) else variants.filter { it.id == "classical" }) {
                    onNodeWithTag("variant:${v.id}").tap()
                    val powers = v.nations.map { "power:$it" }
                    check("new game: power ${v.id}", "sheet:newgame", listOf("btn:back", "btn:rules") + powers, atOnce = powers + "btn:rules")
                    onNodeWithTag("btn:back").tap()
                    mainClock.advanceTimeBy(500)
                    waitForIdle()
                }
                onNodeWithTag("variant:classical").tap()
                mainClock.advanceTimeBy(500)
                onNodeWithTag("power:England").tap()
                onNodeWithTag("btn:power-continue").tap()
                val levels = listOf("level:easy", "level:normal", "level:hard", "level:random")
                check("new game: level", "sheet:newgame", listOf("btn:back", "btn:start") + levels, atOnce = levels + "btn:start")
                failures += segments("$case new game: level", "levels", labelSize, hintSize, columns = if (strict) 2 else null)
                onNodeWithTag("btn:start").tap()
                if (!started) failures += "$case: Start did not start"
                show("saves")
                check("saved games", "sheet:saves", listOf("btn:back", "save-row:a", "save-delete:a", "save-row:c", "save-delete:c", "save-row:d", "save-delete:d"), list = true)
                show("settings")
                check("settings", "sheet:settings", listOf("btn:back", "setting:text-size:normal", "setting:text-size:largest", "setting:colour-blind", "setting:left-handed", "setting:relief-near"), list = true)
                failures += segments("$case settings", "setting:text-size", labelSize, hintSize)
                show("authors")
                check("authors", "sheet:authors", listOf("btn:back", "authors-source"), list = true)
                show("rules")
                check("rules", "sheet:rules", listOf("btn:back"), list = true)
                show("debug")
                check("debug", "sheet:debug", listOf("btn:back", "btn:debug-run"), atOnce = listOf("btn:debug-run", "debug-status"))
            } catch (e: Throwable) {
                failures += "$case: ${e::class.simpleName}: ${e.message?.lineSequence()?.take(3)?.joinToString(" ")}"
            }
        }
        assertTrue(failures.isEmpty(), "${failures.size} failures:\n" + failures.joinToString("\n"))
    }

    @Test
    fun continueIsWholeAndTappableWithoutScrollingOnShortScreens() {
        for (scale in listOf(1.3f, 1f)) runAt(TestScreen.SHORT, "ru", fontScale = scale) {
            var continued = false
            setContent {
                AppTheme {
                    HomeCardFrame {
                        HomeScreen(
                            HomeUiState.Loading, Modifier.widthIn(max = 860.dp).fillMaxWidth(),
                            onNewGame = {}, onContinue = { continued = true }, onSavedGames = {}, onTutorial = {},
                            onSettings = {}, onRules = {}, onAuthors = {}, onOpenDebugBots = {},
                            continueLabel = "Франция против Австрии · Франция · Весна 1901",
                        )
                    }
                }
            }
            val failures = inSight("ru ×$scale", "home-card", "btn:continue")
            assertTrue(failures.isEmpty(), failures.joinToString())
            onNodeWithTag("btn:continue").performTouchInput { click() }
            waitForIdle()
            assertTrue(continued, "Continue missed at ×$scale")
        }
    }

    /**
     * The owner's Home card rule (variant A): at text ×1 on the OPPO with hidden bars no text or
     * tile is cut by the card's edge and all show with no scroll, in two columns; the tiles share
     * one height and put their icon in one place; the title starts level with the first tile, with
     * or without Continue. At ×2 the tiles go one a row and a cut comes with a scroll cue; Continue
     * stays reachable. With and without the debug tile and a save.
     */
    @Test
    fun homeTilesAreWholeAndEven() {
        val failures = mutableListOf<String>()
        val shots = java.io.File("build/home-shots").apply { mkdirs() }
        for (system in listOf(1f, 2f)) for (debug in listOf(false, true)) for (save in listOf(true, false)) runAt(TestScreen.OPPO_IMMERSIVE, "ru", fontScale = system) {
            val case = "x$system debug=$debug save=$save"
            setContent {
                AppAccessibility(MemoryAppSettings()) {
                    AppTheme {
                        HomeCardFrame {
                            HomeScreen(
                                HomeUiState.Loading, Modifier.widthIn(max = 860.dp).fillMaxWidth(),
                                onNewGame = {}, onContinue = if (save) ({}) else null, onSavedGames = {}, onTutorial = {}, onSettings = {}, onRules = {}, onAuthors = {},
                                onOpenDebugBots = if (debug) ({}) else null,
                                continueLabel = "Классика · Англия · Весна 1902",
                            )
                        }
                    }
                }
            }
            mainClock.advanceTimeBy(500)
            waitForIdle()
            javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", java.io.File(shots, "x${system.toInt()}-debug$debug-save$save.png"))
            val tiles = listOf("btn:new-game", "btn:saved-games", "btn:tutorial", "btn:settings", "btn:rules", "btn:authors") + if (debug) listOf("btn:debug-bots") else emptyList()
            val controls = tiles + if (save) listOf("btn:continue") else emptyList()
            failures += cuts(case, "home-card", strict = system == 1f)
            for (t in controls) failures += reachable(case, "home-card", t)
            failures += words(case)
            failures += targets(case, "home-card")
            val boxes = tiles.map { onNodeWithTag(it).fetchSemanticsNode() }
            val columns = boxes.map { it.positionInRoot.x.toInt() }.distinct().size
            if (columns != if (system == 1f) 2 else 1) failures += "$case: tiles in $columns columns"
            val heights = boxes.map { "%.0f".format(it.size.height / dp) }.distinct()
            if (heights.size > 1) failures += "$case: tiles are $heights dp tall"
            val icons = onAllNodes(hasTestTag("tile-icon"), useUnmergedTree = true).fetchSemanticsNodes()
            val offsets = boxes.map { b ->
                // Positions, not boundsInRoot: those are clipped to the scroll window.
                val box = Rect(b.positionInRoot, b.size.toSize())
                val icon = icons.firstOrNull { box.contains(Rect(it.positionInRoot, it.size.toSize()).center) }
                icon?.let { "%.0f,%.0f".format((it.positionInRoot.x - b.positionInRoot.x) / dp, (it.positionInRoot.y - b.positionInRoot.y) / dp) }
            }.distinct()
            if (offsets.size > 1 || offsets.single() == null) failures += "$case: tile icons sit at $offsets dp in their tiles"
            val title = onNodeWithTag("home-title").fetchSemanticsNode().positionInRoot.y
            val first = boxes.first().positionInRoot.y
            if (kotlin.math.abs(title - first) > 1f) failures += "$case: the title starts at %.0f dp, the tiles at %.0f dp".format(title / dp, first / dp)
            if (system == 1f) for (t in controls) failures += inSight(case, "home-card", t)
        }
        assertTrue(failures.isEmpty(), "${failures.size} failures:\n" + failures.joinToString("\n"))
    }
    /**
     * The segmented controls (bot level, text size) in both languages, with the release build's
     * three levels and the debug build's four, at the in-between text sizes too: one height for
     * all segments, words at 85% of the theme size or more, four levels at full size or one a row.
     */
    @Test
    fun segmentsKeepOneHeightAndTheirWordSize() {
        val failures = mutableListOf<String>()
        val scales = listOf(1f to TextSize.Normal, 1f to TextSize.Large, 1.3f to TextSize.Largest, 1.5f to TextSize.Normal, 2f to TextSize.Largest)
        for (screen in listOf(TestScreen.SMALL, TestScreen.SHORT, TestScreen.OPPO_IMMERSIVE)) for ((system, inApp) in scales) for (locale in listOf("en", "ru")) for (random in listOf(false, true)) {
            runAt(screen, locale, fontScale = system) {
                val case = "$screen x${system * inApp.scale} $locale random=$random"
                val settings = MemoryAppSettings().apply { setTextSize(inApp) }
                var labelSize = TextUnit.Unspecified
                var hintSize = TextUnit.Unspecified
                var page by mutableStateOf("new")
                setContent {
                    AppAccessibility(settings) {
                        AppTheme {
                            labelSize = MaterialTheme.typography.titleMedium.fontSize
                            hintSize = MaterialTheme.typography.bodySmall.fontSize
                            Box(Modifier.fillMaxSize()) {
                                if (page == "new") {
                                    MenuSheet(Overlay.NewGame, SheetSide.Bottom, onClose = {}) {
                                        NewGameScreen(VariantsLoad.Loaded(variants), "classical", onPick = {}, modifier = SheetContent, onStart = {}, onBack = {}, includeRandom = random)
                                    }
                                } else {
                                    MenuSheet(Overlay.Settings, SheetSide.Right, onClose = {}) { SettingsScreen(settings, onBack = {}, SheetContent) }
                                }
                            }
                        }
                    }
                }
                try {
                    mainClock.advanceTimeBy(500)
                    onNodeWithTag("power:England").tap()
                    onNodeWithTag("btn:power-continue").tap()
                    mainClock.advanceTimeBy(500)
                    waitForIdle()
                    failures += segments("$case level", "levels", labelSize, hintSize)
                    if (!random) {
                        page = "settings"
                        mainClock.advanceTimeBy(500)
                        waitForIdle()
                        failures += segments("$case settings", "setting:text-size", labelSize, hintSize)
                    }
                } catch (e: Throwable) {
                    failures += "$case: ${e::class.simpleName}: ${e.message?.lineSequence()?.take(3)?.joinToString(" ")}"
                }
            }
        }
        assertTrue(failures.isEmpty(), "${failures.size} failures:\n" + failures.joinToString("\n"))
    }

    /** A click through semantics: it reaches a control a scroll would bring on screen, as a finger would after that scroll. */
    private fun androidx.compose.ui.test.SemanticsNodeInteraction.tap() {
        performSemanticsAction(SemanticsActions.OnClick)
    }

    private val ComposeUiTest.dp get() = density.density

    /**
     * [tag] whole and inside [frame], at once or after scrolls: inside each scrolling parent it
     * fits the parent's window across the scroll and within it along the other axis, and that
     * window is itself whole on screen (checked the same way up the tree).
     */
    private fun ComposeUiTest.reachable(case: String, frame: String, tag: String): List<String> {
        val box = onNodeWithTag(frame).fetchSemanticsNode().boundsInRoot
        var n = onNodeWithTag(tag).fetchSemanticsNode()
        var rect = Rect(n.positionInRoot, n.size.toSize())
        val out = mutableListOf<String>()
        fun Rect.str() = "%.0f,%.0f %.0f×%.0f dp".format(left / dp, top / dp, width / dp, height / dp)
        while (true) {
            val scroller = generateSequence(n.parent) { it.parent }.firstOrNull { SemanticsActions.ScrollBy in it.config } ?: break
            val window = Rect(scroller.positionInRoot, scroller.size.toSize())
            val horizontal = SemanticsProperties.HorizontalScrollAxisRange in scroller.config
            val vertical = SemanticsProperties.VerticalScrollAxisRange in scroller.config
            val fitsX = if (horizontal) rect.width <= window.width + 1f else rect.left >= window.left - 1f && rect.right <= window.right + 1f
            val fitsY = if (vertical) rect.height <= window.height + 1f else rect.top >= window.top - 1f && rect.bottom <= window.bottom + 1f
            if (!fitsX || !fitsY) out += "$case: $tag ${rect.str()} does not fit its scroll window ${window.str()}"
            n = scroller
            rect = window
        }
        if (rect.left < box.left - 1f || rect.top < box.top - 1f || rect.right > box.right + 1f || rect.bottom > box.bottom + 1f) {
            out += "$case: $tag ${rect.str()} outside $frame ${box.str()}"
        }
        return out
    }

    /** Every text of the screen breaks only between words. */
    private fun ComposeUiTest.words(case: String): List<String> =
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes().flatMap { n ->
            val layouts = mutableListOf<TextLayoutResult>()
            n.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            layouts.flatMap { l ->
                val text = l.layoutInput.text.text
                (0 until l.lineCount - 1).mapNotNull { i ->
                    val end = l.getLineEnd(i)
                    val word = text.substring(text.lastIndexOf(' ', end - 1) + 1).substringBefore(' ')
                    // Commit hashes and links are longer than any line and have no break points.
                    if (end in 1 until text.length && text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit() && word.length <= LONG_TOKEN) "$case: '${text.take(40)}' breaks inside a word at ${text.substring(0, end).takeLast(12)}|" else null
                }
            }
        }

    /** Every tap target inside [frame] is at least 48 dp each way. */
    private fun ComposeUiTest.targets(case: String, frame: String): List<String> {
        val box = onNodeWithTag(frame).fetchSemanticsNode().boundsInRoot
        return onAllNodes(hasClickAction()).fetchSemanticsNodes().filter { box.overlaps(it.boundsInRoot) }.mapNotNull { n ->
            if (n.size.width < 48f * dp - 0.5f || n.size.height < 48f * dp - 0.5f) "$case: tap target ${n.config.getOrNull(SemanticsProperties.TestTag) ?: n.config.getOrNull(SemanticsProperties.Text)} is %.0f×%.0f dp".format(n.size.width / dp, n.size.height / dp) else null
        }
    }

    /**
     * No text or control inside [frame] is cut by an edge (the frame's or a scrolling parent's),
     * and no text is taller than its own box. Out of [strict], a cut is fine in a list that
     * scrolls that way: sideways, down with its scroll cue showing, or up once scrolled.
     */
    private fun ComposeUiTest.cuts(case: String, frame: String, strict: Boolean): List<String> {
        val root = onNodeWithTag(frame).fetchSemanticsNode()
        val box = root.boundsInRoot
        fun Rect.str() = "%.0f,%.0f %.0f×%.0f dp".format(left / dp, top / dp, width / dp, height / dp)
        val nodes = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult) or hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes()
        return nodes.filter { n -> generateSequence(n.parent) { it.parent }.any { it.id == root.id } }.flatMap { n ->
            val out = mutableListOf<String>()
            val name = n.config.getOrNull(SemanticsProperties.TestTag) ?: n.config.getOrNull(SemanticsProperties.Text)?.joinToString()?.take(30)
            val rect = Rect(n.positionInRoot, n.size.toSize())
            var seen = box
            var sideways = false
            var cueBelow = false
            var scrolled = false
            for (s in generateSequence(n.parent) { it.parent }.takeWhile { it.id != root.id }.filter { SemanticsActions.ScrollBy in it.config }) {
                seen = seen.intersect(Rect(s.positionInRoot, s.size.toSize()))
                if (SemanticsProperties.HorizontalScrollAxisRange in s.config) sideways = true
                s.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.let { r ->
                    if (s.config.getOrNull(ScrollCueKey) == true) cueBelow = true
                    if (r.value() > 0f) scrolled = true
                }
            }
            val cutX = rect.left < seen.left - 1f || rect.right > seen.right + 1f
            val cutBelow = rect.bottom > seen.bottom + 1f
            val cutAbove = rect.top < seen.top - 1f
            if (rect.width >= 1f && rect.height >= 1f && (cutX || cutBelow || cutAbove)) {
                val fine = !strict && (!cutX || sideways) && (!cutBelow || cueBelow) && (!cutAbove || scrolled)
                if (!fine) out += "$case: $name ${rect.str()} cut by the edge of ${seen.str()}"
            }
            n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.let { get ->
                val layouts = mutableListOf<TextLayoutResult>()
                get(layouts)
                for (l in layouts) {
                    if (!l.multiParagraph.didExceedMaxLines && l.multiParagraph.height > l.size.height + 1f) {
                        out += "$case: '${l.layoutInput.text.text.take(30)}' is %.0f dp tall in a %.0f dp box".format(l.multiParagraph.height / dp, l.size.height / dp)
                    }
                }
            }
            out
        }
    }

    /** [tag] is whole on screen inside [frame] and every scrolling window around it, with no scroll. */
    private fun ComposeUiTest.inSight(case: String, frame: String, tag: String): List<String> {
        val n = onNodeWithTag(tag).fetchSemanticsNode()
        var seen = onNodeWithTag(frame).fetchSemanticsNode().boundsInRoot
        for (s in generateSequence(n.parent) { it.parent }.filter { SemanticsActions.ScrollBy in it.config }) seen = seen.intersect(Rect(s.positionInRoot, s.size.toSize()))
        val rect = Rect(n.positionInRoot, n.size.toSize())
        val whole = rect.left >= seen.left - 1f && rect.top >= seen.top - 1f && rect.right <= seen.right + 1f && rect.bottom <= seen.bottom + 1f
        return if (whole) emptyList() else listOf("$case: $tag needs a scroll (%.0f,%.0f–%.0f,%.0f dp, on screen %.0f,%.0f–%.0f,%.0f dp)".format(rect.left / dp, rect.top / dp, rect.right / dp, rect.bottom / dp, seen.left / dp, seen.top / dp, seen.right / dp, seen.bottom / dp))
    }

    /**
     * The segments of the segmented control [tag] share one height, and on more than one column
     * their label and hint keep at least 85% of the theme's [label] and [hint] sizes; a control
     * whose segments make full rows (four) keeps them whole. [columns]: the grid it must show.
     */
    private fun ComposeUiTest.segments(case: String, tag: String, label: TextUnit, hint: TextUnit, columns: Int? = null): List<String> {
        val group = onNodeWithTag(tag).fetchSemanticsNode()
        val cells = onAllNodes(hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes().filter { n -> generateSequence(n.parent) { it.parent }.any { it.id == group.id } }
        val out = mutableListOf<String>()
        val heights = cells.map { it.size.height }
        if (heights.isEmpty()) return listOf("$case: $tag has no segments")
        if (heights.max() - heights.min() > 1f) out += "$case: $tag segments are %s dp tall".format(heights.joinToString("/") { "%.0f".format(it / dp) })
        val cols = cells.map { it.positionInRoot.x.toInt() }.distinct().size
        if (columns != null && cols != columns) out += "$case: $tag has $cols columns, not $columns"
        if (cols > 1) {
            val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes()
            val least = if (cells.size % 2 == 0) 1f else 0.85f
            for (cell in cells) {
                // A segment's first text is its label, the second its hint.
                val sizes = texts.filter { n -> generateSequence(n.parent) { it.parent }.any { it.id == cell.id } }
                    .flatMap { n -> mutableListOf<TextLayoutResult>().also { n.config[SemanticsActions.GetTextLayoutResult].action?.invoke(it) } }
                    .map { it.layoutInput.style.fontSize }
                val small = sizes.zip(listOf(label, hint)).any { (s, theme) -> s.value < theme.value * least - 0.01f }
                if (small) out += "$case: $tag shrinks its words to $sizes (theme $label / $hint)"
            }
        }
        return out
    }
}
