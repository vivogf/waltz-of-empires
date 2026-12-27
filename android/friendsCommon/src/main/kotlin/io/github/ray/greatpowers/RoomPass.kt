package io.github.ray.greatpowers

import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.io.encoding.Base64

/**
 * The invitation has two independent parts. Only the lookup code goes to the
 * server. The random part authenticates the pair key exchange among invitees.
 * Pair encryption and signatures remain independent, even for a group send.
 */
internal class RoomPass private constructor(private val key: ByteArray) {
    fun invitation(code: String): String {
        require(FRIENDS_CODE.matches(code))
        return code + "." + encoding.encode(key)
    }

    private fun tag(context: ChatCipherContext, seat: Int, publicKey: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        mac.update("Waltz invitation v1\u0000${context.serverUrl}\u0000${context.roomId}\u0000$seat\u0000".encodeToByteArray())
        return mac.doFinal(publicKey)
    }

    fun publish(context: ChatCipherContext, publicKey: ByteArray): ByteArray =
        publicKey + tag(context, context.ownSeat, publicKey)

    fun authenticate(context: ChatCipherContext, signed: ByteArray): ByteArray {
        require(signed.size > 32)
        val publicKey = signed.copyOf(signed.size - 32)
        val actual = signed.copyOfRange(publicKey.size, signed.size)
        require(MessageDigest.isEqual(tag(context, 1 - context.ownSeat, publicKey), actual))
        return publicKey
    }

    companion object {
        private val encoding = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
        fun valid(text: String): Boolean = text.length == 22 && runCatching {
            val bytes = encoding.decode(text)
            bytes.size == 16 && encoding.encode(bytes) == text
        }.getOrDefault(false)

        @Synchronized
        fun load(vault: ChatVault, transport: ChatTransport, server: String, id: String, create: Boolean): RoomPass? {
            val scope = ChatVaultScope(server, "invite_$id", transport.fingerprint())
            val saved = vault.read(scope)
            if (saved != null) {
                if (saved.size != 16) throw IOException("Invalid invitation state")
                return RoomPass(saved)
            }
            if (!create) return null
            val key = ByteArray(16).apply { SecureRandom().nextBytes(this) }
            vault.write(scope, key)
            return RoomPass(key)
        }

        @Synchronized
        fun save(vault: ChatVault, transport: ChatTransport, server: String, id: String, text: String) {
            require(valid(text))
            val key = encoding.decode(text)
            val scope = ChatVaultScope(server, "invite_$id", transport.fingerprint())
            val previous = vault.read(scope)
            if (previous == null) vault.write(scope, key)
            else if (!MessageDigest.isEqual(key, previous)) throw IOException("Different invitation")
        }
    }
}
