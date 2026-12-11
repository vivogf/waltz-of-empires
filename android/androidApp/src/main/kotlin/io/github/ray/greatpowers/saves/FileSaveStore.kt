package io.github.ray.greatpowers.saves

import io.github.ray.greatpowers.shared.data.SaveException
import io.github.ray.greatpowers.shared.data.SaveFileRef
import io.github.ray.greatpowers.shared.data.SaveIndexEntry
import io.github.ray.greatpowers.shared.data.SaveStore
import io.github.ray.greatpowers.shared.data.SavedGame
import io.github.ray.greatpowers.shared.data.buildSaveRows
import io.github.ray.greatpowers.shared.data.encodeSaveIndex
import io.github.ray.greatpowers.shared.data.parseSaveIndex
import io.github.ray.greatpowers.shared.data.saveIndexEntry
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Saved games under [dir] (architecture §9): `<saveId>.json` files plus `index.json`, all
 * written atomically — first `<name>.tmp` in the same directory, then one rename over the
 * target — so a killed process never leaves a truncated file, and a stale `.tmp` file is
 * ignored by every read. `saveId` is the file name; the core `gameId` never names a file, so
 * games from different app sessions cannot overwrite each other.
 */
class FileSaveStore(private val dir: File) : SaveStore {
    private val indexFile = File(dir, INDEX_NAME)

    /** Writes touch both the save file and the index; the mutex keeps them consistent. */
    private val mutex = Mutex()

    override fun newSaveId(): String = UUID.randomUUID().toString()

    override suspend fun write(saveId: String, saveJson: String): Unit = withContext(Dispatchers.IO) {
        mutex.withLock {
            dir.mkdirs()
            atomicWrite(File(dir, saveId + JSON_SUFFIX), saveJson)
            replaceIndex(saveId, saveIndexEntry(saveId, saveJson, nowIso()))
        }
    }

    override suspend fun read(saveId: String): String = withContext(Dispatchers.IO) {
        val file = File(dir, saveId + JSON_SUFFIX)
        if (!file.isFile) {
            throw SaveException("save: cannot read $saveId: no file")
        }
        file.readText()
    }

    override suspend fun list(): List<SavedGame> = withContext(Dispatchers.IO) {
        // Only files ending in .json: a stale <saveId>.json.tmp is ignored everywhere.
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(JSON_SUFFIX) && f.name != INDEX_NAME }
            .orEmpty()
            .map { SaveFileRef(it.name.removeSuffix(JSON_SUFFIX), runCatching { it.readText() }.getOrNull()) }
        buildSaveRows(runCatching { indexFile.takeIf(File::isFile)?.readText() }.getOrNull(), files)
    }

    override suspend fun delete(saveId: String): Unit = withContext(Dispatchers.IO) {
        mutex.withLock {
            File(dir, saveId + JSON_SUFFIX).delete()
            File(dir, saveId + JSON_SUFFIX + TMP_SUFFIX).delete()
            replaceIndex(saveId, null)
        }
    }

    /** Replaces (or removes, with [entry] null) the index entry of [saveId] and rewrites index.json. */
    private fun replaceIndex(saveId: String, entry: SaveIndexEntry?) {
        val current = runCatching { parseSaveIndex(indexFile.takeIf(File::isFile)?.readText()) }.getOrDefault(emptyList())
        val merged = (current.filter { it.saveId != saveId } + listOfNotNull(entry)).sortedBy { it.saveId }
        atomicWrite(indexFile, encodeSaveIndex(merged))
    }

    /** Writes via a temp file in the same directory and one rename, so readers never see a torn file. */
    private fun atomicWrite(target: File, content: String) {
        val tmp = File(dir, target.name + TMP_SUFFIX)
        tmp.writeText(content)
        if (!tmp.renameTo(target)) {
            tmp.delete()
            throw SaveException("save: cannot write ${target.name}")
        }
    }

    private fun nowIso(): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date())

    companion object {
        const val INDEX_NAME = "index.json"
        const val JSON_SUFFIX = ".json"
        const val TMP_SUFFIX = ".tmp"
    }
}
