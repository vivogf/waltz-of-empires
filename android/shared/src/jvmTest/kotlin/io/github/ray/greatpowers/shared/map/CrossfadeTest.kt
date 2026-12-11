package io.github.ray.greatpowers.shared.map

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CrossfadeTest {
    @Test
    fun paperOnlyAtOrBelow22() {
        // 2.2× is past the opening zoom of every shipped phone shape (cover-width, about 2.1×).
        for (z in listOf(0.85f, 1.0f, 1.3f, 2.0f, 2.2f)) {
            assertEquals(1f, crossfade(z, true).alphaB, "B at $z")
            assertEquals(0f, crossfade(z, true).alphaA, "A at $z")
        }
    }

    @Test
    fun terrainOnlyAtOrAbove31() {
        for (z in listOf(3.1f, 4.0f)) {
            assertEquals(0f, crossfade(z, true).alphaB, "B at $z")
            assertEquals(1f, crossfade(z, true).alphaA, "A at $z")
        }
    }

    @Test
    fun halfwayAt265() {
        assertTrue(abs(crossfade(2.65f, true).alphaB - 0.5f) <= 0.01f, "B at 2.65 = ${crossfade(2.65f, true).alphaB}")
    }

    @Test
    fun sumIsOneAndBNeverIncreases() {
        var previousB = Float.MAX_VALUE
        for (step in 0..64) {
            val z = ((0.8f + step * 0.05f) * 100).roundToInt() / 100f
            val c = crossfade(z, true)
            assertTrue(abs(c.alphaA + c.alphaB - 1f) <= 0.01f, "sum at $z")
            assertTrue(c.alphaB <= previousB, "B increased at $z")
            previousB = c.alphaB
        }
    }

    @Test
    fun noJumpBetweenSmallZoomSteps() {
        // A smooth blend: one hundredth of a zoom step never changes the mix by more than 2%.
        var z = 1f
        while (z < 4f) {
            assertTrue(abs(crossfade(z + 0.01f, true).alphaA - crossfade(z, true).alphaA) <= 0.02f, "jump at $z")
            z += 0.01f
        }
    }
}
