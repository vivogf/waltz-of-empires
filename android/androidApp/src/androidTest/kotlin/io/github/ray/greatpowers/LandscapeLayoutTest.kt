package io.github.ray.greatpowers

import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.shared.ui.HINT_PILL_TAG
import io.github.ray.greatpowers.shared.ui.PROMPT_PILL_TAG
import io.github.ray.greatpowers.map.MapTestDriver
import io.github.ray.greatpowers.map.TestOutput
import io.github.ray.greatpowers.map.backToHome
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.Overlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The app is landscape-only, and on every screen no tagged control lies under a visible system
 * bar or the cutout on any of the four edges (the navigation bar may be on either side in
 * landscape). Bars hidden by immersive mode take no room (VAL-APP-008): Home, Settings, Debug
 * bots, Game, the orders sheet and the game menu. Home, Settings and Debug bots keep to the
 * cutout's whole edge; in the game the top bar and the order line may pass beside the cutout.
 * Bounds go to `landscape-insets.txt` in the additional test output dir.
 */
@RunWith(AndroidJUnit4::class)
class LandscapeLayoutTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    @Test
    @Suppress("DEPRECATION")
    fun everyActivityIsLandscapeOnly() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            assertEquals("game category for tablets", ApplicationInfo.CATEGORY_GAME, ctx.applicationInfo.category)
        }
        val activities = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_ACTIVITIES).activities.orEmpty()
        assertTrue("no activities found", activities.isNotEmpty())
        for (a in activities) {
            assertEquals("screenOrientation of ${a.name}", ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, a.screenOrientation)
        }
    }

    @Test
    fun homeDebugAndGameScreensStayInsideTheSystemBars() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val log = StringBuilder()
            try {
                rule.waitUntil(10_000) { tagged().any { it.first == "core-status" } }
                var safe = Rect()
                var barSafe = Rect()
                var cutouts = emptyList<Rect>()
                var window = Rect()
                scenario.onActivity { a ->
                    val view = a.window.decorView
                    window = Rect(0, 0, view.width, view.height)
                    safe = overlaySafeRect(a)
                    barSafe = barSafeRect(a)
                    cutouts = cutoutRects(a)
                    val visible = ViewCompat.getRootWindowInsets(view)!!.getInsets(WindowInsetsCompat.Type.systemBars())
                    log.append("visible bar insets $visible\n")
                    assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, a.requestedOrientation)
                }
                log.append("window=$window safe=$safe barSafe=$barSafe cutouts=$cutouts\n")
                assertTrue("window is not landscape: $window", window.width() > window.height())

                // The map is the full-screen bottom layer (VAL-UI-001); everything else stays inside the safe area.
                assertFullScreen("home-map", window, log)
                checkInside("home", safe, log, setOf("home-title", "core-status", "btn:new-game", "btn:debug-bots")) { it != "home-map" }
                TestOutput.screenshot("landscape-home")

                scenario.onActivity { (it.application as GreatPowersApplication).navigator.push(Overlay.Settings) }
                rule.waitUntil(10_000) { tagged().any { it.first == "setting:animation" } }
                checkInside("settings", safe, log, setOf("sheet:settings", "btn:close-sheet", "setting:text-size")) { it != "home-map" }
                // The sheet scrolls (the mockup cuts its last row too): scrolled in, the last row stays inside.
                rule.onNode(androidx.compose.ui.test.hasTestTag("setting:animation")).performScrollTo()
                rule.waitForIdle()
                checkInside("settings scrolled", safe, log, setOf("sheet:settings", "setting:animation", "settings-animation-label")) { it != "home-map" }
                scenario.backToHome()

                scenario.onActivity { (it.application as GreatPowersApplication).navigator.setMode(AppMode.DebugBots) }
                rule.waitUntil(10_000) { tagged().any { it.first == "btn:debug-run" } }
                checkInside("debug", safe, log, setOf("btn:debug-run", "phase-label", "debug-status")) { it != "home-map" }
                TestOutput.screenshot("landscape-debug-bots")
                scenario.backToHome()

                scenario.onActivity { (it.application as GreatPowersApplication).startGame() }
                MapTestDriver(rule).waitReady()
                // Province and unit nodes sit on the map, which covers the whole window. The frame's
                // glass reaches the screen edges (VAL-APP-008 holds for its controls).
                val glass = { t: String -> t.endsWith("-glass") || t == "rail" || t == PROMPT_PILL_TAG || t == HINT_PILL_TAG }
                assertFullScreen("map", window, log)
                assertFullScreen("screen:game", window, log)
                val clear = { r: Rect -> clearOfCutout(r, barSafe, cutouts) }
                checkInside("game", clear, log, setOf("phase-label", "btn:menu", "orders-handle", "btn:ready")) {
                    !it.startsWith("province:") && !it.startsWith("unit:") && it != "map" && it != "screen:game" && !glass(it)
                }
                TestOutput.screenshot("landscape-game")

                rule.onNode(androidx.compose.ui.test.hasTestTag("orders-handle")).performClick()
                rule.waitUntil(10_000) { tagged().any { it.first == "sheet:orders" } }
                checkInside("orders sheet", clear, log, setOf("sheet:orders", "orders-handle", "btn:ready")) {
                    !it.startsWith("province:") && !it.startsWith("unit:") && it != "map" && it != "screen:game" && !glass(it)
                }
                rule.onNode(androidx.compose.ui.test.hasTestTag("orders-handle")).performClick()
                rule.onNode(androidx.compose.ui.test.hasTestTag("btn:menu")).performClick()
                rule.waitUntil(10_000) { tagged().any { it.first == "menu:home" } }
                checkInside("menu", clear, log, setOf("sheet:menu", "menu:home")) {
                    !it.startsWith("province:") && !it.startsWith("unit:") && it != "map" && it != "screen:game" && !glass(it)
                }
            } finally {
                TestOutput.write("landscape-insets.txt", log.toString())
                // The app object outlives the activity: leave the navigator at Home for the next test.
                scenario.onActivity { a -> val nav = (a.application as GreatPowersApplication).navigator; while (nav.back()) Unit }
            }
        }
    }

    /** Tagged nodes with their bounds in window pixels. */
    private fun tagged(): List<Pair<String, Rect>> =
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.TestTag), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { n ->
                val b = n.boundsInWindow
                n.config[SemanticsProperties.TestTag] to Rect(b.left.toInt(), b.top.toInt(), kotlin.math.ceil(b.right).toInt(), kotlin.math.ceil(b.bottom).toInt())
            }

    private fun assertFullScreen(tag: String, window: Rect, log: StringBuilder) {
        rule.waitForIdle()
        val b = tagged().first { it.first == tag }.second
        log.append("$tag $b window $window\n")
        assertEquals("$tag is not the whole window", window, b)
    }

    private fun checkInside(screen: String, safe: Rect, log: StringBuilder, required: Set<String>, include: (String) -> Boolean = { true }) =
        checkInside(screen, { safe.contains(it) }, log, required, include)

    private fun checkInside(screen: String, safe: (Rect) -> Boolean, log: StringBuilder, required: Set<String>, include: (String) -> Boolean = { true }) {
        rule.waitForIdle()
        val nodes = tagged().filter { include(it.first) }
        val tags = nodes.map { it.first }.toSet()
        assertTrue("$screen: missing ${required - tags}", tags.containsAll(required))
        val outside = mutableListOf<String>()
        for ((tag, b) in nodes) {
            // A node scrolled out of its container has empty bounds: it is not drawn at all.
            if (b.isEmpty && tag !in required) {
                log.append("$screen $tag $b clipped\n")
                continue
            }
            val ok = safe(b)
            log.append("$screen $tag $b ${if (ok) "inside" else "OUTSIDE"}\n")
            if (!ok) outside += "$tag $b"
        }
        assertTrue("$screen: nodes outside the safe area: $outside", outside.isEmpty())
    }
}
