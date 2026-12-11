package io.github.ray.greatpowers.saves

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.GreatPowersApplication
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.map.MapTestDriver
import io.github.ray.greatpowers.map.backToHome
import io.github.ray.greatpowers.orders.OrderTestDriver
import io.github.ray.greatpowers.shared.data.SaveIndexEntry
import io.github.ray.greatpowers.shared.data.encodeSaveIndex
import io.github.ray.greatpowers.shared.data.parseSaveIndex
import io.github.ray.greatpowers.shared.data.parseSaveJson
import io.github.ray.greatpowers.shared.model.NewGameConfig
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.SaveDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.Overlay
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Android save flow against the real Go core (architecture §9): the autosave file and index
 * after a Ready, the submitted-orders save while the Advance runs, the Saved games screen rows
 * (variant, power, phase, time, delete), damaged and future-version files, the committed v1
 * fixture, and the Continue button.
 */
@RunWith(AndroidJUnit4::class)
class SavesRealCoreTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val savesDir get() = File(context.filesDir, "saves")

    private fun app(): GreatPowersApplication {
        var a: GreatPowersApplication? = null
        rule.activityRule.scenario.onActivity { a = it.application as GreatPowersApplication }
        return a!!
    }

    private fun driver() = OrderTestDriver(rule, rule.activityRule.scenario)

    /** Rows of the Saved games screen as test-tag suffixes. */
    private fun rowIds(): Set<String> = driver().tags("save-row:")

    private fun saveFiles(): List<File> =
        savesDir.listFiles { f -> f.isFile && f.name.endsWith(".json") && f.name != "index.json" }.orEmpty().sorted()

    private fun indexEntries(): List<SaveIndexEntry> =
        parseSaveIndex(runCatching { File(savesDir, "index.json").readText() }.getOrNull())

    private fun awaitSaveWithSeason(season: String, timeoutMs: Long = 20_000) {
        rule.waitUntil(timeoutMs) {
            saveFiles().mapNotNull { runCatching { parseSaveJson(it.readText()) }.getOrNull() }
                .any { it.phase.season == season }
        }
    }

    /** Waits until the single save file holds [phase] and returns it. */
    private fun awaitSavePhase(phase: PhaseDto, timeoutMs: Long = 30_000): SaveDto {
        rule.waitUntil(timeoutMs) {
            saveFiles().singleOrNull()?.let { runCatching { parseSaveJson(it.readText()) }.getOrNull() }?.phase == phase
        }
        return parseSaveJson(saveFiles().single().readText())!!
    }

    private fun openSavedGames() {
        rule.activityRule.scenario.onActivity { (it.application as GreatPowersApplication).navigator.push(Overlay.SavedGames) }
        rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag("btn:back")).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun pushSave(saveId: String, content: String, entry: SaveIndexEntry) {
        savesDir.mkdirs()
        File(savesDir, "$saveId.json").writeText(content)
        val entries = indexEntries().filter { it.saveId != saveId } + entry
        File(savesDir, "index.json").writeText(encodeSaveIndex(entries))
    }

    // ------------------------------------------------------------------ autosave

    @Test
    fun autosaveWritesFileAndIndexAfterReady() {
        savesDir.deleteRecursively()
        val d = driver()
        d.open("f-start")
        // Opening already wrote the initial save: Spring 1901, no orders.
        assertEquals(1, saveFiles().size)
        val initial = parseSaveJson(saveFiles().single().readText())!!
        assertEquals("Spring", initial.phase.season)
        assertEquals("England", initial.human)
        val initialEntry = indexEntries().single()
        assertEquals(1901, initialEntry.phase?.year)
        assertEquals("Spring 1901 Movement", initialEntry.phaseLabel)

        d.tapMap("unit:lon")
        d.click("order-type:Move")
        d.click("target:nth")
        d.readyAndWait()
        awaitSaveWithSeason("Fall")
        val file = saveFiles().single()
        val save = parseSaveJson(file.readText())!!
        assertEquals("Fall", save.phase.season)
        assertEquals(emptyMap<String, List<List<String>>>(), save.pendingOrders.filterValues { it.isNotEmpty() })
        val entry = indexEntries().single()
        assertEquals(file.nameWithoutExtension, entry.saveId)
        assertEquals("classical", entry.variant)
        assertEquals("England", entry.human)
        assertEquals("Fall 1901 Movement", entry.phaseLabel)
        assertTrue(entry.updatedAt.isNotEmpty())
        // The phase label on screen matches the file and the index.
        assertEquals("Fall 1901 Movement", d.text("phase-label"))
        d.close()
    }

    /**
     * VAL-SAVE-008 on the device: four completed Advances (empty order sets — every unit
     * holds; Retreat and Adjustment phases pass without orders), and after each one the
     * autosave file equals what the UI shows (phase, units, supply centres).
     */
    @Test
    fun autosaveFileMatchesTheUiAfterEveryAdvance() {
        savesDir.deleteRecursively()
        val d = driver()
        d.open("f-start")
        val a = app()
        val seenPhases = ArrayList<PhaseDto>()
        repeat(4) {
            d.readyAndWait(120_000)
            val state = a.game.state.value as GameUiState.Ready
            val game = state.game
            seenPhases += game.phase
            val save = awaitSavePhase(game.phase)
            assertEquals(game.phase, save.phase)
            assertEquals(
                game.units.sortedBy { it.province },
                save.units.map { (province, unit) -> UnitDto(province, unit.nation, unit.type) }.sortedBy { it.province },
            )
            assertEquals(game.supplyCenters, save.supplyCenters)
        }
        // Four distinct successive phases, each time fully written to the file.
        assertEquals(4, seenPhases.toSet().size)
        d.close()
    }

    @Test
    fun resolvedStateIsDurableWhenPlaybackStarts() {
        savesDir.deleteRecursively()
        val d = driver()
        d.open("f-start")
        app().game.animSlowdown = 40
        try {
            d.tapMap("unit:lon")
            d.click("order-type:Move")
            d.click("target:nth")
            d.ready()
            // Playback starts only after the resolved state is durable.
            rule.waitUntil(20_000) { app().game.playback.value != null }
            val file = saveFiles().single()
            val save = parseSaveJson(file.readText())!!
            assertEquals("Fall", save.phase.season)
            assertTrue(save.pendingOrders["England"].isNullOrEmpty())
        } finally {
            app().game.animSlowdown = 1
        }
        d.close()
    }

    // ------------------------------------------------------------------ saved games screen

    @Test
    fun savedGamesRowsShowAllFieldsAndDeleteWorks() {
        savesDir.deleteRecursively()
        val d = driver()
        d.open("f-start")
        d.close() // Home
        val a = app()
        a.game.pickGuardMs = 0
        a.startGame(NewGameConfig(variant = "classical", seed = 2, human = "Russia", botLevel = "random"))
        // Wait for the Russia game itself: the previous test's game can still be Ready here.
        rule.waitUntil(30_000) {
            val s = a.game.state.value as? GameUiState.Ready
            s?.game?.human == "Russia" && a.game.orders.value.entry != null
        }
        MapTestDriver(rule).waitReady()
        rule.activityRule.scenario.backToHome()

        openSavedGames()
        val rows = rowIds()
        assertEquals(2, rows.size)
        rule.onNode(hasText("England · Spring 1901 Movement", substring = true), useUnmergedTree = true).assertExists()
        rule.onNode(hasText("Russia · Spring 1901 Movement", substring = true), useUnmergedTree = true).assertExists()
        // The delete control is an icon button: "Delete" is its accessibility label.
        rule.onAllNodes(hasContentDescription("Delete")).assertCountEquals(2)

        // Delete the Russia game: row, file and index entry all go, England stays.
        val entries = indexEntries()
        val russiaRow = entries.first { it.human == "Russia" }.saveId
        val englandRow = entries.first { it.human == "England" }.saveId
        d.click("save-delete:$russiaRow")
        rule.waitUntil(10_000) { rowIds() == setOf(englandRow) }
        assertEquals(listOf(englandRow), indexEntries().map { it.saveId })
        assertEquals(1, saveFiles().size)
        assertTrue(saveFiles().single().nameWithoutExtension == englandRow)

        // The remaining row opens its own game.
        rule.onNodeWithTag("save-row:$englandRow").performClick()
        rule.waitUntil(30_000) { (a.game.state.value as? GameUiState.Ready) != null && a.game.saveId == englandRow }
        assertEquals("England", (a.game.state.value as GameUiState.Ready).game.human)
        d.close()
    }

    @Test
    fun continueOpensTheMostRecentGame() {
        savesDir.deleteRecursively()
        val a = app()
        a.game.pickGuardMs = 0
        val d = driver()
        d.open("f-start")
        d.enter("lon", "Move", "nth")
        d.readyAndWait()
        val savedId = a.game.saveId
        d.close() // Home
        rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag("btn:continue")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("btn:continue").performClick()
        rule.waitUntil(30_000) { (a.game.state.value as? GameUiState.Ready) != null && a.game.saveId == savedId }
        val game = (a.game.state.value as GameUiState.Ready).game
        assertEquals("England", game.human)
        assertEquals("Fall", game.phase.season)
        d.close()
    }

    @Test
    fun corruptSaveIsDamagedAndDoesNotCrash() {
        savesDir.deleteRecursively()
        val d = driver()
        d.open("f-start")
        d.close()
        val originalId = saveFiles().single().nameWithoutExtension
        // A second valid save, pushed the way the contract pushes it (file + index entry).
        val validJson = saveFiles().single().readText()
        val validId = "00000000-0000-4000-8000-000000000888"
        val validSave = parseSaveJson(validJson)!!
        pushSave(
            validId, validJson,
            SaveIndexEntry(saveId = validId, variant = validSave.variant, human = validSave.human, phase = validSave.phase, updatedAt = "2026-11-04T18:40:00Z"),
        )
        val damagedId = "00000000-0000-4000-8000-000000000999"
        pushSave(damagedId, "{truncated", SaveIndexEntry(saveId = damagedId, variant = "classical", human = "England", updatedAt = "2026-11-04T18:30:00Z"))
        openSavedGames()
        // The list reads the index and the files in the background: the rows come after the screen.
        rule.waitUntil(20_000) { rowIds().size >= 3 }
        assertEquals(3, rowIds().size)
        rule.onNode(hasTestTag("save-damaged:$damagedId"), useUnmergedTree = true).assertExists()

        // Tapping the damaged row shows the core error (here `bad_json: invalid character …`,
        // the shape depends on the corruption); the app stays in the foreground.
        rule.onNodeWithTag("save-row:$damagedId").performClick()
        rule.waitUntil(20_000) { rule.onAllNodes(hasTestTag("game-error")).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(d.text("game-error").isNotEmpty())
        rule.onNodeWithTag("btn:back").performClick()
        rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag("btn:new-game")).fetchSemanticsNodes().isNotEmpty() }

        // Both valid games still open.
        openSavedGames()
        rule.waitUntil(20_000) { rowIds().size >= 3 }
        val validRows = rowIds().filter { it != damagedId }
        assertEquals(setOf(validId, originalId), validRows.toSet())
        rule.onNodeWithTag("save-row:$validId").performClick()
        rule.waitUntil(30_000) { (app().game.state.value as? GameUiState.Ready) != null && app().game.saveId == validId }
        d.close()
    }

    @Test
    fun futureVersionSaveShowsTheUnsupportedVersion() {
        savesDir.deleteRecursively()
        val d = driver()
        d.open("f-start")
        d.close()
        val json = saveFiles().single().readText()
        val future = json.replaceFirst("\"version\":1", "\"version\":999")
        val id = "00000000-0000-4000-8000-000000000998"
        pushSave(id, future, SaveIndexEntry(saveId = id, variant = "classical", human = "England", updatedAt = "2026-11-04T18:30:00Z"))
        openSavedGames()
        rule.onNodeWithTag("save-row:$id").performClick()
        rule.waitUntil(20_000) { rule.onAllNodes(hasTestTag("game-error")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasTestTag("game-error") and hasText("unsupported version 999", substring = true)).assertExists()
        rule.onNodeWithTag("btn:back").performClick()
        rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag("btn:new-game")).fetchSemanticsNodes().isNotEmpty() }
        openSavedGames()
        val validRow = rowIds().single { it != id }
        rule.onNodeWithTag("save-row:$validRow").performClick()
        rule.waitUntil(30_000) { (app().game.state.value as? GameUiState.Ready) != null && app().game.saveId == validRow }
        d.close()
    }

    @Test
    fun v1FixtureLoadsPlaysAndIsRewritten() {
        savesDir.deleteRecursively()
        val fixture = instrumentation.context.assets.open("saves/v1/classical_england_s1902m_pending.json").bufferedReader().use { it.readText() }
        val v1 = parseSaveJson(fixture)!!
        val id = "00000000-0000-4000-8000-000000000777"
        pushSave(
            id, fixture,
            SaveIndexEntry(
                saveId = id, variant = v1.variant, human = v1.human,
                phase = v1.phase, phaseLabel = "${v1.phase.season} ${v1.phase.year} ${v1.phase.type}",
                updatedAt = "2026-11-04T18:00:00Z",
            ),
        )
        openSavedGames()
        val d = driver()
        rule.onNodeWithTag("save-row:$id").performClick()
        // The app's game holder survives across tests: wait for THIS save (Spring 1902),
        // not for any Ready state left over from an earlier test.
        rule.waitUntil(30_000) {
            (app().game.state.value as? GameUiState.Ready) != null && app().game.saveId == id && app().game.orders.value.entry != null
        }
        assertEquals("Spring 1902 Movement", d.text("phase-label"))
        assertTrue(d.tags("unit:").isNotEmpty())
        assertTrue(d.tags("order-row:").isNotEmpty())
        // One Ready completes an Advance and the file is rewritten (updated time moves).
        // The driver's game handle is not wired here (the game was opened from the row), so
        // wait on the app's holder directly.
        d.ready()
        rule.waitUntil(90_000) { !app().game.orders.value.busy }
        d.nextIfResults()
        awaitSaveWithSeason("Fall")
        // Still the same single file (a continued game does not create a new one), rewritten
        // in the current format version (game.SaveFormat = 1).
        assertEquals(1, saveFiles().size)
        val rewritten = parseSaveJson(File(savesDir, "$id.json").readText())!!
        assertEquals(1, rewritten.version)
        assertEquals("Fall", rewritten.phase.season)
        assertEquals(indexEntries().single { it.saveId == id }.phase?.season, "Fall")
        d.close()
    }

    // ------------------------------------------------------------------ layout inside the bars

    @Test
    fun savedGamesAndHomeControlsStayInsideTheSystemBars() {
        savesDir.deleteRecursively()
        val d = driver()
        d.open("f-start")
        d.close()
        var safe = android.graphics.Rect()
        var window = android.graphics.Rect()
        rule.activityRule.scenario.onActivity { a ->
            val view = a.window.decorView
            window = android.graphics.Rect(0, 0, view.width, view.height)
            safe = io.github.ray.greatpowers.overlaySafeRect(a)
        }
        assertTrue("window is not landscape: $window", window.width() > window.height())
        fun assertInside(tag: String) {
            rule.waitForIdle()
            val bounds = driver().bounds(tag)
            val r = android.graphics.Rect(bounds.left.toInt(), bounds.top.toInt(), kotlin.math.ceil(bounds.right).toInt(), kotlin.math.ceil(bounds.bottom).toInt())
            assertTrue("$tag $r outside the safe area $safe", safe.contains(r))
        }
        // Home with a saved game: Continue and Saved games stay inside the insets.
        rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag("btn:continue")).fetchSemanticsNodes().isNotEmpty() }
        assertInside("btn:continue")
        assertInside("btn:saved-games")

        openSavedGames()
        assertInside("saved-games-title")
        assertInside("btn:back")
        val row = rowIds().single()
        assertInside("save-row:$row")
        assertInside("save-delete:$row")
        d.close()
    }
}
