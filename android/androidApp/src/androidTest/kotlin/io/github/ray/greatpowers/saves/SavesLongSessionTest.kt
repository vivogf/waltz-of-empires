package io.github.ray.greatpowers.saves

import android.content.Intent
import android.os.Debug
import android.os.SystemClock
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
import io.github.ray.greatpowers.shared.data.SaveIndexEntry
import io.github.ray.greatpowers.shared.data.englishPhaseLabel
import io.github.ray.greatpowers.shared.data.parseSaveIndex
import io.github.ray.greatpowers.shared.data.parseSaveJson
import io.github.ray.greatpowers.shared.ui.GameUiState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * VAL-CROSS-013 (`cross-013`): a long session with product bots, animation and autosave, played
 * through the UI only — the instrumented variant of the contract's Maestro loop, built for the
 * OPPO run.
 *
 * Flow: New game through the Home screen (England, `level:hard`; the debug launch extra `seed`
 * fixes the seed of games started on the New game screen, so the session is repeatable). Then
 * Ready with no new orders until the first phase of 1910, a game end, or the 20-minute cap.
 * When `btn:skip-anim` appears the test waits 2 s and taps it. Per phase it records the
 * Ready-to-new-phase duration; every 5 phases it compares `saves/index.json` with the screen:
 * the entry of this game's `saveId` must hold the phase the UI shows, its canonical English
 * label must match, and the on-screen label must show the same phase (on a localized device,
 * e.g. the OPPO's ru locale, the label is checked by the phase year and both texts are logged).
 * TOTAL PSS is recorded at start and end from inside the process (`Debug.getMemoryInfo`,
 * the instrumentation runs in the app process), because the test itself must not run adb.
 *
 * No cleanup happens: earlier saves stay on the device, the test finds its own game by its
 * `saveId` and never opens a fixture or a transient save. Settings are read, never written:
 * the session needs the animation already on, else it fails and asks for the operator.
 * The close at the end returns to Home, which the test asserts before it passes.
 *
 * Pass: 1910 or a finished game within 20 minutes, every compared index entry matches the
 * screen, no submit/advance/game error. A turn still busy after the 60 s stuck threshold is
 * flagged in the report; a turn that never finishes fails the wait. Fail: crash, stuck phase,
 * save/screen mismatch, or the cap reached before 1910.
 *
 * Evidence in the additional test output dir: `cross-013-phases.txt` (per-phase durations,
 * index checks, PSS, locale), `cross-013-index-*.json` snapshots, `cross-013-start.png`,
 * `cross-013-final.png`; the same lines go to logcat.
 */
@RunWith(AndroidJUnit4::class)
class SavesLongSessionTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val savesDir get() = File(context.filesDir, "saves")
    private val indexFile get() = File(savesDir, "index.json")

    private lateinit var d: OrderTestDriver
    private lateinit var app: GreatPowersApplication

    @Test
    fun longSessionTo1910KeepsTheAutosaveIndexInStepWithTheScreen() {
        val log = StringBuilder()
        val intent = Intent(context, MainActivity::class.java).putExtra("seed", SEED)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            d = OrderTestDriver(rule, scenario)
            try {
                // Tests share the app process: a previous test may have left another screen open.
                scenario.backToHome()
                var animationOn = false
                scenario.onActivity { a ->
                    app = a.application as GreatPowersApplication
                    // Test clicks follow each other faster than a person taps; the double-tap
                    // guard would drop them. Same hook every other UI driver test sets.
                    app.game.pickGuardMs = 0
                    animationOn = app.settings.animation.value
                }
                assertTrue(
                    "Animation is off in the app settings; turn it on before this session (the test must not change settings)",
                    animationOn,
                )

                // New game through the UI only: England against hard bots.
                d.click("btn:new-game")
                d.pickMap()
                d.click("power:England")
                d.click("level:hard")
                d.click("btn:start")
                rule.waitUntil(20_000) { d.tags("phase-label").isNotEmpty() && d.tags("btn:ready").isNotEmpty() }
                MapTestDriver(rule).waitReady(fitWhole = true)

                // The game writes its own save file from the first autosave; keep its id.
                var newSaveId: String? = null
                scenario.onActivity { newSaveId = app.game.saveId }
                val saveId = requireNotNull(newSaveId) { "a game started on the New game screen must own a save file" }
                val saveFile = File(savesDir, "$saveId.json")
                rule.waitUntil(30_000) { saveFile.isFile }

                val startPss = pssKb()
                captureMeminfo("start")
                log.append("VAL-CROSS-013 long session: New game via UI, England, hard bots, seed $SEED\n")
                log.append("locale ${context.resources.configuration.locales[0].toLanguageTag()}, saveId $saveId, start PSS $startPss kB\n")
                runCatching { parseSaveJson(saveFile.readText()) }.getOrNull()?.let {
                    log.append("start save: variant=${it.variant} human=${it.human} botLevels=${it.botLevels}\n")
                }
                runCatching { TestOutput.screenshot("cross-013-start") }
                    .onFailure { log.append("start screenshot failed: $it\n") }

                val startedAt = SystemClock.elapsedRealtime()
                var phases = 0
                var indexChecks = 0
                var stopReason = STOP_CAP
                while (true) {
                    val ready = readyState("phase ${phases + 1}")
                    val phaseLabel = englishPhaseLabel(ready.game.phase)
                    if (ready.game.finished) {
                        stopReason = STOP_GAME_END
                        break
                    }
                    if (ready.game.phase.year >= TARGET_YEAR) {
                        stopReason = STOP_1910
                        break
                    }
                    assertTrue(
                        "$STOP_CAP reached after $phases phases at '$phaseLabel' without 1910 or a game end",
                        SystemClock.elapsedRealtime() - startedAt < SESSION_CAP_MS,
                    )
                    assertTrue("phase loop did not get past $MAX_PHASES phases, stuck at '$phaseLabel'", phases < MAX_PHASES)

                    // Ready with no new orders: every unit takes the core default.
                    val beforeLabel = labelOrEmpty()
                    val t0 = SystemClock.elapsedRealtime()
                    d.ready()

                    val skip = runCatching {
                        rule.waitUntil(SKIP_APPEAR_TIMEOUT_MS) { !app.game.orders.value.busy || d.tags("btn:skip-anim").isNotEmpty() }
                        d.tags("btn:skip-anim").isNotEmpty()
                    }.getOrDefault(false)
                    if (skip) {
                        // The contract gives the animation 2 s before the skip.
                        Thread.sleep(SKIP_WAIT_MS)
                        runCatching { if (d.tags("btn:skip-anim").isNotEmpty()) d.click("btn:skip-anim") }
                    }

                    rule.waitUntil(TURN_TIMEOUT_MS) { !app.game.orders.value.busy }
                    rule.waitForIdle()
                    d.nextIfResults()
                    assertTrue("Submit error in phase ${phases + 1}", d.tags("order-error:").isEmpty())
                    assertTrue("Advance error in phase ${phases + 1}", d.tags("order-panel-error").isEmpty())
                    assertTrue("Game error in phase ${phases + 1}", d.tags("game-error").isEmpty())
                    val done = readyState("turn ${phases + 1}")
                    val afterLabel = englishPhaseLabel(done.game.phase)
                    rule.waitUntil(LABEL_TIMEOUT_MS) { d.tags("game-over").isNotEmpty() || labelOrEmpty() != beforeLabel }

                    val durationMs = SystemClock.elapsedRealtime() - t0
                    phases++
                    log.append("phase $phases: $phaseLabel -> $afterLabel in $durationMs ms, skip=${if (skip) "tapped after 2 s" else "none"}, ui '${labelOrEmpty()}'\n")
                    if (durationMs > STUCK_TURN_MS) {
                        log.append("  warning: phase $phases took $durationMs ms, over the 60 s stuck threshold\n")
                    }

                    if (phases % 5 == 0) {
                        indexChecks++
                        checkIndexMatchesScreen("$indexChecks", saveId, done, log)
                    }
                }

                // Final evidence at the stop phase, whatever the phase count.
                val last = readyState("stop")
                checkIndexMatchesScreen("final", saveId, last, log)
                val totalMs = SystemClock.elapsedRealtime() - startedAt
                log.append(
                    "stop: $stopReason at ${englishPhaseLabel(last.game.phase)} after $phases phases in $totalMs ms " +
                        "(avg ${totalMs / maxOf(phases, 1)} ms per phase)\n",
                )
                log.append("PSS start $startPss kB, end ${pssKb()} kB\n")
                captureMeminfo("end")
                runCatching { TestOutput.screenshot("cross-013-final") }
                    .onFailure { log.append("final screenshot failed: $it\n") }
                if (stopReason == STOP_CAP) {
                    fail("the 20-minute cap ended the session after $phases phases at '${englishPhaseLabel(last.game.phase)}' without 1910 or a game end")
                }

                // The close must return to Home.
                d.close()
                rule.waitForIdle()
                rule.waitUntil(10_000) { d.tags("home-title").isNotEmpty() }
                log.append("close: Home visible\n")
            } finally {
                if (::d.isInitialized) runCatching { d.close() }
                TestOutput.write(REPORT, log.toString())
                Log.i(TAG, log.toString())
            }
        }
    }

    /** The current Ready state; a Failed state fails the test with its message. */
    private fun readyState(where: String): GameUiState.Ready =
        when (val s = app.game.state.value) {
            is GameUiState.Ready -> s
            is GameUiState.Failed -> error("$where: the game screen failed: ${s.message}")
            else -> error("$where: the game screen left the Ready state: $s")
        }

    /** The phase label on screen, or "" while the node is briefly gone (loading, failure). */
    private fun labelOrEmpty(): String = runCatching { d.text("phase-label") }.getOrDefault("")

    /** The index entry of [saveId], or null while the file or the entry is not written yet. */
    private fun indexEntry(saveId: String): SaveIndexEntry? =
        parseSaveIndex(runCatching { indexFile.readText() }.getOrNull()).firstOrNull { it.saveId == saveId }

    /** TOTAL PSS of the app process (the instrumentation runs inside it), like `dumpsys meminfo`. */
    private fun pssKb(): Int {
        val info = Debug.MemoryInfo()
        Debug.getMemoryInfo(info)
        return info.totalPss
    }

    private fun captureMeminfo(endpoint: String) {
        val descriptor = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("dumpsys meminfo ${context.packageName}")
        val output = android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
        TestOutput.write("cross-013-meminfo-$endpoint.txt", output)
    }

    /** CROSS-013 step 3: the index entry of this game must show the phase the screen shows. */
    private fun checkIndexMatchesScreen(no: String, saveId: String, ready: GameUiState.Ready, log: StringBuilder) {
        val phase = ready.game.phase
        rule.waitUntil(INDEX_TIMEOUT_MS) { indexEntry(saveId)?.phase == phase }
        val entry = indexEntry(saveId) ?: error("index.json has no entry for save $saveId at $phase")
        assertEquals("index check $no: the entry's phase", phase, entry.phase)
        assertEquals("index check $no: the entry's power", ready.game.human, entry.human)
        val canonical = englishPhaseLabel(phase)
        assertEquals("index check $no: the entry's phase label", canonical, entry.phaseLabel)
        val uiLabel = labelOrEmpty()
        if (uiLabel != canonical && !ready.game.finished) {
            // A localized device (the OPPO runs ru) shows the phase in the UI language; the index
            // keeps the canonical English label. The year digits must agree; both texts are logged.
            assertTrue(
                "phase-label '$uiLabel' does not show the year of the index label '$canonical'",
                uiLabel.contains(phase.year.toString()),
            )
        }
        TestOutput.write("cross-013-index-$no.json", runCatching { indexFile.readText() }.getOrDefault("{}"))
        log.append("index check $no: ui '$uiLabel' index '${entry.phaseLabel}' written ${entry.updatedAt}\n")
    }

    private companion object {
        const val TAG = "SavesLongSessionTest"
        const val REPORT = "cross-013-phases.txt"

        /** The debug launch extra fixes the seed of games started on the New game screen. */
        const val SEED = 13L

        /** CROSS-013 stops at the first phase of 1910, at a game end, or after 20 minutes. */
        const val TARGET_YEAR = 1910
        const val SESSION_CAP_MS = 20 * 60_000L
        const val SKIP_WAIT_MS = 2_000L

        /** Waits for the skip button while the turn runs (Submit, bots, Advance on a slow phone). */
        const val SKIP_APPEAR_TIMEOUT_MS = 90_000L

        /** One Ready-to-new-phase, including a full animation when a skip tap was missed. */
        const val TURN_TIMEOUT_MS = 150_000L

        /** The contract's stuck threshold: a turn over this is flagged in the report. */
        const val STUCK_TURN_MS = 60_000L
        const val LABEL_TIMEOUT_MS = 20_000L
        const val INDEX_TIMEOUT_MS = 30_000L

        /** 1901 to 1910 is at most five phases a year (movements, retreats, adjustment). */
        const val MAX_PHASES = 80

        const val STOP_CAP = "20-minute cap"
        const val STOP_GAME_END = "game end"
        const val STOP_1910 = "first phase of 1910"
    }
}
