package io.github.ray.greatpowers.shared.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.settings_animation
import io.github.ray.greatpowers.shared.resources.settings_colour_blind
import io.github.ray.greatpowers.shared.resources.settings_colour_blind_hint
import io.github.ray.greatpowers.shared.resources.settings_left_handed
import io.github.ray.greatpowers.shared.resources.settings_left_handed_hint
import io.github.ray.greatpowers.shared.resources.settings_map_label_language
import io.github.ray.greatpowers.shared.resources.settings_map_label_language_auto
import io.github.ray.greatpowers.shared.resources.settings_map_label_language_hint
import io.github.ray.greatpowers.shared.resources.settings_music
import io.github.ray.greatpowers.shared.resources.settings_order_labels
import io.github.ray.greatpowers.shared.resources.settings_order_labels_hint
import io.github.ray.greatpowers.shared.resources.settings_off
import io.github.ray.greatpowers.shared.resources.settings_on
import io.github.ray.greatpowers.shared.resources.settings_preview_order
import io.github.ray.greatpowers.shared.resources.settings_preview_phase
import io.github.ray.greatpowers.shared.resources.settings_relief_near
import io.github.ray.greatpowers.shared.resources.settings_relief_near_hint
import io.github.ray.greatpowers.shared.resources.settings_sound_effects
import io.github.ray.greatpowers.shared.resources.settings_text_size
import io.github.ray.greatpowers.shared.resources.settings_title
import io.github.ray.greatpowers.shared.resources.text_size_large
import io.github.ray.greatpowers.shared.resources.text_size_largest
import io.github.ray.greatpowers.shared.resources.text_size_normal
import org.jetbrains.compose.resources.stringResource

/**
 * The Settings sheet: text size ([setting:text-size], a segmented control with one option
 * `setting:text-size:<id>` per [TextSize], applied live), colour-blind patterns
 * ([setting:colour-blind]), animation ([setting:animation]), order button labels
 * ([setting:order-labels]), the left-handed HUD ([setting:left-handed]) and relief up close
 * ([setting:relief-near]), music ([setting:music]) and sound effects ([setting:sound-effects]);
 * each switch has a `-value` label
 * reading On or Off. The map label language has its own selector. The content scrolls at large text sizes.
 */
@Composable
fun SettingsScreen(settings: AppSettings, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val animation by settings.animation.collectAsState()
    val colorBlind by settings.colorBlind.collectAsState()
    val textSize by settings.textSize.collectAsState()
    val orderLabels by settings.orderLabels.collectAsState()
    val leftHanded by settings.leftHanded.collectAsState()
    val reliefNear by settings.reliefNear.collectAsState()
    val mapLabelLanguage by settings.mapLabelLanguage.collectAsState()
    val on = stringResource(Res.string.settings_on)
    val off = stringResource(Res.string.settings_off)
    Column(modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SheetHeader(stringResource(Res.string.settings_title), onBack, titleTag = "settings-title")
        val scroll = rememberScrollState()
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).bottomScrollCue(scroll).verticalScroll(scroll).testTag("settings-scroll"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SheetTile(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        stringResource(Res.string.settings_text_size),
                        style = MaterialTheme.typography.labelLarge,
                        color = Palette.Text2,
                        modifier = Modifier.testTag("settings-text-size-label"),
                    )
                    GlassSegmented(
                        TextSize.entries.map { Segment(it.id, textSizeName(it), "×${it.scaleLabel()}", "setting:text-size:${it.id}") },
                        textSize.id,
                        { id -> TextSize.entries.firstOrNull { it.id == id }?.let(settings::setTextSize) },
                        Modifier.fillMaxWidth().testTag("setting:text-size"),
                    )
                    TextSizePreview(Modifier.fillMaxWidth())
                }
            }
            SheetTile(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                    GlassSwitchRow(
                        label = stringResource(Res.string.settings_colour_blind),
                        hint = stringResource(Res.string.settings_colour_blind_hint),
                        on = colorBlind,
                        onChange = settings::setColorBlind,
                        tag = "setting:colour-blind",
                        labelTag = "settings-colour-blind-label",
                        onText = on,
                        offText = off,
                    )
                    GlassSwitchRow(
                        label = stringResource(Res.string.settings_animation),
                        hint = null,
                        on = animation,
                        onChange = settings::setAnimation,
                        tag = "setting:animation",
                        labelTag = "settings-animation-label",
                        onText = on,
                        offText = off,
                    )
                    GlassSwitchRow(
                        label = stringResource(Res.string.settings_order_labels),
                        hint = stringResource(Res.string.settings_order_labels_hint),
                        on = orderLabels,
                        onChange = settings::setOrderLabels,
                        tag = "setting:order-labels",
                        labelTag = "settings-order-labels-label",
                        onText = on,
                        offText = off,
                    )
                    GlassSwitchRow(
                        label = stringResource(Res.string.settings_left_handed),
                        hint = stringResource(Res.string.settings_left_handed_hint),
                        on = leftHanded,
                        onChange = settings::setLeftHanded,
                        tag = "setting:left-handed",
                        labelTag = "settings-left-handed-label",
                        onText = on,
                        offText = off,
                    )
                    GlassSwitchRow(
                        label = stringResource(Res.string.settings_relief_near),
                        hint = stringResource(Res.string.settings_relief_near_hint),
                        on = reliefNear,
                        onChange = settings::setReliefNear,
                        tag = "setting:relief-near",
                        labelTag = "settings-relief-near-label",
                        onText = on,
                        offText = off,
                    )
                }
            }
            SheetTile(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        stringResource(Res.string.settings_map_label_language),
                        style = MaterialTheme.typography.labelLarge,
                        color = Palette.Text2,
                    )
                    GlassSegmented(
                        MapLabelLanguage.entries.map {
                            Segment(it.id, mapLabelLanguageName(it), null, "setting:map-label-language:${it.id}")
                        },
                        mapLabelLanguage.id,
                        { id -> settings.setMapLabelLanguage(MapLabelLanguage.fromId(id)) },
                        Modifier.fillMaxWidth().testTag("setting:map-label-language"),
                    )
                    Text(
                        stringResource(Res.string.settings_map_label_language_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Text2,
                        modifier = Modifier.testTag("setting:map-label-language-hint"),
                    )
                }
            }
            if (settings.audioAvailable) {
                val music by settings.music.collectAsState()
                val soundEffects by settings.soundEffects.collectAsState()
                SheetTile(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                        GlassSwitchRow(
                            label = stringResource(Res.string.settings_music),
                            hint = null,
                            on = music,
                            onChange = settings::setMusic,
                            tag = "setting:music",
                            labelTag = "settings-music-label",
                            onText = on,
                            offText = off,
                        )
                        GlassSwitchRow(
                            label = stringResource(Res.string.settings_sound_effects),
                            hint = null,
                            on = soundEffects,
                            onChange = settings::setSoundEffects,
                            tag = "setting:sound-effects",
                            labelTag = "settings-sound-effects-label",
                            onText = on,
                            offText = off,
                        )
                    }
                }
            }
        }
    }
}

/**
 * A sample of the game HUD on a parchment strip (`settings-preview`) below the text size chips:
 * the phase pill and an order row, drawn at the chosen text size like the real ones.
 */
@Composable
private fun TextSizePreview(modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(14.dp)
    FlowRow(
        modifier.clip(shape).background(Palette.Paper, shape).padding(horizontal = 10.dp, vertical = 6.dp).testTag("settings-preview"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Glass(shape = CircleShape, blockMap = false) {
            Text(
                stringResource(Res.string.settings_preview_phase),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp).testTag("settings-preview-phase"),
            )
        }
        Glass(shape = RoundedCornerShape(12.dp), blockMap = false) {
            Row(Modifier.padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(10.dp).background(PreviewEngland, CircleShape))
                Text(
                    stringResource(Res.string.settings_preview_order),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.testTag("settings-preview-order"),
                )
            }
        }
    }
}

/** England's colour on the classical map (the preview's order is London's). */
private val PreviewEngland = Color(0xFF2B4C9B)

/** The scale as the mockup writes it: 1.0, 1.15, 1.3. */
private fun TextSize.scaleLabel(): String {
    val hundredths = (scale * 100).toInt()
    val whole = hundredths / 100
    val frac = (hundredths % 100).toString().padStart(2, '0').trimEnd('0').ifEmpty { "0" }
    return "$whole.$frac"
}

@Composable
private fun mapLabelLanguageName(language: MapLabelLanguage): String = when (language) {
    MapLabelLanguage.Auto -> stringResource(Res.string.settings_map_label_language_auto)
    MapLabelLanguage.Russian -> "Русский"
    MapLabelLanguage.English -> "English"
}

@Composable
private fun textSizeName(size: TextSize): String = stringResource(
    when (size) {
        TextSize.Normal -> Res.string.text_size_normal
        TextSize.Large -> Res.string.text_size_large
        TextSize.Largest -> Res.string.text_size_largest
    },
)
