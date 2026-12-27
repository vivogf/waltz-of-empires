package io.github.ray.greatpowers.shared.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import io.github.ray.greatpowers.shared.map.LocalColorBlind
import io.github.ray.greatpowers.shared.map.LocalMapFontScale
import io.github.ray.greatpowers.shared.map.LocalReliefNear

/**
 * Applies the in-app text [size] on top of the system font scale to all UI text in [content].
 * The map keeps the system scale for its labels ([LocalMapFontScale]).
 */
@Composable
fun AppTextScale(size: TextSize, content: @Composable () -> Unit) {
    val outer = LocalDensity.current
    val scaled = remember(outer, size) { Density(outer.density, outer.fontScale * size.scale) }
    CompositionLocalProvider(LocalDensity provides scaled, LocalMapFontScale provides outer.fontScale, content = content)
}

/** Applies the player’s accessibility, map and HUD preferences to [content]. */
@Composable
fun AppAccessibility(settings: AppSettings, content: @Composable () -> Unit) {
    val textSize by settings.textSize.collectAsState()
    val colorBlind by settings.colorBlind.collectAsState()
    val orderLabels by settings.orderLabels.collectAsState()
    val leftHanded by settings.leftHanded.collectAsState()
    val reliefNear by settings.reliefNear.collectAsState()
    val mapLabelLanguage by settings.mapLabelLanguage.collectAsState()
    val hud = remember(orderLabels, leftHanded) { HudPrefs(orderLabels, leftHanded) }
    AppTextScale(textSize) {
        CompositionLocalProvider(
            LocalColorBlind provides colorBlind,
            LocalReliefNear provides reliefNear,
            LocalMapLabelLanguage provides mapLabelLanguage,
            LocalHudPrefs provides hud,
            content = content,
        )
    }
}
