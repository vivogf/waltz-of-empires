package io.github.ray.greatpowers.shared.map

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MapCrossingsTest {
    @Test
    fun sengokuCrossingsConnectBothBanksWithoutASharedBorder() {
        val model = ShippedMap.modelOf("sengoku8")
        val pairs = setOf("awa" to "kii", "bit" to "sau", "bug" to "iyo", "chi" to "nag", "iyo" to "suo", "mik" to "shi")
        assertEquals(pairs.size, model.crossings.size)
        assertEquals(pairs, model.crossings.map { it.a to it.b }.toSet())
        for (crossing in model.crossings) {
            val (a, b) = crossing
            assertEquals(b, crossing.otherBank(a))
            assertEquals(a, crossing.otherBank(b))
            assertNull(crossing.otherBank("osa"))
            assertNull(model.sharedBorderMidpoint(a, b))
            assertTrue(a in model.provincePaths && b in model.provincePaths)
        }
    }

    @Test
    fun mapsCanOmitCrossings() {
        assertTrue(ShippedMap.model.crossings.isEmpty())
    }
}
