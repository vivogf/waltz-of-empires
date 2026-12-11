package io.github.ray.greatpowers.saves

import android.content.Intent
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.GreatPowersApplication
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.map.MapTestDriver
import io.github.ray.greatpowers.map.TestOutput
import io.github.ray.greatpowers.map.backToHome
import io.github.ray.greatpowers.orders.OrderTestDriver
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.data.SaveIndexEntry
import io.github.ray.greatpowers.shared.data.englishPhaseLabel
import io.github.ray.greatpowers.shared.data.parseSaveIndex
import io.github.ray.greatpowers.shared.data.parseSaveJson
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.SaveDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.ui.CLASSICAL_POWERS
import io.github.ray.greatpowers.shared.ui.GameUiState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * VAL-CROSS-010/011/012 through the real UI (the contract's Maestro flows, as instrumented
 * tests so they can read the save files and press system back without adb): the New game and
 * Continue buttons, real system back (a KEYCODE_BACK event through the instrumentation — the
 * same legacy path the system uses, so [MainActivity]'s back callback decides where it lands),
 * and direct observation of `files/saves` (save files and `index.json`).
 *
 * 010 (`cross-010`): New game as Turkey through the UI, one Ready to Fall 1901, one draft Hold
 * order, system back once (Home), system back on Home (the app leaves the foreground), relaunch,
 * Continue — the game must reopen as Turkey at Fall 1901 with the saved unit set.
 * 011 (`cross-011`): the clean-install empty state (no Continue, an empty Saved games screen),
 * two parallel games (A England Readied once, B France never Readied), two rows with the right
 * power and phase, the row of A opens A, then Continue opens the game used most recently (A).
 * 012 (`cross-012`): Germany with `level:hard` and Italy with `level:easy`, one Ready each —
 * each parsed save file must hold exactly the choices made on the New game screen.
 *
 * The contract's clean install is emulated by clearing the app's saves directory before each
 * flow (emulator only; the suite runs the flows on `emulator-5580`). The relaunch after the back
 * on Home is a new activity in the same process — what the launcher does to a cached process;
 * the test never kills the process and never fakes process death. The app has no leave dialog on
 * the Game screen (the contract allows a dialog or Home), so back lands on Home, and a draft
 * order is UI state: the save keeps the last resolved phase, the draft is not submitted.
 *
 * Evidence in the additional test output dir: `val-cross-010.txt`, `val-cross-011.txt`,
 * `val-cross-012.txt` and the `cross-010-*`, `cross-011-*`, `cross-012-*` screenshots; the same
 * lines go to logcat.
 */
@RunWith(AndroidJUnit4::class)
class SavesCrossFlowTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val savesDir get() = File(context.filesDir, "saves")

    // ------------------------------------------------------------------ helpers

    private fun appOf(scenario: ActivityScenario<MainActivity>): GreatPowersApplication {
        var a: GreatPowersApplication? = null
        scenario.onActivity { a = it.application as GreatPowersApplication }
        return a!!
    }

    private fun seedIntent(seed: Long) = Intent(context, MainActivity::class.java).putExtra("seed", seed)

    private fun saveFile(saveId: String) = File(savesDir, "$saveId.json")

    private fun saveFiles(): List<File> =
        savesDir.listFiles { f -> f.isFile && f.name.endsWith(".json") && f.name != "index.json" }.orEmpty().sorted()

    private fun indexEntries(): List<SaveIndexEntry> =
        parseSaveIndex(runCatching { File(savesDir, "index.json").readText() }.getOrNull())

    private fun parsedOf(saveId: String): SaveDto? = runCatching { parseSaveJson(saveFile(saveId).readText()) }.getOrNull()

    /** Waits until the saved file of [saveId] holds [phase] and returns its parsed content. */
    private fun awaitSavePhase(saveId: String, phase: PhaseDto, timeoutMs: Long = 30_000): SaveDto {
        rule.waitUntil(timeoutMs) { parsedOf(saveId)?.phase == phase }
        return parsedOf(saveId)!!
    }

    /** Waits until the index entry of [saveId] holds [phase] (what the Saved games row shows). */
    private fun awaitIndexPhase(saveId: String, phase: PhaseDto, timeoutMs: Long = 30_000) {
        rule.waitUntil(timeoutMs) { indexEntries().firstOrNull { it.saveId == saveId }?.phase == phase }
    }

    /** The phase label on screen, or "" while the node is briefly gone (loading). */
    private fun labelOrEmpty(d: OrderTestDriver): String = runCatching { d.text("phase-label") }.getOrDefault("")

    private fun awaitHome(timeoutMs: Long = 10_000) {
        rule.waitUntil(timeoutMs) { rule.onAllNodes(hasTestTag("home-title")).fetchSemanticsNodes().isNotEmpty() }
    }

    /** One system BACK: a real key event (down + up) through the instrumentation. */
    private fun pressSystemBack() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.sendKeySync(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
        instrumentation.sendKeySync(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
    }

    /** New game through the Home and New game screens only (a tap on a level starts the game). */
    private fun startNewGame(
        d: OrderTestDriver,
        app: GreatPowersApplication,
        log: StringBuilder,
        power: String,
        level: String,
    ): String {
        d.click("btn:new-game")
        d.pickMap()
        d.click("power:$power")
        d.click("level:$level")
        d.click("btn:start")
        rule.waitUntil(30_000) { labelOrEmpty(d) == "Spring 1901 Movement" && d.tags("btn:ready").isNotEmpty() }
        MapTestDriver(rule).waitReady(fitWhole = true)
        val saveId = requireNotNull(app.game.saveId) { "a game started on the New game screen must own a save file" }
        log.append("new game: $power against $level bots, saveId $saveId\n")
        return saveId
    }

    /** Ready and waits until Submit and Advance are done (the tree of the new phase arrived). */
    private fun readyAndWait(app: GreatPowersApplication, d: OrderTestDriver, timeoutMs: Long = 120_000) {
        d.ready()
        rule.waitUntil(timeoutMs) { !app.game.orders.value.busy }
        rule.waitForIdle()
        d.nextIfResults()
    }

    // ------------------------------------------------------------------ VAL-CROSS-010

    @Test
    fun cross010SystemBackOnTheGameScreenNeverLosesTheGame() {
        savesDir.deleteRecursively()
        val log = StringBuilder("VAL-CROSS-010: New game Turkey via the UI, normal bots, seed 10\n")
        val appPid = Process.myPid()
        val fall = PhaseDto(year = 1901, season = "Fall", type = "Movement")
        try {
            var saveId: String? = null
            ActivityScenario.launch<MainActivity>(seedIntent(10L)).use { scenario ->
                val d = OrderTestDriver(rule, scenario)
                val app = appOf(scenario)
                try {
                    // Tests share the app process: a previous test may have left another screen open.
                    scenario.backToHome()
                    app.game.pickGuardMs = 0

                    // 1. New game as Turkey through the UI; one Ready to Fall 1901.
                    val sid = startNewGame(d, app, log, "Turkey", "normal")
                    saveId = sid
                    readyAndWait(app, d)
                    assertEquals("Fall 1901 Movement", labelOrEmpty(d))
                    awaitSavePhase(sid, fall)
                    log.append("ready: Fall 1901 Movement, save ${saveFile(sid).name}\n")

                    // One draft order (never submitted): Hold on the first unit the core reports.
                    val src = (app.game.state.value as GameUiState.Ready).game.units.first { it.nation == "Turkey" }.province.substringBefore('/')
                    d.enter(src, "Hold")
                    assertTrue("no draft row for $src", src in d.tags("order-row:"))
                    // The rows live in the orders sheet; back would close an open sheet first.
                    d.closeSheet()
                    log.append("draft order: $src Hold\n")

                    // 2a. With the game menu open, system back closes the menu and stays in the game.
                    d.click("btn:menu")
                    rule.waitUntil(5_000) { d.tags("sheet:menu").isNotEmpty() }
                    pressSystemBack()
                    rule.waitUntil(5_000) { d.tags("sheet:menu").isEmpty() }
                    assertEquals(AppMode.Game, app.navigator.shown)
                    log.append("back with the menu open: menu closed, still in the game\n")

                    // 2. System back once on the Game screen: Home, the app stays in the foreground.
                    pressSystemBack()
                    awaitHome()
                    assertEquals("back on the Game screen must not close the app", Lifecycle.State.RESUMED, scenario.state)
                    TestOutput.screenshot("cross-010-01-back")
                    assertTrue("the game file was deleted by back", saveFile(sid).isFile)
                    assertEquals(fall, parsedOf(sid)?.phase)
                    assertTrue("the index entry was deleted by back", indexEntries().any { it.saveId == sid })
                    log.append("back: Home, game file and index entry survived\n")

                    // 3. System back on Home: the app leaves the foreground cleanly, process alive.
                    pressSystemBack()
                    val deadline = SystemClock.elapsedRealtime() + 10_000
                    while (SystemClock.elapsedRealtime() < deadline && scenario.state != Lifecycle.State.DESTROYED) {
                        Thread.sleep(100)
                    }
                    assertEquals("back on Home must leave the app", Lifecycle.State.DESTROYED, scenario.state)
                    assertEquals("the app process must survive the back", appPid, Process.myPid())
                    log.append("back on Home: activity destroyed, process $appPid alive\n")
                } finally {
                    runCatching { if (scenario.state != Lifecycle.State.DESTROYED) scenario.backToHome() }
                }
            }

            // 4. Relaunch (the launcher relaunch of the task; the process was never killed).
            ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { scenario ->
                val d = OrderTestDriver(rule, scenario)
                val app = appOf(scenario)
                try {
                    awaitHome()
                    rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag("btn:continue")).fetchSemanticsNodes().isNotEmpty() }
                    // The holder still shows the pre-back game; the reload must produce a fresh
                    // order entry, so the wait cannot pass on the stale state.
                    val entryBefore = app.game.orders.value.entry
                    d.click("btn:continue")
                    rule.waitUntil(30_000) {
                        val s = app.game.state.value
                        s is GameUiState.Ready && app.game.saveId == saveId && app.game.orders.value.entry !== entryBefore
                    }
                    MapTestDriver(rule).waitReady(fitWhole = true)
                    val game = (app.game.state.value as GameUiState.Ready).game
                    assertEquals("Continue must open Turkey", "Turkey", game.human)
                    assertEquals("Continue must open Fall 1901", fall, game.phase)
                    assertEquals("Fall 1901 Movement", labelOrEmpty(d))
                    val continued = parsedOf(saveId!!)!!
                    assertEquals(game.phase, continued.phase)
                    assertEquals(
                        continued.units.map { (province, unit) -> UnitDto(province, unit.nation, unit.type) }.sortedBy { it.province },
                        game.units.sortedBy { it.province },
                    )
                    TestOutput.screenshot("cross-010-02-continued")
                    log.append("continue: Turkey at ${englishPhaseLabel(game.phase)}, units match the save file\n")
                } finally {
                    runCatching { scenario.backToHome() }
                }
            }
        } finally {
            TestOutput.write("val-cross-010.txt", log.toString())
            Log.i(TAG, log.toString())
        }
    }

    // ------------------------------------------------------------------ VAL-CROSS-011

    @Test
    fun cross011CleanInstallTwoGamesRowOpenThenContinue() {
        savesDir.deleteRecursively()
        val log = StringBuilder("VAL-CROSS-011: cleared saves (clean install), A England Readied once, B France never, seed 11\n")
        try {
            ActivityScenario.launch<MainActivity>(seedIntent(11L)).use { scenario ->
                val d = OrderTestDriver(rule, scenario)
                val app = appOf(scenario)
                try {
                    scenario.backToHome()
                    app.game.pickGuardMs = 0

                    // 1. Empty state: no save files, no Continue, an empty Saved games screen.
                    awaitHome()
                    assertEquals("clean install must leave no saves", 0, saveFiles().size)
                    assertFalse(
                        "Continue must not be offered with no saves",
                        rule.onAllNodes(hasTestTag("btn:continue")).fetchSemanticsNodes().isNotEmpty(),
                    )
                    TestOutput.screenshot("cross-011-01-home-empty")
                    d.click("btn:saved-games")
                    rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag("saved-games-empty")).fetchSemanticsNodes().isNotEmpty() }
                    assertTrue(d.tags("save-row:").isEmpty())
                    TestOutput.screenshot("cross-011-02-saves-empty")
                    log.append("clean install: Home without Continue, Saved games empty\n")
                    pressSystemBack()
                    awaitHome()

                    // 2. Game A (England), Ready once.
                    val idA = startNewGame(d, app, log, "England", "normal")
                    readyAndWait(app, d)
                    assertEquals("Fall 1901 Movement", labelOrEmpty(d))
                    awaitIndexPhase(idA, PhaseDto(1901, "Fall", "Movement"))
                    pressSystemBack()
                    awaitHome()

                    // 3. Game B (France), never Readied.
                    val idB = startNewGame(d, app, log, "France", "normal")
                    awaitIndexPhase(idB, PhaseDto(1901, "Spring", "Movement"))
                    pressSystemBack()
                    awaitHome()
                    log.append("game A $idA at Fall 1901, game B $idB at Spring 1901\n")

                    // 4. Saved games: two rows with the right power and phase; the row of A opens A.
                    d.click("btn:saved-games")
                    rule.waitUntil(10_000) { d.tags("save-row:") == setOf(idA, idB) }
                    fun rowText(id: String) = rule.onNodeWithTag("save-phase:$id", useUnmergedTree = true)
                        .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString(" ").orEmpty()
                    assertEquals("England · Fall 1901 Movement", rowText(idA))
                    assertEquals("France · Spring 1901 Movement", rowText(idB))
                    TestOutput.screenshot("cross-011-03-saves")
                    d.click("save-row:$idA")
                    rule.waitUntil(30_000) {
                        val s = app.game.state.value
                        s is GameUiState.Ready && app.game.saveId == idA && app.game.orders.value.entry != null
                    }
                    MapTestDriver(rule).waitReady(fitWhole = true)
                    assertEquals("the row of A must open England at Fall 1901", "Fall 1901 Movement", labelOrEmpty(d))
                    assertEquals("England", (app.game.state.value as GameUiState.Ready).game.human)
                    TestOutput.screenshot("cross-011-04-row-open")
                    log.append("row A opened: England, Fall 1901 Movement\n")

                    // 5. Back to Home; Continue opens the game used most recently (A, just opened).
                    pressSystemBack()
                    awaitHome()
                    rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag("btn:continue")).fetchSemanticsNodes().isNotEmpty() }
                    val entryBefore = app.game.orders.value.entry
                    d.click("btn:continue")
                    rule.waitUntil(30_000) {
                        val s = app.game.state.value
                        s is GameUiState.Ready && app.game.saveId == idA &&
                            s.game.phase == PhaseDto(1901, "Fall", "Movement") &&
                            app.game.orders.value.entry !== entryBefore
                    }
                    MapTestDriver(rule).waitReady(fitWhole = true)
                    assertEquals("Fall 1901 Movement", labelOrEmpty(d))
                    TestOutput.screenshot("cross-011-05-continue")
                    log.append("continue: opened $idA (England, Fall 1901), the last used game\n")
                } finally {
                    runCatching { scenario.backToHome() }
                }
            }
        } finally {
            TestOutput.write("val-cross-011.txt", log.toString())
            Log.i(TAG, log.toString())
        }
    }

    // ------------------------------------------------------------------ VAL-CROSS-012

    @Test
    fun cross012NewGameChoicesReachTheSaveFiles() {
        savesDir.deleteRecursively()
        val log = StringBuilder("VAL-CROSS-012: Germany hard, then Italy easy, through the UI, seed 12\n")
        try {
            ActivityScenario.launch<MainActivity>(seedIntent(12L)).use { scenario ->
                val d = OrderTestDriver(rule, scenario)
                val app = appOf(scenario)
                try {
                    scenario.backToHome()
                    app.game.pickGuardMs = 0

                    // 1. Germany with hard bots, one Ready.
                    val idG = startNewGame(d, app, log, "Germany", "hard")
                    readyAndWait(app, d)
                    assertEquals("Fall 1901 Movement", labelOrEmpty(d))
                    val germany = awaitSavePhase(idG, PhaseDto(1901, "Fall", "Movement"))
                    assertBotConfig(germany, "Germany", "hard", "Germany save")
                    TestOutput.write("cross-012-germany.json", saveFile(idG).readText())
                    TestOutput.screenshot("cross-012-germany")
                    log.append("Germany save: human ${germany.human}, botLevels ${germany.botLevels}\n")
                    pressSystemBack()
                    awaitHome()

                    // 2. Italy with easy bots, one Ready; both files stay on disk.
                    val idI = startNewGame(d, app, log, "Italy", "easy")
                    readyAndWait(app, d)
                    assertEquals("Fall 1901 Movement", labelOrEmpty(d))
                    val italy = awaitSavePhase(idI, PhaseDto(1901, "Fall", "Movement"))
                    assertBotConfig(italy, "Italy", "easy", "Italy save")
                    TestOutput.write("cross-012-italy.json", saveFile(idI).readText())
                    assertEquals("both games must keep their own file", 2, saveFiles().size)
                    TestOutput.screenshot("cross-012-italy")
                    log.append("Italy save: human ${italy.human}, botLevels ${italy.botLevels}\n")
                } finally {
                    runCatching { scenario.backToHome() }
                }
            }
        } finally {
            TestOutput.write("val-cross-012.txt", log.toString())
            Log.i(TAG, log.toString())
        }
    }

    /** The save must hold exactly the choices made on the New game screen (contract 012). */
    private fun assertBotConfig(save: SaveDto, human: String, level: String, where: String) {
        assertEquals("$where: format version", 1, save.version)
        assertEquals("$where: variant", "classical", save.variant)
        assertEquals("$where: human power", human, save.human)
        val others = (CLASSICAL_POWERS - human).toSet()
        assertEquals("$where: botLevels must cover the 6 other nations", others, save.botLevels.keys)
        assertEquals("$where: botLevels levels", others.associateWith { level }, save.botLevels)
    }

    private companion object {
        const val TAG = "SavesCrossFlowTest"
    }
}
