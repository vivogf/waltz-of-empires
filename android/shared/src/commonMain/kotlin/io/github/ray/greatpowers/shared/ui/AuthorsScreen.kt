package io.github.ray.greatpowers.shared.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import io.github.ray.greatpowers.shared.resources.authors_contact
import io.github.ray.greatpowers.shared.resources.authors_created
import io.github.ray.greatpowers.shared.resources.authors_disclaimer
import io.github.ray.greatpowers.shared.resources.authors_font_licence
import io.github.ray.greatpowers.shared.resources.authors_godip
import io.github.ray.greatpowers.shared.resources.authors_licence_agpl
import io.github.ray.greatpowers.shared.resources.authors_licence_go
import io.github.ray.greatpowers.shared.resources.authors_licence_gpl
import io.github.ray.greatpowers.shared.resources.authors_licence_hide
import io.github.ray.greatpowers.shared.resources.authors_licence_show
import io.github.ray.greatpowers.shared.resources.authors_licence_texts
import io.github.ray.greatpowers.shared.resources.authors_licences
import io.github.ray.greatpowers.shared.resources.authors_privacy
import io.github.ray.greatpowers.shared.resources.authors_title
import io.github.ray.greatpowers.shared.resources.authors_vdip
import io.github.ray.greatpowers.shared.resources.authors_warranty
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The Authors & Licenses sheet: the app licence with the source-code link ([SOURCE_URL]), the
 * copyright and no-warranty line (`authors-warranty`), the privacy line with its link
 * ([PRIVACY_URL]), the contact line with a mail link to [CONTACT_EMAIL] (`authors-contact`), the licence lines of the map sources (`authors-licences`: godip GPL-3.0,
 * vDiplomacy AGPL-3.0), the art sources, one block per map (`authors-map:<id>`) with its name,
 * authors, adapters, source mark and the core's attribution, the trademark disclaimer, the full
 * texts of the GPL, the AGPL and the Go licence, each shown on a tap (`licence:<id>`), and the
 * full OFL text of the bundled EB Garamond fonts (`authors-font-licence`).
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
            Link(SOURCE_URL, "authors-source") { runCatching { uriHandler.openUri(SOURCE_URL) } }
            Text(stringResource(Res.string.authors_warranty), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("authors-warranty"))
            Text(stringResource(Res.string.authors_privacy), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("authors-privacy"))
            Link(PRIVACY_URL, "authors-privacy-link") { runCatching { uriHandler.openUri(PRIVACY_URL) } }
            Text(stringResource(Res.string.authors_contact), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("authors-contact"))
            Link(CONTACT_EMAIL, "authors-contact-link") { runCatching { uriHandler.openUri("mailto:$CONTACT_EMAIL") } }
            Text(stringResource(Res.string.authors_licences), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("authors-licences"))
            Text(stringResource(Res.string.authors_art), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("authors-art"))
            variants.forEach { v -> MapCredits(v) }
            Text(stringResource(Res.string.authors_disclaimer), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("authors-disclaimer"))
            Text(stringResource(Res.string.authors_licence_texts), style = MaterialTheme.typography.titleSmall)
            LICENCE_TEXTS.forEach { LicenceText(it) }
            Text(stringResource(Res.string.authors_font_licence), style = MaterialTheme.typography.titleSmall)
            Text(fontLicence, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("authors-font-licence"))
        }
    }
}

/**
 * An underlined link [url] with a 48 dp tap area. [open] must not throw: opening a link must never
 * crash the screen, e.g. on a device without a browser.
 */
@Composable
private fun Link(url: String, tag: String, open: () -> Unit) {
    Text(
        url,
        style = MaterialTheme.typography.bodyMedium.copy(textDecoration = TextDecoration.Underline),
        color = Palette.Gold,
        modifier = Modifier
            .testTag(tag)
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = open)
            .wrapContentHeight(Alignment.CenterVertically),
    )
}

/** A licence whose full text, the Compose resource at [path], [LicenceText] shows under [title]. */
private class LicenceFile(val id: String, val title: StringResource, val path: String)

/** The licences of the code inside the app; the font licence (OFL) is shown in full below them. */
private val LICENCE_TEXTS = listOf(
    LicenceFile("gpl", Res.string.authors_licence_gpl, GPL_PATH),
    LicenceFile("agpl", Res.string.authors_licence_agpl, AGPL_PATH),
    LicenceFile("go", Res.string.authors_licence_go, GO_LICENSE_PATH),
)

/**
 * A tile with the licence's title and Show/Hide (`licence:<id>`, a 48 dp tap area); open, the
 * full text below (`licence-text:<id>`), read when first opened. The texts are long (the GPL is
 * 674 lines), so they start closed.
 */
@Composable
private fun LicenceText(file: LicenceFile) {
    var open by rememberSaveable(file.id) { mutableStateOf(false) }
    val text by produceState("", open) { if (open) value = runCatching { Res.readBytes(file.path).decodeToString() }.getOrDefault("") }
    SheetTile(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button) { open = !open }
                .testTag("licence:${file.id}")
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(file.title), style = MaterialTheme.typography.titleSmall, color = Palette.Text, modifier = Modifier.weight(1f))
            Text(stringResource(if (open) Res.string.authors_licence_hide else Res.string.authors_licence_show), style = MaterialTheme.typography.bodyMedium, color = Palette.Gold)
        }
        if (open) Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp).testTag("licence-text:${file.id}"))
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
