package io.github.ray.greatpowers.shared

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.data.SaveIndexEntry
import io.github.ray.greatpowers.shared.data.SavedGame
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.testing.FakeCoreEngine
import io.github.ray.greatpowers.shared.testing.FakeSaveStore
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.HomeStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.SavedGamesScreen
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val VALID_SAVE = """
{"version":1,"variant":"classical","seed":1,"human":"England","botLevels":{},
 "phase":{"year":1902,"season":"Spring","type":"Movement"},"units":{},"supplyCenters":{},
 "dislodgeds":{},"dislodgers":{},"bounces":{},"control":{},"pendingOrders":{},
 "history":[],"winner":"","finished":false,"draw":false}
"""

/** Home saves state (Continue choice) and the Saved games screen rows. */
class HomeSavesTest {
    @Test
    fun mostRecentValidSaveWins() {
        val store = FakeSaveStore()
        store.files["a"] = VALID_SAVE
        store.files["b"] = VALID_SAVE
        store.addIndexEntry(SaveIndexEntry(saveId = "a", updatedAt = "2026-11-04T08:00:00Z", variant = "classical", human = "England"))
        store.addIndexEntry(SaveIndexEntry(saveId = "b", updatedAt = "2026-11-04T18:00:00Z", variant = "classical", human = "France"))
        store.addIndexEntry(SaveIndexEntry(saveId = "c", updatedAt = "2026-11-04T20:00:00Z", variant = "classical", human = "Italy"))
        val holder = HomeStateHolder(GameRepository(FakeCoreEngine()), kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default), store)
        holder.refreshSaves()
        val deadline = System.nanoTime() + 5_000_000_000L
        while (holder.saves.value.isEmpty() && System.nanoTime() < deadline) Thread.sleep(10)
        // c has the newest stamp but no file: damaged, so Continue must not pick it.
        assertEquals("b", holder.mostRecentSaveId)
    }

    // A deleted save leaves no "results open" marker behind.
    @Test
    fun deletingASaveForgetsItsResultsMarker() {
        val store = FakeSaveStore()
        store.files["a"] = VALID_SAVE
        store.addIndexEntry(SaveIndexEntry(saveId = "a", updatedAt = "2026-11-04T08:00:00Z", variant = "classical", human = "England"))
        val settings = MemoryAppSettings(false)
        settings.setResultsOpenAt("a", "Fall 1901 Adjustment")
        settings.setResultsOpenAt("b", "Spring 1902 Movement")
        val holder = HomeStateHolder(GameRepository(FakeCoreEngine()), kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default), store, settings)
        holder.deleteSave("a")
        val deadline = System.nanoTime() + 5_000_000_000L
        while (settings.resultsOpenAt("a") != null && System.nanoTime() < deadline) Thread.sleep(10)
        assertNull(settings.resultsOpenAt("a"))
        assertEquals("Spring 1902 Movement", settings.resultsOpenAt("b"))
    }

    @Test
    fun noSavesMeansNoContinue() {
        val holder = HomeStateHolder(GameRepository(FakeCoreEngine()), kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default), FakeSaveStore())
        assertNull(holder.mostRecentSaveId)
    }
}

@OptIn(ExperimentalTestApi::class)
class SavedGamesScreenTest {
    private val rows = listOf(
        SavedGame(
            SaveIndexEntry(
                saveId = "row-a",
                variant = "classical",
                human = "England",
                phase = PhaseDto(1902, "Spring", "Movement"),
                phaseLabel = "Spring 1902 Movement",
                updatedAt = "2026-11-04T18:30:00Z",
            ),
        ),
        SavedGame(
            SaveIndexEntry(saveId = "row-b", updatedAt = "2026-11-04T09:00:00Z"),
            damaged = true,
        ),
    )

    @Test
    fun rowsShowVariantPowerPhaseTimeAndDamagedMark() = runAt(TestScreen.EMULATOR) {
        setContent { SavedGamesScreen(rows, onOpen = {}, onDelete = {}, onBack = {}) }
        waitUntilAtLeastOneExists(hasTestTag("save-row:row-a"), 5_000)
        onNodeWithTag("save-row:row-a").assertExists()
        onNodeWithTag("save-row:row-b").assertExists()
        // Row texts live on unmerged nodes inside the clickable row.
        onNodeWithTag("save-damaged:row-b", useUnmergedTree = true).assertExists()
        onNode(hasTestTag("save-phase:row-a") and hasText("England · Spring 1902 Movement", substring = true), useUnmergedTree = true).assertExists()
        // The row shows the device-zone time of the stored UTC instant.
        val local = java.time.Instant.parse("2026-11-04T18:30:00Z").atZone(java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))
        onNode(hasTestTag("save-updated:row-a") and hasText(local), useUnmergedTree = true).assertExists()
        onNodeWithTag("save-delete:row-a").assertExists()
        onNodeWithTag("btn:back").assertExists()
    }

    @Test
    fun russianRowsUseRussianWords() = runAt(TestScreen.EMULATOR, locale = "ru") {
        setContent { SavedGamesScreen(rows, onOpen = {}, onDelete = {}, onBack = {}) }
        waitUntilAtLeastOneExists(hasTestTag("save-row:row-a"), 5_000)
        onNode(hasTestTag("save-damaged:row-b") and hasText("Повреждённое сохранение"), useUnmergedTree = true).assertExists()
        onNode(hasTestTag("save-phase:row-a") and hasText("Англия · Весна 1902 Ходы", substring = true), useUnmergedTree = true).assertExists()
        onAllNodes(hasContentDescription("Удалить")).assertCountEquals(2)
    }

    @Test
    fun emptyListAndBackAndDeleteCallbacks() = runAt(TestScreen.EMULATOR) {
        var opened = ""
        var deleted = ""
        var back = 0
        setContent { SavedGamesScreen(emptyList(), onOpen = { opened = it }, onDelete = { deleted = it }, onBack = { back++ }) }
        onNodeWithTag("saved-games-empty").assertExists()
        onNodeWithTag("btn:back").performClick()
        assertEquals(1, back)
        setContent { SavedGamesScreen(rows, onOpen = { opened = it }, onDelete = { deleted = it }, onBack = { back++ }) }
        onNodeWithTag("save-row:row-a").performClick()
        onNodeWithTag("save-delete:row-b").performClick()
        assertEquals("row-a", opened)
        assertEquals("row-b", deleted)
    }
}
