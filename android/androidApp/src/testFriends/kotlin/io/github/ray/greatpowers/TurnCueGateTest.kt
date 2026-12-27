package io.github.ray.greatpowers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnCueGateTest {
    @Test
    fun friendsCueOnlyOnAConfirmedAdvanceOfTheSameRunningGame() {
        assertFalse(friendsTurnAdvanced(null, 0, "game", 1))
        assertFalse(friendsTurnAdvanced("other", 4, "game", 5))
        assertFalse(friendsTurnAdvanced("game", 0, "game", 1))
        assertFalse(friendsTurnAdvanced("game", 3, "game", 3))
        assertFalse(friendsTurnAdvanced("game", 4, "game", 3))
        assertTrue(friendsTurnAdvanced("game", 1, "game", 2))
        assertTrue(friendsTurnAdvanced("game", 8, "game", 9))
    }

    @Test
    fun reconnectWithAnAdvancedStepDoesNotReplayTheCue() {
        assertFalse(friendsTurnAdvanced("game", 1, "game", 2, reconnected = true))
        assertFalse(friendsTurnAdvanced("game", 8, "game", 9, reconnected = true))
    }

    @Test
    fun staleLowerSnapshotDoesNotResetTheRoomHighWaterMark() {
        var roomId: String? = null
        var roomStep = 0
        val cues = mutableListOf<Int>()
        fun show(id: String, step: Int) {
            if (friendsSnapshotStale(roomId, roomStep, id, step)) return
            val advanced = friendsTurnAdvanced(roomId, roomStep, id, step)
            if (advanced) cues += step
            roomId = id
            roomStep = step
        }

        listOf(2, 3, 2, 3, 4).forEach { show("game", it) }

        assertEquals(listOf(3, 4), cues)
        assertEquals("game", roomId)
        assertEquals(4, roomStep)
    }

    @Test
    fun equalStepsAndFreshRoomsAreAcceptedButNeverRepeatAStaleCue() {
        assertFalse(friendsSnapshotStale("game", 3, "game", 3))
        assertFalse(friendsTurnAdvanced("game", 3, "game", 3))
        assertTrue(friendsSnapshotStale("game", 3, "game", 2))
        assertFalse(friendsSnapshotStale("game", 3, "other", 2))
        assertFalse(friendsSnapshotStale(null, 0, "game", 2))

        var roomId: String? = "game"
        var roomStep = 3
        val cues = mutableListOf<String>()
        fun show(id: String, step: Int, reconnected: Boolean = false) {
            if (friendsSnapshotStale(roomId, roomStep, id, step)) return
            if (friendsTurnAdvanced(roomId, roomStep, id, step, reconnected)) cues += "$id:$step"
            roomId = id
            roomStep = step
        }

        show("game", 3, reconnected = true)
        show("other", 1)
        show("other", 2)
        show("game", 4, reconnected = true)
        show("game", 2)

        assertEquals(listOf("other:2"), cues)
        assertEquals("game", roomId)
        assertEquals(4, roomStep)
    }
}
