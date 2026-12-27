package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class MapViewTest {
    private val blankTiles: suspend (TileKey) -> ImageBitmap = { ImageBitmap(512, 512) }

    private fun androidx.compose.ui.test.ComposeUiTest.viewState(): MapViewState =
        onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapViewStateKey]

    @Test
    fun drawsOneNodePerStartUnitAtItsAnchor() = runComposeUiTest {
        setContent { MapView(ShippedMap.model, ShippedMap.start, Modifier.size(800.dp, 400.dp), tileLoader = blankTiles) }
        waitForIdle()
        val units = onAllNodes(SemanticsMatcher("unit tag") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("unit:") == true })
            .fetchSemanticsNodes()
        assertEquals(22, units.size)
        val tags = units.map { it.config[SemanticsProperties.TestTag] }.toSet()
        assertTrue("unit:stp" in tags && "unit:lon" in tags && "unit:con" in tags)
        val map = onNodeWithTag(MAP_TAG).fetchSemanticsNode().boundsInRoot
        val v = viewState()
        for (u in ShippedMap.start.units) {
            val node = onNodeWithTag("unit:" + u.province.substringBefore('/')).getBoundsInRoot()
            val a = ShippedMap.model.unitAnchor(u.province)!!
            val want = v.mapToView(a.x, a.y) + map.topLeft
            val cx = (node.left.value + node.right.value) / 2f
            val cy = (node.top.value + node.bottom.value) / 2f
            assertTrue(abs(cx - want.x) < 1.5f && abs(cy - want.y) < 1.5f, "${u.province}: node ($cx, $cy), anchor $want")
        }
    }

    @Test
    fun pinchZoomEqualsFingerSpanRatioAndIsClamped() = runComposeUiTest {
        setContent { MapView(ShippedMap.model, ShippedMap.start, Modifier.size(800.dp, 400.dp), tileLoader = blankTiles) }
        waitForIdle()
        val map = onNodeWithTag(MAP_TAG)
        fun pinch(ratio: Float) = map.performTouchInput {
            val c = center
            val (d0, d1) = if (ratio >= 1f) 80f to 80f * ratio else 80f / ratio to 80f
            pinch(Offset(c.x - d0 / 2, c.y), Offset(c.x - d1 / 2, c.y), Offset(c.x + d0 / 2, c.y), Offset(c.x + d1 / 2, c.y), 400)
        }
        pinch(1.65f)
        waitForIdle()
        assertEquals(1.65f, viewState().zoom, 0.02f)
        pinch(4f / 1.65f)
        waitForIdle()
        assertEquals(4f, viewState().zoom, 0.001f)
        repeat(3) { pinch(4f) }
        waitForIdle()
        assertEquals(8f, viewState().zoom, 0.001f)
        repeat(3) { pinch(0.25f) }
        waitForIdle()
        assertEquals(1f, viewState().zoom, 0.001f)
        val size = map.fetchSemanticsNode().size.toSize()
        assertEquals((size.width - ShippedMap.json.width * viewState().fitScale) / 2f, viewState().offsetX, 0.01f)
        assertEquals(0f, viewState().offsetY, 0.01f)
    }

    @Test
    fun zoom1IsFitScreenWithTheWholeMapVisible() = runComposeUiTest {
        setContent { MapView(ShippedMap.model, ShippedMap.start, Modifier.size(800.dp, 400.dp), tileLoader = blankTiles) }
        waitForIdle()
        val size = onNodeWithTag(MAP_TAG).fetchSemanticsNode().size.toSize()
        val v = viewState()
        assertEquals(1f, v.zoom)
        // Landscape area: the height limits the scale (fit-height), the width keeps side margins.
        assertEquals(size.height / ShippedMap.json.height, v.fitScale, 1e-5f)
        val topLeft = v.mapToView(0f, 0f)
        val bottomRight = v.mapToView(ShippedMap.json.width.toFloat(), ShippedMap.json.height.toFloat())
        assertEquals(0f, topLeft.y, 0.01f)
        assertEquals(size.height, bottomRight.y, 0.01f)
        assertEquals(size.width - bottomRight.x, topLeft.x, 0.01f, "side margins are equal")
        assertTrue(topLeft.x > 0f, "the map is narrower than the area: $topLeft")
    }

    @Test
    fun dragsStayInsideTheMap() = runComposeUiTest {
        setContent { MapView(ShippedMap.model, ShippedMap.start, Modifier.size(800.dp, 400.dp), tileLoader = blankTiles) }
        waitForIdle()
        val map = onNodeWithTag(MAP_TAG)
        map.performTouchInput {
            pinch(Offset(center.x - 40, center.y), Offset(center.x - 80, center.y), Offset(center.x + 40, center.y), Offset(center.x + 80, center.y), 300)
        }
        waitForIdle()
        val size = map.fetchSemanticsNode().size.toSize()
        for (dir in listOf(Offset(-1f, 0f), Offset(1f, 0f), Offset(0f, -1f), Offset(0f, 1f))) {
            val step = Offset(dir.x * size.width * 0.4f, dir.y * size.height * 0.4f)
            repeat(10) {
                map.performTouchInput { swipe(center - step, center + step, 200) }
            }
            waitForIdle()
            val v = viewState()
            val contentW = ShippedMap.json.width * v.fitScale * v.zoom
            val contentH = ShippedMap.json.height * v.fitScale * v.zoom
            // Each axis on its own: cover the area when larger, stay centred when smaller.
            if (contentW >= size.width) {
                assertTrue(v.offsetX <= 0.01f && v.offsetX + contentW >= size.width - 0.01f, "x band after $dir: $v")
            } else {
                assertEquals((size.width - contentW) / 2f, v.offsetX, 0.01f, "narrow map not centred after $dir")
            }
            if (contentH >= size.height) {
                assertTrue(v.offsetY <= 0.01f && v.offsetY + contentH >= size.height - 0.01f, "y band after $dir: $v")
            } else {
                assertEquals((size.height - contentH) / 2f, v.offsetY, 0.01f, "short map not centred after $dir")
            }
        }
    }

    private fun androidx.compose.ui.test.ComposeUiTest.provinceNodes() =
        onAllNodes(SemanticsMatcher("province tag") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("province:") == true })
            .fetchSemanticsNodes()

    private fun androidx.compose.ui.test.ComposeUiTest.selectedProvinces(): List<String> =
        provinceNodes().filter { it.config.getOrNull(SemanticsProperties.Selected) == true }
            .map { it.config[SemanticsProperties.TestTag].removePrefix("province:") }

    /** Taps the map at the view position of map point [p] (map pixels) with real touch input. */
    private fun androidx.compose.ui.test.ComposeUiTest.tapMapPoint(p: Offset) {
        val at = viewState().mapToView(p.x, p.y)
        onNodeWithTag(MAP_TAG).performTouchInput { click(at) }
        waitForIdle()
    }

    @Composable
    private fun SelectableMap(onSelected: (String?) -> Unit = {}) {
        var selected by remember { mutableStateOf<String?>(null) }
        MapView(
            ShippedMap.model, ShippedMap.start, Modifier.size(800.dp, 400.dp), tileLoader = blankTiles,
            selected = selected,
            onSelect = { selected = it; onSelected(it) },
        )
    }

    @Test
    fun oneProvinceNodePerProvinceAtItsUnitAnchor() = runComposeUiTest {
        setContent { SelectableMap() }
        waitForIdle()
        val nodes = provinceNodes()
        val ids = nodes.map { it.config[SemanticsProperties.TestTag].removePrefix("province:") }
        assertEquals(ShippedMap.json.provinces.map { it.id }.sorted(), ids.sorted())
        assertTrue(ids.none { '/' in it })
        val map = onNodeWithTag(MAP_TAG).fetchSemanticsNode().boundsInRoot
        val v = viewState()
        for (n in nodes) {
            val id = n.config[SemanticsProperties.TestTag].removePrefix("province:")
            val a = ShippedMap.model.unitAnchor(id)!!
            val want = v.mapToView(a.x, a.y) + map.topLeft
            val c = n.boundsInRoot.center
            assertTrue(abs(c.x - want.x) < 1.5f && abs(c.y - want.y) < 1.5f, "$id: node $c, anchor $want")
        }
        assertEquals(emptyList(), selectedProvinces())
    }

    @Test
    fun tapSelectsExactlyTheTappedProvince() = runComposeUiTest {
        var last: String? = "unset"
        setContent { SelectableMap { last = it } }
        waitForIdle()
        tapMapPoint(ShippedMap.model.unitAnchor("par")!!)
        assertEquals(listOf("par"), selectedProvinces())
        tapMapPoint(ShippedMap.model.unitAnchor("bla")!!)
        assertEquals(listOf("bla"), selectedProvinces())
        tapMapPoint(ShippedMap.model.unitAnchor("stp/sc")!!)
        assertEquals(listOf("stp"), selectedProvinces())
        assertEquals("stp", last)
    }

    @Test
    fun tapSelectsTheRightProvinceAfterZoomAndPan() = checkTapsAfterZoomAndPan(4f)

    @Test
    fun tapSelectsTheRightProvinceAfterMaximumManualZoomAndPan() =
        checkTapsAfterZoomAndPan(MapViewport.MAX_MANUAL_ZOOM)

    private fun checkTapsAfterZoomAndPan(zoom: Float) = runComposeUiTest {
        setContent { SelectableMap() }
        waitForIdle()
        val map = onNodeWithTag(MAP_TAG)
        map.performTouchInput {
            val start = Offset(40f, 0f)
            val end = start * zoom
            pinch(center - start, center - end, center + start, center + end, 300)
        }
        waitForIdle()
        assertEquals(zoom, viewState().zoom, 0.001f)
        val bel = ShippedMap.model.unitAnchor("bel")!!
        val size = map.fetchSemanticsNode().size.toSize()
        val delta = Offset(size.width / 2f, size.height / 2f) - viewState().mapToView(bel.x, bel.y)
        map.performTouchInput { swipe(center - delta / 2f, center + delta / 2f, 300) }
        waitForIdle()
        val v = viewState()
        val inView = ShippedMap.json.provinces.map { it.id }.filter { id ->
            val p = v.mapToView(ShippedMap.model.unitAnchor(id)!!.x, ShippedMap.model.unitAnchor(id)!!.y)
            p.x in 10f..size.width - 10f && p.y in 10f..size.height - 10f
        }
        assertTrue("bel" in inView && inView.size >= 3, "in view: $inView")
        for (id in inView) {
            tapMapPoint(ShippedMap.model.unitAnchor(id)!!)
            assertEquals(listOf(id), selectedProvinces(), "tap on $id")
        }
    }

    @Test
    fun dragAndPinchDoNotChangeTheSelection() = runComposeUiTest {
        setContent { SelectableMap() }
        waitForIdle()
        tapMapPoint(ShippedMap.model.unitAnchor("vie")!!)
        val map = onNodeWithTag(MAP_TAG)
        map.performTouchInput { swipe(center, center + Offset(120f, 40f), 200) }
        map.performTouchInput {
            pinch(Offset(center.x - 40, center.y), Offset(center.x - 80, center.y), Offset(center.x + 40, center.y), Offset(center.x + 80, center.y), 300)
        }
        waitForIdle()
        assertEquals(listOf("vie"), selectedProvinces())
    }

    @Test
    fun accessibilityClickOnAProvinceNodeSelectsIt() = runComposeUiTest {
        setContent { SelectableMap() }
        waitForIdle()
        onNodeWithTag("province:mun").performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        assertEquals(listOf("mun"), selectedProvinces())
    }
}
