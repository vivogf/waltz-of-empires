package io.github.ray.greatpowers

import kotlin.random.Random

/**
 * Shuffles gameplay ambience in cycles of [count]: every track plays once before any repeats,
 * and the first track of a cycle differs from the last track of the previous cycle.
 */
internal class AmbientPlaylist(
    private val count: Int = GAMEPLAY_TRACK_COUNT,
    private val random: Random = Random.Default,
) {
    private val remaining = mutableListOf<Int>()
    private val failed = mutableSetOf<Int>()
    private var currentIndex: Int? = null
    private var upcomingIndex: Int? = null

    val current: Int? get() = currentIndex
    val upcoming: Int? get() = upcomingIndex

    /** Starts a new cycle and returns its first track (null when no track can be played). */
    fun start(): Int? {
        remaining.clear()
        upcomingIndex = null
        currentIndex = null
        val first = draw(avoid = null)
        currentIndex = first
        return first
    }

    /** Reserves the next track without consuming it; repeated calls return the same track. */
    fun reserveNext(): Int? {
        upcomingIndex?.let { return it }
        val next = draw(avoid = currentIndex)
        upcomingIndex = next
        return next
    }

    /** Moves to the reserved successor or draws one, and returns it. */
    fun advance(): Int? {
        val next = upcomingIndex.also { upcomingIndex = null } ?: draw(avoid = currentIndex)
        currentIndex = next
        return next
    }

    /** Skips a track that could not be loaded for the rest of this session. */
    fun markFailed(index: Int) {
        failed += index
        remaining.remove(index)
        if (upcomingIndex == index) upcomingIndex = null
    }

    /** Clears failure history only when every track failed, allowing one fresh cycle. */
    fun resetFailedIfExhausted(): Boolean {
        if (failed.size < count) return false
        failed.clear()
        remaining.clear()
        currentIndex = null
        upcomingIndex = null
        return true
    }

    private fun draw(avoid: Int?): Int? {
        if (remaining.isEmpty()) refill()
        if (remaining.isEmpty()) return null
        var pick = remaining.removeAt(remaining.lastIndex)
        if (pick == avoid && remaining.isNotEmpty()) {
            val last = remaining.lastIndex
            val alternative = remaining[last]
            remaining[last] = pick
            pick = alternative
        }
        return pick
    }

    private fun refill() {
        val order = (0 until count).filterTo(mutableListOf()) { it !in failed }
        order.shuffle(random)
        remaining.addAll(order)
    }

    companion object {
        const val GAMEPLAY_TRACK_COUNT = 4
    }
}
