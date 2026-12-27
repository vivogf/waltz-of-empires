package io.github.ray.greatpowers

import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

class FriendsPendingTest {
    private val orders = listOf(listOf("pic", "Move", "bel"))

    private fun withDirs(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("friends-pending-test").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun roundTripPreservesSubmission() = withDirs { dir ->
        val pending = FriendsPending(dir, "")
        val submission = Submission(3, orders)
        pending.save("room1", "France", submission)
        assertEquals(submission.step, FriendsPending(dir, "").load("room1", "France", 3)?.step)
        assertEquals(submission.orders, pending.load("room1", "France", 3)?.orders)
        assertEquals(1, dir.listFiles()?.size)
    }

    @Test
    fun noCrossServerRoomSeatOrStepLeaks() = withDirs { dir ->
        val first = FriendsPending(dir, "")
        val otherServer = FriendsPending(dir, "-abc123")
        first.save("room1", "France", Submission(1, orders))
        assertNull(otherServer.load("room1", "France", 1))
        assertNull(first.load("room2", "France", 1))
        assertNull(first.load("room1", "Germany", 1))
        otherServer.save("room1", "France", Submission(1, listOf(listOf("par", "Hold"))))
        assertEquals(orders, first.load("room1", "France", 1)?.orders)
        assertEquals(listOf(listOf("par", "Hold")), otherServer.load("room1", "France", 1)?.orders)
        // Reaching the following phase retires the old order, even on a later stale read.
        assertNull(first.load("room1", "France", 2))
        assertNull(first.load("room1", "France", 1))
    }

    @Test
    fun lateAcknowledgementDoesNotClearNewerOrders() = withDirs { dir ->
        val pending = FriendsPending(dir, "")
        pending.save("room1", "France", Submission(1, orders))
        pending.save("room1", "France", Submission(2, orders))
        pending.clear("room1", "France", 1)
        assertNull(pending.load("room1", "France", 1))
        assertEquals(orders, pending.load("room1", "France", 2)?.orders)
        pending.clear("room1", "France", 1)
        pending.clear("room1", "France", 2)
        assertNull(pending.load("room1", "France", 2))
    }

    @Test
    fun staleRejectionDoesNotClearCorrectedOrdersForSameStep() = withDirs { dir ->
        val pending = FriendsPending(dir, "")
        val corrected = listOf(listOf("pic", "Hold"))
        // Identical orders in flight from a re-created activity; the first 422 removes them.
        pending.save("room1", "France", Submission(1, orders))
        pending.clearRejected("room1", "France", Submission(1, orders))
        assertNull(pending.load("room1", "France", 1))
        // The user corrects the orders for the same turn and submits again from activity B.
        pending.save("room1", "France", Submission(1, corrected))
        // The old activity's 422 arrives afterwards and must leave the corrected orders alone.
        pending.clearRejected("room1", "France", Submission(1, orders))
        assertEquals(corrected, pending.load("room1", "France", 1)?.orders)
        // Rejecting the corrected submission itself still clears it.
        pending.clearRejected("room1", "France", Submission(1, corrected))
        assertNull(pending.load("room1", "France", 1))
    }

    @Test
    fun rejectionClearsOnlyExactStepAndOrders() = withDirs { dir ->
        val pending = FriendsPending(dir, "")
        pending.save("room1", "France", Submission(2, orders))
        pending.clearRejected("room1", "France", Submission(1, orders))
        assertEquals(orders, pending.load("room1", "France", 2)?.orders)
        pending.clearRejected("room1", "France", Submission(2, emptyList()))
        assertEquals(orders, pending.load("room1", "France", 2)?.orders)
        pending.clearRejected("room1", "France", Submission(3, orders))
        assertEquals(orders, pending.load("room1", "France", 2)?.orders)
        pending.clearRejected("room1", "France", Submission(2, orders))
        assertNull(pending.load("room1", "France", 2))
    }

    @Test
    fun saveForStaleStepDoesNotOverwriteNewerStep() = withDirs { dir ->
        val pending = FriendsPending(dir, "")
        pending.save("room1", "France", Submission(2, listOf(listOf("par", "Hold"))))
        assertFailsWith<IOException> { pending.save("room1", "France", Submission(1, orders)) }
        assertNull(pending.load("room1", "France", 1))
        assertEquals(listOf(listOf("par", "Hold")), pending.load("room1", "France", 2)?.orders)
    }

    @Test
    fun onlyTheSameSubmissionCanBeRetried() = withDirs { dir ->
        val pending = FriendsPending(dir, "")
        pending.save("room1", "France", Submission(1, orders))
        pending.save("room1", "France", Submission(1, orders))
        assertFailsWith<IOException> { pending.save("room1", "France", Submission(1, emptyList())) }
        assertEquals(orders, pending.load("room1", "France", 1)?.orders)
    }

    @Test
    fun anEmptySubmissionIsStillAnOrderAndExpiresOnAdvance() = withDirs { dir ->
        val pending = FriendsPending(dir, "")
        pending.save("room1", "Germany", Submission(1, emptyList()))
        assertEquals(emptyList(), pending.load("room1", "Germany", 1)?.orders)
        assertNull(pending.load("room1", "Germany", 2))
        assertNull(pending.load("room1", "Germany", 1))
    }

    @Test
    fun missingAndCorruptLoadAsNull() = withDirs { dir ->
        val pending = FriendsPending(dir, "")
        assertNull(pending.load("room1", "France", 1))
        pending.save("room1", "France", Submission(1, orders))
        dir.listFiles()!!.single().writeText("not json")
        assertNull(pending.load("room1", "France", 1))
    }

    @Test
    fun traversalRoomIdStaysInsideDirectory() = withDirs { dir ->
        val pending = FriendsPending(dir, "")
        pending.save("../../evil", "France", Submission(1, orders))
        assertEquals(orders, pending.load("../../evil", "France", 1)?.orders)
        assertTrue(dir.listFiles()!!.all { it.parentFile == dir })
    }

    @Test
    fun invalidArgumentsAreRejected() = withDirs { dir ->
        val pending = FriendsPending(dir, "")
        assertFailsWith<IllegalArgumentException> { pending.save("", "France", Submission(1, orders)) }
        assertFailsWith<IllegalArgumentException> { pending.save("room1", "", Submission(1, orders)) }
        assertFailsWith<IllegalArgumentException> { pending.save("room1", "France", Submission(-1, orders)) }
        assertFailsWith<IllegalArgumentException> { pending.load("room1", "France", -1) }
        assertFailsWith<IllegalArgumentException> { pending.clear("", "France", 1) }
    }
}
