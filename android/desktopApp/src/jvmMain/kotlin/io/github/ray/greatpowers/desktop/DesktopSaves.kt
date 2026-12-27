package io.github.ray.greatpowers.desktop

import io.github.ray.greatpowers.shared.data.SaveException
import io.github.ray.greatpowers.shared.data.SaveFileRef
import io.github.ray.greatpowers.shared.data.SaveStore
import io.github.ray.greatpowers.shared.data.SavedGame
import io.github.ray.greatpowers.shared.data.buildSaveRows
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.WRITE
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Save metadata comes from the save and its file time. */
internal class DesktopSaves(private val directory: Path) : SaveStore {
    private val lock = Mutex()

    override fun newSaveId(): String = UUID.randomUUID().toString()

    override suspend fun write(saveId: String, saveJson: String): Unit = withContext(Dispatchers.IO) {
        lock.withLock {
            atomicWrite(path(saveId), saveJson.toByteArray(Charsets.UTF_8))
        }
    }

    override suspend fun read(saveId: String): String = withContext(Dispatchers.IO) {
        lock.withLock {
            val file = path(saveId)
            if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) throw SaveException("save: cannot read $saveId")
            Files.readString(file, Charsets.UTF_8)
        }
    }

    override suspend fun list(): List<SavedGame> = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!Files.isDirectory(directory)) return@withLock emptyList()
            val updated = mutableMapOf<String, Instant>()
            val files = Files.newDirectoryStream(directory, "*.json").use { stream ->
                stream.mapNotNull { file ->
                    val id = file.fileName.toString().removeSuffix(".json")
                    if (id.equals("index", ignoreCase = true) || !validId.matches(id) || !Files.isRegularFile(file, NOFOLLOW_LINKS)) {
                        return@mapNotNull null
                    }
                    runCatching { Files.getLastModifiedTime(file).toInstant() }.getOrNull()?.let { updated[id] = it }
                    SaveFileRef(id, runCatching { Files.readString(file, Charsets.UTF_8) }.getOrNull())
                }
            }
            buildSaveRows(null, files)
                .sortedWith(compareByDescending<SavedGame> { updated[it.entry.saveId] }.thenBy { it.entry.saveId })
                .map { row ->
                    val time = updated[row.entry.saveId]?.truncatedTo(ChronoUnit.SECONDS)?.toString().orEmpty()
                    row.copy(entry = row.entry.copy(updatedAt = time))
                }
        }
    }

    override suspend fun delete(saveId: String): Unit = withContext(Dispatchers.IO) {
        lock.withLock { Files.deleteIfExists(path(saveId)) }
    }

    private fun path(id: String): Path {
        if (!validId.matches(id)) throw SaveException("save: invalid file name")
        return directory.resolve("$id.json")
    }

    private companion object {
        val validId = Regex("[a-zA-Z0-9_-]{1,128}")
    }
}

/** A failed write leaves the last complete file in place. */
internal fun atomicWrite(target: Path, bytes: ByteArray) {
    Files.createDirectories(target.parent)
    val next = Files.createTempFile(target.parent, ".waltz-", ".tmp")
    try {
        FileChannel.open(next, WRITE).use { channel ->
            val data = ByteBuffer.wrap(bytes)
            while (data.hasRemaining()) channel.write(data)
            channel.force(true)
        }
        Files.move(next, target, ATOMIC_MOVE, REPLACE_EXISTING)
    } catch (e: IOException) {
        throw SaveException("save: could not replace " + target.fileName).apply { initCause(e) }
    } finally {
        runCatching { Files.deleteIfExists(next) }
    }
}
