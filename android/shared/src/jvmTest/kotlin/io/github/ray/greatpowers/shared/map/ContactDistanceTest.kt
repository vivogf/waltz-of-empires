package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import kotlin.test.Test
import kotlin.test.assertTrue

/** Regression: [PathMeasure.contactDistance] must not truncate its search at half the arc. */
class ContactDistanceTest {
    @Test fun clearanceBeyondHalfArcIsNotCappedAtHalf() {
        val token = 100f
        val p0 = Offset.Zero
        val p2 = Offset(-121.24356f, 70f)
        val control = headOnControl(p2, p0)
        val path = Path().apply {
            moveTo(p0.x, p0.y)
            quadraticTo(control.x, control.y, p2.x, p2.y)
        }
        val measure = PathMeasure().apply { setPath(path, false) }
        // Fixed-radius fake edge (85 at token=100) isolates the search cap from any badge shape.
        val required = 0.85f * token
        val half = measure.getPosition(measure.length / 2f)
        assertTrue((half - p0).getDistance() < required && (half - p2).getDistance() < required)
        for (departure in listOf(true, false)) {
            val centre = if (departure) p0 else p2
            val distance = measure.contactDistance(centre, departure) { required }
            assertTrue(distance > measure.length / 2f, "departure=$departure distance=$distance")
            val at = measure.getPosition(if (departure) distance else measure.length - distance)
            assertTrue((at - centre).getDistance() >= required - 0.01f, "departure=$departure at=$at")
        }
    }
}
