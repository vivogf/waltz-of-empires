package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * `paintPath` semantics (architecture §5.1) on a small hand-written map. The four squares do not
 * overlap. `aaa` has no `paintPath` key, `bbb` has `null`, `ccc` has `""`, `ddd` has a smaller outline.
 */
class OwnerFillPathTest {
    private val model = MapModel(
        MapJsonCodec.decode(
            """
            {"version":1,"variant":"test","width":100,"height":40,
             "provinces":[
              {"id":"aaa","kind":"land","path":"M0 0l10 0l0 10l-10 0z","label":{"x":5,"y":5}},
              {"id":"bbb","kind":"land","path":"M20 0l10 0l0 10l-10 0z","paintPath":null,"label":{"x":25,"y":5}},
              {"id":"ccc","kind":"land","path":"M40 0l10 0l0 10l-10 0z","paintPath":"","label":{"x":45,"y":5}},
              {"id":"ddd","kind":"coastal","path":"M60 0l20 0l0 20l-20 0z","paintPath":"M64 4l6 0l0 6l-6 0z","label":{"x":70,"y":10}}
             ],
             "anchors":{"unit":{"aaa":[5,5],"bbb":[25,5],"ccc":[45,5],"ddd":[70,10]}},
             "tiles":{},
             "powers":{"England":{"color":"#2040A0"}}}
            """.trimIndent(),
            placement = null,
        ),
    )

    @Test
    fun missingOrNullPaintPathKeepsTheLegacyFill() {
        assertSame(model.provincePaths.getValue("aaa"), model.ownerFillPath("aaa"))
        assertSame(model.provincePaths.getValue("bbb"), model.ownerFillPath("bbb"))
        assertNull(model.paintOutline("aaa"))
        assertNull(model.paintOutline("bbb"))
    }

    @Test
    fun explicitEmptyPaintPathMeansNoFillButTheProvinceIsStillSelectable() {
        assertNull(model.ownerFillPath("ccc"), "empty paintPath must paint nothing")
        assertNull(model.paintOutline("ccc"))
        assertEquals("ccc", model.provinceAt(Offset(45f, 5f)))
    }

    @Test
    fun nonEmptyPaintPathIsTheOwnerFillOnly() {
        val outline = assertNotNull(model.paintOutline("ddd"), "ddd has no paint outline")
        val hits = ProvinceHitTester(mapOf("ddd" to outline))
        assertEquals("ddd", hits.hit(66f, 6f), "paint outline lost its interior")
        assertNull(hits.hit(62f, 2f), "paint outline still covers the logical-only corner")

        val fill = assertNotNull(model.ownerFillPath("ddd"), "ddd has no owner fill")
        assertNotSame(model.provincePaths.getValue("ddd"), fill)
        assertEquals(Rect(64f, 4f, 70f, 10f), fill.getBounds(), "owner fill is not the paint outline")

        // The logical path, selection and hit test keep the whole 20 x 20 province.
        assertEquals(Rect(60f, 0f, 80f, 20f), model.provincePaths.getValue("ddd").getBounds())
        assertEquals("ddd", model.provinceAt(Offset(62f, 2f)))
        assertEquals("ddd", model.provinceAt(Offset(79f, 19f)))
    }

    @Test
    fun nonEmptyPaintPathIsParsedOnceAndCached() {
        assertSame(model.ownerFillPath("ddd"), model.ownerFillPath("ddd"))
        assertSame(model.paintOutline("ddd"), model.paintOutline("ddd"))
        assertContentEquals(
            intArrayOf(64, 4, 70, 4, 70, 10, 64, 10),
            assertNotNull(model.paintOutline("ddd")).single(),
        )
    }

    @Test
    fun logicalRingsAndAnchorsIgnoreThePaintPath() {
        assertContentEquals(
            intArrayOf(60, 0, 80, 0, 80, 20, 60, 20),
            model.geometry.provinceRings.getValue("ddd").single(),
        )
        assertEquals(Offset(70f, 10f), model.unitAnchor("ddd"))
    }

    @Test
    fun legacySeaAndSchematicMapsKeepTheirPaths() {
        val schematic = MapModel(model.json.copy(
            variant = "pure",
            provinces = model.json.provinces.map { it.copy(paintPath = null) },
        ))
        val sea = MapModel(model.json.copy(
            provinces = model.json.provinces.map { it.copy(kind = "sea", paintPath = null) },
        ))
        for (legacy in listOf(schematic, sea)) {
            assertEquals(1, legacy.json.version)
            assertSame(legacy.provincePaths.getValue("ddd"), legacy.ownerFillPath("ddd"))
            assertEquals("ddd", legacy.provinceAt(Offset(62f, 2f)))
        }
    }
}
