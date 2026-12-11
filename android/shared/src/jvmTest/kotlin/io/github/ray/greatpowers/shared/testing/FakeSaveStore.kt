package io.github.ray.greatpowers.shared.testing

import io.github.ray.greatpowers.shared.data.SaveFileRef
import io.github.ray.greatpowers.shared.data.SaveIndexEntry
import io.github.ray.greatpowers.shared.data.SaveStore
import io.github.ray.greatpowers.shared.data.SavedGame
import io.github.ray.greatpowers.shared.data.buildSaveRows
import io.github.ray.greatpowers.shared.data.encodeSaveIndex
import io.github.ray.greatpowers.shared.data.saveIndexEntry

/**
 * In-memory [SaveStore] over the same merge logic as the file store: `files` are the save
 * files, `indexJson` the raw index. `tick` feeds strictly growing updated-time stamps.
 */
class FakeSaveStore : SaveStore {
    val files = mutableMapOf<String, String>()

    /** Every write(id) in order. */
    val writes = mutableListOf<String>()
    val deleted = mutableListOf<String>()
    private val entries = mutableMapOf<String, SaveIndexEntry>()
    private var tick = 0

    /** When non-null, `read` and `write` fail with this message (disk error simulation). */
    var failWith: String? = null

    override fun newSaveId(): String = "s${tick + 1}"

    override suspend fun write(saveId: String, saveJson: String) {
        failWith?.let { throw io.github.ray.greatpowers.shared.data.SaveException(it) }
        files[saveId] = saveJson
        entries[saveId] = saveIndexEntry(saveId, saveJson, iso(++tick))
        writes += saveId
    }

    override suspend fun read(saveId: String): String {
        failWith?.let { throw io.github.ray.greatpowers.shared.data.SaveException(it) }
        return files[saveId] ?: throw io.github.ray.greatpowers.shared.data.SaveException("save: cannot read $saveId: no file")
    }

    override suspend fun list(): List<SavedGame> =
        buildSaveRows(
            encodeSaveIndex(entries.values.sortedBy { it.saveId }),
            files.map { (id, content) -> SaveFileRef(id, content) },
        )

    override suspend fun delete(saveId: String) {
        files.remove(saveId)
        entries.remove(saveId)
        deleted += saveId
    }

    /** Adds an index entry without touching the file map (pushed-file simulation). */
    fun addIndexEntry(entry: SaveIndexEntry) {
        entries[entry.saveId] = entry
    }

    private fun iso(t: Int): String = "2026-11-04T%02d:%02d:00Z".format(18 + t / 60, t % 60)
}
