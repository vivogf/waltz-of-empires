package io.github.ray.greatpowers

internal data class ChatCipherContext(
    val serverUrl: String,
    val roomId: String,
    val ownSeat: Int,
)

/** The UI and transport handle these packets as opaque bytes. */
internal interface ChatCipher {
    fun createIdentity(): ByteArray
    fun publicKey(identity: ByteArray): ByteArray

    /** Keys are ordered by seat. The implementation validates the context and both keys. */
    fun session(context: ChatCipherContext, identity: ByteArray, keys: List<ByteArray>): ChatCipherSession
}

internal interface ChatCipherSession {
    /** Twelve ASCII digits shared by the two players. */
    val verificationCode: String

    fun seal(id: String, plaintext: ByteArray): ByteArray

    /** Authenticates the claimed sender, request ID and room before returning text. */
    fun open(senderSeat: Int, id: String, packet: ByteArray): ByteArray
}
