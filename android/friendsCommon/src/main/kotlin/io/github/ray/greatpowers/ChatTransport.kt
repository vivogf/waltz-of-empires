package io.github.ray.greatpowers

import kotlinx.serialization.Serializable

@Serializable
internal class ChatPage(
    val room: String,
    val seat: Int,
    val keys: List<String>,
    val messages: List<ChatEnvelope>,
    val more: Boolean,
)

@Serializable
internal data class ChatEnvelope(val seq: Long, val seat: Int, val id: String, val body: String)

@Serializable
internal data class ChatOutgoing(val id: String, val body: String)

internal interface ChatTransport {
    fun fingerprint(): String
    fun getChat(roomId: String, after: Long): ChatPage
    fun publishKey(roomId: String, key: String)
    fun postChat(roomId: String, packet: ChatOutgoing): Long
}

internal data class ChatTarget(
    val context: ChatCipherContext,
    val transport: ChatTransport,
)

internal data class ChatDependencies(val cipher: ChatCipher, val vault: ChatVault)
