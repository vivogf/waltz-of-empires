package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.UnitMarkKey
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.fitWholeMap
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.AppAccessibility
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.RESULTS_NEXT_TAG
import io.github.ray.greatpowers.shared.ui.RESULTS_PANEL_TAG
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class WinterBuildHighlightTest {
    @Test
    fun highlightsEveryNewUnitOnlyOnTheAfterBoardOfWinterResults() = runAt(TestScreen.LARGE, locale = "en") {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val settings = MemoryAppSettings(false)
            val game = GameStateHolder(
                GameRepository(ScenarioFakeEngine()), scope, settings = settings,
            )
            // The real core fixture builds a French fleet, an English army and a Russian fleet on a split coast.
            game.load(Scenarios.save("f-build-a"))
            setContent {
                MaterialTheme {
                    AppAccessibility(settings) {
                        Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) }
                    }
                }
            }
            waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
            game.ready()
            waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 10_000)
            assertWinterLabels()
            fitWholeMap()
            val resultsCenters = unitCenters()
            assertHighlights("new results, After", resultsCenters, visible = true)

            onNodeWithTag("btn:results-before").performClick()
            assertNoBuiltUnits()
            assertHighlights("new results, Before", resultsCenters, visible = false)
            onNodeWithTag(RESULTS_NEXT_TAG).performClick()
            onNodeWithTag(RESULTS_PANEL_TAG).assertDoesNotExist()
            onNodeWithTag("phase-label").assertTextEquals("Spring 1902")
            assertHighlights("current board", unitCenters(), visible = false)

            onNodeWithTag("btn:menu").performClick()
            onNodeWithTag("menu:history").performClick()
            waitUntilAtLeastOneExists(hasTestTag(RESULTS_PANEL_TAG), 10_000)
            assertWinterLabels()
            fitWholeMap()
            val historyCenters = unitCenters()
            assertHighlights("history, After", historyCenters, visible = true)

            runOnIdle { settings.setColorBlind(true) }
            for (province in builtProvinces) {
                val unit = onNodeWithTag("unit:$province", useUnmergedTree = true).fetchSemanticsNode()
                assertNotNull(unit.config[UnitMarkKey], "$province is missing its power letter")
            }
            assertHighlights("history with power letters, After", unitCenters(), visible = true, badgeOnLeft = true)
            runOnIdle { settings.setColorBlind(false) }

            onNodeWithTag("btn:results-before").performClick()
            assertNoBuiltUnits()
            assertHighlights("history, Before", historyCenters, visible = false)
            onNodeWithTag(RESULTS_NEXT_TAG).performClick()
            onNodeWithTag(RESULTS_PANEL_TAG).assertDoesNotExist()
            onNodeWithTag("phase-label").assertTextEquals("Spring 1902")
            assertHighlights("current board after history", unitCenters(), visible = false)
        } finally {
            scope.cancel()
        }
    }

    private fun ComposeUiTest.assertWinterLabels() {
        onNodeWithTag("phase-label").assertTextEquals("Winter 1901 Adjustment")
        onNodeWithTag("results-shown", useUnmergedTree = true)
            .assertTextContains("Turn results. Winter 1901 Adjustment", substring = true)
    }

    private val builtProvinces = listOf("bre", "edi", "stp")

    private fun ComposeUiTest.unitCenters(): Map<String, Offset> = builtProvinces.associateWith { province ->
        val node = onNodeWithTag("unit:$province", useUnmergedTree = true).fetchSemanticsNode()
        node.layoutInfo.coordinates.localToRoot(Offset(node.size.width / 2f, node.size.height / 2f))
    }

    private fun ComposeUiTest.assertNoBuiltUnits() {
        for (province in builtProvinces) {
            onNodeWithTag("unit:$province", useUnmergedTree = true).assertDoesNotExist()
        }
    }

    private fun ComposeUiTest.assertHighlights(
        board: String,
        centers: Map<String, Offset>,
        visible: Boolean,
        badgeOnLeft: Boolean = false,
    ) {
        val pixels = onRoot().captureToImage().toPixelMap()
        for ((province, center) in centers) {
            val x = center.x.roundToInt()
            val y = center.y.roundToInt()
            // At fit zoom the build marker sits within 30 px of the token center.
            val radius = 30
            assertTrue(x - radius >= 0 && x + radius < pixels.width && y - radius >= 0 && y + radius < pixels.height,
                "$board: $province must be fully on screen")
            var badgePixels = 0
            var greenOutsideBadgeQuadrant = 0
            for (row in y - radius..y + radius) {
                for (column in x - radius..x + radius) {
                    if (pixels[column, row] != Color(0xFF4ADE80)) continue
                    val onBadgeSide = if (badgeOnLeft) column < x else column > x
                    if (onBadgeSide && row < y) {
                        badgePixels++
                    } else {
                        greenOutsideBadgeQuadrant++
                    }
                }
            }
            assertEquals(0, greenOutsideBadgeQuadrant, "$board: $province has green outside the build badge quadrant")
            if (visible) {
                assertTrue(badgePixels >= 10, "$board: $province has only $badgePixels green build badge pixels")
            } else {
                assertEquals(0, badgePixels, "$board: $province has an unexpected green build badge")
            }
        }
    }
}
