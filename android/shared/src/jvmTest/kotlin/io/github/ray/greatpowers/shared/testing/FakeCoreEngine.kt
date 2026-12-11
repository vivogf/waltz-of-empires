package io.github.ray.greatpowers.shared.testing

import io.github.ray.greatpowers.shared.engine.CoreEngine
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class FixtureError(val call: String, val args: List<String>, val error: String)

/**
 * A [CoreEngine] that replays the Go fixtures. It follows the scripted classical game of
 * `TestExportFixtures` (seed 1, human England): Spring 1901 Movement → Fall 1901 Movement →
 * Fall 1901 Adjustment. Calls listed in `errors.json` fail with the recorded Go error text, the
 * way gomobile raises a Go error as an exception.
 */
class FakeCoreEngine : CoreEngine {
    private val steps = listOf("s1901m", "f1901m", "f1901a")
    private var step = 0
    private var lastAdvanceState: String? = null
    private val games = mutableSetOf<String>()

    /** True between a Submit and the next Advance, so Save replays the submitted-orders save. */
    private var submittedThisStep = false

    /** Every call as `name(args…)`, for assertions. */
    val calls = mutableListOf<String>()

    private val errors: List<FixtureError> =
        Json.decodeFromString(Fixtures.read("errors.json"))

    private val key get() = steps[step]

    private fun record(call: String, vararg args: String) {
        calls += "$call(${args.joinToString(",")})"
        errors.firstOrNull { it.call == call && it.args == args.toList() }?.let { throw Exception(it.error) }
    }

    private fun requireGame(gameId: String) {
        if (gameId !in games) throw Exception("unknown_game: $gameId")
    }

    private fun scripted(prefix: String): String {
        val name = "${prefix}_classical_england_$key.json"
        return runCatching { Fixtures.read(name) }.getOrElse { throw Exception("fake: no fixture $name") }
    }

    override suspend fun version(): String {
        record("Version")
        return Fixtures.read("version.json")
    }

    override suspend fun variants(): String {
        record("Variants")
        return Fixtures.read("variants.json")
    }

    override suspend fun newGame(config: String): String {
        record("NewGame", config)
        val variant = Json.parseToJsonElement(config).jsonObject["variant"]?.jsonPrimitive?.content
        if (variant != "classical") throw Exception("unknown_variant: $variant")
        step = 0
        lastAdvanceState = null
        submittedThisStep = false
        games += "g1"
        return Fixtures.read("new_game_classical_england.json")
    }

    override suspend fun state(gameId: String): String {
        record("State", gameId)
        requireGame(gameId)
        val name = "state_classical_england_$key.json"
        return if (name in Fixtures.fileNames()) Fixtures.read(name)
        else lastAdvanceState ?: throw Exception("fake: no state for $key")
    }

    override suspend fun legalOrders(gameId: String, nation: String): String {
        record("LegalOrders", gameId, nation)
        requireGame(gameId)
        return scripted("legal_orders")
    }

    override suspend fun submit(gameId: String, nation: String, orders: String): String {
        record("Submit", gameId, nation, orders)
        requireGame(gameId)
        submittedThisStep = true
        return scripted("submit")
    }

    override suspend fun advance(gameId: String): String {
        record("Advance", gameId)
        requireGame(gameId)
        val out = scripted("advance")
        lastAdvanceState = Json.parseToJsonElement(out).jsonObject.getValue("state").toString()
        step++
        submittedThisStep = false
        return out
    }

    /**
     * The scripted game's turns so far, as the core rebuilds them: turn t is the Advance fixture
     * of step t (botThinkMs empty), played from the state before it.
     */
    override suspend fun replay(gameId: String, turn: Int): String {
        record("Replay", gameId, turn.toString())
        requireGame(gameId)
        val turns = step
        if (turns == 0 && turn == -1) return """{"turn":-1,"turns":0,"phases":[],"before":null,"diverged":false}"""
        val t = if (turn == -1) turns - 1 else turn
        if (t !in 0 until turns) throw Exception("bad_config: turn $turn of $turns")
        fun advance(s: Int) = Json.parseToJsonElement(Fixtures.read("advance_classical_england_${steps[s]}.json")).jsonObject
        val before = if (t == 0) Json.parseToJsonElement(Fixtures.read("new_game_classical_england.json")).jsonObject.getValue("state") else advance(t - 1).getValue("state")
        val phases = JsonArray(advance(t).getValue("phases").jsonArray.map { p -> JsonObject(p.jsonObject + ("botThinkMs" to JsonObject(emptyMap()))) })
        return JsonObject(mapOf("turn" to JsonPrimitive(t), "turns" to JsonPrimitive(turns), "phases" to phases, "before" to before, "diverged" to JsonPrimitive(false))).toString()
    }

    override suspend fun save(gameId: String): String {
        record("Save", gameId)
        requireGame(gameId)
        return scripted(if (submittedThisStep) "save_submitted" else "save").trimEnd()
    }

    override suspend fun load(saveJson: String): String {
        record("Load", saveJson)
        if (saveJson.trim() != Fixtures.read("save_classical_england_f1901a.json").trim()) {
            throw Exception("fake: only save_classical_england_f1901a.json can be loaded")
        }
        games += "g1"
        step = steps.indexOf("f1901a")
        submittedThisStep = false
        return Fixtures.read("load_classical_england_f1901a.json")
    }

    override suspend fun deleteGame(gameId: String): String {
        record("DeleteGame", gameId)
        requireGame(gameId)
        games -= gameId
        return "{}"
    }

    override suspend fun graphJson(variant: String): String {
        record("GraphJSON", variant)
        throw Exception("fake: no GraphJSON fixture")
    }
}
