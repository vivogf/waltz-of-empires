package io.github.ray.greatpowers.shared.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import io.github.ray.greatpowers.shared.map.MapAssets
import io.github.ray.greatpowers.shared.map.MapJsonCodec
import io.github.ray.greatpowers.shared.map.parseHexColor
import io.github.ray.greatpowers.shared.map.TileKey
import io.github.ray.greatpowers.shared.map.TilePlanner
import io.github.ray.greatpowers.shared.resources.Res
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap

/**
 * Small pictures of the maps for the New game and Saved games sheets, built from the coarsest
 * paper-style tiles (`tiles/B/0`) that mapgen bakes for every map. Each picture is made once per
 * map and kept: at most [WIDTH] px wide, about 0.5 MB each.
 */
object MapThumbnails {
    const val WIDTH = 320

    /** Level 0 has at most 2 × 2 tiles on every map. */
    private const val GRID = 2

    private val mutex = Mutex()
    private val cache = HashMap<String, ImageBitmap>()

    suspend fun get(variant: String): ImageBitmap? {
        val mapId = MapAssets.mapIdFor(variant)
        return mutex.withLock {
            cache[mapId] ?: withContext(Dispatchers.Default) { build(mapId) }?.also { cache[mapId] = it }
        }
    }

    private suspend fun build(mapId: String): ImageBitmap? {
        val tiles = HashMap<Pair<Int, Int>, ImageBitmap>()
        for (x in 0 until GRID) for (y in 0 until GRID) {
            val bytes = try {
                Res.readBytes(TilePlanner.tilePath(mapId, TileKey("B", 0, x, y)))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                continue
            }
            tiles[x to y] = bytes.decodeToImageBitmap()
        }
        val first = tiles[0 to 0] ?: return null
        val tileSize = first.width
        val fullW = (0 until GRID).sumOf { x -> tiles[x to 0]?.width ?: 0 }
        val fullH = (0 until GRID).sumOf { y -> tiles[0 to y]?.height ?: 0 }
        val scale = WIDTH.toFloat() / fullW
        val out = ImageBitmap(WIDTH, (fullH * scale).toInt().coerceAtLeast(1))
        val canvas = Canvas(out)
        val paint = Paint().apply { filterQuality = FilterQuality.Medium }
        tiles.forEach { (pos, image) ->
            val dx = (pos.first * tileSize * scale).toInt()
            val dy = (pos.second * tileSize * scale).toInt()
            val dw = ((pos.first * tileSize + image.width) * scale).toInt() - dx
            val dh = ((pos.second * tileSize + image.height) * scale).toInt() - dy
            canvas.drawImageRect(image, IntOffset.Zero, IntSize(image.width, image.height), IntOffset(dx, dy), IntSize(dw, dh), paint)
        }
        return out
    }
}

/**
 * The map colour of each power per map, read from `map.json` once per map and kept (a few
 * colours each), for the dot strip of the New game map cards.
 */
object MapPowerColours {
    private val mutex = Mutex()
    private val cache = HashMap<String, Map<String, Color>>()

    suspend fun get(variant: String): Map<String, Color> {
        val mapId = MapAssets.mapIdFor(variant)
        return mutex.withLock {
            cache[mapId] ?: withContext(Dispatchers.Default) {
                val text = Res.readBytes(MapAssets.mapJsonPath(mapId)).decodeToString()
                MapJsonCodec.decodePowers(text).powers.mapValues { (_, p) -> parseHexColor(p.color) }
            }.also { cache[mapId] = it }
        }
    }
}

/** The picture of [variant]'s map, cropped to fill [modifier]; a plain paper fill until it is ready. */
@Composable
fun MapThumbnail(variant: String, modifier: Modifier = Modifier) {
    val image by produceState<ImageBitmap?>(null, variant) { value = MapThumbnails.get(variant) }
    Box(modifier.background(Palette.Paper.copy(alpha = 0.25f))) {
        image?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize()) }
    }
}
