package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Paint regressions on the shipped classical map.json (architecture §5.1). The owned water of
 * `con` and `den` stays selectable, but the political fill must not cover it.
 */
class ShippedOwnerFillTest {
    private val model = ShippedMap.model

    @Test
    fun denInteriorWaterStaysSelectableButOutsideTheFill() {
        val water = Offset(1655f, 1863f)
        assertEquals("den", model.provinceAt(water))
        val paint = assertNotNull(model.paintOutline("den"), "den has no paint outline (paintPath missing or empty)")
        assertNull(ProvinceHitTester(mapOf("den" to paint)).hit(water.x, water.y), "den paint still covers the Danish water")
    }

    @Test
    fun conDardanellesWaterStaysSelectableButOutsideTheFill() {
        val paint = assertNotNull(model.paintOutline("con"), "con has no paint outline (paintPath missing or empty)")
        // Fixed point in the actual Dardanelles spill, about screen (874,370) in the 4x capture.
        // The same point is checked against TileLand.land in mapgen's regression.
        val at = Offset(2695f, 3113f)
        assertEquals("con", model.provinceAt(at), "con water at $at is not selectable as con")
        assertNull(ProvinceHitTester(mapOf("con" to paint)).hit(at.x, at.y), "con paint still covers the water at $at")
    }
}
