package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertTrue

class ConvoyStartClearTest {
    @Test
    fun northSeaStartClearsItsFleetAndJoinsTheSameMove() {
        val model = ShippedMap.model
        val layer = F1901.layer
        val fleet = checkNotNull(model.unitAnchor("nth"))
        val fit = 720f / model.height
        val zooms = listOf(1f, 1600f / (model.width * fit), 0.62f / fit, 4f)
        val failures = mutableListOf<String>()
        for (zoom in zooms) {
            val token = tokenContentPx(PieceSizes.TOKEN_DP * 2f, zoom) / fit
            val w = RESULT_LINE_WIDTH.value * 2f / (zoom * fit)
            val shapes = planResults(model, layer, 1f, token, w)
            val convoy = shapes.single { layer.marks[it.index].order == listOf("nth", "Convoy", "yor", "den") }
            val move = shapes.single {
                val o = layer.marks[it.index].order
                o.first() == "yor" && o.last() == "den" && it.kind == ResultKind.Move
            }
            val join = checkNotNull(convoy.join)
            val start = convoy.points.first()
            val legacy = pointAt(move.points, section(fleet, move.points).coerceIn(0.15f, 0.85f))
            val share = section(join, move.points)
            val startDistance = (start - fleet).getDistance()
            val radiusWithGap = token * 0.6f
            val distanceToMove = distanceToLine(join, move.points)
            if (startDistance + 0.01f < radiusWithGap) failures += "zoom $zoom starts too close to the North Sea fleet"
            if (share !in 0.1499f..0.8501f || distanceToMove > 0.01f) failures += "zoom $zoom joins the wrong place"
            if ((start - join).getDistance() < 0.01f) failures += "zoom $zoom collapsed the helper line"
            if ((legacy - fleet).getDistance() >= radiusWithGap && (join - legacy).getDistance() > 0.01f) {
                failures += "zoom $zoom moved an already clear North Sea join"
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    private fun section(at: Offset, points: List<Offset>): Float {
        var closest = Float.POSITIVE_INFINITY
        var place = 0f
        var length = 0f
        for ((a, b) in points.zipWithNext()) {
            val d = b - a
            val len2 = d.getDistanceSquared()
            if (len2 == 0f) continue
            val len = d.getDistance()
            val fromA = at - a
            val t = ((fromA.x * d.x + fromA.y * d.y) / len2).coerceIn(0f, 1f)
            val gap = (a + d * t - at).getDistanceSquared()
            if (gap < closest) {
                closest = gap
                place = length + len * t
            }
            length += len
        }
        return place / length
    }
}
