package io.github.ray.greatpowers

import java.util.Locale
import kotlinx.serialization.Serializable

internal val FRIENDS_PHASES = listOf(1, 5, 60, 720, 1440)
internal val FRIENDS_CODE = Regex("[A-Z2-7]{8}")

internal data class ParsedInvite(val code: String, val pass: String?)

internal fun formatInviteCode(code: String): String =
    if (FRIENDS_CODE.matches(code)) "${code.take(4)}-${code.drop(4)}" else code

internal fun parseInviteInput(raw: String): ParsedInvite? {
    val cleaned = raw
        .replace("\u200B", "")
        .replace("\uFEFF", "")
        .trim()
    if (cleaned.isEmpty()) return null
    val dot = cleaned.indexOf('.')
    if (dot >= 0) {
        val codePart = normalizeCodePart(cleaned.substring(0, dot))
        if (!FRIENDS_CODE.matches(codePart)) return null
        val passPart = cleaned.substring(dot + 1)
        if (passPart.isEmpty() || !RoomPass.valid(passPart)) return null
        return ParsedInvite(code = codePart, pass = passPart)
    }
    val codePart = normalizeCodePart(cleaned)
    if (!FRIENDS_CODE.matches(codePart)) return null
    return ParsedInvite(code = codePart, pass = null)
}

internal const val FRIENDS_CODE_SEPARATORS =
    " \t\n\r\u00A0\u2009\u202F\u200B\u200D\uFEFF-\u2010\u2011\u2012\u2013\u2014\u2212"

private fun normalizeCodePart(part: String) = part.filterNot { it in FRIENDS_CODE_SEPARATORS }.uppercase(Locale.ROOT)

// This list follows the deployed server, not the client's offline map catalog.
internal val FRIENDS_CREATE_VARIANTS = setOf(
    "classical", "classical-fva", "classical-gvi", "coldwar", "ancientmediterranean", "civilwar",
    "wwii", "southamerica4", "northseawars", "treatyofverdun", "hundred", "atlanticcolonies",
)

internal data class RoomCreateOptions(val variant: String, val nation: String, val phaseMinutes: Int, val inviteOnly: Boolean = false) {
    init {
        require(variant.isNotBlank() && nation.isNotBlank() && phaseMinutes in FRIENDS_PHASES)
    }
}

@Serializable
internal class JoinPreview(
    val variant: String,
    val phaseMinutes: Int,
    val status: String,
    val available: List<String>,
    val people: List<String>,
    val inviteOnly: Boolean = false,
    val roomId: String = "",
) {
    init {
        require(status in setOf("waiting", "running") && variant.isNotEmpty())
        require(phaseMinutes == 0 || phaseMinutes in FRIENDS_PHASES)
        if (inviteOnly) require(status == "waiting" && phaseMinutes > 0 && roomId.matches(Regex("[0-9a-f]{32}")))
        require(available.distinct() == available && people.distinct() == people && available.none { it in people })
    }
}

internal data class FriendsJoinChoice(val code: String, val preview: JoinPreview)
internal data class FriendsChatPeer(val nation: String, val target: ChatTarget)

@Serializable
internal data class TableAction(val step: Int, val action: String, val nation: String)

@Serializable
internal class TableState(
    val host: String,
    val paused: String,
    val vote: String,
    val limit: Int,
    val missed: Int,
    val active: List<String>,
    val bots: List<String>,
    val returning: List<String>,
    val agreed: List<String>,
    val computer: List<String> = emptyList(),
) {
    fun validate(room: Snapshot) {
        require(room.expanded && host in room.people)
        require(limit == missLimit(room.phaseMinutes) && missed in 0..limit)
        require(paused in setOf("", "empty", "vote", "watch") && vote in setOf("", "pause", "draw"))
        require(paused.isEmpty() || vote.isEmpty())
        require(computer.none { it in room.people } && computer.distinct() == computer)
        val members = active + bots
        require(members.all { it in room.people } && members.distinct() == members)
        require(returning.all { it in bots } && agreed.all { it in active })
        if (room.step > 0) require(room.inviteCode.isEmpty() && room.available.isEmpty())
        if (room.status == "running") require((room.deadline > 0) == paused.isEmpty())
    }
}

internal fun missLimit(minutes: Int) = if (minutes <= 5) 3 else 2

internal fun inviteRules(minutes: Int): String {
    val limit = missLimit(minutes)
    return lobbyText(
        "The host starts with 2+ players. Bots fill free seats. No late joins. " +
            "Miss $limit movement turns in a row and a bot takes over. When everyone reaches the limit, play pauses. Confirm even to hold.",
        "Ведущий запускает игру, когда соберутся хотя бы двое. Остальные места займут боты. После старта вход закрыт. " +
            "Пропустите $limit хода подряд — вас заменит бот. Когда лимита достигнут все, игра встанет на паузу. " +
            "Подтвердите ход, даже если стоите на месте. Отступления и пополнения не считаются.",
    )
}
