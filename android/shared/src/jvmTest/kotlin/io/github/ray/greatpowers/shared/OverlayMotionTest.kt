package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.testing.FakeCoreEngine
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.ClassicalTutorialFakeEngine
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GreatPowersApp
import io.github.ray.greatpowers.shared.ui.HomeStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.Motion
import io.github.ray.greatpowers.shared.ui.Overlay
import io.github.ray.greatpowers.shared.ui.READY_CONFIRM_TAG
import io.github.ray.greatpowers.shared.ui.TutorialStateHolder
import io.github.ray.greatpowers.shared.ui.newGameConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * VAL-UI-026(a): overlay motion takes 200–300 ms. With the test clock stopped, each overlay is
 * shown or hidden and its screen region is sampled 0, 150 and 199 ms after the first frame and
 * every 10 ms from 200 to 300 ms, then once more 1 s later (the final state). The region must
 * still differ from the final state at 0, 150 and 199 ms and must equal it from some sample at
 * or before 300 ms on. Covered: the Home card, one sheet (Settings), the order arc, the orders
 * sheet and the tutorial's coach mark, each entering and leaving. With the animator duration
 * scale at 0 every overlay reaches its final state on the first frame.
 */
@OptIn(ExperimentalTestApi::class)
class OverlayMotionTest {
    private val samples = listOf(0L, 150L, 199L) + (200L..300L step 10)

    private fun ComposeUiTest.crop(rect: Rect): IntArray {
        val px = onRoot().captureToImage().toPixelMap()
        val l = rect.left.roundToInt().coerceIn(0, px.width)
        val t = rect.top.roundToInt().coerceIn(0, px.height)
        val r = rect.right.roundToInt().coerceIn(l, px.width)
        val b = rect.bottom.roundToInt().coerceIn(t, px.height)
        val out = IntArray((r - l) * (b - t))
        var i = 0
        for (y in t until b) for (x in l until r) out[i++] = px.buffer[y * px.width + x]
        return out
    }

    private fun ComposeUiTest.bounds(tag: String): Rect = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    /**
     * Runs [trigger] with the clock stopped and samples [region]; returns the first sample time
     * (ms after the first frame) from which the region equals its final state.
     */
    private fun ComposeUiTest.measure(name: String, region: Rect, trigger: () -> Unit): Long {
        mainClock.autoAdvance = false
        try {
            trigger()
            mainClock.advanceTimeByFrame()
            val start = mainClock.currentTime
            val got = samples.map { t ->
                val dt = start + t - mainClock.currentTime
                if (dt > 0) mainClock.advanceTimeBy(dt, ignoreFrameDuration = true)
                t to crop(region)
            }
            mainClock.advanceTimeBy(1_000)
            val final = crop(region)
            val same = got.map { (t, px) -> t to px.contentEquals(final) }
            println("VAL-UI-026(a) $name: region $region, equal to the final state at ${same.joinToString { (t, s) -> "$t ms=${if (s) "final" else "moving"}" }}")
            for ((t, s) in same) if (t < 200) assertFalse(s, "$name: already final at $t ms")
            val first = same.firstOrNull { it.second }?.first
            assertNotNull(first, "$name: not final by 300 ms")
            assertTrue(same.filter { it.first >= first }.all { it.second }, "$name: left the final state again after $first ms")
            println("VAL-UI-026(a) $name: final after $first ms (sampled every 10 ms)")
            return first
        } finally {
            mainClock.autoAdvance = true
        }
    }

    private fun ComposeUiTest.waitMapTiles() {
        waitUntil(timeoutMillis = 10_000) {
            onAllNodes(hasTestTag(MAP_TAG)).fetchSemanticsNodes().all { it.config.getOrNull(MapTilesPendingKey) == 0 }
        }
        waitForIdle()
    }

    private fun androidx.compose.ui.semantics.SemanticsConfiguration.getOrNull(key: androidx.compose.ui.semantics.SemanticsPropertyKey<Int>): Int? =
        if (contains(key)) get(key) else null

    @Test
    fun homeCardAndSettingsSheet() = runAt {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val home = HomeStateHolder(GameRepository(FakeCoreEngine()), scope)
            val navigator = AppNavigator()
            setContent { GreatPowersApp(home, navigator) }
            waitUntilAtLeastOneExists(hasTestTag("home-card"), 10_000)
            waitMapTiles()
            val card = bounds("home-card")
            measure("Home card exit", card) { navigator.setMode(AppMode.Game) }
            measure("Home card enter", card) { navigator.setMode(AppMode.Home) }
            // The sheet alone: no Home card in the Game mode without a game.
            navigator.setMode(AppMode.Game)
            waitForIdle()
            navigator.push(Overlay.Settings)
            waitUntilAtLeastOneExists(hasTestTag("sheet:settings"), 5_000)
            waitForIdle()
            val sheet = bounds("sheet:settings")
            measure("Settings sheet exit", sheet) { navigator.close(Overlay.Settings) }
            measure("Settings sheet enter", sheet) { navigator.push(Overlay.Settings) }
        } finally {
            scope.cancel()
        }
    }

    private fun ComposeUiTest.openGame(scope: CoroutineScope): GameStateHolder {
        val game = GameStateHolder(GameRepository(ScenarioFakeEngine()), scope, { 0L }, settings = MemoryAppSettings(false))
            .apply { pickGuardMs = 0 }
        game.newGame(newGameConfig("England", "normal", seed = 1))
        // Pixel diffs of the overlays alone: a map moved by the selection camera would differ everywhere.
        setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}, selectionCamera = false) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null }
        waitMapTiles()
        return game
    }

    @Test
    fun orderArcAndOrdersSheet() = runAt {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val game = openGame(scope)
            game.select("lon")
            waitUntilAtLeastOneExists(hasTestTag("order-arc"), 5_000)
            waitForIdle()
            val arc = bounds("order-arc")
            measure("order arc exit", arc) { game.select(null) }
            measure("order arc enter", arc) { game.select("lon") }
            game.select(null)
            waitUntilDoesNotExist(hasTestTag("order-arc"), 5_000)
            game.openSheet()
            waitUntilAtLeastOneExists(hasTestTag("sheet:orders"), 5_000)
            waitForIdle()
            val sheet = bounds("sheet:orders")
            measure("orders sheet exit", sheet) { game.closeSheet() }
            measure("orders sheet enter", sheet) { game.openSheet() }
        } finally {
            scope.cancel()
        }
    }

    /** VAL-UI-042(c): the Ready confirmation card enters and leaves in 200–300 ms. */
    @Test
    fun readyConfirmCard() = runAt {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val game = openGame(scope)
            game.requestReady()
            waitUntilAtLeastOneExists(hasTestTag(READY_CONFIRM_TAG), 5_000)
            waitForIdle()
            val card = bounds(READY_CONFIRM_TAG)
            measure("Ready confirmation exit", card) { game.cancelReady() }
            measure("Ready confirmation enter", card) { game.requestReady() }
        } finally {
            scope.cancel()
        }
    }

    /**
     * Selecting another unit with the arc open: the old arc leaves in [Motion.EXIT_MS] while the
     * new one enters; outside the new arc, the old arc's region is final (no ghost) by 230 ms.
     */
    @Test
    fun switchingUnitsLeavesNoGhostArc() = runAt {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val game = openGame(scope)
            game.select("edi")
            waitUntilAtLeastOneExists(hasTestTag("order-arc"), 5_000)
            waitForIdle()
            val newArc = bounds("order-arc")
            game.select("lon")
            waitForIdle()
            val old = bounds("order-arc")
            assertEquals(1, onAllNodes(hasTestTag("order-arc")).fetchSemanticsNodes().size)
            fun masked(px: IntArray): IntArray {
                val l = old.left.roundToInt().coerceAtLeast(0)
                val t = old.top.roundToInt().coerceAtLeast(0)
                val w = old.right.roundToInt() - l
                return px.copyOf().also { a ->
                    for (i in a.indices) {
                        val x = l + i % w
                        val y = t + i / w
                        if (newArc.inflate(2f).contains(androidx.compose.ui.geometry.Offset(x.toFloat(), y.toFloat()))) a[i] = 0
                    }
                }
            }
            mainClock.autoAdvance = false
            try {
                game.select("edi")
                mainClock.advanceTimeByFrame()
                val start = mainClock.currentTime
                mainClock.advanceTimeBy(150, ignoreFrameDuration = true)
                assertEquals(1, onAllNodes(hasTestTag("order-arc"), useUnmergedTree = true).fetchSemanticsNodes().size, "the leaving arc keeps its tag")
                val mid = masked(crop(old))
                mainClock.advanceTimeBy(start + Motion.EXIT_MS + 10 - mainClock.currentTime, ignoreFrameDuration = true)
                val after = masked(crop(old))
                mainClock.advanceTimeBy(1_000)
                val final = masked(crop(old))
                assertFalse(mid.contentEquals(final), "the old arc did not leave gradually")
                assertTrue(after.contentEquals(final), "the old arc still shows ${Motion.EXIT_MS + 10} ms after another unit was selected")
            } finally {
                mainClock.autoAdvance = true
            }
            assertTrue(onNodeWithTag("order-type:Hold").fetchSemanticsNode().boundsInRoot.overlaps(newArc), "the arc is not at edi")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun coachMark() = runAt {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = GameRepository(ClassicalTutorialFakeEngine())
            val home = HomeStateHolder(repo, scope)
            val navigator = AppNavigator()
            val settings = MemoryAppSettings(false)
            val tutorial = TutorialStateHolder(repo, scope, settings).apply { game.pickGuardMs = 0 }
            val game = GameStateHolder(repo, scope, settings = settings)
            setContent { GreatPowersApp(home, navigator, game = game, settings = settings, tutorial = tutorial) }
            home.load()
            waitUntilAtLeastOneExists(hasTestTag("btn:tutorial"), 5_000)
            onNodeWithTag("btn:tutorial").performClick()
            waitUntilAtLeastOneExists(hasTestTag("coach-mark"), 10_000)
            waitMapTiles()
            val card = bounds("coach-mark")
            // The menu hides the coach mark; closing it brings the coach mark back.
            measure("coach mark exit", card) { navigator.push(Overlay.Menu) }
            measure("coach mark enter", card) { navigator.close(Overlay.Menu) }
        } finally {
            scope.cancel()
        }
    }

    /** VAL-UI-026(b) on the JVM: with the animator duration scale at 0 the overlays switch on the first frame. */
    @Test
    fun animatorScaleZeroSwitchesAtOnce() {
        val off = object : MotionDurationScale {
            override val scaleFactor = 0f
        }
        runSkikoComposeUiTest(TestScreen.EMULATOR.size, TestScreen.EMULATOR.density, effectContext = off) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val game = openGame(scope)
                fun firstFrame(name: String, tag: String, show: Boolean, act: () -> Unit) {
                    mainClock.autoAdvance = false
                    try {
                        act()
                        mainClock.advanceTimeByFrame()
                        mainClock.advanceTimeByFrame()
                        val n = onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().size
                        println("VAL-UI-026(b) JVM scale 0: $name after 2 frames: $n node(s) $tag")
                        assertEquals(if (show) 1 else 0, n, "$name at scale 0")
                    } finally {
                        mainClock.autoAdvance = true
                    }
                }
                firstFrame("arc enter", "order-arc", true) { game.select("lon") }
                val arc = bounds("order-arc")
                mainClock.autoAdvance = false
                try {
                    game.select(null)
                    mainClock.advanceTimeByFrame()
                    mainClock.advanceTimeByFrame()
                    val now = crop(arc)
                    mainClock.advanceTimeBy(1_000)
                    assertTrue(now.contentEquals(crop(arc)), "the arc still moves after 2 frames at scale 0")
                } finally {
                    mainClock.autoAdvance = true
                }
                firstFrame("orders sheet enter", "sheet:orders", true) { game.openSheet() }
                firstFrame("orders sheet exit", "sheet:orders", false) { game.closeSheet() }
                firstFrame("Ready confirmation enter", READY_CONFIRM_TAG, true) { game.requestReady() }
                firstFrame("Ready confirmation exit", READY_CONFIRM_TAG, false) { game.cancelReady() }
            } finally {
                scope.cancel()
            }
        }
    }
}
