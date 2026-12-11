package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.map.MapViewState
import io.github.ray.greatpowers.shared.map.MapViewStateKey
import io.github.ray.greatpowers.shared.map.PieceSizes
import io.github.ray.greatpowers.shared.map.ShippedMap
import io.github.ray.greatpowers.shared.testing.ScenarioFakeEngine
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.fitWholeMap
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.testing.tapMapNode
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.HudPrefs
import io.github.ray.greatpowers.shared.ui.LocalHudPrefs
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.newGameConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.math.abs
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * VAL-UI-010 on the rendered Game screen: in F-START (England) at the default view and at 1.0×
 * on a 2400 × 1080 px screen (density 2.625, as emulator-5582), the fans of `unit:lon`,
 * `unit:edi` and `unit:lvp`. A button's disc sits at the unit-side end of its row. The fan
 * keeps its side (right, or left for left-handed players), its buttons keep the fixed order Hold,
 * Move, Support, Convoy from the top, every disc is within 160 dp of the selected unit, and no
 * button covers the selected unit's token.
 */
@OptIn(ExperimentalTestApi::class)
class ArcPlacementUiTest {
    private val dp = TestScreen.LARGE.density.density

    private fun ComposeUiTest.chips() =
        onAllNodes(SemanticsMatcher("order chip") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("order-type:") == true })
            .fetchSemanticsNodes()

    /** The fan's type buttons, legal (`order-type:`) and greyed (`order-off:`). */
    private fun ComposeUiTest.fanButtons() =
        onAllNodes(SemanticsMatcher("fan button") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.let { t -> t.startsWith("order-type:") || t.startsWith("order-off:") } == true
        }).fetchSemanticsNodes()

    /** Does the disc of radius [r] around [c] reach into [rect]? */
    private fun covers(rect: Rect, c: Offset, r: Float): Boolean {
        val x = c.x.coerceIn(rect.left, rect.right)
        val y = c.y.coerceIn(rect.top, rect.bottom)
        return (Offset(x, y) - c).getDistance() < r
    }

    private fun englandArcs(fit: Boolean, leftHanded: Boolean = false) = runAt(TestScreen.LARGE) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = GameStateHolder(GameRepository(ScenarioFakeEngine()), scope, { 0L }, settings = MemoryAppSettings(false))
            .apply { pickGuardMs = 0 }
        try {
            game.newGame(newGameConfig("England", "normal", seed = 1))
            setContent {
                CompositionLocalProvider(LocalHudPrefs provides HudPrefs(orderLabels = true, leftHanded = leftHanded)) {
                    // Left-handed runs with the camera: on the shipped view England is near the left edge.
                    MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}, selectionCamera = leftHanded) } }
                }
            }
            waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
            if (fit) fitWholeMap()
            waitUntil(timeoutMillis = 10_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
            waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null }
            val state = (game.state.value as GameUiState.Ready).game
            val own = state.units.filter { it.nation == "England" }.map { it.province }
            assertEquals(setOf("lon", "edi", "lvp"), own.toSet())
            val failures = mutableListOf<String>()
            val view = (if (fit) "1.0x" else "default view") + if (leftHanded) " left-handed" else ""
            val order = listOf("Hold", "Move", "Support", "Convoy")
            for (src in listOf("lon", "edi", "lvp")) {
                tapMapNode("unit:$src")
                waitUntilAtLeastOneExists(hasTestTag("order-arc"), 5_000)
                waitForIdle()
                val v = onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapViewStateKey]
                val unit = ShippedMap.model.unitAnchor(src)!!.let { v.mapToView(it.x, it.y) }
                val token = PieceSizes.TOKEN_DP * dp * v.zoom.pow(PieceSizes.GROWTH) / 2f
                val buttons = fanButtons()
                assertTrue(chips().isNotEmpty(), "$view $src: no legal type")
                val discs = buttons.associate { c ->
                    val b = c.boundsInRoot
                    val disc = Offset(if (leftHanded) b.right - 22f * dp else b.left + 22f * dp, b.center.y)
                    c.config[SemanticsProperties.TestTag].substringAfter(':') to (b to disc)
                }
                assertEquals(order, order.filter { it in discs }, "$view $src: fan types")
                for ((type, pair) in discs) {
                    val (b, disc) = pair
                    val d = (disc - unit).getDistance()
                    println("$view $src $type disc (%.0f,%.0f) %.1f dp from the unit".format(disc.x, disc.y, d / dp))
                    if (d > 160f * dp) failures += "$view $src: $type disc %.1f dp from the unit".format(d / dp)
                    if (if (leftHanded) disc.x >= unit.x else disc.x <= unit.x) failures += "$view $src: $type disc on the wrong side"
                    if (covers(b, unit, token)) failures += "$view $src: $type $b covers the unit's token"
                }
                val ys = order.map { discs.getValue(it).second.y }
                if (ys.zipWithNext().any { (a, b) -> a >= b }) failures += "$view $src: buttons out of order $ys"
            }
            assertTrue(failures.isEmpty(), failures.joinToString("\n"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun englandArcsAtTheDefaultView() = englandArcs(fit = false)

    @Test
    fun englandArcsAtFit() = englandArcs(fit = true)

    @Test
    fun englandArcsLeftHanded() = englandArcs(fit = false, leftHanded = true)

    /**
     * Architecture §13 "Selection camera": at the view the camera frames London and its Move
     * targets in (no type chosen yet), the chips leave every target a place to tap: at least
     * 48 × 48 dp of it (or 80% of a smaller one) clear of the chips and the HUD, or the 48 dp
     * square around its anchor free. The arc treats the framed targets as soft obstacles; at
     * af7aacb the chips covered half of eng and the anchor of wal.
     */
    @Test
    fun londonMoveTargetsStayTappableAtTheCameraView() = londonArc { v, _ ->
        assertTrue(v.zoom > 2f, "the camera did not zoom in: ${v.zoom}x")
    }

    /**
     * The same rule when the camera does not move: the player zoomed to 2.5× around London
     * (above z*) and selected it once, so on the next selection the set is already in view at a
     * sufficient zoom. The opening
     * placement then weighs the Move targets fully (at 2c7ec8e it left them out, waiting for a
     * camera move that never came).
     */
    @Test
    fun londonMoveTargetsStayTappableWhenTheCameraStays() = londonArc(userZoom = 2.5f) { v, before ->
        assertEquals(before, v, "the camera moved")
    }

    private fun ComposeUiTest.pinch(center: Offset, d0: Float, d1: Float, frames: Int) {
        onRoot().performTouchInput { down(0, center - Offset(d0 / 2, 0f)); down(1, center + Offset(d0 / 2, 0f)) }
        for (i in 1..frames) {
            val d = d0 + (d1 - d0) * i / frames
            onRoot().performTouchInput { moveTo(0, center - Offset(d / 2, 0f)); moveTo(1, center + Offset(d / 2, 0f)) }
        }
        onRoot().performTouchInput { up(0); up(1) }
        waitForIdle()
    }

    /**
     * England F-START at the farthest zoom (or zoomed by a pinch to [userZoom] around the centre of London's
     * framing set), then `unit:lon` selected with the camera on. [check] gets the view after the
     * selection and the one before it; then each Move target must keep a place to tap.
     */
    private fun londonArc(userZoom: Float? = null, check: (MapViewState, MapViewState) -> Unit) = runAt(TestScreen.LARGE) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = GameStateHolder(GameRepository(ScenarioFakeEngine()), scope, { 0L }, settings = MemoryAppSettings(true))
            .apply { pickGuardMs = 0 }
        try {
            game.newGame(newGameConfig("England", "normal", seed = 1))
            setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}, selectionCamera = true) } } }
            waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
            fitWholeMap()
            val m = ShippedMap.model
            val ids = listOf("eng", "nth", "wal", "yor")
            if (userZoom != null) {
                val v0 = onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapViewStateKey]
                val union = (ids + "lon").map { m.provincePaths.getValue(it).getBounds() }.reduce { a, b ->
                    Rect(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom))
                }
                pinch(v0.mapToView(union.center.x, union.center.y), 400f, 400f * userZoom / v0.zoom, 40)
                val z = onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapViewStateKey].zoom
                assertTrue(abs(z - userZoom) < 0.05f, "the pinch ended at ${z}x")
            }
            waitUntil(timeoutMillis = 10_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
            waitUntil(timeoutMillis = 5_000) { game.orders.value.entry != null }
            if (userZoom != null) {
                // A first selection pans the set clear of the HUD at the player's zoom; after a
                // cancel the next selection of lon finds it in view and the camera stays.
                tapMapNode("unit:lon")
                waitUntilAtLeastOneExists(hasTestTag("order-arc"), 5_000)
                runOnIdle { game.cancelOrder() }
                waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag("order-arc")).fetchSemanticsNodes().isEmpty() }
                waitForIdle()
            }
            val before = onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapViewStateKey]
            tapMapNode("unit:lon")
            waitUntilAtLeastOneExists(hasTestTag("order-arc"), 5_000)
            waitForIdle()
            val v = onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapViewStateKey]
            check(v, before)
            val screen = onNodeWithTag(MAP_TAG).fetchSemanticsNode().boundsInRoot
            val chips = chips().map { it.boundsInRoot }
            val hud = listOf("phase-pill", "btn:menu", "orders-handle", "btn:ready")
                .flatMap { t -> onAllNodes(hasTestTag(t), useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot } }
            val failures = mutableListOf<String>()
            val report = StringBuilder("London at %.2fx (before the selection %.2fx)\n".format(v.zoom, before.zoom))
            for (id in ids) {
                val b = m.provincePaths.getValue(id).getBounds()
                val tl = v.mapToView(b.left, b.top)
                val br = v.mapToView(b.right, b.bottom)
                var all = 0
                var clear = 0
                val step = 4f * dp
                var y = tl.y + step / 2
                while (y < br.y) {
                    var x = tl.x + step / 2
                    while (x < br.x) {
                        val p = Offset(x, y)
                        if (m.provinceAt(v.viewToMap(p)) == id) {
                            all++
                            if (screen.contains(p) && hud.none { it.contains(p) } && chips.none { it.contains(p) }) clear++
                        }
                        x += step
                    }
                    y += step
                }
                val a = m.unitAnchor(id)!!.let { v.mapToView(it.x, it.y) }
                val square = Rect(a.x - 24f * dp, a.y - 24f * dp, a.x + 24f * dp, a.y + 24f * dp)
                val anchorFree = screen.contains(a) && chips.none { it.overlaps(square) }
                val area = clear * 16f
                val full = all * 16f
                report.append("  $id: %.0f of %.0f dp² (%.0f%%) clear of the chips and the HUD, anchor square %s\n"
                    .format(area, full, if (full > 0f) 100f * area / full else 0f, if (anchorFree) "free" else "covered"))
                if (area < 48f * 48f && area < 0.8f * full && !anchorFree) failures += "$id: %.0f of %.0f dp² clear, anchor covered".format(area, full)
            }
            println(report)
            assertTrue(failures.isEmpty(), failures.joinToString("\n") + "\n" + report)
        } finally {
            scope.cancel()
        }
    }
}
