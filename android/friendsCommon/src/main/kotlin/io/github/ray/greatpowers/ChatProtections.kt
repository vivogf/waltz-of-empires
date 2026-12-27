package io.github.ray.greatpowers

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.ray.greatpowers.shared.engine.CoreJson
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

internal const val PLAY_CHAT_RULES_VERSION = 1

/** Local blocks contain only pair ids. The server acknowledges rules before sending is enabled. */
internal class ChatProtections private constructor(
    private val file: File,
    private val files: FriendsFiles,
    blocked: Set<String>,
    val rulesAccepted: () -> Boolean,
    val acceptRules: suspend (String) -> Unit,
    val report: suspend (String, Long, String?) -> Unit,
) {
    var blocked by mutableStateOf(blocked)
        private set

    suspend fun setBlocked(pair: String, block: Boolean) {
        val next = if (block) blocked + pair else blocked - pair
        withContext(Dispatchers.IO) { files.write(file, CoreJson.encodeToString(next.sorted())) }
        blocked = next
    }

    companion object {
        suspend fun load(
            file: File,
            files: FriendsFiles,
            rulesAccepted: () -> Boolean,
            acceptRules: suspend (String) -> Unit,
            report: suspend (String, Long, String?) -> Unit,
            allowedPairs: Set<String>? = null,
        ): ChatProtections {
            val blocked = withContext(Dispatchers.IO) {
                files.read(file)?.let {
                    require(it.length <= 1_024)
                    CoreJson.decodeFromString<List<String>>(it).also { pairs ->
                        require(pairs.size <= 7 && pairs.all { pair -> pair.length in 1..64 })
                        require(allowedPairs == null || allowedPairs.containsAll(pairs))
                    }.toSet()
                }.orEmpty()
            }
            return ChatProtections(file, files, blocked, rulesAccepted, acceptRules, report)
        }
    }
}
