package io.github.ray.greatpowers.desktop

import io.github.ray.greatpowers.ChatVaultScope
import io.github.ray.greatpowers.binding
import io.github.ray.greatpowers.chatVaultName
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.io.path.exists
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import org.junit.Assume.assumeTrue

class MacSecretsTest {
    @Test
    fun protectionFailureDoesNotWriteOrFallBackToPlaintext() {
        val unavailable = object : DesktopSecrets {
            override val maxStoredBytes = DesktopSecrets.MAX_PLAINTEXT_BYTES

            override fun protect(value: ByteArray): ByteArray = throw IOException("unavailable")
            override fun unprotect(value: ByteArray): ByteArray = throw IOException("unavailable")
        }
        withDirectory { folder ->
            val file = folder.resolve("friends-token").toFile()
            val records = DesktopFriendsFiles(unavailable)
            assertNull(records.read(file))
            assertFailsWith<IOException> { records.write(file, "synthetic account token") }
            assertFalse(file.exists())
            val original = "synthetic previous record"
            file.writeText(original)
            assertFailsWith<IOException> { records.read(file) }
            assertFailsWith<IOException> { records.write(file, "synthetic replacement") }
            assertEquals(original, file.readText())

            val chat = DesktopChatVault(folder, unavailable)
            val state = "synthetic private chat state".encodeToByteArray()
            assertFailsWith<IOException> { chat.write(scope, state) }
            assertFalse(folder.resolve(chatVaultName(scope.binding())).exists())
        }
    }

    @Test
    fun invalidHelperDoesNotStartAProcess() {
        assertFailsWith<IOException> { MacSecrets(Path.of("relative-helper")) }
        withDirectory { folder ->
            assertFailsWith<IOException> { MacSecrets(folder.resolve("missing")) }
        }
    }

    @Test
    fun nativePipeProtectsLobbyAndChatAcrossProcessesAndRejectsTampering() {
        // This executable uses a synthetic fixture key. Never substitute the production helper.
        val fixture = System.getenv("WALTZ_TEST_MAC_SECRETS_FIXTURE")
        assumeTrue("Build MacSecretsFixture.swift and set WALTZ_TEST_MAC_SECRETS_FIXTURE", fixture != null)
        val executable = Path.of(checkNotNull(fixture))
        withDirectory { folder ->
            val file = folder.resolve("friends-token")
            val token = "синтетический тестовый ключ"
            DesktopFriendsFiles(MacSecrets(executable)).write(file.toFile(), token)
            val original = file.readBytes()
            assertFalse(original.contentEquals(token.encodeToByteArray()))
            assertEquals(token, DesktopFriendsFiles(MacSecrets(executable)).read(file.toFile()))
            DesktopFriendsFiles(MacSecrets(executable)).write(file.toFile(), token)
            assertFalse(file.readBytes().contentEquals(original))
            file.writeBytes(original.also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() })
            assertFailsWith<IOException> { DesktopFriendsFiles(MacSecrets(executable)).read(file.toFile()) }

            val state = "synthetic chat vault state".encodeToByteArray()
            DesktopChatVault(folder, MacSecrets(executable)).write(scope, state)
            val vault = DesktopChatVault(folder, MacSecrets(executable))
            assertContentEquals(state, vault.read(scope))
            val otherRoom = scope.copy(roomId = "other-room")
            Files.copy(folder.resolve(chatVaultName(scope.binding())), folder.resolve(chatVaultName(otherRoom.binding())))
            assertFailsWith<IOException> { vault.read(otherRoom) }
        }
    }

    private fun withDirectory(test: (Path) -> Unit) {
        val folder = createTempDirectory("waltz-mac-secrets-test-")
        try {
            test(folder)
        } finally {
            folder.toFile().deleteRecursively()
        }
    }

    private val scope = ChatVaultScope("https://waltz.invalid", "test-room", "0".repeat(64))
}
