package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The swap of overlay tile sets ([OverlayTileSwap], VAL-FILL-002/003). Each board's tiles load
 * from a fake loader: the base tiles at once, the detail tile of the view only when [testSet]'s
 * gate opens, so a test can hold a new set half-baked. A test that moves the view while another
 * set still follows it cancels that other set first, as MapView does.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OverlayTileSwapTest {
    /** A detail tile of the view: not a base tile, so it waits for the gate. */
    private val detail = TileKey(OverlayTiles.STYLE, 2000, 0, 0)

    private val baseCount = OverlayTiles.baseKeys(769, 720).size

    private fun testSet(
        released: MutableList<ImageBitmap>,
        contentW: Int = 769,
        contentH: Int = 720,
        fit: Float = 1f,
        gate: CompletableDeferred<Unit>? = null,
    ): OverlayTileSet {
        val cache = TileCache(decodeDispatcher = Dispatchers.Unconfined, release = { released += it }) { key ->
            // Not cancellable: a bake already running when its request is cancelled.
            if (gate != null && key.level != OverlayTiles.BASE_LEVEL) withContext(NonCancellable) { gate.await() }
            ImageBitmap(512, 512)
        }
        return OverlayTileSet(cache, contentW, contentH, fit)
    }

    @Test
    fun aNewSetOfTheSameSizeShowsOnlyOnceItsBaseAndViewTilesAreBaked() = runTest {
        val released = mutableListOf<ImageBitmap>()
        val state = OverlayTileSwap()
        val view = MutableStateFlow(listOf(detail))
        val first = testSet(released)
        backgroundScope.launch { state.follow(first, view) {} }
        runCurrent()
        assertSame(first, state.shown)

        val gate = CompletableDeferred<Unit>()
        val second = testSet(released, gate = gate)
        backgroundScope.launch { state.follow(second, view) {} }
        runCurrent()
        // The base tiles of the new set are in, its view tile is not: the old set stays on screen.
        assertSame(first, state.shown)
        assertEquals(baseCount, second.cache.tiles.size)
        assertTrue(state.pending > 0, "no pending tiles while the new set bakes")
        assertTrue(released.isEmpty(), "the old set is released before the swap")

        gate.complete(Unit)
        runCurrent()
        assertSame(second, state.shown)
        assertEquals(0, state.pending)
    }

    @Test
    fun theOldSetIsClearedAtTheSecondFrameAfterTheSwap() = runTest {
        val released = mutableListOf<ImageBitmap>()
        val state = OverlayTileSwap()
        val view = MutableStateFlow(listOf(detail))
        val first = testSet(released)
        backgroundScope.launch { state.follow(first, view) {} }
        runCurrent()
        val firstImages = first.cache.tiles.values.toList()
        val firstCount = first.cache.tiles.size

        val second = testSet(released)
        val seen = mutableListOf<Int>()
        backgroundScope.launch { state.follow(second, view) { seen += first.cache.tiles.size } }
        runCurrent()
        // Two frames pass with the old tiles still cached; they are all released after the second.
        assertEquals(listOf(firstCount, firstCount), seen, "the old set was not kept for two frames")
        assertTrue(first.cache.tiles.isEmpty(), "the old set is not cleared")
        assertEquals(firstImages.toSet(), released.toSet(), "the old set's images are not all released")
        // The new set draws none of the released images.
        assertTrue(second.cache.tiles.values.none { tile -> released.any { it === tile } })
        assertSame(second, state.shown)
    }

    @Test
    fun aSetReplacedBeforeItIsShownIsReleasedWithItsLateTiles() = runTest {
        val released = mutableListOf<ImageBitmap>()
        val state = OverlayTileSwap()
        val view = MutableStateFlow(listOf(detail))
        val first = testSet(released)
        backgroundScope.launch { state.follow(first, view) {} }
        runCurrent()

        val gate = CompletableDeferred<Unit>()
        val waiting = testSet(released, gate = gate)
        val job = backgroundScope.launch { state.follow(waiting, view) {} }
        runCurrent()
        val baked = waiting.cache.tiles.values.toList()
        assertEquals(baseCount, baked.size)

        // MapView cancels the follow and drops the set when a newer board arrives.
        job.cancel()
        state.dropped(waiting)
        assertEquals(0, state.pending, "a dropped set still counts as pending")
        assertEquals(baked.toSet(), released.toSet(), "the baked tiles of the replaced set are not released")
        assertTrue(waiting.cache.tiles.isEmpty())

        // Its view tile was still decoding: it is released as it arrives, not kept.
        gate.complete(Unit)
        runCurrent()
        assertTrue(waiting.cache.tiles.isEmpty(), "a late tile of the replaced set is kept")
        assertEquals(baked.size + 1, released.size, "the late tile is not released")
        assertSame(first, state.shown)
    }

    @Test
    fun aSetForANewSizeShowsAtOnceAndTheOldSetIsCleared() = runTest {
        val released = mutableListOf<ImageBitmap>()
        val state = OverlayTileSwap()
        val view = MutableStateFlow(listOf(detail))
        val first = testSet(released)
        backgroundScope.launch { state.follow(first, view) {} }
        runCurrent()
        val firstImages = first.cache.tiles.values.toList()

        val gate = CompletableDeferred<Unit>()
        val resized = testSet(released, contentW = 640, contentH = 600, gate = gate)
        backgroundScope.launch { state.follow(resized, view) {} }
        runCurrent()
        // A new size puts the tiles elsewhere: the set shows at once, while its tiles still bake.
        assertSame(resized, state.shown, "a set for a new size waits for its tiles")
        assertTrue(first.cache.tiles.isEmpty(), "the old set of another size is kept")
        assertEquals(firstImages.toSet(), released.toSet())
        assertTrue(state.pending > 0)

        gate.complete(Unit)
        runCurrent()
        assertEquals(0, state.pending)
    }

    @Test
    fun aSetBakedWhileATurnPlaysIsShownTheMomentThePlaybackEnds() = runTest {
        val released = mutableListOf<ImageBitmap>()
        val state = OverlayTileSwap()
        val view = MutableStateFlow(listOf(detail))
        val first = testSet(released)
        backgroundScope.launch { state.follow(first, view) {} }
        runCurrent()

        // The turn starts: the board it ends on bakes, and the board on screen stays until the turn ends.
        val playing = MutableStateFlow(true)
        val second = testSet(released)
        backgroundScope.launch { state.follow(second, view, playing) {} }
        runCurrent()
        assertSame(first, state.shown, "the new board replaced the old one during the animation")
        assertEquals(second.base.size + 1, second.cache.tiles.size, "the new board did not bake during the animation")
        assertTrue(first.cache.tiles.isNotEmpty(), "the old board was cleared during the animation")

        // The turn ends: the baked board shows at once, and the old one is cleared after the swap.
        playing.value = false
        runCurrent()
        assertSame(second, state.shown)
        assertTrue(first.cache.tiles.isEmpty(), "the old board is not cleared after the swap")
        assertEquals(0, state.pending)
    }

    @Test
    fun aFirstSetShowsTheBoardBeforeTheTurnWhileATurnPlays() = runTest {
        val released = mutableListOf<ImageBitmap>()
        val state = OverlayTileSwap()
        val view = MutableStateFlow(listOf(detail))
        val board = testSet(released)
        val gate = CompletableDeferred<Unit>()
        val after = testSet(released, gate = gate)
        val playing = MutableStateFlow(true)
        backgroundScope.launch { state.follow(after, view, playing, board) {} }
        runCurrent()
        // Nothing is on screen yet: the board before the turn shows at once; the board the turn ends on only bakes.
        assertSame(board, state.shown, "the first set is not the board on screen")
        assertEquals(baseCount, after.cache.tiles.size, "the board the turn ends on did not bake")

        gate.complete(Unit)
        runCurrent()
        assertSame(board, state.shown, "the board the turn ends on was shown before the turn ended")
        playing.value = false
        runCurrent()
        assertSame(after, state.shown)
        assertTrue(board.cache.tiles.isEmpty(), "the board before the turn is not cleared after the swap")
    }

    @Test
    fun aTurnShowsNoEndBoardWhileTheBoardOnScreenIsNotReady() = runTest {
        val released = mutableListOf<ImageBitmap>()
        val state = OverlayTileSwap()
        val view = MutableStateFlow(listOf(detail))
        val after = testSet(released)
        val playing = MutableStateFlow(true)
        backgroundScope.launch { state.follow(after, view, playing, null) {} }
        runCurrent()
        assertNull(state.shown, "the board that ends the turn was shown while the board on screen was not ready")

        playing.value = false
        runCurrent()
        assertSame(after, state.shown)
    }

    @Test
    fun aSizeChangeDuringATurnShowsTheBoardBeforeItAndHoldsTheEndBoard() = runTest {
        val released = mutableListOf<ImageBitmap>()
        val state = OverlayTileSwap()
        val view = MutableStateFlow(listOf(detail))
        val first = testSet(released)
        val firstJob = backgroundScope.launch { state.follow(first, view) {} }
        runCurrent()
        firstJob.cancel()
        val firstImages = first.cache.tiles.values.toList()

        // The map gets a new size while a turn plays: the board before the turn shows at once, at the new size.
        val playing = MutableStateFlow(true)
        val board = testSet(released, contentW = 640, contentH = 600)
        val gate = CompletableDeferred<Unit>()
        val after = testSet(released, contentW = 640, contentH = 600, gate = gate)
        backgroundScope.launch { state.follow(after, view, playing, board) {} }
        runCurrent()
        assertSame(board, state.shown, "the board before the turn did not show at once at the new size")
        assertTrue(first.cache.tiles.isEmpty(), "the old set of another size is kept")
        assertEquals(firstImages.toSet(), released.toSet(), "the old set's images are not released")

        // The board the turn ends on bakes meanwhile, and is not shown before the turn ends.
        gate.complete(Unit)
        runCurrent()
        assertSame(board, state.shown, "the board the turn ends on was shown during the turn")
        playing.value = false
        runCurrent()
        assertSame(after, state.shown)
        assertEquals(0, state.pending)
    }

    @Test
    fun aSetReplacedWhileATurnPlaysIsReleasedWithItsTiles() = runTest {
        val released = mutableListOf<ImageBitmap>()
        val state = OverlayTileSwap()
        val view = MutableStateFlow(listOf(detail))
        val first = testSet(released)
        backgroundScope.launch { state.follow(first, view) {} }
        runCurrent()

        val gate = CompletableDeferred<Unit>()
        val held = testSet(released, gate = gate)
        val job = backgroundScope.launch { state.follow(held, view, MutableStateFlow(true)) {} }
        runCurrent()
        val baked = held.cache.tiles.values.toList()
        assertEquals(baseCount, baked.size)

        // The turn ends on a newer board: MapView cancels the follow and drops the held set.
        job.cancel()
        state.dropped(held)
        assertSame(first, state.shown, "the held set was shown")
        assertEquals(baked.toSet(), released.toSet(), "the baked tiles of the held set are not released")
        assertTrue(held.cache.tiles.isEmpty())

        gate.complete(Unit)
        runCurrent()
        assertTrue(held.cache.tiles.isEmpty(), "a late tile of the held set is kept")
    }

    @Test
    fun aHeldSetKeepsTheShownSetsTilesForANewView() = runTest {
        val released = mutableListOf<ImageBitmap>()
        val state = OverlayTileSwap()
        val view = MutableStateFlow(listOf(detail))
        val first = testSet(released)
        val firstJob = backgroundScope.launch { state.follow(first, view) {} }
        runCurrent()
        // MapView stops following the shown set once the set of the turn's end is followed.
        firstJob.cancel()

        // The turn plays while the view moves to another detail tile: the shown board must have that tile too.
        val second = testSet(released)
        backgroundScope.launch { state.follow(second, view, MutableStateFlow(true)) {} }
        runCurrent()
        val panned = TileKey(OverlayTiles.STYLE, 2001, 0, 0)
        view.value = listOf(panned)
        runCurrent()
        assertSame(first, state.shown)
        assertTrue(first.cache.tiles.containsKey(panned), "the shown board did not bake the new view during the turn")
    }

    @Test
    fun aViewChangeDuringTheTwoFramesDoesNotClearTheOldSetEarly() = runTest {
        val released = mutableListOf<ImageBitmap>()
        val state = OverlayTileSwap()
        val view = MutableStateFlow(listOf(detail))
        val first = testSet(released)
        val firstJob = backgroundScope.launch { state.follow(first, view) {} }
        runCurrent()
        firstJob.cancel()

        val frames = CompletableDeferred<Unit>()
        val second = testSet(released)
        backgroundScope.launch { state.follow(second, view) { frames.await() } }
        runCurrent()
        assertSame(second, state.shown)
        // The view changes while the two frames wait: the old set must stay until both frames have passed.
        view.value = listOf(TileKey(OverlayTiles.STYLE, 2001, 0, 0))
        runCurrent()
        assertTrue(first.cache.tiles.isNotEmpty(), "the old set was cleared before its two frames")
        frames.complete(Unit)
        runCurrent()
        assertTrue(first.cache.tiles.isEmpty(), "the old set is not cleared after its two frames")
    }

    @Test
    fun aHeldSetCountsOnlyItsBakingTiles() = runTest {
        val released = mutableListOf<ImageBitmap>()
        val state = OverlayTileSwap()
        val view = MutableStateFlow(listOf(detail))
        val first = testSet(released)
        backgroundScope.launch { state.follow(first, view) {} }
        runCurrent()

        // The turn plays and its end board waits on purpose: only the tile that still bakes counts as pending.
        val gate = CompletableDeferred<Unit>()
        val second = testSet(released, gate = gate)
        backgroundScope.launch { state.follow(second, view, MutableStateFlow(true)) {} }
        runCurrent()
        assertSame(first, state.shown)
        assertTrue(state.pending > 0, "the held set's view tile still bakes but nothing counts")

        gate.complete(Unit)
        runCurrent()
        assertEquals(0, state.pending, "a held set that has baked still counts as pending")
    }
}
