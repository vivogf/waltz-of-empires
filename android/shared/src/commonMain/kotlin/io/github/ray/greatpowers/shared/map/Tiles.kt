package io.github.ray.greatpowers.shared.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlin.math.floor

/** One tile of style [style] (`A` or `B`) at pyramid level [level], column [x], row [y]. */
data class TileKey(val style: String, val level: Int, val x: Int, val y: Int)

/** The tiles of one level that cover a visible map rectangle (inclusive column/row ranges). */
data class TileWindow(val style: String, val level: Int, val x0: Int, val y0: Int, val x1: Int, val y1: Int) {
    fun keys(): List<TileKey> = buildList {
        for (y in y0..y1) for (x in x0..x1) add(TileKey(style, level, x, y))
    }
}

object TilePlanner {
    /** Below this ratio of tile pixels to screen pixels a sharper level is used. */
    private const val MIN_SAMPLING = 0.8f

    /**
     * The coarsest level whose resolution is enough for [screenPxPerMapPx] screen pixels per
     * map pixel, or the finest level when none is.
     */
    fun levelFor(set: TileSetJson, screenPxPerMapPx: Float): Int {
        val i = set.levels.indexOfFirst { it.scale >= screenPxPerMapPx * MIN_SAMPLING }
        return if (i < 0) set.levels.lastIndex else i
    }

    /** Map pixels covered by one tile of [level]. */
    fun tileSpan(set: TileSetJson, level: Int): Float = set.tileSize / set.levels[level].scale

    fun window(style: String, set: TileSetJson, level: Int, visible: Rect): TileWindow {
        val lv = set.levels[level]
        val span = tileSpan(set, level)
        fun col(v: Float) = floor(v / span).toInt().coerceIn(0, lv.cols - 1)
        fun row(v: Float) = floor(v / span).toInt().coerceIn(0, lv.rows - 1)
        return TileWindow(style, level, col(visible.left), row(visible.top), col(visible.right), row(visible.bottom))
    }

    /** All tiles of level 0: always loaded, drawn under the sharper level as a fallback. */
    fun baseKeys(style: String, set: TileSetJson): List<TileKey> =
        TileWindow(style, 0, 0, 0, set.levels[0].cols - 1, set.levels[0].rows - 1).keys()

    fun tilePath(mapId: String, key: TileKey): String =
        "files/maps/$mapId/tiles/${key.style}/${key.level}/${key.x}_${key.y}.webp"
}

/**
 * Frees the pixel memory of a tile bitmap that no frame draws any more. The platform sets
 * [release]; Android recycles the bitmap after the next frames, so evicted tiles do not wait for
 * the GC (which let GL memory double during one pan session). The default keeps GC-only release.
 */
object ImageRelease {
    var release: (ImageBitmap) -> Unit = {}
}

/**
 * Prepares a freshly baked tile for drawing, on the bake thread. Android turns it into a
 * hardware bitmap there: otherwise the render thread uploads every new tile while the main
 * thread waits in the frame sync, and a turn bakes a whole screen of overlay tiles at once.
 * The default keeps the bitmap as it is.
 */
object ImageUpload {
    var upload: (ImageBitmap) -> ImageBitmap = { it }
}

/**
 * Decoded tiles with a least-recently-used budget in bytes. Bookkeeping runs on the caller's
 * (main) thread; [loader] runs on [decodeDispatcher], never on the main thread. Every tile that
 * leaves the cache (eviction, [clear]) goes to [release] once it is gone from [tiles].
 */
class TileCache(
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val decodeDispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(2),
    private val release: (ImageBitmap) -> Unit = { ImageRelease.release(it) },
    private val loader: suspend (TileKey) -> ImageBitmap,
) {
    /** Loaded tiles; draw code reads this map, so a new tile triggers a redraw. */
    val tiles = mutableStateMapOf<TileKey, ImageBitmap>()

    /** Tiles of the last request that are not loaded yet. */
    var pending by mutableIntStateOf(0)
        private set

    private val lru = LinkedHashMap<TileKey, Long>()
    private var bytes = 0L

    /** Requests started so far. The newest one owns [pending]. */
    private var requests = 0

    val sizeBytes: Long get() = bytes

    private var cleared = false

    /** Releases every tile; tiles decoded later (a request still running) are released at once. */
    fun clear() {
        cleared = true
        val images = tiles.values.toList()
        tiles.clear()
        lru.clear()
        bytes = 0
        images.forEach(release)
    }

    /**
     * Makes sure [wanted] tiles are loaded (in order), marks them as recently used, then evicts
     * least recently used tiles that are neither wanted nor [pinned] while over budget.
     */
    suspend fun request(wanted: List<TileKey>, pinned: Set<TileKey> = emptySet()) {
        wanted.forEach { touch(it) }
        val missing = wanted.filter { it !in tiles }.distinct()
        val mine = ++requests
        pending = missing.size
        try {
            coroutineScope {
                missing.map { key ->
                    async {
                        val image = decode(key)
                        if (image != null) put(key, image)
                        pending = (pending - 1).coerceAtLeast(0)
                    }
                }.awaitAll()
            }
        } finally {
            // A cancelled request leaves nothing loading. An older request that ends after a newer one
            // started must not clear the newer one's count.
            if (mine == requests) pending = 0
        }
        evict(wanted.toSet() + pinned)
    }

    /**
     * Decodes [key] on [decodeDispatcher]. A tile decoded for a request cancelled meanwhile is
     * released here, as nothing else holds it.
     */
    private suspend fun decode(key: TileKey): ImageBitmap? {
        var made: ImageBitmap? = null
        try {
            return withContext(decodeDispatcher) { loader(key).also { made = it } }
        } catch (e: CancellationException) {
            made?.let(release)
            throw e
        } catch (_: Exception) {
            return null
        }
    }

    private fun touch(key: TileKey) {
        val size = lru.remove(key) ?: return
        lru[key] = size
    }

    private fun put(key: TileKey, image: ImageBitmap) {
        if (cleared) {
            release(image)
            return
        }
        val size = image.width.toLong() * image.height * 4
        lru.remove(key)?.let { bytes -= it }
        lru[key] = size
        bytes += size
        tiles[key] = image
    }

    private fun evict(keep: Set<TileKey>) {
        if (bytes <= maxBytes) return
        val it = lru.entries.iterator()
        while (bytes > maxBytes && it.hasNext()) {
            val (key, size) = it.next()
            if (key in keep) continue
            it.remove()
            bytes -= size
            tiles.remove(key)?.let(release)
        }
    }

    companion object {
        /** ARGB 512² tiles are 1 MiB each; 48 MiB holds the visible set of both styles at 4×. */
        const val DEFAULT_MAX_BYTES = 48L shl 20
    }
}
