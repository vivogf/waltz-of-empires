package io.github.ray.greatpowers.shared.map

import kotlin.test.Test
import kotlin.test.assertFalse

/** Every map renders in the staff style: the illustration variant is off. */
class MapPaintedStyleTest {
    @Test fun classicalUsesStaffStyle() {
        assertFalse(ShippedMap.modelOf("classical").painted)
    }

    @Test fun veyrnelUsesStaffStyle() {
        assertFalse(ShippedMap.modelOf("veyrnel").painted, "veyrnel must not select the illustration style")
    }

    @Test fun sengoku8UsesStaffStyle() {
        assertFalse(ShippedMap.modelOf("sengoku8").painted, "sengoku8 must not select the illustration style")
    }
}
