package io.github.ray.greatpowers.desktop

internal interface DesktopSecrets {
    val maxStoredBytes: Int

    fun protect(value: ByteArray): ByteArray

    fun unprotect(value: ByteArray): ByteArray

    companion object {
        const val MAX_PLAINTEXT_BYTES = 1 shl 20
    }
}
