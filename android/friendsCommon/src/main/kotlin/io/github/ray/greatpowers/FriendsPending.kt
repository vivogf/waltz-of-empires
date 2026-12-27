package io.github.ray.greatpowers

import io.github.ray.greatpowers.shared.engine.CoreJson
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString

internal class EarlierOrdersPending(val saved: Submission) : IOException("earlier orders are pending")

/** One unconfirmed turn per server, game and seat. Only explicit Retry may send it again. */
internal class FriendsPending(
    private val directory: File,
    private val suffix: String,
    private val files: FriendsFiles = PendingOrderFiles,
) {
    private fun file(roomId: String, human: String): File {
        require(roomId.isNotEmpty() && human.isNotEmpty())
        val key = listOf(suffix, roomId, human).joinToString("\u0000")
        val digest = MessageDigest.getInstance("SHA-256").digest(key.encodeToByteArray())
        return File(directory, digest.joinToString("", prefix = "friends-pending-") { "%02x".format(it) })
    }

    private fun read(path: File): Submission? {
        val text = files.read(path) ?: return null
        return try {
            CoreJson.decodeFromString<Submission>(text)
        } catch (_: SerializationException) {
            null
        }
    }

    // Different activities may overlap while finishing the previous HTTP call.
    fun save(roomId: String, human: String, submission: Submission) = synchronized(FriendsPending::class.java) {
        require(submission.step > 0)
        val path = file(roomId, human)
        val previous = read(path)
        if (previous != null && previous.step > submission.step) throw IOException("another turn is pending")
        if (previous != null && previous.step == submission.step) {
            if (previous.orders != submission.orders) throw EarlierOrdersPending(previous)
            return@synchronized
        }
        files.write(path, CoreJson.encodeToString(submission))
    }

    fun load(roomId: String, human: String, step: Int): Submission? = synchronized(FriendsPending::class.java) {
        require(step > 0)
        val path = file(roomId, human)
        val saved = read(path) ?: return@synchronized null
        if (saved.step < step) files.delete(path)
        saved.takeIf { it.step == step }
    }

    // A delayed rejection of an earlier attempt must leave a corrected turn intact.
    fun clearRejected(roomId: String, human: String, rejected: Submission) = synchronized(FriendsPending::class.java) {
        val path = file(roomId, human)
        val saved = read(path) ?: return@synchronized
        if (saved.step == rejected.step && saved.orders == rejected.orders) files.delete(path)
    }

    fun clear(roomId: String, human: String, step: Int) = synchronized(FriendsPending::class.java) {
        val path = file(roomId, human)
        val saved = read(path) ?: return@synchronized
        if (saved.step <= step) files.delete(path)
    }
}

/** Android's same-directory rename keeps commits atomic on API 24 and 25. */
internal object PendingOrderFiles : FriendsFiles {
    override fun read(file: File): String? = file.takeIf(File::isFile)?.readText()

    override fun write(file: File, value: String) {
        val temp = File.createTempFile("friends-order-", ".tmp", file.parentFile)
        try {
            FileOutputStream(temp).use { stream ->
                stream.write(value.encodeToByteArray())
                stream.fd.sync()
            }
            if (!temp.renameTo(file)) throw IOException("cannot persist pending turn")
        } finally {
            temp.delete()
        }
    }

    override fun delete(file: File) {
        file.delete()
    }
}
