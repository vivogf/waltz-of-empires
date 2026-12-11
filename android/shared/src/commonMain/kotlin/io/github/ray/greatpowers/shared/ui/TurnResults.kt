package io.github.ray.greatpowers.shared.ui

import androidx.compose.runtime.Composable
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.result_bounce
import io.github.ray.greatpowers.shared.resources.result_convoyfailed
import io.github.ray.greatpowers.shared.resources.result_convoyunused
import io.github.ray.greatpowers.shared.resources.result_dislodged
import io.github.ray.greatpowers.shared.resources.result_invalid
import io.github.ray.greatpowers.shared.resources.result_success
import io.github.ray.greatpowers.shared.resources.result_supportcut
import io.github.ray.greatpowers.shared.resources.result_void
import org.jetbrains.compose.resources.stringResource

/** Test tag of the turn results' strip ([ResultsStrip]). */
const val RESULTS_PANEL_TAG = "results-panel"

/** Test tag of its «Дальше» / "Next" button. */
const val RESULTS_NEXT_TAG = "btn:results-next"

/** The outcome of a `ReportOrderDto.result` (or [shownResult]'s `convoyUnused`) in words; an unknown kind shows as the core sent it. */
@Composable
fun resultWord(result: String): String = when (result) {
    "success" -> stringResource(Res.string.result_success)
    "bounce" -> stringResource(Res.string.result_bounce)
    "supportCut" -> stringResource(Res.string.result_supportcut)
    "convoyFailed" -> stringResource(Res.string.result_convoyfailed)
    "convoyUnused" -> stringResource(Res.string.result_convoyunused)
    "dislodged" -> stringResource(Res.string.result_dislodged)
    "invalid" -> stringResource(Res.string.result_invalid)
    "void" -> stringResource(Res.string.result_void)
    else -> result
}

