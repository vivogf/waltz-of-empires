package io.github.ray.greatpowers.desktop

import java.io.File
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Runs the native DPAPI integration with data on pipes and only the operation in argv. */
internal class WindowsSecrets(private val engine: File) : DesktopSecrets {
    override val maxStoredBytes = MAX_BYTES

    override fun protect(value: ByteArray): ByteArray = transform("--protect", value)
    override fun unprotect(value: ByteArray): ByteArray = transform("--unprotect", value)

    private fun transform(command: String, payload: ByteArray): ByteArray {
        if (payload.isEmpty() || payload.size > MAX_BYTES) throw IOException("invalid Friends data")
        val process = ProcessBuilder(engine.absolutePath, command)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        CompletableFuture.delayedExecutor(10, TimeUnit.SECONDS).execute {
            if (process.isAlive) process.destroyForcibly()
        }
        try {
            process.outputStream.use { it.write(payload) }
            val result = process.inputStream.use { it.readNBytes(MAX_BYTES + 1) }
            if (result.isEmpty() || result.size > MAX_BYTES || process.waitFor() != 0) {
                result.fill(0)
                throw IOException("Windows credential storage failed")
            }
            return result
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }

    companion object {
        const val MAX_BYTES = DesktopSecrets.MAX_PLAINTEXT_BYTES
    }
}
