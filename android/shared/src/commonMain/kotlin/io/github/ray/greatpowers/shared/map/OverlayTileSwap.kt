package io.github.ray.greatpowers.shared.map

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile

/** Tests see each overlay tile bake here, on its bake thread. */
internal object OverlayTilesGate {
    @Volatile
    var onBake: ((TileKey) -> Unit)? = null
}

/** One board's overlay tiles: their cache, and the content size and fit the tiles were baked for. */
internal class OverlayTileSet(val cache: TileCache, val contentW: Int, val contentH: Int, val fit: Float) {
    /** The zoom-1 tiles of the board: always kept, drawn under any detail tile that is not ready. */
    val base: List<TileKey> = if (contentW > 0 && contentH > 0) OverlayTiles.baseKeys(contentW, contentH) else emptyList()

    /** True when [other] lies where this set does: the same size and fit, only the board differs. */
    fun sameGeometry(other: OverlayTileSet): Boolean = contentW == other.contentW && contentH == other.contentH && fit == other.fit
}

/**
 * The overlay tile sets the layer draws ([shown]) and the set still baking for the newest board or
 * size ([next]). As the border tiles do ([BorderTileState]): a newer set of the same size and fit
 * is shown only once its base tiles and the tiles of the view are baked, so a control change never
 * shows the map without its fills. A set for a new size or fit is shown at once, because the old
 * tiles would lie in the wrong place. The old set is cleared two frames after the swap.
 *
 * While a turn animation plays, the board on screen is the one before the turn. The set of the
 * board the turn ends on bakes but is not shown until the turn ends. A map with no shown set of
 * the same size and fit shows the board before the turn ([follow]'s board) at once. If the board
 * the turn ends on has not baked when the turn ends, the old set stays until it has.
 */
@Stable
internal class OverlayTileSwap {
    var shown by mutableStateOf<OverlayTileSet?>(null)
        private set
    var next by mutableStateOf<OverlayTileSet?>(null)
        private set

    /** The hold state [follow] saw last: a turn holds the newest set on purpose. */
    var turnHeld by mutableStateOf(false)
        private set

    /**
     * Tiles still baking, plus one while a newer set waits to be shown. A set that a turn holds
     * waits on purpose, so it is not counted. A shown set that is not the newest counts its own
     * baking tiles (it bakes the view while a turn holds it).
     */
    val pending: Int get() {
        val waiting = if (next != null && next !== shown && !turnHeld) 1 else 0
        val shownBaking = shown?.takeIf { it !== next }?.cache?.pending ?: 0
        return (next?.cache?.pending ?: 0) + shownBaking + waiting
    }

    /**
     * Follows [set] as the newest board until it is replaced. [view] gives the tiles of the current
     * view each time they change. While [hold] is true, a turn plays: the shown set stays when it
     * has the size and fit of [set]; otherwise [board] (the board before the turn, null while it is
     * not built) is shown. [frame] waits one frame; the old set is cleared after two.
     */
    suspend fun follow(
        set: OverlayTileSet,
        view: Flow<List<TileKey>>,
        hold: Flow<Boolean> = flowOf(false),
        board: OverlayTileSet? = null,
        frame: suspend () -> Unit = { withFrameNanos {} },
    ) {
        next = set
        combine(view, hold) { keys, holding -> keys to holding }.collectLatest { (keys, holding) ->
            turnHeld = holding
            val old = shown
            val show = when {
                !holding -> set
                old != null && old.sameGeometry(set) -> old
                else -> board
            }
            if (show !== old) {
                // A set of the same size and fit waits for its tiles. A set for another size shows at once.
                if (show != null && old != null && old.sameGeometry(show)) show.cache.request(show.base + keys, show.base.toSet())
                shown = show
                // Two frames drawn without the old set: no frame on its way to the screen still uses its pixels.
                // Not cancellable: a view change during the wait must not clear the old set early.
                if (old != null) try {
                    withContext(NonCancellable) {
                        frame()
                        frame()
                    }
                } finally {
                    old.cache.clear()
                }
            }
            // The newest set bakes. The shown set keeps its tiles for the view too while a turn holds it.
            coroutineScope {
                launch { set.cache.request(set.base + keys, set.base.toSet()) }
                if (show != null && show !== set) launch { show.cache.request(show.base + keys, show.base.toSet()) }
            }
        }
    }

    /** [set] was replaced or the map left: a set that was never shown is released now. */
    fun dropped(set: OverlayTileSet) {
        if (set === shown) return
        if (next === set) next = null
        set.cache.clear()
    }

    /** The map left the screen: the shown set is released too. */
    fun dispose() {
        shown?.cache?.clear()
        shown = null
        next = null
    }
}
