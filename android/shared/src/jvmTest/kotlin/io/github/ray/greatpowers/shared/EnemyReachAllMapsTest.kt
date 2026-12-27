package io.github.ray.greatpowers.shared

import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.GraphDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.orders.EnemyReach
import io.github.ray.greatpowers.shared.testing.fixtureVariants
import kotlinx.serialization.Serializable
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The outline of a tapped enemy unit (owner item 5) on every map: for each unit of the start,
 * of two bot-game Movement phases and of "every node" (an army on every land province, a fleet
 * on every sea node and on each coast of a split coast), [EnemyReach.moves] gives exactly the
 * direct moves of the engine (godip without convoys). The files come from the Go test
 * `TestExportReachFixtures` (core/contract_reach_test.go).
 */
class EnemyReachAllMapsTest {
    @Serializable
    private data class ReachUnit(val province: String, val nation: String, val type: String, val moves: List<String>)

    @Serializable
    private data class ReachPosition(val phase: String, val units: List<ReachUnit>)

    @Serializable
    private data class ReachFixture(val variant: String, val graph: GraphDto, val positions: List<ReachPosition>)

    private val dir: File = File(
        (EnemyReachAllMapsTest::class.java.getResource("/reach/reach_classical.json") ?: error("reach fixtures are missing")).toURI(),
    ).parentFile

    @Test fun everyMapHasAFile() {
        val files = dir.list().orEmpty().filter { it.endsWith(".json") }.sorted()
        assertEquals(fixtureVariants().map { "reach_${it.id}.json" }.sorted(), files)
        assertEquals(15, files.size)
    }

    @Test fun reachIsTheEnginesDirectMovesOnEveryMap() {
        val failures = mutableListOf<String>()
        var units = 0
        for (v in fixtureVariants()) {
            val f = CoreJson.decodeFromString(ReachFixture.serializer(), File(dir, "reach_${v.id}.json").readText())
            assertEquals(v.id, f.graph.variant)
            for (p in f.positions) for (u in p.units) {
                units++
                val got = EnemyReach.moves(f.graph, UnitDto(u.province, u.nation, u.type))
                if (got != u.moves.toSet()) failures += "${v.id} ${p.phase} ${u.type} ${u.province}: app $got, engine ${u.moves}"
            }
        }
        println("$units units on ${fixtureVariants().size} maps")
        assertTrue(failures.isEmpty(), "${failures.size} of $units units differ:\n" + failures.take(40).joinToString("\n"))
    }

    @Test fun splitCoastsAreCovered() {
        val classical = CoreJson.decodeFromString(ReachFixture.serializer(), File(dir, "reach_classical.json").readText())
        val fleets = classical.positions.single { it.phase == "every node" }.units
            .filter { it.type == "Fleet" }.associate { it.province to it.moves.toSet() }
        assertEquals(setOf("bar", "nwy"), fleets["stp/nc"])
        assertEquals(setOf("bot", "fin", "lvn"), fleets["stp/sc"])
        assertEquals(setOf("gas", "mid", "por"), fleets["spa/nc"])
        assertEquals(setOf("gol", "mar", "mid", "por", "wes"), fleets["spa/sc"])
        assertEquals(setOf("bla", "con", "rum"), fleets["bul/ec"])
        assertEquals(setOf("aeg", "con", "gre"), fleets["bul/sc"])
    }
}
