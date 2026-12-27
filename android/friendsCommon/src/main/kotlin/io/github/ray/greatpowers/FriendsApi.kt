package io.github.ray.greatpowers

import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.OrderTreeDto
import io.github.ray.greatpowers.shared.model.ReplayDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.orders.OrderEntry
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
internal class Snapshot(
    val id: String,
    val status: String,
    val code: String,
    val expiresAt: Long,
    val step: Int,
    val deadline: Long,
    val ready: Boolean,
    val opponentReady: Boolean,
    val state: StateDto,
    val legal: OrderTreeDto,
    val last: ReplayDto?,
    val phaseMinutes: Int = 0,
    val people: List<String> = emptyList(),
    val confirmed: List<String> = emptyList(),
    val available: List<String> = emptyList(),
    val inviteCode: String = "",
    val table: TableState? = null,
) {
    val expanded: Boolean get() = phaseMinutes != 0
    val seat: Int get() = if (expanded) people.indexOf(state.human) else if (state.human == "France") 0 else 1

    // This value is local. A server response must never supply a retry.
    @Transient var retry: Submission? = null
        private set

    fun recover(pending: FriendsPending): Snapshot {
        if (editable) {
            val saved = pending.load(id, state.human, step)
            if (saved != null) {
                val entry = OrderEntry(legal)
                if (saved.orders.all(entry::isPath)) retry = saved
                else pending.clearRejected(id, state.human, saved)
            }
        } else if (ready || status == "finished") {
            pending.clear(id, state.human, step)
        }
        return this
    }

    val host get() = table?.let { it.host == state.human } ?: (seat == 0)
    val paused get() = !table?.paused.isNullOrEmpty()
    val delegated get() = table?.bots?.contains(state.human) == true
    val editable get() = !paused && canDraft
    val canDraft get() = status == "running" && !delegated && !ready && legal.tree.children.isNotEmpty()

    init {
        require(id.matches(Regex("[a-zA-Z0-9_-]+")) && id == state.gameId)
        require(status in setOf("waiting", "expired", "cancelled", "running", "finished"))
        if (status == "waiting") {
            require(code.matches(Regex("[A-Z2-7]{8}")) && expiresAt > 0 && step == 0)
        } else require(code.isEmpty())
        if (table != null) table.validate(this)
        if (expanded) {
            require(id.matches(Regex("[0-9a-f]{32}")) && phaseMinutes in FRIENDS_PHASES)
            require(state.variant.isNotEmpty() && state.human in people)
            require(people.distinct() == people && confirmed.distinct() == confirmed && confirmed.all { it in people })
            require(available.distinct() == available && available.none { it in people })
            require(inviteCode.isEmpty() || inviteCode.matches(FRIENDS_CODE))
        } else {
            require(state.variant == "classical" && state.human in setOf("France", "Germany"))
        }
        require(state.pendingOrders.keys.all { it == state.human })
        if (status == "running") require(legal.nation == state.human && legal.phase == state.phase)
    }
}

@Serializable internal class FriendsGames(
    val games: List<Snapshot>,
    val canCreate: Boolean? = null,
    val canChat: Boolean? = null,
    val canExpand: Boolean? = null,
    val canInvite: Boolean? = null,
    val canModerate: Boolean? = null,
    val chatRulesVersion: Int? = null,
    val chatRulesAccepted: Boolean? = null,
)
@Serializable private data class Create(
    val requestId: String,
    val variant: String? = null,
    val nation: String? = null,
    val phaseMinutes: Int? = null,
    val inviteOnly: Boolean? = null,
    val practiceGuest: String? = null,
)

@Serializable private class Join(val code: String, val nation: String? = null, val inviteOnly: Boolean? = null)
@Serializable internal class Submission(val step: Int, val orders: List<List<String>>)
internal class ApiFailure(
    val status: Int,
    val code: String? = null,
    val retryNotBeforeMillis: Long? = null,
) : IOException() {
    val rejected get() = status == 400 || status == 404 || status == 409 || status == 422
}

internal class PendingWriteFailure : IOException()
internal class InviteStorageFailure : IOException()
internal class PendingCreationMismatch(val options: RoomCreateOptions?) : IOException()

internal class FriendsApi(
    directory: File,
    private val server: FriendsServer,
    private val files: FriendsFiles,
    pendingFiles: FriendsFiles = PendingOrderFiles,
) : ChatTransport {
    val serverUrl get() = server.baseUrl
    val isPractice get() = server.isPractice
    private val pending = FriendsPending(directory, server.storageSuffix, pendingFiles)
    private val identity = File(directory, "friends-key" + server.storageSuffix)
    private val creation = File(directory, "friends-create" + server.storageSuffix)

    // Activity recreation can leave a cancelled HTTP request finishing on another IO thread.
    private fun durableValue(file: File, generate: () -> String): String = synchronized(FriendsApi::class.java) {
        files.read(file)?.let { return@synchronized it }
        val value = generate()
        files.write(file, value)
        value
    }

    private val token by lazy {
        durableValue(identity) {
            ByteArray(32).apply { SecureRandom().nextBytes(this) }.joinToString("") { "%02x".format(it) }
        }.also { check(it.matches(Regex("[a-f0-9]{64}"))) }
    }

    fun list(): List<Snapshot> = games().games
    fun games(): FriendsGames = request("/games")

    override fun fingerprint(): String {
        val raw = token.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        return MessageDigest.getInstance("SHA-256").digest(raw).joinToString("") { "%02x".format(it) }
    }
    fun open(id: String): Snapshot =
        request<Snapshot>("/games/$id").also { check(it.id == id) }.recover(pending)

    fun cancel(id: String): Snapshot =
        request<Snapshot>("/games/$id/cancel", "{}").also {
            check(it.id == id && it.status == "cancelled")
        }

    fun preview(code: String): JoinPreview = request("/preview", CoreJson.encodeToString(Join(code)))

    fun join(code: String, nation: String? = null, invited: Boolean = false): Snapshot =
        request<Snapshot>("/join", CoreJson.encodeToString(Join(code, nation, true.takeIf { invited }))).also {
            check(nation == null || it.state.human == nation)
        }.recover(pending)

    fun start(id: String): Snapshot =
        request<Snapshot>("/games/$id/start", "{}").also {
            check(it.id == id && it.expanded && it.host && it.status in setOf("running", "finished"))
        }.recover(pending)

    fun control(room: Snapshot, action: String, nation: String): Snapshot =
        request<Snapshot>("/games/${room.id}/control", CoreJson.encodeToString(TableAction(room.step, action, nation))).also {
            check(it.id == room.id && it.state.human == room.state.human && it.table != null)
        }.recover(pending)

    fun submit(id: String, submission: Submission, human: String): Snapshot {
        try {
            pending.save(id, human, submission)
        } catch (e: EarlierOrdersPending) {
            throw e
        } catch (_: IOException) {
            throw PendingWriteFailure()
        }
        val result = try {
            request<Snapshot>("/games/$id/orders", CoreJson.encodeToString(submission))
        } catch (e: ApiFailure) {
            if (e.rejected) pending.clearRejected(id, human, submission)
            throw e
        }
        check(result.id == id && result.state.human == human)
        check(result.step > submission.step || result.step == submission.step && result.ready)
        pending.clear(id, human, submission.step)
        return result
    }

    fun create(options: RoomCreateOptions? = null, practiceGuest: String? = null): Snapshot {
        require(options == null || options.variant in FRIENDS_CREATE_VARIANTS) { "Unsupported online map" }
        if (isPractice) {
            require(options == PRACTICE_ROOM_OPTIONS && practiceGuest?.matches(Regex("[0-9a-f]{64}")) == true)
            require(practiceGuest != fingerprint())
        } else {
            require(practiceGuest == null)
        }
        val body = durableValue(creation) {
            val id = UUID.randomUUID().toString()
            if (options == null) id else CoreJson.encodeToString(Create(
                id, options.variant, options.nation, options.phaseMinutes, true.takeIf { options.inviteOnly }, practiceGuest,
            ))
        }
        // The legacy file is a UUID. Expanded requests persist the exact options with it.
        val payload = if (body.startsWith("{")) CoreJson.decodeFromString<Create>(body) else Create(body)
        if (payload.variant != options?.variant || payload.nation != options?.nation ||
            payload.phaseMinutes != options?.phaseMinutes || (payload.inviteOnly == true) != (options?.inviteOnly == true) ||
            payload.practiceGuest != practiceGuest) {
            val prior = if (payload.variant != null && payload.nation != null && payload.phaseMinutes != null) {
                RoomCreateOptions(payload.variant, payload.nation, payload.phaseMinutes, payload.inviteOnly == true)
            } else null
            throw PendingCreationMismatch(prior)
        }
        // Keep the request until the server answers, so a lost reply finds the same room.
        fun forget() = synchronized(FriendsApi::class.java) {
            if (files.read(creation) == body) files.delete(creation)
        }
        val room = try {
            request<Snapshot>("/games", CoreJson.encodeToString(payload))
        } catch (e: ApiFailure) {
            if (e.rejected || e.status == 403 || (e.status == 429 && e.code == "waiting_room_limit")) forget()
            throw e
        }
        if (options != null) {
            check(room.expanded && room.state.variant == options.variant &&
                (room.table != null) == options.inviteOnly && room.state.human == options.nation && room.phaseMinutes == options.phaseMinutes && room.seat == 0)
        }
        forget()
        return room.recover(pending)
    }

    fun acknowledgePracticeCreation(host: Snapshot, guestFingerprint: String) {
        require(isPractice && host.host && host.table != null && host.status in setOf("waiting", "running") &&
            host.state.variant == PRACTICE_ROOM_OPTIONS.variant && host.state.human == PRACTICE_ROOM_OPTIONS.nation &&
            host.phaseMinutes == PRACTICE_ROOM_OPTIONS.phaseMinutes)
        synchronized(FriendsApi::class.java) {
            val body = files.read(creation)?.takeIf { it.startsWith("{") } ?: return
            val saved = CoreJson.decodeFromString<Create>(body)
            if (saved.practiceGuest == guestFingerprint && saved.inviteOnly == true) files.delete(creation)
        }
    }

    override fun getChat(roomId: String, after: Long): ChatPage =
        request("/games/$roomId/chat?after=$after", chat = true)

    override fun publishKey(roomId: String, key: String) {
        request<ChatKeyReceipt>("/games/$roomId/chat/key", CoreJson.encodeToString(ChatPublicKey(key)), chat = true)
    }

    override fun postChat(roomId: String, packet: ChatOutgoing): Long =
        request<ChatReceipt>("/games/$roomId/chat", CoreJson.encodeToString(packet), chat = true).seq

    fun acceptChatRules(pair: String) {
        require(pair.matches(CHAT_PAIR_ID))
        request<ChatKeyReceipt>("/games/$pair/chat/accept", CoreJson.encodeToString(ChatRules(PLAY_CHAT_RULES_VERSION)), chat = true)
    }

    fun reportChat(pair: String, sequence: Long, text: String?) {
        require(pair.matches(CHAT_PAIR_ID) && sequence >= 0)
        require(if (sequence == 0L) text == null else text != null && text.encodeToByteArray().size in 1..ROOM_MAX_BYTES)
        request<ChatKeyReceipt>("/games/$pair/chat/report", CoreJson.encodeToString(ChatReport(sequence, text)), chat = true)
    }

    private inline fun <reified T> request(path: String, body: String? = null, chat: Boolean = false): T {
        val url = URI(server.baseUrl + "/v1$path").toURL()
        val connection = url.openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 3000
            connection.readTimeout = 12000
            connection.setRequestProperty("Authorization", "Bearer $token")
            if (server.accessKey.isNotEmpty()) connection.setRequestProperty("X-Waltz-Access", server.accessKey)
            if (body != null) {
                val bytes = body.encodeToByteArray()
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(bytes) }
            }
            val status = connection.responseCode
            if (status != 200) {
                val code = if (chat || status == 429) connection.errorStream?.use(::readChatError) else null
                val retryNotBefore = if (status == 429 || status in 500..599) readRetryNotBefore(connection) else null
                throw ApiFailure(status, code, retryNotBefore)
            }
            val response = connection.inputStream.use { stream ->
                if (chat) stream.readChatText(CHAT_RESPONSE_LIMIT) else stream.bufferedReader().readText()
            }
            return CoreJson.decodeFromString(response)
        } finally {
            connection.disconnect()
        }
    }

    private fun readRetryNotBefore(connection: HttpURLConnection): Long? {
        val value = connection.getHeaderField("Retry-After")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (value.all { it in '0'..'9' }) {
            val now = System.currentTimeMillis()
            val maxSeconds = (Long.MAX_VALUE - now) / 1000
            val seconds = value.toLongOrNull()?.coerceAtMost(maxSeconds) ?: maxSeconds
            return now + seconds * 1000
        }
        return connection.getHeaderFieldDate("Retry-After", 0L).takeIf { it > 0L }
    }
}

@Serializable private class ChatKeyReceipt
@Serializable private class ChatPublicKey(val key: String)
@Serializable private class ChatReceipt(val seq: Long)
@Serializable private class ChatRules(val version: Int)
@Serializable private class ChatReport(val seq: Long, val text: String? = null)

private const val CHAT_RESPONSE_LIMIT = 256 * 1024
private val CHAT_PAIR_ID = Regex("[0-9a-f]{32}_[0-6]_[0-6]")

private fun readChatError(stream: InputStream): String? = runCatching {
    CoreJson.parseToJsonElement(stream.readChatText(2048)).jsonObject["error"]?.jsonPrimitive?.content
}.getOrNull()

private fun InputStream.readChatText(limit: Int): String {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        if (output.size() + count > limit) throw IllegalArgumentException("invalid chat response size")
        output.write(buffer, 0, count)
    }
    return output.toByteArray().decodeToString(throwOnInvalidSequence = true)
}
