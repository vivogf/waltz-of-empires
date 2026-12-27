package io.github.ray.greatpowers

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.ray.greatpowers.shared.ui.GlassButton
import io.github.ray.greatpowers.shared.ui.GoldButton
import io.github.ray.greatpowers.shared.ui.HudGrid
import io.github.ray.greatpowers.shared.ui.HudText
import io.github.ray.greatpowers.shared.ui.Palette
import kotlinx.coroutines.CancellationException

internal val LocalCopyInvite = staticCompositionLocalOf<(String) -> Boolean> { { false } }
internal val LocalScanInvite = staticCompositionLocalOf<((onDecoded: (String) -> Unit) -> Unit)?> { null }

@Composable
internal fun TableInvite(session: FriendsSession, room: Snapshot) {
    if (room.status != "waiting" || !room.host) return
    val copy = LocalCopyInvite.current
    var copied by remember(room.id) { mutableStateOf<Boolean?>(null) }
    var showQr by remember(room.id) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!session.passLoaded) {
            if (session.passFailed) {
                RetryPass(session)
                Text(
                    lobbyText(
                        "Could not read invitation storage.",
                        "Не удалось прочитать хранилище приглашений.",
                    ),
                    color = Palette.Error,
                )
            } else {
                Text(lobbyText("Preparing invitation…", "Готовим приглашение…"), style = HudText.small)
            }
            return@Column
        }
        val pass = session.pass
        if (pass != null) {
            val invite = pass.invitation(room.code)
            Text(
                lobbyText(
                    "Only share with invited players. The invitation includes chat access.",
                    "Отправьте приглашение только друзьям. В нём есть доступ к чату.",
                ),
                style = HudText.small,
            )
            InviteActionButtons(
                copyLabel = if (copied == true) lobbyText("Copied", "Скопировано") else lobbyText("Copy invitation", "Скопировать приглашение"),
                onCopy = { copied = copy(invite) },
                onShowQr = { showQr = true },
            )
            if (copied == false) {
                Text(
                    lobbyText("Could not prepare the invitation.", "Не удалось подготовить приглашение."),
                    color = Palette.Error,
                )
            }
            if (showQr) {
                InviteQrDialog(
                    payload = invite,
                    caption = lobbyText("Full invitation", "Полное приглашение"),
                    contentDesc = lobbyText("Invitation QR code", "QR-код приглашения"),
                    onDismiss = { showQr = false },
                )
            }
        } else {
            val display = formatInviteCode(room.code)
            Text(
                lobbyText(
                    "Share this code only with friends. You can compare safety codes outside the game.",
                    "Передайте код только друзьям. При желании сверьте коды безопасности вне игры.",
                ),
                style = HudText.small,
            )
            SelectionContainer {
                Text(
                    display,
                    style = MaterialTheme.typography.headlineMedium,
                    color = Palette.Gold,
                    modifier = Modifier.testTag("expanded:invite-code"),
                )
            }
            InviteActionButtons(
                copyLabel = if (copied == true) lobbyText("Copied", "Скопировано") else lobbyText("Copy code", "Копировать код"),
                onCopy = { copied = copy(display) },
                onShowQr = { showQr = true },
            )
            if (copied == false) {
                Text(
                    lobbyText("Could not copy the code.", "Не удалось скопировать код."),
                    color = Palette.Error,
                )
            }
            if (showQr) {
                InviteQrDialog(
                    payload = room.code,
                    caption = display,
                    contentDesc = lobbyText("QR code for invitation $display", "QR-код приглашения $display"),
                    onDismiss = { showQr = false },
                )
            }
        }
    }
}

@Composable
internal fun InvitationActivity(session: FriendsSession, foreground: Boolean) {
    val room = session.room?.takeIf { it.table != null }
    val id = room?.id
    val seat = room?.seat
    val server = session.server
    val visit = session.lobbyVisit
    fun stillInRoom() = session.server === server && session.lobbyVisit == visit &&
        session.room?.let { it.id == id && it.seat == seat } == true
    LaunchedEffect(session, id, seat, server, visit, foreground, session.disconnected, session.passAttempt) {
        if (room == null || !foreground || session.passLoaded || !stillInRoom()) return@LaunchedEffect
        session.passFailed = false
        try {
            val loaded = session.roomPass(room)
            if (!stillInRoom()) return@LaunchedEffect
            session.pass = loaded
            session.passLoaded = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (!stillInRoom()) return@LaunchedEffect
            session.pass = null
            session.passLoaded = false
            session.passFailed = true
        }
    }
    val passLoaded = session.passLoaded
    val passFailed = session.passFailed
    val pass = session.pass
    val peers = if (room != null) session.chatPeers() else emptyList()
    LaunchedEffect(session, id, seat, server, visit, passLoaded, passFailed, pass, peers, foreground, session.chatProtectionRetry) {
        val deps = session.chat ?: return@LaunchedEffect
        if (room == null || !passLoaded || passFailed || peers.isEmpty() || !foreground || !stillInRoom()) return@LaunchedEffect
        // Keep unread state, drafts and outstanding deliveries while the app is hidden.
        val mail = session.mail ?: run {
            session.chatProtectionFailed = false
            val protections = if (session.inviteOnlyEndpoint) {
                try {
                    session.openChatProtections(room)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (stillInRoom()) session.chatProtectionFailed = true
                    return@LaunchedEffect
                }
            } else null
            if (!stillInRoom()) return@LaunchedEffect
            RoomMessenger(peers, deps, pass, room.state.human, protections).also { session.mail = it }
        }
        mail.poll()
    }
}

@Composable
internal fun TableChatButton(session: FriendsSession) {
    val mail = session.mail
    val count = if (mail == null) 0 else (mail.peers + ALL).sumOf(mail::unread)
    TableChatControl(count) { session.tableChatOpen = true }
}

@Composable
internal fun TableChatDialog(
    session: FriendsSession,
    room: Snapshot,
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false),
    foreground: Boolean = true,
) {
    if (room.table == null || !session.tableChatOpen) return
    if (!foreground) {
        SideEffect { session.tableChatOpen = false }
        return
    }
    val close = { session.tableChatOpen = false }
    val mail = session.mail
    if (mail != null) {
        DisposableEffect(mail) {
            mail.open = true
            onDispose { mail.open = false }
        }
        InvitationDialog(mail, room.state.human, room.status == "finished", properties, close)
    } else {
        Dialog(onDismissRequest = close, properties = properties) {
            ChatCard(lobbyText("Chat", "Чат"), close) {
                Column {
                    if (session.passFailed) RetryPass(session)
                    val message = when {
                        session.chatProtectionFailed -> lobbyText("Could not read your chat blocks. You can close the chat and continue playing.", "Не удалось прочитать список блокировок. Закройте чат, чтобы продолжить игру.")
                        session.passFailed -> lobbyText("Could not read invitation storage on this device.", "Не удалось прочитать хранилище приглашений на этом устройстве.")
                        else -> lobbyText("Opening chat…", "Открываем чат…")
                    }
                    Text(message, Modifier.padding(12.dp))
                    if (session.chatProtectionFailed) {
                        TextButton({ session.chatProtectionRetry++ }) { Text(lobbyText("Retry", "Повторить")) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TableChatControl(unread: Int, onClick: () -> Unit) {
    val label = when (unread) {
        0 -> lobbyText("Chat", "Чат")
        1 -> lobbyText("Chat, 1 unread message", "Чат, непрочитанных сообщений: 1")
        else -> lobbyText("Chat, $unread unread messages", "Чат, непрочитанных сообщений: $unread")
    }
    val density = LocalDensity.current
    val badgeStyle = HudText.small.copy(fontWeight = FontWeight.Bold)
    val badgeSize = with(density) { badgeStyle.lineHeight.toDp() } + 4.dp
    val stackBadge = badgeSize > 26.dp
    val minHeight = if (stackBadge) badgeSize + 26.dp else HudGrid.ROW
    val minWidth = if (stackBadge) {
        val largestCount = rememberTextMeasurer().measure("99+", style = badgeStyle, maxLines = 1)
        maxOf(HudGrid.ROW, with(density) { largestCount.size.width.toDp() } + 12.dp)
    } else HudGrid.ROW
    Box(
        Modifier.sizeIn(minWidth = minWidth, minHeight = minHeight)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .testTag("friends:chat"),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            if (stackBadge) Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp).size(24.dp)
            else Modifier.size(24.dp),
        ) {
            val unit = size.width / 24f
            drawRoundRect(Palette.Gold, Offset(2 * unit, 5 * unit), Size(20 * unit, 14 * unit),
                CornerRadius(2 * unit), style = Stroke(2 * unit))
            drawLine(Palette.Gold, Offset(3 * unit, 7 * unit), Offset(12 * unit, 13 * unit), 2 * unit)
            drawLine(Palette.Gold, Offset(12 * unit, 13 * unit), Offset(21 * unit, 7 * unit), 2 * unit)
        }
        if (unread > 0) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(2.dp)
                    .sizeIn(minWidth = badgeSize, minHeight = badgeSize)
                    .background(Color(0xFFBD241F), CircleShape)
                    .testTag("friends:unread")
                    .clearAndSetSemantics {}
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(if (unread > 99) "99+" else unread.toString(), color = Color.White,
                    style = badgeStyle, maxLines = 1)
            }
        }
    }
}

internal val Snapshot.needsNotice: Boolean
    get() = status == "running" && table?.let {
        paused || delegated || it.missed > 0 || it.vote.isNotEmpty() || state.human !in it.active
    } == true

@Composable
private fun InviteActionButtons(copyLabel: String, onCopy: () -> Unit, onShowQr: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 360.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                GoldButton(
                    copyLabel,
                    onCopy,
                    Modifier.weight(1f).testTag("expanded:copy-invite"),
                )
                GlassButton(
                    lobbyText("Show QR", "Показать QR"),
                    onShowQr,
                    Modifier.testTag("expanded:show-qr"),
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GoldButton(
                    copyLabel,
                    onCopy,
                    Modifier.fillMaxWidth().testTag("expanded:copy-invite"),
                )
                GlassButton(
                    lobbyText("Show QR", "Показать QR"),
                    onShowQr,
                    Modifier.fillMaxWidth().testTag("expanded:show-qr"),
                )
            }
        }
    }
}

@Composable
private fun RetryPass(session: FriendsSession) {
    androidx.compose.material3.TextButton(onClick = { session.passAttempt++ }) {
        Text(lobbyText("Retry", "Повторить"))
    }
}
