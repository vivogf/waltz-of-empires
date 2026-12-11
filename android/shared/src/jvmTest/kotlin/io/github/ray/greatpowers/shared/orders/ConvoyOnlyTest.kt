package io.github.ray.greatpowers.shared.orders

import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.map.dashedMove
import io.github.ray.greatpowers.shared.model.GameHandleDto
import io.github.ray.greatpowers.shared.model.GraphDto
import io.github.ray.greatpowers.shared.model.GraphEdgeDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.testing.Fixtures
import io.github.ray.greatpowers.shared.testing.Scenarios
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Convoy-only moves (VAL-CONVOY-001/002/004/005): godip offers an army's convoy destinations
 * under its plain Move; a destination that no land edge of the graph reaches from the army's
 * province needs a convoy. F-CONVOY: England's A yor, F nth, F lon in Spring 1901.
 */
class ConvoyOnlyTest {
    private val graph: GraphDto = CoreJson.decodeFromString(GraphDto.serializer(), Fixtures.read("graph_classical.json"))
    private val state: StateDto = CoreJson.decodeFromString(GameHandleDto.serializer(), Scenarios.read("f-convoy.load.json")).state

    @Test fun armyTargetsWithoutALandEdgeAreConvoyOnly() {
        for (dst in listOf("nwy", "hol", "bel", "den")) assertTrue(ConvoyOnly.isConvoyOnly(graph, state, "yor", dst), dst)
        for (dst in listOf("edi", "lon", "lvp", "wal")) assertFalse(ConvoyOnly.isConvoyOnly(graph, state, "yor", dst), dst)
    }

    @Test fun fleetsNeverMoveByConvoy() {
        for (dst in listOf("nwy", "hol", "bel", "den", "edi", "yor", "hel", "ska")) assertFalse(ConvoyOnly.isConvoyOnly(graph, state, "nth", dst), dst)
    }

    @Test fun noHintWithoutTheGraphOrOutsideMovement() {
        assertFalse(ConvoyOnly.isConvoyOnly(null, state, "yor", "nwy"))
        assertFalse(ConvoyOnly.isConvoyOnly(graph.copy(variant = "wwii"), state, "yor", "nwy"))
        assertFalse(ConvoyOnly.isConvoyOnly(graph, state.copy(phase = state.phase.copy(type = "Retreat")), "yor", "nwy"))
        assertFalse(ConvoyOnly.isConvoyOnly(graph, state.copy(phase = state.phase.copy(type = "Adjustment")), "yor", "nwy"))
        // No unit there.
        assertFalse(ConvoyOnly.isConvoyOnly(graph, state, "wal", "nwy"))
    }

    @Test fun sourcesAreThePlainArmyMovesThatNeedAConvoy() {
        val nwy = mapOf("yor" to listOf("yor", "Move", "nwy"), "nth" to listOf("nth", "Move", "nwy"), "lon" to listOf("lon", "Hold"))
        assertEquals(setOf("yor"), ConvoyOnly.sources(graph, state, nwy))
        assertEquals(emptySet(), ConvoyOnly.sources(graph, state, mapOf("yor" to listOf("yor", "Move", "wal"))))
        // A MoveViaConvoy says so itself.
        assertEquals(emptySet(), ConvoyOnly.sources(graph, state, mapOf("yor" to listOf("yor", MOVE_VIA_CONVOY, "nwy"))))
        assertEquals(emptySet(), ConvoyOnly.sources(null, state, nwy))
    }

    /** VAL-CONVOY-006…008: the army moves by sea that no entered Convoy order carries. */
    @Test fun unconvoyedAreTheSeaMovesWithoutAConvoyOrder() {
        val plain = listOf("yor", "Move", "nwy")
        val holds = mapOf("nth" to listOf("nth", "Hold"), "lon" to listOf("lon", "Hold"))
        assertEquals(listOf(plain), ConvoyOnly.unconvoyed(graph, state, holds + ("yor" to plain)))
        // A Convoy order of the same army to the same place: no warning; to another place: still one.
        val convoy = "nth" to listOf("nth", "Convoy", "yor", "nwy")
        assertEquals(emptyList(), ConvoyOnly.unconvoyed(graph, state, holds + convoy + ("yor" to plain)))
        assertEquals(listOf(plain), ConvoyOnly.unconvoyed(graph, state, holds + ("nth" to listOf("nth", "Convoy", "yor", "hol")) + ("yor" to plain)))
        // A MoveViaConvoy warns too, also without the graph; a plain Move without the graph does not.
        val via = listOf("yor", MOVE_VIA_CONVOY, "nwy")
        assertEquals(listOf(via), ConvoyOnly.unconvoyed(graph, state, holds + ("yor" to via)))
        assertEquals(listOf(via), ConvoyOnly.unconvoyed(null, state, holds + ("yor" to via)))
        assertEquals(emptyList(), ConvoyOnly.unconvoyed(graph, state, holds + convoy + ("yor" to via)))
        assertEquals(emptyList(), ConvoyOnly.unconvoyed(null, state, holds + ("yor" to plain)))
        // Direct moves and fleets: none; outside Movement: none.
        assertEquals(emptyList(), ConvoyOnly.unconvoyed(graph, state, holds + ("yor" to listOf("yor", "Move", "wal"))))
        assertEquals(emptyList(), ConvoyOnly.unconvoyed(graph, state, mapOf("nth" to listOf("nth", "Move", "nwy"))))
        assertEquals(emptyList(), ConvoyOnly.unconvoyed(graph, state.copy(phase = state.phase.copy(type = "Retreat")), mapOf("yor" to via)))
    }

    /**
     * A move that needs two seas: Wales touches the English Channel and the Irish Sea, Norway the
     * North Sea (classical graph), so A wal → nwy goes by F eng and F nth. One of them convoying
     * does not carry the army; both do. A move one fleet carries (A wal → bel by F eng) stays carried.
     */
    @Test fun unconvoyedNeedsTheWholeChainOfFleets() {
        val england = state.copy(
            units = state.units.filter { it.nation != "England" } +
                listOf(UnitDto("wal", "England", "Army"), UnitDto("eng", "England", "Fleet"), UnitDto("nth", "England", "Fleet")),
        )
        // The classical graph as the tests have it: the seas each end touches, and the seas between them.
        fun touches(a: String, b: String) = graph.edges.any { it.from == a && it.to == b }
        assertTrue(touches("wal", "eng") && touches("eng", "nth") && touches("nth", "nwy") && touches("eng", "bel"))
        assertFalse(touches("wal", "nth") || touches("eng", "nwy") || touches("wal", "nwy"))
        val plain = listOf("wal", "Move", "nwy")
        val eng = "eng" to listOf("eng", "Convoy", "wal", "nwy")
        val nth = "nth" to listOf("nth", "Convoy", "wal", "nwy")
        assertTrue(ConvoyOnly.isConvoyOnly(graph, england, "wal", "nwy"))
        assertEquals(listOf(plain), ConvoyOnly.unconvoyed(graph, england, mapOf("wal" to plain, eng, "nth" to listOf("nth", "Hold"))))
        assertEquals(listOf(plain), ConvoyOnly.unconvoyed(graph, england, mapOf("wal" to plain, nth, "eng" to listOf("eng", "Hold"))))
        assertEquals(emptyList(), ConvoyOnly.unconvoyed(graph, england, mapOf("wal" to plain, eng, nth)))
        // A MoveViaConvoy needs the whole chain too.
        val via = listOf("wal", MOVE_VIA_CONVOY, "nwy")
        assertEquals(listOf(via), ConvoyOnly.unconvoyed(graph, england, mapOf("wal" to via, nth)))
        assertEquals(emptyList(), ConvoyOnly.unconvoyed(graph, england, mapOf("wal" to via, eng, nth)))
        // Without the graph any Convoy order of the move counts, as before.
        assertEquals(emptyList(), ConvoyOnly.unconvoyed(null, england, mapOf("wal" to via, nth)))
        // One sea that touches both ends is enough.
        val bel = listOf("wal", "Move", "bel")
        assertEquals(emptyList(), ConvoyOnly.unconvoyed(graph, england, mapOf("wal" to bel, "eng" to listOf("eng", "Convoy", "wal", "bel"))))
    }

    /**
     * The chain links fleets by edges flagged `Sea` only. A wal → nwy goes by F eng and F nth;
     * with the eng–nth edge flagged `Land` alone (a graph changed for the test) the two fleets
     * no longer form a chain, so the move is not carried.
     */
    @Test fun unconvoyedLinksFleetsOnlyBySeaEdges() {
        val england = state.copy(
            units = state.units.filter { it.nation != "England" } +
                listOf(UnitDto("wal", "England", "Army"), UnitDto("eng", "England", "Fleet"), UnitDto("nth", "England", "Fleet")),
        )
        fun between(a: String, b: String, e: GraphEdgeDto) = (e.from == a && e.to == b) || (e.from == b && e.to == a)
        assertTrue(graph.edges.filter { between("eng", "nth", it) }.let { es -> es.isNotEmpty() && es.all { it.flags == listOf("Sea") } })
        val landOnly = graph.copy(edges = graph.edges.map { if (between("eng", "nth", it)) it.copy(flags = listOf("Land")) else it })
        val plain = listOf("wal", "Move", "nwy")
        val orders = mapOf("wal" to plain, "eng" to listOf("eng", "Convoy", "wal", "nwy"), "nth" to listOf("nth", "Convoy", "wal", "nwy"))
        assertEquals(emptyList(), ConvoyOnly.unconvoyed(graph, england, orders))
        assertTrue(ConvoyOnly.isConvoyOnly(landOnly, england, "wal", "nwy"))
        assertEquals(listOf(plain), ConvoyOnly.unconvoyed(landOnly, england, orders))
    }

    /**
     * A fleet in a coastal province links the chain through its `Sea` edges like a fleet at sea:
     * the core offers a Convoy order only to a fleet that may convoy there (godip's `Convoyable`
     * provinces), and the graph has no flag for it, so the app does not second-guess the order.
     * A yor → bel: F lon (coastal, touches yor and eng) and F eng (touches bel) carry it; either
     * alone does not.
     */
    @Test fun unconvoyedCountsAFleetInACoastalProvince() {
        val england = state.copy(
            units = state.units.filter { it.nation != "England" } +
                listOf(UnitDto("yor", "England", "Army"), UnitDto("lon", "England", "Fleet"), UnitDto("eng", "England", "Fleet")),
        )
        assertEquals("coastal", graph.nodes.single { it.id == "lon" }.kind)
        fun touches(a: String, b: String) = graph.edges.any { it.from == a && it.to == b && "Sea" in it.flags }
        assertTrue(touches("yor", "lon") && touches("lon", "eng") && touches("eng", "bel"))
        assertFalse(touches("yor", "eng") || touches("lon", "bel"))
        val plain = listOf("yor", "Move", "bel")
        val lon = "lon" to listOf("lon", "Convoy", "yor", "bel")
        val eng = "eng" to listOf("eng", "Convoy", "yor", "bel")
        assertTrue(ConvoyOnly.isConvoyOnly(graph, england, "yor", "bel"))
        assertEquals(emptyList(), ConvoyOnly.unconvoyed(graph, england, mapOf("yor" to plain, lon, eng)))
        assertEquals(listOf(plain), ConvoyOnly.unconvoyed(graph, england, mapOf("yor" to plain, lon, "eng" to listOf("eng", "Hold"))))
        assertEquals(listOf(plain), ConvoyOnly.unconvoyed(graph, england, mapOf("yor" to plain, eng, "lon" to listOf("lon", "Hold"))))
    }

    /**
     * A Convoy order carries only the army it names: F nth convoying A edi → nwy does not carry
     * A yor → nwy, though nth would link yor and nwy (yor–nth and nth–nwy are seas).
     */
    @Test fun aConvoyOfAnotherArmyToTheSamePlaceDoesNotCarryTheMove() {
        val plain = listOf("yor", "Move", "nwy")
        val via = listOf("yor", MOVE_VIA_CONVOY, "nwy")
        val other = "nth" to listOf("nth", "Convoy", "edi", "nwy")
        val holds = mapOf("lon" to listOf("lon", "Hold"))
        assertEquals(emptyList(), ConvoyOnly.unconvoyed(graph, state, holds + ("nth" to listOf("nth", "Convoy", "yor", "nwy")) + ("yor" to plain)))
        assertEquals(listOf(plain), ConvoyOnly.unconvoyed(graph, state, holds + other + ("yor" to plain)))
        assertEquals(listOf(via), ConvoyOnly.unconvoyed(graph, state, holds + other + ("yor" to via)))
        assertEquals(listOf(via), ConvoyOnly.unconvoyed(null, state, holds + other + ("yor" to via)))
    }

    /**
     * A graph of another map counts as no graph: a plain Move warns of nothing (no convoy-only
     * destination is known) and any Convoy order of a MoveViaConvoy carries it, without the
     * chain of seas. A wal → nwy with F nth alone: its own graph wants F eng too.
     */
    @Test fun unconvoyedIgnoresTheGraphOfAnotherMap() {
        val england = state.copy(
            units = state.units.filter { it.nation != "England" } +
                listOf(UnitDto("wal", "England", "Army"), UnitDto("eng", "England", "Fleet"), UnitDto("nth", "England", "Fleet")),
        )
        val other = graph.copy(variant = "wwii")
        val plain = listOf("wal", "Move", "nwy")
        val via = listOf("wal", MOVE_VIA_CONVOY, "nwy")
        val nth = "nth" to listOf("nth", "Convoy", "wal", "nwy")
        val eng = "eng" to listOf("eng", "Hold")
        assertEquals(listOf(via), ConvoyOnly.unconvoyed(graph, england, mapOf("wal" to via, nth, eng)))
        for (g in listOf(other, null)) {
            assertEquals(emptyList(), ConvoyOnly.unconvoyed(g, england, mapOf("wal" to via, nth, eng)), "${g?.variant}")
            assertEquals(listOf(via), ConvoyOnly.unconvoyed(g, england, mapOf("wal" to via, "nth" to listOf("nth", "Hold"), eng)), "${g?.variant}")
            assertEquals(emptyList(), ConvoyOnly.unconvoyed(g, england, mapOf("wal" to plain, "nth" to listOf("nth", "Hold"), eng)), "${g?.variant}")
        }
    }

    @Test fun theArrowOfAConvoyOnlyMoveIsDashed() {
        assertTrue(dashedMove(listOf("yor", "Move", "nwy"), setOf("yor")))
        assertFalse(dashedMove(listOf("yor", "Move", "wal"), emptySet()))
        assertFalse(dashedMove(listOf("yor", "Move", "nwy"), emptySet()))
        assertTrue(dashedMove(listOf("yor", MOVE_VIA_CONVOY, "nwy"), emptySet()))
        assertFalse(dashedMove(listOf("nth", "Move", "nwy"), setOf("yor")))
    }
}
