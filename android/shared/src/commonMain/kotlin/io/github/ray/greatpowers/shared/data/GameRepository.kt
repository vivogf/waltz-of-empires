package io.github.ray.greatpowers.shared.data

import io.github.ray.greatpowers.shared.engine.CoreEngine
import io.github.ray.greatpowers.shared.engine.CoreException
import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.AdvanceDto
import io.github.ray.greatpowers.shared.model.GameHandleDto
import io.github.ray.greatpowers.shared.model.GraphDto
import io.github.ray.greatpowers.shared.model.NewGameConfig
import io.github.ray.greatpowers.shared.model.OrderTreeDto
import io.github.ray.greatpowers.shared.model.ReplayDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.SubmitRequest
import io.github.ray.greatpowers.shared.model.SubmitResultDto
import io.github.ray.greatpowers.shared.model.VariantDto
import io.github.ray.greatpowers.shared.model.VariantsDto
import io.github.ray.greatpowers.shared.model.VersionDto
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * Typed access to the core: encodes requests, decodes responses into DTOs and turns every
 * core error into a [CoreException]. Game rules stay in the core; this class only translates.
 */
class GameRepository(
    private val engine: CoreEngine,
    private val json: Json = CoreJson,
) {
    suspend fun version(): VersionDto = decode(call { engine.version() })

    suspend fun variants(): List<VariantDto> = decode<VariantsDto>(call { engine.variants() }).variants

    suspend fun newGame(config: NewGameConfig): GameHandleDto =
        decode(call { engine.newGame(json.encodeToString(NewGameConfig.serializer(), config)) })

    suspend fun state(gameId: String): StateDto = decode(call { engine.state(gameId) })

    suspend fun legalOrders(gameId: String, nation: String): OrderTreeDto =
        decode(call { engine.legalOrders(gameId, nation) })

    suspend fun submit(gameId: String, nation: String, orders: List<List<String>>): SubmitResultDto =
        decode(call { engine.submit(gameId, nation, json.encodeToString(SubmitRequest.serializer(), SubmitRequest(orders))) })

    suspend fun advance(gameId: String): AdvanceDto = decode(call { engine.advance(gameId) })

    /** Turn [turn] of the game's history (-1: the last), rebuilt by the core from the save. */
    suspend fun replay(gameId: String, turn: Int): ReplayDto = decode(call { engine.replay(gameId, turn) })

    /** The raw save JSON; Android writes it to disk unchanged. */
    suspend fun save(gameId: String): String = call { engine.save(gameId) }

    suspend fun load(saveJson: String): GameHandleDto = decode(call { engine.load(saveJson) })

    suspend fun deleteGame(gameId: String) {
        call { engine.deleteGame(gameId) }
    }

    suspend fun graph(variant: String): GraphDto = decode(call { engine.graphJson(variant) })

    private suspend fun call(block: suspend () -> String): String =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: CoreException) {
            throw e
        } catch (e: Exception) {
            throw CoreException.fromMessage(e.message, e)
        }

    private inline fun <reified T> decode(raw: String): T =
        try {
            json.decodeFromString<T>(raw)
        } catch (e: SerializationException) {
            throw CoreException("internal", "cannot decode core output: ${e.message}", e)
        } catch (e: IllegalArgumentException) {
            throw CoreException("internal", "cannot decode core output: ${e.message}", e)
        }
}
