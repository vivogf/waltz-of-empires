package io.github.ray.greatpowers.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.InvitationActivity
import io.github.ray.greatpowers.LocalCopyInvite
import io.github.ray.greatpowers.TableNotice
import io.github.ray.greatpowers.needsNotice
import io.github.ray.greatpowers.ExpandedGameStatus
import io.github.ray.greatpowers.ExpandedLobby
import io.github.ray.greatpowers.ExpandedWaiting
import io.github.ray.greatpowers.FriendsChatEntry
import io.github.ray.greatpowers.TableChatDialog
import io.github.ray.greatpowers.FriendsSession
import io.github.ray.greatpowers.LobbyProblem
import io.github.ray.greatpowers.Snapshot
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.Glass
import io.github.ray.greatpowers.shared.ui.GlassButton
import io.github.ray.greatpowers.shared.ui.GlassCard
import io.github.ray.greatpowers.shared.ui.GoldButton
import io.github.ray.greatpowers.shared.ui.HomeBackdrop
import io.github.ray.greatpowers.shared.ui.Overlay
import io.github.ray.greatpowers.shared.ui.Palette
import io.github.ray.greatpowers.shared.ui.SheetHeader
import io.github.ray.greatpowers.shared.ui.powerName
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
internal fun DesktopLobby(session: FriendsSession, navigator: AppNavigator, chatForeground: Boolean = true) {
    LaunchedEffect(session) { session.poll() }
    val room = session.room
    InvitationActivity(session, chatForeground)
    val board = session.board
    val navigation by navigator.nav.collectAsState()
    if (room != null && board != null) {
        val results by board.results.collectAsState()
        val chat: @Composable () -> Unit = { FriendsChatEntry(session, foreground = chatForeground) }
        val showStatus = when {
            room.expanded -> room.needsNotice || session.server == null || session.problem != null || session.hasUnconfirmedOrders || session.disconnected
            else -> (results == null && !room.state.finished) || session.chatPeers().isNotEmpty()
        }
        GamePlayScreen(
            board,
            Modifier.fillMaxSize(),
            onHome = session::lobby,
            onNewGame = session::lobby,
            onRules = navigator::openRules,
            onSettings = { navigator.push(Overlay.Settings) },
            menuOpen = Overlay.Menu in navigation.overlays,
            onMenuOpen = { if (it) navigator.push(Overlay.Menu) else navigator.close(Overlay.Menu) },
            scoresOpen = Overlay.Scores in navigation.overlays,
            onScoresOpen = { if (it) navigator.push(Overlay.Scores) else navigator.close(Overlay.Scores) },
            readyEnabled = room.editable && !session.busy && !session.hasUnconfirmedOrders && !session.submittingOrders,
            topAction = if (room.expanded) {
                { ExpandedGameStatus(session, room, chat) }
            } else null,
            panelHeader = if (!showStatus) null else {
                {
                    Glass(Modifier.testTag(if (room.expanded) "friends:warning" else "friends:status")) {
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (!room.expanded && results == null && !room.state.finished) {
                                Text(roomStatus(room), color = Palette.Gold)
                            }
                            if (room.expanded || (results == null && !room.state.finished)) Problem(session)
                            if (room.needsNotice) TableNotice(session, room)
                            if (!room.expanded) chat()
                        }
                    }
                }
            },
        )
        TableChatDialog(session, room, foreground = chatForeground)
        return
    }
    Box(Modifier.fillMaxSize()) {
        HomeBackdrop(variant = "classical", state = null)
        BoxWithConstraints(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
            val cardMaxWidth = if (maxWidth >= 900.dp) 1040.dp else 640.dp
            GlassCard(Modifier.widthIn(max = cardMaxWidth).fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SheetHeader(tr("Online games", "Сетевые партии"), onBack = {
                        if (room == null) navigator.setMode(AppMode.Home) else session.lobby()
                    })
                    Column(
                        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (session.server == null) {
                            Text(tr("Could not read the saved connection settings.", "Не удалось прочитать настройки подключения."))
                        } else if (room == null) {
                            if (session.canExpand) ExpandedLobby(session) else LobbyList(session)
                        } else if (room.expanded) androidx.compose.runtime.CompositionLocalProvider(
                                LocalCopyInvite provides { value -> runCatching { java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(value), null) }.isSuccess },
                            ) { ExpandedWaiting(session, room) }
                        else WaitingRoom(session, room)
                        Problem(session)
                    }
                }
            }
        }
    }
}

@Composable
private fun LobbyList(session: FriendsSession) {
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var fingerprint by remember { mutableStateOf<String?>(null) }
    var fingerprintFailed by remember { mutableStateOf(false) }
    OutlinedTextField(
        code,
        onValueChange = { code = it.trim().uppercase(Locale.ROOT).take(8) },
        label = { Text(tr("Invitation code", "Код приглашения")) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("friends:code"),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GoldButton(
            tr("Join", "Войти"),
            { session.join(code) },
            Modifier.testTag("friends:join"),
            enabled = !session.busy && code.matches(Regex("[A-Z2-7]{8}")),
        )
        TextButton(session::refresh, Modifier.testTag("friends:refresh"), enabled = !session.busy) {
            Text(tr("Refresh", "Обновить"))
        }
    }
    if (session.canCreate) {
        GoldButton(tr("Invite a friend", "Пригласить друга"), session::create, Modifier.testTag("friends:create"), enabled = !session.busy)
    } else {
        GlassButton(tr("Show installation fingerprint", "Показать отпечаток установки"), {
            scope.launch {
                fingerprint = session.hostedFingerprint()
                fingerprintFailed = fingerprint == null
            }
        }, Modifier.testTag("friends:fingerprint"))
    }
    fingerprint?.let {
        Text(tr("Send this fingerprint to the server owner to enable invites.",
            "Передайте отпечаток владельцу сервера, чтобы он разрешил приглашения."))
        SelectionContainer { Text(it, modifier = Modifier.testTag("friends:fingerprint-value")) }
    }
    if (fingerprintFailed) Text(tr("Could not read or save the installation key.", "Не удалось прочитать или сохранить ключ установки."))
    if (session.loadingGames && session.games.isEmpty()) CircularProgressIndicator()
    if (session.hasLoadedGames && session.games.isEmpty()) Text(tr("No games yet.", "Партий пока нет."))
    session.games.forEach { game ->
        TextButton({ session.open(game) }, Modifier.fillMaxWidth().testTag("friends:open"), enabled = !session.busy) {
            Text(powerName(game.state.human) + " · " + roomStatus(game))
        }
    }
}

@Composable
private fun WaitingRoom(session: FriendsSession, room: Snapshot) {
    var confirmCancel by remember(room.id) { mutableStateOf(false) }
    Text(roomStatus(room), color = Palette.Gold)
    if (room.status == "waiting") {
        Text(tr("Send this code to your friend.", "Передайте этот код другу."))
        SelectionContainer {
            Text(room.code, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.testTag("friends:invite"))
        }
        Text(tr("Expires ", "Действует до ") + formatTime(room.expiresAt))
    }
    if (room.status == "waiting" || room.status == "expired") {
        TextButton(onClick = {
            if (confirmCancel) session.cancelInvite()
            confirmCancel = !confirmCancel
        }, enabled = !session.busy) {
            Text(if (confirmCancel) tr("Confirm cancellation", "Подтвердить отмену") else tr("Cancel invitation", "Отменить приглашение"))
        }
    }
    GlassButton(tr("My games", "Мои партии"), session::lobby)
}

@Composable
private fun Problem(session: FriendsSession) {
    val conflict = session.hasConflictingDraft
    val problem = session.problem
    val message = when (problem) {
        LobbyProblem.JOIN_CODE -> tr("This code is invalid, expired or already used.", "Код неверный, просрочен или уже использован.")
        LobbyProblem.CANCEL_STARTED -> tr("Your friend has already joined.", "Друг уже вошёл в партию.")
        LobbyProblem.AUTH -> tr("The server rejected this installation key.", "Сервер отклонил ключ установки.")
        LobbyProblem.TLS -> tr("Could not verify the server certificate.", "Не удалось проверить сертификат сервера.")
        LobbyProblem.OFFLINE -> tr("Could not reach the server.", "Нет связи с сервером.")
        LobbyProblem.REQUEST_UNCONFIRMED -> tr("The server did not confirm the request. Check your games before retrying.",
            "Сервер не подтвердил запрос. Перед повтором проверьте список партий.")
        LobbyProblem.ROOM_UNAVAILABLE -> tr("This game is unavailable.", "Партия недоступна.")
        LobbyProblem.RATE_LIMITED -> tr("Too many requests. Wait and try again.", "Слишком много запросов. Подождите и повторите попытку.")
        LobbyProblem.WAITING_ROOMS -> tr("You already have two games waiting for players. Start or cancel one in My games.",
            "У вас уже две партии ждут игроков. Начните или отмените одну в «Мои партии».")
        LobbyProblem.SERVER_UNAVAILABLE -> tr("The server could not process the request.", "Сервер не смог выполнить запрос.")
        LobbyProblem.PENDING_SAVE -> tr("Orders could not be saved. They were not sent.", "Не удалось сохранить приказы. Они не отправлены.")
        LobbyProblem.TURN_CHANGED -> tr("The phase changed. Refresh the game.", "Фаза изменилась. Обновите партию.")
        LobbyProblem.ORDERS_REJECTED -> tr("The server rejected these orders.", "Сервер отклонил приказы.")
        LobbyProblem.CREATE_DISABLED -> tr("The server owner has not enabled invites for this installation.",
            "Владелец сервера ещё не разрешил приглашения с этой установки.")
        LobbyProblem.CREATE_PENDING -> tr("Confirm the previous invitation before creating another.",
            "Подтвердите предыдущее приглашение перед созданием нового.")
        LobbyProblem.NATION_TAKEN -> tr("That country was just taken. Choose another.",
            "Эту страну только что заняли. Выберите другую.")
        LobbyProblem.ROOMS_FULL -> tr("The server has no free rooms. Try again later.",
            "На сервере нет свободных комнат. Попробуйте позже.")
        LobbyProblem.STORAGE -> tr("Could not save the invitation on this device. You did not join.",
            "Не удалось сохранить приглашение на этом устройстве. Вход не выполнен.")
        null -> null
    }
    if (conflict) {
        Text(
            tr("Earlier orders are awaiting confirmation. The new orders shown here were not sent.",
                "Прежние приказы ждут подтверждения. Новые приказы на экране не отправлены."),
            modifier = Modifier.testTag("friends:order-conflict"),
        )
    }
    if (message != null && (!conflict || problem != LobbyProblem.REQUEST_UNCONFIRMED)) {
        Text(message, modifier = Modifier.testTag("friends:problem"))
    }
    if (problem == LobbyProblem.WAITING_ROOMS) {
        GlassButton(tr("My games", "Мои партии"), session::lobby, Modifier.testTag("friends:my-games"))
    }
    if (session.hasUnconfirmedOrders) {
        val retry = if (conflict) tr("Retry earlier orders", "Повторить прежние приказы")
            else tr("Retry orders", "Повторить отправку")
        GoldButton(retry, session::retry, Modifier.testTag("friends:retry"),
            enabled = !session.busy && !session.submittingOrders)
    }
}

private fun roomStatus(room: Snapshot) = when (room.status) {
    "waiting" -> tr("Waiting for your friend", "Ждём друга")
    "expired" -> tr("Invitation expired", "Приглашение просрочено")
    "cancelled" -> tr("Invitation cancelled", "Приглашение отменено")
    "finished" -> tr("Game finished", "Партия завершена")
    else -> if (room.opponentReady) tr("Your friend is ready", "Друг готов") else tr("Your friend is planning", "Друг планирует ход")
}

private fun formatTime(millis: Long): String = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
    .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(millis))

private fun tr(english: String, russian: String) = if (Locale.getDefault().language == "ru") russian else english
