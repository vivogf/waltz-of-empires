package io.github.ray.greatpowers.shared.orders

import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.GameHandleDto
import io.github.ray.greatpowers.shared.model.GraphDto
import io.github.ray.greatpowers.shared.model.OrderTreeDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.testing.Fixtures
import io.github.ray.greatpowers.shared.testing.Scenarios
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The targets of a destination pick that are marked as convoy-only (VAL-CONVOY-003/004):
 * only an army's plain Move pick (the Move chip chosen), with the graph.
 * F-CONVOY: England's A yor, F nth, F lon in Spring 1901.
 */
class ConvoyPickTargetsTest {
    private val graph: GraphDto = CoreJson.decodeFromString(GraphDto.serializer(), Fixtures.read("graph_classical.json"))
    private val state: StateDto = CoreJson.decodeFromString(GameHandleDto.serializer(), Scenarios.read("f-convoy.load.json")).state
    private val entry = OrderEntry(CoreJson.decodeFromString(OrderTreeDto.serializer(), Scenarios.read("f-convoy.legal.json")))
    private val convoyOnly = setOf("nwy", "hol", "bel", "den")

    private fun pick(draft: Draft, g: GraphDto? = graph) = ConvoyOnly.pickTargets(g, state, OrdersUiState(entry = entry, draft = draft))

    @Test fun theMoveChipPickMarksTheConvoyOnlyTargets() {
        assertEquals(convoyOnly, pick(Draft("yor", chip = Chips.MOVE)))
    }

    @Test fun noOrderTypeChosenMarksNothing() {
        // A move goes through the Move chip: before it no target is offered.
        assertEquals(emptySet(), pick(Draft("yor")))
    }

    @Test fun nothingNewWithTheConvoySwitchOn() {
        assertEquals(emptySet(), pick(Draft("yor", chip = Chips.MOVE, viaConvoy = true)))
    }

    @Test fun otherPicksFleetsAndNoGraphMarkNothing() {
        assertEquals(emptySet(), pick(Draft("yor", chip = Chips.SUPPORT)))
        assertEquals(emptySet(), pick(Draft("nth", chip = Chips.MOVE)))
        assertEquals(emptySet(), pick(Draft("nth")))
        assertEquals(emptySet(), pick(Draft("yor", chip = Chips.MOVE), g = null))
        assertEquals(emptySet(), pick(Draft("yor"), g = null))
        assertEquals(emptySet(), ConvoyOnly.pickTargets(graph, state, OrdersUiState(entry = entry)))
    }
}
