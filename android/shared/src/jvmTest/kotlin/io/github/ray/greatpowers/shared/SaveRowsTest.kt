package io.github.ray.greatpowers.shared

import io.github.ray.greatpowers.shared.data.SaveFileRef
import io.github.ray.greatpowers.shared.data.SaveIndexEntry
import io.github.ray.greatpowers.shared.data.buildSaveRows
import io.github.ray.greatpowers.shared.data.encodeSaveIndex
import io.github.ray.greatpowers.shared.data.formatSaveTime
import io.github.ray.greatpowers.shared.data.englishPhaseLabel
import io.github.ray.greatpowers.shared.data.parseSaveJson
import io.github.ray.greatpowers.shared.model.PhaseDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The pure saved-games list logic: index entries merged with the files in the directory. */
class SaveRowsTest {
    private val save = """
        {"version":1,"variant":"classical","seed":1,"human":"England","botLevels":{},
         "phase":{"year":1901,"season":"Spring","type":"Movement"},"units":{},"supplyCenters":{},
         "dislodgeds":{},"dislodgers":{},"bounces":{},"control":{},"pendingOrders":{},
         "history":[],"winner":"","finished":false,"draw":false}
    """.trimIndent()

    private fun entry(id: String, updatedAt: String = "2026-11-04T18:30:00Z") =
        SaveIndexEntry(saveId = id, variant = "classical", human = "England", phase = PhaseDto(1901, "Spring", "Movement"), phaseLabel = "Spring 1901 Movement", updatedAt = updatedAt)

    @Test
    fun indexEntryWithFileIsValidRow() {
        val rows = buildSaveRows(encodeSaveIndex(listOf(entry("a"))), listOf(SaveFileRef("a", save)))
        assertEquals(listOf("a"), rows.map { it.entry.saveId })
        assertFalse(rows[0].damaged)
    }

    @Test
    fun missingFileAndCorruptFileAreDamaged() {
        val rows = buildSaveRows(
            encodeSaveIndex(listOf(entry("a"), entry("b"))),
            listOf(SaveFileRef("a", "{truncated")),
        )
        assertEquals(listOf("a", "b"), rows.map { it.entry.saveId })
        assertTrue(rows.first { it.entry.saveId == "a" }.damaged)
        assertTrue(rows.first { it.entry.saveId == "b" }.damaged)
    }

    @Test
    fun fileWithoutIndexEntryIsStillListed() {
        val rows = buildSaveRows(encodeSaveIndex(listOf(entry("a"))), listOf(SaveFileRef("a", save), SaveFileRef("orphan", save)))
        assertEquals(setOf("a", "orphan"), rows.map { it.entry.saveId }.toSet())
        val orphan = rows.first { it.entry.saveId == "orphan" }
        assertFalse(orphan.damaged)
        assertEquals("England", orphan.entry.human)
        assertEquals("Spring 1901 Movement", orphan.entry.phaseLabel)
    }

    @Test
    fun corruptFileWithoutIndexEntryIsDamaged() {
        val rows = buildSaveRows(null, listOf(SaveFileRef("x", "{")))
        assertTrue(rows.single().damaged)
    }

    @Test
    fun rowsSortMostRecentFirst() {
        val rows = buildSaveRows(
            encodeSaveIndex(listOf(entry("old", "2026-11-04T08:00:00Z"), entry("new", "2026-11-04T18:30:00Z"))),
            listOf(SaveFileRef("old", save), SaveFileRef("new", save)),
        )
        assertEquals(listOf("new", "old"), rows.map { it.entry.saveId })
    }

    @Test
    fun damagedIndexIsIgnoredButFilesRemain() {
        val rows = buildSaveRows("{not an index", listOf(SaveFileRef("a", save)))
        assertFalse(rows.single().damaged)
        assertEquals("a", rows.single().entry.saveId)
    }

    @Test
    fun parseSaveJsonRejectsGarbageAndAcceptsFutureVersion() {
        assertNull(parseSaveJson("{"))
        val future = save.replace("\"version\":1", "\"version\":999").replace("\"seed\":1,", "\"seed\":1,\"futureField\":true,")
        assertEquals(999, parseSaveJson(future)?.version)
    }

    @Test
    fun phaseLabelAndTimeFormat() {
        assertEquals("Spring 1901 Movement", englishPhaseLabel(PhaseDto(1901, "Spring", "Movement")))
        assertEquals("04.11.2026 18:30", formatSaveTime("2026-11-04T18:30:59Z", "UTC"))
        assertEquals("weird", formatSaveTime("weird"))
    }

    // VAL-SAVE-013: a row shows the save time in the device zone.
    @Test
    fun saveTimeIsShownInTheDeviceZone() {
        assertEquals("04.11.2026 21:30", formatSaveTime("2026-11-04T18:30:59Z", "Europe/Moscow"))
        // Crosses midnight and the year; a quarter-hour zone keeps its minutes.
        assertEquals("01.01.2027 05:44", formatSaveTime("2026-12-31T23:59:00Z", "Asia/Kathmandu"))
        assertEquals("04.11.2026 10:30", formatSaveTime("2026-11-04T18:30:00.123Z", "America/Los_Angeles"))
        val saved = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Tokyo"))
            assertEquals("05.11.2026 03:30", formatSaveTime("2026-11-04T18:30:00Z"))
        } finally {
            java.util.TimeZone.setDefault(saved)
        }
    }
}
