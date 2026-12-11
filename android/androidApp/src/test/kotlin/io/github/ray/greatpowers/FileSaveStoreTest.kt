package io.github.ray.greatpowers

import io.github.ray.greatpowers.saves.FileSaveStore
import io.github.ray.greatpowers.shared.data.SaveException
import io.github.ray.greatpowers.shared.data.parseSaveIndex
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The file-backed save store on a real temp directory: atomic temp+rename writes, the index
 * matching the files, stale `.tmp` files ignored, damaged rows, and delete everywhere.
 */
class FileSaveStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val save = """
        {"version":1,"variant":"classical","seed":1,"human":"England","botLevels":{},
         "phase":{"year":1901,"season":"Spring","type":"Movement"},"units":{},"supplyCenters":{},
         "dislodgeds":{},"dislodgers":{},"bounces":{},"control":{},"pendingOrders":{},
         "history":[],"winner":"","finished":false,"draw":false}
    """.trimIndent()

    private fun store() = FileSaveStore(tmp.root)

    private fun push(name: String, content: String) {
        File(tmp.root, name).writeText(content)
    }

    @Test
    fun writeCreatesFileAndCompleteIndexEntry() = runBlocking {
        val s = store()
        s.write("abc", save)
        assertEquals(save, File(tmp.root, "abc.json").readText())
        assertFalse(File(tmp.root, "abc.json.tmp").exists())
        val index = parseSaveIndex(File(tmp.root, "index.json").readText()).single()
        assertEquals("abc", index.saveId)
        assertEquals("classical", index.variant)
        assertEquals("England", index.human)
        assertEquals("Spring 1901 Movement", index.phaseLabel)
        assertTrue(Regex("""^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$""").matches(index.updatedAt))
        assertEquals(1901, index.phase?.year)
    }

    @Test
    fun writeTwiceKeepsOneEntryWithTheNewPhase() = runBlocking {
        val s = store()
        s.write("abc", save)
        s.write("abc", save.replace("\"Movement\"", "\"Retreat\""))
        val index = parseSaveIndex(File(tmp.root, "index.json").readText())
        assertEquals(1, index.size)
        assertEquals("Retreat", index.single().phase?.type)
        assertTrue(File(tmp.root, "abc.json").readText().contains("Retreat"))
    }

    @Test
    fun staleTmpFileIsIgnoredAndTheGameStaysValid() = runBlocking {
        val s = store()
        s.write("abc", save)
        push("abc.json.tmp", "garbage from a killed process")
        val rows = s.list()
        assertEquals(1, rows.size)
        assertFalse(rows.single().damaged)
        assertEquals(save, s.read("abc"))
    }

    @Test
    fun corruptFileWithIndexEntryIsDamaged() = runBlocking {
        val s = store()
        s.write("good", save)
        push("00000000-0000-4000-8000-000000000999.json", "{truncated")
        // The same index merge a pushed entry would arrive through: write the entry by hand.
        push(
            "index.json",
            """{"saves":[{"saveId":"good","variant":"classical","human":"England","phaseLabel":"Spring 1901 Movement","updatedAt":"2026-11-04T18:30:00Z"},"""
                .plus("""{"saveId":"00000000-0000-4000-8000-000000000999","variant":"classical","human":"England","phaseLabel":"Spring 1901 Movement","updatedAt":"2026-11-04T18:31:00Z"}]}"""),
        )
        val rows = s.list()
        assertEquals(2, rows.size)
        assertTrue(rows.first { it.entry.saveId == "00000000-0000-4000-8000-000000000999" }.damaged)
        assertFalse(rows.first { it.entry.saveId == "good" }.damaged)
    }

    @Test
    fun missingFileWithIndexEntryIsDamaged() = runBlocking {
        val s = store()
        s.write("abc", save)
        File(tmp.root, "abc.json").delete()
        assertTrue(s.list().single().damaged)
    }

    @Test
    fun readMissingThrows() = runBlocking {
        try {
            store().read("nope")
            throw AssertionError("no exception")
        } catch (e: SaveException) {
            assertTrue(e.message!!.startsWith("save: cannot read nope"))
        }
    }

    @Test
    fun deleteRemovesFileAndEntryOnly() = runBlocking {
        val s = store()
        s.write("a", save)
        s.write("b", save)
        val before = File(tmp.root, "a.json").readText()
        s.delete("a")
        assertFalse(File(tmp.root, "a.json").exists())
        assertEquals(listOf("b"), parseSaveIndex(File(tmp.root, "index.json").readText()).map { it.saveId })
        assertEquals(before, File(tmp.root, "b.json").readText())
        assertFalse(File(tmp.root, "index.json.tmp").exists())
        assertTrue(s.list().single().entry.saveId == "b")
    }

    @Test
    fun indexFileItselfIsNeverListedAsAGame() = runBlocking {
        val s = store()
        s.write("a", save)
        assertTrue(s.list().map { it.entry.saveId } == listOf("a"))
    }
}
