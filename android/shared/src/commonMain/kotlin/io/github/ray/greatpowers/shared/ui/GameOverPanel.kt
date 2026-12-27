package io.github.ray.greatpowers.shared.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.game_over_draw
import io.github.ray.greatpowers.shared.resources.game_over_eliminated
import io.github.ray.greatpowers.shared.resources.game_over_other
import io.github.ray.greatpowers.shared.resources.game_over_remote_draw
import io.github.ray.greatpowers.shared.resources.game_over_sc_bar
import io.github.ray.greatpowers.shared.resources.game_over_sc_count
import io.github.ray.greatpowers.shared.resources.game_over_title
import io.github.ray.greatpowers.shared.resources.game_over_winner
import io.github.ray.greatpowers.shared.resources.menu_home
import io.github.ray.greatpowers.shared.resources.new_game
import org.jetbrains.compose.resources.stringResource

/** How a finished game ended (architecture §3.1, game end). */
sealed interface GameResult {
    data class Winner(val nation: String) : GameResult
    data object Draw : GameResult

    /** The human has no units and no supply centres. */
    data class Eliminated(val nation: String) : GameResult

    /** Finished without a winner, a draw or a human (a bots-only game cut short). */
    data object Other : GameResult

    /** Short id for tests: `winner:England`, `draw`, `eliminated:Austria`, `other`. */
    val id: String
        get() = when (this) {
            is Winner -> "winner:$nation"
            Draw -> "draw"
            is Eliminated -> "eliminated:$nation"
            Other -> "other"
        }

    companion object {
        /** The result of [state], or null while the game goes on. */
        fun of(state: StateDto): GameResult? = when {
            !state.finished -> null
            state.winner.isNotEmpty() -> Winner(state.winner)
            state.draw -> Draw
            state.human.isNotEmpty() -> Eliminated(state.human)
            else -> Other
        }
    }
}

/** Semantics of the `game-over` node: [GameResult.id], so tests read the result without parsing text. */
val GameResultKey = SemanticsPropertyKey<String>("GameResult")
var SemanticsPropertyReceiver.gameResult by GameResultKey

/**
 * The centred card of a finished game (architecture §13, mockup `shot-end.png`): a crown, the
 * result (`game-over` with [GameResultKey], text `game-over-text`), the supply centres of every
 * power that has any as a bar in the powers' map colours with a legend (`game-over-sc`), and the
 * buttons New game (`btn:new-game`) and Home (`btn:home`). The order panel and Ready are gone
 * while it shows; the map stays visible around it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GameOverCard(
    state: StateDto,
    powerColors: Map<String, Color>,
    onNewGame: () -> Unit,
    onHome: (() -> Unit)?,
    modifier: Modifier = Modifier,
    isRemote: Boolean = false,
) {
    val result = GameResult.of(state) ?: GameResult.Other
    val text = when (result) {
        is GameResult.Winner -> stringResource(Res.string.game_over_winner, powerName(result.nation), state.scCounts[result.nation] ?: 0)
        GameResult.Draw -> stringResource(
            if (isRemote) Res.string.game_over_remote_draw else Res.string.game_over_draw
        )
        is GameResult.Eliminated -> stringResource(Res.string.game_over_eliminated, powerName(result.nation))
        GameResult.Other -> stringResource(Res.string.game_over_other)
    }
    val counts = state.scCounts.filterValues { it > 0 }.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
    Glass(modifier.widthIn(max = 560.dp).testTag("game-over-panel"), shape = RoundedCornerShape(28.dp), high = true) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AppIconView(if (result is GameResult.Winner) AppIcon.Crown else AppIcon.Shield, Palette.Gold, Modifier.size(36.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .semantics(mergeDescendants = true) { gameResult = result.id }
                    .testTag("game-over"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    stringResource(Res.string.game_over_title) + " · " + state.phase.year,
                    style = MaterialTheme.typography.headlineSmall,
                    color = Palette.Paper,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = Palette.Text,
                    textAlign = TextAlign.Center,
                    // Full width: a centred text keeps its lines inside its own bounds.
                    modifier = Modifier.fillMaxWidth().testTag("game-over-text"),
                )
            }
            if (counts.isNotEmpty()) {
                val barLabel = stringResource(Res.string.game_over_sc_bar)
                Column(
                    Modifier.fillMaxWidth().testTag("game-over-sc"),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().height(12.dp).semantics { contentDescription = barLabel }.clip(CircleShape).border(BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)), CircleShape),
                    ) {
                        counts.forEach { (nation, n) ->
                            Box(Modifier.weight(n.toFloat()).fillMaxHeight().background(powerColors[nation] ?: Palette.Line))
                        }
                    }
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        counts.forEach { (nation, n) ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box(Modifier.size(10.dp).background(powerColors[nation] ?: Palette.Line, CircleShape))
                                Text(
                                    stringResource(Res.string.game_over_sc_count, powerName(nation), n),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Palette.Text2,
                                    modifier = Modifier.testTag("game-over-sc:$nation"),
                                )
                            }
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 6.dp)) {
                GoldButton(stringResource(Res.string.new_game), onNewGame, Modifier.testTag("btn:new-game"), icon = AppIcon.Plus)
                if (onHome != null) {
                    GlassButton(stringResource(Res.string.menu_home), onHome, Modifier.testTag("btn:home"), icon = AppIcon.Home)
                }
            }
        }
    }
}
