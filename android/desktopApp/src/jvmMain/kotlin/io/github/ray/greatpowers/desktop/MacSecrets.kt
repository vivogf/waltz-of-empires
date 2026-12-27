package io.github.ray.greatpowers.desktop

import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Processes protected records locally without passing payloads in arguments. */
internal class MacSecrets(private val executable: Path) : DesktopSecrets {
    override val maxStoredBytes = DesktopSecrets.MAX_PLAINTEXT_BYTES + OVERHEAD

    init {
        if (!executable.isAbsolute || !Files.isRegularFile(executable, NOFOLLOW_LINKS) ||
            !Files.isExecutable(executable)) {
            throw IOException("invalid macOS credential helper")
        }
    }

    override fun protect(value: ByteArray): ByteArray {
        if (value.size !in 1..DesktopSecrets.MAX_PLAINTEXT_BYTES) {
            throw IOException("invalid Friends data")
        }
        val result = transform("--protect", value, value.size + OVERHEAD)
        if (!hasHeader(result)) {
            result.fill(0)
            throw IOException("invalid macOS protected record")
        }
        return result
    }

    override fun unprotect(value: ByteArray): ByteArray {
        if (value.size !in (OVERHEAD + 1)..maxStoredBytes || !hasHeader(value)) {
            throw IOException("invalid macOS protected record")
        }
        return transform("--unprotect", value, value.size - OVERHEAD)
    }

    private fun transform(operation: String, input: ByteArray, expectedSize: Int): ByteArray {
        val process = ProcessBuilder(executable.toString(), operation)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        CompletableFuture.delayedExecutor(20, TimeUnit.SECONDS).execute {
            if (process.isAlive) process.destroyForcibly()
        }
        try {
            process.outputStream.use { it.write(input) }
            val result = process.inputStream.use { it.readNBytes(expectedSize + 1) }
            val status = process.waitFor()
            if (status != 0 || result.size != expectedSize) {
                result.fill(0)
                throw IOException("macOS credential storage failed")
            }
            return result
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("macOS credential storage interrupted", e)
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }

    private companion object {
        // The native format is WMS v1 followed by the CryptoKit nonce, ciphertext and tag.
        val header = byteArrayOf(0x57, 0x4d, 0x53, 0x01)
        const val OVERHEAD = 4 + 12 + 16

        fun hasHeader(value: ByteArray): Boolean = header.indices.all { value[it] == header[it] }
    }
}
