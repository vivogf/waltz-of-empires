package io.github.ray.greatpowers

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.ui.AppSettings
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.RemoteTurn
import io.github.ray.greatpowers.shared.ui.TurnCue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.net.ssl.SSLException

internal enum class ServerConfigResult { SAVED, INVALID, FAILED }

internal enum class FriendsAction { LIST, OPEN, CREATE, PREVIEW, JOIN, START, CANCEL, SUBMIT, CONTROL }

internal enum class LobbyProblem {
    JOIN_CODE, CANCEL_STARTED, AUTH, TLS, OFFLINE, REQUEST_UNCONFIRMED, ROOM_UNAVAILABLE,
    RATE_LIMITED, WAITING_ROOMS, SERVER_UNAVAILABLE, PENDING_SAVE, TURN_CHANGED, ORDERS_REJECTED, CREATE_DISABLED, CREATE_PENDING,
    NATION_TAKEN, ROOMS_FULL, STORAGE,
}

internal fun friendsLobbyProblem(
    action: FriendsAction,
    status: Int?,
    disconnected: Boolean,
    code: String? = null,
): LobbyProblem? {
    if (disconnected && (status == null || status == 404 || status == 409 || status == 422)) {
        return LobbyProblem.OFFLINE
    }
    return when (status) {
        null -> null
        0 -> if (action == FriendsAction.LIST || action == FriendsAction.OPEN) LobbyProblem.OFFLINE
            else LobbyProblem.REQUEST_UNCONFIRMED
        401 -> LobbyProblem.AUTH
        403 -> LobbyProblem.CREATE_DISABLED
        -1 -> LobbyProblem.TLS
        -2 -> LobbyProblem.PENDING_SAVE
        -3 -> LobbyProblem.CREATE_PENDING
        -4 -> LobbyProblem.STORAGE
        404 -> if (action == FriendsAction.JOIN || action == FriendsAction.PREVIEW) LobbyProblem.JOIN_CODE else LobbyProblem.ROOM_UNAVAILABLE
        409 -> when (action) {
            FriendsAction.CANCEL -> LobbyProblem.CANCEL_STARTED
            FriendsAction.JOIN -> LobbyProblem.NATION_TAKEN
            FriendsAction.CREATE -> LobbyProblem.ROOMS_FULL
            else -> LobbyProblem.TURN_CHANGED
        }
        422 -> LobbyProblem.ORDERS_REJECTED
        429 -> if (action == FriendsAction.CREATE && code == "waiting_room_limit") LobbyProblem.WAITING_ROOMS
            else LobbyProblem.RATE_LIMITED
        else -> LobbyProblem.SERVER_UNAVAILABLE
    }
}

internal fun errorAfterFriendsReconnect(error: Int?, awaitingConfirmation: Boolean): Int? =
    when {
        awaitingConfirmation && (error == -2 || error == 429) -> error
        awaitingConfirmation -> 0
        error == -1 || error == 401 -> null
        else -> error
    }

// A full room snapshot is 4 to 31 KB, so ask less often when little can change.
internal fun friendsPollMillis(status: String?, paused: Boolean, disconnected: Boolean): Long = when {
    status == "finished" -> 30_000L
    paused -> 7_500L
    status == null || disconnected -> 5_000L
    else -> 2_500L
}

// An earlier activity can finish writing to disk after its replacement opened the room.
internal fun restoreFriendsOrders(active: Submission?, saved: Submission?) =
    saved != null && (active?.step != saved.step || active.orders != saved.orders)

// Use the same identity as the pending file across screens and recreated sessions.
private data class SendingOrder(val directory: File, val server: String, val room: String, val human: String)
private val sendingOrders = mutableStateMapOf<SendingOrder, Unit>()

private data class PendingTurn(
    val request: Submission,
    val observedOnDisk: Boolean,
    val hasConflictingDraft: Boolean = false,
)

internal fun requirePracticeHost(room: Snapshot): Snapshot {
    check(room.host && room.table != null && room.state.human == PRACTICE_ROOM_OPTIONS.nation &&
        room.state.variant == PRACTICE_ROOM_OPTIONS.variant && room.phaseMinutes == PRACTICE_ROOM_OPTIONS.phaseMinutes &&
        (room.people == listOf("England") || room.people == listOf("England", "France")))
    if (room.status == "running" || room.status == "finished") {
        check(room.people == listOf("England", "France") && room.inviteCode.isEmpty())
    }
    return room
}

private class PracticeEntry(val room: Snapshot, val pass: RoomPass, val capabilities: FriendsGames)

internal class FriendsSession(
    private val repository: GameRepository,
    private val settings: AppSettings,
    private val scope: CoroutineScope,
    private val directory: File,
    private val hosted: FriendsServer?,
    private val credentials: FriendsFiles,
    private val pendingFiles: FriendsFiles = PendingOrderFiles,
    val chat: ChatDependencies? = null,
    private val onRoomCue: (String?, TurnCue?) -> Unit = { _, _ -> },
    private val submissionScope: CoroutineScope = scope,
    private val requestDispatcher: CoroutineDispatcher = Dispatchers.IO,
    val inviteOnlyEndpoint: Boolean = false,
    private val practiceGuest: PracticeGuest? = null,
) {
    init {
        require((hosted?.isPractice == true) == (practiceGuest != null))
        require(practiceGuest == null || inviteOnlyEndpoint && chat != null)
    }

    val isPractice get() = practiceGuest != null
    internal var practiceEnded by mutableStateOf(false)
        private set
    internal var practicePartnerFailed by mutableStateOf(false)
        private set
    private var practiceGuestWork: Job? = null

    internal var tableChatOpen by mutableStateOf(false)
    internal var mail by mutableStateOf<RoomMessenger?>(null)
    private var playChatRulesAccepted by mutableStateOf(false)
    private var playChatRulesRevision = 0L
    internal var chatProtectionFailed by mutableStateOf(false)
    internal var chatProtectionRetry by mutableStateOf(0)
    internal var pass by mutableStateOf<RoomPass?>(null)
    internal var passLoaded by mutableStateOf(false)
    internal var passAttempt by mutableStateOf(0)
    internal var passFailed by mutableStateOf(false)
    private val store = FriendsServerStore(directory, hosted, credentials)
    val hostedAvailable = hosted != null
    var savedPrivateServer by mutableStateOf(
        if (inviteOnlyEndpoint) null else runCatching { store.lastPrivate()?.baseUrl }.getOrNull()
    )
        private set
    var server by mutableStateOf(
        if (inviteOnlyEndpoint) hosted?.takeIf { it.isHosted } else runCatching { store.load() }.getOrNull()
    )
        private set
    private var api = server?.let { FriendsApi(directory, it, credentials, pendingFiles) }
    var canCreate by mutableStateOf(server?.isHosted == false)
        private set
    private var canChat by mutableStateOf<Boolean?>(null)
    var canInvite by mutableStateOf(false)
        private set
    var canExpand by mutableStateOf(false)
        private set
    var joinChoice by mutableStateOf<FriendsJoinChoice?>(null)
        private set
    private var pendingCreateOptions: RoomCreateOptions? = null
    var loadingGames by mutableStateOf(false)
        private set
    var hasLoadedGames by mutableStateOf(false)
        private set
    var savingServer by mutableStateOf(false)
        private set
    var games by mutableStateOf<List<Snapshot>>(emptyList())
        private set
    var room by mutableStateOf<Snapshot?>(null)
        private set
    var board by mutableStateOf<GameStateHolder?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var disconnected by mutableStateOf(false)
        private set
    private var error by mutableStateOf<Int?>(null)
    private var errorCode by mutableStateOf<String?>(null)
    private var errorAction by mutableStateOf(FriendsAction.LIST)
    private var errorControlAction: String? = null
    var lobbyVisit by mutableStateOf(0)
        private set
    val problem get() = friendsLobbyProblem(errorAction, error, disconnected, errorCode)
    val joining get() = busy && errorAction == FriendsAction.JOIN
    val creating get() = busy && errorAction == FriendsAction.CREATE
    private var pending by mutableStateOf<PendingTurn?>(null)
    val hasUnconfirmedOrders get() = pending != null
    val hasConflictingDraft get() = pending?.hasConflictingDraft == true
    val submittingOrders get() = room?.let(::sendingKey)?.let { it in sendingOrders } == true
    private var action: Job? = null
    private var generation = 0
    private var fetching = false
    private var refreshQueued = false

    suspend fun configureServer(address: String, accessKey: String): ServerConfigResult {
        val next = try {
            FriendsServer.parse(address, accessKey)
        } catch (_: IllegalArgumentException) {
            return ServerConfigResult.INVALID
        }
        return selectServer { next }
    }

    suspend fun useHosted() = selectServer { hosted }
    suspend fun useSavedPrivate() = selectServer { store.lastPrivate() }

    suspend fun hostedFingerprint(): String? {
        val captured = api?.takeIf { server?.isHosted == true } ?: return null
        return try {
            withContext(Dispatchers.IO) { captured.fingerprint() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun selectServer(load: () -> FriendsServer?): ServerConfigResult {
        if (inviteOnlyEndpoint || savingServer || busy) return ServerConfigResult.FAILED
        savingServer = true
        generation++
        try {
            val next = withContext(Dispatchers.IO) {
                load()?.also(store::save)
            } ?: return ServerConfigResult.FAILED
            api = FriendsApi(directory, next, credentials, pendingFiles)
            server = next
            if (!next.isHosted && !next.isLoopback) savedPrivateServer = next.baseUrl
            games = emptyList()
            hasLoadedGames = false
            canCreate = !next.isHosted
            canChat = null
            canExpand = false
            canInvite = false
            disconnected = false
            resetRoom()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return ServerConfigResult.FAILED
        } finally {
            savingServer = false
        }
        refresh()
        return ServerConfigResult.SAVED
    }

    private fun setError(
        status: Int?,
        code: String? = null,
        action: FriendsAction? = null,
        controlAction: String? = null,
    ) {
        if (action != null) errorAction = action
        error = status
        errorCode = if (status != null) code else null
        errorControlAction = when {
            status == null -> null
            action == FriendsAction.CONTROL -> controlAction
            action != null -> null
            else -> errorControlAction
        }
    }

    private fun connected() {
        disconnected = false
        val nextError = errorAfterFriendsReconnect(
            if (errorAction == FriendsAction.LIST || errorAction == FriendsAction.OPEN) null else error,
            pending != null,
        )
        setError(nextError, if (nextError == 429 && pending == null) errorCode else null)
        if (pending != null) errorAction = FriendsAction.SUBMIT
    }

    fun lobby() {
        if (isPractice) {
            leavePractice()
            return
        }
        lobbyVisit++
        resetRoom()
        refresh()
    }

    fun openPractice() {
        val guest = practiceGuest ?: return
        val endpoint = checkNotNull(server)
        val vault = checkNotNull(chat).vault
        if (busy || room != null) return
        practiceEnded = false
        practicePartnerFailed = false
        change(FriendsAction.CREATE, { transport ->
            val entryContext = currentCoroutineContext()
            val list = transport.games()
            entryContext.ensureActive()
            check(playChatReady(list))
            val active = list.games.filter { it.status == "waiting" || it.status == "running" }
            check(active.size <= 1)
            val fingerprint = guest.fingerprint()
            entryContext.ensureActive()
            val listed = active.singleOrNull()
            val current = if (listed != null) {
                requirePracticeHost(listed)
                requirePracticeHost(transport.open(listed.id))
            } else {
                check(list.canCreate == true)
                requirePracticeHost(transport.create(PRACTICE_ROOM_OPTIONS, practiceGuest = fingerprint))
            }
            entryContext.ensureActive()
            if (current.status == "cancelled" || current.status == "expired") throw ApiFailure(404)
            val roomPass = try {
                val loaded = checkNotNull(RoomPass.load(
                    vault, transport, endpoint.baseUrl, current.id,
                    create = current.status == "waiting" && current.people == listOf("England"),
                ))
                if (listed != null && current.status in setOf("waiting", "running")) {
                    entryContext.ensureActive()
                    transport.acknowledgePracticeCreation(current, fingerprint)
                }
                loaded
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                throw InviteStorageFailure()
            }
            PracticeEntry(current, roomPass, list)
        }) { entry ->
            updateCapabilities(entry.capabilities, playChatRulesRevision)
            show(entry.room)
            pass = entry.pass
            passLoaded = true
        }
    }

    fun leavePractice() {
        if (!isPractice) return
        lobbyVisit++
        resetRoom()
        practiceEnded = false
        practicePartnerFailed = false
    }

    fun retryPracticePartner() {
        if (isPractice && room != null && !practiceEnded) practicePartnerFailed = false
    }

    private fun endPractice() {
        leavePractice()
        practiceEnded = true
    }

    private fun resetRoomChat() {
        practiceGuestWork?.cancel()
        tableChatOpen = false
        mail = null
        chatProtectionFailed = false
        pass = null
        passLoaded = false
        passFailed = false
    }

    private fun resetRoom() {
        resetRoomChat()
        generation++
        action?.cancel()
        action = null
        busy = false
        pending = null
        setError(null)
        joinChoice = null
        room = null
        board = null
        onRoomCue(null, null)
    }

    // Someone else took the chosen country, so offer what is still free.
    private fun refreshChoice(captured: FriendsApi) {
        val code = joinChoice?.code ?: return
        scope.launch {
            val preview = try {
                withContext(requestDispatcher) { previewInvitation(captured, code) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@launch
            }
            if (joinChoice?.code == code) joinChoice = FriendsJoinChoice(code, preview)
        }
    }

    private fun show(next: Snapshot) {
        if (isPractice) {
            requirePracticeHost(next)
            if (next.status == "cancelled" || next.status == "expired") {
                endPractice()
                return
            }
        }
        val previous = room
        if (friendsSnapshotStale(previous?.id, previous?.step ?: 0, next.id, next.step)) return
        if (previous?.id == next.id && previous.expanded) {
            check(next.expanded && (next.table == null) == (previous.table == null) && next.phaseMinutes == previous.phaseMinutes &&
                next.state.variant == previous.state.variant && next.people.take(previous.people.size) == previous.people)
        }
        val reconnected = disconnected
        val newSeat = previous?.state?.human != next.state.human
        if (previous != null && (previous.id != next.id || newSeat)) resetRoomChat()
        val newPhase = previous?.id != next.id || previous.step != next.step || newSeat
        val retrySubmission = next.retry
        if (newPhase || previous.status != next.status || previous.ready != next.ready || previous.delegated != next.delegated ||
            restoreFriendsOrders(pending?.request, retrySubmission)
        ) {
            pending = retrySubmission?.let { PendingTurn(it, observedOnDisk = true) }
            setError(null)
            board = if (next.status == "running" || next.status == "finished") {
                val state = if (retrySubmission == null) next.state else next.state.copy(
                    pendingOrders = mapOf(next.state.human to retrySubmission.orders),
                )
                val remote = RemoteTurn(
                    state,
                    next.legal,
                    next.last,
                    next.canDraft,
                    awaitingConfirmation = retrySubmission != null,
                ) { orders ->
                    if (room?.id == next.id && room?.step == next.step && room?.editable == true) {
                        if (submittingOrders) {
                            board?.remoteRejected()
                        } else {
                            pending = PendingTurn(Submission(next.step, orders), observedOnDisk = false)
                            retry()
                        }
                    }
                }
                GameStateHolder(repository, scope, settings = settings, remote = remote).also {
                    if (!newPhase) it.dismissResults()
                }
            } else null
            // Reopening a game shows its latest result but must not replay the turn sound. A
            // response that ends a disconnect is a catch-up too, even when its step advanced.
            val advanced = friendsTurnAdvanced(
                previous?.id?.takeUnless { newSeat },
                previous?.step ?: 0,
                next.id,
                next.step,
                reconnected = reconnected,
            )
            onRoomCue(if (board == null) null else next.id, if (advanced) TurnCue.of(next.state, next.last?.phases.orEmpty()) else null)
        } else if (retrySubmission != null && pending?.observedOnDisk == false) {
            pending = PendingTurn(retrySubmission, observedOnDisk = true)
        } else if (retrySubmission == null && pending?.observedOnDisk == true) {
            // Another session can remove a rejected retry without any change to the server phase.
            pending = null
            setError(null)
            board?.remoteRejected()
        }
        val resumeConfirmedByRead = error == 0 && errorControlAction == "resume" && previous?.paused == true
        val staleControlRejection = error in setOf(400, 409) && errorControlAction in setOf("resume", "watch")
        if (previous?.id == next.id && !next.paused && errorAction == FriendsAction.CONTROL && pending == null &&
            (resumeConfirmedByRead || staleControlRejection)
        ) {
            setError(null)
        }
        board?.setRemotePaused(next.paused)
        room = next
        joinChoice = null
        if (next.status == "cancelled") games = games.filterNot { it.id == next.id }
        connected()
    }

    suspend fun roomPass(current: Snapshot): RoomPass? {
        val endpoint = server?.takeIf { it.isHosted } ?: return null
        val transport = api ?: return null
        val vault = chat?.vault ?: return null
        if (current.table == null) return null
        return withContext(Dispatchers.IO) {
            RoomPass.load(vault, transport, endpoint.baseUrl, current.id, create = false)
        }
    }

    suspend fun openChatProtections(current: Snapshot): ChatProtections {
        val endpoint = checkNotNull(server?.takeIf { it.isHosted })
        val transport = checkNotNull(api)
        check(inviteOnlyEndpoint && canChat == true && current.id == room?.id && current.table != null && current.seat >= 0)
        val blocks = File(directory, "play-chat-blocks-${current.id}-${current.seat}${endpoint.storageSuffix}")
        return ChatProtections.load(
            blocks,
            credentials,
            rulesAccepted = { playChatRulesAccepted },
            acceptRules = { pair ->
                check(api === transport && room?.id == current.id)
                withContext(requestDispatcher) { transport.acceptChatRules(pair) }
                if (api === transport) {
                    playChatRulesRevision++
                    playChatRulesAccepted = true
                }
            },
            report = { pair, sequence, text ->
                check(api === transport && room?.id == current.id)
                withContext(requestDispatcher) { transport.reportChat(pair, sequence, text) }
            },
            allowedPairs = chatPeers().map { it.target.context.roomId }.toSet(),
        )
    }

    val canReportWaitingPlayers get() = inviteOnlyEndpoint && canChat == true && !disconnected

    suspend fun reportWaitingPlayer(roomId: String, nation: String): Boolean {
        val current = room?.takeIf { it.id == roomId && it.table != null } ?: return false
        val transport = api?.takeIf { canReportWaitingPlayers } ?: return false
        val other = current.people.indexOf(nation)
        if (current.seat < 0 || other < 0 || current.seat == other) return false
        return try {
            withContext(requestDispatcher) { transport.reportChat(chatPairId(current, other), 0, null) }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    private fun chatPairId(game: Snapshot, seat: Int) = "${game.id}_${minOf(seat, game.seat)}_${maxOf(seat, game.seat)}"

    fun chatPeers(): List<FriendsChatPeer> {
        val endpoint = server?.takeIf { it.isHosted } ?: return emptyList()
        val game = room ?: return emptyList()
        val transport = api ?: return emptyList()
        if (chat == null || canChat != true || game.status !in setOf("running", "finished")) return emptyList()
        if (!game.expanded) {
            val nation = if (game.seat == 0) "Germany" else "France"
            return listOf(FriendsChatPeer(nation, ChatTarget(ChatCipherContext(endpoint.baseUrl, game.id, game.seat), transport)))
        }
        return game.people.mapIndexedNotNull { seat, nation ->
            if (seat == game.seat) return@mapIndexedNotNull null
            val low = minOf(seat, game.seat)
            val pair = chatPairId(game, seat)
            val context = ChatCipherContext(endpoint.baseUrl, pair, if (game.seat == low) 0 else 1)
            FriendsChatPeer(nation, ChatTarget(context, transport))
        }
    }

    // The Android and desktop form reads the variants from the same local engine as the board.
    suspend fun loadVariants() = repository.variants()

    fun create(options: RoomCreateOptions? = null) {
        if (isPractice) return
        if (inviteOnlyEndpoint && (!canInvite || disconnected || options?.inviteOnly != true)) return
        if (canCreate && (options == null || canExpand)) change(FriendsAction.CREATE) { it.create(options) }
    }

    fun retryCreate() = create(pendingCreateOptions)

    private fun previewInvitation(api: FriendsApi, code: String): JoinPreview =
        api.preview(code).also { if (inviteOnlyEndpoint && !it.inviteOnly) throw ApiFailure(404) }

    fun preview(code: String) {
        if (isPractice) return
        if (!canExpand || !FRIENDS_CODE.matches(code) || inviteOnlyEndpoint && (!canInvite || disconnected)) return
        joinChoice = null
        change(FriendsAction.PREVIEW, { previewInvitation(it, code) }) { choice ->
            joinChoice = FriendsJoinChoice(code, choice)
            connected()
        }
    }

    fun join(code: String, nation: String? = null, pass: String? = null) {
        if (isPractice) return
        val selected = if (canExpand) {
            val choice = joinChoice?.takeIf { it.code == code }?.preview ?: return
            if (choice.phaseMinutes == 0) null else nation?.takeIf { it in choice.available } ?: return
        } else null
        val secureId = joinChoice?.preview?.takeIf { it.inviteOnly }?.roomId
        val secure = secureId != null
        if (inviteOnlyEndpoint && (!canInvite || disconnected || !secure)) return
        if (secure && chat == null) return
        if (pass != null && (!secure || !RoomPass.valid(pass))) return
        val endpoint = server ?: return
        change(FriendsAction.JOIN) { api ->
            // A lost join response must not strand the seat without its invitation.
            if (secureId != null && pass != null) {
                try {
                    RoomPass.save(checkNotNull(chat).vault, api, endpoint.baseUrl, secureId, pass)
                } catch (_: Exception) {
                    throw InviteStorageFailure()
                }
            }
            val next = api.join(code, selected, invited = secure)
            check((next.table != null) == secure && (!secure || next.id == secureId))
            next
        }
    }

    fun open(game: Snapshot) {
        if (isPractice) return
        if (inviteOnlyEndpoint && (!canInvite || disconnected || game.table == null)) return
        change(FriendsAction.OPEN) { it.open(game.id) }
    }

    fun startNow() {
        val current = room ?: return
        if (isPractice && (current.people != listOf("England", "France") || practicePartnerFailed || disconnected)) return
        if (current.expanded && current.host && current.status == "waiting" && (current.table == null || current.people.size >= 2)) {
            change(FriendsAction.START) { it.start(current.id) }
        }
    }

    fun control(action: String, nation: String = "") {
        val current = room ?: return
        if (isPractice && action == "host") return
        if (current.table != null && !submittingOrders && !hasUnconfirmedOrders) {
            runChange(FriendsAction.CONTROL, { it.control(current, action, nation) }, ::show, action)
        }
    }

    fun cancelInvite() {
        val current = room ?: return
        if (current.status == "waiting" || current.status == "expired") {
            change(FriendsAction.CANCEL) { it.cancel(current.id) }
        }
    }

    fun retry() {
        if (submittingOrders) return
        val current = room
        val submission = pending?.request
        if (submission != null && current != null) change(FriendsAction.SUBMIT) { it.submit(current.id, submission, current.state.human) }
        else refresh()
    }

    private fun sendingKey(game: Snapshot): SendingOrder? =
        server?.let { SendingOrder(directory.absoluteFile, it.storageSuffix, game.id, game.state.human) }

    private fun change(kind: FriendsAction, request: suspend (FriendsApi) -> Snapshot) =
        runChange(kind, request, ::show, null)

    private fun <T> change(kind: FriendsAction, request: suspend (FriendsApi) -> T, showResult: (T) -> Unit) =
        runChange(kind, request, showResult, null)

    private fun <T> runChange(
        kind: FriendsAction,
        request: suspend (FriendsApi) -> T,
        showResult: (T) -> Unit,
        controlAction: String?,
    ) {
        if (busy || savingServer) return
        val captured = api ?: return
        val order = if (kind == FriendsAction.SUBMIT) room?.let(::sendingKey) ?: return else null
        if (order != null && synchronized(sendingOrders) { sendingOrders.put(order, Unit) != null }) return
        val ticket = ++generation
        busy = true
        setError(null, action = kind)
        val actionScope = if (order != null) submissionScope else scope
        val job = actionScope.launch {
            try {
                val result = withContext(requestDispatcher) { request(captured) }
                if (!scope.isActive || ticket != generation) return@launch
                showResult(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!scope.isActive || ticket != generation) return@launch
                if (e is SSLException) {
                    disconnected = true
                    setError(-1)
                } else if (e is EarlierOrdersPending) {
                    // Retry must send the earlier file. Keep the new orders on the current board as a draft.
                    pending = PendingTurn(e.saved, observedOnDisk = true, hasConflictingDraft = true)
                } else if (e is PendingWriteFailure) {
                    setError(-2)
                } else if (e is InviteStorageFailure) {
                    setError(-4)
                } else if (e is PendingCreationMismatch) {
                    pendingCreateOptions = e.options
                    setError(-3)
                } else if (e is ApiFailure) {
                    setError(e.status, e.code, action = kind, controlAction = controlAction)
                    if (e.status == 401) disconnected = true
                    if (kind == FriendsAction.CREATE && e.status == 403) canCreate = false
                    if (kind == FriendsAction.JOIN && e.status == 409) refreshChoice(captured)
                    if (kind == FriendsAction.SUBMIT && e.rejected) {
                        pending = null
                        board?.remoteRejected()
                    }
                } else {
                    disconnected = true
                    setError(0, action = kind, controlAction = controlAction)
                }
            } finally {
                if (isActive && scope.isActive && ticket == generation) {
                    busy = false
                    if (error != null && error != 401 && error != -1 && error != -2 &&
                        !(error == 429 && errorCode == "waiting_room_limit")) refresh()
                }
            }
        }
        if (order == null) {
            action = job
        } else {
            job.invokeOnCompletion { synchronized(sendingOrders) { sendingOrders.remove(order) } }
        }
    }

    fun refresh() {
        scope.launch { fetch(queueIfBusy = true) }
    }

    suspend fun poll() {
        while (true) {
            if (fetch() && isPractice) advancePracticeGuest()
            // Check again each tick, so a newly opened room does not wait out a slow interval.
            var waited = 0L
            do {
                delay(2500L)
                waited += 2500L
            } while (waited < friendsPollMillis(room?.status, room?.paused == true, disconnected))
        }
    }

    private suspend fun advancePracticeGuest() = coroutineScope {
        val guest = practiceGuest ?: return@coroutineScope
        val current = room ?: return@coroutineScope
        val currentPass = pass ?: return@coroutineScope
        if (busy || disconnected || practicePartnerFailed || current.status !in setOf("waiting", "running")) {
            return@coroutineScope
        }
        val work = currentCoroutineContext().job
        practiceGuestWork = work
        try {
            guest.advance(current, currentPass, playChatRulesAccepted)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (room?.id == current.id) practicePartnerFailed = true
        } finally {
            if (practiceGuestWork === work) practiceGuestWork = null
        }
    }

    private suspend fun fetch(queueIfBusy: Boolean = false): Boolean {
        if (busy || savingServer || isPractice && (room == null || practiceEnded)) return false
        if (fetching) {
            if (queueIfBusy) refreshQueued = true
            return false
        }
        val captured = api ?: return false
        // Discard a GET that started before a submission, Back or a server change.
        val ticket = ++generation
        val id = room?.id
        val rulesRevision = playChatRulesRevision
        fetching = true
        loadingGames = id == null && (queueIfBusy || !hasLoadedGames)
        try {
            if (id == null) {
                val list = withContext(Dispatchers.IO) { captured.games() }
                if (ticket != generation) return false
                games = list.games.filter { it.status != "cancelled" && (!inviteOnlyEndpoint || it.table != null) }
                canCreate = if (server?.isHosted == true) list.canCreate == true else true
                updateCapabilities(list, rulesRevision)
                hasLoadedGames = true
                connected()
            } else {
                val checkCapabilities = canChat == null || inviteOnlyEndpoint && (disconnected || canChat != true)
                if (chat != null && server?.isHosted == true && checkCapabilities) {
                    val capabilities = withContext(Dispatchers.IO) { captured.games() }
                    if (ticket != generation) return false
                    updateCapabilities(capabilities, rulesRevision)
                }
                val next = try {
                    withContext(Dispatchers.IO) { captured.open(id) }
                } catch (e: ApiFailure) {
                    if (isPractice && e.status == 404 && ticket == generation) {
                        endPractice()
                        return false
                    }
                    throw e
                }
                if (ticket != generation) return false
                show(next)
            }
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (ticket != generation) return false
            disconnected = true
            // A failed read must retain a locally saved order or its write failure.
            if (pending == null) {
                val nextAction = if (id == null) FriendsAction.LIST else FriendsAction.OPEN
                when (e) {
                    is SSLException -> setError(-1, action = nextAction)
                    is ApiFailure -> setError(e.status, e.code, action = nextAction)
                    else -> setError(0, action = nextAction)
                }
            }
            return false
        } finally {
            fetching = false
            loadingGames = false
            if (refreshQueued) {
                refreshQueued = false
                if (scope.isActive) refresh()
            }
        }
    }

    private fun playChatReady(list: FriendsGames) = list.canExpand == true && list.canInvite == true &&
        list.canChat == true && chat != null && list.canModerate == true &&
        list.chatRulesVersion == PLAY_CHAT_RULES_VERSION && list.chatRulesAccepted != null

    private fun updateCapabilities(list: FriendsGames, rulesRevision: Long) {
        canExpand = list.canExpand == true
        val supportsInvites = canExpand && list.canInvite == true
        val readyForPlay = playChatReady(list)
        canChat = list.canChat == true && (!inviteOnlyEndpoint || readyForPlay)
        canInvite = supportsInvites && (!inviteOnlyEndpoint || readyForPlay)
        if (inviteOnlyEndpoint) {
            if (!readyForPlay) mail = null
            // A list request sent before the acceptance acknowledgement can still carry the old value.
            if (rulesRevision == playChatRulesRevision) playChatRulesAccepted = readyForPlay && list.chatRulesAccepted == true
        }
    }
}
