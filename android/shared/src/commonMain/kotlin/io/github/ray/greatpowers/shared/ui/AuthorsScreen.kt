package io.github.ray.greatpowers.shared.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.model.VariantDto
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.authors_adapted
import io.github.ray.greatpowers.shared.resources.authors_app
import io.github.ray.greatpowers.shared.resources.authors_art
import io.github.ray.greatpowers.shared.resources.authors_created
import io.github.ray.greatpowers.shared.resources.authors_disclaimer
import io.github.ray.greatpowers.shared.resources.authors_font_licence
import io.github.ray.greatpowers.shared.resources.authors_godip
import io.github.ray.greatpowers.shared.resources.authors_licences
import io.github.ray.greatpowers.shared.resources.authors_title
import io.github.ray.greatpowers.shared.resources.authors_vdip
import org.jetbrains.compose.resources.stringResource

/**
 * The Authors & Licenses sheet: the app licence with the source-code link ([SOURCE_URL]),
 * the licence lines of the map sources (`authors-licences`: godip GPL-3.0, vDiplomacy AGPL-3.0),
 * the art sources, one block per map (`authors-map:<id>`) with its name, authors, adapters,
 * source mark and the core's attribution, the trademark disclaimer, and the full OFL text of the
 * bundled EB Garamond fonts (`authors-font-licence`).
 */
@Composable
fun AuthorsScreen(variants: List<VariantDto>, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val uriHandler = LocalUriHandler.current
    val fontLicence by produceState("") { value = runCatching { Res.readBytes(EB_GARAMOND_OFL_PATH).decodeToString() }.getOrDefault("") }
    // The whole sheet scrolls, header too, so a short screen with large text keeps room to read.
    val scroll = rememberScrollState()
    Column(modifier.bottomScrollCue(scroll).verticalScroll(scroll).padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SheetHeader(stringResource(Res.string.authors_title), onBack, titleTag = "authors-title")
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(Res.string.authors_app), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("authors-app"))
            Text(
                SOURCE_URL,
                style = MaterialTheme.typography.bodyMedium.copy(textDecoration = TextDecoration.Underline),
                color = Palette.Gold,
                modifier = Modifier
                    .testTag("authors-source")
                    .heightIn(min = 48.dp)
                    // Opening the link must never crash the screen, e.g. on a device without a browser.
                    .clickable(role = Role.Button) { runCatching { uriHandler.openUri(SOURCE_URL) } }
                    .wrapContentHeight(Alignment.CenterVertically),
            )
            Text(stringResource(Res.string.authors_licences), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("authors-licences"))
            Text(stringResource(Res.string.authors_art), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("authors-art"))
            variants.forEach { v -> MapCredits(v) }
            Text(stringResource(Res.string.authors_disclaimer), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("authors-disclaimer"))
            Text(stringResource(Res.string.authors_font_licence), style = MaterialTheme.typography.titleSmall)
            Text(fontLicence, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("authors-font-licence"))
        }
    }
}

@Composable
private fun MapCredits(v: VariantDto) {
    SheetTile(Modifier.fillMaxWidth().testTag("authors-map:${v.id}")) {
      Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(variantName(v), style = MaterialTheme.typography.titleSmall, color = Palette.Text)
        Text(stringResource(Res.string.authors_created, v.createdBy), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(Res.string.authors_adapted, v.adaptedBy), style = MaterialTheme.typography.bodyMedium)
        if (v.derivedFromVdiplomacy()) {
            Text(stringResource(Res.string.authors_vdip), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("authors-vdip:${v.id}"))
        } else {
            Text(stringResource(Res.string.authors_godip), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("authors-godip:${v.id}"))
        }
        Text(v.attribution, style = MaterialTheme.typography.bodySmall, color = Palette.Text2)
      }
    }
}
