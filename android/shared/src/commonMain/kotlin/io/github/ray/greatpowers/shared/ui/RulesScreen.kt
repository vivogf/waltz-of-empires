package io.github.ray.greatpowers.shared.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.model.VariantDto
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.rules
import io.github.ray.greatpowers.shared.resources.rules_title
import org.jetbrains.compose.resources.stringResource

/** The Rules sheet of one map: the core's rules text (`rules-text`) in the UI language, followed by the interactive handbook. */
@Composable
fun RulesScreen(
    variant: VariantDto?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenLesson: ((Int) -> Unit)? = null,
) {
    // The whole sheet scrolls, header too, so a short screen with large text keeps room to read.
    val scroll = rememberScrollState()
    Column(modifier.bottomScrollCue(scroll).verticalScroll(scroll).padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SheetHeader(
            if (variant != null) stringResource(Res.string.rules_title, variantName(variant)) else stringResource(Res.string.rules),
            onBack,
            titleTag = if (variant != null) "rules-title" else null,
        )
        if (variant != null) {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    variantRules(variant),
                    style = MaterialTheme.typography.bodyLarge,
                    color = Palette.Text,
                    modifier = Modifier.testTag("rules-text"),
                )
            }
        }
        RulesHandbookSection(onOpenLesson = onOpenLesson)
    }
}
