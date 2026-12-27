package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.orders.baseOf
import io.github.ray.greatpowers.shared.ui.ResultMark
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConnectedShortRetreatRegressionTest {
    @Test fun newYorkAndMassachusettsAtTheSelectionZoom() =
        connected("nyc", "nyc", "mas", "Army", 4f, Offset(-1340.8357f, -857.5969f))

    @Test fun camagueyAndHolguinAtTheSelectionZoom() =
        connected("cam/nc", "cam/sc", "hol", "Fleet", 3.3208292f, Offset(-1025.1945f, -1127.6893f))

    @Test fun theRemainingElevenRetreatsStayConnectedAtFourTimesZoom() {
        connected("ech", "ech", "lon", "Fleet", 4f, Offset(-1184.6123f, -63.29837f), "atlanticcolonies")
        val kinds = listOf("Army", "Fleet")
        for (arriving in kinds) for (holding in kinds) {
            connected("pen", "pen", "nen", arriving, 4f, Offset(0f, -249.16254f), "atlanticcolonies", holding)
        }
        connected("cam/nc", "cam/nc", "hol", "Fleet", 4f, Offset(-1484.9402f, -1400.582f))
        for (holding in kinds) connected("jac", "jac", "tam", "Army", 4f, Offset(-1302.3284f, -1249.0149f), holding = holding)
        val newYorkPan = Offset(-1340.8357f, -857.5969f)
        connected("nyc", "nyc", "mas", "Army", 4f, newYorkPan, holding = "Fleet")
        for (holding in kinds) connected("nyc", "nyc", "mas", "Fleet", 4f, newYorkPan, holding = holding)
    }

    private fun connected(
        from: String, holder: String, to: String, kind: String, zoom: Float, pan: Offset,
        map: String = "civilwar", holding: String = kind,
    ) {
        val model = ShippedMap.modelOf(map)
        val powers = model.json.powers.keys.take(2)
        val human = powers.first()
        val origin = UnitDto(holder, powers.last(), holding)
        val dest = UnitDto(to, human, kind)
        val centres = listOf(baseOf(from), to).filter { it in model.scAnchors() }.associateWith { human }
        val result = ResultMark(listOf(from, "Move", to), human, "success", true)
        val layer = ResultsLayer(listOf(origin, dest), emptyList(), centres, listOf(result), emptyList(), startBeside = setOf(from))
        val fit = minOf(1280f / model.width, 600f / model.height)
        val tokenPx = PieceSizes.TOKEN_DP * 2f
        val linePx = RESULT_LINE_WIDTH.value * 2f
        val token = tokenContentPx(tokenPx, planZoom(zoom))
        val width = linePx / planZoom(zoom)
        val edge = width * EDGE_SHARE
        val cap = resultLineWidth(width, own = true) / 2f + edge
        val a = checkNotNull(model.unitAnchor(holder)) * fit
        val b = checkNotNull(model.unitAnchor(to)) * fit
        val axis = (b - a) / (b - a).getDistance()
        val shape = plannedResults(model, layer, fit, zoom, tokenPx, linePx, human).single()
        val h = checkNotNull(shape.head)
        val tail = shape.points.first()
        fun projection(v: Offset) = v.x * axis.x + v.y * axis.y
        assertTrue(projection(h.direction) > 0f && projection(h.tip - tail) > 0f, "$from → $to should point forward")
        assertEquals(to, model.provinceAt(h.tip / fit))
        val sourceRay = (tail - a) / (tail - a).getDistance()
        val badge = scBadgeRadius(token * PieceSizes.MARK_DP / PieceSizes.TOKEN_DP, own = true)
        val sourceBody = tokenEdge(holding == "Fleet", token, sourceRay) + cap
        val sourceBadge = if (baseOf(from) in centres)
            badgeGap(scBadgeCentre(a, token) - a, sourceRay, badge + cap, 0f) else 0f
        assertTrue(abs((tail-a).getDistance() - maxOf(sourceBody, sourceBadge)) * zoom < 0.05f, "tail must touch the holder")
        val arrivalRay = (h.tip - b) / (h.tip - b).getDistance()
        val atBody = abs((h.tip-b).getDistance() - tokenEdge(kind == "Fleet", token, arrivalRay)) * zoom < .05f
        val head = headTriangle(h)
        val atBadge = to in centres && touchesConvoyHead(scBadgeCentre(b, token), badge + edge + .02f, head)
        assertTrue(atBody || atBadge, "tip must meet the arriving token or its badge")
        val wings = shape.retreatWings()
        val wingRadius = .85f * minOf(resultLineWidth(width, true), h.length * .30f) +
            minOf(resultLineWidth(width, true) * .25f, h.length * .07f)
        assertTrue(distanceToLine(tail, wings) > wingRadius + cap + 3f/zoom, "three pixels of open stem")
        assertTrue(!touchesConvoyHead(tail, edge + cap + 3f/zoom, head), "head must leave the start visible")
        val viewTip = pan + h.tip * zoom
        val round = (Offset(viewTip.x.roundToInt().toFloat(), viewTip.y.roundToInt().toFloat()) - pan) / zoom
        val live = tokenContentPx(tokenPx, zoom)
        for (tap in listOf(h.tip, round))
            assertEquals(shape.index, pickResult(model, layer, listOf(shape), emptyList(), tap, fit, live, 0f, linePx / zoom))
    }
}
