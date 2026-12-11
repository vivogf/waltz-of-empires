package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The production hit-test ([MapModel.provinceAt]) against the shipped classical map.json.
 * Interior points are chosen with an independent polygon check (java.awt even-odd paths).
 */
class MapHitTestTest {
    private val model = ShippedMap.model
    private val json = ShippedMap.json

    private fun awtPath(rings: List<IntArray>): Path2D.Double = Path2D.Double(Path2D.WIND_EVEN_ODD).apply {
        for (r in rings) {
            moveTo(r[0].toDouble(), r[1].toDouble())
            var i = 2
            while (i < r.size) {
                lineTo(r[i].toDouble(), r[i + 1].toDouble())
                i += 2
            }
            closePath()
        }
    }

    /** A grid point well inside [rings] (an 8 px square around it is inside) and at least 16 px from [avoid]. */
    private fun interiorPoint(rings: List<IntArray>, avoid: Offset?): Offset? {
        val path = awtPath(rings)
        val b = path.bounds2D
        var best: Offset? = null
        var bestDist = -1f
        var y = b.minY + 2
        while (y < b.maxY) {
            var x = b.minX + 2
            while (x < b.maxX) {
                if (path.contains(Rectangle2D.Double(x - 4, y - 4, 8.0, 8.0))) {
                    val p = Offset(x.toFloat(), y.toFloat())
                    val d = if (avoid == null) 0f else (p - avoid).getDistance()
                    if ((avoid == null || d >= 16f) && d > bestDist) {
                        best = p
                        bestDist = d
                    }
                }
                x += 4
            }
            y += 4
        }
        return best
    }

    @Test
    fun everyUnitAnchorAndOneMoreInteriorPointHitTheirProvince() {
        val failures = mutableListOf<String>()
        var checked = 0
        for (p in json.provinces) {
            val anchor = model.unitAnchor(p.id)!!
            val gotAnchor = model.provinceAt(anchor)
            checked++
            if (gotAnchor != p.id) failures += "${p.id} anchor $anchor -> $gotAnchor"
            val inner = interiorPoint(model.geometry.provinceRings.getValue(p.id), anchor)
            if (inner == null) {
                failures += "${p.id}: no interior point found"
                continue
            }
            val gotInner = model.provinceAt(inner)
            checked++
            if (gotInner != p.id) failures += "${p.id} interior $inner -> $gotInner"
        }
        assertEquals(150, checked)
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test
    fun coastAnchorsSelectTheParentProvince() {
        val coasts = json.anchors.unit.keys.filter { '/' in it }.sorted()
        assertEquals(listOf("bul/ec", "bul/sc", "spa/nc", "spa/sc", "stp/nc", "stp/sc"), coasts)
        for (c in coasts) assertEquals(c.substringBefore('/'), model.provinceAt(model.unitAnchor(c)!!), c)
    }

    @Test
    fun impassableLandAndOffMapPointsHitNothing() {
        val imp = json.decor.first { it.kind == "impassable" }
        val p = interiorPoint(parseMapPath(imp.path), null)!!
        assertNull(model.provinceAt(p))
        assertNull(model.provinceAt(Offset(-10f, -10f)))
        assertNull(model.provinceAt(Offset(json.width + 10f, json.height / 2f)))
    }

    @Test
    fun hitTesterHandlesHolesAndSeveralRings() {
        val outer = intArrayOf(0, 0, 100, 0, 100, 100, 0, 100)
        val hole = intArrayOf(40, 40, 60, 40, 60, 60, 40, 60)
        val island = intArrayOf(200, 200, 210, 200, 210, 210)
        val t = ProvinceHitTester(mapOf("a" to listOf(outer, hole, island), "b" to listOf(hole)))
        assertEquals("a", t.hit(10f, 10f))
        assertEquals("b", t.hit(50f, 50f))
        assertEquals("a", t.hit(208f, 202f))
        assertNull(t.hit(150f, 150f))
    }

    @Test
    fun viewToMapInvertsMapToView() {
        val v = MapViewState(zoom = 3.2f, offsetX = -812f, offsetY = -300f, fitScale = 0.2637f)
        val m = Offset(1234f, 2345f)
        val back = v.viewToMap(v.mapToView(m.x, m.y))
        assertEquals(m.x, back.x, 0.01f)
        assertEquals(m.y, back.y, 0.01f)
    }
}
