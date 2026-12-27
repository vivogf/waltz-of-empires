package io.github.ray.greatpowers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.model.VariantDto
import io.github.ray.greatpowers.shared.ui.GlassButton
import io.github.ray.greatpowers.shared.ui.GoldButton
import io.github.ray.greatpowers.shared.ui.HudText
import io.github.ray.greatpowers.shared.ui.Palette
import io.github.ray.greatpowers.shared.ui.PowerPreview
import io.github.ray.greatpowers.shared.ui.powerName

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExpandedCreateForm(
    variants: List<VariantDto>,
    busy: Boolean,
    onCreate: (RoomCreateOptions) -> Unit,
    onBack: () -> Unit,
    inviteOnly: Boolean = false,
) {
    val maps = remember(variants) {
        variants.filter { it.inPicker && it.nations.isNotEmpty() && it.id in FRIENDS_CREATE_VARIANTS }
    }
    var mapId by remember { mutableStateOf("classical") }
    var nation by remember { mutableStateOf("France") }
    var minutes by remember { mutableIntStateOf(5) }
    var choosingMap by remember { mutableStateOf(false) }
    val map = maps.firstOrNull { it.id == mapId } ?: maps.firstOrNull()
    val power = map?.nations?.let { names -> nation.takeIf { it in names } ?: names.first() }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TextButton({ choosingMap = !choosingMap }, Modifier.testTag("expanded:map"), enabled = map != null && !busy) {
            Text(lobbyText("Map", "Карта") + " · " + (map?.let(::lobbyMapName) ?: lobbyText("None", "Нет")))
        }
        if (choosingMap) {
            maps.forEach { choice ->
                FilterChip(
                    selected = choice.id == map?.id,
                    onClick = {
                        mapId = choice.id
                        if (power != null && power in choice.nations) nation = power else nation = choice.nations.first()
                        choosingMap = false
                    },
                    enabled = !busy,
                    label = { Text(lobbyMapName(choice)) },
                    modifier = Modifier.fillMaxWidth().testTag("expanded:variant:${choice.id}"),
                )
            }
        }
        if (map != null && power != null) {
            val createControls: @Composable () -> Unit = {
                Text(lobbyText("Your power", "Ваша держава"), color = Palette.Text)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (name in map.nations) {
                        FilterChip(
                            selected = name == power,
                            onClick = { nation = name },
                            enabled = !busy,
                            label = { Text(powerName(name)) },
                            modifier = Modifier.testTag("expanded:nation:$name"),
                        )
                    }
                }
                Text(lobbyText("Time per phase", "Время на фазу"), color = Palette.Text)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (duration in FRIENDS_PHASES) {
                        FilterChip(
                            selected = duration == minutes,
                            onClick = { minutes = duration },
                            enabled = !busy,
                            label = { Text(phaseDuration(duration)) },
                            modifier = Modifier.testTag("expanded:duration:$duration"),
                        )
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth >= 440.dp) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        PowerPreview(
                            map,
                            power,
                            218.dp,
                            Modifier.width((this@BoxWithConstraints.maxWidth - 16.dp) / 2),
                        )
                        Column(
                            Modifier.width((this@BoxWithConstraints.maxWidth - 16.dp) / 2),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            createControls()
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        PowerPreview(map, power, 180.dp, Modifier.fillMaxWidth(), fixedHeight = true)
                        createControls()
                    }
                }
            }
            if (inviteOnly) {
                Text(
                    inviteRules(minutes), color = Palette.Text2, style = HudText.small,
                )
            }
            GoldButton(
                lobbyText("Create room", "Создать комнату"),
                { onCreate(RoomCreateOptions(map.id, power, minutes, inviteOnly)) },
                Modifier.fillMaxWidth().testTag("expanded:create"),
                enabled = !busy,
            )
        }
        GlassButton(
            lobbyText("Back", "Назад"),
            { if (!busy) onBack() },
            Modifier.testTag("expanded:cancel"),
        )
    }
}
