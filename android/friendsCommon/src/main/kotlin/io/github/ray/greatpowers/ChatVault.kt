package io.github.ray.greatpowers

internal data class ChatVaultScope(
    val serverUrl: String,
    val roomId: String,
    val ownFingerprint: String,
    val readReceiptSeat: Int? = null,
)

/** Stores the private identity, encrypted outbox and read receipts with no chat text. */
internal interface ChatVault {
    fun read(scope: ChatVaultScope): ByteArray?
    fun write(scope: ChatVaultScope, opaqueState: ByteArray)
}

internal const val MAX_CHAT_VAULT_BYTES = 64 * 1024

/** Binds restored state to this server, room and installation. */
internal fun ChatVaultScope.binding(): ByteArray {
    require(serverUrl.startsWith("https://") && '\u0000' !in serverUrl)
    require(roomId.matches(Regex("[A-Za-z0-9_-]{1,128}")))
    require(ownFingerprint.matches(Regex("[0-9a-f]{64}")))
    val fields = if (readReceiptSeat == null) {
        listOf("Waltz chat vault v1", serverUrl, roomId, ownFingerprint)
    } else {
        require(readReceiptSeat in 0..1)
        listOf("Waltz chat read receipts v1", serverUrl, roomId, ownFingerprint, readReceiptSeat.toString())
    }
    return java.security.MessageDigest.getInstance("SHA-256")
        .digest(fields.joinToString("\u0000").encodeToByteArray())
}

internal fun chatVaultName(binding: ByteArray): String =
    binding.joinToString("", prefix = "chat-", postfix = ".vault") { "%02x".format(it) }
