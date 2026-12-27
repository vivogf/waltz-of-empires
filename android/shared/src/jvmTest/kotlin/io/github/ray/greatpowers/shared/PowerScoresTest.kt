package io.github.ray.greatpowers.shared

import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.testing.fixtureVariants
import io.github.ray.greatpowers.shared.ui.PowerScore
import io.github.ray.greatpowers.shared.ui.adjustmentText
import io.github.ray.greatpowers.shared.ui.powerScores
import kotlinx.serialization.Serializable
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The rows of the power scores table (the card behind the top bar's centre count) on every map:
 * for each of the first eight states of a bot-only game, one row per power of the variant with
 * the state's own centre and unit counts, ordered by centres, then units, then name. The files
 * come from the Go test `TestExportScoresFixtures` (core/contract_scores_test.go).
 */
class PowerScoresTest {
    @Serializable
    private data class ScoresFixture(val variant: String, val states: List<StateDto>)

    private val dir: File = File(
        (PowerScoresTest::class.java.getResource("/scores/scores_classical.json") ?: error("scores fixtures are missing")).toURI(),
    ).parentFile

    private fun fixture(variant: String): ScoresFixture =
        CoreJson.decodeFromString(ScoresFixture.serializer(), File(dir, "scores_$variant.json").readText())

    private val order = compareByDescending<PowerScore> { it.centres }.thenByDescending { it.units }.thenBy { it.nation }

    @Test fun everyMapHasAFile() {
        val files = dir.list().orEmpty().filter { it.endsWith(".json") }.sorted()
        assertEquals(fixtureVariants().map { "scores_${it.id}.json" }.sorted(), files)
        assertEquals(15, files.size)
    }

    @Test fun rowsAreTheStateCountsOfEveryPowerOnEveryMap() {
        val failures = mutableListOf<String>()
        var states = 0
        var adjustments = 0
        for (v in fixtureVariants()) {
            val f = fixture(v.id)
            assertEquals(v.id, f.variant)
            assertTrue(f.states.size >= 2, "${v.id}: ${f.states.size} states")
            for (s in f.states) {
                states++
                val at = "${v.id} ${s.phase.season} ${s.phase.year} ${s.phase.type}"
                // Sengoku also has neutral garrisons, which never receive a score row.
                val unitNations = s.units.map { it.nation }.filterNot { v.id == "sengoku8" && it == "Neutral" }
                val named = s.scCounts.keys + unitNations + s.adjustments.keys
                if (!v.nations.containsAll(named)) failures += "$at: the state names ${named - v.nations.toSet()}, not in the variant"
                val rows = powerScores(s, v.nations, v.soloSCs)
                if (rows.map { it.nation }.sorted() != v.nations.sorted()) failures += "$at: rows ${rows.map { it.nation }}, nations ${v.nations}"
                if (rows != rows.sortedWith(order)) failures += "$at: order ${rows.map { it.nation }}"
                val adjustment = s.phase.type == "Adjustment"
                if (adjustment) adjustments++
                for (r in rows) {
                    val centres = s.scCounts[r.nation] ?: 0
                    val units = s.units.count { it.nation == r.nation }
                    val out = centres == 0 && units == 0
                    val want = PowerScore(
                        r.nation, centres, units,
                        toWin = if (out) null else maxOf(0, v.soloSCs - centres),
                        adjustment = if (adjustment) s.adjustments[r.nation] ?: 0 else null,
                        eliminated = out,
                    )
                    if (r != want) failures += "$at: $r, want $want"
                }
            }
        }
        println("$states states on ${fixtureVariants().size} maps, $adjustments in an Adjustment phase")
        assertTrue(failures.isEmpty(), "${failures.size} rows differ:\n" + failures.take(40).joinToString("\n"))
        assertEquals(15, fixtureVariants().size)
        assertTrue(adjustments >= 12, "$adjustments Adjustment states")
    }

    @Test fun veyrnelStartsInSpring3018() {
        val phase = fixture("veyrnel").states.first().phase
        assertEquals("Spring", phase.season)
        assertEquals(3018, phase.year)
    }

    private val classicalStart: StateDto by lazy { fixture("classical").states.first() }
    private val classical = fixtureVariants().single { it.id == "classical" }

    @Test fun anEliminatedPowerIsLastWithNothingToWin() {
        // Italy has lost every centre and every unit; it is still a power of the variant.
        val s = classicalStart.copy(
            units = classicalStart.units.filter { it.nation != "Italy" },
            supplyCenters = classicalStart.supplyCenters.filterValues { it != "Italy" },
            scCounts = classicalStart.scCounts + ("Italy" to 0),
        )
        val rows = powerScores(s, classical.nations, 18)
        assertEquals(7, rows.size)
        assertEquals(PowerScore("Italy", 0, 0, toWin = null, adjustment = null, eliminated = true), rows.last())
        assertEquals(PowerScore("Russia", 4, 4, toWin = 14, adjustment = null, eliminated = false), rows.first())
        // Missing from scCounts altogether: the same row.
        val missing = powerScores(s.copy(scCounts = s.scCounts - "Italy"), classical.nations, 18)
        assertEquals(rows, missing)
    }

    @Test fun noCentresButAUnitLeftIsNotEliminated() {
        val s = classicalStart.copy(scCounts = classicalStart.scCounts + ("Austria" to 0))
        val austria = powerScores(s, classical.nations, 18).single { it.nation == "Austria" }
        assertEquals(PowerScore("Austria", 0, 3, toWin = 18, adjustment = null, eliminated = false), austria)
    }

    @Test fun anAdjustmentPhaseGivesEachPowerItsBuildsOrDisbands() {
        val s = fixture("classical").states.first { it.phase.type == "Adjustment" }
        val rows = powerScores(s, classical.nations, 18)
        assertTrue(rows.all { it.adjustment == (s.adjustments[it.nation] ?: 0) }, "$rows")
        assertTrue(rows.any { it.adjustment!! > 0 }, "$rows")
        // Outside the Adjustment phase there is no column.
        assertTrue(powerScores(classicalStart, classical.nations, 18).all { it.adjustment == null })
    }

    @Test fun adjustmentsReadAsSignedCounts() {
        assertEquals("+2", adjustmentText(2))
        assertEquals("\u22121", adjustmentText(-1))
        assertEquals("", adjustmentText(0))
    }

    @Test fun anUnknownSoloTargetLeavesToWinOut() {
        assertTrue(powerScores(classicalStart, classical.nations, null).all { it.toWin == null })
    }

    @Test fun toWinNeverGoesBelowZero() {
        val s = classicalStart.copy(scCounts = classicalStart.scCounts + ("Turkey" to 20))
        assertEquals(0, powerScores(s, classical.nations, 18).first().toWin)
    }

    @Test fun withoutTheVariantListTheStatesPowersAreUsed() {
        assertEquals(classical.nations.sorted(), powerScores(classicalStart, emptyList(), 18).map { it.nation }.sorted())
    }
}
