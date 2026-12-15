package io.github.ray.greatpowers.shared.map

import io.github.ray.greatpowers.shared.engine.CoreEngine
import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.PhaseReportDto
import io.github.ray.greatpowers.shared.model.ReplayDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.testing.FakeCoreEngine
import io.github.ray.greatpowers.shared.ui.ResultsView
import io.github.ray.greatpowers.shared.ui.TurnResultsModel
import io.github.ray.greatpowers.shared.ui.newGameConfig
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * An Ancient Mediterranean game between hard bots (`results/am-bot-game.json`, seed 7, made by
 * core/cmd/botgame): every Fall of its first six years and the busy Spring of year 6, Rome the
 * player. No unit convoys in it.
 */
object AmBotGame {
    const val PLAYER = "Rome"
    private val nations = listOf("Carthage", "Egypt", "Greece", "Persia", "Rome")
    private val root by lazy { Json.parseToJsonElement(AmBotGame::class.java.getResource("/results/am-bot-game.json")!!.readText()).jsonObject }

    val model: MapModel by lazy { ShippedMap.modelOf("ancientmediterranean") }

    /** The new game's config as the app sends it for this game. */
    val config = newGameConfig(PLAYER, "normal", seed = 7, variant = "ancientmediterranean")

    /** The start of the game, Rome the player. */
    private val initialJson: String by lazy {
        JsonObject(root.getValue("initial").jsonObject.toMutableMap().apply { put("human", JsonPrimitive(PLAYER)) }).toString()
    }

    val start: StateDto by lazy { CoreJson.decodeFromString(StateDto.serializer(), initialJson) }

    /** The season names in the file, in game order: "Fall 1" … "Fall 6", "Spring 6". */
    val seasons: List<String> by lazy { root.getValue("seasons").jsonArray.map { it.jsonObject.getValue("name").jsonPrimitive.content } }

    /**
     * An engine that serves the start of the game with Rome's legal orders, and [replay] as every
     * turn of its history.
     */
    fun engine(replay: String?): CoreEngine = object : CoreEngine by FakeCoreEngine() {
        override suspend fun newGame(config: String) = """{"gameId":"g1","state":$initialJson}"""
        override suspend fun state(gameId: String) = initialJson
        override suspend fun legalOrders(gameId: String, nation: String) = root.getValue("legal").jsonObject.getValue(PLAYER).toString()
        override suspend fun replay(gameId: String, turn: Int): String = replay ?: error("no replay")
    }

    /** Season [name] of the game, opened on its part [part] (Movement, Retreat, Adjustment). */
    class Turn(val name: String, part: Int = 0) {
        private val season by lazy { root.getValue("seasons").jsonArray.map { it.jsonObject }.single { it.getValue("name").jsonPrimitive.content == name } }
        val reports: List<PhaseReportDto> by lazy { CoreJson.decodeFromJsonElement(ListSerializer(PhaseReportDto.serializer()), season.getValue("phases")) }
        val before: StateDto by lazy { CoreJson.decodeFromJsonElement(StateDto.serializer(), season.getValue("before")) }
        val view: ResultsView by lazy { ResultsView.of(TurnResultsModel.from(reports, PLAYER, nations), reports, before, PLAYER).withPart(part) }

        /** The turn as the core's Replay call returns it: the only turn of a game's history. */
        val replayJson: String by lazy { CoreJson.encodeToString(ReplayDto.serializer(), ReplayDto(0, 1, reports, before)) }

        val layer: ResultsLayer by lazy {
            val v = view
            ResultsLayer(v.after.units, v.retreating, v.centresBefore, v.marks, v.centreChanges, v.retreatStarts, v.destroyed)
        }

        /** A game state for the map under the results (the results replace its units and centres). */
        val state: StateDto get() = start
    }
}
