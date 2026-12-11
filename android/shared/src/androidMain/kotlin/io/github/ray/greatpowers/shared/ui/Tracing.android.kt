package io.github.ray.greatpowers.shared.ui

import android.os.Trace

internal actual fun traceBegin(name: String) = Trace.beginSection(name)

internal actual fun traceEnd() = Trace.endSection()
