package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.toSize
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.fixtureVariants
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.AppAccessibility
import io.github.ray.greatpowers.shared.ui.AppTheme
import io.github.ray.greatpowers.shared.ui.LocalOverlayBounds
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.MenuSheet
import io.github.ray.greatpowers.shared.ui.NewGameScreen
import io.github.ray.greatpowers.shared.ui.Overlay
import io.github.ray.greatpowers.shared.ui.OverlayBounds
import io.github.ray.greatpowers.shared.ui.SheetContent
import io.github.ray.greatpowers.shared.ui.SheetSide
import io.github.ray.greatpowers.shared.ui.VariantsLoad
import io.github.ray.greatpowers.shared.ui.pickerVariants
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The map step of New game (VAL-MAPL-001..003): one vertical list of map rows, a row being the
 * thumbnail on the left and the name, powers, start year and power dots on the right. All rows
 * are composed; the subtitle gives the count and no sideways hint. On the OPPO's landscape screen
 * at text ×1, ×1.3 and ×2, in English and Russian, names take at most two lines, no row text is
 * cut, the last row can be scrolled to, and at ×1 two whole rows show without a scroll.
 */
@OptIn(ExperimentalTestApi::class)
class MapListTest {
    private val variants = fixtureVariants()
    private val picker = pickerVariants(variants)

    /** The New game sheet as the app shows it, on the map step; [onPick] hears the picks. */
    private fun ComposeUiTest.sheet(onPick: (String?) -> Unit = {}) {
        var picked by mutableStateOf<String?>(null)
        setContent {
            AppAccessibility(MemoryAppSettings()) {
                AppTheme {
                    CompositionLocalProvider(LocalOverlayBounds provides remember { OverlayBounds() }) {
                        Box(Modifier.fillMaxSize()) {
                            MenuSheet(Overlay.NewGame, SheetSide.Bottom, onClose = {}) {
                                NewGameScreen(VariantsLoad.Loaded(variants), picked, onPick = { picked = it; onPick(it) }, modifier = SheetContent, onStart = {}, onBack = {}, onRules = {})
                            }
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(500)
        waitForIdle()
    }

    private fun ComposeUiTest.node(tag: String) = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()

    /** The node's own box (not clipped to a scroll window). */
    private fun SemanticsNode.box() = Rect(positionInRoot, size.toSize())

    private fun ComposeUiTest.text(tag: String): String =
        node(tag).config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()

    private fun ComposeUiTest.layout(tag: String): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        node(tag).config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
        return out.single()
    }

    private fun ComposeUiTest.rowTags(): List<String> =
        onAllNodes(SemanticsMatcher("map row") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("variant:") == true })
            .fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }

    /** The window the sheet's vertical scroll shows. */
    private fun ComposeUiTest.window(): Rect = node("new-game-scroll").box()

    @Test
    fun mapsAreOneVerticalListWithACountAndNoSidewaysHint() {
        for ((locale, subtitle) in listOf("en" to "Choose a map (12 in all)", "ru" to "Выберите карту (всего 12)")) runAt(TestScreen.OPPO_IMMERSIVE, locale) {
            sheet()
            assertEquals(subtitle, text("choose-map"), locale)
            onNodeWithTag("map-cards").assertExistsCompat()
            val sideways = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange), useUnmergedTree = true).fetchSemanticsNodes()
            assertTrue(sideways.isEmpty(), "$locale: a sideways scroller on the map step: ${sideways.map { it.config.getOrNull(SemanticsProperties.TestTag) }}")
            assertEquals(picker.map { "variant:${it.id}" }, rowTags(), locale)
            val rows = picker.map { node("variant:${it.id}").box() }
            val list = node("map-cards").box()
            rows.forEachIndexed { i, r ->
                assertEquals(list.left, r.left, 1f, "$locale row $i left")
                assertEquals(list.width, r.width, 1f, "$locale row $i width")
                if (i > 0) assertTrue(r.top >= rows[i - 1].bottom, "$locale: row $i ${r} overlaps row ${i - 1} ${rows[i - 1]}")
            }
        }
    }

    @Test
    fun everyRowHasItsThumbnailLeftOfItsNamePowersYearAndDots() = runAt(TestScreen.OPPO_IMMERSIVE) {
        sheet()
        for (v in picker) {
            val row = node("variant:${v.id}").box()
            val thumb = node("variant-thumb:${v.id}").box()
            assertTrue(thumb.width > 0f && thumb.height > 0f, v.id)
            assertEquals(v.name, text("variant-name:${v.id}"))
            assertEquals("${v.nations.size} powers", text("variant-powers:${v.id}"))
            assertEquals("from ${v.startPhase.year}", text("variant-year:${v.id}"))
            val dots = node("variant-dots:${v.id}").box()
            assertTrue(dots.width > 0f && dots.height > 0f, v.id)
            for (tag in listOf("variant-thumb", "variant-name", "variant-powers", "variant-year", "variant-dots")) {
                val b = node("$tag:${v.id}").box()
                assertTrue(b.left >= row.left - 0.5f && b.right <= row.right + 0.5f && b.top >= row.top - 0.5f && b.bottom <= row.bottom + 0.5f, "${v.id}: $tag $b outside the row $row")
                if (tag != "variant-thumb") assertTrue(b.left >= thumb.right, "${v.id}: $tag $b not right of the thumbnail $thumb")
            }
            assertTrue(dots.top >= node("variant-name:${v.id}").box().bottom, "${v.id}: dots not under the name")
        }
    }

    @Test
    fun theFirstAndTheLastRowPickTheirMap() {
        for (v in listOf(picker.first(), picker.last())) runAt(TestScreen.OPPO_IMMERSIVE) {
            val picks = mutableListOf<String?>()
            sheet { picks += it }
            onNodeWithTag("variant:${v.id}").performScrollTo().performClick()
            mainClock.advanceTimeBy(500)
            waitForIdle()
            assertEquals(listOf<String?>(v.id), picks)
            assertEquals(v.nations.toSet(), onAllNodes(SemanticsMatcher("power") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("power:") == true }).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag].removePrefix("power:") }.toSet(), v.id)
        }
    }

    @Test
    fun rowsStayWholeAtEveryTextSizeInBothLanguages() {
        val failures = mutableListOf<String>()
        for (screen in listOf(TestScreen.OPPO_IMMERSIVE, TestScreen.SMALL)) for (scale in listOf(1f, 1.3f, 2f)) for (locale in listOf("en", "ru")) runAt(screen, locale, fontScale = scale) {
            val case = "$screen x$scale $locale"
            sheet()
            for (v in picker) {
                val name = layout("variant-name:${v.id}")
                if (name.lineCount > 2 || name.multiParagraph.didExceedMaxLines) failures += "$case ${v.id}: name in ${name.lineCount} lines, cut=${name.multiParagraph.didExceedMaxLines}"
                val row = node("variant:${v.id}").box()
                for (tag in listOf("variant-name", "variant-powers", "variant-year")) {
                    val l = layout("$tag:${v.id}")
                    if (l.multiParagraph.didExceedMaxLines || l.multiParagraph.height > l.size.height + 1f) failures += "$case ${v.id}: $tag is cut in its box"
                    val b = node("$tag:${v.id}").box()
                    if (b.right > row.right + 0.5f || b.bottom > row.bottom + 0.5f) failures += "$case ${v.id}: $tag $b cut by the row $row"
                }
                val dots = node("variant-dots:${v.id}").box()
                if (dots.bottom > row.bottom + 0.5f || dots.right > row.right + 0.5f) failures += "$case ${v.id}: dots $dots cut by the row $row"
            }
            if (scale == 1f && screen == TestScreen.OPPO_IMMERSIVE) {
                val w = window()
                val whole = picker.count { v -> node("variant:${v.id}").box().let { it.top >= w.top - 0.5f && it.bottom <= w.bottom + 0.5f } }
                if (whole < 2) failures += "$case: only $whole whole rows show without a scroll in $w"
            }
            val last = "variant:${picker.last().id}"
            onNodeWithTag(last).performScrollTo()
            waitForIdle()
            val w = window()
            val r = node(last).box()
            if (r.top < w.top - 0.5f || r.bottom > w.bottom + 0.5f) failures += "$case: the last row $r does not show whole in $w after the scroll"
        }
        assertTrue(failures.isEmpty(), "${failures.size} failures:\n" + failures.joinToString("\n"))
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertExistsCompat() { fetchSemanticsNode() }
}
