package io.github.ray.greatpowers

import org.junit.Test
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AmbientPlaylistTest {
    @Test
    fun everyGameplayTrackPlaysOncePerCycleWithoutAdjacentDuplicates() {
        val count = AmbientPlaylist.GAMEPLAY_TRACK_COUNT
        assertEquals(4, count)
        for (seed in 0 until 24) {
            val playlist = AmbientPlaylist(count, Random(seed))
            val played = mutableListOf<Int>()
            played += checkNotNull(playlist.start())
            repeat(count * 8 - 1) {
                checkNotNull(playlist.reserveNext())
                val next = checkNotNull(playlist.advance())
                assertEquals(next, playlist.current)
                played += next
            }
            assertEquals(count * 8, played.size)
            for (cycle in 0 until 8) {
                val chunk = played.subList(cycle * count, (cycle + 1) * count)
                assertEquals((0 until count).toSet(), chunk.toSet(), "cycle $cycle seed $seed")
            }
            for (i in 1 until played.size) {
                assertNotEquals(played[i - 1], played[i], "adjacent duplicate at $i seed $seed")
            }
        }
    }

    @Test
    fun reservedSuccessorIsStableUntilAdvanced() {
        val playlist = AmbientPlaylist(5, Random(7))
        val first = checkNotNull(playlist.start())
        val reserved = checkNotNull(playlist.reserveNext())
        assertNotEquals(first, reserved)
        assertEquals(reserved, playlist.reserveNext())
        assertEquals(reserved, playlist.upcoming)
        assertEquals(reserved, playlist.advance())
        assertEquals(reserved, playlist.current)
        assertNull(playlist.upcoming)
    }

    @Test
    fun failedTrackIsSkippedAndLateReservationCleared() {
        val playlist = AmbientPlaylist(4, Random(3))
        val first = checkNotNull(playlist.start())
        val reserved = checkNotNull(playlist.reserveNext())
        playlist.markFailed(reserved)
        assertNull(playlist.upcoming)
        val replacement = checkNotNull(playlist.reserveNext())
        assertTrue(replacement !in setOf(first, reserved))
        assertEquals(replacement, playlist.advance())
    }

    @Test
    fun allTracksFailedLeavesNothingToPlay() {
        val playlist = AmbientPlaylist(3, Random(1))
        val first = checkNotNull(playlist.start())
        var current: Int? = first
        while (current != null) {
            playlist.markFailed(current)
            current = playlist.advance()
        }
        assertNull(playlist.current)
        assertNull(playlist.reserveNext())
    }
}
