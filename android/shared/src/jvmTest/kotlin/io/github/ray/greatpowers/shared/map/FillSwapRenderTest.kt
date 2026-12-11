package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/** Half-size of a colour patch on the screen, in pixels. */
private const val PATCH_HALF = 4f

/** Grid step of the candidate patches inside the province, in map units. */
private const val STEP = 4f

/** Patches read per province: the flattest ones. */
private const val PATCHES = 5

/**
 * VAL-FILL-001/002 on the rendered map. Prussia (pru, not a supply centre) is Russian, then German.
 * The bake of the new overlay tiles is held: every frame drawn meanwhile must keep the Russian
 * fill, and after the release the German fill shows. The colour is read from the patches inside
 * Prussia that are flat in every frame read, so a power name or a border line is not in them.
 * The size-change case goes from Russian to Austrian with Germany out of play: Germany's name
 * stands on Prussia at the smaller size.
 */
@OptIn(ExperimentalTestApi::class)
class FillSwapRenderTest {
    private val blankTiles: suspend (TileKey) -> ImageBitmap = { ImageBitmap(512, 512) }
    private val model = ShippedMap.model
    private val russian = ShippedMap.start.copy(units = emptyList(), control = ShippedMap.start.control + ("pru" to "Russia"))
    private val german = russian.copy(control = russian.control + ("pru" to "Germany"))

    // Germany's name stands on its home land, Prussia too, and the flat paper halo between its
    // letters reads as a missing fill: with Germany out of play the name is not drawn.
    private val russianNoGermany = russian.copy(control = russian.control.mapValues { (_, n) -> if (n == "Germany") "Russia" else n })
    private val austrian = russianNoGermany.copy(control = russianNoGermany.control + ("pru" to "Austria"))

    private fun ComposeUiTest.waitDrawn() {
        waitUntil(timeoutMillis = 20_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitForIdle()
    }

    /** The mean colour (0..1 per channel) of all pixels of [patches] in [shot]. */
    private fun meanColour(shot: PixelMap, patches: List<Rect>): FloatArray = mean(pixels(shot, patches))

    /** The mean colour (0..1 per channel) of all pixels of [patches] in the captured frame. */
    private fun ComposeUiTest.meanColour(patches: List<Rect>): FloatArray = meanColour(capture(), patches)

    private fun ComposeUiTest.capture(): PixelMap = onRoot().captureToImage().toPixelMap()

    /** The [PATCHES] flattest patches of [province] in [shot]. */
    private fun flatPatches(vp: MapViewport, province: String, shot: PixelMap): List<Rect> = flatPatches(vp, province, listOf(shot))

    /** The [PATCHES] patches of [province] on the screen that are flattest in all of [shots]. */
    private fun flatPatches(vp: MapViewport, province: String, shots: List<PixelMap>): List<Rect> {
        val shot = shots.first()
        val bounds = checkNotNull(model.ownerFillPath(province)?.getBounds()) { "$province has no fill path" }
        val candidates = mutableListOf<Pair<Rect, Float>>()
        var y = bounds.top
        while (y <= bounds.bottom) {
            var x = bounds.left
            while (x <= bounds.right) {
                if (model.provinceAt(Offset(x, y)) == province) {
                    val c = vp.current().mapToView(x, y)
                    val rect = Rect(c.x - PATCH_HALF, c.y - PATCH_HALF, c.x + PATCH_HALF, c.y + PATCH_HALF)
                    if (rect.left >= 0f && rect.top >= 0f && rect.right <= shot.width && rect.bottom <= shot.height) {
                        candidates += rect to shots.maxOf { spread(it, rect) }
                    }
                }
                x += STEP
            }
            y += STEP
        }
        return candidates.sortedBy { it.second }.take(PATCHES).map { it.first }
    }

    /** The colours (0..1 per channel) of the pixels of [patches] in [shot]. */
    private fun pixels(shot: PixelMap, patches: List<Rect>): List<FloatArray> = patches.flatMap { p ->
        (p.top.toInt() until p.bottom.toInt()).flatMap { y ->
            (p.left.toInt() until p.right.toInt()).map { x -> shot[x, y].let { floatArrayOf(it.red, it.green, it.blue) } }
        }
    }

    private fun mean(list: List<FloatArray>): FloatArray = FloatArray(3) { i -> list.sumOf { it[i].toDouble() }.toFloat() / list.size }

    /** How far the pixels of [rect] spread from their mean colour, in 0..255 units: a label or a line spreads. */
    private fun spread(shot: PixelMap, rect: Rect): Float {
        val colours = pixels(shot, listOf(rect))
        val m = mean(colours)
        return colours.maxOf { distance(it, m) }
    }

    /** Distance of two mean colours in 0..255 units per channel (Euclidean). */
    private fun distance(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in 0..2) s += (a[i] - b[i]) * (a[i] - b[i])
        return sqrt(s) * 255f
    }

    private fun show(c: FloatArray): String = c.joinToString { "%.3f".format(it) }

    @Test
    fun aControlChangeKeepsTheOldFillInViewUntilTheNewTilesAreBaked() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        var board by mutableStateOf(russian)
        val hold = CountDownLatch(1)
        val holding = AtomicBoolean(false)
        val held = CopyOnWriteArrayList<TileKey>()
        OverlayTilesGate.onBake = { key ->
            if (holding.get()) {
                held += key
                hold.await(20, TimeUnit.SECONDS)
            }
        }
        try {
            setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles) }
            // The first set is requested in an effect: run the effects first, so the wait below sees its pending tiles.
            waitForIdle()
            waitDrawn()
            val beforeShot = capture()

            holding.set(true)
            runOnIdle { board = german }
            waitUntil(timeoutMillis = 20_000) { held.isNotEmpty() }
            // Frames drawn while the new tiles are held.
            val duringShots = (1..3).map { waitForIdle(); capture() }

            holding.set(false)
            hold.countDown()
            waitDrawn()
            val afterShot = capture()
            val patches = flatPatches(vp, "pru", listOf(beforeShot) + duringShots + afterShot)
            assertTrue(patches.size >= 3, "Prussia has ${patches.size} flat patches on the screen")
            val before = meanColour(beforeShot, patches)
            val during = duringShots.map { meanColour(it, patches) }
            val after = meanColour(afterShot, patches)

            val step = distance(after, before)
            val report = during.joinToString { "%.1f".format(distance(it, before)) }
            println("FILL-SWAP pru: before ${show(before)}, after ${show(after)}, step ${"%.1f".format(step)} of 255; during the hold: $report")
            assertTrue(step > 15f, "the German fill does not show after the swap: step $step")
            for ((i, frame) in during.withIndex()) {
                val d = distance(frame, before)
                assertTrue(d < step / 3f, "frame $i during the hold lost the Russian fill: $d of a $step step")
            }
        } finally {
            hold.countDown()
            OverlayTilesGate.onBake = null
        }
    }

    @Test
    fun aMapOpenedDuringATurnShowsTheBoardOnScreenUntilTheTurnEnds() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        var open by mutableStateOf(true)
        var board by mutableStateOf(russian)
        var turnEnd by mutableStateOf<StateDto?>(null)
        setContent { if (open) MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles, animAfter = turnEnd) }
        waitForIdle()
        waitDrawn()
        val patches = flatPatches(vp, "pru", onRoot().captureToImage().toPixelMap())
        assertTrue(patches.size >= 3, "Prussia has ${patches.size} flat patches on the screen")
        val before = meanColour(patches)

        // The map is closed, then opened again while a turn plays that ends on the German board.
        runOnIdle {
            turnEnd = german
            open = false
        }
        waitForIdle()
        runOnIdle { open = true }
        // The board on screen bakes first. Wait until its fill is drawn: the turn's end board must not show.
        runCatching { waitUntil(timeoutMillis = 20_000) { distance(meanColour(patches), before) < 3f } }
        val during = (1..3).map { waitForIdle(); meanColour(patches) }
        for (frame in during) {
            assertTrue(distance(frame, before) < 3f, "the map opened during a turn shows ${show(frame)}, not the board on screen ${show(before)}")
        }

        runOnIdle {
            turnEnd = null
            board = german
        }
        waitDrawn()
        val after = meanColour(patches)
        assertTrue(distance(after, before) > 15f, "the German fill does not show when the turn ends: ${show(after)}")
    }

    @Test
    fun aTurnsEndBoardBakesWhileTheTurnPlaysAndShowsWhenItEnds() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        var board by mutableStateOf(russian)
        var turnEnd by mutableStateOf<StateDto?>(null)
        val hold = CountDownLatch(1)
        val holding = AtomicBoolean(false)
        val held = CopyOnWriteArrayList<TileKey>()
        OverlayTilesGate.onBake = { key ->
            if (holding.get()) {
                held += key
                hold.await(20, TimeUnit.SECONDS)
            }
        }
        try {
            setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles, animAfter = turnEnd) }
            waitForIdle()
            waitDrawn()
            val patches = flatPatches(vp, "pru", onRoot().captureToImage().toPixelMap())
            assertTrue(patches.size >= 3, "Prussia has ${patches.size} flat patches on the screen")
            val before = meanColour(patches)

            // The turn starts: its end board (German) bakes while the board on screen (Russian) stays.
            holding.set(true)
            runOnIdle { turnEnd = german }
            waitUntil(timeoutMillis = 20_000) { held.isNotEmpty() }
            val during = (1..3).map { waitForIdle(); meanColour(patches) }

            holding.set(false)
            hold.countDown()
            waitForIdle()
            // The end board may still be baking here; the fill on screen must stay Russian until the turn ends.
            val playing = (1..3).map { waitForIdle(); meanColour(patches) }

            // The turn ends: the German board shows.
            runOnIdle {
                turnEnd = null
                board = german
            }
            waitDrawn()
            val after = meanColour(patches)

            val step = distance(after, before)
            assertTrue(step > 15f, "the German fill does not show when the turn ends: step $step")
            for (frame in during + playing) {
                assertTrue(distance(frame, before) < step / 3f, "a frame of the turn lost the Russian fill: ${distance(frame, before)} of a $step step")
            }
        } finally {
            hold.countDown()
            OverlayTilesGate.onBake = null
        }
    }

    /** VAL-FILL-004: after a size change the fill is drawn where it now lies, and a colour change still shows on it. */
    @Test
    fun aSizeChangeDrawsTheFillInItsNewPlace() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        var board by mutableStateOf(russianNoGermany)
        var scale by mutableStateOf(1f)
        setContent { MapView(model, board, Modifier.fillMaxSize(scale), viewport = vp, tileLoader = blankTiles) }
        waitForIdle()
        waitDrawn()
        val fitBefore = vp.fitScale
        val patches = flatPatches(vp, "pru", onRoot().captureToImage().toPixelMap())
        assertTrue(patches.size >= 3, "Prussia has ${patches.size} flat patches on the screen")
        val before = meanColour(patches)

        runOnIdle { scale = 0.7f }
        waitForIdle()
        waitDrawn()
        assertTrue(vp.fitScale < fitBefore * 0.9f, "the map did not get smaller: fit ${vp.fitScale} from $fitBefore")
        // Wait until the Russian fill is actually drawn at the new size, not only until pending
        // reads 0: a new-size overlay set can show pending == 0 for two frames before its tiles
        // are on screen, and reading the colour in that window sees bare paper (a false FAIL).
        var small = flatPatches(vp, "pru", onRoot().captureToImage().toPixelMap())
        waitUntil(timeoutMillis = 20_000) {
            small = flatPatches(vp, "pru", onRoot().captureToImage().toPixelMap())
            small.size >= 3 && distance(meanColour(small), before) < 3f
        }
        assertTrue(small.size >= 3, "Prussia has ${small.size} flat patches at the new size")
        val after = meanColour(small)
        assertTrue(distance(after, before) < 3f, "the Russian fill is not drawn at the new size: ${show(after)} vs ${show(before)}")

        // The Austrian board at the new size: its colour change must show on the same patches.
        runOnIdle { board = austrian }
        waitForIdle()
        waitDrawn()
        val changed = meanColour(small)
        val step = distance(changed, after)
        assertTrue(step > 15f, "the Austrian fill does not show at the new size: step $step")
        assertTrue(
            distance(after, before) < step / 3f,
            "Prussia shows ${show(after)} at the new size, not the Russian fill ${show(before)} (Austrian ${show(changed)})",
        )
    }
}
