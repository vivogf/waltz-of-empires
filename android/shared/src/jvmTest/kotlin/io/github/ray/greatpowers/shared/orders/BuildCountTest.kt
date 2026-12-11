package io.github.ray.greatpowers.shared.orders

import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.OrderTreeDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.testing.Scenarios
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The build count line's numbers (owner item 4, VAL-BUILD-007): centres and units of the human
 * from the state, builds or disbands from the core's tree, and whether the free home centres
 * cap the builds below centres − units. Fixtures are the real core's answers.
 */
class BuildCountTest {
    private fun state(name: String): StateDto =
        CoreJson.decodeFromString(StateDto.serializer(), Json.parseToJsonElement(Scenarios.read("$name.load.json")).jsonObject.getValue("state").toString())

    private fun count(name: String) = BuildCount.of(state(name), Scenarios.tree(name))

    @Test
    fun russiaWithSixCentresAndFourUnitsBuildsTwo() {
        assertEquals(BuildCount(centres = 6, units = 4, builds = 2, disbands = 0), count("f-build"))
        assertFalse(count("f-build")!!.capped)
    }

    @Test
    fun englandWithFourCentresAndThreeUnitsBuildsOne() {
        assertEquals(BuildCount(centres = 4, units = 3, builds = 1, disbands = 0), count("f-build-a"))
    }

    @Test
    fun austriaWithTwoCentresAndFourUnitsDisbandsTwo() {
        val c = count("f-disband")!!
        assertEquals(BuildCount(centres = 2, units = 4, builds = 0, disbands = 2), c)
        assertFalse(c.capped)
    }

    @Test
    fun fewerFreeHomeCentresThanTheBalanceCapTheBuilds() {
        // Russia owns three more centres: 9 centres, 4 units, balance 5, but only mos, sev,
        // stp and war are free home centres, so the core allows 4 builds.
        val s = state("f-build").let { it.copy(supplyCenters = it.supplyCenters + mapOf("nwy" to "Russia", "den" to "Russia", "bul" to "Russia")) }
        val c = BuildCount.of(s, Scenarios.tree("f-build").copy(maxOrders = 4))!!
        assertEquals(BuildCount(centres = 9, units = 4, builds = 4, disbands = 0), c)
        assertTrue(c.capped)
    }

    @Test
    fun noLineOutsideAnAdjustmentOrForAnotherPhasesTree() {
        assertNull(count("f-retreat"))
        val adjustment = Scenarios.tree("f-build")
        assertNull(BuildCount.of(state("f-retreat"), adjustment), "a tree of another phase")
        assertNull(BuildCount.of(state("f-build"), null))
        assertNull(BuildCount.of(state("f-build").copy(human = ""), adjustment), "a bots-only game")
    }
}
