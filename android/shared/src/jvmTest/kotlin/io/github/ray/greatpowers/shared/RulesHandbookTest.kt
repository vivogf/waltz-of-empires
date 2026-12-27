package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.ray.greatpowers.shared.testing.fixtureVariants
import io.github.ray.greatpowers.shared.ui.AppAccessibility
import io.github.ray.greatpowers.shared.ui.AppTheme
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.RulesScreen
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class RulesHandbookTest {
    private fun runRulesTest(
        size: Size = Size(1600f, 1200f),
        locale: String = "en",
        block: androidx.compose.ui.test.ComposeUiTest.() -> Unit,
    ) {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(locale))
        try {
            runSkikoComposeUiTest(size, Density(2f, 1f)) { block() }
        } finally {
            Locale.setDefault(previous)
        }
    }

    private fun androidx.compose.ui.test.ComposeUiTest.textOf(tag: String): String =
        onNodeWithTag(tag)
            .fetchSemanticsNode()
            .config[SemanticsProperties.Text]
            .joinToString(separator = "") { it.text }

    @Test
    fun rulesHeaderAndTextRenderImmediatelyWhenVariantPresent() {
        val classical = fixtureVariants().first { it.id == "classical" }
        runRulesTest(locale = "en") {
            setContent {
                AppAccessibility(MemoryAppSettings()) {
                    AppTheme {
                        RulesScreen(classical, onBack = {}, modifier = Modifier.fillMaxSize())
                    }
                }
            }
            waitForIdle()
            onNodeWithTag("rules-title").assertIsDisplayed()
            onNodeWithTag("rules-text").assertIsDisplayed()
            assertTrue(textOf("rules-text").isNotBlank(), "rules-text must be immediately populated")
            // Without onOpenLesson, tutorial buttons stay hidden.
            assertEquals(0, onAllNodesWithTag("rules-try:move").fetchSemanticsNodes().size)
        }
    }

    @Test
    fun filterChipsNarrowDisplayedCards() {
        val classical = fixtureVariants().first { it.id == "classical" }
        runRulesTest(locale = "en") {
            setContent {
                AppAccessibility(MemoryAppSettings()) {
                    AppTheme {
                        RulesScreen(classical, onBack = {}, modifier = Modifier.fillMaxSize())
                    }
                }
            }
            waitForIdle()
            assertEquals(1, onAllNodesWithTag("rules-card:move").fetchSemanticsNodes().size)
            assertEquals(1, onAllNodesWithTag("rules-card:convoy").fetchSemanticsNodes().size)

            onNodeWithTag("rules-filter:fleet").performScrollTo().performClick()
            waitForIdle()
            assertEquals(1, onAllNodesWithTag("rules-card:convoy").fetchSemanticsNodes().size)
            assertEquals(0, onAllNodesWithTag("rules-card:move").fetchSemanticsNodes().size)

            onNodeWithTag("rules-filter:all").performScrollTo().performClick()
            waitForIdle()
            assertEquals(1, onAllNodesWithTag("rules-card:move").fetchSemanticsNodes().size)
        }
    }

    @Test
    fun supportToggleSwitchesCaptionText() {
        val classical = fixtureVariants().first { it.id == "classical" }
        runRulesTest(locale = "en") {
            setContent {
                AppAccessibility(MemoryAppSettings()) {
                    AppTheme {
                        RulesScreen(classical, onBack = {}, modifier = Modifier.fillMaxSize())
                    }
                }
            }
            waitForIdle()
            val beforeCaption = textOf("rules-caption:support")
            onNodeWithTag("rules-toggle:support:after").performScrollTo().performClick()
            waitForIdle()
            val afterCaption = textOf("rules-caption:support")
            assertNotEquals(beforeCaption, afterCaption, "Toggling after must change support caption")

            onNodeWithTag("rules-toggle:support:before").performScrollTo().performClick()
            waitForIdle()
            assertEquals(beforeCaption, textOf("rules-caption:support"))
        }
    }

    @Test
    fun tryButtonsInvokeExpectedLessonNumbers() {
        val classical = fixtureVariants().first { it.id == "classical" }
        val opened = mutableListOf<Int>()
        runRulesTest(locale = "ru") {
            setContent {
                AppAccessibility(MemoryAppSettings()) {
                    AppTheme {
                        RulesScreen(
                            classical,
                            onBack = {},
                            modifier = Modifier.fillMaxSize(),
                            onOpenLesson = { opened += it },
                        )
                    }
                }
            }
            waitForIdle()
            val move = onNodeWithTag("rules-try:move").performScrollTo()
            val moveBounds = move.fetchSemanticsNode().boundsInRoot
            val supportBounds = onNodeWithTag("rules-try:support").fetchSemanticsNode().boundsInRoot
            assertTrue(supportBounds.left >= moveBounds.right, "Normal text keeps the cards side by side")
            assertEquals(moveBounds.top, supportBounds.top, 1f, "Tutorial buttons align across both columns")
            move.performClick()
            onNodeWithTag("rules-try:support").performScrollTo().performClick()
            onNodeWithTag("rules-try:convoy").performScrollTo().performClick()
            onNodeWithTag("rules-try:cut").performScrollTo().performClick()
            onNodeWithTag("rules-try:build").performScrollTo().performClick()
            waitForIdle()
            assertEquals(listOf(1, 2, 3, 4, 5), opened)
        }
    }
}
