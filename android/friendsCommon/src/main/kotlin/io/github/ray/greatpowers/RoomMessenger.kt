package io.github.ray.greatpowers

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal const val ALL = "*"
internal const val ROOM_MAX_BYTES = 950

internal fun newRoomChatBody(channel: String, text: String): String {
    val kind = if (channel == ALL) "G" else "P"
    return "$kind|${System.currentTimeMillis()}-${UUID.randomUUID()}|$text"
}

internal class RoomLine(
    val id: String,
    val mine: Boolean,
    val author: String,
    val text: String,
    val sequence: Long,
    val packetId: String,
)

/** Public notes are sent as encrypted copies, one to each human. Sender and
 * peer are always derived from the authenticated pair, never a text field. */
internal class RoomMessenger(
    targets: List<FriendsChatPeer>,
    dependencies: ChatDependencies,
    private val pass: RoomPass?,
    private val me: String,
    private val protections: ChatProtections? = null,
) {
    private val peerTargets = targets.associate { it.nation to it.target }
    private val links = peerTargets.mapValues { (_, target) ->
        ChatController(target, dependencies, pass, trustOnFirstUse = (pass == null))
    }
    private val pairIds = peerTargets.mapValues { (_, target) -> target.context.roomId }
    val peers = links.keys.toList()
    var channel by mutableStateOf(peers.firstOrNull() ?: ALL)
    val drafts = mutableStateMapOf<String, String>()
    var sending by mutableStateOf(false)
        private set
    private val dialogOpen = MutableStateFlow(false)
    private val pace = RoomChatPace(links.size, dialogOpen)
    var open: Boolean
        get() = dialogOpen.value
        set(value) { dialogOpen.value = value }
    private var warmed = false
    private val states = mutableStateMapOf<String, ChatUi>()
    private class Delivery(val body: String, recipients: List<String>) {
        var recipients by mutableStateOf(recipients)
        val queued = mutableSetOf<String>()
        val refused = mutableStateMapOf<String, ChatIssue>()
    }
    private class PartialDelivery(val delivered: Int, val total: Int, val issues: List<ChatIssue>)
    // A retry uses the original recipients. Unblocking someone never adds them to it.
    private val deliveries = mutableStateMapOf<String, Delivery>()
    private val partialDeliveries = mutableStateMapOf<String, PartialDelivery>()
    private val outbox = Mutex()
    private var moderatedOutboxCleared = false
    private val receipts = ChatReadReceipts(dependencies.vault)
    private val seen = mutableStateMapOf<String, Set<String>>()
    private val failedReadStorage = mutableStateMapOf<String, Unit>()
    private val feeds = mutableStateMapOf<String, List<Pair<String, RoomLine>>>()
    val protectsPlayers get() = protections != null
    var protectionStorageFailed by mutableStateOf(false)
        private set
    val rulesRequired get() = protections != null &&
        (!protections.rulesAccepted() || states.values.any { it.sendingRestriction == ChatIssue.RulesRequired })
    private val moderated get() = states.values.any { it.sendingRestriction == ChatIssue.Moderated } ||
        links.values.any { it.ui.value.sendingRestriction == ChatIssue.Moderated }

    fun isBlocked(peer: String) = pairIds[peer]?.let { it in protections?.blocked.orEmpty() } == true

    private fun recipients(channel: String): List<String> {
        if (protectionStorageFailed) return emptyList()
        val targets = deliveries[channel]?.recipients ?: if (channel == ALL) peers else peers.filter { it == channel }
        return targets.filterNot(::isBlocked)
    }

    suspend fun setBlocked(peer: String, block: Boolean): Boolean {
        val protection = protections ?: return false
        val pair = pairIds[peer] ?: return false
        val link = links.getValue(peer)
        return outbox.withLock {
            // Keep the visible block and durable state in step even if the dialog closes.
            withContext(NonCancellable) {
                try {
                    if (!block && !link.discardOutgoing()) error("outgoing chat storage unavailable")
                    protection.setBlocked(pair, block)
                    if (block) {
                        for (delivery in deliveries.values) delivery.recipients = delivery.recipients - peer
                        drafts.remove(peer)
                        settle()
                        if (!link.discardOutgoing()) error("outgoing chat storage unavailable")
                    }
                    true
                } catch (_: Exception) {
                    protectionStorageFailed = true
                    false
                }
            }
        }
    }

    suspend fun acceptRules(): Boolean {
        val protection = protections ?: return false
        val pair = pairIds.values.firstOrNull() ?: return false
        return try {
            protection.acceptRules(pair)
            links.values.forEach { it.clearRulesIssue() }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    suspend fun report(peer: String, line: RoomLine? = null): Boolean {
        val protection = protections ?: return false
        val pair = pairIds[peer] ?: return false
        if (line != null && (line.mine || line.author != peer || isBlocked(peer) || protectionStorageFailed || !mayQuoteForReport(line.text))) return false
        return try {
            protection.report(pair, line?.sequence ?: 0, line?.text)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    // Stay below the per-player read cap, even on a seven-player board.
    suspend fun poll() = coroutineScope {
        if (links.isEmpty()) return@coroutineScope
        for ((name, link) in links) launch {
            val restored = CompletableDeferred<Unit>()
            if (name in seen || name in failedReadStorage) restored.complete(Unit)
            launch {
                try {
                    receipts.observe(peerTargets.getValue(name)).collect { marks ->
                        updateReadMarks(name, marks)
                        restored.complete(Unit)
                    }
                } finally {
                    restored.complete(Unit)
                }
            }
            // Restore the badge before showing the first feed. Later marks don't delay chat state.
            restored.await()
            link.ui.collect { state ->
                if (states[name]?.messages !== state.messages) {
                    feeds[name] = state.messages.mapNotNull { unpack(name, it) }
                }
                states[name] = state
            }
        }
        val connectedPeers = links.entries.toList()
        pace.waitForCooldown()
        if (!warmed) repeat(2) {
            for ((peer, link) in connectedPeers) pace.afterPoll(advance(peer, link), warmingUp = true)
            delay(1100)
        }
        warmed = true
        var index = 0
        while (isActive) {
            val (peer, link) = connectedPeers[index]
            pace.afterPoll(advance(peer, link))
            index = (index + 1) % connectedPeers.size
        }
    }

    // Sealed packets outlive the dialog and the process, so deliver them here too.
    // Return whether the relay asked us to slow down.
    private suspend fun advance(peer: String, link: ChatController): Boolean {
        if (isBlocked(peer) || protectionStorageFailed) return false
        if (!link.refresh() && link.ui.value.issue == ChatIssue.RateLimit) return true
        if (sending) return false
        return outbox.withLock {
            if (isBlocked(peer) || protectionStorageFailed || rulesRequired || moderated) {
                clearModeratedOutbox()
                settle()
                return@withLock false
            }
            val hadPending = link.ui.value.canRetry
            val confirmed = link.retry()
            clearModeratedOutbox()
            settle()
            hadPending && !confirmed && link.ui.value.issue == ChatIssue.RateLimit
        }
    }

    private suspend fun clearModeratedOutbox() {
        if (!moderated || moderatedOutboxCleared) return
        withContext(NonCancellable) {
            moderatedOutboxCleared = true
            deliveries.clear()
            for (link in links.values) {
                if (!link.discardOutgoing()) protectionStorageFailed = true
            }
        }
    }

    private fun arrived(name: String, body: String) =
        links.getValue(name).ui.value.messages.any { it.fromMe && it.text == body }

    private fun outstanding(delivery: Delivery, targets: List<String>) =
        targets.filter { it !in delivery.refused && !arrived(it, delivery.body) }

    private val ChatUi.storageBlocked get() = phase == ChatPhase.Blocked && issue == ChatIssue.Storage

    private fun recordRefusal(peer: String): Boolean {
        val state = links.getValue(peer).ui.value
        if (state.storageBlocked) {
            // The write may have failed while clearing a packet already accepted by the server.
            for (delivery in deliveries.values) {
                if (peer in delivery.recipients) delivery.refused.putIfAbsent(peer, ChatIssue.Storage)
            }
            return true
        }
        val issue = state.issue ?: return false
        if (state.pending || issue !in finalSendIssues) return false
        for (delivery in deliveries.values) {
            if (peer in delivery.recipients && !arrived(peer, delivery.body) &&
                (issue != ChatIssue.PacketTooLarge || peer in delivery.queued)) {
                delivery.refused.putIfAbsent(peer, issue)
            }
        }
        return true
    }

    // A finished delivery releases the editor, whoever finished it.
    private fun settle() {
        for (peer in peers) recordRefusal(peer)
        for ((channel, delivery) in deliveries.toMap()) {
            val targets = recipients(channel)
            val missed = targets.filterNot { arrived(it, delivery.body) }
            if (missed.all { it in delivery.refused }) {
                val delivered = targets.size - missed.size
                if (missed.isNotEmpty()) {
                    partialDeliveries[channel] = PartialDelivery(
                        delivered, targets.size, missed.map { delivery.refused.getValue(it) },
                    )
                }
                deliveries.remove(channel)
                if ((delivered > 0 || missed.isEmpty()) && drafts[channel] == textOf(delivery.body)) {
                    drafts.remove(channel)
                }
            } else if (targets.any { links.getValue(it).ui.value.sendingRestriction != null }) {
                deliveries.remove(channel)
            }
        }
    }

    private fun textOf(body: String) = body.substringAfter('|').substringAfter('|')

    private suspend fun flush(targets: List<String>) = targets.all { name ->
        val link = links.getValue(name)
        !link.ui.value.pending || link.retry() || recordRefusal(name)
    }

    private fun unpack(peer: String, message: VisibleChat): Pair<String, RoomLine>? {
        val fields = message.text.split('|', limit = 3)
        if (fields.size != 3 || fields[0] !in setOf("G", "P") || !noteId.matches(fields[1])) return null
        val author = if (message.fromMe) me else peer
        val channel = if (fields[0] == "G") ALL else peer
        return channel to RoomLine(
            fields[1] + ":" + author, message.fromMe, author, fields[2], message.sequence, message.packetId,
        )
    }

    fun history(channel: String): List<RoomLine> = if (protectionStorageFailed || isBlocked(channel)) emptyList() else
        feeds.values.asSequence().flatten().filter { it.first == channel }.map { it.second }
            .filterNot { isBlocked(it.author) }.distinctBy { it.id }.sortedBy { it.id }.toList()

    fun groupCopyCounts(): Map<String, Int> {
        val counts = mutableMapOf<String, Int>()
        for ((peer, feed) in feeds) {
            if (links.getValue(peer).ui.value.storageBlocked) continue
            val counted = hashSetOf<String>()
            for ((channel, line) in feed) {
                if (channel == ALL && line.mine && counted.add(line.id)) {
                    counts[line.id] = counts.getOrDefault(line.id, 0) + 1
                }
            }
        }
        return counts
    }

    private fun isUnread(line: RoomLine) = !line.mine && line.packetId !in seen[line.author].orEmpty()

    fun unread(channel: String) = history(channel).count(::isUnread)

    suspend fun markRead(channel: String, rendered: List<RoomLine> = history(channel)) {
        val displayed = rendered.mapTo(hashSetOf()) { it.author to it.packetId }
        val readByPeer = history(channel)
            .filter { isUnread(it) && (it.author to it.packetId) in displayed }
            .groupBy(RoomLine::author, RoomLine::packetId)
        if (readByPeer.isEmpty()) return
        // Complete the captured write if the dialog closes or a new feed replaces the effect.
        withContext(NonCancellable) {
            for ((peer, packetIds) in readByPeer) {
                updateReadMarks(peer, receipts.mark(peerTargets.getValue(peer), packetIds))
            }
        }
    }

    private fun updateReadMarks(peer: String, result: Result<Set<String>>) {
        result.onSuccess { updated ->
            seen[peer] = seen[peer].orEmpty() + updated
            failedReadStorage.remove(peer)
        }.onFailure {
            failedReadStorage[peer] = Unit
        }
    }

    fun retrying(channel: String) = deliveries.containsKey(channel)

    fun isTofu(peer: String): Boolean {
        val state = states[peer] ?: return pass == null && peer in links
        return state.trustMode in setOf(TRUST_TOFU, TRUST_SAFETY_VERIFIED)
    }

    fun safetyCode(peer: String): String? = states[peer]?.safetyCode

    fun safetyVerified(peer: String): Boolean = states[peer]?.trustMode == TRUST_SAFETY_VERIFIED

    suspend fun confirmSafety(peer: String): Boolean = links[peer]?.confirmSafetyCode() ?: false

    fun ready(channel: String): Boolean {
        if (rulesRequired || moderated) return false
        val recipients = recipients(channel)
        val targets = deliveries[channel]?.let { outstanding(it, recipients) } ?: recipients
        return recipients.isNotEmpty() && targets.all { name ->
            states[name]?.let { it.canSend || it.canRetry } == true && !links.getValue(name).ui.value.storageBlocked
        }
    }

    private fun uncertainDeliveryNotice() =
        lobbyText("Delivery uncertain. Rejoin to check.", "Статус доставки неизвестен. Войдите в партию снова.")

    private fun partialProblem(partial: PartialDelivery): String {
        if (ChatIssue.Storage in partial.issues) return uncertainDeliveryNotice()
        val result = if (partial.delivered == 0) {
            lobbyText("The message was not sent.", "Сообщение не отправлено.")
        } else {
            lobbyText(
                "Sent to ${partial.delivered} of ${partial.total} players.",
                "Отправлено не всем (${partial.delivered} из ${partial.total}).",
            )
        }
        val detail = when {
            partial.issues.singleOrNull() == ChatIssue.Full ->
                lobbyText("Chat is full for one player.", "У одного игрока чат заполнен.")
            partial.delivered == 0 && partial.issues.all { it == ChatIssue.Full } ->
                lobbyText("The recipients' chats are full.", "У получателей заполнены чаты.")
            partial.issues.all { it == ChatIssue.Full } ->
                lobbyText("Chat is full for the other players.", "У остальных игроков чат заполнен.")
            partial.delivered == 0 -> lobbyText("Chat rejected the message.", "Чат отклонил сообщение.")
            else -> lobbyText("Some copies were rejected.", "Чат отклонил часть отправлений.")
        }
        return "$result $detail"
    }

    fun problem(channel: String, closed: Boolean = false): String? {
        val current = recipients(channel).map { states[it] }
        val active = deliveries[channel]
        val partial = partialDeliveries[channel]
        val deliveryNotice = when {
            active?.refused?.containsValue(ChatIssue.Storage) == true -> uncertainDeliveryNotice()
            !sending && active?.refused?.isNotEmpty() == true ->
                lobbyText("Some copies were rejected. Retrying the remaining players…", "Чат отклонил часть отправлений. Повторяем для остальных…")
            partial != null -> partialProblem(partial)
            closed && active != null -> lobbyText("Delivery still pending.", "Доставка ещё не подтверждена.")
            else -> null
        }
        return when {
            protectionStorageFailed -> lobbyText("Chat storage could not be updated. Close the chat to continue playing.", "Не удалось обновить данные чата. Закройте чат, чтобы продолжить игру.")
            closed -> deliveryNotice
            isBlocked(channel) -> lobbyText("Player blocked in this game.", "Игрок заблокирован в этой партии.")
            moderated ->
                lobbyText("Sending messages is disabled for you.", "Вам запрещено отправлять сообщения.")
            current.any { it?.phase == ChatPhase.Blocked && !it.storageBlocked } ->
                lobbyText("Verification failed. Chat locked.", "Не удалось проверить приглашение. Чат закрыт.")
            deliveryNotice != null -> deliveryNotice
            current.any { it?.storageBlocked == true } ->
                lobbyText("Chat storage failed. Rejoin the game.", "Сбой хранилища чата. Войдите в партию снова.")
            current.any { it?.issue == ChatIssue.Full || it?.issue == ChatIssue.Capacity } ->
                lobbyText("Chat storage full.", "Место для сообщений закончилось.")
            !sending && (deliveries.containsKey(channel) || current.any { it?.pending == true }) ->
                lobbyText("Not delivered to everyone yet. Retrying…", "Дошло не всем. Повторяем…")
            current.any { it?.issue != null } -> lobbyText("Connection issue. Retrying…", "Нет связи. Повторяем…")
            current.any { it?.phase != ChatPhase.Ready } ->
                lobbyText("Waiting for players to open the game…", "Ждём, когда игроки откроют партию…")
            failedReadStorage.keys.any { !isBlocked(it) && (channel == ALL || channel == it) } ->
                lobbyText("Could not update read status.", "Не удалось обновить отметки о прочтении.")
            else -> null
        }
    }

    suspend fun send(channel: String, text: String): Boolean {
        if (sending || text.isBlank() || text.encodeToByteArray().size > ROOM_MAX_BYTES) return false
        sending = true
        try {
            return outbox.withLock { deliver(channel, text) }
        } finally {
            sending = false
        }
    }

    private suspend fun deliver(channel: String, text: String): Boolean {
        val prior = deliveries[channel]
        if (!ready(channel) || prior != null && textOf(prior.body) != text) return false
        val targets = recipients(channel)
        // Each pair holds one pending packet, so older notes go first.
        if (!flush(prior?.let { outstanding(it, targets) } ?: targets) ||
            prior == null && targets.any { links.getValue(it).ui.value.storageBlocked }) {
            clearModeratedOutbox()
            settle()
            return false
        }
        val delivery = prior ?: Delivery(newRoomChatBody(channel, text), targets)
        if (prior == null) {
            partialDeliveries.remove(channel)
            deliveries[channel] = delivery
        }
        for (peer in targets) recordRefusal(peer)
        // Seal every missing copy before the first post. An interrupted send then resumes by itself.
        val queued = withContext(NonCancellable) {
            outstanding(delivery, targets).all { peer ->
                val link = links.getValue(peer)
                val sealed = link.queue(delivery.body)
                if (sealed) delivery.queued += peer
                sealed || (link.ui.value.storageBlocked && recordRefusal(peer))
            }
        }
        val finished = queued && flush(outstanding(delivery, targets))
        clearModeratedOutbox()
        settle()
        return finished && targets.all { arrived(it, delivery.body) }
    }

    private companion object {
        val noteId = Regex("[0-9]{13}-[0-9a-f-]{36}")
        val finalSendIssues = setOf(ChatIssue.Closed, ChatIssue.Full, ChatIssue.PacketTooLarge)
    }
}

internal class RoomChatPace(
    peerCount: Int,
    private val open: StateFlow<Boolean>,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {
    private val openDelay = if (peerCount <= 2) 1250L else 1100L
    private val closedDelay = if (peerCount == 1) 2200L else 4300L
    private var cooldown = 0L
    private var limitedUntil: TimeMark? = null

    suspend fun waitForCooldown() {
        limitedUntil?.let { delay(-it.elapsedNow()) }
    }

    suspend fun afterPoll(rateLimited: Boolean, warmingUp: Boolean = false) {
        if (rateLimited) {
            // The relay has fixed one-minute limits and does not send Retry-After.
            cooldown = (cooldown * 2).coerceIn(10_000L, 30_000L)
            limitedUntil = timeSource.markNow() + cooldown.milliseconds
            waitForCooldown()
            return
        }
        cooldown = 0L
        limitedUntil = null
        if (warmingUp) return
        // Opening the dialog shortens the wait without exceeding the open cadence.
        delay(openDelay)
        withTimeoutOrNull(closedDelay - openDelay) { open.first { it } }
    }
}
