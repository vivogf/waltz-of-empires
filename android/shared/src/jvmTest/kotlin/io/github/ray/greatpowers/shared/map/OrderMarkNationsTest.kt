package io.github.ray.greatpowers.shared.map

import io.github.ray.greatpowers.shared.model.DislodgedDto
import io.github.ray.greatpowers.shared.model.UnitDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Queue 1 item 2: whose colour an order mark takes. */
class OrderMarkNationsTest {
    private val units = listOf(UnitDto("bla", "England", "Fleet"), UnitDto("stp/sc", "Russia", "Fleet"))
    private val dislodged = listOf(DislodgedDto("bla", "Turkey", "Fleet", "con"))

    @Test
    fun aMoveTakesTheNationOfTheUnitInItsSource() {
        assertEquals("England", markNation("bla", units, dislodged, retreatFrom = emptySet()))
    }

    /** In a retreat phase the attacker and the dislodged unit share the province: the retreat is the dislodged unit's. */
    @Test
    fun aRetreatTakesTheNationOfTheDislodgedUnit() {
        assertEquals("Turkey", markNation("bla", units, dislodged, retreatFrom = setOf("bla")))
    }

    /** A unit on a split coast is found from the order's coast node and from the base province. */
    @Test
    fun aUnitOnACoastIsFoundByCoastOrBase() {
        assertEquals("Russia", markNation("stp/sc", units, dislodged, emptySet()))
        assertEquals("Russia", markNation("stp", units, dislodged, emptySet()))
    }

    /** A build has no unit yet: no nation, and the build keeps its own build green. */
    @Test
    fun aSourceWithoutAUnitHasNoNation() {
        assertNull(markNation("mos", units, dislodged, emptySet()))
    }
}
