package io.github.ray.greatpowers.map

import android.os.ParcelFileDescriptor
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.GreatPowersApplication
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.shared.map.MapAssets
import io.github.ray.greatpowers.shared.model.NewGameConfig
import io.github.ray.greatpowers.shared.ui.GameUiState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Memory guard: in one process, opens wwii, civilwar, atlanticcolonies and wwii again, zooms
 * each to 4× and pans over it, and reads `dumpsys meminfo` after each map. Tiles of the maps
 * left behind are recycled, so the totals after the third switch stay near those after the
 * first map (not the sum of all maps). Log `map-switch-meminfo.txt` in the additional test output.
 */
@RunWith(AndroidJUnit4::class)
class MapSwitchMemoryTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private fun meminfo(): String {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val pfd = instrumentation.uiAutomation.executeShellCommand("dumpsys meminfo ${instrumentation.targetContext.packageName}")
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }

    /** kB of a meminfo row: the first number after [label] (`TOTAL PSS:`, `Graphics:`, `GL mtrack`). */
    private fun kb(dump: String, label: String): Long =
        Regex(Regex.escape(label) + "\\s+(\\d+)").find(dump)?.groupValues?.get(1)?.toLong() ?: -1

    @Test
    fun switchingMapsKeepsMemoryBounded() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as GreatPowersApplication
        val log = StringBuilder()
        val rows = mutableListOf<Triple<String, Long, Long>>()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            try {
                for (variant in listOf("wwii", "civilwar", "atlanticcolonies", "wwii")) {
                    scenario.onActivity { app.startGame(NewGameConfig(variant, seed = 1, human = "", botLevel = "random")) }
                    val d = MapTestDriver(rule)
                    rule.waitUntil(30_000) { (app.game.state.value as? GameUiState.Ready)?.game?.variant == variant }
                    d.waitReady(fitWhole = true)
                    rule.waitUntil(30_000) { runCatching { d.viewState().zoom }.getOrNull() == MapTestDriver.FAR_ZOOM }
                    val model = runBlocking { MapAssets.load(variant) }
                    d.zoomTo(4f)
                    for (fx in listOf(0.25f, 0.75f)) for (fy in listOf(0.25f, 0.75f)) {
                        d.centerOn(Offset(model.width * fx, model.height * fy))
                        d.waitReady()
                    }
                    // Two frames for the deferred recycle, then a GC so freed Java objects do not count.
                    rule.waitForIdle()
                    Runtime.getRuntime().gc()
                    Thread.sleep(500)
                    val dump = meminfo()
                    val pss = kb(dump, "TOTAL PSS:")
                    val graphics = kb(dump, "Graphics:")
                    rows += Triple(variant, pss, graphics)
                    log.append("$variant TOTAL_PSS=${pss}kB Graphics=${graphics}kB GL_mtrack=${kb(dump, "GL mtrack")}kB native_heap=${kb(dump, "Native Heap:")}kB\n")
                }
            } finally {
                TestOutput.write("map-switch-meminfo.txt", log.toString())
                scenario.backToHome()
            }
        }
        val first = rows.first()
        val last = rows.last()
        log.append("first=${first.second} last=${last.second}\n")
        TestOutput.write("map-switch-meminfo.txt", log.toString())
        // Bound: the last wwii visit may use at most 64 MB more than the first one (one map's
        // tile budget is 48 + 24 MiB; keeping the 3 earlier maps alive would add about 3× that).
        assertTrue("PSS grew: $log", last.second - first.second < 64 * 1024)
    }
}
