package io.github.ray.greatpowers.orders

import android.util.Log
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.map.MapTestDriver
import io.github.ray.greatpowers.map.TestOutput
import io.github.ray.greatpowers.map.withAppLocale
import io.github.ray.greatpowers.shared.map.MapOrdersKey
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.ui.HINT_PILL_TAG
import io.github.ray.greatpowers.shared.ui.READY_BADGE_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Owner item 3 (VAL-BUILD-003…006, VAL-OWN-003) on the real landscape Game screen with the real
 * Go core: the choice of a centre with a pending build offers the cancel chip; cancel removes the
 * silhouette, drops the badge and grows the shortfall; the other unit type replaces the order;
 * a tap on another free centre at the full limit shows the hint (ru and en) and the next tap
 * clears it; a pending disband cancels the same way; a build saved in pendingOrders reopens as a
 * silhouette and cancels. Screenshots `cancel-move-<locale>-*.png`, the semantics dump of the
 * choice and `cancel-move-<locale>.txt` go to the additional test output dir.
 * Run per locale: `-e locale en` / `-e locale ru`.
 */
@RunWith(AndroidJUnit4::class)
class BuildCancelMoveScreenshotTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val locale: String = InstrumentationRegistry.getArguments().getString("locale") ?: "en"

    private fun has(tag: String) = rule.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun text(tag: String): String =
        rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes()
            .mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") }.joinToString(" ")

    /** The cancel chip's whole label: the row's merged text (labels on) or its spoken description (labels off). */
    private fun chipLabel(tag: String): String {
        val merged = rule.onAllNodesWithTag(tag).fetchSemanticsNodes()
        val drawn = merged.mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") }.joinToString(" ")
        if (drawn.isNotEmpty()) return drawn
        return merged.mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ") }.joinToString(" ")
    }

    /** The choice's semantics: each chip row's tag and spoken label (merged), one per line. */
    private fun choiceDump(): String {
        val sb = StringBuilder()
        val rows = rule.onAllNodes(
            androidx.compose.ui.test.SemanticsMatcher("choice chip") {
                val tag = it.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
                tag.startsWith("order-type:") || tag.startsWith("order-off:") || tag.startsWith("order-cancel:") || tag.startsWith("choice:")
            },
        ).fetchSemanticsNodes()
        rows.forEach { n ->
            val tag = n.config.getOrNull(SemanticsProperties.TestTag)
            val txt = n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ")
            val desc = n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")
            sb.append(tag).append(" text='").append(txt.orEmpty()).append("' desc='").append(desc.orEmpty()).append("'\n")
        }
        return sb.toString()
    }

    private fun mapOrders(): List<List<String>> =
        rule.onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapOrdersKey]

    @Test
    fun cancelAndMoveOnTheRealMap() {
        withAppLocale(locale) {
        // The cancel chip's label must be visible: labels on (a previous run may have left them off).
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as io.github.ray.greatpowers.GreatPowersApplication
        val labelsBefore = app.settings.orderLabels.value
        app.settings.setOrderLabels(true)
        try {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val d = OrderTestDriver(rule, scenario)
            val log = StringBuilder("locale $locale\n")
            try {
                // VAL-BUILD-003: the choice of a pending build offers the types and the cancel.
                d.open("f-build")
                d.tapMap("province:mos"); d.click("order-type:Build"); d.click("choice:Army")
                assertEquals("1/2", text(READY_BADGE_TAG))
                d.tapMap("province:mos")
                assertTrue("no cancel chip in the choice of a pending build", has("order-cancel:mos"))
                val buildLabel = if (locale == "ru") "Отменить постройку" else "Cancel build"
                assertEquals(buildLabel, chipLabel("order-cancel:mos"))
                log.append("choice of mos: types=${d.tags("order-type:")} cancel='${chipLabel("order-cancel:mos")}'\n")
                log.append("semantics of the choice:\n${choiceDump()}\n")
                TestOutput.capture("cancel-move-$locale-01-choice")
                d.click("order-cancel:mos")
                assertTrue(d.game.orders.value.orders.isEmpty())
                assertEquals(emptyList<List<String>>(), mapOrders())
                assertEquals("0/2", text(READY_BADGE_TAG))
                d.openSheet()
                assertTrue("the row stayed in the sheet", !has("order-row:mos"))
                val shortfall = d.text("order-missing:builds")
                log.append("after cancel: badge 0/2, shortfall '$shortfall'\n")
                assertTrue(shortfall, shortfall.startsWith(if (locale == "ru") "2 " else "2 builds"))
                TestOutput.capture("cancel-move-$locale-02-cancelled")
                d.closeSheet()
                // The build goes to another free home centre after the cancel (VAL-BUILD-005).
                d.tapMap("province:war"); d.click("order-type:Build"); d.click("choice:Army")
                assertEquals(setOf("war"), d.game.orders.value.orders.keys)

                // VAL-BUILD-005: at the full limit a tap on another free centre shows the hint.
                d.tapMap("province:sev"); d.click("order-type:Build"); d.click("choice:Fleet")
                assertEquals("2/2", text(READY_BADGE_TAG))
                d.tapMap("province:mos")
                assertTrue("no hint pill at the full limit", has(HINT_PILL_TAG))
                val hint = text("hint-pill-text")
                log.append("full-limit hint: '$hint'\n")
                val want = if (locale == "ru") "Все постройки использованы. Отмените постройку касанием." else "All builds used. Tap a build to cancel it."
                assertEquals(want, hint)
                assertEquals(setOf("war", "sev"), d.game.orders.value.orders.keys)
                assertEquals(emptySet<String>(), d.tags("order-type:"))
                TestOutput.capture("cancel-move-$locale-03-limit-hint")
                d.openSheet()
                assertEquals(want, d.text("order-prompt"))
                TestOutput.capture("cancel-move-$locale-04-limit-sheet")
                d.closeSheet()
                // The next tap clears the hint.
                d.tapMap("province:mos")
                assertTrue("the limit hint stayed after the next tap", !has(HINT_PILL_TAG))
                log.append("next tap cleared the hint\n")

                // A unit tile of a free centre at the limit reports the same hint (review fix).
                d.click("unit-tile:mos")
                assertTrue("no hint for a unit tile at the full limit", has(HINT_PILL_TAG))
                assertEquals(want, text("hint-pill-text"))
                TestOutput.capture("cancel-move-$locale-09-unit-tile-hint")
                log.append("unit tile at the limit shows the hint\n")
                d.tapMap("province:mos") // clear the report

                // An at-limit tap while a type pick is open explains the limit in the prompt
                // pill; the pick stays open (review fix).
                d.tapMap("province:sev"); d.click("order-type:Build")
                d.tapMap("province:mos")
                assertTrue("no prompt pill for an at-limit tap during an open pick", has("prompt-pill"))
                assertEquals(want, d.text("order-prompt"))
                assertTrue("the pick closed on the at-limit tap", has("choice:Army"))
                TestOutput.capture("cancel-move-$locale-10-limit-open-pick")
                log.append("at-limit tap during an open pick: hint in the prompt pill, pick stays\n")
                d.click("btn:cancel-order")

                // VAL-BUILD-004: the other unit type replaces the order (f-build-a: edi, Army+Fleet legal).
                d.open("f-build-a")
                assertEquals(mapOf("edi" to listOf("edi", "Build", "Army")), d.game.orders.value.orders)
                d.tapMap("province:edi")
                assertTrue(has("order-cancel:edi"))
                d.click("order-type:Build")
                d.click("choice:Fleet")
                assertEquals(mapOf("edi" to listOf("edi", "Build", "Fleet")), d.game.orders.value.orders)
                assertEquals(listOf(listOf("edi", "Build", "Fleet")), mapOrders())
                assertEquals("1/1", text(READY_BADGE_TAG))
                TestOutput.capture("cancel-move-$locale-05-replaced-fleet")
                log.append("type replaced: ${d.game.orders.value.orders}\n")

                // VAL-OWN-003: the build saved in pendingOrders reopens as a silhouette and cancels.
                d.open("f-build-a")
                assertEquals(listOf(listOf("edi", "Build", "Army")), mapOrders())
                d.openSheet()
                assertTrue(has("order-row:edi"))
                TestOutput.capture("cancel-move-$locale-06-pending-reopen")
                d.closeSheet()
                d.tapMap("province:edi")
                d.click("order-cancel:edi")
                assertTrue(d.game.orders.value.orders.isEmpty())
                assertEquals("0/1", text(READY_BADGE_TAG))
                log.append("pending build of the save cancelled from the map\n")

                // VAL-BUILD-006: a pending disband cancels the same way.
                d.open("f-disband")
                d.tapMap("unit:gal"); d.click("order-type:Disband")
                assertEquals("1/2", text(READY_BADGE_TAG))
                d.tapMap("unit:gal")
                assertTrue("no cancel chip for a pending disband", has("order-cancel:gal"))
                val disbandLabel = if (locale == "ru") "Отменить роспуск" else "Cancel disband"
                assertEquals(disbandLabel, chipLabel("order-cancel:gal"))
                log.append("disband choice: cancel='${chipLabel("order-cancel:gal")}'\n")
                TestOutput.capture("cancel-move-$locale-07-disband-choice")
                d.click("order-cancel:gal")
                assertTrue(d.game.orders.value.orders.isEmpty())
                assertEquals("0/2", text(READY_BADGE_TAG))
                d.openSheet()
                val disbandGap = d.text("order-missing:disbands")
                log.append("after disband cancel: badge 0/2, shortfall '$disbandGap'\n")
                assertTrue(disbandGap, disbandGap.startsWith("2 "))
                TestOutput.capture("cancel-move-$locale-08-disband-cancelled")
                log.append("PASS\n")
            } finally {
                TestOutput.write("cancel-move-$locale.txt", log.toString())
                Log.i(TAG, log.toString())
                d.close()
            }
        }
        } finally {
            app.settings.setOrderLabels(labelsBefore)
        }
        }
    }

    private companion object {
        const val TAG = "BuildCancelMoveShot"
    }
}
