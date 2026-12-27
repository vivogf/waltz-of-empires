package io.github.ray.greatpowers

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.ray.greatpowers.shared.ui.GoldButton
import io.github.ray.greatpowers.shared.ui.Palette
import io.github.ray.greatpowers.shared.ui.powerName
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InvitationDialog(
    mail: RoomMessenger,
    me: String,
    closed: Boolean,
    properties: DialogProperties,
    close: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val selected = mail.channel
    var editorRevision by remember(mail) { mutableIntStateOf(0) }
    val target = ChatEditorTarget(selected, editorRevision)
    fun select(channel: String) {
        if (mail.channel != channel) {
            editorRevision++
            mail.channel = channel
        }
    }
    val closeChat = {
        editorRevision++
        close()
    }
    DisposableEffect(mail) {
        onDispose { editorRevision++ }
    }
    var safetyPeer by remember { mutableStateOf<String?>(null) }
    var protectionPrompt by remember { mutableStateOf<ChatProtectionPrompt?>(null) }
    var protectionNotice by remember { mutableStateOf<String?>(null) }

    val lines = mail.history(selected)
    val confirmedCopies by remember(mail, selected) {
        derivedStateOf { if (selected == ALL) mail.groupCopyCounts() else emptyMap() }
    }
    val draft = mail.drafts[selected] ?: ""
    val problem = mail.problem(selected, closed)
    val ready = !closed && mail.ready(selected) && draft.encodeToByteArray().size <= ROOM_MAX_BYTES
    val messagesState = key(mail, target) { rememberScrollState() }
    val messageBounds = remember(mail, target) { mutableStateMapOf<String, Rect>() }
    var viewportBounds by remember(mail, target) { mutableStateOf(Rect.Zero) }
    var scrollSettled by remember(mail, target, lines.size) { mutableStateOf(false) }

    val restrictedGroup = selected == ALL && mail.peers.any(mail::isBlocked)
    val recipientLabel = if (restrictedGroup) {
        lobbyText("Group · unblocked players", "Общий чат · незаблокированные игроки")
    } else if (selected == ALL) {
        lobbyText("Public — everyone in the room (group chat)", "Общий чат · все игроки")
    } else {
        lobbyText("Private — ${powerName(selected)}", "Лично · ${powerName(selected)}")
    }
    val editorRecipientLabel = if (restrictedGroup) {
        lobbyText("Unblocked players", "Незаблокированным игрокам")
    } else if (selected == ALL) {
        lobbyText("Everyone", "Всем игрокам")
    } else {
        lobbyText("${powerName(selected)} · private", "${powerName(selected)} · лично")
    }

    Dialog(
        onDismissRequest = closeChat,
        properties = properties,
    ) {
        val window = LocalWindowInfo.current
        fun editorIsCurrent() = target.matches(mail.channel, editorRevision) &&
            window.isWindowFocused && protectionPrompt == null && safetyPeer == null
        val sendDraft: () -> Unit = {
            if (!closed && editorIsCurrent() && !mail.sending && mail.ready(target.channel)) {
                val text = mail.drafts[target.channel].orEmpty()
                if (text.isNotBlank() && text.encodeToByteArray().size <= ROOM_MAX_BYTES) {
                    scope.launch {
                        if (editorIsCurrent() && mail.send(target.channel, text) &&
                            mail.drafts[target.channel] == text) {
                            mail.drafts.remove(target.channel)
                        }
                    }
                }
            }
        }
        fun visibleMessages() = visibleChatLines(
            lines, messageBounds, viewportBounds, scrollSettled && editorIsCurrent(),
        )
        LaunchedEffect(mail, target, lines.size) {
            val bottom = snapshotFlow { messagesState.maxValue }.first { it != Int.MAX_VALUE }
            messagesState.scrollTo(bottom)
            withFrameNanos { }
            scrollSettled = true
        }
        LaunchedEffect(mail, target, lines) {
            snapshotFlow { visibleMessages() }.collect { visible ->
                if (visible.isNotEmpty()) {
                    withFrameNanos { }
                    val stillVisible = visibleMessages().toSet()
                    val read = visible.filter { it in stillVisible }
                    if (read.isNotEmpty()) mail.markRead(target.channel, read)
                }
            }
        }
        ChatCard(
            title = lobbyText("Chat", "Чат"),
            onClose = closeChat,
            titleTag = "chat:title", collapseHeader = true
        ) {
            InvitationLayout(
                side = {
                    BoxWithConstraints {
                        val tightSide = maxHeight < 160.dp
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(if (tightSide) 3.dp else 6.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val allUnread = mail.unread(ALL)
                                val allSelected = selected == ALL
                                Button(
                                    onClick = { select(ALL) },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("chat:all")
                                        .semantics { this.selected = allSelected },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (allSelected) Palette.Gold else Palette.Text2.copy(alpha = 0.2f),
                                        contentColor = if (allSelected) Palette.GoldInk else Palette.Text
                                    )
                                ) {
                                    Text(lobbyText("All", "Все"), maxLines = 1)
                                    if (allUnread > 0) {
                                        Badge { Text(allUnread.toString()) }
                                    }
                                }
                                mail.peers.forEach { nation ->
                                    val peerSelected = selected == nation
                                    val unread = mail.unread(nation)
                                    Button(
                                        onClick = { select(nation) },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("chat:peer:$nation")
                                            .semantics { this.selected = peerSelected },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = if (peerSelected) Palette.Gold else Palette.Text2.copy(alpha = 0.2f),
                                            contentColor = if (peerSelected) Palette.GoldInk else Palette.Text
                                        )
                                    ) {
                                        Text(powerName(nation), maxLines = 1)
                                        if (unread > 0) {
                                            Badge { Text(unread.toString()) }
                                        }
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    recipientLabel,
                                    color = Palette.Text,
                                    style = if (tightSide) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (selected != ALL && mail.isTofu(selected) && mail.safetyCode(selected) != null) {
                                    val verified = mail.safetyVerified(selected)
                                    TextButton(
                                        onClick = { safetyPeer = selected },
                                        modifier = Modifier.testTag("chat:safety-button"),
                                    ) {
                                        Text(
                                            if (verified) lobbyText("Verified", "Проверен")
                                            else lobbyText("Safety code", "Код безопасности"),
                                            maxLines = 1,
                                            color = if (verified) Palette.Gold else Palette.Text2,
                                        )
                                    }
                                }
                                if (mail.protectsPlayers && selected != ALL && !mail.protectionStorageFailed) {
                                    val peer = selected
                                    TextButton({ protectionPrompt = ChatProtectionPrompt.Player(peer) }, Modifier.testTag("chat:player-actions")) {
                                        Text(lobbyText("Player", "Игрок"))
                                    }
                                }
                            }
                            val notice = if (closed) problem else protectionNotice ?: problem
                            if (notice != null) {
                                Text(
                                    notice,
                                    color = Palette.Error,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                },
                messages = {
                    BoxWithConstraints {
                        val bubbleMaxWidth = maxWidth * 0.8f
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .fillMaxHeight()
                                .testTag("chat:messages")
                                .onGloballyPositioned { viewportBounds = it.boundsInWindow() }
                                .verticalScroll(messagesState)
                                .padding(vertical = 2.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            lines.forEach { line ->
                                key(mail, target, line.id) {
                                    DisposableEffect(messageBounds, line.id) {
                                        onDispose { messageBounds.remove(line.id) }
                                    }
                                    val mine = line.mine || line.author == me
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
                                    ) {
                                        Surface(
                                            modifier = Modifier.widthIn(max = bubbleMaxWidth),
                                            shape = RoundedCornerShape(16.dp),
                                            color = if (mine) Palette.Gold else Palette.Text2.copy(alpha = 0.35f)
                                        ) {
                                            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                                if (!mine && line.author.isNotBlank()) {
                                                    Text(
                                                        powerName(line.author),
                                                        color = Palette.Text2,
                                                        style = MaterialTheme.typography.labelMedium
                                                    )
                                                }
                                                Text(
                                                    line.text,
                                                    modifier = Modifier.onGloballyPositioned {
                                                        // Keep the text's full bounds. The viewport may grow
                                                        // without moving this text on screen.
                                                        val origin = it.localToWindow(Offset.Zero)
                                                        messageBounds[line.id] = Rect(
                                                            origin.x, origin.y,
                                                            origin.x + it.size.width, origin.y + it.size.height,
                                                        )
                                                    },
                                                    color = if (mine) Palette.GoldInk else Palette.Text,
                                                    style = MaterialTheme.typography.bodyMedium
                                                )
                                                confirmedCopies[line.id]?.takeIf { it < mail.peers.size }?.let { copies ->
                                                    Text(
                                                        if (copies == 1) lobbyText("Sent to 1 player", "Отправлено 1 игроку")
                                                        else lobbyText("Sent to $copies players", "Отправлено $copies игрокам"),
                                                        color = Palette.GoldInk,
                                                        style = MaterialTheme.typography.labelSmall,
                                                    )
                                                }
                                                if (!mine && mail.protectsPlayers) {
                                                    TextButton(
                                                        { protectionPrompt = ChatProtectionPrompt.Report(line.author, line) },
                                                        Modifier.testTag("chat:report-message"),
                                                    ) { Text(lobbyText("Report", "Пожаловаться")) }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                editor = {
                    if (!closed) key(mail, target) {
                        OutlinedTextField(
                            value = draft,
                            enabled = !mail.isBlocked(selected) && !mail.protectionStorageFailed,
                            readOnly = mail.retrying(selected) || mail.sending || mail.rulesRequired,
                            onValueChange = {
                                if (editorIsCurrent() && !mail.retrying(target.channel) && !mail.sending &&
                                    !mail.rulesRequired && !mail.isBlocked(target.channel) && !mail.protectionStorageFailed &&
                                    it.encodeToByteArray().size <= ROOM_MAX_BYTES) {
                                    mail.drafts[target.channel] = it
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .testTag("chat:draft"),
                            label = {
                                Text(editorRecipientLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            placeholder = {
                                Text(lobbyText("Message", "Сообщение"), color = Palette.Text2, maxLines = 1)
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Text,
                                autoCorrectEnabled = false,
                                imeAction = ImeAction.Send
                            ),
                            keyboardActions = KeyboardActions(onSend = { sendDraft() }),
                            maxLines = 3
                        )
                    }
                },
                action = {
                    if (!closed && mail.rulesRequired && !mail.protectionStorageFailed) {
                        GoldButton(lobbyText("Chat rules", "Правила чата"), { protectionPrompt = ChatProtectionPrompt.Rules }, Modifier.testTag("chat:rules"))
                    } else if (!closed) {
                        GoldButton(
                            text = if (mail.retrying(selected) && !mail.sending) lobbyText("Retry", "Повторить") else lobbyText("Send", "Отправить"),
                            onClick = sendDraft,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("chat:send"),
                            enabled = ready && draft.isNotBlank() && !mail.sending
                        )
                    }
                }
            )
        }
    }
    protectionPrompt?.let { prompt ->
        ChatProtectionDialog(
            prompt, mail, properties,
            onChange = { protectionPrompt = it },
            onResult = { protectionNotice = it },
        )
    }
    safetyPeer?.let { peer ->
        val code = mail.safetyCode(peer)
        val verified = mail.safetyVerified(peer)
        if (code != null) {
            Dialog(
                onDismissRequest = { safetyPeer = null },
                properties = properties,
            ) {
                ChatCard(
                    title = lobbyText("Safety code · ${powerName(peer)}", "Код безопасности · ${powerName(peer)}"),
                    onClose = { safetyPeer = null },
                    maxWidth = 420.dp,
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            lobbyText(
                                "Compare these 12 digits with ${powerName(peer)} outside this app.",
                                "Сравните эти 12 цифр с ${powerName(peer)} вне приложения.",
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        SelectionContainer {
                            Text(
                                code.chunked(4).joinToString(" "),
                                style = MaterialTheme.typography.headlineSmall,
                                color = Palette.Gold,
                                modifier = Modifier.testTag("chat:peer-safety-code"),
                            )
                        }
                        if (verified) {
                            Text(
                                lobbyText("Verified", "Проверен"),
                                color = Palette.Gold,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.testTag("chat:peer-safety-verified"),
                            )
                        } else {
                            GoldButton(
                                lobbyText("Codes match", "Коды совпали"),
                                {
                                    scope.launch {
                                        if (mail.confirmSafety(peer)) safetyPeer = null
                                    }
                                },
                                Modifier.fillMaxWidth().testTag("chat:peer-safety-confirm"),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InvitationLayout(
    side: @Composable () -> Unit,
    messages: @Composable () -> Unit,
    editor: @Composable () -> Unit,
    action: @Composable () -> Unit,
) {
    Layout(
        contents = listOf(
            { Box { side() } },
            { Box { messages() } },
            { Box { editor() } },
            { Box { action() } },
        ),
        modifier = Modifier.fillMaxWidth(),
    ) { slots, constraints ->
        val gap = 6.dp.roundToPx()
        val width = constraints.maxWidth
        val boundedHeight = constraints.hasBoundedHeight
        val height = if (boundedHeight) constraints.maxHeight else 0
        val beside = constraints.hasBoundedWidth &&
            width >= 300.dp.roundToPx() &&
            boundedHeight &&
            height <= 230.dp.roundToPx()
        if (beside) {
            val sideWidth = (width * 0.38f).toInt().coerceIn(0, width)
            val rightX = (sideWidth + gap).coerceAtMost(width)
            val rightWidth = width - rightX
            val actionMaxHeight = height.coerceAtLeast(0)
            val actionMeasurable = slots[3].single().measure(
                Constraints(
                    minHeight = minOf(48.dp.roundToPx(), actionMaxHeight),
                    maxWidth = rightWidth.coerceAtLeast(0),
                    maxHeight = actionMaxHeight,
                )
            )
            val fieldMaxHeight = if (height < 140.dp.roundToPx()) {
                56.dp.roundToPx()
            } else {
                (height * 0.55f).toInt().coerceAtLeast(56.dp.roundToPx())
            }.coerceAtMost(height).coerceAtLeast(0)
            val fieldPlaceable = slots[2].single().measure(
                Constraints(
                    minHeight = minOf(56.dp.roundToPx(), fieldMaxHeight),
                    maxWidth = (rightWidth - actionMeasurable.width - gap).coerceAtLeast(0),
                    maxHeight = fieldMaxHeight,
                )
            )
            val editorRowHeight = maxOf(fieldPlaceable.height, actionMeasurable.height)
            val sidePlaceable = slots[0].single().measure(
                Constraints(maxWidth = sideWidth, maxHeight = height)
            )
            val messagesMaxHeight = (height - sidePlaceable.height - gap).coerceAtLeast(0)
            val messagesPlaceable = slots[1].single().measure(
                Constraints(maxWidth = sideWidth, maxHeight = messagesMaxHeight)
            )
            val layoutHeight = constraints.constrainHeight(height)
            val editorY = ((layoutHeight - editorRowHeight) / 2).coerceAtLeast(0)
            layout(width, layoutHeight) {
                sidePlaceable.placeRelative(0, 0)
                messagesPlaceable.placeRelative(0, sidePlaceable.height + gap)
                fieldPlaceable.placeRelative(
                    rightX,
                    editorY + (editorRowHeight - fieldPlaceable.height) / 2,
                )
                actionMeasurable.placeRelative(
                    width - actionMeasurable.width,
                    editorY + (editorRowHeight - actionMeasurable.height) / 2,
                )
            }
        } else {
            val actionMaxHeight = if (boundedHeight) height else Constraints.Infinity
            val actionMeasurable = slots[3].single().measure(
                Constraints(
                    minHeight = if (boundedHeight) minOf(48.dp.roundToPx(), height) else 48.dp.roundToPx(),
                    maxWidth = width,
                    maxHeight = actionMaxHeight,
                )
            )
            val fieldMaxHeight = if (boundedHeight) height else Constraints.Infinity
            val fieldPlaceable = slots[2].single().measure(
                Constraints(
                    minHeight = if (boundedHeight) minOf(56.dp.roundToPx(), height) else 56.dp.roundToPx(),
                    maxWidth = (width - actionMeasurable.width - gap).coerceAtLeast(0),
                    maxHeight = fieldMaxHeight,
                )
            )
            val editorRowHeight = maxOf(fieldPlaceable.height, actionMeasurable.height)
            val sideMaxHeight = if (boundedHeight) {
                (height - editorRowHeight - gap).coerceAtLeast(0)
            } else {
                Constraints.Infinity
            }
            val sidePlaceable = slots[0].single().measure(
                Constraints(maxWidth = width, maxHeight = sideMaxHeight)
            )
            val messagesMaxHeight = if (boundedHeight) {
                (height - sidePlaceable.height - editorRowHeight - 2 * gap).coerceAtLeast(0)
            } else {
                Constraints.Infinity
            }
            val messagesPlaceable = slots[1].single().measure(
                Constraints(maxWidth = width, maxHeight = messagesMaxHeight)
            )
            val editorGap = if (editorRowHeight > 0) gap else 0
            val totalHeight = sidePlaceable.height + gap + messagesPlaceable.height + editorGap + editorRowHeight
            layout(width, constraints.constrainHeight(totalHeight)) {
                sidePlaceable.placeRelative(0, 0)
                messagesPlaceable.placeRelative(0, sidePlaceable.height + gap)
                fieldPlaceable.placeRelative(
                    0,
                    sidePlaceable.height + gap + messagesPlaceable.height + editorGap,
                )
                actionMeasurable.placeRelative(
                    width - actionMeasurable.width,
                    sidePlaceable.height + gap + messagesPlaceable.height + editorGap +
                        (editorRowHeight - actionMeasurable.height) / 2,
                )
            }
        }
    }
}

internal data class ChatEditorTarget(val channel: String, val revision: Int) {
    fun matches(currentChannel: String, currentRevision: Int) =
        channel == currentChannel && revision == currentRevision
}

internal fun visibleChatLines(
    lines: List<RoomLine>,
    messageBounds: Map<String, Rect>,
    viewport: Rect,
    canRead: Boolean,
): List<RoomLine> {
    if (!canRead) return emptyList()
    return lines.filter { line ->
        val bounds = messageBounds[line.id]
        !line.mine && bounds != null &&
            maxOf(viewport.left, bounds.left) < minOf(viewport.right, bounds.right) &&
            maxOf(viewport.top, bounds.top) < minOf(viewport.bottom, bounds.bottom)
    }
}
