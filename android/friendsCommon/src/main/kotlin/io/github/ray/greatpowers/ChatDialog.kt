package io.github.ray.greatpowers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.ray.greatpowers.shared.ui.GlassButton
import io.github.ray.greatpowers.shared.ui.Glass
import io.github.ray.greatpowers.shared.ui.GoldButton
import io.github.ray.greatpowers.shared.ui.Palette
import io.github.ray.greatpowers.shared.ui.SheetHeader
import io.github.ray.greatpowers.shared.ui.overlaySafePadding
import io.github.ray.greatpowers.shared.ui.powerName
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
internal fun FriendsChatEntry(
    session: FriendsSession,
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false),
    foreground: Boolean = true,
) {
    if (!foreground) return
    val room = session.room
    if (room?.table != null) {
        TableChatButton(session)
        return
    }
    val peers = session.chatPeers()
    val dependencies = session.chat ?: return
    if (peers.isEmpty()) return
    var choosing by remember(session.room?.id) { mutableStateOf(false) }
    var selectedRoom by remember(session.room?.id) { mutableStateOf<String?>(null) }
    TextButton({
        if (peers.size == 1) selectedRoom = peers.single().target.context.roomId else choosing = true
    }, Modifier.testTag("friends:chat")) { Text(chatText("Chat", "Чат")) }
    if (choosing) {
        Dialog(onDismissRequest = { choosing = false }, properties = properties) {
            ChatCard(chatText("Chat with", "Чат с игроком"), { choosing = false }, maxWidth = 480.dp) {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(peers, key = { it.target.context.roomId }) { peer ->
                        GlassButton(powerName(peer.nation), {
                            selectedRoom = peer.target.context.roomId
                            choosing = false
                        }, Modifier.fillMaxWidth().testTag("chat:peer:${peer.nation}"))
                    }
                }
            }
        }
    }
    peers.firstOrNull { it.target.context.roomId == selectedRoom }?.let { peer ->
        key(peer.target.context) {
            ChatDialog(peer.target, dependencies, properties) { selectedRoom = null }
        }
    }
}

@Composable
internal fun ChatEntry(
    target: ChatTarget,
    dependencies: ChatDependencies,
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false),
    foreground: Boolean = true,
) {
    if (!foreground) return
    var opened by remember(target.context) { mutableStateOf(false) }
    GlassButton(chatText("Chat", "Чат"), { opened = true }, Modifier.testTag("friends:chat"))
    if (opened) {
        ChatDialog(target, dependencies, properties) { opened = false }
    }
}

@Composable
internal fun ChatDialog(
    target: ChatTarget,
    dependencies: ChatDependencies,
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false),
    onClose: () -> Unit,
) {
    val controller = remember(target.context, target.transport) { ChatController(target, dependencies) }
    val ui by controller.ui.collectAsState()
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf("") }
    var comparison by remember { mutableStateOf("") }
    var submittedText by remember { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }
    val remaining = CHAT_TEXT_BYTES - draft.encodeToByteArray().size
    LaunchedEffect(controller) { controller.poll() }
    LaunchedEffect(ui.confirmedOutgoingId) {
        if (ui.confirmedOutgoingId != null) {
            if (draft == submittedText) draft = ""
            submittedText = null
        }
    }

    Dialog(onDismissRequest = onClose, properties = properties) {
        ChatCard(chatText("Private chat", "Личный чат"), onClose, titleTag = "chat:title", collapseHeader = true) {
            when (ui.phase) {
                ChatPhase.Verify -> ChatVerification(
                    ui, comparison,
                    onComparison = { comparison = it.filter { digit -> digit in '0'..'9' }.take(12) },
                    onConfirm = { scope.launch { controller.confirm(comparison) } },
                )
                ChatPhase.Ready -> ChatConversation(
                    ui, draft, remaining, submitting, onDraft = { draft = it },
                    onSend = {
                        val message = draft
                        submittedText = message
                        submitting = true
                        scope.launch {
                            try {
                                if (controller.send(message) && draft == message) draft = ""
                            } finally {
                                submitting = false
                            }
                        }
                    },
                    onRetry = {
                        submitting = true
                        scope.launch {
                            try {
                                if (controller.retry()) draft = ""
                            } finally {
                                submitting = false
                            }
                        }
                    },
                )
                else -> Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(when (ui.phase) {
                        ChatPhase.Connecting -> chatText("Opening chat…", "Открываем чат…")
                        ChatPhase.WaitingForKey -> chatText("Ask your friend to open the chat so you can verify each other.",
                            "Попросите друга открыть чат для сверки кода.")
                        else -> chatText("Chat is locked.", "Чат заблокирован.")
                    })
                    ChatProblemText(ui.issue)
                }
            }
        }
    }
}

@Composable
internal fun ChatCard(
    title: String,
    onClose: () -> Unit,
    titleTag: String? = null,
    maxWidth: Dp = 620.dp,
    collapseHeader: Boolean = false,
    content: @Composable BoxWithConstraintsScope.() -> Unit,
) {
    Box(
        Modifier.fillMaxWidth().overlaySafePadding().padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Glass(Modifier.widthIn(max = maxWidth).fillMaxWidth()) {
            BoxWithConstraints {
                val showHeader = !collapseHeader || maxHeight >= 136.dp
                Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (showHeader) SheetHeader(title, onClose, titleTag = titleTag)
                    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f, fill = false), content = content)
                }
            }
        }
    }
}

/** The IME resize repositions the same editor node so it keeps its focus and input connection. */
@Composable
private fun ChatFields(
    sideFraction: Float,
    inlineAction: Boolean,
    side: @Composable () -> Unit,
    editor: @Composable () -> Unit,
    action: @Composable () -> Unit,
) {
    Layout(
        contents = listOf(
            { Box { side() } },
            { Column(Modifier.verticalScroll(rememberScrollState())) { editor() } },
            { Box { action() } },
        ),
        modifier = Modifier.fillMaxWidth(),
    ) { slots, constraints ->
        val gap = 6.dp.roundToPx()
        val beside = sideFraction > 0f
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val sideWidth = if (beside) (width * sideFraction).toInt() else width
        val editorX = if (beside) sideWidth + gap else 0
        val rightWidth = width - editorX
        val button = slots[2].single().measure(Constraints(maxWidth = rightWidth, maxHeight = height))
        val field = slots[1].single().measure(Constraints(
            maxWidth = if (inlineAction) (rightWidth - button.width - gap).coerceAtLeast(0) else rightWidth,
            maxHeight = if (inlineAction) height else (height - button.height - gap).coerceAtLeast(0),
        ))
        val editorHeight = if (inlineAction) maxOf(field.height, button.height) else field.height + gap + button.height
        val left = slots[0].single().measure(Constraints(
            maxWidth = sideWidth,
            maxHeight = if (beside) height else (height - editorHeight - gap).coerceAtLeast(0),
        ))
        val editorY = if (beside) 0 else left.height + gap
        layout(width, constraints.constrainHeight(maxOf(left.height, editorY + editorHeight))) {
            left.placeRelative(0, 0)
            field.placeRelative(editorX, editorY + if (inlineAction) (editorHeight - field.height) / 2 else 0)
            if (inlineAction) {
                button.placeRelative(width - button.width, editorY + (editorHeight - button.height) / 2)
            } else {
                button.placeRelative(editorX, editorY + field.height + gap)
            }
        }
    }
}

@Composable
private fun BoxWithConstraintsScope.ChatVerification(
    ui: ChatUi,
    comparison: String,
    onComparison: (String) -> Unit,
    onConfirm: () -> Unit,
) {
    val wide = maxWidth >= 450.dp
    val short = maxHeight < 112.dp && maxWidth >= 300.dp
    val proof: @Composable () -> Unit = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (!short) {
                Text(
                    chatText("Enter the 12 digits shown on your friend’s screen.", "Введите 12 цифр с экрана собеседника."),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            SelectionContainer {
                Text(
                    ui.code.orEmpty().chunked(4).joinToString(" "),
                    style = if (short) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.testTag("chat:safety-code"),
                )
            }
        }
    }
    val input: @Composable () -> Unit = {
        OutlinedTextField(
            comparison,
            onValueChange = onComparison,
            label = { Text(chatText("Friend’s code", "Код собеседника")) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth().testTag("chat:verify-code"),
        )
        ChatProblemText(ui.issue)
    }
    val confirm: @Composable () -> Unit = {
        GoldButton(
            chatText("Confirm code", "Подтвердить код"), onConfirm, Modifier.testTag("chat:confirm"),
            enabled = comparison.length == 12 && !ui.busy,
        )
    }
    ChatFields(
        sideFraction = if (!wide) 0f else if (short) 0.32f else 0.45f,
        inlineAction = short,
        side = proof,
        editor = input,
        action = confirm,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BoxWithConstraintsScope.ChatConversation(
    ui: ChatUi,
    draft: String,
    remaining: Int,
    submitting: Boolean,
    onDraft: (String) -> Unit,
    onSend: () -> Unit,
    onRetry: () -> Unit,
) {
    val wide = maxWidth >= 460.dp
    val compact = maxHeight < 280.dp
    val short = maxHeight < 112.dp && maxWidth >= 300.dp
    val input: @Composable () -> Unit = {
        OutlinedTextField(
            draft,
            onValueChange = onDraft,
            label = { Text(chatText("Message", "Сообщение")) },
            minLines = if (compact) 1 else 2,
            maxLines = when {
                short -> 1
                compact -> 2
                else -> 3
            },
            isError = remaining < 0,
            readOnly = ui.pending || submitting,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth().testTag("chat:draft"),
        )
        ChatProblemText(ui.issue)
    }
    val submit: @Composable () -> Unit = {
        if (ui.pending) {
            GoldButton(chatText("Retry", "Повторить"), onRetry,
                Modifier.testTag("chat:retry"), enabled = ui.canRetry && !submitting)
        } else {
            GoldButton(chatText("Send", "Отправить"), onSend,
                Modifier.testTag("chat:send"), enabled = ui.canSend && !submitting && remaining >= 0 && draft.isNotBlank())
        }
    }
    val actions: @Composable () -> Unit = {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            submit()
            Text(
                chatText("$remaining UTF-8 bytes left", "Осталось $remaining байт UTF-8"),
                style = MaterialTheme.typography.bodySmall,
                color = if (remaining < 0) Palette.Error else Palette.Text2,
            )
        }
    }
    ChatFields(
        sideFraction = if (!wide || !compact) 0f else if (short) 0.36f else 0.45f,
        inlineAction = short,
        side = {
            ChatHistory(ui.messages, Modifier.fillMaxWidth().heightIn(min = 112.dp, max = 230.dp),
                inlineLabel = compact)
        },
        editor = input,
        action = if (short) submit else actions,
    )
}

@Composable
private fun ChatHistory(messages: List<VisibleChat>, modifier: Modifier, inlineLabel: Boolean) {
    val list = rememberLazyListState()
    val newest = messages.lastOrNull()?.sequence
    var previousNewest by remember { mutableStateOf(newest) }
    SideEffect {
        if (newest != previousNewest) {
            if (newest != null && list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) {
                list.requestScrollToItem(0)
            }
            previousNewest = newest
        }
    }
    LazyColumn(
        modifier.testTag("chat:messages"),
        state = list,
        reverseLayout = true,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(messages.asReversed(), key = { it.sequence }) { message ->
            val author: @Composable () -> Unit = {
                Text(
                    if (message.fromMe) chatText("You", "Вы") else chatText("Friend", "Собеседник"),
                    style = MaterialTheme.typography.labelMedium,
                    color = Palette.Text2,
                )
            }
            if (inlineLabel) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    author()
                    SelectionContainer(Modifier.weight(1f)) { Text(message.text, style = MaterialTheme.typography.bodyMedium) }
                }
            } else {
                Column {
                    author()
                    SelectionContainer { Text(message.text) }
                }
            }
        }
    }
}

@Composable
private fun ChatProblemText(issue: ChatIssue?) {
    if (issue != null) Text(chatProblem(issue), modifier = Modifier.testTag("chat:problem"))
}

private fun chatProblem(issue: ChatIssue): String = when (issue) {
    ChatIssue.Connection -> chatText("Could not confirm the request. Check the connection.", "Запрос не подтверждён. Проверьте связь.")
    ChatIssue.Tls -> chatText("Could not verify the server certificate.", "Не удалось проверить сертификат сервера.")
    ChatIssue.Storage -> chatText("Could not open or save protected chat data.", "Не удалось открыть или сохранить защищённые данные чата.")
    ChatIssue.Protocol -> chatText("The keys changed or a message failed verification.", "Ключи изменились или сообщение не прошло проверку.")
    ChatIssue.WrongCode -> chatText("The codes do not match. Check your friend’s screen.", "Коды не совпали. Проверьте экран собеседника.")
    ChatIssue.RateLimit -> chatText("Too many requests. Wait and retry.", "Слишком много запросов. Подождите и повторите попытку.")
    ChatIssue.Closed -> chatText("This chat is closed for new messages.", "Чат закрыт для новых сообщений.")
    ChatIssue.Full -> chatText("The chat reached its message limit.", "Достигнут лимит сообщений в чате.")
    ChatIssue.Capacity -> chatText("The server’s chat storage is full.", "Хранилище чатов на сервере заполнено.")
    ChatIssue.PacketTooLarge -> chatText("The server rejected the packet size.", "Сервер отклонил размер сообщения.")
    ChatIssue.RulesRequired -> chatText("Accept the chat rules before sending.", "Примите правила чата перед отправкой.")
    ChatIssue.Moderated -> chatText("Sending messages is disabled for you.", "Вам запрещено отправлять сообщения.")
}

private fun chatText(english: String, russian: String) = if (Locale.getDefault().language == "ru") russian else english
