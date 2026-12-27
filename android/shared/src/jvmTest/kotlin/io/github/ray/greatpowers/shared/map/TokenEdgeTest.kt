package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/** Checks [tokenEdge] at size 60 against the 1.1-grown rendered outline: circle (fleet) or sampled shield polygon (army). */
class TokenEdgeTest {
    private val size = 60f
    private val grown = size * 0.5f * 1.1f

    /** The rendered shield (unit space, as in TokenShapes) scaled by [grown], quadratics sampled. */
    private fun shield(): List<Offset> {
        val points = mutableListOf(Offset(-0.84f * grown, -0.88f * grown), Offset(0.84f * grown, -0.88f * grown), Offset(0.84f * grown, 0.06f * grown))
        fun quad(p0: Offset, control: Offset, p2: Offset, steps: Int = 256) {
            for (i in 1..steps) {
                val t = i.toFloat() / steps
                val u = 1f - t
                points += Offset(grown * (u * u * p0.x + 2f * u * t * control.x + t * t * p2.x), grown * (u * u * p0.y + 2f * u * t * control.y + t * t * p2.y))
            }
        }
        quad(Offset(0.84f, 0.06f), Offset(0.84f, 0.66f), Offset(0f, 1f))
        quad(Offset(0f, 1f), Offset(-0.84f, 0.66f), Offset(-0.84f, 0.06f))
        return points
    }

    /** Smallest positive ray parameter where [dir] from the origin crosses the closed polygon. */
    private fun hit(polygon: List<Offset>, dir: Offset): Float {
        var best = Float.MAX_VALUE
        for (i in polygon.indices) {
            val a = polygon[i]
            val e = polygon[(i + 1) % polygon.size] - a
            val denom = dir.x * e.y - dir.y * e.x
            if (abs(denom) < 1e-9f) continue
            val t = (a.x * e.y - a.y * e.x) / denom
            val u = (a.x * dir.y - a.y * dir.x) / denom
            if (t > 0f && u in -0.0001f..1.0001f && t < best) best = t
        }
        return best
    }

    @Test
    fun tokenEdgeMatchesGrownCircleAndSampledShield() {
        val shield = shield()
        for (fleet in listOf(true, false)) {
            for (degree in 0 until 360) {
                val angle = (degree * PI / 180.0).toFloat()
                val dir = Offset(cos(angle), sin(angle))
                val expected = if (fleet) grown else hit(shield, dir)
                val actual = tokenEdge(fleet, size, dir)
                assertTrue(
                    abs(actual - expected) <= 0.02f,
                    "fleet=$fleet degree=$degree expected=$expected actual=$actual",
                )
            }
        }
    }
}
