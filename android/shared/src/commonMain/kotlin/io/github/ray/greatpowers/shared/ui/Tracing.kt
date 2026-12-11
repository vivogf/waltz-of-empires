package io.github.ray.greatpowers.shared.ui

/** Starts a named section of a system trace (Perfetto on Android); a no-op elsewhere. */
internal expect fun traceBegin(name: String)

/** Ends the section that the last [traceBegin] on this thread started. */
internal expect fun traceEnd()

internal inline fun <T> traced(name: String, block: () -> T): T {
    traceBegin(name)
    try {
        return block()
    } finally {
        traceEnd()
    }
}
