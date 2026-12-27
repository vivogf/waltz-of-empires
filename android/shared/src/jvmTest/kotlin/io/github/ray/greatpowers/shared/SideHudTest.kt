package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.ArcSide
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.FAN_HALF_SPAN
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.HINT_PILL_TAG
import io.github.ray.greatpowers.shared.ui.HudGrid
import io.github.ray.greatpowers.shared.ui.HudPrefs
import io.github.ray.greatpowers.shared.ui.LocalHudPrefs
import io.github.ray.greatpowers.shared.ui.LocalMapCovers
import io.github.ray.greatpowers.shared.ui.LocalTestCutouts
import io.github.ray.greatpowers.shared.ui.LocalTestInsets
import io.github.ray.greatpowers.shared.ui.MapCovers
import io.github.ray.greatpowers.shared.ui.ORDER_ARC_TAG
import io.github.ray.greatpowers.shared.ui.PROMPT_PILL_TAG
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.PanelTap
import io.github.ray.greatpowers.shared.ui.SettingsScreen
import io.github.ray.greatpowers.shared.ui.fanCentres
import io.github.ray.greatpowers.shared.ui.fanDepth
import io.github.ray.greatpowers.shared.ui.newGameConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The side HUD: the size of the fan room the camera keeps, the fan's fixed slots on each side,
 * the two HUD settings (fan labels, left-handed) and how the HUD and the fan follow them, the
 * orders sheet and the back button of a pick, and the taps that must not enter an order.
 */
@OptIn(ExperimentalTestApi::class)
class SideHudTest {
    private val screen = TestScreen.PHONE
    private val dp = screen.density.density

    private class Opened(val game: GameStateHolder, val scope: CoroutineScope, val covers: MapCovers)

    private fun ComposeUiTest.open(
        prefs: HudPrefs = HudPrefs(),
        clock: () -> Long = { 0L },
        guardMs: Long = 0,
        scenario: String = "f-start",
        camera: Boolean = false,
        insets: WindowInsets? = null,
        cutouts: List<Rect> = emptyList(),
    ): Opened {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = GameStateHolder(GameRepository(ScenarioFakeEngine()), scope, clock, settings = MemoryAppSettings(false))
            .apply { pickGuardMs = guardMs }
        if (scenario == "f-start") game.newGame(newGameConfig("England", "normal", seed = 1)) else game.load(Scenarios.save(scenario))
        var covers: MapCovers? = null
        setContent {
            covers = LocalMapCovers.current
            CompositionLocalProvider(LocalHudPrefs provides prefs, LocalTestInsets provides insets, LocalTestCutouts provides cutouts) {
                MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}, selectionCamera = camera) } }
            }
        }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null }
        waitForIdle()
        return Opened(game, scope, covers!!)
    }

    private fun ComposeUiTest.has(tag: String): Boolean = onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.bounds(tag: String): Rect = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.tags(prefix: String): List<String> =
        onAllNodes(SemanticsMatcher("tag $prefix") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true })
            .fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }

    private fun ComposeUiTest.selectLon(o: Opened) {
        runOnIdle { o.game.select("lon") }
        waitUntilAtLeastOneExists(hasTestTag("order-type:Move"), 5_000)
        waitForIdle()
    }

    @Test
    fun theCameraKeepsRoomForTheWholeFan() {
        // Disc 44 dp out plus half a 48 dp tap area, plus a 90 dp label and its 6 dp gap.
        assertEquals(164.dp, fanDepth(true))
        assertEquals(68.dp, fanDepth(false))
        // Four 48 dp slots.
        assertEquals(96.dp, FAN_HALF_SPAN)
    }

    @Test
    fun theFanSlotsRunTopToBottomOnTheirSideOnly() {
        for (side in listOf(ArcSide.Right, ArcSide.Left)) {
            val c = fanCentres(4, listOf(0, 1, 2, 3), side)
            assertTrue(c.zipWithNext().all { (a, b) -> a.y < b.y }, "$side: $c")
            assertTrue(c.all { if (side == ArcSide.Right) it.x > 0f else it.x < 0f }, "$side: $c")
            assertTrue(c.all { kotlin.math.abs(it.y) <= FAN_HALF_SPAN.value }, "$side: $c")
        }
        assertEquals(fanCentres(4, listOf(1), ArcSide.Right).single().x, -fanCentres(4, listOf(1), ArcSide.Left).single().x)
    }

    @Test
    fun bothHudSettingsSwitchAndShowTheirState() = runAt(screen) {
        val settings = MemoryAppSettings()
        setContent { MaterialTheme { Surface { SettingsScreen(settings, onBack = {}, Modifier.fillMaxSize()) } } }
        assertTrue(settings.orderLabels.value)
        assertFalse(settings.leftHanded.value)
        onNodeWithTag("setting:order-labels").performScrollTo().performClick()
        onNodeWithTag("setting:left-handed").performScrollTo().performClick()
        waitForIdle()
        assertFalse(settings.orderLabels.value)
        assertTrue(settings.leftHanded.value)
        onNodeWithTag("setting:left-handed").performScrollTo().performClick()
        waitForIdle()
        assertFalse(settings.leftHanded.value)
    }

    /** Share of the screen (0..1) not under a panel that reports itself with coversMap. */
    private fun freeShare(o: Opened): Float {
        val rects = o.covers.rects.toList()
        val w = screen.size.width
        val h = screen.size.height
        var free = 0
        var all = 0
        var y = 2f
        while (y < h) {
            var x = 2f
            while (x < w) {
                all++
                if (rects.none { it.contains(Offset(x, y)) }) free++
                x += 4f
            }
            y += 4f
        }
        return free.toFloat() / all
    }

    /**
     * The compact frame on the screen edges: the top bar 32 dp tall at the top start with the eye
     * at its end (a 48 dp tap cell), the rail 56 dp wide on the end edge from the top to the
     * bottom edge (the 48 dp menu cell, the unit tiles, Ready in the corner),
     * no bottom line while idle; at least 85 % of the screen is map idle and 75 % with a unit
     * selected. Left-handed mirrors it.
     */
    @Test
    fun theCompactFrameKeepsTheMapFreeAndMirrorsForLeftHands() {
        for (left in listOf(false, true)) runAt(screen) {
            // With the camera, as in a game: it keeps the fan's room on its side of the unit.
            val o = open(HudPrefs(orderLabels = true, leftHanded = left), camera = true)
            try {
                val w = screen.size.width.toFloat()
                val h = screen.size.height.toFloat()
                val bar = bounds("top-bar")
                val hide = bounds("btn:hide-hud")
                val menu = bounds("btn:menu")
                val column = bounds("unit-column")
                val ready = bounds("btn:ready")
                assertEquals(0f, bar.top, 1f, "left=$left bar $bar")
                assertEquals(32f * dp, bar.height, 1f, "bar height")
                assertEquals(0f, hide.top, 1f, "hide $hide")
                assertEquals(48f * dp, hide.width, 1f, "hide $hide")
                assertEquals(48f * dp, hide.height, 1f, "hide $hide")
                // The glass of the frame reaches the screen edges: the rail from top to bottom.
                val rail = bounds("rail")
                assertEquals(0f, rail.top, 1f, "rail $rail")
                assertEquals(h, rail.bottom, 1f, "rail $rail")
                assertEquals(0f, bounds("menu-glass").top, 1f, "menu glass")
                assertEquals(h, bounds("ready-glass").bottom, 1f, "ready glass")
                assertEquals(0f, menu.top, 1f, "menu $menu")
                assertEquals(48f * dp, menu.height, 1f, "menu $menu")
                assertEquals(56f * dp, menu.width, 1f, "rail width $menu")
                assertEquals(menu.bottom, column.top, 1f, "column $column")
                assertEquals(56f * dp, column.width, 1f, "column $column")
                if (left) {
                    assertEquals(w, bar.right, 1f, "bar $bar")
                    // The eye is inside the bar at its map-side end; its tap cell reaches below unseen.
                    assertEquals(bar.left, hide.left, 1f, "hide $hide bar $bar")
                    assertEquals(0f, rail.left, 1f, "rail $rail")
                    assertEquals(0f, menu.left, 1f, "menu $menu")
                    assertEquals(0f, column.left, 1f, "column $column")
                } else {
                    assertEquals(0f, bar.left, 1f, "bar $bar")
                    assertEquals(bar.right, hide.right, 1f, "hide $hide bar $bar")
                    assertEquals(w, rail.right, 1f, "rail $rail")
                    assertEquals(w, menu.right, 1f, "menu $menu")
                    assertEquals(w, column.right, 1f, "column $column")
                }
                // Ready: a 48 dp cell in the corner inside the rail's 4 dp padding.
                assertEquals(h - 4f * dp, ready.bottom, 1f, "ready $ready")
                assertEquals(48f * dp, ready.height, 1f, "ready $ready")
                assertEquals(column.center.x, ready.center.x, 1f, "ready $ready column $column")
                onAllNodesWithTag("unit-tile:lon").fetchSemanticsNodes().single().boundsInRoot.let {
                    assertEquals(48f * dp, it.height, 1f, "tile cell height")
                    assertEquals(48f * dp, it.width, 1f, "tile cell width")
                }
                // Idle: no order line; the bottom edge is the map's.
                assertFalse(has("order-line-glass") || has(HINT_PILL_TAG), "a line shows while idle")
                val idle = freeShare(o)
                println("free map left=$left idle ${"%.1f".format(idle * 100)} %")
                assertTrue(idle >= 0.85f, "left=$left idle free map $idle")
                // Selected: the line on the bottom edge at the start, its glass 36 dp tall.
                selectLon(o)
                waitUntil(timeoutMillis = 5_000) { !o.game.orders.value.busy }
                mainClock.advanceTimeBy(1_000)
                waitForIdle()
                val line = bounds(PROMPT_PILL_TAG)
                assertEquals(h, line.bottom, 1f, "line $line")
                if (left) assertEquals(w, line.right, 1f, "line $line") else assertEquals(0f, line.left, 1f, "line $line")
                val glass = bounds("order-line-glass")
                assertEquals(36f * dp, glass.height, 1f, "line glass $glass")
                assertEquals(h, glass.bottom, 1f, "line glass $glass")
                val picked = freeShare(o)
                println("free map left=$left selected ${"%.1f".format(picked * 100)} %")
                assertTrue(picked >= 0.75f, "left=$left selected free map $picked")
                // The fan opens on the same side as the rail.
                val unit = bounds("unit:lon").center
                for (t in tags("order-type:") + tags("order-off:")) {
                    val b = bounds(t)
                    if (left) assertTrue(b.center.x < unit.x, "left-handed $t $b, unit $unit") else assertTrue(b.center.x > unit.x, "$t $b, unit $unit")
                }
            } finally {
                o.scope.cancel()
            }
        }
    }

    /**
     * A cutout on the map's side of the screen (its inset on that whole edge) pushes in the top
     * bar only when it lies in the bar's band at the top, and the order line only when it lies in
     * the line's band at the bottom; a hole in the middle of the edge or on the rail's side leaves
     * both at the screen edge. Both hands.
     */
    @Test
    fun theTopBarAndTheLineKeepTheCutoutInsetOnlyInTheirBand() {
        val inset = 45f
        val w = screen.size.width
        val h = screen.size.height
        // Rect rows in dp: (top, bottom), and whether the bar and the line must keep the inset.
        val cases = listOf(
            "top corner" to Triple(0f to 40f, true, false),
            "middle" to Triple(150f to 200f, false, false),
            "bottom corner" to Triple(320f to 360f, false, true),
            "whole edge" to Triple(0f to 360f, true, true),
            "rail side" to Triple(0f to 360f, false, false),
        )
        val failures = mutableListOf<String>()
        for (left in listOf(false, true)) for ((name, case) in cases) runAt(screen) {
            val (rows, bar, line) = case
            // The map's side is the left one, mirrored the right one; "rail side" the other.
            val onLeft = (name == "rail side") == left
            val x0 = if (onLeft) 0f else w - inset * dp
            val rect = Rect(x0, rows.first * dp, x0 + inset * dp, rows.second * dp)
            val px = (inset * dp).toInt()
            val insets = if (onLeft) WindowInsets(left = px) else WindowInsets(right = px)
            val o = open(HudPrefs(leftHanded = left), insets = insets, cutouts = listOf(rect))
            try {
                val c = "left=$left $name"
                // The bar's content from the screen edge: the pill starts [HudGrid.GAP] in.
                val pill = bounds("phase-pill")
                val barPad = if (left) (w - pill.right) / dp else pill.left / dp - HudGrid.GAP.value
                if (bar != (barPad >= inset - 1f)) failures += "$c: the top bar's content is %.0f dp from the edge".format(barPad)
                if (pill.overlaps(rect)) failures += "$c: the top bar $pill is under the cutout $rect"
                selectLon(o)
                waitUntil(timeoutMillis = 5_000) { !o.game.orders.value.busy }
                mainClock.advanceTimeBy(1_000)
                waitForIdle()
                val glass = bounds("order-line-glass")
                val cancel = bounds("btn:cancel-order")
                // Not mirrored the glass holds the line's start; mirrored the cancel cell ends it.
                val linePad = if (left) (w - cancel.right) / dp else (bounds("order-unit").left - glass.left) / dp - (HudGrid.PAD + HudGrid.ICON + HudGrid.GAP).value
                if (line != (linePad >= inset - 1f)) failures += "$c: the order line's content is %.0f dp from the edge".format(linePad)
                for (t in listOf("order-unit", "btn:cancel-order")) if (bounds(t).overlaps(rect)) failures += "$c: $t ${bounds(t)} is under the cutout $rect"
                assertEquals(h, glass.bottom, 1f, "$c line glass $glass")
            } finally {
                o.scope.cancel()
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    /**
     * The orders sheet and the menu open under the top row: they never cover the top bar or the
     * hide button's tap cell, so a tap there hides the frame. Phone and small screen, normal and
     * very large text (a taller bar), both hands.
     */
    @Test
    fun theSheetAndTheMenuOpenUnderTheTopRow() {
        for (s in listOf(TestScreen.PHONE, TestScreen.SMALL)) for (scale in listOf(1f, 2.6f)) for (left in listOf(false, true)) runAt(s, fontScale = scale) {
            val o = open(HudPrefs(leftHanded = left))
            try {
                val bar = bounds("top-bar")
                val hide = bounds("btn:hide-hud")
                onNodeWithTag("orders-handle").performClick()
                waitUntilAtLeastOneExists(hasTestTag("sheet:orders"), 5_000)
                mainClock.advanceTimeBy(1_000)
                waitForIdle()
                val sheet = bounds("sheet:orders")
                assertFalse(sheet.overlaps(hide) || sheet.overlaps(bar), "$s x$scale left=$left sheet $sheet bar $bar hide $hide")
                onNodeWithTag("btn:menu").performClick()
                waitUntilAtLeastOneExists(hasTestTag("sheet:menu"), 5_000)
                mainClock.advanceTimeBy(1_000)
                waitForIdle()
                val menu = bounds("sheet:menu")
                assertFalse(menu.overlaps(hide) || menu.overlaps(bar), "$s x$scale left=$left menu $menu bar $bar hide $hide")
                onNodeWithTag("btn:menu").performClick()
                waitForIdle()
                onNodeWithTag("btn:hide-hud").performClick()
                waitForIdle()
                assertTrue(o.game.hudHidden.value, "$s x$scale left=$left: the hide tap did not hide")
            } finally {
                o.scope.cancel()
            }
        }
    }

    /**
     * With a unit's order line on screen the orders sheet ends above it, also when large text
     * makes the line taller (two lines at 2.0, a taller line at 2.6).
     */
    @Test
    fun theSheetEndsAboveTheOrderLine() {
        for (s in listOf(TestScreen.PHONE, TestScreen.SMALL)) for (scale in listOf(1f, 2f, 2.6f)) for (left in listOf(false, true)) runAt(s, fontScale = scale) {
            val o = open(HudPrefs(leftHanded = left))
            try {
                runOnIdle { o.game.selectUnit("lon") }
                waitUntilAtLeastOneExists(hasTestTag("order-type:Move"), 5_000)
                onNodeWithTag("order-type:Move").performClick()
                waitUntilAtLeastOneExists(hasTestTag("btn:back-to-types"), 5_000)
                runOnIdle { o.game.openSheet() }
                waitUntilAtLeastOneExists(hasTestTag("sheet:orders"), 5_000)
                mainClock.advanceTimeBy(1_000)
                waitForIdle()
                val sheet = bounds("sheet:orders")
                for (t in listOf("order-line-glass", PROMPT_PILL_TAG)) {
                    val line = bounds(t)
                    assertFalse(sheet.overlaps(line), "$s x$scale left=$left sheet $sheet $t $line")
                }
            } finally {
                o.scope.cancel()
            }
        }
    }

    /** The order line shows only while a unit or province is selected, never while idle. */
    @Test
    fun theOrderLineShowsOnlyWhileSomethingIsSelected() = runAt(screen) {
        val o = open()
        try {
            assertFalse(has("order-line-glass") || has(HINT_PILL_TAG), "a line shows before a selection")
            selectLon(o)
            assertTrue(has("order-line-glass"), "no line for the selected unit")
            onNodeWithTag("order-type:Hold").performClick()
            waitUntil(timeoutMillis = 5_000) { o.game.orders.value.draft == null && !o.game.orders.value.busy }
            waitForIdle()
            assertFalse(has("order-line-glass") || has(HINT_PILL_TAG), "a line stays after the order")
            selectLon(o)
            onNodeWithTag("btn:cancel-order").performClick()
            waitForIdle()
            assertFalse(has("order-line-glass") || has(HINT_PILL_TAG), "a line stays after cancel")
        } finally {
            o.scope.cancel()
        }
    }

    /**
     * The hide button leaves only the restore button: the map is the whole screen but for that
     * button. A unit still gets its fan and its order line; restore brings the frame back. The
     * state outlives the screen (rotation, resume) and changes only by the player.
     */
    @Test
    fun hideLeavesOnlyTheRestoreButtonAndOutlivesTheScreen() = runAt(screen) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = GameStateHolder(GameRepository(ScenarioFakeEngine()), scope, settings = MemoryAppSettings(false)).apply { pickGuardMs = 0 }
        game.newGame(newGameConfig("England", "normal", seed = 1))
        var covers: MapCovers? = null
        var shown by mutableStateOf(true)
        setContent {
            covers = LocalMapCovers.current
            MaterialTheme { Surface { if (shown) GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) } }
        }
        val o = Opened(game, scope, covers!!)
        try {
            waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
            waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null }
            onNodeWithTag("btn:hide-hud").performClick()
            waitForIdle()
            mainClock.advanceTimeBy(1_000)
            for (t in listOf("top-bar", "btn:menu", "unit-column", "btn:ready", "btn:hide-hud")) assertFalse(has(t), "$t shows while hidden")
            val restore = bounds("btn:show-hud")
            assertEquals(48f * dp, restore.width, 1f, "restore $restore")
            assertEquals(screen.size.width.toFloat(), restore.right, 1f, "restore $restore")
            assertEquals(0f, restore.top, 1f, "restore $restore")
            // Its glass is 44 dp in the corner, on the two screen edges.
            val restoreGlass = bounds("restore-glass")
            assertEquals(44f * dp, restoreGlass.width, 1f, "restore glass $restoreGlass")
            assertEquals(screen.size.width.toFloat(), restoreGlass.right, 1f, "restore glass $restoreGlass")
            assertEquals(0f, restoreGlass.top, 1f, "restore glass $restoreGlass")
            val hidden = freeShare(o)
            println("free map hidden ${"%.1f".format(hidden * 100)} %")
            assertTrue(hidden >= 0.99f, "hidden free map $hidden")
            // A unit on the map still gets its fan and its line.
            runOnIdle { game.selectUnit("lon") }
            waitUntilAtLeastOneExists(hasTestTag("order-type:Move"), 5_000)
            assertTrue(has("order-line-glass"), "no line while hidden")
            assertFalse(has("btn:ready"), "Ready shows while hidden")
            // The screen goes and comes back (rotation, resume): still hidden.
            shown = false
            waitForIdle()
            shown = true
            waitUntilAtLeastOneExists(hasTestTag("btn:show-hud"), 5_000)
            assertFalse(has("top-bar"), "the frame came back by itself")
            onNodeWithTag("btn:show-hud").performClick()
            waitForIdle()
            for (t in listOf("top-bar", "btn:menu", "unit-column", "btn:ready", "btn:hide-hud")) assertTrue(has(t), "$t missing after restore")
            assertFalse(has("btn:show-hud"), "restore stays after restore")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun withoutLabelsTheFanShowsIconsAndStillNamesEachButton() = runAt(screen) {
        val o = open(HudPrefs(orderLabels = false))
        try {
            selectLon(o)
            for (t in tags("order-type:") + tags("order-off:")) {
                val n = onNodeWithTag(t).fetchSemanticsNode()
                assertTrue(n.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty(), "$t shows a label")
                assertTrue(!n.config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty(), "$t has no spoken name")
                assertTrue(n.boundsInRoot.width <= 48f * dp + 1f, "$t ${n.boundsInRoot} wider than its tap area")
            }
        } finally {
            o.scope.cancel()
        }
    }

    /**
     * With labels on, an army's Move pick (F-CONVOY's A yor) shows no fan buttons at all: no
     * order type, choice or switch at the unit. The via-convoy switch is in the order line and
     * keeps its name for TalkBack. English and Russian.
     */
    @Test
    fun afterMoveTheFanHasNoButtonsAndTheSwitchIsInTheLine() {
        for ((locale, via) in listOf("en" to "Via convoy", "ru" to "Через конвой")) runAt(screen, locale) {
            val o = open(HudPrefs(orderLabels = true), scenario = "f-convoy")
            try {
                runOnIdle { o.game.select("yor") }
                waitUntilAtLeastOneExists(hasTestTag("order-type:Move"), 5_000)
                onNodeWithTag("order-type:Move").performClick()
                waitUntilAtLeastOneExists(hasTestTag("toggle:via-convoy"), 5_000)
                waitForIdle()
                assertTrue(tags("target:").isNotEmpty(), "$locale: no target dots")
                assertFalse(has(ORDER_ARC_TAG), "$locale: the fan stays open")
                assertEquals(emptyList(), tags("order-type:") + tags("order-off:") + tags("choice:"), "$locale: fan buttons")
                onNode(hasTestTag("toggle:via-convoy") and hasAnyAncestor(hasTestTag(PROMPT_PILL_TAG))).assertExists("$locale: the switch is not in the order line")
                assertEquals(listOf(via), onNodeWithTag("toggle:via-convoy").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.map { it.text })
            } finally {
                o.scope.cancel()
            }
        }
    }

    /**
     * With labels on and no target dots on the map, the fan keeps its labels: the order types of
     * a Movement unit (no targets before a type is chosen) and a build in the Adjustment phase.
     */
    @Test
    fun withoutTargetDotsTheFanKeepsItsLabels() {
        runAt(screen) {
            val o = open(HudPrefs(orderLabels = true))
            try {
                selectLon(o)
                assertTrue(tags("target:").isEmpty(), "target dots before an order type: ${tags("target:")}")
                val move = onNodeWithTag("order-type:Move").fetchSemanticsNode()
                assertEquals(listOf("Move"), move.config.getOrNull(SemanticsProperties.Text)?.map { it.text })
                assertTrue(move.boundsInRoot.width > 48f * dp + 1f, "Move ${move.boundsInRoot} has no label beside it")
            } finally {
                o.scope.cancel()
            }
        }
        runAt(screen) {
            val o = open(HudPrefs(orderLabels = true), scenario = "f-build")
            try {
                runOnIdle { o.game.selectUnit("mos") }
                waitUntilAtLeastOneExists(hasTestTag("order-type:Build"), 5_000)
                waitForIdle()
                assertTrue(tags("target:").isEmpty(), "target dots in a build: ${tags("target:")}")
                val build = onNodeWithTag("order-type:Build").fetchSemanticsNode()
                assertEquals(listOf("Build"), build.config.getOrNull(SemanticsProperties.Text)?.map { it.text })
                assertTrue(build.boundsInRoot.width > 48f * dp + 1f, "Build ${build.boundsInRoot} has no label beside it")
            } finally {
                o.scope.cancel()
            }
        }
    }

    @Test
    fun theOrdersButtonOpensAndClosesTheSheetAndBackReturnsToTypes() = runAt(screen) {
        val o = open()
        try {
            onNodeWithTag("orders-handle").performClick()
            waitUntilAtLeastOneExists(hasTestTag("sheet:orders"), 5_000)
            onNodeWithTag("btn:close-orders").performClick()
            waitUntilDoesNotExist(hasTestTag("sheet:orders"), 5_000)
            onNodeWithTag("orders-handle").performClick()
            waitUntilAtLeastOneExists(hasTestTag("sheet:orders"), 5_000)
            onNodeWithTag("orders-handle").performClick()
            waitUntilDoesNotExist(hasTestTag("sheet:orders"), 5_000)
            selectLon(o)
            onNodeWithTag("order-type:Move").performClick()
            waitUntilAtLeastOneExists(hasTestTag("btn:back-to-types"), 5_000)
            assertTrue(tags("order-type:").isEmpty(), "type buttons stay during a pick")
            onNodeWithTag("btn:back-to-types").performClick()
            waitUntilAtLeastOneExists(hasTestTag("order-type:Move"), 5_000)
            assertEquals("lon", o.game.orders.value.draft?.source)
            assertNull(o.game.orders.value.draft?.chip)
        } finally {
            o.scope.cancel()
        }
    }

    /** The menu and the orders sheet open in the same corner: opening one closes the other. */
    @Test
    fun theMenuAndTheOrdersSheetCloseEachOther() = runAt(screen) {
        val o = open()
        try {
            onNodeWithTag("orders-handle").performClick()
            waitUntilAtLeastOneExists(hasTestTag("sheet:orders"), 5_000)
            onNodeWithTag("btn:menu").performClick()
            waitUntilAtLeastOneExists(hasTestTag("sheet:menu"), 5_000)
            waitUntilDoesNotExist(hasTestTag("sheet:orders"), 5_000)
            onNodeWithTag("orders-handle").performClick()
            waitUntilAtLeastOneExists(hasTestTag("sheet:orders"), 5_000)
            waitUntilDoesNotExist(hasTestTag("sheet:menu"), 5_000)
        } finally {
            o.scope.cancel()
        }
    }

    /** The order line is a frame panel: taps along it never reach the map under it. */
    @Test
    fun tapsOnTheOrderLineDoNotReachTheMap() = runAt(screen) {
        val o = open()
        try {
            selectLon(o)
            // Along the text, between the tabs of its buttons.
            val from = bounds("order-unit")
            val to = bounds("order-prompt")
            onNodeWithTag(MAP_TAG).performTouchInput {
                for (i in 0..20) click(Offset(from.left + (to.right - 1f - from.left) * i / 20f, to.center.y))
            }
            waitForIdle()
            assertEquals("lon", o.game.orders.value.draft?.source, "a tap on the order line reached the map")
            assertNull(o.game.orders.value.draft?.chip, "a tap on the order line chose an order")
        } finally {
            o.scope.cancel()
        }
    }

    /** The second tap of a double tap on Move lands on the map once the buttons are gone: it must not pick the target there. */
    @Test
    fun aDoubleTapOnATypeDoesNotPickTheTargetUnderIt() = runAt(screen) {
        var now = 1_000L
        val o = open(clock = { now }, guardMs = GameStateHolder.PICK_GUARD_MS)
        try {
            selectLon(o)
            runOnIdle {
                o.game.chooseType("Move", PanelTap(10f, 10f, 8f))
                now += 120
                o.game.select("nth")
            }
            assertEquals("Move", o.game.orders.value.draft?.chip)
            assertTrue(o.game.orders.value.orders.isEmpty(), "${o.game.orders.value.orders}")
            // A later deliberate tap picks the target.
            runOnIdle {
                now += GameStateHolder.PICK_GUARD_MS
                o.game.select("nth")
            }
            assertEquals(listOf("lon", "Move", "nth"), o.game.orders.value.orders["lon"])
        } finally {
            o.scope.cancel()
        }
    }

    /**
     * A unit under the side column (a unit at the map edge can stay there at any zoom) still gets
     * its fan, clear of the column: the fan is the only place to choose an order type.
     */
    @Test
    fun aUnitUnderTheColumnKeepsAReachableFan() = runAt(screen) {
        val o = open(HudPrefs(orderLabels = true, leftHanded = true))
        try {
            val column = bounds("unit-column")
            val map = bounds(MAP_TAG).topLeft
            // Zoom in (the opening view leaves no horizontal pan), then drag lon under the column.
            val c = bounds("unit:lon").center - map
            onNodeWithTag(MAP_TAG).performTouchInput {
                pinch(c - Offset(60f, 0f), c - Offset(240f, 0f), c + Offset(60f, 0f), c + Offset(240f, 0f), 500)
            }
            waitForIdle()
            val unit = bounds("unit:lon").center
            onNodeWithTag(MAP_TAG).performTouchInput { swipe(unit - map, column.center - map, 600) }
            waitForIdle()
            val now = bounds("unit:lon").center
            assertTrue(column.contains(now), "lon $now not under the column $column")
            onNodeWithTag("unit-tile:lon").performClick()
            waitUntilAtLeastOneExists(hasTestTag("order-type:Move"), 5_000)
            waitForIdle()
            for (t in tags("order-type:")) {
                val b = bounds(t)
                assertFalse(b.overlaps(column), "$t $b under the column $column")
            }
            onNodeWithTag("order-type:Move").performClick()
            waitUntilAtLeastOneExists(hasTestTag("btn:back-to-types"), 5_000)
            assertEquals("Move", o.game.orders.value.draft?.chip)
        } finally {
            o.scope.cancel()
        }
    }

    /**
     * With the selection camera, on each side, at normal, large and the largest text (2.0 system
     * scale times the in-app Largest 1.3), on screens down to the OPPO's safe area and a shorter
     * one where four 48 dp rows do not fit above the order line: every fan button of a selected
     * unit is a full 48 dp tap area, overlaps no other button, is on screen and clear of every
     * HUD panel (a button under a panel cannot be tapped), also for a unit in the gap between the
     * unit column and Ready. Where the fan does not fit above the line, the line gives way to it:
     * only on the OPPO's safe area at 2.6× and on the 300 dp tall screen (188 dp left above a
     * 48 dp line even at normal text).
     */
    @Test
    fun fanButtonsAreNeverUnderTheHud() {
        val cases = listOf("f-start" to listOf("lon", "edi", "lvp"), "f-coast" to listOf("mid", "par"), "f-build" to listOf("sev", "mos", "stp"), "f-convoy" to listOf("nth"))
        val failures = mutableListOf<String>()
        val gaveWay = sortedSetOf<String>()
        for (screen in listOf(TestScreen.PHONE, TestScreen.SMALL, TestScreen.OPPO_SAFE, TestScreen.SHORT)) for (font in listOf(1f, 2f, 2.6f)) for (left in listOf(false, true)) for ((scenario, units) in cases) runAt(screen, "ru", fontScale = font) {
            val o = open(HudPrefs(orderLabels = true, leftHanded = left), scenario = scenario, camera = true)
            try {
                for (src in units) {
                    runOnIdle { o.game.selectUnit(src) }
                    waitUntil(timeoutMillis = 5_000) { (tags("order-type:") + tags("order-off:")).isNotEmpty() }
                    waitUntil(timeoutMillis = 5_000) { o.game.orders.value.draft?.source == src }
                    mainClock.advanceTimeBy(1_000)
                    waitForIdle()
                    val case = "$screen font $font left=$left $scenario $src"
                    val hud = listOf("top-bar", "btn:hide-hud", "btn:menu", "unit-column", "btn:ready", "order-line-glass", "btn:cancel-order").mapNotNull { t ->
                        onAllNodesWithTag(t).fetchSemanticsNodes().firstOrNull()?.let { t to it.boundsInRoot }
                    }
                    if (!has("order-line-glass")) gaveWay += "$screen x$font"
                    val buttons = (tags("order-type:") + tags("order-off:")).map { it to bounds(it) }
                    if (buttons.isEmpty()) failures += "$case: no fan"
                    for ((t, b) in buttons) {
                        if (b.width < 48f * dp - 0.5f || b.height < 48f * dp - 0.5f) failures += "$case: $t $b under 48 dp"
                        val disc = if (left) Rect(b.right - 48f * dp, b.top, b.right, b.bottom) else Rect(b.left, b.top, b.left + 48f * dp, b.bottom)
                        hud.filter { it.second.overlaps(disc) }.forEach { (h, hb) -> failures += "$case: $t disc $disc under $h $hb" }
                        o.covers.rects.filter { it.overlaps(b) }.forEach { failures += "$case: $t $b under a map cover $it" }
                        if (disc.left < -0.5f || disc.right > screen.size.width + 0.5f || b.top < -0.5f || b.bottom > screen.size.height + 0.5f) failures += "$case: $t off screen $b"
                    }
                    for (i in buttons.indices) for (j in i + 1 until buttons.size) {
                        val x = buttons[i].second.intersect(buttons[j].second)
                        if (x.width > 0.5f && x.height > 0.5f) failures += "$case: ${buttons[i].first} overlaps ${buttons[j].first}"
                    }
                }
            } finally {
                o.scope.cancel()
            }
        }
        assertEquals(sortedSetOf("OPPO_SAFE x2.6", "SHORT x1.0", "SHORT x2.0", "SHORT x2.6"), gaveWay, "where the order line gave way")
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    /**
     * Where four 48 dp rows do not fit above the order line (the OPPO's safe area at 2.6×, a
     * 300 dp tall one at 2.0×), both hands, camera on: the line gives way while the fan is open
     * and the fan opens unpressed; choosing Move brings the line back without a camera move (the
     * targets are in view and the unit stays in its home); the entry cancels by a tap on the
     * empty map, by Back, and by the fan buttons' accessibility action.
     */
    @Test
    fun aTightBandTakesTheLineAwayOnlyWhileTheFanIsOpen() {
        // A pick that shows a switch (the convoy route) brings the line back too.
        for ((screen, font) in listOf(TestScreen.OPPO_SAFE to 2.6f, TestScreen.SHORT to 2f)) for (left in listOf(false, true)) runAt(screen, "ru", fontScale = font) {
            val o = open(HudPrefs(orderLabels = true, leftHanded = left), scenario = "f-convoy", camera = true)
            try {
                runOnIdle { o.game.selectUnit("yor") }
                waitUntil(timeoutMillis = 5_000) { o.game.orders.value.draft?.source == "yor" && tags("order-type:").isNotEmpty() }
                mainClock.advanceTimeBy(1_000)
                waitForIdle()
                assertFalse(has("order-line-glass"), "$screen x$font left=$left yor: the line stays with the fan open")
                onNodeWithTag("order-type:Move").performClick()
                waitUntilAtLeastOneExists(hasTestTag("order-line-glass"), 5_000)
                assertTrue(tags("toggle:").isNotEmpty(), "$screen x$font left=$left yor: no convoy switch")
                assertTrue(has("btn:cancel-order"), "$screen x$font left=$left yor: no cancel on the line")
            } finally {
                o.scope.cancel()
            }
        }
        for ((screen, font) in listOf(TestScreen.OPPO_SAFE to 2.6f, TestScreen.SHORT to 2f)) for (left in listOf(false, true)) runAt(screen, "ru", fontScale = font) {
            val case = "$screen x$font left=$left"
            val o = open(HudPrefs(orderLabels = true, leftHanded = left), camera = true)
            try {
                fun openFan(src: String) {
                    runOnIdle { o.game.selectUnit(src) }
                    waitUntil(timeoutMillis = 5_000) { o.game.orders.value.draft?.source == src && tags("order-type:").isNotEmpty() }
                    mainClock.advanceTimeBy(1_000)
                    waitForIdle()
                }
                openFan("lon")
                assertFalse(has("order-line-glass"), "$case: the line stays with the fan open")
                val unit = bounds("unit:lon").center
                val run = (tags("order-type:") + tags("order-off:")).map { bounds(it) }
                val shift = (run.minOf { it.top } + run.maxOf { it.bottom }) / 2f - unit.y
                println("$case: fan ${run.minOf { it.top } / dp}..${run.maxOf { it.bottom } / dp} dp, unit ${unit.y / dp} dp, shift ${shift / dp} dp")
                assertTrue(kotlin.math.abs(shift) <= 2.5f * dp, "$case: the fan opens pressed by ${shift / dp} dp")
                // Choosing a type: the line comes back, the camera stays.
                val starts = io.github.ray.greatpowers.shared.ui.SelectionCameraLog.starts
                val view = bounds("unit:lon")
                onNodeWithTag("order-type:Move").performClick()
                waitUntilAtLeastOneExists(hasTestTag("order-line-glass"), 5_000)
                mainClock.advanceTimeBy(1_000)
                waitForIdle()
                assertEquals(starts, io.github.ray.greatpowers.shared.ui.SelectionCameraLog.starts, "$case: the camera moved when the line came back")
                assertEquals(view, bounds("unit:lon"), "$case: the map moved when the line came back")
                runOnIdle { o.game.cancelOrder() }
                // Back cancels.
                openFan("lon")
                runOnIdle { assertTrue(o.game.back(), "$case: Back did not take the entry") }
                waitForIdle()
                assertNull(o.game.orders.value.draft, "$case: Back left the entry open")
                // A tap on the empty map cancels: beside the unit, away from the fan, clear of other units.
                openFan("lon")
                val u = bounds("unit:lon").center
                val at = Offset(u.x + (if (left) 1f else -1f) * 30f * dp, u.y + 70f * dp)
                onNodeWithTag(MAP_TAG).performTouchInput { click(at) }
                mainClock.advanceTimeBy(1_000)
                waitForIdle()
                assertTrue(o.game.orders.value.draft?.source != "lon", "$case: a tap on the map left the entry open")
                // The fan offers the cancel to accessibility services.
                openFan("lon")
                val actions = onNodeWithTag("order-type:Move").fetchSemanticsNode().config
                    .getOrNull(androidx.compose.ui.semantics.SemanticsActions.CustomActions).orEmpty()
                val cancel = actions.singleOrNull { it.label == "Отмена" }
                assertTrue(cancel != null, "$case: no cancel action on the fan: ${actions.map { it.label }}")
                runOnIdle { cancel!!.action() }
                waitForIdle()
                assertNull(o.game.orders.value.draft, "$case: the accessibility cancel left the entry open")
            } finally {
                o.scope.cancel()
            }
        }
    }
    /**
     * Choosing the type, the order line is one line at every text size, so on the OPPO's safe
     * area at large text (in-app Large 1.3, 1.5, system 2.0) it stays under the open fan, both
     * hands: the unit's name is never cut (the prompt gives way first) and the line's description
     * keeps the whole text.
     */
    @Test
    fun theOrderLineStaysOneLineWhileTheTypeIsChosen() {
        val failures = mutableListOf<String>()
        for (font in listOf(1.3f, 1.5f, 2f)) for (left in listOf(false, true)) for ((scenario, units) in listOf("f-start" to listOf("lon", "edi", "lvp"), "f-coast" to listOf("mid", "par"))) runAt(TestScreen.OPPO_SAFE, "ru", fontScale = font) {
            val o = open(HudPrefs(orderLabels = true, leftHanded = left), scenario = scenario, camera = true)
            try {
                for (src in units) {
                    runOnIdle { o.game.selectUnit(src) }
                    waitUntil(timeoutMillis = 5_000) { o.game.orders.value.draft?.source == src && tags("order-type:").isNotEmpty() }
                    mainClock.advanceTimeBy(1_000)
                    waitForIdle()
                    val case = "x$font left=$left $src"
                    if (!has("order-line-glass")) { failures += "$case: the line gave way"; continue }
                    val glass = bounds("order-line-glass")
                    if (glass.height >= 2 * io.github.ray.greatpowers.shared.ui.HudText.body.lineHeight.value * font * dp) failures += "$case: the line is ${glass.height / dp} dp, over one line"
                    val unitText = onNodeWithTag("order-unit").fetchSemanticsNode()
                    val layout = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                    unitText.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!(layout)
                    layout.single().let { l -> if (l.isLineEllipsized(0)) failures += "$case: the unit's name '${l.layoutInput.text}' is cut at ${l.size.width / dp} dp" }
                    val desc = onNodeWithTag(PROMPT_PILL_TAG).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString()
                    if (!desc.endsWith(": Выберите приказ.")) failures += "$case: description '$desc'"
                    val line = o.covers.rects.filter { it.overlaps(glass) }
                    (tags("order-type:") + tags("order-off:")).forEach { t -> if (bounds(t).overlaps(glass)) failures += "$case: $t under the line" }
                    if (line.isEmpty()) failures += "$case: the line is not a map cover"
                }
            } finally {
                o.scope.cancel()
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }
    /**
     * Above six units the rail shows two columns of tiles and scrolls when they do not fit:
     * every tile is on the rail, none overlaps another, the menu or Ready, and each one is
     * reachable and selects its unit. Phone and small screen, both hands.
     */
    @Test
    fun manyUnitsGetTwoColumnsAndEveryTileIsReachable() {
        val extra = listOf("wal", "yor", "nth", "eng", "cly", "bel", "hol", "pic", "bre", "nwy")
        for (s in listOf(TestScreen.PHONE, TestScreen.SMALL)) for (count in listOf(7, 13)) for (left in listOf(false, true)) runAt(s) {
            val engine = ScenarioFakeEngine().apply { legal = manyUnitsTree(extra.take(count - 3)) }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val game = GameStateHolder(GameRepository(engine), scope, settings = MemoryAppSettings(false)).apply { pickGuardMs = 0 }
            game.newGame(newGameConfig("England", "normal", seed = 1))
            setContent {
                CompositionLocalProvider(LocalHudPrefs provides HudPrefs(leftHanded = left)) {
                    MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) } }
                }
            }
            val case = "$s $count units left=$left"
            try {
                waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
                waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null }
                waitForIdle()
                val sources = game.orders.value.entry!!.sources.toList()
                assertEquals(count, sources.size, case)
                val w = s.size.width.toFloat()
                val h = s.size.height.toFloat()
                val sdp = s.density.density
                val column = bounds("unit-column")
                val menu = bounds("btn:menu")
                val ready = bounds("btn:ready")
                // Two 48 dp cells side by side, in the rail on the screen edge.
                assertTrue(column.width >= 2 * 48f * sdp, "$case column $column")
                if (left) assertEquals(0f, column.left, 1f, "$case column $column") else assertEquals(w, column.right, 1f, "$case column $column")
                assertEquals(0f, bounds("rail").top, 1f, case)
                assertEquals(h, bounds("ready-glass").bottom, 1f, case)
                assertEquals(bounds("menu-glass").width, column.width, 1f, "$case menu glass and column")
                for (src in sources) {
                    onNodeWithTag("unit-tile:$src").performScrollTo()
                    waitForIdle()
                    val tile = bounds("unit-tile:$src")
                    assertEquals(48f * sdp, tile.width, 1f, "$case $src $tile")
                    assertTrue(tile.left >= column.left - 0.5f && tile.right <= column.right + 0.5f, "$case $src $tile outside the column $column")
                    assertTrue(tile.top >= menu.bottom - 0.5f && tile.bottom <= ready.top + 0.5f, "$case $src $tile outside the rail, menu $menu ready $ready")
                    onNodeWithTag("unit-tile:$src").performClick()
                    waitForIdle()
                    assertEquals(src, game.orders.value.draft?.source, "$case: the tile did not select $src")
                }
                // In one scroll position: two columns, no tile on top of another (tiles scrolled
                // out of the rail are clipped to nothing).
                onNodeWithTag("unit-tile:${sources.first()}").performScrollTo()
                waitForIdle()
                val all = sources.map { it to bounds("unit-tile:$it") }.filter { it.second.width > 0f && it.second.height > 0f }
                assertTrue(all.size > HudGrid.ONE_COLUMN_UNITS, "$case: only ${all.size} tiles in view")
                for (i in all.indices) for (j in i + 1 until all.size) {
                    val (a, ra) = all[i]
                    val (b, rb) = all[j]
                    assertFalse(ra.intersect(rb).let { it.width > 0.5f && it.height > 0.5f }, "$case $a $ra overlaps $b $rb")
                }
                assertEquals(2, all.map { it.second.left.toInt() }.distinct().size, "$case: not two columns ${all.map { it.second.left }}")
            } finally {
                scope.cancel()
            }
        }
    }

    /** England's opening tree plus a Hold-only source per province in [extra]. */
    private fun manyUnitsTree(extra: List<String>): String {
        val base = Json.parseToJsonElement(Scenarios.read("f-start.legal.json")).jsonObject
        val tree = base.getValue("tree").jsonObject.toMutableMap()
        extra.forEach { tree[it] = buildJsonObject { put("Hold", JsonObject(emptyMap())) } }
        return JsonObject(base + ("tree" to JsonObject(tree))).toString()
    }

    /** A unit tile tapped during a pick starts that unit's order; it is never the pick's target. */
    @Test
    fun aUnitTileDuringAPickSelectsThatUnit() = runAt(screen) {
        val o = open()
        try {
            selectLon(o)
            onNodeWithTag("order-type:Support").performClick()
            waitUntilAtLeastOneExists(hasTestTag("btn:back-to-types"), 5_000)
            onNodeWithTag("unit-tile:edi").performClick()
            waitForIdle()
            val s = o.game.orders.value
            assertTrue(s.orders.isEmpty(), "${s.orders}")
            assertEquals("edi", s.draft?.source)
            assertNull(s.draft?.chip)
        } finally {
            o.scope.cancel()
        }
    }

    @Test
    fun returningOrderLineLeavesTheChannelTappableWithoutASecondPan() = runAt(TestScreen.SHORT, "ru", fontScale = 2f) {
        val o = open(HudPrefs(orderLabels = true), camera = true)
        try {
            runOnIdle { o.game.selectUnit("lon") }
            waitUntilAtLeastOneExists(hasTestTag("order-type:Move"), 5_000)
            mainClock.advanceTimeBy(1_000)
            waitForIdle()
            assertFalse(has("order-line-glass"))
            val from = bounds("unit:lon")
            onNodeWithTag("order-type:Move").performClick()
            waitUntilAtLeastOneExists(hasTestTag("order-line-glass"), 5_000)
            mainClock.advanceTimeBy(1_000)
            waitForIdle()
            val at = onNodeWithTag("target:eng", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
            assertFalse(bounds("order-line-glass").contains(at), "The prompt covers the Channel")
            assertEquals(from, bounds("unit:lon"))
            val tap = at - bounds(MAP_TAG).topLeft
            onNodeWithTag(MAP_TAG).performTouchInput { click(tap) }
            waitForIdle()
            assertEquals(listOf("lon", "Move", "eng"), o.game.orders.value.orders["lon"])
        } finally {
            o.scope.cancel()
        }
    }
}
