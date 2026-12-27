package io.github.ray.greatpowers.desktop

import io.github.ray.greatpowers.ChatVault
import io.github.ray.greatpowers.ChatVaultScope
import io.github.ray.greatpowers.MAX_CHAT_VAULT_BYTES
import io.github.ray.greatpowers.binding
import io.github.ray.greatpowers.chatVaultName
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.security.MessageDigest

/** Native storage authenticates a record that includes its room binding. */
internal class DesktopChatVault(private val folder: Path, private val secrets: DesktopSecrets) : ChatVault {
    override fun read(scope: ChatVaultScope): ByteArray? {
        val binding = scope.binding()
        val file = folder.resolve(chatVaultName(binding))
        val stored = try {
            Files.newInputStream(file, NOFOLLOW_LINKS).use { it.readNBytes(secrets.maxStoredBytes + 1) }
        } catch (_: NoSuchFileException) {
            return null
        }
        val bound = secrets.unprotect(stored)
        try {
            if (bound.size !in (binding.size + 1)..(binding.size + MAX_CHAT_VAULT_BYTES) ||
                !MessageDigest.isEqual(binding, bound.copyOf(binding.size))) {
                throw IOException("invalid protected chat state")
            }
            return bound.copyOfRange(binding.size, bound.size)
        } finally {
            bound.fill(0)
        }
    }

    override fun write(scope: ChatVaultScope, opaqueState: ByteArray) {
        require(opaqueState.size in 1..MAX_CHAT_VAULT_BYTES)
        val binding = scope.binding()
        val bound = binding + opaqueState
        try {
            atomicWrite(folder.resolve(chatVaultName(binding)), secrets.protect(bound))
        } finally {
            bound.fill(0)
        }
    }
}
