package io.github.ray.greatpowers

/**
 * Whether the New game sheet offers every map, not only the classic ones (RELEASE_MAPS).
 * Play Friends and QA always do. The benchmark build does only with the launch extra "allMaps" = "true",
 * so the timing runs can open hidden maps. Release builds, the debug-signed copy included
 * (its BuildConfig.BUILD_TYPE is "release"), ignore the extra.
 */
fun allMapsFor(debuggable: Boolean, buildType: String, allMapsExtra: String?): Boolean =
    debuggable || buildType == "playFriends" || buildType == "playQa" ||
        (buildType == "benchmark" && allMapsExtra == "true")
