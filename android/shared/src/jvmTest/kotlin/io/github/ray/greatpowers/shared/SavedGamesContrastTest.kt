package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import io.github.ray.greatpowers.shared.data.SaveIndexEntry
import io.github.ray.greatpowers.shared.data.SavedGame
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.AppTheme
import io.github.ray.greatpowers.shared.ui.HomeBackdrop
import io.github.ray.greatpowers.shared.ui.MenuSheet
import io.github.ray.greatpowers.shared.ui.Overlay
import io.github.ray.greatpowers.shared.ui.SavedGamesScreen
import io.github.ray.greatpowers.shared.ui.ScrollCueHeight
import io.github.ray.greatpowers.shared.ui.ScrollCueKey
import io.github.ray.greatpowers.shared.ui.SheetContent
import io.github.ray.greatpowers.shared.ui.SheetSide
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * VAL-A11Y-005 on Home without the emulator, with the scroll cue rule of the S8 contrast test:
 * the Saved games sheet over the dimmed Home map, with more saves than it shows at once, is
 * scrolled down in small steps. At each step every whole text is measured in the rendered pixels
 * (background: the most frequent colour in its box; foreground: the colour of highest contrast
 * that covers enough pixels to be a glyph core, as in the S8 test). A text in the fade band of
 * the active scroll cue is faded on purpose, like a row cut by the edge, and is not held to
 * 4.5:1 there. Instead every such text, scrolled just clear of the band, reads at 4.5:1, and at
 * the end of the list the cue is gone and the last save's date reads at 4.5:1. The same scan
 * without the rule finds faded lines below 4.5:1, so the rule is what lets the test pass.
 */
@OptIn(ExperimentalTestApi::class)
class SavedGamesContrastTest {
    private val saves = (1..8).map { i ->
        SavedGame(SaveIndexEntry(saveId = "s$i", variant = "classical", human = "England", phase = PhaseDto(1900 + i, "Spring", "Movement"), phaseLabel = "Spring ${1900 + i} Movement", updatedAt = "2026-11-0${i}T18:30:00Z"))
    }

    private fun ratio(a: Int, b: Int): Double {
        val la = Color(a).luminance().toDouble()
        val lb = Color(b).luminance().toDouble()
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    /** Colour buckets (4 bits per channel) with their averaged colour and pixel count. */
    private fun buckets(px: IntArray): List<Pair<Int, Int>> = px.groupBy { ((it shr 12) and 0xF00) or ((it shr 8) and 0xF0) or ((it shr 4) and 0xF) }.values.map { l ->
        val r = l.sumOf { (it shr 16) and 0xFF } / l.size
        val g = l.sumOf { (it shr 8) and 0xFF } / l.size
        val b = l.sumOf { it and 0xFF } / l.size
        (0xFF shl 24 or (r shl 16) or (g shl 8) or b) to l.size
    }

    /** Contrast of the text in [b]: ratio, foreground, background. */
    private fun contrast(map: PixelMap, b: Rect): Triple<Double, Int, Int> {
        val px = ArrayList<Int>()
        for (y in b.top.toInt() until b.bottom.toInt().coerceAtMost(map.height)) for (x in b.left.toInt() until b.right.toInt().coerceAtMost(map.width)) px += map[x, y].let { c ->
            (0xFF shl 24) or ((c.red * 255 + 0.5f).toInt() shl 16) or ((c.green * 255 + 0.5f).toInt() shl 8) or (c.blue * 255 + 0.5f).toInt()
        }
        val all = buckets(px.toIntArray())
        val bg = all.maxBy { it.second }.first
        val fg = all.filter { it.second >= maxOf(4, px.size / 300) }.maxBy { ratio(it.first, bg) }.first
        return Triple(ratio(fg, bg), fg, bg)
    }

    private fun ComposeUiTest.column(): SemanticsNode = onNode(hasTestTag("saves-scroll")).fetchSemanticsNode()

    private fun ComposeUiTest.scroll(dy: Float) {
        onNode(hasTestTag("saves-scroll")).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, dy) }
        mainClock.advanceTimeBy(500)
        waitForIdle()
    }

    private fun ComposeUiTest.allTexts(): List<SemanticsNode> =
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes()

    /** Texts whole on screen: not cut by the sheet edge. */
    private fun ComposeUiTest.texts(): List<SemanticsNode> =
        allTexts()
            .filter { n -> n.boundsInRoot.let { it.width >= 4f && it.height >= 4f && it.width >= n.size.width * 0.9f && it.height >= n.size.height * 0.9f } }

    private val SemanticsNode.name get() = config.getOrNull(SemanticsProperties.TestTag) ?: config.getOrNull(SemanticsProperties.Text)?.joinToString().orEmpty()

    private fun fail(name: String, b: Rect, at: String, c: Triple<Double, Int, Int>) =
        "$name at ${b.top.toInt()}..${b.bottom.toInt()} px, $at: ${"%.2f".format(c.first)} < 4.5 (#%06X on #%06X)".format(c.second and 0xFFFFFF, c.third and 0xFFFFFF)

    @Test
    fun savedGamesTextsReadAtFourAndAHalfOnceClearOfTheScrollCue() {
        val plain = mutableListOf<String>() // every whole text, the rule off
        val failures = mutableListOf<String>() // the rule on
        val faded = linkedSetOf<String>()
        var checked = 0
        runAt {
            setContent {
                AppTheme {
                    Box(Modifier.fillMaxSize()) {
                        HomeBackdrop("classical", null)
                        MenuSheet(Overlay.SavedGames, SheetSide.Right, onClose = {}) { SavedGamesScreen(saves, SheetContent, onBack = {}) }
                    }
                }
            }
            mainClock.advanceTimeBy(2_000)
            waitForIdle()
            val band = ScrollCueHeight.value * density.density
            // A save card is about 110 dp tall: 160 dp of steps covers every line of a card in the band.
            val step = 6f * density.density
            while (true) {
                val map = onRoot().captureToImage().toPixelMap()
                val col = column()
                val cue = col.config.getOrNull(ScrollCueKey) == true
                val at = "scrolled ${"%.0f".format(col.config[SemanticsProperties.VerticalScrollAxisRange].value())} px"
                for (n in texts()) {
                    val b = n.boundsInRoot
                    val c = contrast(map, b)
                    checked++
                    if (c.first < 4.5) plain += fail(n.name, b, at, c)
                    if (cue && b.bottom > col.boundsInRoot.bottom - band) faded += n.name else if (c.first < 4.5) failures += fail(n.name, b, at, c)
                }
                if (!cue || col.config[SemanticsProperties.VerticalScrollAxisRange].value() > 160f * density.density) break
                scroll(step)
            }
            // Every faded text, scrolled just clear of the band, reads at 4.5:1.
            for (name in faded) {
                scroll(-1e6f)
                // Off screen a node keeps its place in the column: positionInRoot, not the clipped bounds.
                val n = allTexts().first { it.name == name }
                scroll(n.positionInRoot.y + n.size.height - (column().boundsInRoot.bottom - band) + 2f * density.density)
                val m = texts().firstOrNull { it.name == name }
                val col = column()
                if (m == null || (col.config[ScrollCueKey] && m.boundsInRoot.bottom > col.boundsInRoot.bottom - band)) {
                    failures += "$name: cannot be scrolled clear of the scroll cue"
                    continue
                }
                val c = contrast(onRoot().captureToImage().toPixelMap(), m.boundsInRoot)
                checked++
                if (c.first < 4.5) failures += fail(name, m.boundsInRoot, "clear of the scroll cue", c)
            }
            // At the end of the list the cue is gone and the last save's date reads at 4.5:1.
            scroll(1e6f)
            assertTrue(!column().config[ScrollCueKey], "the scroll cue shows at the end of the list")
            val last = texts().firstOrNull { it.name == "save-updated:s8" }
            if (last == null) {
                failures += "save-updated:s8 not whole at the end of the list"
            } else {
                val c = contrast(onRoot().captureToImage().toPixelMap(), last.boundsInRoot)
                checked++
                if (c.first < 4.5) failures += fail("save-updated:s8", last.boundsInRoot, "end of the list", c)
            }
        }
        println("Saved games contrast: $checked measures; ${faded.size} texts faded at some step: $faded; without the rule ${plain.size} below 4.5")
        plain.take(5).forEach { println("  without the rule: $it") }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
        // Without the rule the faded lines fail: the scan reaches the band, the test is not vacuous.
        assertTrue(plain.isNotEmpty(), "no line fell below 4.5:1 in the fade band: the scan never reached it")
        assertTrue(faded.any { it.startsWith("save-updated:") }, "no save date reached the fade band: $faded")
    }
}
