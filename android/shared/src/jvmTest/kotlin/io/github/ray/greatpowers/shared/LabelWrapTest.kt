package io.github.ray.greatpowers.shared

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.text.TextLayoutResult
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.testing.FakeCoreEngine
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GreatPowersApp
import io.github.ray.greatpowers.shared.ui.HomeStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.Overlay
import io.github.ray.greatpowers.shared.ui.TextSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Button labels and sheet titles of the Home card and the sheets wrap only between words, at
 * every text size in English and Russian («Сохранённые партии» broke as «Сохранённ|ые» on the
 * OPPO at the largest text).
 */
@OptIn(ExperimentalTestApi::class)
class LabelWrapTest {
    /** A view of the app: its name, the tag it waits for and how to open it. */
    private class View(val name: String, val tag: String, val open: (AppNavigator, GameStateHolder) -> Unit)

    private val views = listOf(
        View("home", "btn:new-game") { _, _ -> },
        View("saves", Overlay.SavedGames.tag) { n, _ -> n.push(Overlay.SavedGames) },
        View("settings", Overlay.Settings.tag) { n, _ -> n.push(Overlay.Settings) },
        View("authors", Overlay.Authors.tag) { n, _ -> n.push(Overlay.Authors) },
        View("rules", Overlay.Rules.tag) { n, _ -> n.openRules("classical") },
        View("new game: map", "variant:classical") { n, _ -> n.push(Overlay.NewGame) },
        View("new game: level", "btn:start") { n, _ ->
            n.push(Overlay.NewGame)
            n.pickVariant("classical")
            n.setNewGame(n.newGame.value.copy(power = "England", level = "normal"))
        },
        View("game menu", Overlay.Menu.tag) { n, g ->
            g.newGame()
            n.setMode(AppMode.Game)
            n.push(Overlay.Menu)
        },
    )

    private fun check(screen: TestScreen, locale: String, fontScale: Float) {
        val bad = mutableListOf<String>()
        var seen = 0
        for (size in TextSize.entries) for (view in views) runAt(screen, locale, fontScale) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val settings = MemoryAppSettings().apply { setTextSize(size) }
            val repo = GameRepository(FakeCoreEngine())
            val navigator = AppNavigator()
            val game = GameStateHolder(repo, scope)
            view.open(navigator, game)
            setContent { GreatPowersApp(HomeStateHolder(repo, scope), navigator, game = game, settings = settings) }
            waitUntilAtLeastOneExists(hasTestTag(view.tag), 10_000)
            waitForIdle()
            val before = bad.size
            for ((owner, layout) in labels(onRoot(useUnmergedTree = true).fetchSemanticsNode())) {
                seen++
                midWordBreak(layout)?.let { bad += "$screen $locale font $fontScale $size ${view.name} $owner: $it" }
            }
            if (bad.size > before) {
                // The failing view, for a look at the cut labels.
                val dir = java.io.File("build/label-wrap").apply { mkdirs() }
                val name = "$screen-$locale-$fontScale-${size.id}-${view.name.replace(Regex("[^a-z]+"), "-")}"
                javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", java.io.File(dir, "$name.png"))
            }
            scope.cancel()
        }
        println("LabelWrapTest $screen $locale font $fontScale: $seen labels checked, ${bad.size} mid-word breaks")
        assertTrue(bad.isEmpty(), "labels broken inside a word:\n" + bad.joinToString("\n"))
    }

    /** Text layouts of every button and heading (sheet title) under [node], with the owner's tag. */
    private fun labels(node: SemanticsNode, owner: String? = null): List<Pair<String, TextLayoutResult>> {
        val tag = node.config.getOrNull(SemanticsProperties.TestTag)
        val isLabelOwner = node.config.getOrNull(SemanticsProperties.Role) == Role.Button || node.config.contains(SemanticsProperties.Heading)
        val here = if (isLabelOwner) (tag ?: owner ?: "button") else owner
        val out = mutableListOf<Pair<String, TextLayoutResult>>()
        if (here != null) {
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.let { get ->
                val l = mutableListOf<TextLayoutResult>()
                if (get(l) && l.isNotEmpty()) out += here to l[0]
            }
        }
        for (c in node.children) out += labels(c, here)
        return out
    }

    /** The two halves of the first line break that falls inside a word, or null. */
    private fun midWordBreak(layout: TextLayoutResult): String? {
        val text = layout.layoutInput.text.text
        for (i in 0 until layout.lineCount - 1) {
            val end = layout.getLineEnd(i)
            if (end <= 0 || end >= text.length) continue
            val before = text[end - 1]
            val after = text[end]
            if (before.isWhitespace() || after.isWhitespace() || before in "-‑/·,") continue
            return "\"${text.substring(0, end)}|${text.substring(end)}\""
        }
        return null
    }

    @Test fun homeAndSheetLabelsWrapBetweenWordsRuSmall() = check(TestScreen.SMALL, "ru", 1.3f)
    @Test fun homeAndSheetLabelsWrapBetweenWordsRuEmulator() = check(TestScreen.EMULATOR, "ru", 1.3f)
    @Test fun homeAndSheetLabelsWrapBetweenWordsRuOppo() = check(TestScreen.LARGE, "ru", 1.3f)
    @Test fun homeAndSheetLabelsWrapBetweenWordsEnSmall() = check(TestScreen.SMALL, "en", 1.3f)
    @Test fun homeAndSheetLabelsWrapBetweenWordsRuSmallNormalFont() = check(TestScreen.SMALL, "ru", 1f)
}
