package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Whole provinces have one centre point shared by the empty SC dot and an occupying unit, standing
 * in that province. Coast nodes keep their raw fleet point; dislodged direction stays the raw angle.
 */
class UnitAtCentreTest {
    @Test
    fun unitTokenAndScDotShareTheCentreOnEveryShippedMap() {
        val mapIds = ShippedMap.dir.listFiles().orEmpty().filter { File(it, "map.json").isFile }.map { it.name }.sorted()
        assertTrue(mapIds.isNotEmpty(), "no shipped maps under ${ShippedMap.dir}")
        val failures = mutableListOf<String>()
        fun check(ok: Boolean, msg: String) { if (!ok) failures += msg }
        for (mapId in mapIds) {
            val model = ShippedMap.modelOf(mapId)
            val sc = model.scAnchors()
            for (p in model.json.provinces) {
                val at = model.unitAnchor(p.id)
                check(at != null && model.provinceAt(at) == p.id, "$mapId ${p.id}: invalid unit position $at")
            }
            for ((id, centre) in sc) {
                val at = model.unitAnchor(id)
                check(at == centre, "$mapId $id: unit $at != sc dot $centre")
            }
            for ((node, raw) in model.json.anchors.unit) {
                if ('/' !in node) continue
                val expected = Offset(raw[0], raw[1])
                check(model.provinceAt(expected) == node.substringBefore('/'), "$mapId $node: outside base province")
                check(model.unitAnchor(node) == expected, "$mapId $node: coast moved ${model.unitAnchor(node)} != $expected")
            }
            for ((node, dis) in model.json.anchors.dislodged) {
                val raw = model.json.anchors.unit[node] ?: continue
                val v = Offset(dis[0] - raw[0], dis[1] - raw[1])
                val len = v.getDistance()
                if (len <= 0.01f) continue
                val expected = v / len
                val actual = model.dislodgedDirection(node)
                check((actual - expected).getDistance() <= 0.001f, "$mapId $node: dislodged $actual != raw $expected")
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }
}
