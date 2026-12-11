package io.github.ray.greatpowers.shared.testing

import io.github.ray.greatpowers.shared.engine.CoreEngine
import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.OrderTreeDto
import io.github.ray.greatpowers.shared.model.OrderResultDto
import io.github.ray.greatpowers.shared.model.SubmitRequest
import io.github.ray.greatpowers.shared.model.SubmitResultDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.File

/**
 * Scenario files written by the Go test `TestScenarioFixtures` (core/contract_scenarios_test.go):
 * `<name>.load.json` (Load output), `<name>.legal.json` (LegalOrders of the human) and
 * `<name>.save.json` (the save; F-START has none); turn-animation scenarios also have
 * `<name>.advance.json` (the Advance output after Load and the scenario's orders); order-entry
 * and game-over scenarios have `<name>.advance-<key>.json` per scripted Ready of the human. Regenerate with
 * `cd core && go test . -run TestScenarioFixtures -update`; never edit by hand.
 */
object Scenarios {
    /** Order-entry scenarios (validation contract, Order entry area notes). */
    val names = listOf("f-start", "f-convoy", "f-coast", "f-retreat", "f-build", "f-disband")

    /** The game-over saves of VAL-ORD-034. */
    val gameOver = listOf("f-solo", "f-cap", "f-elim")

    /** Turn-animation scenarios (VAL-ANIM-001); their orders are pending in the save. */
    val animationNames = listOf(
        "f-move", "f-bounce", "f-bounce-standoff", "f-support-cut", "f-dislodge",
        "f-convoy-sc", "f-multi", "f-build-a", "f-perf", "f-own-dislodge",
    )

    /** Scenarios with `<name>.advance.json` (the order-entry ones script their Readys as moves instead). */
    val withAdvance = animationNames

    /**
     * Saves that hold the state another scenario's Advance reached (core spec `play`): after that
     * Advance the fake engine goes on with the second scenario's tree and scripted Readys.
     * F-OWN-DISLODGE stops at the player's Retreat, which F-OWN-RETREAT holds (VAL-RES-011).
     */
    val continuations = mapOf("f-own-dislodge" to "f-own-retreat")

    /** Scenarios with scripted Readys of the human (`<name>.advance-<key>.json`, core spec `moves`). */
    val withMoves = listOf("f-retreat", "f-build", "f-disband") + gameOver + continuations.values

    val all = names + gameOver + animationNames + continuations.values

    private val dir: File by lazy {
        val url = Scenarios::class.java.getResource("/scenarios/f-start.legal.json")
            ?: error("scenarios are missing from the jvmTest resources")
        File(url.toURI()).parentFile
    }

    fun read(fileName: String): String = File(dir, fileName).also { require(it.isFile) { "no scenario file $fileName" } }.readText()

    fun tree(name: String): OrderTreeDto = CoreJson.decodeFromString(OrderTreeDto.serializer(), read("$name.legal.json"))

    fun save(name: String): String = read("$name.save.json")

    /** The Advance output of an animation scenario (its orders are pending in the save). */
    fun advance(name: String): String = read("$name.advance.json")

    /**
     * Scripted Readys of the human in [name]: `<name>.advance-<key>.json` = orders, Advance
     * output, next tree. F-RETREAT's `retreat-bel` and F-DISBAND's `gal-alb` are also their
     * expected turn-animation outcomes (core spec `expectMove`).
     */
    fun moves(name: String): List<ScenarioMove> =
        dir.listFiles().orEmpty().filter { it.name.startsWith("$name.advance-") && it.name.endsWith(".json") }.sortedBy { it.name }.map { f ->
            val o = Json.parseToJsonElement(f.readText()).jsonObject
            ScenarioMove(
                key = f.name.removePrefix("$name.advance-").removeSuffix(".json"),
                orders = o.getValue("orders").jsonArray.map { order -> order.jsonArray.map { it.jsonPrimitive.content } },
                advance = o.getValue("advance").toString(),
                legal = o["legal"]?.takeIf { it !is JsonNull }?.toString(),
            )
        }
}

/** One Ready of the human replayed from the real core: [orders] submitted, then Advance gave [advance]; [legal] is the next tree (null when finished). */
class ScenarioMove(val key: String, val orders: List<List<String>>, val advance: String, val legal: String?)

/**
 * A [CoreEngine] for order-entry UI tests. NewGame opens F-START; Load opens the scenario whose
 * save it gets. LegalOrders returns the scenario's tree; Submit accepts exactly the tree paths
 * (as the core does) unless [rejects] names an error for an order's source; Advance from F-START
 * replays the Go fixture of the scripted game (Fall 1901 Movement next); with an [advanceGate]
 * it first waits until the test completes the gate (no wall-clock delay, so a slow machine
 * cannot end the Advance early). Advance in another scenario replays the scripted move whose orders
 * equal the last Submit (as the real core answered them) and fails when there is none. After the
 * Advance of a scenario with a [Scenarios.continuations] entry the game goes on as that scenario.
 * [legal] replaces the opening tree. [submitCalls] and [advanceCalls] count the calls. With
 * [graph] GraphJSON of classical replays the Go fixture; otherwise it fails (as before).
 */
class ScenarioFakeEngine(
    var advanceGate: CompletableDeferred<Unit>? = null,
    var rejects: Map<String, String> = emptyMap(),
    var graph: Boolean = false,
) : CoreEngine {
    private var scenario = "f-start"
    private var advanced = false
    private var state: String? = null
    private var nextLegal: String? = null

    /** Replaces the scenario's opening tree (a test needs a shape no fixture has). */
    var legal: String? = null

    @Volatile var submitCalls = 0
        private set
    @Volatile var advanceCalls = 0
        private set
    @Volatile var stateCalls = 0
        private set
    @Volatile var legalCalls = 0
        private set
    @Volatile var saveCalls = 0
        private set
    @Volatile var graphCalls = 0
        private set
    val submitted = mutableListOf<List<List<String>>>()

    override suspend fun version(): String = Fixtures.read("version.json")
    override suspend fun variants(): String = Fixtures.read("variants.json")

    override suspend fun newGame(config: String): String = open("f-start")

    override suspend fun load(saveJson: String): String {
        val name = Scenarios.all.firstOrNull { n -> runCatching { Scenarios.save(n).trim() == saveJson.trim() }.getOrDefault(false) }
            ?: throw Exception("save: not a scenario")
        return open(name)
    }

    private fun open(name: String): String {
        scenario = name
        advanced = false
        played.clear()
        nextLegal = null
        val load = Scenarios.read("$name.load.json")
        state = Json.parseToJsonElement(load).jsonObject.getValue("state").toString()
        return load
    }

    override suspend fun state(gameId: String): String {
        stateCalls++
        return state ?: throw Exception("unknown_game: $gameId")
    }

    override suspend fun legalOrders(gameId: String, nation: String): String {
        legalCalls++
        return when {
            !advanced -> legal ?: Scenarios.read("$scenario.legal.json")
            scenario == "f-start" -> Fixtures.read("legal_orders_classical_england_f1901m.json")
            else -> nextLegal ?: throw Exception("fake: no LegalOrders after the scripted advance of $scenario")
        }
    }

    override suspend fun submit(gameId: String, nation: String, orders: String): String {
        submitCalls++
        val list = CoreJson.decodeFromString(SubmitRequest.serializer(), orders).orders
        submitted += list
        val tree = CoreJson.decodeFromString(OrderTreeDto.serializer(), legalOrders(gameId, nation))
        val paths = tree.paths().toSet()
        val results = list.map { o ->
            val reject = rejects[o.first().substringBefore('/')]
            when {
                reject != null -> OrderResultDto(o, ok = false, error = reject)
                o in paths -> OrderResultDto(o, ok = true)
                else -> OrderResultDto(o, ok = false, error = "illegal_order: ${o.joinToString(" ")} is not a legal order")
            }
        }
        return CoreJson.encodeToString(SubmitResultDto.serializer(), SubmitResultDto(results, results.count { it.ok }))
    }

    override suspend fun advance(gameId: String): String {
        advanceCalls++
        advanceGate?.await()
        if (advanced) throw Exception("fake: no second Advance for $scenario")
        val out = when {
            scenario == "f-start" -> Fixtures.read("advance_classical_england_s1901m.json")
            scenario in Scenarios.withAdvance -> Scenarios.advance(scenario)
            else -> {
                val sent = submitted.lastOrNull().orEmpty()
                val script = Scenarios.moves(scenario).firstOrNull { it.orders == sent }
                    ?: throw Exception("fake: no scripted advance of $scenario for $sent")
                nextLegal = script.legal
                script.advance
            }
        }
        val before = state
        state = Json.parseToJsonElement(out).jsonObject.getValue("state").toString()
        played += before to Json.parseToJsonElement(out).jsonObject.getValue("phases").toString()
        Scenarios.continuations[scenario]?.let { next ->
            // The game goes on as [next]: its tree, then its scripted Readys (not advanced yet).
            scenario = next
            nextLegal = null
            return out
        }
        if (scenario in Scenarios.withAdvance) nextLegal = stubLegal(state!!)
        advanced = true
        return out
    }

    /** A legal tree with no orders, so the panel can open after a canned animation advance. */
    private fun stubLegal(stateJson: String): String {
        val o = Json.parseToJsonElement(stateJson).jsonObject
        val phase = o.getValue("phase").toString()
        val human = o["human"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() } ?: "England"
        return """{"nation":"$human","phase":$phase,"maxOrders":0,"mustDisband":0,"tree":{}}"""
    }

    /** The turns this fake played since the scenario opened: the state before each Advance and its phases. */
    private val played = mutableListOf<Pair<String?, String>>()

    @Volatile var replayCalls = 0
        private set

    /** Replays the Advances played since the scenario opened (the save's earlier history is not known here). */
    override suspend fun replay(gameId: String, turn: Int): String {
        replayCalls++
        val n = played.size
        if (n == 0 && turn == -1) return """{"turn":-1,"turns":0,"phases":[],"before":null,"diverged":false}"""
        val t = if (turn == -1) n - 1 else turn
        if (t !in 0 until n) throw Exception("bad_config: turn $turn of $n")
        val (before, phases) = played[t]
        return """{"turn":$t,"turns":$n,"phases":$phases,"before":${before ?: "null"},"diverged":false}"""
    }

    override suspend fun save(gameId: String): String {
        saveCalls++
        throw Exception("fake: no Save")
    }
    override suspend fun deleteGame(gameId: String): String = "{}"
    override suspend fun graphJson(variant: String): String {
        graphCalls++
        if (graph && variant == "classical") return Fixtures.read("graph_classical.json")
        throw Exception("fake: no GraphJSON")
    }
}
