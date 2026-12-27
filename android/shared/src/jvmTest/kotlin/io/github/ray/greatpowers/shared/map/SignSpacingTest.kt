package io.github.ray.greatpowers.shared.map

import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.ui.ResultMark
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.assertNotNull

class SignSpacingTest {
    private val model = ShippedMap.model
    private val fit = MapViewport.fitScale(model.width, model.height, 1280f, 720f)
    private fun mark(country: String, vararg order: String, result: String = "success") =
        ResultMark(order.toList(), country, result, country == "England")
    private val all = listOf(
        mark("England", "lon", "MoveViaConvoy", "bre"),
        mark("Italy", "eng", "Convoy", "lon", "bre"),
        mark("Austria", "par", "Move", "bur", result = "bounce"),
        mark("England", "bel", "Support", "par", "bur"),
        mark("Italy", "bur", "Move", "par", result = "bounce"),
        mark("Italy", "gas", "Support", "bur", "par"),
    )
    private val layer = ResultsLayer(
        all.mapIndexed { i, mark -> UnitDto(if (i == 0) "bre" else mark.order.first(),
            mark.nation, if (i == 1) "Fleet" else "Army") },
        emptyList(), mapOf("par" to "Austria", "lon" to "England", "bel" to "England"), all, emptyList(),
    )

    @Test fun convoyAndSupportDotsStayBehindTheHeadAndOffTheFailureMark() {
        val errors = mutableListOf<String>()
        for (z in listOf(2.5f, 3.85f, 4f, 5.4f, 8f)) {
            val shapes = plannedResults(model, layer, fit, z, 30f, 5f, "England")
            val w = 5f / planZoom(z)
            for (i in listOf(1, 3, 5)) {
                val link = shapes[i]
                val move = shapes[i - 1]
                val dot = assertNotNull(link.join)
                val h = assertNotNull(move.head)
                val r = resultLineWidth(w, all[i].own) * 1.1f + w * EDGE_SHARE
                val headGap = (dot - h.tip).getDistance() - h.length - r
                val crossGap = move.cross?.let { (it - dot).getDistance() - r - w * 3.15f * move.crossSize }
                val len = move.points.zipWithNext { a, b -> (a - b).getDistance() }.sum()
                assertTrue(distanceToLine(dot, move.points) < 0.01f)
                val p = "$z/${all[i].order.first()}: total=${len*z}, dot=${r*z}, head=${h.length*z}, start=${(dot-move.points.first()).getDistance()*z}, gap=${headGap*z}, cross=${crossGap?.times(z)}"
                if (headGap < 0f || (crossGap != null && crossGap < 0f)) errors += p
            }
        }
        assertTrue(errors.isEmpty(), errors.joinToString("\n"))
    }
}
