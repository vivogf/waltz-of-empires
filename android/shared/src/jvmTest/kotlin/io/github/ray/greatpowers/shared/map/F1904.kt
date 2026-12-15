package io.github.ray.greatpowers.shared.map

import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.AdvanceDto
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.PhaseReportDto
import io.github.ray.greatpowers.shared.model.ReplayDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.ui.ResultsView
import io.github.ray.greatpowers.shared.ui.TurnResultsModel
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * The turn results of the test game (`results/web-classical-history.json`), England the player:
 * [view] opens on [phase] of that turn (its Movement, Retreat and Adjustment parts), [layer] is
 * what the map draws for it, as the game screen builds it.
 */
class HistoryTurn(val phase: PhaseDto, part: Int = 0) {
    private val classical = listOf("Austria", "England", "France", "Germany", "Italy", "Russia", "Turkey")

    private val history by lazy {
        val text = HistoryTurn::class.java.getResource("/results/web-classical-history.json")!!.readText()
        Json.parseToJsonElement(text).jsonObject.getValue("steps").jsonArray.map { it.jsonObject }
    }

    private fun phases(step: JsonObject): List<PhaseReportDto> =
        CoreJson.decodeFromJsonElement(ListSerializer(PhaseReportDto.serializer()), step.getValue("phases"))

    private val step: Int by lazy { history.indexOfFirst { s -> phases(s).any { it.phase == phase } } }

    /** The phase reports of the turn, from [phase] to the end of its season. */
    val reports: List<PhaseReportDto> by lazy {
        val i = step
        (i until minOf(i + 3, history.size)).flatMap { phases(history[it]) }.takeWhile { it.phase.year == phase.year && (it.phase.season == phase.season) }
    }

    /** The game state the turn started from (the start game's other fields, England the player). */
    val before: StateDto by lazy {
        val s = history[step - 1].getValue("state").jsonObject
        CoreJson.decodeFromJsonElement(
            StateDto.serializer(),
            Json.parseToJsonElement(
                JsonObject(
                    Json.parseToJsonElement(Scenarios.read("f-multi.load.json")).jsonObject.getValue("state").jsonObject.toMutableMap().apply {
                        put("units", s.getValue("units")); put("dislodged", s.getValue("dislodged")); put("supplyCenters", s.getValue("supplyCenters"))
                    },
                ).toString(),
            ),
        )
    }

    val view: ResultsView by lazy {
        ResultsView.of(TurnResultsModel.from(reports, "England", classical), reports, before, "England").withPart(part)
    }

    /** The turn as the core's Replay call returns it: the only turn of a game's history. */
    val replayJson: String by lazy { CoreJson.encodeToString(ReplayDto.serializer(), ReplayDto(0, 1, reports, before)) }

    val layer: ResultsLayer by lazy {
        val v = view
        ResultsLayer(v.after.units, v.retreating, v.centresBefore, v.marks, v.centreChanges, v.retreatStarts, v.destroyed)
    }

    /** A game state for the map under the results (the results replace its units and centres). */
    val state: StateDto get() = ShippedMap.start
}

/** The busy Fall 1904 Movement: Serbia ↔ Budapest, Tyrolia and Apulia into Venice, a cut support, Greece destroyed. */
val F1904 = HistoryTurn(PhaseDto(1904, "Fall", "Movement"))

/** Spring 1904: its Retreat part (Serbia retreats to Albania). */
val S1904Retreat = HistoryTurn(PhaseDto(1904, "Spring", "Movement"), part = 1)

/** Fall 1901: three bounces into Belgium, the convoy to Denmark, Venice into Tyrolia. */
val F1901 = HistoryTurn(PhaseDto(1901, "Fall", "Movement"))

/** Spring 1903, the busiest Movement: three units dislodged (Munich, Tyrolia, Venice). */
val S1903 = HistoryTurn(PhaseDto(1903, "Spring", "Movement"))

/** Spring 1903: its Retreat part (Venice to Apulia, Munich to Bohemia, Tyrolia disbanded). */
val S1903Retreat = HistoryTurn(PhaseDto(1903, "Spring", "Movement"), part = 1)

/**
 * The busy Fall 1904 resolved by the core (`results/busy-f1904.json`), with the strength lists
 * the web history lacks: [view] as the results open on it, England the player, and [replayJson]
 * as the core's Replay returns it (the only turn of a game's history).
 */
object BusyF1904 {
    private val classical = listOf("Austria", "England", "France", "Germany", "Italy", "Russia", "Turkey")
    private val root by lazy { Json.parseToJsonElement(BusyF1904::class.java.getResource("/results/busy-f1904.json")!!.readText()).jsonObject }
    val before: StateDto by lazy { CoreJson.decodeFromJsonElement(StateDto.serializer(), root.getValue("before")) }
    val reports: List<PhaseReportDto> by lazy { CoreJson.decodeFromJsonElement(AdvanceDto.serializer(), root.getValue("advance")).phases }
    val view: ResultsView by lazy { ResultsView.of(TurnResultsModel.from(reports, "England", classical), reports, before, "England") }
    val replayJson: String by lazy { CoreJson.encodeToString(ReplayDto.serializer(), ReplayDto(0, 1, reports, before)) }
}
