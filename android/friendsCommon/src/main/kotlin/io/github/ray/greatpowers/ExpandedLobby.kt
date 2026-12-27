package io.github.ray.greatpowers

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.ray.greatpowers.shared.model.VariantDto
import io.github.ray.greatpowers.shared.ui.AppIcon
import io.github.ray.greatpowers.shared.ui.AppIconView
import io.github.ray.greatpowers.shared.ui.Glass
import io.github.ray.greatpowers.shared.ui.GlassButton
import io.github.ray.greatpowers.shared.ui.GoldButton
import io.github.ray.greatpowers.shared.ui.HudGrid
import io.github.ray.greatpowers.shared.ui.HudText
import io.github.ray.greatpowers.shared.ui.LocalPortraitHud
import io.github.ray.greatpowers.shared.ui.Palette
import io.github.ray.greatpowers.shared.ui.PowerPreview
import io.github.ray.greatpowers.shared.ui.SheetHeader
import io.github.ray.greatpowers.shared.ui.powerName
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExpandedLobby(
    session: FriendsSession,
    onServerSettings: (() -> Unit)? = null,
    copyInstallationCode: ((String) -> Boolean)? = null,
) {
    var creating by remember(session.lobbyVisit) { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    var maps by remember { mutableStateOf<List<VariantDto>>(emptyList()) }
    var mapLoadFailed by remember { mutableStateOf(false) }
    var entry by remember(session.lobbyVisit, session.server?.baseUrl) { mutableStateOf("") }
    var invalidQr by remember(session.lobbyVisit, session.server?.baseUrl) { mutableStateOf(false) }
    val parsed = parseInviteInput(entry)
    val code = parsed?.code
    val hasDot = entry.contains('.')
    val scanInvite = LocalScanInvite.current
    val scope = rememberCoroutineScope()
    var fingerprint by remember { mutableStateOf<String?>(null) }
    val choice = code?.let { parsedCode -> session.joinChoice?.takeIf { it.code == parsedCode }?.preview }
    var nation by remember(choice) { mutableStateOf(choice?.available?.firstOrNull()) }

    var loadAttempt by remember { mutableStateOf(0) }
    LaunchedEffect(session, loadAttempt) {
        mapLoadFailed = false
        try {
            maps = session.loadVariants()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            mapLoadFailed = true
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (mapLoadFailed) TextButton({ loadAttempt++ }) {
            Text(lobbyText("Retry loading maps", "Загрузить карты ещё раз"))
        }
        if (creating) {
            if (session.canInvite && session.chat == null) {
                Text(
                    lobbyText(
                        "Chat is unavailable, so an invitation-only room cannot be created.",
                        "Чат недоступен, поэтому комнату только по приглашению создать нельзя.",
                    ),
                    color = Palette.Gold,
                )
                GlassButton(
                    lobbyText("Back", "Назад"),
                    { creating = false },
                    Modifier.testTag("expanded:cancel"),
                )
            } else {
                ExpandedCreateForm(
                    maps,
                    session.busy,
                    session::create,
                    { creating = false },
                    inviteOnly = session.canInvite,
                )
            }
            if (session.problem == LobbyProblem.CREATE_PENDING) {
                TextButton(session::retryCreate, Modifier.testTag("expanded:retry-create"), enabled = !session.busy) {
                    Text(lobbyText("Retry previous invitation", "Повторить последнее приглашение"))
                }
            }
            return@Column
        }
        val actionsContent: @Composable () -> Unit = {
            if (session.canCreate && choice == null && !session.canInvite) {
                Text(lobbyText("Older server. Update it to create invitation games.", "Для создания партии по приглашению нужно обновить сервер."), color = Palette.Gold)
            }
            if (session.canCreate && choice == null && session.canInvite) {
                GoldButton(
                    lobbyText("Create room", "Создать комнату"),
                    { creating = true },
                    Modifier.fillMaxWidth().testTag("expanded:invite"),
                    enabled = !session.busy,
                )
            }
            if (session.inviteOnlyEndpoint && session.hasLoadedGames && session.canInvite &&
                !session.canCreate && !session.disconnected && choice == null
            ) {
                key(session, session.server?.baseUrl, session.lobbyVisit) {
                    PlayHostHelp(session::hostedFingerprint, copyInstallationCode)
                }
            }
            OutlinedTextField(
                entry,
                onValueChange = { raw ->
                    entry = raw.replace("\u200B", "").replace("\uFEFF", "").take(64)
                    invalidQr = false
                },
                label = { Text(lobbyText("Invite code", "Код приглашения")) },
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Ascii,
                    autoCorrectEnabled = false,
                ),
                visualTransformation = object : VisualTransformation {
                    override fun filter(text: AnnotatedString): TransformedText {
                        val dot = text.text.indexOf('.')
                        if (dot < 0) return TransformedText(text, OffsetMapping.Identity)
                        val masked = text.text.substring(0, dot + 1) +
                            "\u2022".repeat(text.text.length - dot - 1)
                        return TransformedText(AnnotatedString(masked), OffsetMapping.Identity)
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("expanded:code"),
            )
            if (invalidQr) {
                Text(
                    lobbyText("Invalid QR code.", "Неверный QR-код."),
                    color = Palette.Error,
                    style = HudText.small,
                    modifier = Modifier.testTag("expanded:invalid-qr"),
                )
            } else if (hasDot && parsed == null) {
                Text(
                    lobbyText("Invalid invitation format.", "Неверный формат приглашения."),
                    color = Palette.Error,
                    style = HudText.small,
                )
            }
            val onFindGame: () -> Unit = { if (!session.busy && parsed != null) session.preview(parsed.code) }
            if (scanInvite == null) {
                GlassButton(
                    lobbyText("Find game", "Найти партию"),
                    onFindGame,
                    Modifier.fillMaxWidth().testTag("expanded:preview"),
                )
            } else {
                val onScanQr: () -> Unit = {
                    if (!session.busy) {
                        scanInvite { decoded ->
                            val decodedParsed = parseInviteInput(decoded)
                            if (decodedParsed == null) {
                                invalidQr = true
                            } else {
                                invalidQr = false
                                entry = decoded.replace("\u200B", "").replace("\uFEFF", "").trim().take(64)
                                if (!session.busy) {
                                    session.preview(decodedParsed.code)
                                }
                            }
                        }
                    }
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    if (maxWidth >= 360.dp) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            GlassButton(
                                lobbyText("Find game", "Найти партию"),
                                onFindGame,
                                Modifier.weight(1f).testTag("expanded:preview"),
                            )
                            GlassButton(
                                lobbyText("Scan QR", "Сканировать QR"),
                                onScanQr,
                                Modifier.weight(1f).testTag("expanded:scan-qr"),
                            )
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            GlassButton(
                                lobbyText("Find game", "Найти партию"),
                                onFindGame,
                                Modifier.fillMaxWidth().testTag("expanded:preview"),
                            )
                            GlassButton(
                                lobbyText("Scan QR", "Сканировать QR"),
                                onScanQr,
                                Modifier.fillMaxWidth().testTag("expanded:scan-qr"),
                            )
                        }
                    }
                }
            }
        }
        val gamesAndSettingsContent: @Composable () -> Unit = {
            if (session.games.isNotEmpty()) {
                Text(lobbyText("My games", "Мои партии"), color = Palette.Gold)
            }
            if (session.hasLoadedGames && session.games.isEmpty()) Text(lobbyText("No games yet.", "Партий пока нет."))
            for (room in session.games.sortedBy { if (it.status == "running") 0 else if (it.status == "waiting") 1 else 2 }) {
                val variant = maps.firstOrNull { it.id == room.state.variant }?.let(::lobbyMapName) ?: room.state.variant
                TextButton({ session.open(room) }, Modifier.fillMaxWidth().testTag("friends:open"), enabled = !session.busy) {
                    Text("$variant · ${powerName(room.state.human)} · ${expandedRoomStatus(room)}")
                }
            }
            TextButton({ settingsOpen = !settingsOpen }) {
                Text(lobbyText("Connection settings", "Настройки подключения"))
            }
            if (settingsOpen) Glass(Modifier.fillMaxWidth(), shape = HudGrid.shape, blockMap = false) {
                Column(
                    Modifier.padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(lobbyText("Settings", "Настройки"), color = Palette.Gold)
                    GlassButton(
                        lobbyText("Refresh", "Обновить"),
                        { if (!session.busy) session.refresh() },
                        Modifier.fillMaxWidth(),
                    )
                    if (onServerSettings != null) {
                        GlassButton(
                            lobbyText("Server", "Сервер"),
                            onServerSettings,
                            Modifier.fillMaxWidth(),
                        )
                    } else if (!session.canCreate) {
                        GlassButton(
                            lobbyText("Installation fingerprint", "Отпечаток установки"),
                            { if (!session.busy) scope.launch { fingerprint = session.hostedFingerprint() } },
                            Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            fingerprint?.let {
                Text(lobbyText("Send this fingerprint to the server owner for permission to create rooms. Joining needs no approval.",
                    "Передайте отпечаток владельцу сервера, чтобы получить разрешение на создание комнат. Для входа разрешение не нужно."))
                SelectionContainer { Text(it) }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 820.dp && choice == null && !creating) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        actionsContent()
                    }
                    Glass(
                        Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp),
                        blockMap = false,
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            gamesAndSettingsContent()
                        }
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    actionsContent()
                    if (choice != null) {
                        val previewMap = maps.firstOrNull { it.id == choice.variant }
                        val previewPower = nation?.takeIf { it in choice.available }
                            ?: choice.available.singleOrNull() ?: choice.available.firstOrNull()
                        Text(
                            previewMap?.let(::lobbyMapName) ?: choice.variant,
                            color = Palette.Text,
                        )
                        if (choice.phaseMinutes != 0) Text(phaseDuration(choice.phaseMinutes))
                        if (choice.inviteOnly) {
                            Text(
                                inviteRules(choice.phaseMinutes), color = Palette.Text2, style = HudText.small,
                            )
                            if (parsed.pass == null) {
                                Text(
                                    lobbyText(
                                        "Chat is encrypted. You can compare safety codes outside the game.",
                                        "Чат зашифрован. При желании сверьте коды безопасности вне игры.",
                                    ),
                                    color = Palette.Text2,
                                    style = HudText.small,
                                )
                            }
                        }
                        if (choice.available.isEmpty()) {
                            Text(lobbyText("No free powers.", "Нет свободных держав."))
                        } else {
                            val canJoinInvite = !choice.inviteOnly || !hasDot || parsed.pass != null
                            val joinControls: @Composable () -> Unit = {
                                Text(lobbyText("Your power", "Ваша держава"))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for (seat in choice.available) {
                                        FilterChip(
                                            selected = nation == seat,
                                            onClick = { nation = seat },
                                            enabled = !session.busy,
                                            label = { Text(powerName(seat)) },
                                            modifier = Modifier.testTag("expanded:join-nation:$seat"),
                                        )
                                    }
                                }
                                GoldButton(
                                    lobbyText("Join", "Войти"),
                                    {
                                        if (nation != null && nation in choice.available && canJoinInvite) {
                                            if (choice.inviteOnly) session.join(parsed.code, nation, parsed.pass)
                                            else session.join(parsed.code, nation)
                                        }
                                    },
                                    Modifier.testTag("expanded:join"),
                                    enabled = !session.busy && nation in choice.available && canJoinInvite,
                                )
                            }
                            BoxWithConstraints(Modifier.fillMaxWidth()) {
                                val halfWidth = (maxWidth - 8.dp) / 2
                                if (maxWidth >= 440.dp && previewMap != null && previewPower != null) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        PowerPreview(
                                            previewMap,
                                            previewPower,
                                            180.dp,
                                            Modifier.width(halfWidth),
                                        )
                                        Column(
                                            Modifier.width(halfWidth),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            joinControls()
                                        }
                                    }
                                } else {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (previewMap != null && previewPower != null) {
                                            PowerPreview(
                                                previewMap,
                                                previewPower,
                                                180.dp,
                                                Modifier.fillMaxWidth(),
                                            )
                                        }
                                        joinControls()
                                    }
                                }
                            }
                        }
                    } else {
                        gamesAndSettingsContent()
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayHostHelp(loadCode: suspend () -> String?, copyCode: ((String) -> Boolean)?) {
    var expanded by remember { mutableStateOf(false) }
    TextButton({ expanded = !expanded }, Modifier.testTag("expanded:host-help")) {
        Text(lobbyText("How do I create a room?", "Как создать комнату?"))
    }
    if (!expanded) return

    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf<String?>(null) }
    var reading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf<Boolean?>(null) }
    Text(lobbyText(
        "You can join a room with an invitation. To create rooms, send your installation code to the closed test organizer.",
        "Войти в комнату можно сразу по приглашению. Чтобы создавать комнаты, передайте код установки организатору закрытого теста.",
    ))
    val installationCode = code
    if (installationCode == null) {
        TextButton({
            reading = true
            scope.launch {
                try {
                    code = loadCode()?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
                    failed = code == null
                } finally {
                    reading = false
                }
            }
        }, Modifier.testTag("expanded:show-installation-code"), enabled = !reading) {
            Text(lobbyText("Show installation code", "Показать код установки"))
        }
        if (failed) Text(lobbyText("Could not read the installation code. Try again.", "Не удалось прочитать код установки. Повторите попытку."))
    } else {
        SelectionContainer { Text(installationCode, Modifier.testTag("expanded:installation-code")) }
        if (copyCode != null) {
            TextButton({ copied = copyCode(installationCode) }, Modifier.testTag("expanded:copy-installation-code")) {
                Text(if (copied == true) lobbyText("Copied", "Скопировано") else lobbyText("Copy installation code", "Скопировать код установки"))
            }
            if (copied == false) Text(lobbyText("Could not copy. Select the code and copy it.", "Не удалось скопировать. Выделите код и скопируйте его."))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExpandedWaiting(session: FriendsSession, room: Snapshot) {
    var confirmCancel by remember(room.id) { mutableStateOf(false) }
    val table = room.table
    if (table == null) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(expandedRoomStatus(room))
            InviteCode(room)
            PlayerReadiness(room)
            if (room.status == "waiting" && room.seat == 0) {
                GoldButton(
                    lobbyText("Start with bots", "Начать с ботами"),
                    session::startNow,
                    Modifier.testTag("expanded:start"),
                    enabled = !session.busy,
                )
            }
            if (room.seat == 0 && room.status in setOf("waiting", "expired")) {
                TextButton(onClick = {
                    if (confirmCancel) session.cancelInvite()
                    confirmCancel = !confirmCancel
                }, enabled = !session.busy) {
                    Text(if (confirmCancel) lobbyText("Confirm cancellation", "Подтвердить отмену")
                    else lobbyText("Cancel invitation", "Отменить приглашение"))
                }
            }
            TextButton(session::lobby) { Text(lobbyText("My games", "Мои партии")) }
        }
    } else {
        val mine = room.state.human
        val waitingDetails: @Composable () -> Unit = {
            Text(phaseDuration(room.phaseMinutes) + lobbyText(" per phase", " на фазу") + " · " +
                lobbyText("Host", "Ведущий") + " — " + powerName(table.host), Modifier.testTag("expanded:host"))
            Text(lobbyText("Players", "Игроки") + " · " + room.people.size, color = Palette.Gold)
            for (player in room.people) {
                val isHost = player == table.host
                val status = when {
                    room.status == "running" && player in room.confirmed -> " · " + lobbyText("Ready", "Готов")
                    room.status == "running" -> " · " + lobbyText("Pending", "Ждём")
                    player == mine -> " · " + lobbyText("You", "Вы")
                    else -> ""
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(powerName(player) + status, Modifier.weight(1f).testTag("expanded:player:$player"))
                    if (room.host && !isHost && player != mine && room.status == "waiting") {
                        TextButton(
                            { session.control("host", player) },
                            Modifier.testTag("expanded:transfer-host:$player"),
                            enabled = !session.busy && !session.hasUnconfirmedOrders && !session.submittingOrders,
                        ) { Text(lobbyText("Make host", "Передать роль")) }
                    }
                }
            }
            if (room.status == "waiting" && session.canReportWaitingPlayers && room.people.size > 1) {
                WaitingPlayerReport(session, room)
            }
            if (room.available.isNotEmpty()) {
                Text(lobbyText("Bots at start", "Боты при старте") + " · " + room.available.size, color = Palette.Gold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    for (seat in room.available) {
                        Text(powerName(seat), Modifier.testTag("expanded:future-bot:$seat"), color = Palette.Text2)
                    }
                }
            }
        }
        val waitingActions: @Composable () -> Unit = {
            if (room.status == "waiting") {
                if (room.host) {
                    GoldButton(
                        lobbyText("Start", "Начать"),
                        session::startNow,
                        Modifier.fillMaxWidth().testTag("expanded:start"),
                        enabled = !session.busy && room.people.size >= 2,
                    )
                    if (room.people.size < 2) {
                        Text(lobbyText("At least 2 players are needed to start.", "Для начала нужно не меньше 2 игроков."))
                    }
                } else {
                    Text(lobbyText("Only the host can start the game.", "Ждём, когда ведущий начнёт партию."))
                }
            }
            if (room.host && room.status in setOf("waiting", "expired")) {
                TextButton(onClick = {
                    if (confirmCancel) session.cancelInvite()
                    confirmCancel = !confirmCancel
                }, enabled = !session.busy) {
                    Text(if (confirmCancel) lobbyText("Confirm cancellation", "Подтвердить отмену")
                    else lobbyText("Cancel invitation", "Отменить приглашение"))
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 820.dp) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(expandedRoomStatus(room))
                        TableInvite(session, room)
                        waitingActions()
                        TextButton(session::lobby) { Text(lobbyText("My games", "Мои партии")) }
                    }
                    Glass(
                        Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp),
                        blockMap = false,
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            waitingDetails()
                        }
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(expandedRoomStatus(room))
                    TableInvite(session, room)
                    waitingDetails()
                    waitingActions()
                    TextButton(session::lobby) { Text(lobbyText("My games", "Мои партии")) }
                }
            }
        }
    }
}

@Composable
internal fun ExpandedGameStatus(session: FriendsSession, room: Snapshot, chat: @Composable () -> Unit) {
    var details by remember(room.id) { mutableStateOf(false) }
    var now by remember(room.deadline) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(room.deadline, room.status, room.table?.paused) {
        while (room.status == "running" && room.deadline > 0L && now < room.deadline) {
            delay(1000L)
            now = System.currentTimeMillis()
        }
    }
    val table = room.table
    val running = room.status == "running"
    val pausedNow = table != null && (table.paused.isNotEmpty() || room.paused)
    val timer = if (running && room.deadline > 0L && !pausedNow) {
        countdown(((room.deadline - now + 999L) / 1000L).coerceAtLeast(0L))
    } else {
        null
    }
    val voters = table?.active ?: room.people
    val count = "${voters.count { it in room.confirmed }}/${voters.size}"
    val ready = if (running) count + " " + lobbyText("ready", "готовы") else null
    val label = if (room.inviteCode.isEmpty()) lobbyText("Players", "Игроки") else lobbyText("Players and code", "Игроки и код")
    val statusHint = when {
        table == null -> null
        pausedNow -> lobbyText("Paused", "Пауза")
        table.vote.isNotEmpty() -> lobbyText("Vote in progress", "Идёт голосование")
        room.delegated || room.state.human in table.bots -> lobbyText("Bot controls your power", "Вашей державой управляет бот")
        else -> null
    }
    val description = listOfNotNull(label, timer ?: statusHint, ready).joinToString(" · ")
    if (table == null) {
        // Legacy layout: keep the map clear. On a short screen the clock gets priority over the readiness count.
        BoxWithConstraints(Modifier.testTag("friends:status")) {
            val fontScale = LocalDensity.current.fontScale
            val timerWidth = if (timer != null && timer.length > 5) 70.dp else 46.dp
            val showCount = running && maxWidth >= 46.dp + (timerWidth + 38.dp) * fontScale
            Glass(Modifier.fillMaxWidth(), shape = HudGrid.shape) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = HudGrid.ROW).padding(horizontal = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIconView(AppIcon.People, Palette.Text, Modifier.size(HudGrid.ICON))
                    if (timer != null) {
                        Text(timer, color = Palette.Gold, style = HudText.bodyBold, maxLines = 1,
                            modifier = Modifier.testTag("expanded:countdown"))
                        if (showCount) Text(count, style = HudText.small, maxLines = 1)
                    } else {
                        Text(lobbyText("Players", "Игроки"), color = Palette.Gold, style = HudText.small, maxLines = 1)
                    }
                }
                Box(
                    Modifier.matchParentSize().clickable(role = Role.Button) { details = true }
                        .semantics { contentDescription = description }
                        .testTag("expanded:details"),
                )
            }
        }
    } else {
        val portrait = LocalPortraitHud.current
        Row(
            (if (portrait) Modifier.fillMaxWidth() else Modifier.widthIn(min = 110.dp, max = 160.dp))
                .heightIn(min = 48.dp)
                .testTag("friends:status"),
            horizontalArrangement = if (portrait) Arrangement.spacedBy(6.dp) else Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Glass(Modifier.weight(1f).heightIn(min = 48.dp).clickable(role = Role.Button) { details = true }
                .semantics { contentDescription = description }
                .testTag("expanded:details"), shape = HudGrid.shape) {
                Row(
                    Modifier
                        .heightIn(min = 48.dp)
                        .then(if (portrait) Modifier.fillMaxWidth().padding(horizontal = 10.dp) else Modifier.padding(horizontal = 6.dp)),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, if (portrait) Alignment.Start else Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (portrait) {
                        Row(
                            Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AppIconView(AppIcon.People, Palette.Text, Modifier.size(HudGrid.ICON))
                            if (timer != null) {
                                Text(timer, color = Palette.Gold, style = HudText.bodyBold, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("expanded:countdown"))
                            } else if (pausedNow) {
                                Text(lobbyText("Paused", "Пауза"), color = Palette.Gold, style = HudText.small, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            } else {
                                Text(lobbyText("Players", "Игроки"), color = Palette.Gold, style = HudText.small, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (ready != null) {
                            Text(ready, color = Palette.Text2, style = HudText.small, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                    } else {
                        AppIconView(AppIcon.People, Palette.Text, Modifier.size(HudGrid.ICON))
                        if (timer != null) {
                            Text(timer, color = Palette.Gold, style = HudText.bodyBold, maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false).testTag("expanded:countdown"))
                        } else if (pausedNow) {
                            Text(lobbyText("Paused", "Пауза"), color = Palette.Gold, style = HudText.small, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        } else {
                            Text(lobbyText("Players", "Игроки"), color = Palette.Gold, style = HudText.small, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        }
                    }
                }
            }
            Glass(Modifier.sizeIn(minWidth = HudGrid.ROW, minHeight = HudGrid.ROW), shape = HudGrid.shape) { chat() }
        }
    }
    if (details) {
        Dialog(onDismissRequest = { details = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Glass(Modifier.padding(12.dp).widthIn(max = 480.dp).fillMaxWidth(), high = true) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    if (table == null) {
                        SheetHeader(label, { details = false }, trailing = { chat() })
                    } else {
                        SheetHeader(label, { details = false }, trailing = {})
                    }
                    Column(
                        Modifier.heightIn(max = if (table == null) 260.dp else 480.dp)
                            .verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (timer != null && ready != null) {
                            Text("$timer · $ready", color = Palette.Gold)
                        } else if (pausedNow) {
                            Text(lobbyText("Paused", "Пауза") + (ready?.let { " · $it" } ?: ""), color = Palette.Gold)
                        } else if (ready != null) {
                            Text(ready, color = Palette.Gold)
                        }
                        if (table == null) {
                            InviteCode(room)
                            PlayerReadiness(room)
                        } else {
                            TablePlayerGroups(room)
                            TableControls(session, room)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TableNotice(session: FriendsSession, room: Snapshot) {
    val table = room.table ?: return
    if (room.status != "running") return
    val mine = room.state.human
    val delegated = room.delegated || mine in table.bots
    val pausedNow = table.paused.isNotEmpty() || room.paused
    val voting = table.vote.isNotEmpty()
    val eliminated = room.people.isNotEmpty() && (table.active + table.bots).isNotEmpty() && mine !in table.active && mine !in table.bots
    if (table.missed <= 0 && !delegated && !pausedNow && !voting && !eliminated) return
    Glass(Modifier.fillMaxWidth().testTag("expanded:notice"), shape = HudGrid.shape, high = true) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when (table.paused) {
                "empty" -> Text(lobbyText("Game paused: players are absent. Any alive player can resume.", "Игра на паузе: игроков нет. Вернитесь, чтобы продолжить."), color = Palette.Gold)
                "vote" -> Text(lobbyText("Game paused by vote. An active player can resume.", "Игра на паузе по голосованию. Активный игрок может продолжить."), color = Palette.Gold, modifier = Modifier.testTag("expanded:notice-paused"))
                "watch" -> Text(lobbyText("Game paused. Eliminated players can watch one phase.", "Игра на паузе. Выбывшие могут посмотреть одну фазу."), color = Palette.Gold, modifier = Modifier.testTag("expanded:notice-paused"))
                else -> if (pausedNow) Text(lobbyText("Game paused.", "Игра на паузе."), color = Palette.Gold)
            }
            if (delegated && !pausedNow) {
                if (mine in table.returning) {
                    Text(lobbyText("A bot controls your power. You will return next phase.", "Вашей державой управляет бот. Вы вернётесь в следующей фазе."))
                } else {
                    Text(lobbyText("A bot controls your power. Tap Return to take it back next phase.", "Вашей державой управляет бот. Нажмите «Вернуть», чтобы вернуться в следующей фазе."))
                }
            }
            if (eliminated && table.paused != "watch") {
                Text(lobbyText("You are eliminated and are watching the game.", "Вы выбыли и наблюдаете за игрой."))
            }
            if (!delegated && !pausedNow && !eliminated && table.missed == table.limit - 1) {
                Text(if (table.active.size == 1) lobbyText("Miss one more movement turn and the game pauses.", "Ещё один пропуск хода — и игра встанет на паузу.")
                    else lobbyText("Miss one more movement turn and a bot takes over.", "Ещё один пропуск хода — и вашу державу возьмёт бот."), color = Palette.Gold, modifier = Modifier.testTag("expanded:notice-last-chance"))
            } else if (!delegated && !pausedNow && table.missed == 1) {
                Text(lobbyText("You missed a phase. Submit your orders on time to avoid a bot.", "Вы пропустили фазу. Отправляйте приказы вовремя, чтобы избежать бота."), modifier = Modifier.testTag("expanded:notice-missed"))
            } else if (!delegated && !pausedNow && table.missed > 0) {
                Text(lobbyText("You have missed phases. Submit your orders on time to avoid a bot.", "Вы пропустили фазы. Отправляйте приказы вовремя, чтобы избежать бота."))
            }
            if (pausedNow || voting || delegated) TableControls(session, room)
        }
    }
}

@Composable
private fun TablePlayerGroups(room: Snapshot) {
    val table = room.table ?: return
    val mine = room.state.human
    Text(lobbyText("Active players", "Активные игроки"), color = Palette.Gold)
    for (player in table.active) TablePlayerLine(room, table, player, "")
    if (table.computer.isNotEmpty()) {
        Text(lobbyText("Bots", "Боты") + " · " + table.computer.size, color = Palette.Gold)
        for (country in table.computer) Text(powerName(country), Modifier.testTag("expanded:bot:$country"))
    }
    if (table.bots.isNotEmpty()) {
        Text(lobbyText("Temporary bots", "Временно играет бот"), color = Palette.Gold)
        for (player in table.bots) {
            val suffix = if (player in table.returning) " · " + lobbyText("Returning next phase", "Вернётся в следующей фазе") else ""
            TablePlayerLine(room, table, player, suffix)
        }
    }
    val eliminated = room.people.filter { it !in table.active && it !in table.bots }
    if (eliminated.isNotEmpty()) {
        Text(lobbyText("Eliminated", "Выбывшие"), color = Palette.Gold)
        for (player in eliminated) TablePlayerLine(room, table, player, " · " + lobbyText("Watching", "Наблюдает"))
    }
    if (mine in table.returning) {
        Text(lobbyText("You will return next phase.", "Вы вернётесь в следующей фазе."))
    }
}

@Composable
private fun TablePlayerLine(room: Snapshot, table: TableState, player: String, suffix: String) {
    val readiness = when {
        room.status != "running" || player !in table.active -> ""
        player in room.confirmed -> " · " + lobbyText("Ready", "Готов")
        else -> " · " + lobbyText("Pending", "Ждём")
    }
    val host = if (player == table.host) " · " + lobbyText("Host", "Ведущий") else ""
    Text(powerName(player) + host + readiness + suffix, Modifier.testTag("expanded:player:$player"))
}

@Composable
private fun TableControls(session: FriendsSession, room: Snapshot) {
    if (room.status != "running") return
    val table = room.table ?: return
    val mine = room.state.human
    var confirmDelegate by remember(room.id, mine) { mutableStateOf(false) }
    val enabled = !session.busy && !session.hasUnconfirmedOrders && !session.submittingOrders
    val isActive = mine in table.active
    val isBot = mine in table.bots
    val eliminated = room.people.isNotEmpty() && (table.active + table.bots).isNotEmpty() && !isActive && !isBot
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (table.paused == "empty" && (isActive || isBot)) {
            GoldButton(lobbyText("Resume", "Продолжить"), { session.control("resume") },
                Modifier.fillMaxWidth().testTag("expanded:resume"), enabled = enabled)
        }
        if (table.paused == "vote" && isActive) {
            GoldButton(lobbyText("Resume", "Продолжить"), { session.control("resume") },
                Modifier.fillMaxWidth().testTag("expanded:resume"), enabled = enabled)
        }
        if (table.paused == "watch") {
            GoldButton(lobbyText("Watch one phase", "Смотреть одну фазу"), { session.control("watch") },
                Modifier.fillMaxWidth().testTag("expanded:watch"), enabled = enabled)
        }
        if (table.vote.isNotEmpty()) {
            if (isActive) {
                val voteLabel = if (table.vote == "draw") lobbyText("Draw", "Ничья") else lobbyText("Pause", "Пауза")
                Text(lobbyText("Vote in progress", "Идёт голосование") + ": $voteLabel · ${table.agreed.size}/${table.active.size}")
                if (mine in table.agreed) {
                    Text(lobbyText("You agreed.", "Вы согласились."))
                } else {
                    GoldButton(lobbyText("Agree", "Согласиться"), { session.control(table.vote) },
                        Modifier.fillMaxWidth().testTag("expanded:vote-agree"), enabled = enabled)
                }
                TextButton({ session.control("reject") }, Modifier.testTag("expanded:reject"), enabled = enabled) {
                    Text(lobbyText("Reject vote", "Отклонить голосование"))
                }
            }
        } else if (table.paused.isEmpty() && isActive && !eliminated) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton({ session.control("pause") }, Modifier.testTag("expanded:pause"), enabled = enabled) {
                    Text(lobbyText("Pause", "Пауза"))
                }
                TextButton({ session.control("draw") }, Modifier.testTag("expanded:draw"), enabled = enabled) {
                    Text(lobbyText("Draw", "Ничья"))
                }
            }
        }
        if (isBot && !room.paused) {
            if (mine in table.returning) {
                Text(lobbyText("You will return next phase.", "Вы вернётесь в следующей фазе."))
            } else {
                GoldButton(lobbyText("Return", "Вернуть"), { session.control("return") },
                    Modifier.fillMaxWidth().testTag("expanded:return"), enabled = enabled)
            }
        } else if (isActive && table.paused.isEmpty()) {
            if (!confirmDelegate) {
                TextButton({ confirmDelegate = true }, Modifier.testTag("expanded:delegate"), enabled = enabled) {
                    Text(lobbyText("Delegate to bot", "Передать боту"))
                }
            } else {
                Text(lobbyText("Hand your power to a bot?", "Передать вашу державу боту?"))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GoldButton(lobbyText("Confirm delegation", "Подтвердить передачу"), { session.control("delegate") },
                        Modifier.testTag("expanded:confirm-delegate"), enabled = enabled)
                    TextButton({ confirmDelegate = false }, enabled = enabled) {
                        Text(lobbyText("Cancel", "Отмена"))
                    }
                }
            }
        }
    }
}

@Composable
private fun InviteCode(room: Snapshot) {
    val code = room.inviteCode.ifEmpty { room.code }
    if (code.isNotEmpty()) {
        Text(lobbyText("Paste invitation", "Вставьте приглашение"))
        SelectionContainer { Text(code, Modifier.testTag("expanded:invite-code")) }
    }
}

@Composable
private fun PlayerReadiness(room: Snapshot) {
    for (player in room.people) {
        val status = when {
            room.status != "running" -> ""
            player in room.confirmed -> " · " + lobbyText("Ready", "Готов")
            else -> " · " + lobbyText("Pending", "Ждём")
        }
        Text(powerName(player) + status, Modifier.testTag("expanded:player:$player"))
    }
}

internal fun lobbyMapName(variant: VariantDto): String =
    if (Locale.getDefault().language == "ru") variant.nameRu.takeIf { it.isNotBlank() } ?: variant.name else variant.name

internal fun lobbyText(english: String, russian: String): String =
    if (Locale.getDefault().language == "ru") russian else english

internal fun phaseDuration(minutes: Int): String = when (minutes) {
    1 -> lobbyText("1 min", "1 мин")
    5 -> lobbyText("5 min", "5 мин")
    60 -> lobbyText("1 hour", "1 час")
    720 -> lobbyText("12 hours", "12 часов")
    1440 -> lobbyText("24 hours", "24 часа")
    else -> "$minutes"
}

private fun countdown(seconds: Long): String = if (seconds >= 3600L) {
    String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600L, seconds / 60L % 60L, seconds % 60L)
} else {
    String.format(Locale.ROOT, "%02d:%02d", seconds / 60L, seconds % 60L)
}

private fun expandedRoomStatus(room: Snapshot): String {
    val table = room.table
    return when (room.status) {
        "waiting" -> lobbyText("Waiting for players", "Ждём игроков")
        "running" -> {
            val mine = room.state.human
            when {
                table == null -> lobbyText("In progress", "В игре")
                table.paused.isNotEmpty() || room.paused -> lobbyText("Paused", "Пауза")
                room.delegated || mine in table.bots -> lobbyText("Bot controls your power", "Вашей державой управляет бот")
                mine !in table.active && mine !in table.bots && room.people.isNotEmpty() &&
                    (table.active + table.bots).isNotEmpty() -> lobbyText("Eliminated · watching", "Выбыли · наблюдаете")
                room.editable || mine !in room.confirmed -> lobbyText("Your turn", "Ваш ход")
                else -> lobbyText("In progress", "В игре")
            }
        }
        "finished" -> lobbyText("Finished", "Завершена")
        "expired" -> lobbyText("Invitation expired", "Приглашение просрочено")
        else -> lobbyText("Invitation cancelled", "Приглашение отменено")
    }
}
