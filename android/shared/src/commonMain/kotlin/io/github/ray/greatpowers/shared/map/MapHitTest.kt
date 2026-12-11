package io.github.ray.greatpowers.shared.map

/**
 * Point-in-path test over the province rings that the cached fill Paths are built from
 * (even-odd rule, so holes such as lakes are outside). Each province keeps its bounding box,
 * so a tap checks the edges of only a few provinces.
 */
class ProvinceHitTester(rings: Map<String, List<IntArray>>) {
    private val ids: List<String> = rings.keys.toList()
    private val ringsById: List<List<IntArray>> = ids.map { rings.getValue(it) }

    /** minX, minY, maxX, maxY per province. */
    private val bounds = FloatArray(ids.size * 4).also { b ->
        ringsById.forEachIndexed { i, rs ->
            var minX = Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            for (r in rs) {
                var k = 0
                while (k < r.size) {
                    val x = r[k].toFloat()
                    val y = r[k + 1].toFloat()
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                    k += 2
                }
            }
            b[4 * i] = minX; b[4 * i + 1] = minY; b[4 * i + 2] = maxX; b[4 * i + 3] = maxY
        }
    }

    /** The province that contains map point ([x], [y]) in map pixels, or null. */
    fun hit(x: Float, y: Float): String? {
        for (i in ids.indices) {
            if (x < bounds[4 * i] || y < bounds[4 * i + 1] || x > bounds[4 * i + 2] || y > bounds[4 * i + 3]) continue
            if (inside(ringsById[i], x, y)) return ids[i]
        }
        return null
    }

    private fun inside(rings: List<IntArray>, x: Float, y: Float): Boolean {
        var odd = false
        for (r in rings) {
            val n = r.size / 2
            var j = n - 1
            for (i in 0 until n) {
                val xi = r[2 * i].toFloat()
                val yi = r[2 * i + 1].toFloat()
                val xj = r[2 * j].toFloat()
                val yj = r[2 * j + 1].toFloat()
                if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) odd = !odd
                j = i
            }
        }
        return odd
    }
}
