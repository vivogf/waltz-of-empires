package io.github.ray.greatpowers

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.ray.greatpowers.shared.ui.*
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private fun localTime(time: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(time))

internal fun pastedFriendsCode(text: CharSequence?): String? {
    val code = text?.toString()?.filterNot { it.isWhitespace() || it == '-' }?.uppercase() ?: return null
    return code.takeIf { it.matches(Regex("[A-Z2-7]{8}")) }
}

private fun copyLobbyText(context: Context, label: String, text: String, sensitive: Boolean): Boolean {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
    val clip = ClipData.newPlainText(label, text)
    if (sensitive && Build.VERSION.SDK_INT >= 33) {
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }
    clipboard.setPrimaryClip(clip)
    return true
}

internal fun MainActivity.friendsScreen(app: GreatPowersApplication): @Composable () -> Unit = {
    val scope = rememberCoroutineScope()
    val fixedServer = BuildConfig.FRIENDS_FIXED_SERVER
    val hosted = remember {
        if (BuildConfig.FRIENDS_QA_PORT != 0) {
            FriendsServer.qaLocalhost(BuildConfig.FRIENDS_QA_PORT)
        } else {
            BuildConfig.FRIENDS_HOSTED_URL.takeIf { it.isNotEmpty() }?.let {
                if (fixedServer) FriendsServer.playHosted(it) else FriendsServer.hosted(it)
            }
        }
    }
    val ordinary = remember(hosted) {
        FriendsSession(
            app.repository,
            app.settings,
            scope,
            app.noBackupFilesDir,
            hosted,
            AndroidFriendsFiles,
            chat = ChatDependencies(TinkChatCipher, AndroidChatVault(app.noBackupFilesDir)),
            onRoomCue = gameAudio::friendsChanged,
            submissionScope = CoroutineScope(app.appScope.coroutineContext + Dispatchers.Main.immediate),
            inviteOnlyEndpoint = fixedServer,
        )
    }
    val practiceGreeting = rememberUpdatedState(stringResource(R.string.practice_chat_greeting))
    val practice = remember(hosted) {
        val endpoint = when {
            !fixedServer -> null
            BuildConfig.FRIENDS_QA_PORT != 0 -> FriendsServer.qaPracticeLocalhost(BuildConfig.FRIENDS_QA_PORT)
            else -> hosted?.let { FriendsServer.practiceFor(it) }
        } ?: return@remember null
        val directory = File(app.noBackupFilesDir, "friends-practice")
        val host = File(directory, "host")
        val guest = File(directory, "guest")
        FriendsSession(
            app.repository,
            app.settings,
            scope,
            host,
            endpoint,
            AndroidFriendsFiles,
            chat = ChatDependencies(TinkChatCipher, AndroidChatVault(host, "waltz-practice-host-v1")),
            onRoomCue = gameAudio::friendsChanged,
            submissionScope = CoroutineScope(app.appScope.coroutineContext + Dispatchers.Main.immediate),
            inviteOnlyEndpoint = true,
            practiceGuest = PracticeGuest(
                FriendsApi(guest, endpoint, AndroidFriendsFiles, AndroidFriendsFiles),
                AndroidChatVault(guest, "waltz-practice-guest-v1"),
                greetingText = { practiceGreeting.value },
            ),
        )
    }
    var showPractice by remember { mutableStateOf(false) }
    val session = if (showPractice && practice != null) practice else ordinary
    val leavePractice = {
        practice?.leavePractice()
        showPractice = false
    }
    DisposableEffect(session) { onDispose { gameAudio.friendsChanged(null, null) } }
    LaunchedEffect(session) {
        val minimum = if (session.isPractice) Lifecycle.State.RESUMED else Lifecycle.State.STARTED
        lifecycle.repeatOnLifecycle(minimum) { session.poll() }
    }
    val activityState by lifecycle.currentStateFlow.collectAsState()
    val chatForeground = activityState.isAtLeast(Lifecycle.State.RESUMED)
    val room = session.room
    InvitationActivity(session, chatForeground)
    val board = session.board
    val nav = app.navigator
    val overlays by nav.nav.collectAsState()
    var serverSettingsOpen by remember { mutableStateOf(false) }
    val back = {
        when {
            session.isPractice -> leavePractice()
            session.savingServer -> Unit
            serverSettingsOpen -> serverSettingsOpen = false
            room != null -> session.lobby()
            else -> nav.setMode(AppMode.Home)
        }
    }
    BackHandler(enabled = overlays.top == null) {
        if (board?.back() != true) back()
    }
    if (board != null && room != null) {
        val results by board.results.collectAsState()
        val leave = {
            nav.setMode(AppMode.Friends)
            if (session.isPractice) leavePractice() else session.lobby()
        }
        val chatProperties = DialogProperties(
            securePolicy = SecureFlagPolicy.SecureOn,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        )
        val chat: @Composable () -> Unit = { FriendsChatEntry(session, chatProperties, chatForeground) }
        val showStatus = when {
            session.isPractice && session.practicePartnerFailed -> true
            room.expanded -> room.needsNotice || session.server == null || session.problem != null || session.hasUnconfirmedOrders || session.disconnected
            else -> (results == null && !room.state.finished) || session.chatPeers().isNotEmpty()
        }
        GamePlayScreen(
            board, Modifier.fillMaxSize(),
            onHome = leave, onNewGame = leave, onRules = nav::openRules,
            onSettings = { nav.push(Overlay.Settings) },
            menuOpen = Overlay.Menu in overlays.overlays,
            onMenuOpen = { if (it) nav.push(Overlay.Menu) else nav.close(Overlay.Menu) },
            scoresOpen = Overlay.Scores in overlays.overlays,
            onScoresOpen = { if (it) nav.push(Overlay.Scores) else nav.close(Overlay.Scores) },
            readyEnabled = room.editable && !session.busy && !session.hasUnconfirmedOrders && !session.submittingOrders,
            topAction = if (room.expanded) {
                {
                    if (session.isPractice) {
                        Column {
                            Glass(shape = RoundedCornerShape(6.dp), high = true, blockMap = false) {
                                Text(
                                    stringResource(R.string.practice_board_partner),
                                    Modifier.testTag("friends:practice-board").padding(horizontal = 6.dp),
                                    color = Palette.Gold,
                                    style = HudText.small,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            ExpandedGameStatus(session, room, chat)
                        }
                    } else {
                        ExpandedGameStatus(session, room, chat)
                    }
                }
            } else null,
            panelHeader = if (!showStatus) null else {
                {
                    Glass(Modifier.testTag(if (room.expanded) "friends:warning" else "friends:status")) {
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(10.dp)) {
                            if (!room.expanded && results == null && !room.state.finished) {
                                Text(room.statusLine(), color = Palette.Gold, style = MaterialTheme.typography.bodyMedium)
                                Text(stringResource(if (room.opponentReady) R.string.friend_ready else R.string.friend_thinking),
                                    color = Palette.Text2, style = MaterialTheme.typography.bodySmall)
                            }
                            if (room.expanded || (results == null && !room.state.finished)) Problem(session)
                            if (session.isPractice && session.practicePartnerFailed) PracticePartnerRetry(session)
                            if (room.needsNotice) TableNotice(session, room)
                            if (!room.expanded) chat()
                        }
                    }
                }
            },
        )
        TableChatDialog(session, room, chatProperties, chatForeground)
    } else {
        Box(Modifier.fillMaxSize()) {
            HomeBackdrop(variant = "classical", state = null)
            Box(Modifier.fillMaxSize().overlaySafePadding().imePadding().padding(12.dp), contentAlignment = Alignment.Center) {
                GlassCard(Modifier.widthIn(max = 760.dp).fillMaxWidth()) {
                    SheetHeader(
                        stringResource(when {
                            session.isPractice -> R.string.practice_match
                            serverSettingsOpen -> R.string.friends_server
                            else -> R.string.mine
                        }),
                        if (session.savingServer) null else back,
                    )
                    val copyInvite = { value: String -> copyLobbyText(this@friendsScreen, "Waltz", value, sensitive = true) }
                    if (!session.isPractice && room == null && practice != null) {
                        GoldButton(
                            stringResource(R.string.practice_match),
                            {
                                showPractice = true
                                practice.openPractice()
                            },
                            Modifier.testTag("friends:practice"),
                        )
                    }
                    when {
                        session.isPractice -> PracticeWaiting(session, leavePractice)
                        fixedServer && room == null && (!session.canInvite || session.disconnected) ->
                            FixedServerStatus(session)
                        fixedServer -> ExpandedLobbySection(
                            session, room, copyInvite,
                            copyInstallationCode = { copyLobbyText(this@friendsScreen, getString(R.string.friends_fingerprint), it, sensitive = false) },
                            onServerSettings = null,
                        )
                        serverSettingsOpen -> ServerSettings(session) { serverSettingsOpen = false }
                        room == null && session.canExpand || room?.expanded == true ->
                            ExpandedLobbySection(session, room, copyInvite) { serverSettingsOpen = true }
                        room == null -> Lobby(session) { serverSettingsOpen = true }
                        else -> RoomWaiting(session, back)
                    }
                }
            }
        }
    }
}

@Composable
private fun PracticeWaiting(session: FriendsSession, onBack: () -> Unit) {
    val room = session.room
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.practice_explanation), color = Palette.Text2)
        when {
            session.practiceEnded -> Text(stringResource(R.string.practice_ended))
            session.busy -> Text(stringResource(R.string.practice_preparing))
            room == null -> {
                Problem(session)
                TextButton(session::openPractice, Modifier.testTag("friends:practice-retry")) {
                    Text(stringResource(R.string.try_again))
                }
            }
            else -> {
                val partnerReady = "France" in room.people
                if (session.practicePartnerFailed) PracticePartnerRetry(session)
                else Text(stringResource(if (partnerReady) R.string.practice_ready else R.string.practice_waiting))
                Problem(session)
                GoldButton(
                    stringResource(R.string.practice_start),
                    session::startNow,
                    Modifier.fillMaxWidth().testTag("expanded:start"),
                    enabled = partnerReady && !session.disconnected && !session.practicePartnerFailed,
                )
            }
        }
        TextButton(onBack, Modifier.testTag("friends:practice-back")) {
            Text(stringResource(R.string.practice_back))
        }
    }
}

@Composable
private fun PracticePartnerRetry(session: FriendsSession) {
    Text(stringResource(R.string.practice_partner_unavailable), color = Palette.Text2)
    TextButton(session::retryPracticePartner, Modifier.testTag("friends:practice-partner-retry")) {
        Text(stringResource(R.string.try_again))
    }
}

@Composable
private fun FixedServerStatus(session: FriendsSession) {
    val unavailable = session.server == null || session.disconnected
    val text = when {
        unavailable -> R.string.play_friends_unavailable
        session.hasLoadedGames -> R.string.play_friends_server_incompatible
        else -> R.string.play_friends_connecting
    }
    Text(stringResource(text), color = Palette.Text2, modifier = Modifier.testTag("friends:play-status"))
    if (unavailable || session.hasLoadedGames) {
        TextButton(
            session::refresh,
            Modifier.testTag("friends:play-retry"),
            enabled = !session.loadingGames,
        ) { Text(stringResource(R.string.play_friends_retry)) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ColumnScope.ExpandedLobbySection(
    session: FriendsSession,
    room: Snapshot?,
    copyInvite: (String) -> Boolean,
    copyInstallationCode: ((String) -> Boolean)? = null,
    onServerSettings: (() -> Unit)?,
) {
    val problemRequester = remember { BringIntoViewRequester() }
    LaunchedEffect(session.problem) {
        if (session.problem != null) {
            withFrameNanos {}
            problemRequester.bringIntoView()
        }
    }
    val scroll = key(room?.id) { rememberScrollState() }
    Column(
        Modifier.weight(1f, fill = false).verticalScroll(scroll).padding(12.dp),
    ) {
        if (room == null) CompositionLocalProvider(LocalScanInvite provides rememberAndroidQrScanner()) {
            ExpandedLobby(session, onServerSettings, copyInstallationCode)
        }
        else CompositionLocalProvider(LocalCopyInvite provides copyInvite) {
            ExpandedWaiting(session, room)
        }
        Box(Modifier.bringIntoViewRequester(problemRequester)) {
            Problem(session)
        }
    }
}

@Composable
private fun RoomWaiting(session: FriendsSession, onBack: () -> Unit) {
    val room = session.room ?: return
    var copied by remember(room.id, room.code) { mutableStateOf(false) }
    var confirmCancel by remember(room.id) { mutableStateOf(false) }
    val context = LocalContext.current
    val canCancel = room.status == "waiting" || room.status == "expired"
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(room.statusLine(), color = Palette.Gold, style = MaterialTheme.typography.titleMedium)
        if (room.status == "waiting") {
            val label = stringResource(R.string.invite_code_title)
            Column {
                Text(label, color = Palette.Text2, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(room.code, Modifier.testTag("friends:invite"), color = Palette.Paper, style = MaterialTheme.typography.headlineMedium)
                    GlassButton(
                        stringResource(if (copied) R.string.code_copied else R.string.copy_code),
                        { copied = copyLobbyText(context, label, room.code, sensitive = true) },
                        Modifier.testTag("friends:copy"),
                    )
                }
            }
            Text(stringResource(R.string.code_until, localTime(room.expiresAt)), color = Palette.Text2)
        }
        Problem(session)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassButton(stringResource(R.string.mine), onBack)
            if (canCancel) {
                TextButton(
                    { confirmCancel = true },
                    Modifier.testTag("friends:cancel"),
                    enabled = !session.busy && !session.savingServer,
                ) { Text(stringResource(R.string.cancel_invite), color = Palette.Error) }
            }
        }
    }
    if (confirmCancel && canCancel) {
        AlertDialog(
            onDismissRequest = { confirmCancel = false },
            modifier = Modifier.testTag("friends:cancel-dialog"),
            title = { Text(stringResource(R.string.cancel_invite_title)) },
            text = { Text(stringResource(R.string.cancel_invite_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmCancel = false
                        session.cancelInvite()
                    },
                    modifier = Modifier.testTag("friends:cancel-confirm"),
                    enabled = !session.busy && !session.savingServer,
                ) { Text(stringResource(R.string.confirm_cancel)) }
            },
            dismissButton = {
                TextButton(
                    onClick = { confirmCancel = false },
                    modifier = Modifier.testTag("friends:cancel-dismiss"),
                ) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun Lobby(session: FriendsSession, onServerSettings: () -> Unit) {
    val server = session.server
    var code by remember(server?.baseUrl) { mutableStateOf("") }
    var invalidPaste by remember(server?.baseUrl) { mutableStateOf(false) }
    val context = LocalContext.current
    val unavailable = server == null
    val actionsEnabled = !unavailable && !session.busy && !session.savingServer
    val joinEnabled = code.length == 8 && actionsEnabled
    val focus = LocalFocusManager.current
    val join = {
        if (joinEnabled) {
            focus.clearFocus()
            session.join(code)
        }
    }
    val identity = when {
        server == null -> stringResource(R.string.friends_server_unavailable_short)
        server.isLoopback -> stringResource(R.string.friends_server_local)
        server.isHosted -> stringResource(R.string.friends_server_hosted)
        else -> stringResource(R.string.friends_server_https)
    }
    val joinPane: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = code,
                    onValueChange = {
                        code = it.uppercase().filter { c -> c in 'A'..'Z' || c in '2'..'7' }.take(8)
                        invalidPaste = false
                    },
                    modifier = Modifier.weight(1f).testTag("friends:code"),
                    label = { Text(stringResource(R.string.enter_code)) },
                    enabled = actionsEnabled,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        capitalization = KeyboardCapitalization.Characters,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Go,
                    ),
                    keyboardActions = KeyboardActions(onGo = { join() }),
                )
                GoldButton(
                    stringResource(if (session.joining) R.string.joining else R.string.join),
                    join, Modifier.testTag("friends:join"),
                    enabled = joinEnabled,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        val clip = clipboard?.primaryClip
                        val pasted = pastedFriendsCode(clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text)
                        if (pasted != null) code = pasted
                        invalidPaste = pasted == null
                    },
                    enabled = actionsEnabled,
                    modifier = Modifier.testTag("friends:paste"),
                ) { Text(stringResource(R.string.paste_code), color = Palette.Gold) }
                if (session.canCreate) {
                    GoldButton(
                        stringResource(if (session.creating) R.string.creating_invite else R.string.invite),
                        session::create, Modifier.weight(1f).testTag("friends:create"),
                        enabled = actionsEnabled,
                    )
                }
            }
            if (invalidPaste) {
                Text(stringResource(R.string.paste_code_invalid), color = Palette.Error, style = MaterialTheme.typography.bodySmall)
            }
            GlassButton(
                stringResource(R.string.friends_server_button, identity),
                { if (!session.busy) onServerSettings() },
                Modifier.fillMaxWidth().testTag("friends:server"),
            )
            Text(stringResource(R.string.rules_local), color = Palette.Text2)
        }
    }
    val roomsPane: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Problem(session)
            if (!unavailable && !session.savingServer) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        session::refresh,
                        Modifier.testTag("friends:refresh"),
                        enabled = actionsEnabled && !session.loadingGames,
                    ) { Text(stringResource(R.string.refresh), color = Palette.Gold) }
                    if (session.loadingGames) {
                        CircularProgressIndicator(Modifier.size(20.dp).testTag("friends:loading-indicator"))
                    }
                }
                val offline = session.disconnected || session.problem == LobbyProblem.OFFLINE ||
                    session.problem == LobbyProblem.SERVER_UNAVAILABLE || session.problem == LobbyProblem.TLS
                when {
                    session.games.isEmpty() && (session.loadingGames || !session.hasLoadedGames && !offline) ->
                        Text(
                            stringResource(R.string.loading_games), Modifier.testTag("friends:loading"),
                            color = Palette.Text2,
                        )
                    session.games.isEmpty() && offline -> Unit
                    session.games.isEmpty() ->
                        Text(
                            stringResource(if (session.canCreate) R.string.none_yet else R.string.guest_no_rooms),
                            Modifier.testTag("friends:empty"),
                            color = Palette.Text2,
                        )
                    else -> session.games.forEachIndexed { index, game ->
                        val phase = if (game.step > 0) " · ${phaseText(game.state.phase)}" else ""
                        GlassButton("${powerName(game.state.human)}$phase\n${game.lobbyStatusLine()}",
                            { session.open(game) }, Modifier.fillMaxWidth().testTag("friends:room:$index"))
                    }
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxHeight > maxWidth) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                joinPane(Modifier.fillMaxWidth())
                roomsPane(Modifier.fillMaxWidth())
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                joinPane(Modifier.weight(1f).verticalScroll(rememberScrollState()))
                roomsPane(Modifier.weight(1f).verticalScroll(rememberScrollState()))
            }
        }
    }
}

@Composable
private fun ServerSettings(session: FriendsSession, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val server = session.server
    val busy = session.savingServer
    val context = LocalContext.current
    var address by remember { mutableStateOf(session.savedPrivateServer.orEmpty()) }
    val accessKey = remember { TextFieldState() }
    var result by remember { mutableStateOf<ServerConfigResult?>(null) }

    fun choose(select: suspend () -> ServerConfigResult) {
        if (session.savingServer) return
        result = null
        scope.launch {
            val applied = select()
            if (applied == ServerConfigResult.SAVED) {
                accessKey.edit { replace(0, length, "") }
                onClose()
            } else {
                result = applied
            }
        }
    }

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (server == null) {
            Text(stringResource(R.string.friends_server_unreadable), color = Palette.Error)
        }
        if (server?.isHosted == true) {
            Text(server.baseUrl, color = Palette.Paper, style = MaterialTheme.typography.bodyMedium)
            HostedFingerprint(session, context)
        } else if (session.hostedAvailable) {
            GlassButton(
                stringResource(R.string.friends_use_hosted), { choose(session::useHosted) },
                Modifier.fillMaxWidth().testTag("friends:use-hosted"),
            )
        }
        if (session.savedPrivateServer != null && (server == null || server.isHosted || server.isLoopback)) {
            GlassButton(
                stringResource(R.string.friends_restore_private, session.savedPrivateServer.orEmpty()),
                { choose(session::useSavedPrivate) },
                Modifier.fillMaxWidth().testTag("friends:restore-private"),
            )
        }
        Text(stringResource(R.string.friends_server_help), color = Palette.Text2, style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(
            address, { address = it },
            Modifier.fillMaxWidth().testTag("friends:server-address"),
            label = { Text(stringResource(R.string.friends_server_address)) },
            singleLine = true,
            enabled = !busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
        )
        OutlinedSecureTextField(
            accessKey,
            Modifier.fillMaxWidth().testTag("friends:server-key"),
            label = { Text(stringResource(R.string.friends_server_key)) },
            enabled = !busy,
            textObfuscationMode = TextObfuscationMode.Hidden,
        )
        val message = when (result) {
            ServerConfigResult.INVALID -> R.string.friends_server_invalid
            ServerConfigResult.FAILED -> R.string.friends_server_failed
            else -> null
        }
        if (message != null) Text(stringResource(message), color = Palette.Error, style = MaterialTheme.typography.bodySmall)
        GoldButton(
            stringResource(if (busy) R.string.friends_server_saving else R.string.friends_server_save),
            { choose { session.configureServer(address, accessKey.text.toString()) } },
            Modifier.fillMaxWidth().testTag("friends:server-save"),
            enabled = !busy && address.isNotEmpty() && accessKey.text.isNotEmpty(),
        )
        if (server?.isLoopback != true) {
            GlassButton(
                stringResource(R.string.friends_server_reset_local),
                { choose { session.configureServer("", "") } },
                Modifier.fillMaxWidth().testTag("friends:server-reset-local"),
            )
        }
    }
}

@Composable
private fun HostedFingerprint(session: FriendsSession, context: Context) {
    val scope = rememberCoroutineScope()
    var fingerprint by remember { mutableStateOf<String?>(null) }
    var tried by remember { mutableStateOf(false) }
    var copying by remember { mutableStateOf(false) }
    val label = stringResource(R.string.friends_fingerprint)
    if (fingerprint == null) {
        TextButton(
            onClick = {
                copying = true
                scope.launch {
                    fingerprint = session.hostedFingerprint()
                    tried = true
                    copying = false
                }
            },
            enabled = !copying && !session.savingServer,
            modifier = Modifier.testTag("friends:show-fingerprint"),
        ) { Text(label, color = Palette.Gold) }
        if (tried) Text(stringResource(R.string.friends_fingerprint_failed), color = Palette.Error)
    } else {
        var copied by remember { mutableStateOf(false) }
        Text(stringResource(R.string.friends_fingerprint_help), color = Palette.Text2, style = MaterialTheme.typography.bodySmall)
        Text(fingerprint.orEmpty(), color = Palette.Paper, style = MaterialTheme.typography.bodySmall)
        GlassButton(
            stringResource(if (copied) R.string.code_copied else R.string.friends_copy_fingerprint),
            { copied = copyLobbyText(context, label, fingerprint.orEmpty(), sensitive = false) },
            Modifier.fillMaxWidth().testTag("friends:copy-fingerprint"),
        )
    }
}

@Composable
private fun Snapshot.statusLine() = when (status) {
    "waiting" -> stringResource(R.string.waiting)
    "expired" -> stringResource(R.string.expired)
    "cancelled" -> stringResource(R.string.cancelled)
    "finished" -> stringResource(R.string.finished_match)
    else -> stringResource(when {
        legal.tree.children.isEmpty() -> R.string.no_orders_needed
        ready -> R.string.accepted
        else -> R.string.due
    }, localTime(deadline))
}

@Composable
private fun Snapshot.lobbyStatusLine() = when (status) {
    "waiting" -> stringResource(R.string.waiting)
    "expired" -> stringResource(R.string.expired)
    "cancelled" -> stringResource(R.string.cancelled)
    "finished" -> stringResource(R.string.finished_match)
    else -> stringResource(when {
        legal.tree.children.isEmpty() -> R.string.no_orders_needed
        ready && opponentReady -> R.string.both_ready
        ready -> R.string.accepted
        opponentReady -> R.string.friend_ready_due
        else -> R.string.due
    }, localTime(deadline))
}

@Composable
private fun Problem(session: FriendsSession) {
    if (session.server == null) {
        val message = if (session.inviteOnlyEndpoint) R.string.play_friends_unavailable else R.string.friends_server_unreadable
        Text(stringResource(message), color = Palette.Error, style = MaterialTheme.typography.bodySmall)
        return
    }
    val isLoopback = session.server?.isLoopback == true
    val conflict = session.hasConflictingDraft
    val problem = session.problem
    val playConnectionProblem = session.inviteOnlyEndpoint && when (problem) {
        LobbyProblem.AUTH, LobbyProblem.TLS, LobbyProblem.OFFLINE, LobbyProblem.SERVER_UNAVAILABLE -> true
        else -> false
    }
    val message = if (playConnectionProblem) {
        when {
            session.hasUnconfirmedOrders && !conflict -> R.string.orders_not_confirmed
            session.isPractice -> R.string.practice_unavailable
            else -> R.string.play_friends_unavailable
        }
    } else when (problem) {
        LobbyProblem.JOIN_CODE -> R.string.join_code_failed
        LobbyProblem.CANCEL_STARTED -> R.string.cancel_not_confirmed
        LobbyProblem.AUTH -> when {
            isLoopback -> R.string.local_connection_failed
            session.server?.isHosted == true -> R.string.connection_failed
            else -> R.string.friends_server_unauthorized
        }
        LobbyProblem.TLS -> R.string.friends_server_tls
        LobbyProblem.OFFLINE, LobbyProblem.SERVER_UNAVAILABLE ->
            if (isLoopback) R.string.local_connection_failed else R.string.connection_failed
        LobbyProblem.REQUEST_UNCONFIRMED ->
            if (session.hasUnconfirmedOrders) R.string.orders_not_confirmed else R.string.not_confirmed
        LobbyProblem.ROOM_UNAVAILABLE -> R.string.unavailable
        LobbyProblem.RATE_LIMITED -> R.string.rate_limited
        LobbyProblem.WAITING_ROOMS -> R.string.waiting_rooms
        LobbyProblem.PENDING_SAVE -> R.string.orders_not_saved
        LobbyProblem.TURN_CHANGED -> R.string.changed
        LobbyProblem.ORDERS_REJECTED -> R.string.invalid_orders
        LobbyProblem.CREATE_DISABLED -> R.string.create_disabled
        LobbyProblem.CREATE_PENDING -> R.string.not_confirmed
        LobbyProblem.NATION_TAKEN -> R.string.nation_taken
        LobbyProblem.ROOMS_FULL -> R.string.rooms_full
        LobbyProblem.STORAGE -> R.string.invite_not_saved
        null -> null
    }
    if (conflict) {
        Text(stringResource(R.string.earlier_orders_pending), Modifier.testTag("friends:order-conflict"),
            color = Palette.Error, style = MaterialTheme.typography.bodySmall)
    }
    if (message == null && !conflict) return
    if (message != null && (!conflict || problem != LobbyProblem.REQUEST_UNCONFIRMED)) {
        Text(stringResource(message), color = Palette.Error, style = MaterialTheme.typography.bodySmall)
    }
    if (problem == LobbyProblem.WAITING_ROOMS && !session.isPractice) {
        GlassButton(stringResource(R.string.mine), session::lobby, Modifier.testTag("friends:my-games"))
    }
    if (session.room != null && !session.submittingOrders && (session.hasUnconfirmedOrders || session.disconnected)) {
        val retry = if (conflict) R.string.retry_earlier_orders else R.string.try_again
        GlassButton(stringResource(retry), session::retry)
    }
}
