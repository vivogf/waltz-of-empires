package io.github.ray.greatpowers.shared.map

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** How long the next load may wait; a load itself takes about a second. */
private const val NEXT_LOAD_LIMIT_MS = 20_000L

/**
 * [MapAssets.load] guards its cache with one lock. A screen that loads a map and then closes for
 * good (a UI test that ends mid-load) never runs its coroutine again; the lock must not wait for
 * it, or every later load waits forever (the full test run hung on MapPickerTest on 2026-12-14).
 */
class MapAssetsLockTest {
    /** A screen that closed: nothing it was given to run ever runs. */
    private object Closed : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) = Unit
    }

    @Test
    fun aLoadWhoseCallerNeverRunsAgainDoesNotBlockTheNextLoad() {
        // Runs here up to its first suspension inside load, then is left behind for good.
        CoroutineScope(Closed).launch(start = CoroutineStart.UNDISPATCHED) { MapAssets.load("wwii") }
        val next = runBlocking { withTimeoutOrNull(NEXT_LOAD_LIMIT_MS) { MapAssets.load("classical") } }
        assertNotNull(next, "the next load waited $NEXT_LOAD_LIMIT_MS ms for a lock that no one will release")
        assertEquals("classical", next.mapId)
    }
}
