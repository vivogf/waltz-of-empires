package io.github.ray.greatpowers

import io.github.ray.greatpowers.shared.engine.CoreJson
import java.io.IOException
import java.util.UUID
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

internal val PRACTICE_ROOM_OPTIONS = RoomCreateOptions("classical", "England", 5, inviteOnly = true)
private const val PRACTICE_GUEST = "France"
private const val DEFAULT_GREETING = "Practice opponent. I do not read your messages."
private const val MAX_GREETING_FAILURES = 3

// The preceding Activity can still be finishing a request during recreation.
private val practiceGuestAdvance = Mutex()

@Serializable
private data class PracticeGreeting(
    val identity: String? = null,
    val outgoing: ChatOutgoing? = null,
    val sent: Boolean = false,
    val disabled: Boolean = false,
    val failures: Int = 0,
    val retryNotBeforeMillis: Long = 0,
)

/** One practice seat, driven by current foreground host snapshots. */
internal class PracticeGuest(
    private val api: FriendsApi,
    private val vault: ChatVault,
    private val greetingText: () -> String = { DEFAULT_GREETING },
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private var resolvedGreetingRoom: String? = null

    init { require(api.isPractice) }

    fun fingerprint(): String = api.fingerprint()

    suspend fun advance(host: Snapshot, pass: RoomPass, humanAcceptedRules: Boolean) = withContext(Dispatchers.IO) {
        practiceGuestAdvance.withLock {
            val hostNation = PRACTICE_ROOM_OPTIONS.nation
            if (!host.host || host.state.human != hostNation || host.state.variant != PRACTICE_ROOM_OPTIONS.variant ||
                host.phaseMinutes != PRACTICE_ROOM_OPTIONS.phaseMinutes) return@withLock
            val table = host.table ?: return@withLock
            if (host.status == "waiting" && host.people == listOf(hostNation)) {
                join(host, pass)
                return@withLock
            }
            if (host.status != "running" || host.paused || host.people != listOf(hostNation, PRACTICE_GUEST)) return@withLock

            val running = if (needsGameAction(host, table, hostNation)) {
                play(host, hostNation)
            } else true
            if (running && humanAcceptedRules) greet(host.id)
        }
    }

    private suspend fun join(host: Snapshot, pass: RoomPass) {
        val invitation = checkNotNull(parseInviteInput(pass.invitation(host.code)))
        val preview = try {
            api.preview(invitation.code)
        } catch (e: ApiFailure) {
            if (e.status != 404) throw e
            currentCoroutineContext().ensureActive()
            // The last seat can already be ours after a reply or an earlier Activity was lost.
            val joined = api.open(host.id)
            check(joined.state.human == PRACTICE_GUEST && joined.table != null)
            return
        }
        check(preview.inviteOnly && preview.roomId == host.id && preview.variant == host.state.variant &&
            preview.phaseMinutes == host.phaseMinutes && PRACTICE_GUEST in preview.available)
        currentCoroutineContext().ensureActive()
        RoomPass.save(vault, api, api.serverUrl, host.id, checkNotNull(invitation.pass))
        currentCoroutineContext().ensureActive()
        val joined = api.join(invitation.code, PRACTICE_GUEST, invited = true)
        check(joined.id == host.id && joined.table != null)
    }

    private fun needsGameAction(host: Snapshot, table: TableState, hostNation: String): Boolean =
        when {
            table.vote.isNotEmpty() ->
                hostNation in table.agreed && PRACTICE_GUEST in table.active && PRACTICE_GUEST !in table.agreed
            PRACTICE_GUEST in table.bots -> hostNation in table.active && PRACTICE_GUEST !in table.returning
            else -> host.ready && !host.opponentReady && PRACTICE_GUEST in table.active
        }

    private suspend fun play(host: Snapshot, hostNation: String): Boolean {
        val guest = api.open(host.id)
        val table = checkNotNull(guest.table)
        check(guest.state.human == PRACTICE_GUEST && guest.people == host.people)
        if (guest.status != "running" || guest.paused) return false
        if (guest.step != host.step) return true

        currentCoroutineContext().ensureActive()
        if (table.vote.isNotEmpty()) {
            if (hostNation in table.agreed && PRACTICE_GUEST in table.active && PRACTICE_GUEST !in table.agreed) {
                api.control(guest, table.vote, "")
            }
            // Respect a pause or draw instead of sending during the transition.
            return false
        }
        if (guest.delegated) {
            if (hostNation in table.active && PRACTICE_GUEST !in table.returning) api.control(guest, "return", "")
            return true
        }
        if (!guest.editable || !guest.opponentReady) return true
        val next = api.submit(guest.id, Submission(guest.step, emptyList()), PRACTICE_GUEST)
        return next.status == "running" && !next.paused
    }

    private suspend fun greet(room: String) {
        if (resolvedGreetingRoom == room) return
        val context = ChatCipherContext(api.serverUrl, "${room}_0_1", ownSeat = 1)
        val scope = ChatVaultScope(api.serverUrl, "practice_greeting_$room", fingerprint())
        val saved = try {
            loadGreeting(scope)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            resolvedGreetingRoom = room
            return
        }
        if (saved.sent || saved.disabled) {
            resolvedGreetingRoom = room
            return
        }
        if (nowMillis() < saved.retryNotBeforeMillis) return

        try {
            val outgoing = saved.outgoing ?: prepareGreeting(context, scope, saved) ?: return
            currentCoroutineContext().ensureActive()
            api.acceptChatRules(context.roomId)
            currentCoroutineContext().ensureActive()
            check(api.postChat(context.roomId, outgoing) in 1..CHAT_MAX_MESSAGES)
            store(scope, PracticeGreeting(sent = true))
            resolvedGreetingRoom = room
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            rememberGreetingFailure(room, scope, e)
        }
    }

    private fun loadGreeting(scope: ChatVaultScope): PracticeGreeting =
        vault.read(scope)?.let { bytes ->
            try {
                check(bytes.size in 1..MAX_CHAT_VAULT_BYTES)
                CoreJson.decodeFromString<PracticeGreeting>(bytes.decodeToString(throwOnInvalidSequence = true))
            } finally {
                bytes.fill(0)
            }
        } ?: PracticeGreeting()

    private fun rememberGreetingFailure(room: String, scope: ChatVaultScope, error: Exception) {
        val response = error as? ApiFailure
        val retryable = error is IOException && (response == null || response.status == 408 ||
            response.status == 429 || response.status in 500..599)
        try {
            // Read again so a lost HTTP reply keeps the exact sealed packet written before send.
            val saved = loadGreeting(scope)
            val failures = saved.failures + 1
            if (retryable && failures < MAX_GREETING_FAILURES) {
                val backoff = nowMillis() + failures * 5_000L
                store(scope, saved.copy(
                    failures = failures,
                    retryNotBeforeMillis = maxOf(backoff, response?.retryNotBeforeMillis ?: 0L),
                ))
            } else {
                resolvedGreetingRoom = room
                store(scope, PracticeGreeting(disabled = true))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            resolvedGreetingRoom = room
        }
    }

    private suspend fun prepareGreeting(
        context: ChatCipherContext,
        scope: ChatVaultScope,
        saved: PracticeGreeting,
    ): ChatOutgoing? {
        val room = context.roomId.substringBefore('_')
        val pass = checkNotNull(RoomPass.load(vault, api, api.serverUrl, room, create = false))
        // Asking beyond the bounded message history returns only the pair's public keys.
        val page = api.getChat(context.roomId, Long.MAX_VALUE)
        check(page.room == context.roomId && page.seat == context.ownSeat && page.keys.size == 2 &&
            page.messages.isEmpty() && !page.more)
        val identity = saved.identity?.let { Base64.Default.decode(it) } ?: TinkChatCipher.createIdentity()
        try {
            if (saved.identity == null) store(scope, saved.copy(identity = Base64.Default.encode(identity)))
            val public = TinkChatCipher.publicKey(identity)
            val published = Base64.Default.encode(pass.publish(context, public))
            val ownKey = page.keys[context.ownSeat]
            check(ownKey.isEmpty() || ownKey == published)
            if (ownKey.isEmpty()) {
                currentCoroutineContext().ensureActive()
                api.publishKey(context.roomId, published)
            }
            val peerKey = page.keys[1 - context.ownSeat]
            if (peerKey.isEmpty()) return null
            check(peerKey.length <= 2_736)
            val peer = pass.authenticate(context, Base64.Default.decode(peerKey))
            val cipher = TinkChatCipher.session(context, identity, listOf(peer, public))
            val id = UUID.randomUUID().toString()
            val text = newRoomChatBody(ALL, greetingText()).encodeToByteArray()
            val outgoing = try {
                ChatOutgoing(id, Base64.Default.encode(cipher.seal(id, text)))
            } finally {
                text.fill(0)
            }
            store(scope, saved.copy(identity = null, outgoing = outgoing))
            return outgoing
        } finally {
            identity.fill(0)
        }
    }

    private fun store(scope: ChatVaultScope, state: PracticeGreeting) {
        val bytes = CoreJson.encodeToString(state).encodeToByteArray()
        try {
            vault.write(scope, bytes)
        } finally {
            bytes.fill(0)
        }
    }
}
