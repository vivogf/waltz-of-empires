package io.github.ray.greatpowers.shared.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.data.SaveIndexEntry
import io.github.ray.greatpowers.shared.data.SavedGame
import io.github.ray.greatpowers.shared.data.formatSaveTime
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.allStringResources
import io.github.ray.greatpowers.shared.resources.no_saved_games
import io.github.ray.greatpowers.shared.resources.save_damaged
import io.github.ray.greatpowers.shared.resources.save_delete
import io.github.ray.greatpowers.shared.resources.saved_games
import org.jetbrains.compose.resources.stringResource

/**
 * The Saved games sheet: one card per saved game (`save-row:<saveId>`) with a picture of the map,
 * the map, the human power, the phase and the updated time, and a delete button
 * (`save-delete:<saveId>`) that deletes at once. A damaged file is listed with a damaged mark;
 * opening it (or any save the core refuses) goes to Game mode, which shows the error.
 */
@Composable
fun SavedGamesScreen(
    saves: List<SavedGame>,
    modifier: Modifier = Modifier,
    onOpen: (String) -> Unit = {},
    onDelete: (String) -> Unit = {},
    onBack: (() -> Unit)? = null,
    variantNames: Map<String, String> = emptyMap(),
) {
    // The whole sheet scrolls, header too: with large text a pinned header would leave a save
    // card less room than its own height.
    val scroll = rememberScrollState()
    Column(
        modifier.bottomScrollCue(scroll).verticalScroll(scroll).padding(horizontal = 20.dp, vertical = 12.dp).testTag("saves-scroll"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SheetHeader(stringResource(Res.string.saved_games), onBack, titleTag = "saved-games-title")
        if (saves.isEmpty()) {
            Text(
                stringResource(Res.string.no_saved_games),
                style = MaterialTheme.typography.bodyLarge,
                color = Palette.Text2,
                modifier = Modifier.testTag("saved-games-empty"),
            )
        } else {
            saves.forEach { row -> key(row.entry.saveId) { SaveRow(row, variantNames, onOpen, onDelete) } }
        }
    }
}

@Composable
private fun SaveRow(row: SavedGame, names: Map<String, String>, onOpen: (String) -> Unit, onDelete: (String) -> Unit) {
    val entry = row.entry
    SheetTile(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button) { onOpen(entry.saveId) }
            .testTag("save-row:${entry.saveId}"),
    ) {
        Row(
            Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // With large text the picture gives its width to the words.
            if (entry.variant.isNotEmpty() && LocalDensity.current.fontScale <= LARGE_TEXT_SCALE) {
                MapThumbnail(entry.variant, Modifier.size(width = 88.dp, height = 60.dp).clip(RoundedCornerShape(10.dp)))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                // At large text a line takes two at most, so a card stays shorter than the sheet.
                val lines = if (LocalDensity.current.fontScale > LARGE_TEXT_SCALE) 2 else Int.MAX_VALUE
                WordWrapText(
                    names[entry.variant] ?: savedVariantName(entry.variant),
                    MaterialTheme.typography.titleSmall,
                    Palette.Text,
                    maxLines = lines,
                    overflow = TextOverflow.Ellipsis,
                    textModifier = Modifier.testTag("save-map:${entry.saveId}"),
                )
                if (row.damaged) {
                    WordWrapText(
                        stringResource(Res.string.save_damaged),
                        MaterialTheme.typography.bodyMedium,
                        MaterialTheme.colorScheme.error,
                        textModifier = Modifier.testTag("save-damaged:${entry.saveId}"),
                    )
                } else {
                    WordWrapText(
                        "${powerName(entry.human)} · ${phaseLine(entry)}",
                        MaterialTheme.typography.bodyMedium,
                        Palette.Text,
                        maxLines = lines,
                        overflow = TextOverflow.Ellipsis,
                        textModifier = Modifier.testTag("save-phase:${entry.saveId}"),
                    )
                }
                if (entry.updatedAt.isNotEmpty()) {
                    WordWrapText(
                        formatSaveTime(entry.updatedAt),
                        MaterialTheme.typography.bodySmall,
                        Palette.Text2,
                        textModifier = Modifier.testTag("save-updated:${entry.saveId}"),
                    )
                }
            }
            val label = stringResource(Res.string.save_delete)
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) { onDelete(entry.saveId) }
                    .semantics { contentDescription = label }
                    .testTag("save-delete:${entry.saveId}"),
                contentAlignment = Alignment.Center,
            ) { AppIconView(AppIcon.Trash, Palette.Gold, Modifier.size(22.dp)) }
        }
    }
}

@Composable
private fun savedVariantName(variant: String): String =
    Res.allStringResources["map_$variant"]?.let { stringResource(it) } ?: variant

/** The phase in the UI language; an entry without phase fields falls back to its stored label. */
@Composable
private fun phaseLine(entry: SaveIndexEntry): String =
    entry.phase?.let { phaseText(it) } ?: entry.phaseLabel
