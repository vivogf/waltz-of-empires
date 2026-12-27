package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TilesTest {
    private val a = ShippedMap.json.tiles.getValue("A")
    private val b = ShippedMap.json.tiles.getValue("B")

    @Test
    fun levelGrowsWithZoom() {
        // Fit-screen in landscape is fit-height: emulator-5580 1080 px high.
        val fit = MapViewport.fitScale(4096, 3835, 2400f, 1080f)
        assertEquals(0, TilePlanner.levelFor(a, fit * 1f))
        assertEquals(1, TilePlanner.levelFor(a, fit * 2f))
        assertEquals(2, TilePlanner.levelFor(a, fit * 4f))
        // B has no 1.0 level: its finest level is used when zoomed in.
        assertEquals(1, TilePlanner.levelFor(b, fit * 4f))
        // OPPO 720 px high at 4×, also with a top bar and insets taken off: still the full-resolution level.
        assertEquals(2, TilePlanner.levelFor(a, MapViewport.fitScale(4096, 3835, 1612f, 720f) * 4f))
        assertEquals(2, TilePlanner.levelFor(a, MapViewport.fitScale(4096, 3835, 1500f, 600f) * 4f))
    }

    @Test
    fun windowCoversTheVisibleRectOnly() {
        val w = TilePlanner.window("A", a, 2, Rect(600f, 1100f, 1500f, 2000f))
        assertEquals(TileWindow("A", 2, 1, 2, 2, 3), w)
        assertEquals(4, w.keys().size)
        val all = TilePlanner.window("A", a, 2, Rect(-50f, -50f, 99999f, 99999f))
        assertEquals(64, all.keys().size)
    }

    @Test
    fun tilePathMatchesTheExportLayout() {
        assertEquals("files/maps/classical/tiles/A/2/7_3.webp", TilePlanner.tilePath("classical", TileKey("A", 2, 7, 3)))
    }

    @Test
    fun veyrnelUsesItsOwnTilePyramid() {
        val paper = TileKey("B", 0, 2, 1)
        val relief = TileKey("A", 2, 8, 4)
        assertEquals("files/maps/veyrnel/tiles/B/0/2_1.webp", TilePlanner.tilePath("veyrnel", paper))
        assertEquals("files/maps/veyrnel/tiles/A/2/8_4.webp", TilePlanner.tilePath("veyrnel", relief))
    }

    @Test
    fun cacheEvictsLeastRecentlyUsedButKeepsWantedAndPinned() = runTest {
        val loads = mutableListOf<TileKey>()
        // Each 512² tile is 1 MiB; the budget holds 3.
        val cache = TileCache(maxBytes = 3L shl 20, decodeDispatcher = Dispatchers.Unconfined) { key ->
            loads += key
            ImageBitmap(512, 512)
        }
        val pinned = TileKey("A", 0, 0, 0)
        val k = (1..4).map { TileKey("A", 2, it, 0) }
        cache.request(listOf(pinned, k[0], k[1]), setOf(pinned))
        cache.request(listOf(pinned, k[2], k[3]), setOf(pinned))
        assertTrue(pinned in cache.tiles && k[2] in cache.tiles && k[3] in cache.tiles)
        assertFalse(k[0] in cache.tiles || k[1] in cache.tiles)
        assertEquals(0, cache.pending)
        // Cached tiles are not decoded again.
        cache.request(listOf(pinned, k[2], k[3]), setOf(pinned))
        assertEquals(5, loads.size)
    }

    @Test
    fun evictedTilesAreHandedToTheReleaser() = runTest {
        val released = mutableListOf<ImageBitmap>()
        val cache = TileCache(maxBytes = 2L shl 20, decodeDispatcher = Dispatchers.Unconfined, release = { released += it }) {
            ImageBitmap(512, 512)
        }
        val k = (1..3).map { TileKey("A", 2, it, 0) }
        cache.request(listOf(k[0], k[1]))
        val first = cache.tiles.getValue(k[0])
        cache.request(listOf(k[2]))
        // k[0] is the least recently used tile: evicted, gone from the drawn map and released.
        assertFalse(k[0] in cache.tiles)
        assertEquals(listOf(first), released)
    }

    @Test
    fun clearReleasesEveryTileAndLateDecodesAreReleasedAtOnce() = runTest {
        val released = mutableListOf<ImageBitmap>()
        val cache = TileCache(decodeDispatcher = Dispatchers.Unconfined, release = { released += it }) { ImageBitmap(64, 64) }
        val k = (1..3).map { TileKey("B", 0, it, 0) }
        cache.request(k)
        val all = k.map { cache.tiles.getValue(it) }.toSet()
        cache.clear()
        assertTrue(cache.tiles.isEmpty())
        assertEquals(0L, cache.sizeBytes)
        assertEquals(all, released.toSet())
        // A cache that was cleared (its map left the screen) keeps nothing that arrives later.
        cache.request(listOf(TileKey("B", 0, 9, 0)))
        assertTrue(cache.tiles.isEmpty())
        assertEquals(4, released.size)
    }

    /** A decode cancelled while it runs (MapView drops the set): its tile is released when it returns. */
    @Test
    fun aTileDecodedForACancelledRequestIsReleased() = runBlocking {
        val released = CopyOnWriteArrayList<ImageBitmap>()
        val started = CountDownLatch(1)
        val open = CountDownLatch(1)
        val cache = TileCache(decodeDispatcher = Dispatchers.Default, release = { released += it }) { _ ->
            started.countDown()
            // A decode that cannot be stopped midway.
            open.await()
            ImageBitmap(64, 64)
        }
        val job = launch(Dispatchers.Default) { cache.request(listOf(TileKey("B", 0, 0, 0))) }
        assertTrue(started.await(10, TimeUnit.SECONDS))
        job.cancel()
        cache.clear()
        open.countDown()
        job.join()
        assertTrue(cache.tiles.isEmpty())
        assertEquals(1, released.size, "the tile decoded for a cancelled request is not released")
    }

    @Test
    fun aCancelledRequestLeavesNoTilePending() = runTest {
        val gate = CompletableDeferred<Unit>()
        val cache = TileCache(decodeDispatcher = Dispatchers.Unconfined, release = {}) { _ ->
            withContext(NonCancellable) { gate.await() }
            ImageBitmap(1, 1)
        }
        val job = launch { cache.request(listOf(TileKey("B", 0, 0, 0))) }
        runCurrent()
        assertEquals(1, cache.pending)
        job.cancel()
        gate.complete(Unit)
        job.join()
        assertEquals(0, cache.pending, "a cancelled request left a tile pending")
    }

    /** The map cancels a request and starts a newer one on the same cache before the old one has finished. */
    @Test
    fun aCancelledOlderRequestKeepsThePendingOfTheNewerOne() = runTest {
        val older = TileKey("B", 0, 0, 0)
        val newer = TileKey("B", 0, 1, 0)
        val gates = mapOf(older to CompletableDeferred<Unit>(), newer to CompletableDeferred<Unit>())
        val cache = TileCache(decodeDispatcher = Dispatchers.Unconfined, release = {}) { key ->
            withContext(NonCancellable) { gates.getValue(key).await() }
            ImageBitmap(1, 1)
        }
        try {
            val first = launch { cache.request(listOf(older)) }
            runCurrent()
            first.cancel()
            val second = launch(start = CoroutineStart.UNDISPATCHED) { cache.request(listOf(newer)) }
            assertEquals(1, cache.pending)
            // The cancelled request finishes only now, after the newer one has started.
            gates.getValue(older).complete(Unit)
            runCurrent()
            assertEquals(1, cache.pending, "the cancelled request cleared the newer request's pending")
            gates.getValue(newer).complete(Unit)
            second.join()
            assertEquals(0, cache.pending)
        } finally {
            // Nothing may still wait on a gate when the test ends, even when an assertion failed.
            gates.values.forEach { it.complete(Unit) }
        }
    }
}
