package io.github.ray.greatpowers.shared.ui

import androidx.compose.ui.Modifier

/**
 * Modifier for the content of popup windows (the game menu). A popup is its own window, so the
 * activity's `testTagsAsResourceId` does not reach it; Android sets this modifier to turn it on
 * there too, so UiAutomator and Maestro see tags such as `btn:rules`.
 */
object PopupTestTags {
    var modifier: Modifier = Modifier
}
