package io.github.ray.greatpowers.desktop

import io.github.ray.greatpowers.FriendsFiles
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.PosixFilePermissions

/** Native protection is mandatory when provided. POSIX developer runs use an owner-only folder. */
internal class DesktopFriendsFiles(private val secrets: DesktopSecrets?) : FriendsFiles {
    constructor(engine: File, windows: Boolean) : this(if (windows) WindowsSecrets(engine) else null)

    private val maxStoredBytes = secrets?.maxStoredBytes ?: DesktopSecrets.MAX_PLAINTEXT_BYTES

    override fun read(file: File): String? {
        val payload = try {
            Files.newInputStream(file.toPath(), NOFOLLOW_LINKS).use { it.readNBytes(maxStoredBytes + 1) }
        } catch (_: NoSuchFileException) {
            return null
        }
        try {
            val plain = secrets?.unprotect(payload) ?: payload
            try {
                if (plain.size > DesktopSecrets.MAX_PLAINTEXT_BYTES) throw IOException("Friends data is too large")
                return plain.decodeToString(throwOnInvalidSequence = true)
            } finally {
                plain.fill(0)
            }
        } finally {
            payload.fill(0)
        }
    }

    override fun write(file: File, value: String) {
        val plain = value.encodeToByteArray()
        try {
            if (plain.size > DesktopSecrets.MAX_PLAINTEXT_BYTES) throw IOException("Friends data is too large")
            val stored = if (secrets != null) {
                secrets.protect(plain)
            } else {
                val permissions = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))
                val folder = file.toPath().parent
                Files.createDirectories(folder, permissions)
                if (Files.getPosixFilePermissions(folder, NOFOLLOW_LINKS) != permissions.value()) {
                    throw IOException("Friends folder must be private")
                }
                plain
            }
            try {
                atomicWrite(file.toPath(), stored)
            } catch (e: Exception) {
                throw IOException("cannot store Friends data", e)
            }
        } finally {
            plain.fill(0)
        }
    }

    override fun delete(file: File) {
        Files.deleteIfExists(file.toPath())
    }

}
