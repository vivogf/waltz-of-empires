package io.github.ray.greatpowers

import io.github.ray.greatpowers.shared.engine.CoreJson
import java.io.IOException
import java.util.UUID
import javax.net.ssl.SSLException
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

internal const val CHAT_TEXT_BYTES = 1024
internal const val TRUST_HMAC = "hmac"
internal const val TRUST_TOFU = "tofu"
internal const val TRUST_SAFETY_VERIFIED = "safety_verified"
private val validTrustModes = setOf(TRUST_HMAC, TRUST_TOFU, TRUST_SAFETY_VERIFIED)
private const val CHAT_KEY_BYTES = 2048
private const val CHAT_PACKET_BYTES = 4096
private const val CHAT_PAGE_LIMIT = 30
internal const val CHAT_MAX_MESSAGES = 256L
private val safetyDigits = Regex("[0-9]{12}")
internal val chatMessageId = Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")

internal enum class ChatPhase { Connecting, WaitingForKey, Verify, Ready, Blocked }

internal enum class ChatIssue {
    Connection, Tls, Storage, Protocol, WrongCode, RateLimit, Closed, Full, Capacity, PacketTooLarge,
    RulesRequired, Moderated,
}

internal class VisibleChat(val sequence: Long, val fromMe: Boolean, val text: String, val packetId: String)

internal data class ChatUi(
    val phase: ChatPhase = ChatPhase.Connecting,
    val code: String? = null,
    val messages: List<VisibleChat> = emptyList(),
    val busy: Boolean = false,
    val pending: Boolean = false,
    val confirmedOutgoingId: String? = null,
    val issue: ChatIssue? = null,
    val trustMode: String? = null,
    val safetyCode: String? = null,
    val sendingRestriction: ChatIssue? = null,
) {
    private val canWrite get() = phase == ChatPhase.Ready && !busy &&
        issue != ChatIssue.Full && issue != ChatIssue.Closed && sendingRestriction == null
    val canSend get() = canWrite && !pending
    val canRetry get() = canWrite && pending
}

@Serializable
private data class StoredChat(
    val identity: String,
    val peerKey: String? = null,
    val verified: Boolean = false,
    val blocked: Boolean = false,
    val outgoing: ChatOutgoing? = null,
    val trustMode: String? = null,
)

private class ChatStorageFailure : IOException()
private class InvalidChat : IllegalArgumentException()

/** One controller per open room. It serializes requests and keeps decrypted messages only in memory. */
internal class ChatController(
    private val target: ChatTarget,
    private val dependencies: ChatDependencies,
    private val invitation: RoomPass? = null,
    private val trustOnFirstUse: Boolean = false,
) {
    private val mutex = Mutex()
    private val _ui = MutableStateFlow(ChatUi())
    val ui = _ui.asStateFlow()
    private var scope: ChatVaultScope? = null
    private var stored: StoredChat? = null
    private var cipher: ChatCipherSession? = null
    private var cursor = 0L
    private val seen = HashSet<Pair<Int, String>>()

    suspend fun poll() {
        while (true) {
            refresh()
            if (ui.value.phase == ChatPhase.Blocked) return
            delay(2500L)
        }
    }

    suspend fun refresh(): Boolean =
        run(showBusy = false) { refreshLocked(); true }

    suspend fun confirm(digits: String): Boolean = run {
        val state = stored ?: return@run false
        val active = cipher ?: return@run false
        if (_ui.value.phase != ChatPhase.Verify) return@run false
        if (!safetyDigits.matches(digits) || digits != active.verificationCode) {
            _ui.value = _ui.value.copy(issue = ChatIssue.WrongCode)
            return@run false
        }
        install(state.copy(verified = true))
        _ui.value = _ui.value.copy(phase = ChatPhase.Ready, code = null, issue = null)
        true
    }

    suspend fun confirmSafetyCode(): Boolean = run {
        val state = stored ?: return@run false
        val active = cipher ?: return@run false
        if (!trustOnFirstUse || _ui.value.phase != ChatPhase.Ready) return@run false
        if (!safetyDigits.matches(active.verificationCode)) return@run false
        if (state.trustMode == TRUST_SAFETY_VERIFIED) return@run true
        install(state.copy(verified = true, trustMode = TRUST_SAFETY_VERIFIED))
        _ui.value = _ui.value.copy(trustMode = TRUST_SAFETY_VERIFIED, safetyCode = active.verificationCode)
        true
    }

    suspend fun send(text: String): Boolean = withPlain(text) { plain ->
        run {
            refreshLocked()
            postLocked(sealLocked(plain) ?: return@run false)
        }
    }

    /** Seals and stores one packet without sending it. [retry] delivers exactly these bytes. */
    suspend fun queue(text: String): Boolean = withPlain(text) { plain ->
        run { sealLocked(plain) != null }
    }

    private suspend fun withPlain(text: String, job: suspend (ByteArray) -> Boolean): Boolean {
        // Check before setting busy. UI checks the same byte limit to keep the button state clear.
        if (!_ui.value.canSend || text.isBlank()) return false
        val plain = text.encodeToByteArray()
        try {
            return plain.size <= CHAT_TEXT_BYTES && job(plain)
        } finally {
            plain.fill(0)
        }
    }

    private fun sealLocked(plain: ByteArray): ChatOutgoing? {
        val state = stored?.takeIf { it.verified && it.outgoing == null && !it.blocked } ?: return null
        val active = cipher ?: return null
        val id = UUID.randomUUID().toString()
        val packet = crypt { active.seal(id, plain) }
        if (packet.size !in 1..CHAT_PACKET_BYTES) invalid()
        val outgoing = ChatOutgoing(id, Base64.Default.encode(packet))
        install(state.copy(outgoing = outgoing))
        return outgoing
    }

    suspend fun retry(): Boolean {
        if (!_ui.value.canRetry) return false
        return run {
            refreshLocked()
            val state = stored?.takeIf { it.verified && !it.blocked } ?: return@run false
            val outgoing = state.outgoing ?: return@run true
            postLocked(outgoing)
        }
    }

    suspend fun discardOutgoing(): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                val state = load()
                if (state.outgoing != null) install(state.copy(outgoing = null))
                true
            } catch (_: ChatStorageFailure) {
                false
            }
        }
    }

    suspend fun clearRulesIssue() = mutex.withLock {
        val state = _ui.value
        if (state.sendingRestriction == ChatIssue.RulesRequired) {
            _ui.value = state.copy(
                issue = state.issue.takeUnless { it == ChatIssue.RulesRequired },
                sendingRestriction = null,
            )
        }
    }

    private suspend fun postLocked(packet: ChatOutgoing): Boolean {
        currentCoroutineContext().ensureActive()
        val sequence = target.transport.postChat(target.context.roomId, packet)
        if (sequence !in 1..CHAT_MAX_MESSAGES) invalid()
        // The authenticated copy in the feed confirms delivery. Until then keep the exact packet.
        refreshLocked()
        return stored?.outgoing == null
    }

    private suspend fun refreshLocked() {
        val state = load()
        if (state.blocked) {
            block(ChatIssue.Protocol, persist = false)
            return
        }
        var more: Boolean
        do {
            currentCoroutineContext().ensureActive()
            val page = target.transport.getChat(target.context.roomId, cursor)
            if (page.room != target.context.roomId || page.seat != target.context.ownSeat || page.keys.size != 2 ||
                page.messages.size > CHAT_PAGE_LIMIT || page.more && page.messages.isEmpty()) invalid()
            val current = prepare(page)
            if (!current.verified) return
            consume(page.messages)
            more = page.more
        } while (more)
        if (stored?.outgoing == null && _ui.value.issue in recoverable) {
            _ui.value = _ui.value.copy(issue = null)
        }
    }

    private suspend fun prepare(page: ChatPage): StoredChat {
        val initial = checkNotNull(stored)
        // A room previously pinned with HMAC must fail closed if its RoomPass disappeared.
        if (invitation == null && initial.trustMode == TRUST_HMAC) invalid()
        val ownSeat = target.context.ownSeat
        val ownKey = page.keys[ownSeat]
        val peerKey = page.keys[1 - ownSeat]
        val identity = decode(initial.identity, MAX_CHAT_VAULT_BYTES)
        try {
            val expected = crypt { dependencies.cipher.publicKey(identity) }
            if (expected.size !in 1..CHAT_KEY_BYTES) invalid()
            val published = invitation?.publish(target.context, expected) ?: expected
            if (published.size > CHAT_KEY_BYTES) invalid()
            val expectedText = Base64.Default.encode(published)
            if (ownKey.isNotEmpty() && ownKey != expectedText || ownKey.isEmpty() && initial.verified) invalid()
            if (initial.peerKey != null && initial.peerKey != peerKey) invalid()
            // Publish before authenticating the peer, so a failed check locks
            // both sides whichever of them opened the pair second.
            if (ownKey.isEmpty()) {
                currentCoroutineContext().ensureActive()
                target.transport.publishKey(target.context.roomId, expectedText)
            }
            val peer = peerKey.takeIf { it.isNotEmpty() }?.let {
                val received = decode(it, CHAT_KEY_BYTES)
                invitation?.authenticate(target.context, received) ?: received
            }
            val state = if (peer != null && initial.peerKey == null) {
                initial.copy(peerKey = peerKey)
            } else initial
            if (invitation == null && (initial.trustMode == TRUST_HMAC || state.trustMode == TRUST_HMAC)) invalid()
            if (peer == null) {
                _ui.value = _ui.value.copy(phase = ChatPhase.WaitingForKey)
                return state
            }
            val active = cipher ?: crypt {
                dependencies.cipher.session(
                    target.context,
                    identity,
                    if (ownSeat == 0) listOf(expected, peer) else listOf(peer, expected),
                )
            }.also { cipher = it }
            if (!safetyDigits.matches(active.verificationCode)) invalid()
            val allowTofuAutoVerify = trustOnFirstUse &&
                (initial.peerKey == null || initial.trustMode in setOf(TRUST_TOFU, TRUST_SAFETY_VERIFIED))
            // Only accept an invitation proof or explicit TOFU after validating both Tink identities.
            // Legacy pairs without either still need their independent out-of-band code check.
            val nextTrust = when {
                invitation != null -> TRUST_HMAC
                allowTofuAutoVerify -> if (state.trustMode == TRUST_SAFETY_VERIFIED) TRUST_SAFETY_VERIFIED else TRUST_TOFU
                else -> state.trustMode
            }
            val nextVerified = if (invitation != null || allowTofuAutoVerify) true else state.verified
            val authenticated = if (state.verified == nextVerified && state.trustMode == nextTrust) {
                state
            } else {
                state.copy(verified = nextVerified, trustMode = nextTrust)
            }
            if (authenticated !== initial) install(authenticated)
            _ui.value = _ui.value.copy(
                phase = if (authenticated.verified) ChatPhase.Ready else ChatPhase.Verify,
                code = if (authenticated.verified) null else active.verificationCode,
                pending = state.outgoing != null,
                trustMode = authenticated.trustMode,
                safetyCode = active.verificationCode,
            )
            return authenticated
        } finally {
            identity.fill(0)
        }
    }

    private fun consume(page: List<ChatEnvelope>) {
        val active = checkNotNull(cipher)
        val outgoing = stored?.outgoing
        var position = cursor
        var confirmed = false
        val additions = page.map { envelope ->
            if (envelope.seq != position + 1 || envelope.seq > CHAT_MAX_MESSAGES ||
                envelope.seat !in 0..1 || !chatMessageId.matches(envelope.id) || !seen.add(envelope.seat to envelope.id)) invalid()
            position = envelope.seq
            val packet = decode(envelope.body, CHAT_PACKET_BYTES)
            val plain = crypt { active.open(envelope.seat, envelope.id, packet) }
            val text = try {
                if (plain.size !in 1..CHAT_TEXT_BYTES) invalid()
                plain.decodeToString(throwOnInvalidSequence = true)
            } finally {
                plain.fill(0)
            }
            val fromMe = envelope.seat == target.context.ownSeat
            if (fromMe && envelope.id == outgoing?.id) {
                if (envelope.body != outgoing.body) invalid()
                confirmed = true
            }
            VisibleChat(envelope.seq, fromMe, text, envelope.id)
        }
        if (confirmed) {
            install(checkNotNull(stored).copy(outgoing = null))
            _ui.value = _ui.value.copy(confirmedOutgoingId = checkNotNull(outgoing).id)
        }
        cursor = position
        if (additions.isNotEmpty()) _ui.value = _ui.value.copy(messages = _ui.value.messages + additions)
    }

    private fun load(): StoredChat {
        stored?.let { return it }
        val area = ChatVaultScope(target.context.serverUrl, target.context.roomId, target.transport.fingerprint())
        scope = area
        val bytes = try {
            dependencies.vault.read(area)
        } catch (_: Exception) {
            throw ChatStorageFailure()
        }
        if (bytes == null) {
            val secret = crypt { dependencies.cipher.createIdentity() }
            try {
                return StoredChat(Base64.Default.encode(secret)).also(::install)
            } finally {
                secret.fill(0)
            }
        }
        try {
            val state = CoreJson.decodeFromString<StoredChat>(bytes.decodeToString(throwOnInvalidSequence = true))
            if (state.verified && state.peerKey == null) invalid()
            if (state.trustMode != null && state.trustMode !in validTrustModes) invalid()
            if (state.trustMode == TRUST_SAFETY_VERIFIED && !state.verified) invalid()
            state.outgoing?.let {
                if (!state.verified || !chatMessageId.matches(it.id)) invalid()
                decode(it.body, CHAT_PACKET_BYTES)
            }
            stored = state
            _ui.value = _ui.value.copy(pending = state.outgoing != null)
            return state
        } catch (_: Exception) {
            throw ChatStorageFailure()
        } finally {
            bytes.fill(0)
        }
    }

    private fun install(state: StoredChat) {
        val bytes = CoreJson.encodeToString(StoredChat.serializer(), state).encodeToByteArray()
        try {
            dependencies.vault.write(checkNotNull(scope), bytes)
        } catch (_: Exception) {
            throw ChatStorageFailure()
        } finally {
            bytes.fill(0)
        }
        stored = state
        _ui.value = _ui.value.copy(pending = state.outgoing != null)
    }

    private fun decode(value: String, max: Int): ByteArray {
        if (value.isEmpty() || value.length > ((max + 2) / 3) * 4) invalid()
        val decoded = Base64.Default.decode(value)
        if (decoded.size !in 1..max || Base64.Default.encode(decoded) != value) invalid()
        return decoded
    }

    private inline fun <T> crypt(operation: () -> T): T = try {
        operation()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        invalid()
    }

    private fun invalid(): Nothing = throw InvalidChat()

    private fun block(problem: ChatIssue, persist: Boolean = true) {
        cipher = null
        if (persist) stored?.let { runCatching { install(it.copy(blocked = true)) } }
        _ui.value = ChatUi(phase = ChatPhase.Blocked, issue = problem)
    }

    private fun handle(error: ApiFailure) {
        when (error.code) {
            "chat_key_conflict", "chat_id_conflict", "chat_keys_missing" -> block(ChatIssue.Protocol)
            "chat_closed", "chat_full", "chat_packet_too_large", "chat_rules_required", "chat_blocked" -> {
                if (stored?.outgoing != null) install(checkNotNull(stored).copy(outgoing = null))
                val issue = when (error.code) {
                    "chat_closed" -> ChatIssue.Closed
                    "chat_full" -> ChatIssue.Full
                    "chat_rules_required" -> ChatIssue.RulesRequired
                    "chat_blocked" -> ChatIssue.Moderated
                    else -> ChatIssue.PacketTooLarge
                }
                _ui.value = _ui.value.copy(
                    issue = issue,
                    sendingRestriction = if (issue == ChatIssue.RulesRequired || issue == ChatIssue.Moderated) issue else _ui.value.sendingRestriction,
                )
            }
            "rate_limited" -> _ui.value = _ui.value.copy(issue = ChatIssue.RateLimit)
            "chat_capacity" -> _ui.value = _ui.value.copy(issue = ChatIssue.Capacity)
            else -> _ui.value = _ui.value.copy(issue = ChatIssue.Connection)
        }
    }

    private suspend fun run(showBusy: Boolean = true, job: suspend () -> Boolean): Boolean =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                if (_ui.value.phase == ChatPhase.Blocked) return@withContext false
                if (showBusy) _ui.value = _ui.value.copy(busy = true)
                try {
                    job()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: ChatStorageFailure) {
                    block(ChatIssue.Storage, persist = false)
                    false
                } catch (e: ApiFailure) {
                    try {
                        handle(e)
                    } catch (_: ChatStorageFailure) {
                        block(ChatIssue.Storage, persist = false)
                    }
                    false
                } catch (_: SSLException) {
                    _ui.value = _ui.value.copy(issue = ChatIssue.Tls)
                    false
                } catch (_: IOException) {
                    _ui.value = _ui.value.copy(issue = ChatIssue.Connection)
                    false
                } catch (_: Exception) {
                    block(ChatIssue.Protocol)
                    false
                } finally {
                    if (showBusy) _ui.value = _ui.value.copy(busy = false)
                }
            }
        }

    private companion object {
        val recoverable = setOf(ChatIssue.Connection, ChatIssue.Tls, ChatIssue.RateLimit, ChatIssue.Capacity)
    }
}
