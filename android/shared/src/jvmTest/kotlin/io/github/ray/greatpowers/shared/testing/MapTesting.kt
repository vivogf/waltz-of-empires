package io.github.ray.greatpowers.shared.testing

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.ui.READY_CONFIRM_BUTTON_TAG
import io.github.ray.greatpowers.shared.ui.READY_CONFIRM_TAG
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher

/**
 * Presses End turn anyway when Ready opened its confirmation card (orders missing); with
 * complete orders Ready advanced at once and there is no card to press.
 */
@OptIn(ExperimentalTestApi::class)
fun ComposeUiTest.endTurnAnywayIfAsked() {
    waitForIdle()
    if (onAllNodes(hasTestTag(READY_CONFIRM_TAG)).fetchSemanticsNodes().isNotEmpty()) {
        onNodeWithTag(READY_CONFIRM_BUTTON_TAG).performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
    }
}

/**
 * Sets the map to zoom 1 (the whole map in the screen) through its accessibility action.
 * The game opens at cover-width around the human's home centres; tests that tap anchors
 * across the whole map start from the fit view.
 */
@OptIn(ExperimentalTestApi::class)
fun ComposeUiTest.fitWholeMap() {
    val node = onNodeWithTag(MAP_TAG).fetchSemanticsNode()
    runOnIdle { node.config[SemanticsActions.CustomActions].single().action() }
    waitForIdle()
}

/**
 * HUD parts that float over the map and take the touches inside their bounds: the pills and
 * buttons, the orders handle and sheet, the tutorial's coach-mark card and the chips of the order arc.
 */
val HUD_TAGS = listOf(
    "top-bar", "top-bar-glass", "rail", "restore-glass", "btn:hide-hud", "btn:show-hud", "unit-column", "phase-pill", "btn:menu", "sheet:menu", "btn:skip-anim", "prompt-pill", "hint-pill",
    "orders-handle", "sheet:orders", "btn:ready", "start-card", "coach-mark",
)

private val HUD_PREFIXES = listOf("order-type:", "choice:", "toggle:via-convoy")

private val hudNode = SemanticsMatcher("HUD part") { n ->
    val tag = n.config.getOrNull(SemanticsProperties.TestTag) ?: return@SemanticsMatcher false
    tag in HUD_TAGS || HUD_PREFIXES.any { tag.startsWith(it) }
}

/**
 * Taps the map node [tag] (`province:`, `unit:`, `unit-dislodged:` or a target dot `target:`) like a player: a real
 * touch at its centre when that point shows the map. A node off screen or under a HUD overlay
 * gets the accessibility click instead (a unit's goes to its province node). An open orders
 * sheet is closed first.
 */
@OptIn(ExperimentalTestApi::class)
fun ComposeUiTest.tapMapNode(tag: String) {
    // A map tap with the orders sheet open only closes the sheet: close it first, as a player would.
    if (onAllNodes(hasTestTag("sheet:orders")).fetchSemanticsNodes().isNotEmpty()) {
        onNodeWithTag("orders-handle").performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
    }
    // The node's own centre: boundsInRoot is clipped to the map, so its centre moves at the edges.
    val node = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
    val c: Offset = node.layoutInfo.coordinates.localToRoot(Offset(node.size.width / 2f, node.size.height / 2f))
    val map = onNodeWithTag(MAP_TAG).fetchSemanticsNode().boundsInRoot
    val covered = !map.contains(c) || onAllNodes(hudNode, useUnmergedTree = true).fetchSemanticsNodes().any { it.boundsInRoot.contains(c) }
    if (!covered) {
        onRoot().performTouchInput { click(c) }
    } else {
        val target = if (tag.startsWith("unit:")) "province:" + tag.removePrefix("unit:") else tag
        onNodeWithTag(target).performSemanticsAction(SemanticsActions.OnClick)
    }
    waitForIdle()
}

/** True for the tags of the map's own nodes. */
fun isMapNodeTag(tag: String): Boolean =
    tag.startsWith("province:") || tag.startsWith("unit:") || tag.startsWith("unit-dislodged:")
