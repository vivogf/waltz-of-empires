package io.github.ray.greatpowers.shared.engine

/**
 * The core JSON contract (architecture §3.1): one suspend method per exported core function,
 * JSON strings in and out. Implementations throw an exception whose message is the core error
 * text (`"<code>: <detail>"`) when the core returns an error.
 */
interface CoreEngine {
    suspend fun version(): String
    suspend fun variants(): String
    suspend fun newGame(config: String): String
    suspend fun state(gameId: String): String
    suspend fun legalOrders(gameId: String, nation: String): String
    suspend fun submit(gameId: String, nation: String, orders: String): String
    suspend fun advance(gameId: String): String
    suspend fun replay(gameId: String, turn: Int): String
    suspend fun save(gameId: String): String
    suspend fun load(saveJson: String): String
    suspend fun deleteGame(gameId: String): String
    suspend fun graphJson(variant: String): String
}
