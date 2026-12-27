package io.github.ray.greatpowers.desktop

import io.github.ray.greatpowers.shared.engine.CoreEngine
import java.io.IOException
import java.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Only one call at a time owns the engine pipes, including the full response read. */
internal class SidecarEngine(private val executable: Path) : CoreEngine {
    private val lock = Mutex()
    @Volatile private var session: Session? = null
    @Volatile private var unavailable = false

    private class Session(val process: Process) {
        val requests = process.outputStream.buffered()
        val responses = process.inputStream.bufferedReader(Charsets.UTF_8)

        fun close() {
            process.destroyForcibly()
            runCatching { requests.close() }
            runCatching { responses.close() }
        }
    }

    private suspend fun call(method: String, vararg args: String): String = withContext(Dispatchers.IO) {
        lock.withLock {
            if (unavailable) throw IOException("engine: restart the app to reconnect")
            val request = buildJsonObject {
                put("method", method)
                putJsonArray("args") { args.forEach { add(it) } }
            }.toString().toByteArray(Charsets.UTF_8)
            // Check before writing. The Go side stops reading an oversized frame.
            if (request.size > 64 * 1024 * 1024) throw IOException("engine: request exceeds 64 MiB")
            val response = try {
                val active = session ?: Session(
                    ProcessBuilder(executable.toAbsolutePath().toString())
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .start(),
                ).also { session = it }
                if (unavailable) throw IOException("engine closed")
                active.requests.write(request)
                active.requests.write('\n'.code)
                active.requests.flush()
                val line = active.responses.readLine() ?: throw IOException("engine ended")
                val fields = Json.parseToJsonElement(line).jsonObject
                val result = fields["result"]?.jsonPrimitive?.contentOrNull
                val error = fields["error"]?.jsonPrimitive?.contentOrNull
                if ((result == null) == (error == null)) throw IOException("invalid engine response")
                result to error
            } catch (e: IOException) {
                throw disconnected(e)
            } catch (e: IllegalArgumentException) {
                throw disconnected(e)
            }
            response.first ?: throw IllegalArgumentException(checkNotNull(response.second))
        }
    }

    private fun disconnected(cause: Exception): IOException {
        unavailable = true
        session?.close()
        session = null
        return IOException("engine: local engine connection ended", cause)
    }

    suspend fun close() = withContext(Dispatchers.IO) {
        unavailable = true
        // Unblock a read after the window's graceful shutdown window has expired.
        session?.process?.destroyForcibly()
        lock.withLock {
            session?.close()
            session = null
        }
    }

    override suspend fun version() = call("version")
    override suspend fun variants() = call("variants")
    override suspend fun newGame(config: String) = call("newGame", config)
    override suspend fun state(gameId: String) = call("state", gameId)
    override suspend fun legalOrders(gameId: String, nation: String) = call("legalOrders", gameId, nation)
    override suspend fun submit(gameId: String, nation: String, orders: String) = call("submit", gameId, nation, orders)
    override suspend fun advance(gameId: String) = call("advance", gameId)
    override suspend fun replay(gameId: String, turn: Int) = call("replay", gameId, turn.toString())
    override suspend fun save(gameId: String) = call("save", gameId)
    override suspend fun load(saveJson: String) = call("load", saveJson)
    override suspend fun deleteGame(gameId: String) = call("deleteGame", gameId)
    override suspend fun graphJson(variant: String) = call("graphJson", variant)
}
