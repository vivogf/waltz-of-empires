package io.github.ray.greatpowers.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.MenuBar
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.ray.greatpowers.ChatDependencies
import io.github.ray.greatpowers.FriendsServer
import io.github.ray.greatpowers.FriendsSession
import io.github.ray.greatpowers.TinkChatCipher
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.LocalMapWheelZoom
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GreatPowersApp
import io.github.ray.greatpowers.shared.ui.HomeStateHolder
import io.github.ray.greatpowers.shared.ui.TutorialStateHolder
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.util.Locale
import javax.swing.JOptionPane
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val TITLE = "Waltz of Empires"

fun main() {
    val data = dataDirectory()
    val channel = runCatching {
        Files.createDirectories(data)
        FileChannel.open(data.resolve("instance.lock"), CREATE, WRITE)
    }.getOrElse {
        fail("Cannot open the game data folder.", "Не удалось открыть папку данных игры.")
        return
    }
    channel.use {
        val lock = runCatching { channel.tryLock() }.getOrNull()
        if (lock == null) {
            fail("The game is already open for this user.", "Игра уже открыта для этого пользователя.")
            return
        }
        lock.use { runGame(data) }
    }
}

private fun runGame(data: Path) {
    val audio = DesktopAudio.from(Path.of(System.getProperty("waltz.audio", "audio")))
    val settings = DesktopSettings(data.resolve("settings.properties"), audioAvailable = audio != null)
    var language by mutableStateOf(settings.language ?: if (Locale.getDefault().language == "ru") "ru" else "en")
    Locale.setDefault(Locale.forLanguageTag(language))

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val exitScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val engineExecutable = Path.of(System.getProperty("waltz.core") ?: if (isWindows()) "waltz-core.exe" else "waltz-core")
    val engine = SidecarEngine(engineExecutable)
    val configuredHost = configuredFriendsServer()
    val macHelperPath = System.getProperty("waltz.macSecrets")
    val protectMac = isMac() && configuredHost != null &&
        (macHelperPath != null || java.lang.Boolean.getBoolean("waltz.packagedMac"))
    val macSecrets = if (protectMac) {
        runCatching { MacSecrets(Path.of(macHelperPath.orEmpty())) }.getOrElse {
            fail(
                "Online play needs the macOS credential helper. Offline play is available.",
                "Для игры по сети нужен модуль хранения macOS. Игра без сети доступна.",
            )
            null
        }
    } else null
    val hosted = configuredHost.takeUnless { protectMac && macSecrets == null }
    val friendsData = data.resolve(if (macSecrets == null) "friends" else "friends-mac").toFile()
    val secrets = if (isWindows()) WindowsSecrets(engineExecutable.toFile()) else macSecrets
    val friendsFiles = DesktopFriendsFiles(secrets)
    val chat = if (hosted != null && secrets != null) {
        ChatDependencies(TinkChatCipher, DesktopChatVault(data.resolve("chat"), secrets))
    } else null
    val repository = GameRepository(engine)
    val store = DesktopSaves(data.resolve("saves"))
    val navigator = AppNavigator()
    val home = HomeStateHolder(repository, scope, store, settings)
    val game = GameStateHolder(repository, scope, settings = settings, store = store)
    val tutorial = TutorialStateHolder(repository, scope, settings)
    var closing by mutableStateOf(false)
    home.load()
    val audioSession = audio?.start(scope, navigator, game, settings)
    val workArea = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds

    application {
        val route by navigator.nav.collectAsState()
        val lobby = if (hosted != null && route.mode == AppMode.Friends && !closing) {
            val lobbyScope = rememberCoroutineScope()
            fun openLobby() =
                FriendsSession(
                    repository, settings, lobbyScope, friendsData, hosted, friendsFiles, friendsFiles, chat = chat,
                    onRoomCue = { room, cue -> audioSession?.friendsChanged(room, cue) },
                    submissionScope = scope,
                )
            // The Keychain may ask the player to approve a new signature.
            if (macSecrets != null) {
                produceState<FriendsSession?>(null, lobbyScope) {
                    value = withContext(Dispatchers.IO) { openLobby() }
                }.value
            } else remember(lobbyScope) { openLobby() }
        } else null
        DisposableEffect(lobby) {
            onDispose { if (lobby != null) audioSession?.friendsChanged(null, null) }
        }

        fun closeGame() {
            if (closing) return
            closing = true
            tutorial.stop()
            audioSession?.close()
            exitScope.launch {
                // Give confirmed orders time to finish saving or sending before the app exits.
                withTimeoutOrNull(30_000L) { scope.coroutineContext.job.children.toList().joinAll() }
                scope.cancel()
                engine.close()
                if (!settings.finish()) {
                    fail("Could not save the latest settings.", "Не удалось сохранить последние настройки.")
                }
                exitApplication()
            }
        }

        val windowState = rememberWindowState(
            width = minOf(1180, workArea.width - 24).dp,
            height = minOf(760, workArea.height - 24).dp,
            position = WindowPosition.Aligned(Alignment.Center),
        )
        Window(
            onCloseRequest = ::closeGame,
            title = TITLE,
            state = windowState,
            enabled = !closing,
            onPreviewKeyEvent = { event ->
                if (event.type != KeyEventType.KeyDown || event.key != Key.Escape) {
                    false
                } else if (lobby?.room != null && navigator.top == null) {
                    if (lobby.board?.back() != true) lobby.lobby()
                    true
                } else navigator.back()
            },
        ) {
            val audioForeground = !windowState.isMinimized && !closing
            LaunchedEffect(audioForeground) { audioSession?.setForeground(audioForeground) }
            window.minimumSize = Dimension(minOf(700, workArea.width - 24), minOf(420, workArea.height - 24))
            MenuBar {
                Menu(if (language == "ru") "Язык" else "Language") {
                    fun changeLanguage(tag: String) {
                        settings.setLanguage(tag)
                        Locale.setDefault(Locale.forLanguageTag(tag))
                        language = tag
                    }
                    RadioButtonItem("English", selected = language == "en", onClick = { changeLanguage("en") })
                    RadioButtonItem("Русский", selected = language == "ru", onClick = { changeLanguage("ru") })
                }
            }
            key(language) {
                CompositionLocalProvider(LocalMapWheelZoom provides true) {
                    GreatPowersApp(
                        home,
                        navigator,
                        game = game,
                        settings = settings,
                        tutorial = tutorial,
                        allMaps = true,
                        friends = if (hosted == null) null else {
                            {
                                if (lobby != null) {
                                    DesktopLobby(lobby, navigator, chatForeground = !windowState.isMinimized && !closing)
                                } else if (macSecrets != null && !closing) {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Text(if (language == "ru") "Открываем лобби…" else "Opening the lobby…")
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }
    }
    exitScope.cancel()
}

internal fun configuredFriendsServer(): FriendsServer? {
    val address = FriendsServer::class.java.getResourceAsStream("/friends-hosted-url")
        ?.bufferedReader(Charsets.UTF_8)?.use { it.readText().trimEnd() }.orEmpty()
    return address.takeIf { it.isNotEmpty() }?.let(FriendsServer::hosted)
}

internal fun dataDirectory(): Path {
    System.getProperty("waltz.data")?.let { return Path.of(it).toAbsolutePath() }
    val home = Path.of(System.getProperty("user.home"))
    return when {
        isWindows() -> (System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let { Path.of(it) }
            ?: home.resolve("AppData/Local")).resolve(TITLE)
        isMac() -> home.resolve("Library/Application Support/$TITLE")
        else -> (System.getenv("XDG_DATA_HOME")?.takeIf { it.startsWith("/") }?.let { Path.of(it) }
            ?: home.resolve(".local/share")).resolve("waltz-of-empires")
    }
}

private fun isMac(): Boolean = System.getProperty("os.name").startsWith("Mac")

private fun isWindows(): Boolean = System.getProperty("os.name").startsWith("Windows")

private fun fail(english: String, russian: String) {
    JOptionPane.showMessageDialog(
        null, if (Locale.getDefault().language == "ru") russian else english, TITLE, JOptionPane.ERROR_MESSAGE,
    )
}
