package io.github.ray.greatpowers

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which builds offer every map for a new game: debug always, benchmark only with the "allMaps" extra. */
class ReleaseMapsFlagTest {
    @Test
    fun playAndQaAlwaysOfferAllMapsInNonDebuggableBuilds() {
        for (type in listOf("playFriends", "playQa")) {
            assertTrue(allMapsFor(debuggable = false, buildType = type, allMapsExtra = null))
            assertTrue(allMapsFor(debuggable = false, buildType = type, allMapsExtra = "false"))
        }
    }

    @Test
    fun debugOffersEveryMap() {
        assertTrue(allMapsFor(debuggable = true, buildType = "debug", allMapsExtra = null))
    }

    @Test
    fun releaseNeverOffersEveryMap() {
        assertFalse(allMapsFor(debuggable = false, buildType = "release", allMapsExtra = null))
        assertFalse(allMapsFor(debuggable = false, buildType = "release", allMapsExtra = "true"))
    }

    @Test
    fun releaseDebugSignedIgnoresTheExtra() {
        // assembleReleaseDebugSigned re-signs the release APK, so its BuildConfig says "release".
        assertFalse(allMapsFor(debuggable = false, buildType = "release", allMapsExtra = "true"))
        assertFalse(allMapsFor(debuggable = false, buildType = "releaseDebugSigned", allMapsExtra = "true"))
    }

    @Test
    fun benchmarkOffersEveryMapOnlyWithTheExtra() {
        assertFalse(allMapsFor(debuggable = false, buildType = "benchmark", allMapsExtra = null))
        assertFalse(allMapsFor(debuggable = false, buildType = "benchmark", allMapsExtra = "false"))
        assertTrue(allMapsFor(debuggable = false, buildType = "benchmark", allMapsExtra = "true"))
    }
}
