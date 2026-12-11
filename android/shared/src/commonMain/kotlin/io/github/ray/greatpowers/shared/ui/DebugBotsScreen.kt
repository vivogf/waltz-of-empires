package io.github.ray.greatpowers.shared.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.debug_no_phase
import io.github.ray.greatpowers.shared.resources.debug_run
import io.github.ray.greatpowers.shared.resources.debug_status_done
import io.github.ray.greatpowers.shared.resources.debug_status_failed
import io.github.ray.greatpowers.shared.resources.debug_status_idle
import io.github.ray.greatpowers.shared.resources.debug_status_running
import io.github.ray.greatpowers.shared.resources.debug_title
import io.github.ray.greatpowers.shared.resources.debug_winner
import org.jetbrains.compose.resources.stringResource

/**
 * Debug-only sheet: runs a bots-only classical game and shows the last resolved phase. One
 * column in the narrow side sheet: the run button across it, then progress and result.
 */
@Composable
fun DebugBotsScreen(state: DebugBotsUiState, onRun: () -> Unit, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    val running = state is DebugBotsUiState.Running
    val scroll = rememberScrollState()
    Column(
        modifier.bottomScrollCue(scroll).verticalScroll(scroll).padding(horizontal = 20.dp, vertical = 12.dp).testTag("debug-scroll"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SheetHeader(stringResource(Res.string.debug_title), onBack, titleTag = "debug-title")
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val run = stringResource(Res.string.debug_run)
            // Room for the label: the button's side paddings, the icon and its gap taken off.
            val room = constraints.maxWidth - with(LocalDensity.current) { (20.dp * 2 + 20.dp + 10.dp).roundToPx() }
            val style = wordFitStyle(rememberTextMeasurer(), run, MaterialTheme.typography.titleMedium, room)
            GoldButton(run, onRun, Modifier.fillMaxWidth().testTag("btn:debug-run"), icon = AppIcon.Play, enabled = !running, textStyle = style)
        }
        Text(
            state.lastPhase?.let { phaseText(it) } ?: stringResource(Res.string.debug_no_phase),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.testTag("phase-label"),
        )
        val status = when (state) {
            DebugBotsUiState.Idle -> stringResource(Res.string.debug_status_idle)
            is DebugBotsUiState.Running -> stringResource(Res.string.debug_status_running, state.phasesPlayed)
            is DebugBotsUiState.Done -> stringResource(Res.string.debug_status_done, state.year)
            is DebugBotsUiState.Failed -> stringResource(Res.string.debug_status_failed, state.message)
        }
        Text(status, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("debug-status"))
        if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (state is DebugBotsUiState.Done && state.winner.isNotEmpty()) {
            Text(stringResource(Res.string.debug_winner, state.winner))
        }
    }
}
