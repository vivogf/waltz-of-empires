package io.github.ray.greatpowers

import io.github.ray.greatpowers.shared.engine.CoreJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

/** Keeps only authenticated incoming packet IDs in a separate vault record per pair. */
internal class ChatReadReceipts(private val vault: ChatVault) {
    fun observe(target: ChatTarget) = flow {
        val (scope, name) = storageResult { scope(target).let { it to chatVaultName(it.binding()) } }
            .getOrElse {
                emit(Result.failure<Set<String>>(it))
                return@flow
            }
        changes.onSubscription { emit(name) }.filter { it == name }.collect {
            emit(storageResult { synchronized(ChatReadReceipts::class.java) { read(scope) } })
        }
    }.flowOn(Dispatchers.IO)

    suspend fun mark(target: ChatTarget, ids: List<String>): Result<Set<String>> = withContext(Dispatchers.IO) {
        storageResult {
            val scope = scope(target)
            // A reopened room can overlap a closing dialog's last write.
            val (updated, written) = synchronized(ChatReadReceipts::class.java) {
                val prior = read(scope)
                val next = (ids.asSequence() + prior).distinct().take(CHAT_MAX_MESSAGES.toInt()).toSet()
                val changed = next != prior
                if (changed) {
                    val bytes = CoreJson.encodeToString(next).encodeToByteArray()
                    try {
                        vault.write(scope, bytes)
                    } finally {
                        bytes.fill(0)
                    }
                }
                next to changed
            }
            if (written) changes.emit(chatVaultName(scope.binding()))
            updated
        }
    }

    private fun scope(target: ChatTarget) = ChatVaultScope(
        target.context.serverUrl,
        target.context.roomId,
        target.transport.fingerprint(),
        readReceiptSeat = target.context.ownSeat,
    )

    private fun read(scope: ChatVaultScope): Set<String> {
        val bytes = vault.read(scope) ?: return emptySet()
        try {
            val ids = CoreJson.decodeFromString<Set<String>>(bytes.decodeToString(throwOnInvalidSequence = true))
            require(ids.size <= CHAT_MAX_MESSAGES && ids.all(chatMessageId::matches))
            return ids
        } finally {
            bytes.fill(0)
        }
    }

    private inline fun <T> storageResult(action: () -> T): Result<T> = try {
        Result.success(action())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private companion object {
        // Signals carry only a vault filename and are kept only until delivery.
        val changes = MutableSharedFlow<String>(extraBufferCapacity = 1)
    }
}
