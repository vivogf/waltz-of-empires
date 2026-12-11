package io.github.ray.greatpowers.orders

import android.content.Intent
import android.os.SystemClock
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.ray.greatpowers.GreatPowersApplication
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.map.MapTestDriver
import io.github.ray.greatpowers.map.TestOutput
import io.github.ray.greatpowers.map.withAppLocale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real UI navigation and order entry only. State reads are observations, never core commands. */
@RunWith(AndroidJUnit4::class)
class FullGameUiTest {
    @get:Rule val rule = createEmptyComposeRule()

    private fun play(block: (OrderTestDriver) -> Unit) = withAppLocale("en") {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, MainActivity::class.java).putExtra("seed", 1L)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            val d = OrderTestDriver(rule, scenario)
            try {
                scenario.onActivity { (it.application as GreatPowersApplication).navigator.back() }
                block(d)
            } finally {
                scenario.onActivity { (it.application as GreatPowersApplication).navigator.back() }
                rule.waitForIdle()
            }
        }
    }

    private fun start(d: OrderTestDriver, power: String, level: String = "easy") {
        d.click("btn:new-game")
        d.pickMap()
        d.click("power:$power")
        d.click("level:$level")
        d.click("btn:start")
        rule.waitUntil(20_000) { d.tags("phase-label").isNotEmpty() && d.tags("btn:ready").isNotEmpty() }
        MapTestDriver(rule).waitReady(fitWhole = true)
    }

    private fun tap(tag: String) = MapTestDriver(rule).tapNode(tag)

    private fun advance(d: OrderTestDriver) {
        val before = d.text("phase-label")
        d.ready()
        rule.waitUntil(60_000) {
            d.tags("game-over").isNotEmpty() || d.text("phase-label") != before
        }
        rule.waitUntil(60_000) { !d.game.orders.value.busy }
        rule.waitForIdle()
        d.nextIfResults()
        assertTrue("Submit error", d.tags("order-error:").isEmpty())
        assertTrue("Advance error", d.tags("order-panel-error").isEmpty())
    }

    @Test fun englandReachesSpring1905ThroughUiOnly() = play { d ->
        start(d, "England", "random")
        val started = SystemClock.elapsedRealtime()
        val phases = StringBuilder()
        var cycles = 0
        while (d.tags("game-over").isEmpty() && !d.text("phase-label").contains("Spring 1905")) {
            assertTrue("Full game exceeded 15 minutes", SystemClock.elapsedRealtime() - started < 900_000)
            assertTrue("Unexpected phase loop", cycles++ < 40)
            val phase = d.text("phase-label")
            // Content descriptions identify own units; all decisions then use offered UI chips.
            val prefix = if (phase.contains("Retreat")) "unit-dislodged:" else "unit:"
            val own = rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("own unit") {
                val tag = it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.TestTag).orEmpty()
                val desc = it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription).orEmpty()
                tag.startsWith(prefix) && desc.any { text -> text.contains("England") }
            }, useUnmergedTree = true).fetchSemanticsNodes()
                .map { it.config[androidx.compose.ui.semantics.SemanticsProperties.TestTag] }
            val sources = if (phase.contains("Adjustment")) d.tags("province:").sorted().map { "province:$it" } else own
            var entered = 0
            for (source in sources) {
                tap(source)
                val chips = d.tags("order-type:")
                if (chips.isEmpty()) continue // foreign/occupied build site, or adjustment limit reached
                val chip = listOf("Move", "Retreat", "Build", "Disband", "Hold").firstOrNull { it in chips }
                    ?: error("No playable chip at $source: $chips")
                d.click("order-type:$chip")
                repeat(4) {
                    val picks = d.tags("target:").map { "target:$it" } + d.tags("choice:").map { "choice:$it" }
                    if (picks.isNotEmpty()) d.click(picks.first())
                }
                val base = source.substringAfter(':')
                assertTrue("No order for $source in $phase", base in d.tags("order-row:"))
                entered++
            }
            if (!phase.contains("Adjustment")) assertEquals("Every own unit needs an order", own.size, entered)
            assertTrue("No order chip completed in $phase", entered > 0)
            phases.append("$phase: $entered explicit UI orders\n")
            advance(d)
        }
        assertTrue(d.tags("game-over").isNotEmpty() || d.text("phase-label") == "Spring 1905 Movement")
        TestOutput.write("val-ord-033-phases.txt", phases.toString())
        TestOutput.screenshot("val-ord-033-final")
    }

    private fun firstReady(power: String, own: String, foreign: String) = play { d ->
        start(d, power)
        assertEquals("Spring 1901 Movement", d.text("phase-label"))
        tap("unit:$foreign")
        assertTrue("Foreign unit offered orders", d.tags("order-type:").isEmpty())
        tap("unit:$own")
        TestOutput.screenshot("cross-002-$power-before")
        d.click("order-type:Hold")
        assertTrue(own in d.tags("order-row:"))
        advance(d)
        assertEquals("Fall 1901 Movement", d.text("phase-label"))
        TestOutput.screenshot("cross-002-$power-after")
    }

    @Test fun austriaFirstReady() = firstReady("Austria", "vie", "lon")
    @Test fun englandFirstReady() = firstReady("England", "lon", "par")
    @Test fun franceFirstReady() = firstReady("France", "par", "ber")
    @Test fun germanyFirstReady() = firstReady("Germany", "ber", "rom")
    @Test fun italyFirstReady() = firstReady("Italy", "rom", "mos")
    @Test fun russiaFirstReady() = firstReady("Russia", "mos", "con")
    @Test fun turkeyFirstReady() = firstReady("Turkey", "con", "vie")
}
