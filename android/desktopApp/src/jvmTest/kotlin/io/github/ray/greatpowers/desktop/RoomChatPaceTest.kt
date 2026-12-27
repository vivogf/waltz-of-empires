package io.github.ray.greatpowers.desktop

import io.github.ray.greatpowers.RoomChatPace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class RoomChatPaceTest {
    @Test
    fun pairPollsSoonerAndLargeTablesKeepTheirIntervals() = runTest {
        for ((peers, openDelay, closedDelay) in listOf(
            Triple(1, 1250L, 2200L),
            Triple(2, 1250L, 4300L),
            Triple(6, 1100L, 4300L),
        )) {
            val open = MutableStateFlow(true)
            val pace = RoomChatPace(peers, open)
            val start = currentTime
            pace.afterPoll(rateLimited = false)
            assertEquals(openDelay, currentTime - start)

            open.value = false
            pace.afterPoll(rateLimited = false)
            assertEquals(closedDelay, currentTime - start - openDelay)
        }
    }

    @Test
    fun openingShortensTheClosedWaitWithoutBypassingTheFastInterval() = runTest {
        val open = MutableStateFlow(false)
        val pace = RoomChatPace(1, open, testScheduler.timeSource)
        val waiting = launch { pace.afterPoll(rateLimited = false) }

        for (i in 1..5) {
            advanceTimeBy(200)
            open.value = !open.value
            runCurrent()
            assertFalse(waiting.isCompleted)
        }
        advanceTimeBy(250)
        runCurrent()
        assertTrue(waiting.isCompleted)
        assertEquals(1250L, currentTime)

        open.value = false
        val next = launch { pace.afterPoll(rateLimited = false) }
        advanceTimeBy(1500)
        assertFalse(next.isCompleted)
        open.value = true
        runCurrent()
        assertTrue(next.isCompleted)
    }

    @Test
    fun rateLimitBackoffPersistsAcrossDialogTogglesAndResetsAfterSuccess() = runTest {
        val open = MutableStateFlow(false)
        val pace = RoomChatPace(1, open, testScheduler.timeSource)
        val limited = launch { pace.afterPoll(rateLimited = true, warmingUp = true) }

        advanceTimeBy(2000)
        open.value = true
        runCurrent()
        assertFalse(limited.isCompleted)
        advanceTimeBy(7999)
        open.value = false
        runCurrent()
        assertFalse(limited.isCompleted)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(limited.isCompleted)

        for (backoff in listOf(20_000L, 30_000L, 30_000L)) {
            val start = currentTime
            pace.afterPoll(rateLimited = true)
            assertEquals(backoff, currentTime - start)
        }

        pace.afterPoll(rateLimited = false, warmingUp = true)
        val start = currentTime
        pace.afterPoll(rateLimited = true)
        assertEquals(10_000L, currentTime - start)
    }

    @Test
    fun cancellingAndRestartingPollingCannotShortenA429Cooldown() = runTest {
        val open = MutableStateFlow(false)
        val pace = RoomChatPace(1, open, testScheduler.timeSource)
        val limited = launch { pace.afterPoll(rateLimited = true) }
        advanceTimeBy(3000)
        limited.cancelAndJoin()

        advanceTimeBy(1000)
        open.value = true
        val restarted = launch { pace.waitForCooldown() }
        advanceTimeBy(5999)
        runCurrent()
        assertFalse(restarted.isCompleted)

        advanceTimeBy(1)
        runCurrent()
        assertTrue(restarted.isCompleted)
        assertEquals(10_000L, currentTime)
    }
}
