package io.github.ray.greatpowers.shared.testing

import io.github.ray.greatpowers.shared.engine.CoreEngine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * A [CoreEngine] for the tutorial game: `pure`, seed 1, England, easy bots. It replays
 * `resources/tutorial/`, which `corecli` wrote for that game (Spring 1901 with London
 * supporting Paris to Berlin, then Fall 1901). Each NewGame starts a fresh game id.
 */
class TutorialFakeEngine : CoreEngine {
    private var games = 0
    private val advanced = mutableSetOf<String>()
    val calls = mutableListOf<String>()

    private fun read(name: String): String =
        TutorialFakeEngine::class.java.getResource("/tutorial/$name")?.readText() ?: error("no tutorial fixture $name")

    override suspend fun version(): String = Fixtures.read("version.json")

    override suspend fun variants(): String = Fixtures.read("variants.json")

    override suspend fun newGame(config: String): String {
        calls += "NewGame($config)"
        val variant = Json.parseToJsonElement(config).jsonObject["variant"]?.jsonPrimitive?.content
        if (variant != "pure") throw Exception("unknown_variant: $variant")
        games++
        return read("new.json").replace("\"g1\"", "\"t$games\"")
    }

    override suspend fun state(gameId: String): String = throw Exception("fake: State not scripted")

    override suspend fun legalOrders(gameId: String, nation: String): String {
        calls += "LegalOrders($gameId,$nation)"
        return read(if (gameId in advanced) "legal_f.json" else "legal_s.json")
    }

    override suspend fun submit(gameId: String, nation: String, orders: String): String {
        calls += "Submit($gameId,$nation,$orders)"
        return read("submit.json")
    }

    override suspend fun advance(gameId: String): String {
        calls += "Advance($gameId)"
        advanced += gameId
        return read("advance.json").replace("\"g1\"", "\"$gameId\"")
    }

    override suspend fun replay(gameId: String, turn: Int): String = throw Exception("fake: the tutorial has no history")

    override suspend fun save(gameId: String): String = throw Exception("fake: the tutorial is never saved")

    override suspend fun load(saveJson: String): String = throw Exception("fake: Load not scripted")

    override suspend fun deleteGame(gameId: String): String {
        calls += "DeleteGame($gameId)"
        return "{}"
    }

    override suspend fun graphJson(variant: String): String = throw Exception("fake: no GraphJSON fixture")
}
