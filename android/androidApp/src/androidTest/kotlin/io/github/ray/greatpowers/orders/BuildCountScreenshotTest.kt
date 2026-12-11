package io.github.ray.greatpowers.orders

import android.util.Log
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.hudSafe
import io.github.ray.greatpowers.map.MapTestDriver
import io.github.ray.greatpowers.map.TestOutput
import io.github.ray.greatpowers.map.withAppLocale
import io.github.ray.greatpowers.shared.ui.BUILD_COUNT_TAG
import io.github.ray.greatpowers.shared.ui.GameUiState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.runner.RunWith

/**
 * Owner item 4 (VAL-BUILD-007, VAL-BUILD-008) on the real landscape Game screen with the real Go
 * core: in an Adjustment phase the order line says the human's centres and units (from the state)
 * and the builds or disbands (from the core's tree), names the free home centres when they cap the
 * builds, stays inside the safe area and clears the HUD controls. States: F-BUILD (Russia 6/4/2),
 * F-BUILD-A (England 4/3/1), F-DISBAND (Austria 2/4, disband 2) and F-BUILD with nwy, den and bul
 * given to Russia (9/4, capped at its 4 free home centres). Run per locale (`-e locale en|ru`) and
 * per system font scale (`-e font 1.0|1.3|2.0`, set with `settings put system font_scale` first;
 * the argument only names the files). Screenshots `build-count-<locale>-<font>-*.png` and
 * `build-count-<locale>-<font>.txt` go to the additional test output dir.
 */
@RunWith(AndroidJUnit4::class)
class BuildCountScreenshotTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val args = InstrumentationRegistry.getArguments()
    private val locale: String = args.getString("locale") ?: "en"
    private val font: String = args.getString("font") ?: "1.0"

    private fun has(tag: String) = rule.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun bounds(tag: String): Rect = rule.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().first().boundsInWindow

    private fun lineText(): String =
        rule.onAllNodes(hasTestTag("$BUILD_COUNT_TAG-text"), useUnmergedTree = true).fetchSemanticsNodes()
            .mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") }.joinToString(" ")

    private fun overlaps(a: Rect, b: Rect) = a.left < b.right - 0.5f && b.left < a.right - 0.5f && a.top < b.bottom - 0.5f && b.top < a.bottom - 0.5f

    /** F-BUILD with three more Russian centres: a balance of 5 over 4 free home centres. */
    private fun cappedSave(): String {
        val save = Json.parseToJsonElement(scenarioSave("f-build")).jsonObject
        val scs = save.getValue("supplyCenters").jsonObject + listOf("nwy", "den", "bul").associateWith { JsonPrimitive("Russia") }
        return JsonObject(save + ("supplyCenters" to JsonObject(scs))).toString()
    }

    private fun expected(centres: Int, units: Int, builds: Int, disbands: Int): String {
        val ru = locale == "ru"
        return when {
            disbands > 0 -> if (ru) "Центров $centres, войск $units: распустить $disbands" else "Centres $centres, units $units: disband $disbands"
            builds < centres - units ->
                if (ru) "Центров $centres, войск $units: можно построить $builds (свободных домашних центров: $builds)"
                else "Centres $centres, units $units: you can build $builds (free home centres: $builds)"
            else -> if (ru) "Центров $centres, войск $units: можно построить $builds" else "Centres $centres, units $units: you can build $builds"
        }
    }

    @Test
    fun theLineSaysTheCountOnTheRealMap(): Unit = withAppLocale(locale) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val d = OrderTestDriver(rule, scenario)
            val log = StringBuilder("locale $locale font $font fontScale ${d.app.resources.configuration.fontScale}\n")
            var safe: ((String, Rect) -> Boolean)? = null
            try {
                val cases = listOf(
                    Triple("f-build", null, Triple(6, 4, 2)),
                    Triple("f-build-a", null, Triple(4, 3, 1)),
                    Triple("f-disband", null, Triple(2, 4, 2)),
                    Triple("capped", cappedSave(), Triple(9, 4, 4)),
                )
                for ((name, save, numbers) in cases) {
                    if (save == null) d.open(name) else {
                        scenario.onActivity { _ -> d.app.game.pickGuardMs = 0; d.app.loadGame(save) }
                        rule.waitUntil(20_000) { (d.game.state.value as? GameUiState.Ready) != null && d.game.orders.value.entry != null }
                        MapTestDriver(rule).waitReady(fitWhole = true)
                    }
                    rule.waitUntil(10_000) { has(BUILD_COUNT_TAG) }
                    if (safe == null) scenario.onActivity { a -> safe = hudSafe(a) }
                    val game = d.ready.game
                    val tree = d.coreTree()
                    val centres = game.supplyCenters.count { it.value == game.human }
                    val units = game.units.count { it.nation == game.human }
                    val builds = if (tree.mustDisband > 0) 0 else tree.maxOrders
                    val (x, y, z) = numbers
                    assertEquals("$name: centres", x, centres)
                    assertEquals("$name: units", y, units)
                    assertEquals("$name: builds or disbands", z, if (tree.mustDisband > 0) tree.mustDisband else builds)
                    val text = lineText()
                    val line = bounds(BUILD_COUNT_TAG)
                    val textBox = bounds("$BUILD_COUNT_TAG-text")
                    assertEquals("$name: line", expected(centres, units, builds, tree.mustDisband), text)
                    log.append("$name ${game.human} X=$centres Y=$units maxOrders=${tree.maxOrders} mustDisband=${tree.mustDisband} '$text' line=$line text=$textBox\n")
                    // A band panel like the hint pill: inside the visible bars and clear of the cutout rects.
                    assertTrue("$name: line $line outside the safe area", safe!!(BUILD_COUNT_TAG, line))
                    assertTrue("$name: text $textBox outside the safe area", safe!!(BUILD_COUNT_TAG, textBox))
                    assertTrue("$name: text $textBox leaves the line $line", textBox.left >= line.left - 1f && textBox.right <= line.right + 1f && textBox.top >= line.top - 1f && textBox.bottom <= line.bottom + 1f)
                    for (control in listOf("top-bar", "rail", "unit-column", "btn:ready", "btn:hide-hud", "btn:menu")) {
                        if (!has(control)) continue
                        val b = bounds(control)
                        assertFalse("$name: line $line covers $control $b", overlaps(line, b))
                    }
                    TestOutput.capture("build-count-$locale-$font-$name")
                }
                log.append("PASS\n")
            } finally {
                TestOutput.write("build-count-$locale-$font.txt", log.toString())
                Log.i(TAG, log.toString())
                d.close()
            }
        }
    }

    private companion object {
        const val TAG = "BuildCountShot"
    }
}
