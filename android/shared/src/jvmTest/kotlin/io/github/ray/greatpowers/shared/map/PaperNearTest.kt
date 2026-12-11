package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.SettingsScreen
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.delay

/**
 * Paper up close (owner decision 2026-12-01): with «Relief up close» off, the default, the map
 * stays on the paper tiles (style B) at every zoom, and the relief tiles (style A) are never
 * asked from the loader. The tile layers draw only tiles the loader returned, so a relief tile
 * that is never asked for is never drawn. With the setting on, relief loads near as before.
 */
@OptIn(ExperimentalTestApi::class)
class PaperNearTest {
    private val model = ShippedMap.model
    private val zooms = listOf(1f, 2f, 2.65f, 3f, 3.5f, 4f)

    private class Loads(val relief: List<TileKey>, val paper: List<TileKey>, val log: String)

    private fun ComposeUiTest.waitDrawn() {
        waitUntil(timeoutMillis = 20_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitForIdle()
    }

    /** The tiles the map asks for while it zooms from 1× to 4× around one point, then after [flip] if set. */
    private fun loads(reliefNear: Boolean?, flip: Boolean? = null): Loads {
        val keys = CopyOnWriteArrayList<TileKey>()
        val setting = mutableStateOf(reliefNear ?: false)
        val log = StringBuilder("reliefNear=${reliefNear ?: "default"}\n")
        runAt(TestScreen.PHONE) {
            val vp = MapViewport(model.width, model.height)
            setContent {
                val map = @androidx.compose.runtime.Composable {
                    MapView(model, ShippedMap.start, Modifier.fillMaxSize(), viewport = vp, tileLoader = { key ->
                        keys += key
                        ImageBitmap(1, 1)
                    })
                }
                if (reliefNear == null) map() else CompositionLocalProvider(LocalReliefNear provides setting.value) { map() }
            }
            waitDrawn()
            for (z in zooms) {
                runOnIdle {
                    vp.gesture(vp.current().mapToView(1800f, 1900f), Offset.Zero, z / vp.zoom)
                    vp.settle()
                }
                // The tile requests start after the view settles: wait until no new tile is asked for.
                var seen = -1
                while (seen != keys.size) {
                    seen = keys.size
                    Thread.sleep(300)
                    waitDrawn()
                }
                assertEquals(z, vp.zoom, 0.01f)
                log.append("  ${z}x: relief tiles asked ${keys.count { it.style == "A" }}, paper ${keys.count { it.style == "B" }}\n")
            }
            if (flip != null) {
                keys.clear()
                runOnIdle { setting.value = flip }
                var seen = -1
                while (seen != keys.size) {
                    seen = keys.size
                    Thread.sleep(300)
                    waitDrawn()
                }
                log.append("  flipped to $flip: relief tiles asked ${keys.count { it.style == "A" }}\n")
            }
        }
        println(log)
        return Loads(keys.filter { it.style == "A" }, keys.filter { it.style == "B" }, log.toString())
    }

    @Test
    fun noReliefTileIsAskedForUpTo4xByDefault() {
        val l = loads(null)
        assertTrue(l.paper.any { it.level > 0 }, "no sharper paper level asked for\n${l.log}")
        assertEquals(emptyList(), l.relief, "relief tiles asked for\n${l.log}")
    }

    @Test
    fun noReliefTileIsAskedForWithTheSettingOff() {
        val l = loads(false)
        assertEquals(emptyList(), l.relief, "relief tiles asked for\n${l.log}")
    }

    @Test
    fun turningTheSettingOnAt4xLoadsReliefAtOnce() {
        val l = loads(false, flip = true)
        assertTrue(l.relief.any { it.level == 2 }, "no sharp relief tile after the switch\n${l.log}")
    }

    @Test
    fun turningTheSettingOffAt4xStopsAskingForRelief() {
        val l = loads(true, flip = false)
        assertTrue(l.log.contains("flipped to false: relief tiles asked 0"), l.log)
    }

    /**
     * With the setting off no relief tile is in the cache, so turning it on at 4× must keep the
     * paper until the relief arrives, not show the bare backdrop.
     */
    @Test
    fun turningTheSettingOnAt4xKeepsThePaperWhileReliefLoads() {
        val setting = mutableStateOf(false)
        fun solid(c: Color) = ImageBitmap(256, 256).also { Canvas(it).drawRect(0f, 0f, 256f, 256f, Paint().apply { color = c }) }
        val red = solid(Color.Red)
        val blue = solid(Color.Blue)
        // A small window: on the JVM a layer scaled past about 4000 px is not drawn at all.
        runSkikoComposeUiTest(Size(400f, 180f), Density(1f)) {
            val vp = MapViewport(model.width, model.height)
            setContent {
                CompositionLocalProvider(LocalReliefNear provides setting.value) {
                    MapView(model, ShippedMap.start, Modifier.fillMaxSize(), viewport = vp, tileLoader = { key ->
                        if (key.style == "A") { delay(1500); blue } else red
                    })
                }
            }
            waitDrawn()
            runOnIdle {
                vp.gesture(vp.current().mapToView(1800f, 1900f), Offset.Zero, 4f / vp.zoom)
                vp.settle()
            }
            waitDrawn()
            fun paper(): Int {
                val px = onNodeWithTag(MAP_TAG).captureToImage().toPixelMap()
                var n = 0
                for (x in 0 until px.width step 4) for (y in 0 until px.height step 4) {
                    val c = px[x, y]
                    if (c.red - c.green > 0.3f) n++
                }
                return n
            }
            val before = paper()
            runOnIdle { setting.value = true }
            waitForIdle()
            val right = paper()
            Thread.sleep(500)
            val later = paper()
            assertTrue(before > 0, "no paper at 4x")
            assertTrue(right * 2 >= before && later * 2 >= before, "paper pixels: before $before, right after the switch $right, 0.5 s later $later")
        }
    }

    @Test
    fun theSettingsSwitchFlipsReliefNear() = runAt(TestScreen.PHONE) {
        val settings = MemoryAppSettings()
        setContent { MaterialTheme { Surface { SettingsScreen(settings, onBack = {}, Modifier.fillMaxSize()) } } }
        assertFalse(settings.reliefNear.value)
        onNodeWithTag("setting:relief-near").performScrollTo().performClick()
        waitForIdle()
        assertTrue(settings.reliefNear.value)
        onNodeWithTag("setting:relief-near").performScrollTo().performClick()
        waitForIdle()
        assertFalse(settings.reliefNear.value)
    }

    @Test
    fun reliefLoadsNearWithTheSettingOn() {
        val l = loads(true)
        assertTrue(l.relief.any { it.level == 2 }, "no sharp relief tile at 4x\n${l.log}")
    }
}
