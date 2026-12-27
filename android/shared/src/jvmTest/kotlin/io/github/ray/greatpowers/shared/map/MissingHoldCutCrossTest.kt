package io.github.ray.greatpowers.shared.map

import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.ui.ResultMark
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MissingHoldCutCrossTest {
    @Test fun cutHoldSupportsOnCrowdedWorldWarIiCentresShowTheirCross() {
        val model = ShippedMap.modelOf("wwii")
        val fit = MapViewport.fitScale(model.width, model.height, 1280f, 600f)
        val cases = listOf(
            Triple("inn", "trn", "mun"),
            Triple("bra", "vie", "cra"),
            Triple("ber", "wei", "brl"),
        )
        val failed = mutableListOf<String>()
        for (zoom in listOf(1f, 2f, MapViewport.MAX_ZOOM, MapViewport.MAX_MANUAL_ZOOM)) {
            val token = tokenContentPx(PieceSizes.TOKEN_DP * 2f, zoom)
            val w = RESULT_LINE_WIDTH.value * 2f / zoom
            for ((supporter, held, attacker) in cases) {
                val layer = ResultsLayer(
                    listOf(UnitDto(held, "Italy", "Army"), UnitDto(supporter, "Italy", "Army"), UnitDto(attacker, "Austria", "Army")),
                    emptyList(), emptyMap(),
                    listOf(
                        ResultMark(listOf(supporter, "Support", held, held), "Italy", "supportCut", own = false),
                        ResultMark(listOf(attacker, "Move", supporter), "Austria", "bounce", own = false),
                    ),
                    emptyList(),
                )
                val s = planResults(model, layer, fit, token, w).first()
                val key = "$supporter>$held by $attacker at $zoom"
                val ring = assertNotNull(s.held, key)
                assertEquals(ResultKind.SupportHold, s.kind, key)
                assertEquals(null, s.head, key)
                assertEquals(null, s.join, key)
                assertTrue(s.failed, key)
                assertTrue(abs((s.points.last() - ring).getDistance() - token * HOLD_RING_RADIUS) <= 0.05f, key)
                val x = s.cross
                if (x == null) {
                    failed += key
                    continue
                }
                assertTrue(s.crossSize in 0.4f..1f, key)
                assertTrue(x.x.isFinite() && x.y.isFinite(), key)
                val anchors = layer.units.map { model.unitAnchor(it.province)!! * fit }
                assertTrue(anchors.none { (x - it).getDistance() < token * 0.5f }, "$key cross centre covers a unit")
                if (zoom == 1f) {
                    val rim = (x - ring).getDistance() - token * HOLD_RING_RADIUS
                    assertTrue(rim in -0.05f..(w + 0.05f), "$key cross too far from ring")
                    // Full bounding square, including the pale rim and dark underlay.
                    val half = w * s.crossSize * (CROSS_ARM + (CROSS_STROKE + 1f + 0.6f) / 2f)
                    for (at in anchors) {
                        val dx = (abs(x.x - at.x) - half).coerceAtLeast(0f)
                        val dy = (abs(x.y - at.y) - half).coerceAtLeast(0f)
                        val body = token * 0.5f
                        assertTrue(dx * dx + dy * dy >= body * body - 0.05f, "$key cross overlaps a unit")
                    }
                }
            }
        }
        assertTrue(failed.isEmpty(), "missing crosses for $failed")
    }
}
