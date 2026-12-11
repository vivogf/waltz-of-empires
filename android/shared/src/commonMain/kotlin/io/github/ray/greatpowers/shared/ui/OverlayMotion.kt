package io.github.ray.greatpowers.shared.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

private class KeyedEntry<T>(val key: Any, value: T) {
    var value by mutableStateOf(value)
    val visible = MutableTransitionState(false)
}

/**
 * An overlay that belongs to one thing at a time, such as the order arc of one unit: the
 * [content] of [value] enters with [enter]. When [value] changes to another [key] (or to null)
 * the old content plays [exit] while the new one enters, and it is gone when its exit ends. The
 * content gets `true` while it is the current one and `false` while it leaves, so a leaving copy
 * can drop its touches and test tags. Durations scale with the system animator scale (0: none).
 */
@Composable
fun <T : Any> AnimatedKeyed(
    value: T?,
    key: (T) -> Any,
    enter: EnterTransition,
    exit: ExitTransition,
    content: @Composable AnimatedVisibilityScope.(T, Boolean) -> Unit,
) {
    val entries = remember { ArrayList<KeyedEntry<T>>() }
    val current = value?.let(key)
    if (value != null) {
        val e = entries.firstOrNull { it.key == current } ?: KeyedEntry(current!!, value).also { entries += it }
        e.value = value
    }
    for (e in entries) e.visible.targetState = e.key == current
    // Reading the transition states here recomposes this scope when an exit ends.
    entries.removeAll { it.key != current && it.visible.isIdle && !it.visible.currentState }
    for (e in entries.toList()) {
        key(e.key) {
            AnimatedVisibility(e.visible, enter = enter, exit = exit) { content(e.value, e.key == current) }
        }
    }
}
