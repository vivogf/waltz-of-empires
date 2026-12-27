package io.github.ray.greatpowers.shared.testing

import io.github.ray.greatpowers.shared.engine.CoreEngine
import io.github.ray.greatpowers.shared.tutorial.TutorialScenarios
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * A [CoreEngine] for the interactive real-Europe tutorial ([TutorialScenarios]): serves `load`,
 * `legalOrders`, `submit` and `advance` for the deterministic `classical` scenarios.
 *
 * Leaves [TutorialFakeEngine] untouched so legacy `pure` map tests stay green.
 */
class ClassicalTutorialFakeEngine : CoreEngine {
    private var games = 0
    private val loaded = mutableMapOf<String, Int>()
    private val submitted = mutableMapOf<String, List<List<String>>>()
    val calls = mutableListOf<String>()

    override suspend fun version(): String = Fixtures.read("version.json")

    override suspend fun variants(): String = Fixtures.read("variants.json")

    override suspend fun newGame(config: String): String =
        throw Exception("fake: classical tutorial uses loadTransient, not newGame")

    override suspend fun load(saveJson: String): String {
        calls += "Load"
        val lesson = TutorialScenarios.all.firstOrNull { it.saveJson == saveJson }?.lesson
            ?: error("fake: unexpected tutorial saveJson")
        games++
        val id = "ct$games"
        loaded[id] = lesson
        submitted[id] = emptyList()
        return buildJsonObject {
            put("gameId", id)
            put("state", stateFor(id, lesson, resolved = false, orders = emptyList()))
        }.toString()
    }

    override suspend fun state(gameId: String): String = throw Exception("fake: State not scripted")

    override suspend fun legalOrders(gameId: String, nation: String): String {
        calls += "LegalOrders($gameId,$nation)"
        val lesson = loaded[gameId] ?: error("unknown game $gameId")
        return when (lesson) {
            TutorialScenarios.LESSON_MOVE_HOLD -> LEGAL_MOVE_HOLD
            TutorialScenarios.LESSON_SUPPORT_HOLD -> LEGAL_SUPPORT_HOLD
            TutorialScenarios.LESSON_LANDING -> LEGAL_L1
            TutorialScenarios.LESSON_CUT_SUPPORT -> LEGAL_L2
            TutorialScenarios.LESSON_BUILD -> LEGAL_L3
            else -> error("unexpected lesson $lesson")
        }
    }

    override suspend fun submit(gameId: String, nation: String, orders: String): String {
        calls += "Submit($gameId,$nation,$orders)"
        val list = Json.parseToJsonElement(orders).jsonObject["orders"]?.jsonArray.orEmpty()
            .map { row -> row.jsonArray.map { it.jsonPrimitive.content } }
        submitted[gameId] = list
        return buildJsonObject {
            put("accepted", list.size)
            put(
                "results",
                buildJsonArray {
                    for (o in list) {
                        add(
                            buildJsonObject {
                                put("ok", true)
                                put("order", buildJsonArray { o.forEach { add(JsonPrimitive(it)) } })
                            },
                        )
                    }
                },
            )
        }.toString()
    }

    override suspend fun advance(gameId: String): String {
        calls += "Advance($gameId)"
        val lesson = loaded[gameId] ?: error("unknown game $gameId")
        val orders = submitted[gameId].orEmpty()
        val after = stateFor(gameId, lesson, resolved = true, orders = orders)
        val phases = phasesFor(lesson, orders)
        return buildJsonObject {
            put("phases", phases)
            put("state", after)
        }.toString()
    }

    override suspend fun replay(gameId: String, turn: Int): String = throw Exception("fake: tutorial has no history")

    override suspend fun save(gameId: String): String = throw Exception("fake: tutorial is never saved")

    override suspend fun deleteGame(gameId: String): String {
        calls += "DeleteGame($gameId)"
        loaded.remove(gameId)
        submitted.remove(gameId)
        return "{}"
    }

    override suspend fun graphJson(variant: String): String = throw Exception("fake: no GraphJSON fixture")

    private fun isPlan2(lesson: Int, orders: List<List<String>>): Boolean {
        val bySrc = orders.filterNot { it.getOrNull(1) == "Hold" }.associateBy { it.first() }
        val scenario = TutorialScenarios.forLesson(lesson)
        val target = scenario.plan2.orders.filterNot { it.getOrNull(1) == "Hold" }.associateBy { it.first() }
        return bySrc == target
    }

    private fun builtUnitType(orders: List<List<String>>): String? =
        orders.firstOrNull { it.getOrNull(0) == "lon" && it.getOrNull(1) == "Build" }?.getOrNull(2)

    private fun unitObj(province: String, nation: String, type: String): JsonObject = buildJsonObject {
        put("province", province)
        put("nation", nation)
        put("type", type)
    }

    private fun phaseObj(season: String, type: String, year: Int): JsonObject = buildJsonObject {
        put("season", season)
        put("type", type)
        put("year", year)
    }

    private fun stateFor(gameId: String, lesson: Int, resolved: Boolean, orders: List<List<String>>): JsonObject {
        val dislodged = lesson == TutorialScenarios.LESSON_SUPPORT_HOLD && resolved && !isPlan2(lesson, orders)
        val phase = when {
            dislodged -> phaseObj("Spring", "Retreat", 1901)
            lesson == TutorialScenarios.LESSON_BUILD && !resolved -> phaseObj("Fall", "Adjustment", 1901)
            lesson == TutorialScenarios.LESSON_BUILD && resolved -> phaseObj("Spring", "Movement", 1902)
            !resolved -> phaseObj("Spring", "Movement", 1901)
            else -> phaseObj("Fall", "Movement", 1901)
        }
        val units = when (lesson) {
            TutorialScenarios.LESSON_MOVE_HOLD ->
                listOf(unitObj(if (resolved && isPlan2(lesson, orders)) "wal" else "lon", "England", "Army"))
            TutorialScenarios.LESSON_SUPPORT_HOLD -> listOf(
                unitObj("bel", if (dislodged) "France" else "England", "Army"),
                unitObj("eng", "England", "Fleet"),
                unitObj("bur", "France", "Army"),
            ) + if (dislodged) emptyList() else listOf(unitObj("pic", "France", "Army"))
            TutorialScenarios.LESSON_LANDING -> if (resolved && isPlan2(lesson, orders)) {
                listOf(
                    unitObj("bre", "England", "Army"),
                    unitObj("eng", "England", "Fleet"),
                    unitObj("mid", "England", "Fleet"),
                    unitObj("pic", "France", "Army"),
                )
            } else {
                listOf(
                    unitObj("bre", "France", "Army"),
                    unitObj("eng", "England", "Fleet"),
                    unitObj("lon", "England", "Army"),
                    unitObj("mid", "England", "Fleet"),
                )
            }
            TutorialScenarios.LESSON_CUT_SUPPORT -> if (resolved && isPlan2(lesson, orders)) {
                listOf(
                    unitObj("bre", "England", "Army"),
                    unitObj("bur", "France", "Army"),
                    unitObj("eng", "England", "Fleet"),
                    unitObj("par", "France", "Army"),
                    unitObj("pic", "England", "Army"),
                )
            } else {
                listOf(
                    unitObj("bel", "England", "Army"),
                    unitObj("bre", "England", "Army"),
                    unitObj("eng", "England", "Fleet"),
                    unitObj("par", "France", "Army"),
                    unitObj("pic", "France", "Army"),
                )
            }
            else -> buildList {
                add(unitObj("bre", "England", "Army"))
                add(unitObj("eng", "England", "Fleet"))
                add(unitObj("mar", "France", "Army"))
                add(unitObj("mid", "England", "Fleet"))
                add(unitObj("par", "France", "Army"))
                if (resolved) builtUnitType(orders)?.let { add(unitObj("lon", "England", it)) }
            }
        }
        val scs = when (lesson) {
            TutorialScenarios.LESSON_MOVE_HOLD -> mapOf("lon" to "England")
            TutorialScenarios.LESSON_SUPPORT_HOLD -> mapOf("lon" to "England", "bel" to "England", "par" to "France")
            TutorialScenarios.LESSON_LANDING -> mapOf(
                "bre" to "France", "edi" to "England", "lon" to "England", "lvp" to "England", "mar" to "France", "par" to "France",
            )
            TutorialScenarios.LESSON_CUT_SUPPORT -> mapOf(
                "bel" to "England", "bre" to "England", "edi" to "England", "lon" to "England", "lvp" to "England", "mar" to "France", "par" to "France",
            )
            else -> mapOf(
                "bre" to "England", "edi" to "England", "lon" to "England", "lvp" to "England", "mar" to "France", "par" to "France",
            )
        }
        val scCounts = scs.values.groupingBy { it }.eachCount()
        val unitCounts = units.map { it["nation"]!!.jsonPrimitive.content }.groupingBy { it }.eachCount()
        val adjustments = scCounts.keys.union(unitCounts.keys).associateWith { (scCounts[it] ?: 0) - (unitCounts[it] ?: 0) }
        return buildJsonObject {
            put("gameId", gameId)
            put("variant", "classical")
            put("seed", 1L)
            put("human", "England")
            put("phase", phase)
            put("units", JsonArray(units))
            put("supplyCenters", buildJsonObject { scs.forEach { (k, v) -> put(k, v) } })
            put("dislodged", if (dislodged) JsonArray(listOf(belgiumDislodged("attackerFrom"))) else JsonArray(emptyList()))
            put("control", buildJsonObject {
                put("cly", "England"); put("gas", "France"); put("pic", "France"); put("wal", "England"); put("yor", "England")
            })
            put("scCounts", buildJsonObject { scCounts.forEach { (k, v) -> put(k, v) } })
            put("adjustments", buildJsonObject { adjustments.forEach { (k, v) -> put(k, v) } })
            put("pendingOrders", buildJsonObject {})
            put("winner", "")
            put("finished", false)
            put("draw", false)
        }
    }

    private fun emptyReport(phase: JsonObject): JsonObject = buildJsonObject {
        put("phase", phase)
        put("orders", JsonArray(emptyList()))
        put("moves", JsonArray(emptyList()))
        put("bounces", JsonArray(emptyList()))
        put("dislodged", JsonArray(emptyList()))
        put("retreats", JsonArray(emptyList()))
        put("disbanded", JsonArray(emptyList()))
        put("built", JsonArray(emptyList()))
        put("scChanges", JsonArray(emptyList()))
        put("botThinkMs", buildJsonObject {})
        put("strengths", JsonArray(emptyList()))
        put("holds", JsonArray(emptyList()))
        put("supports", JsonArray(emptyList()))
    }

    private fun belgiumDislodged(attackerKey: String): JsonObject = buildJsonObject {
        put("province", "bel")
        put("nation", "England")
        put("type", "Army")
        put(attackerKey, "pic")
    }

    private fun phasesFor(lesson: Int, orders: List<List<String>>): JsonArray = buildJsonArray {
        when (lesson) {
            TutorialScenarios.LESSON_MOVE_HOLD -> add(buildJsonObject {
                emptyReport(phaseObj("Spring", "Movement", 1901)).forEach { (key, value) -> put(key, value) }
                if (isPlan2(lesson, orders)) {
                    put("moves", buildJsonArray {
                        add(buildJsonObject {
                            put("from", "lon"); put("to", "wal"); put("nation", "England"); put("type", "Army")
                        })
                    })
                }
            })
            TutorialScenarios.LESSON_SUPPORT_HOLD -> add(buildJsonObject {
                emptyReport(phaseObj("Spring", "Movement", 1901)).forEach { (key, value) -> put(key, value) }
                if (!isPlan2(lesson, orders)) {
                    put("moves", buildJsonArray {
                        add(buildJsonObject {
                            put("from", "pic"); put("to", "bel"); put("nation", "France"); put("type", "Army")
                        })
                    })
                    put("dislodged", JsonArray(listOf(belgiumDislodged("by"))))
                }
            })
            TutorialScenarios.LESSON_LANDING -> {
                val win = isPlan2(lesson, orders)
                add(
                    buildJsonObject {
                        put("phase", phaseObj("Spring", "Movement", 1901))
                        put("orders", JsonArray(emptyList()))
                        put(
                            "moves",
                            if (win) buildJsonArray {
                                add(buildJsonObject {
                                    put("from", "lon"); put("to", "bre"); put("nation", "England"); put("type", "Army")
                                    put("via", buildJsonArray { add(JsonPrimitive("eng")) })
                                })
                            } else JsonArray(emptyList()),
                        )
                        put(
                            "bounces",
                            if (win) JsonArray(emptyList()) else buildJsonArray {
                                add(buildJsonObject {
                                    put("province", "bre")
                                    put("nations", buildJsonArray { add(JsonPrimitive("England")) })
                                })
                            },
                        )
                        put(
                            "dislodged",
                            if (win) buildJsonArray {
                                add(buildJsonObject { put("province", "bre"); put("nation", "France"); put("type", "Army"); put("by", "lon") })
                            } else JsonArray(emptyList()),
                        )
                        put("retreats", JsonArray(emptyList()))
                        put("disbanded", JsonArray(emptyList()))
                        put("built", JsonArray(emptyList()))
                        put("scChanges", JsonArray(emptyList()))
                        put("botThinkMs", buildJsonObject {})
                        put("strengths", JsonArray(emptyList()))
                        put("holds", JsonArray(emptyList()))
                        put("supports", JsonArray(emptyList()))
                    },
                )
                add(emptyReport(phaseObj("Spring", "Retreat", 1901)))
            }
            TutorialScenarios.LESSON_CUT_SUPPORT -> {
                val win = isPlan2(lesson, orders)
                add(
                    buildJsonObject {
                        put("phase", phaseObj("Spring", "Movement", 1901))
                        put("orders", JsonArray(emptyList()))
                        put(
                            "moves",
                            if (win) buildJsonArray {
                                add(buildJsonObject { put("from", "bel"); put("to", "pic"); put("nation", "England"); put("type", "Army") })
                            } else JsonArray(emptyList()),
                        )
                        put(
                            "bounces",
                            buildJsonArray {
                                add(buildJsonObject {
                                    put("province", if (win) "par" else "pic")
                                    put("nations", buildJsonArray { add(JsonPrimitive("England")) })
                                })
                            },
                        )
                        put(
                            "dislodged",
                            if (win) buildJsonArray {
                                add(buildJsonObject { put("province", "pic"); put("nation", "France"); put("type", "Army"); put("by", "bel") })
                            } else JsonArray(emptyList()),
                        )
                        put("retreats", JsonArray(emptyList()))
                        put("disbanded", JsonArray(emptyList()))
                        put("built", JsonArray(emptyList()))
                        put("scChanges", JsonArray(emptyList()))
                        put("botThinkMs", buildJsonObject {})
                        put("strengths", JsonArray(emptyList()))
                        put("holds", JsonArray(emptyList()))
                        put("supports", JsonArray(emptyList()))
                    },
                )
                add(emptyReport(phaseObj("Spring", "Retreat", 1901)))
            }
            TutorialScenarios.LESSON_BUILD -> {
                val unitType = builtUnitType(orders)
                add(
                    buildJsonObject {
                        put("phase", phaseObj("Fall", "Adjustment", 1901))
                        put("orders", JsonArray(emptyList()))
                        put("moves", JsonArray(emptyList()))
                        put("bounces", JsonArray(emptyList()))
                        put("dislodged", JsonArray(emptyList()))
                        put("retreats", JsonArray(emptyList()))
                        put("disbanded", JsonArray(emptyList()))
                        put(
                            "built",
                            if (unitType != null) buildJsonArray { add(unitObj("lon", "England", unitType)) }
                            else JsonArray(emptyList()),
                        )
                        put("scChanges", JsonArray(emptyList()))
                        put("botThinkMs", buildJsonObject {})
                        put("strengths", JsonArray(emptyList()))
                        put("holds", JsonArray(emptyList()))
                        put("supports", JsonArray(emptyList()))
                    },
                )
            }
        }
    }

    companion object {
        private const val LEGAL_MOVE_HOLD =
            """{"maxOrders":1,"mustDisband":0,"nation":"England","phase":{"season":"Spring","type":"Movement","year":1901},"tree":{"lon":{"Hold":{},"Move":{"wal":{},"yor":{}}}}}"""

        private const val LEGAL_SUPPORT_HOLD =
            """{"maxOrders":2,"mustDisband":0,"nation":"England","phase":{"season":"Spring","type":"Movement","year":1901},"tree":{"bel":{"Hold":{},"Move":{"bur":{},"hol":{},"pic":{},"ruh":{}}},"eng":{"Hold":{},"Move":{"bel":{},"bre":{},"lon":{},"pic":{},"wal":{}},"Support":{"bel":{"bel":{},"pic":{}}}}}}"""

        private const val LEGAL_L1 =
            """{"maxOrders":3,"mustDisband":0,"nation":"England","phase":{"season":"Spring","type":"Movement","year":1901},"tree":{"eng":{"Convoy":{"bre":{"bel":{},"gas":{},"lon":{},"naf":{},"pic":{},"por":{},"spa":{},"wal":{}},"lon":{"bel":{},"bre":{},"gas":{},"naf":{},"pic":{},"por":{},"spa":{},"wal":{}}},"Hold":{},"Move":{"bel":{},"bre":{},"iri":{},"lon":{},"mid":{},"nth":{},"pic":{},"wal":{}},"Support":{"bre":{"bre":{},"pic":{}},"lon":{"lon":{},"wal":{}},"mid":{"bre":{},"iri":{},"mid":{}}}},"lon":{"Hold":{},"Move":{"bel":{},"bre":{},"gas":{},"naf":{},"pic":{},"por":{},"spa":{},"wal":{},"yor":{}},"MoveViaConvoy":{"bel":{},"bre":{},"gas":{},"naf":{},"pic":{},"por":{},"spa":{},"wal":{}},"Support":{"bre":{"wal":{}},"eng":{"wal":{}}}},"mid":{"Convoy":{"bre":{"bel":{},"gas":{},"lon":{},"naf":{},"pic":{},"por":{},"spa":{},"wal":{}},"lon":{"bel":{},"bre":{},"gas":{},"naf":{},"pic":{},"por":{},"spa":{},"wal":{}}},"Hold":{},"Move":{"bre":{},"eng":{},"gas":{},"iri":{},"naf":{},"nat":{},"por":{},"spa/nc":{},"spa/sc":{},"wes":{}},"Support":{"bre":{"bre":{},"gas":{}},"eng":{"bre":{},"eng":{},"iri":{}},"lon":{"bre":{}}}}}}"""

        private const val LEGAL_L2 =
            """{"maxOrders":3,"mustDisband":0,"nation":"England","phase":{"season":"Spring","type":"Movement","year":1901},"tree":{"bel":{"Hold":{},"Move":{"bre":{},"bur":{},"hol":{},"lon":{},"pic":{},"ruh":{},"wal":{}},"MoveViaConvoy":{"bre":{},"lon":{},"pic":{},"wal":{}},"Support":{"bre":{"pic":{}},"eng":{"pic":{}},"par":{"bur":{},"pic":{}},"pic":{"bur":{},"pic":{}}}},"bre":{"Hold":{},"Move":{"bel":{},"gas":{},"lon":{},"par":{},"pic":{},"wal":{}},"MoveViaConvoy":{"bel":{},"lon":{},"pic":{},"wal":{}},"Support":{"bel":{"pic":{}},"eng":{"pic":{}},"par":{"gas":{},"par":{},"pic":{}},"pic":{"par":{},"pic":{}}}},"eng":{"Convoy":{"bel":{"bre":{},"lon":{},"pic":{},"wal":{}},"bre":{"bel":{},"lon":{},"pic":{},"wal":{}},"pic":{"bel":{},"bre":{},"lon":{},"wal":{}}},"Hold":{},"Move":{"bel":{},"bre":{},"iri":{},"lon":{},"mid":{},"nth":{},"pic":{},"wal":{}},"Support":{"bel":{"bel":{},"pic":{}},"bre":{"bre":{},"pic":{}},"par":{"bre":{},"pic":{}},"pic":{"bel":{},"bre":{},"pic":{}}}}}}"""

        private const val LEGAL_L3 =
            """{"maxOrders":1,"mustDisband":0,"nation":"England","phase":{"season":"Fall","type":"Adjustment","year":1901},"tree":{"edi":{"Build":{"Army":{},"Fleet":{}}},"lon":{"Build":{"Army":{},"Fleet":{}}},"lvp":{"Build":{"Army":{},"Fleet":{}}}}}"""
    }
}
