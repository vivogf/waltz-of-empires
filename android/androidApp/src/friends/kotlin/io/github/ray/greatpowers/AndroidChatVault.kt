package io.github.ray.greatpowers

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Files live under noBackupFilesDir. The AES key never leaves Android Keystore. */
internal class AndroidChatVault(noBackupFilesDir: File, private val keyAlias: String = KEY_ALIAS) : ChatVault {
    private val folder = File(noBackupFilesDir, "chat")

    override fun read(scope: ChatVaultScope): ByteArray? = synchronized(AndroidChatVault::class.java) {
        val binding = scope.binding()
        val file = File(folder, chatVaultName(binding))
        if (!exists(file)) return@synchronized null
        val sealed = AtomicFile(file).openRead().use { stream ->
            val max = MAX_CHAT_VAULT_BYTES + HEADER_SIZE + TAG_BYTES
            val buffer = ByteArray(max + 1)
            var used = 0
            while (used < buffer.size) {
                val count = stream.read(buffer, used, buffer.size - used)
                if (count < 0) break
                used += count
            }
            if (used !in (HEADER_SIZE + TAG_BYTES + 1)..max || buffer[0] != FORMAT) {
                throw IOException("invalid protected chat state")
            }
            buffer.copyOf(used)
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val key = keyStore().getKey(keyAlias, null) as? SecretKey ?: throw IOException("chat vault key is missing")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BYTES * 8, sealed, 1, IV_BYTES))
        cipher.updateAAD(binding)
        cipher.doFinal(sealed, HEADER_SIZE, sealed.size - HEADER_SIZE)
    }

    override fun write(scope: ChatVaultScope, opaqueState: ByteArray) = synchronized(AndroidChatVault::class.java) {
        require(opaqueState.size in 1..MAX_CHAT_VAULT_BYTES)
        val binding = scope.binding()
        val target = File(folder, chatVaultName(binding))
        folder.mkdirs()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keyForWrite(target))
        val iv = cipher.iv
        check(iv.size == IV_BYTES)
        cipher.updateAAD(binding)
        val sealed = cipher.doFinal(opaqueState)
        val file = AtomicFile(target)
        val stream = file.startWrite()
        try {
            stream.write(FORMAT.toInt())
            stream.write(iv)
            stream.write(sealed)
            file.finishWrite(stream)
        } catch (e: IOException) {
            file.failWrite(stream)
            throw e
        }
        if (!file.readFully().contentEquals(byteArrayOf(FORMAT) + iv + sealed)) {
            throw IOException("could not save protected chat state")
        }
    }

    private fun keyForWrite(file: File): SecretKey {
        val existing = keyStore().getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing
        if (exists(file) || folder.listFiles().orEmpty().any { it.name.endsWith(".vault") }) {
            throw IOException("chat vault key is missing")
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    private fun exists(file: File): Boolean =
        file.exists() || File(file.path + ".bak").exists() || File(file.path + ".new").exists()

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }

    private companion object {
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val KEY_ALIAS = "waltz-chat-vault-v1"
        const val FORMAT: Byte = 1
        const val IV_BYTES = 12
        const val TAG_BYTES = 16
        const val HEADER_SIZE = 1 + IV_BYTES
    }
}
