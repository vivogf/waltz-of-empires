package io.github.ray.greatpowers.shared

import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.GraphDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.orders.Draft
import io.github.ray.greatpowers.shared.orders.EnemyReach
import io.github.ray.greatpowers.shared.orders.OrdersUiState
import io.github.ray.greatpowers.shared.testing.Fixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Where a unit of another power can move this turn (owner item 5): the direct moves of the
 * core's graph (GraphJSON of classical), an army by land edges, a fleet by sea edges from its
 * coast. Shown only in a Movement phase, for another power's unit, with no order being entered.
 */
class EnemyReachTest {
    private val graph: GraphDto = CoreJson.decodeFromString(GraphDto.serializer(), Fixtures.read("graph_classical.json"))
    private val spring: StateDto = CoreJson.decodeFromString(StateDto.serializer(), Fixtures.read("state_classical_england_s1901m.json"))

    private fun moves(type: String, at: String) = EnemyReach.moves(graph, UnitDto(at, "Austria", type))

    @Test fun armyMovesByLand() {
        assertEquals(setOf("boh", "bud", "gal", "tri", "tyr"), moves("Army", "vie"))
        assertEquals(setOf("ber", "den", "hol", "mun", "ruh"), moves("Army", "kie"))
        // Spain's own sea edges are its coasts', never an army's.
        assertEquals(setOf("gas", "mar", "por"), moves("Army", "spa"))
        // A coastal army: no convoy route over the sea next to it.
        assertEquals(setOf("wal", "yor"), moves("Army", "lon"))
    }

    @Test fun fleetMovesBySeaFromItsCoast() {
        assertEquals(setOf("bar", "nwy"), moves("Fleet", "stp/nc"))
        assertEquals(setOf("gol", "mar", "mid", "por", "wes"), moves("Fleet", "spa/sc"))
        // A coast target is shown as its province: both coasts of Bulgaria are one province.
        assertEquals(setOf("aeg", "ank", "bla", "bul", "smy"), moves("Fleet", "con"))
        assertEquals(setOf("eng", "gas", "mid", "pic"), moves("Fleet", "bre"))
    }

    @Test fun shownForAnotherPowersUnitInMovement() {
        val reach = EnemyReach.of(graph, spring, OrdersUiState(selected = "vie"))
        assertEquals("Austria", reach?.nation)
        assertEquals(setOf("boh", "bud", "gal", "tri", "tyr"), reach?.provinces)
        // Russia's fleet starts on St Petersburg's south coast.
        assertEquals(setOf("bot", "fin", "lvn"), EnemyReach.of(graph, spring, OrdersUiState(selected = "stp"))?.provinces)
    }

    @Test fun notShownOtherwise() {
        // The player's own unit, an empty province, nothing selected.
        assertNull(EnemyReach.of(graph, spring, OrdersUiState(selected = "lon")))
        assertNull(EnemyReach.of(graph, spring, OrdersUiState(selected = "boh")))
        assertNull(EnemyReach.of(graph, spring, OrdersUiState()))
        // While an order is entered, or Ready runs.
        assertNull(EnemyReach.of(graph, spring, OrdersUiState(selected = "vie", draft = Draft("lon"))))
        assertNull(EnemyReach.of(graph, spring, OrdersUiState(selected = "vie", busy = true)))
        // Retreat and Adjustment phases, a finished game, no graph.
        assertNull(EnemyReach.of(graph, spring.copy(phase = spring.phase.copy(type = "Retreat")), OrdersUiState(selected = "vie")))
        assertNull(EnemyReach.of(graph, spring.copy(phase = spring.phase.copy(type = "Adjustment")), OrdersUiState(selected = "vie")))
        assertNull(EnemyReach.of(graph, spring.copy(finished = true), OrdersUiState(selected = "vie")))
        assertNull(EnemyReach.of(null, spring, OrdersUiState(selected = "vie")))
        // A graph of another map.
        assertNull(EnemyReach.of(graph.copy(variant = "wwii"), spring, OrdersUiState(selected = "vie")))
    }
}
