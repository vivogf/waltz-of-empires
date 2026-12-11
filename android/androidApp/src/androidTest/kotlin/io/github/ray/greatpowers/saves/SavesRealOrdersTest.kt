package io.github.ray.greatpowers.saves

import android.content.Intent
import android.util.Log
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.GreatPowersApplication
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.map.MapTestDriver
import io.github.ray.greatpowers.map.TestOutput
import io.github.ray.greatpowers.map.backToHome
import io.github.ray.greatpowers.orders.OrderTestDriver
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.SaveDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.data.parseSaveJson
import io.github.ray.greatpowers.shared.ui.GameUiState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * VAL-SAVE-008 with real orders, played from a real New game started through the UI only
 * (Home → New game → England → normal bots; the debug launch extra `seed=6` makes the flow
 * repeatable): Spring `lon-Move nth`, `edi-Move nrg`, `lvp-Move yor`; Fall `nrg-Move nwy`,
 * `nth-Support nrg nwy`, `yor-Hold`; Fall Adjustment `edi-Build Army`; then Spring with no
 * orders. That is four completed Advances, one of them through the Fall 1901 Adjustment.
 * After every Advance the autosave file must already hold the phase and the unit set the UI
 * game state shows. Evidence: `val-save-008.txt`, one save copy and one screenshot (with the
 * phase label) per advance in the additional test output dir; the same lines go to logcat.
 */
@RunWith(AndroidJUnit4::class)
class SavesRealOrdersTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val savesDir get() = File(context.filesDir, "saves")

    private fun saveFiles(): List<File> =
        savesDir.listFiles { f -> f.isFile && f.name.endsWith(".json") && f.name != "index.json" }.orEmpty().sorted()

    /** Waits until the single save file holds [phase] and returns it. */
    private fun awaitSavePhase(phase: PhaseDto, timeoutMs: Long = 30_000): SaveDto {
        rule.waitUntil(timeoutMs) {
            saveFiles().singleOrNull()?.let { runCatching { parseSaveJson(it.readText()) }.getOrNull() }?.phase == phase
        }
        return parseSaveJson(saveFiles().single().readText())!!
    }

    private fun unitsOf(units: List<UnitDto>): List<String> = units.map { "${it.type.take(1)} ${it.province}" }.sorted()

    @Test
    fun autosaveFileMatchesTheUiAfterEveryAdvanceWithRealOrders() {
        savesDir.deleteRecursively()
        val log = StringBuilder("VAL-SAVE-008: real New game through the UI, England, normal bots, seed 6\n")
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java).putExtra("seed", 6L)).use { scenario ->
            val d = OrderTestDriver(rule, scenario)
            lateinit var app: GreatPowersApplication
            try {
                scenario.backToHome()
                scenario.onActivity { a ->
                    app = a.application as GreatPowersApplication
                    app.game.pickGuardMs = 0
                }
                // Start through the New game screen only: England, normal bots.
                d.click("btn:new-game")
                d.pickMap()
                d.click("power:England")
                d.click("level:normal")
                d.click("btn:start")
                rule.waitUntil(20_000) { d.tags("phase-label").isNotEmpty() && d.tags("btn:ready").isNotEmpty() }
                MapTestDriver(rule).waitReady(fitWhole = true)
                assertEquals("Spring 1901 Movement", d.text("phase-label"))
                rule.waitUntil(20_000) { saveFiles().size == 1 }
                val initial = parseSaveJson(saveFiles().single().readText())!!
                assertEquals("England", initial.human)
                log.append("started '${d.text("phase-label")}' save=${saveFiles().single().name} botLevels=${initial.botLevels}\n")

                val seenPhases = ArrayList<PhaseDto>()
                fun advance() {
                    d.ready()
                    rule.waitUntil(120_000) { !app.game.orders.value.busy }
                    rule.waitForIdle()
                    d.nextIfResults()
                }

                /** After one Advance: the single save file must match the UI game state. */
                fun checkAfterAdvance(n: Int) {
                    val game = (app.game.state.value as GameUiState.Ready).game
                    val save = awaitSavePhase(game.phase)
                    val saveUnits = save.units.map { (province, unit) -> UnitDto(province, unit.nation, unit.type) }
                    assertEquals(game.phase, save.phase)
                    assertEquals(
                        game.units.sortedBy { it.province },
                        saveUnits.sortedBy { it.province },
                    )
                    val file = saveFiles().single()
                    TestOutput.write("val-save-008-advance-$n.json", file.readText())
                    TestOutput.screenshot("val-save-008-advance-$n")
                    log.append(
                        "advance $n: ui ${game.phase.season} ${game.phase.year} ${game.phase.type}" +
                            " label '${d.text("phase-label")}' ui units ${unitsOf(game.units)}" +
                            " save ${file.name} units ${unitsOf(saveUnits)} scs ${game.supplyCenters.size}\n",
                    )
                    seenPhases += game.phase
                }

                // Spring 1901 Movement: three real moves.
                d.enter("lon", "Move", "nth")
                d.enter("edi", "Move", "nrg")
                d.enter("lvp", "Move", "yor")
                log.append("spring rows ${d.tags("order-row:")}\n")
                assertEquals(setOf("lon", "edi", "lvp"), d.tags("order-row:"))
                advance()
                checkAfterAdvance(1)

                // Fall 1901 Movement: a supported move into Norway, Yorkshire holds.
                d.enter("nrg", "Move", "nwy")
                d.enter("nth", "Support", "nrg", "nwy")
                d.enter("yor", "Hold")
                log.append("fall rows ${d.tags("order-row:")}\n")
                assertEquals(setOf("nrg", "nth", "yor"), d.tags("order-row:"))
                advance()
                checkAfterAdvance(2)

                // Fall 1901 Adjustment: the Norway gain buys one build — an army in Edinburgh.
                d.tapMap("province:edi")
                d.click("order-type:Build")
                d.click("choice:Army")
                log.append("adjustment row '${d.text("order-row:edi")}'\n")
                assertEquals(setOf("edi"), d.tags("order-row:"))
                advance()
                checkAfterAdvance(3)

                // Spring 1902 Movement: Ready with no orders — every unit holds.
                advance()
                checkAfterAdvance(4)

                // The build phase was reached and played through the UI.
                assertTrue("no Adjustment phase in $seenPhases", seenPhases.any { it.type == "Adjustment" })
                log.append("phases ${seenPhases.map { "${it.season} ${it.year} ${it.type}" }}\n")
            } finally {
                TestOutput.write("val-save-008.txt", log.toString())
                Log.i(TAG, log.toString())
                d.close()
            }
        }
    }

    private companion object {
        const val TAG = "SavesRealOrdersTest"
    }
}
