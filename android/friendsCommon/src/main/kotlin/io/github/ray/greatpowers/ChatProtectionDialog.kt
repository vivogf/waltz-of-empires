package io.github.ray.greatpowers

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import io.github.ray.greatpowers.shared.ui.powerName
import kotlinx.coroutines.launch

internal sealed interface ChatProtectionPrompt {
    data object Rules : ChatProtectionPrompt
    data class Player(val peer: String) : ChatProtectionPrompt
    data class Block(val peer: String, val block: Boolean) : ChatProtectionPrompt
    data class Report(val peer: String, val line: RoomLine? = null) : ChatProtectionPrompt
}

// A report includes the exact selected line. Use a player-only report if the line includes a code.
private val otherCodes = Regex("\\b(?:[0-9]{12}|[0-9a-fA-F]{64})\\b")
private val fullInvitation = Regex("(?i)\\b[A-Z2-7]{4}[\\s\\p{Z}\\p{Pd}\u200B\u200D\uFEFF\u2212]*[A-Z2-7]{4}\\.[A-Z0-9_-]{22}(?![A-Z0-9_-])")
private const val quoteWordChar = "[\\p{L}\\p{N}_]"
private val inviteSeparators = "[${Regex.escape(FRIENDS_CODE_SEPARATORS)}]"
private val inviteCodeCandidate = "[\\p{L}2-7](?:$inviteSeparators*+[\\p{L}2-7]){0,7}"
private const val passChar = "[A-Za-z0-9_-]"
private const val ignoredPassChars = "[\u200B\uFEFF]*+"
private val quoteFullInvite = Regex(
    "(?<!$quoteWordChar)(?=($inviteCodeCandidate$inviteSeparators*+\\.$ignoredPassChars$passChar(?:$ignoredPassChars$passChar){21})(?!$ignoredPassChars$passChar))",
)
// Look ahead so a candidate spanning two words cannot hide a later match.
private val quoteShortInvite = Regex("(?<!$quoteWordChar)(?=($inviteCodeCandidate)(?!$quoteWordChar))")
private val inviteLabel = Regex(
    "(?<!$quoteWordChar)(?:код(?:[\\s\\p{Z}]++приглашения)?|приглашение|invite|invitation|code)[${Regex.escape(FRIENDS_CODE_SEPARATORS)}:=\"'«»]++",
    RegexOption.IGNORE_CASE,
)

internal fun mayQuoteForReport(text: String): Boolean {
    if (text.encodeToByteArray().size !in 1..ROOM_MAX_BYTES || otherCodes.containsMatchIn(text)) return false
    if (parseInviteInput(text) != null || fullInvitation.containsMatchIn(text)) return false
    if (quoteFullInvite.findAll(text).any { parseInviteInput(it.groupValues[1])?.pass != null }) return false

    val labeledPositions = inviteLabel.findAll(text).map { it.range.last + 1 }.toSet()
    return quoteShortInvite.findAll(text).none { match ->
        val candidate = match.groupValues[1]
        val looksLikeCode = match.range.first in labeledPositions || candidate.none(Char::isLowerCase) ||
            candidate.any { it.isDigit() || it in FRIENDS_CODE_SEPARATORS && !it.isWhitespace() }
        looksLikeCode && parseInviteInput(candidate) != null
    }
}

@Composable
internal fun WaitingPlayerReport(session: FriendsSession, room: Snapshot) {
    val scope = rememberCoroutineScope()
    var show by remember(room.id) { mutableStateOf(false) }
    var peer by remember(room.id) { mutableStateOf<String?>(null) }
    var busy by remember(room.id) { mutableStateOf(false) }
    var result by remember(room.id) { mutableStateOf<Boolean?>(null) }
    val dismiss = { if (!busy) show = false }

    TextButton({
        peer = null
        result = null
        show = true
    }, Modifier.testTag("expanded:report-player")) { Text(lobbyText("Report player", "Пожаловаться на игрока")) }
    if (result == true) Text(lobbyText("Report sent.", "Жалоба отправлена."))
    if (!show) return

    val selected = peer
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(if (selected == null) lobbyText("Report player", "Пожаловаться на игрока") else powerName(selected)) },
        text = {
            Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                if (selected == null) {
                    for (nation in room.people.filterNot { it == room.state.human }) {
                        TextButton({ peer = nation }, Modifier.testTag("expanded:report:$nation")) { Text(powerName(nation)) }
                    }
                } else {
                    Text(lobbyText("Send a player report to the moderator without any message text?", "Отправить модератору жалобу на игрока без текста переписки?"))
                    if (result == false) Text(lobbyText("Could not confirm the report. Try again.", "Не удалось подтвердить жалобу. Повторите попытку."))
                }
            }
        },
        confirmButton = {
            if (selected != null) TextButton({
                busy = true
                scope.launch {
                    try {
                        result = session.reportWaitingPlayer(room.id, selected)
                        if (result == true) show = false
                    } finally {
                        busy = false
                    }
                }
            }, Modifier.testTag("expanded:confirm-report"), enabled = !busy) { Text(lobbyText("Send report", "Отправить жалобу")) }
        },
        dismissButton = { TextButton(dismiss, enabled = !busy) { Text(lobbyText("Cancel", "Отмена")) } },
    )
}

@Composable
internal fun ChatProtectionDialog(
    prompt: ChatProtectionPrompt,
    mail: RoomMessenger,
    parentProperties: DialogProperties,
    onChange: (ChatProtectionPrompt?) -> Unit,
    onResult: (String?) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var busy by remember(prompt) { mutableStateOf(false) }
    var failed by remember(prompt) { mutableStateOf(false) }
    val decline = { if (!busy) onChange(null) }

    fun submit(success: String? = null, operation: suspend () -> Boolean) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try {
                if (operation()) {
                    onResult(success)
                    onChange(null)
                } else if (mail.protectionStorageFailed) {
                    onResult(null)
                    onChange(null)
                } else {
                    failed = true
                }
            } finally {
                busy = false
            }
        }
    }

    val title = when (prompt) {
        ChatProtectionPrompt.Rules -> lobbyText("Chat rules", "Правила чата")
        is ChatProtectionPrompt.Player -> powerName(prompt.peer)
        is ChatProtectionPrompt.Block -> if (prompt.block) lobbyText("Block player", "Заблокировать игрока") else lobbyText("Unblock player", "Разблокировать игрока")
        is ChatProtectionPrompt.Report -> if (prompt.line == null) lobbyText("Report player", "Пожаловаться на игрока") else lobbyText("Report message", "Пожаловаться на сообщение")
    }
    val mayQuote = prompt !is ChatProtectionPrompt.Report || prompt.line?.text?.let(::mayQuoteForReport) != false
    AlertDialog(
        onDismissRequest = decline,
        properties = parentProperties,
        title = { Text(title) },
        text = {
            Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                when (prompt) {
                    ChatProtectionPrompt.Rules -> Text(lobbyText(
                        "Respect other players. Harassment, threats, hate, spam, sexual abuse or exploitation, sharing someone else’s private data, and other harmful content are prohibited. You can block players and report abuse. The moderator can restrict chat access.",
                        "Уважайте других игроков. Запрещены травля, угрозы, ненависть, спам, сексуальное насилие или эксплуатация, публикация чужих личных данных и другие вредные материалы. Можно блокировать игроков и жаловаться на нарушения. Модератор может ограничить доступ к чату.",
                    ))
                    is ChatProtectionPrompt.Player -> {
                        val block = !mail.isBlocked(prompt.peer)
                        TextButton({ onChange(ChatProtectionPrompt.Block(prompt.peer, block)) }, Modifier.testTag("chat:block-player")) {
                            Text(if (block) lobbyText("Block player", "Заблокировать игрока") else lobbyText("Unblock player", "Разблокировать игрока"))
                        }
                        TextButton({ onChange(ChatProtectionPrompt.Report(prompt.peer)) }, Modifier.testTag("chat:report-player")) {
                            Text(lobbyText("Report player", "Пожаловаться на игрока"))
                        }
                    }
                    is ChatProtectionPrompt.Block -> Text(
                        if (prompt.block) lobbyText("Hide this player’s messages and stop sending messages to them in this game.", "Скрыть сообщения этого игрока и прекратить отправку ему сообщений в этой партии.")
                        else lobbyText("You can exchange messages with this player again in this game.", "В этой партии снова можно будет обмениваться сообщениями с этим игроком."),
                    )
                    is ChatProtectionPrompt.Report -> when {
                        prompt.line == null -> Text(lobbyText("Send a player report to the moderator without any message text?", "Отправить модератору жалобу на игрока без текста переписки?"))
                        !mayQuote -> Text(lobbyText("This text may contain a code or exceed the report limit. You can report the player without sharing it.", "В тексте может быть код или он слишком длинный. Можно пожаловаться на игрока без передачи текста."))
                        else -> {
                            Text(lobbyText("Send this exact message to the moderator? The moderator will be able to read it.", "Отправить модератору именно это сообщение? Модератор сможет прочитать его."))
                            Text(prompt.line.text, Modifier.testTag("chat:report-quote"))
                        }
                    }
                }
                if (failed) Text(lobbyText("Could not confirm this action. Try again.", "Не удалось подтвердить действие. Повторите попытку."))
            }
        },
        confirmButton = {
            when (prompt) {
                ChatProtectionPrompt.Rules -> TextButton({ submit { mail.acceptRules() } }, Modifier.testTag("chat:accept-rules"), enabled = !busy) {
                    Text(lobbyText("Accept rules", "Принять правила"))
                }
                is ChatProtectionPrompt.Player -> TextButton(decline) { Text(lobbyText("Close", "Закрыть")) }
                is ChatProtectionPrompt.Block -> TextButton({ submit { mail.setBlocked(prompt.peer, prompt.block) } }, enabled = !busy) { Text(title) }
                is ChatProtectionPrompt.Report -> TextButton(
                    onClick = {
                        if (mayQuote) submit(lobbyText("Report sent.", "Жалоба отправлена.")) { mail.report(prompt.peer, prompt.line) }
                        else onChange(ChatProtectionPrompt.Report(prompt.peer))
                    },
                    modifier = Modifier.testTag("chat:confirm-report"),
                    enabled = !busy,
                ) { Text(if (mayQuote) lobbyText("Send report", "Отправить жалобу") else lobbyText("Report player", "Пожаловаться на игрока")) }
            }
        },
        dismissButton = if (prompt is ChatProtectionPrompt.Player) null else {
            { TextButton(decline, enabled = !busy) { Text(lobbyText("Cancel", "Отмена")) } }
        },
    )
}
