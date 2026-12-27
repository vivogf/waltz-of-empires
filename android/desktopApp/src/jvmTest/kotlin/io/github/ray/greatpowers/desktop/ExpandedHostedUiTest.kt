package io.github.ray.greatpowers.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.ChatCipherContext
import io.github.ray.greatpowers.ChatController
import io.github.ray.greatpowers.ChatDependencies
import io.github.ray.greatpowers.ChatTarget
import io.github.ray.greatpowers.ChatVault
import io.github.ray.greatpowers.ChatVaultScope
import io.github.ray.greatpowers.FriendsApi
import io.github.ray.greatpowers.FriendsServer
import io.github.ray.greatpowers.FriendsSession
import io.github.ray.greatpowers.RoomCreateOptions
import io.github.ray.greatpowers.TinkChatCipher
import io.github.ray.greatpowers.friendsPollMillis
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.GreatPowersApp
import io.github.ray.greatpowers.shared.ui.HomeStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import java.io.File
import java.util.UUID
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue

class ExpandedHostedUiTest {
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun createsInviteOnlyRoomStartsManuallyAndChatsByChannelWithoutCode() {
        val fixtureDir = System.getProperty("waltz.hosted.fixture")
        assumeTrue("Supply the expanded Go fixture",
            fixtureDir != null && Files.isRegularFile(Path.of(fixtureDir).resolve("expanded-enabled")))
        val scratch = Files.createTempDirectory("waltz-expanded-ui-")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val engine = SidecarEngine(Path.of(checkNotNull(System.getProperty("waltz.core"))))
        try {
            HostedLobbyFixture(Path.of(checkNotNull(fixtureDir)), scratch).use { server ->
                val endpoint = FriendsServer.hosted(server.url)
                val files = DesktopFriendsFiles(File("unused-on-posix"), windows = false)
                val repository = GameRepository(engine)
                val settings = MemoryAppSettings(start = false)
                val home = HomeStateHolder(repository, scope)
                val nav = AppNavigator()
                val dependencies = ChatDependencies(TinkChatCipher, MemoryChatVault())
                val session = FriendsSession(repository, settings, scope, scratch.resolve("ui-host").toFile(),
                    endpoint, files, files, chat = dependencies)
                val france = FriendsApi(scratch.resolve("france").toFile(), endpoint, files, files)
                val germany = FriendsApi(scratch.resolve("germany").toFile(), endpoint, files, files)
                val portrait = mutableStateOf(false)
                runSkikoComposeUiTest(Size(1180f, 760f), Density(1f)) {
                    setContent {
                        Box(Modifier.width(if (portrait.value) 560.dp else 1180.dp).fillMaxHeight()) {
                            GreatPowersApp(home, nav, settings = settings, friends = { DesktopLobby(session, nav) })
                        }
                    }
                    waitUntilAtLeastOneExists(hasTestTag("btn:friends"), 10_000)
                    onNodeWithTag("btn:friends").performClick()
                    waitUntilAtLeastOneExists(hasTestTag("expanded:invite"), 10_000)
                    onNodeWithTag("expanded:invite").performClick()
                    waitUntilAtLeastOneExists(hasTestTag("expanded:nation:England"), 10_000)
                    onNodeWithTag("expanded:nation:England").performScrollTo().performClick()
                    onNodeWithTag("expanded:duration:1").performScrollTo().performClick()
                    onNodeWithTag("expanded:create").performScrollTo().performClick()
                    waitUntilAtLeastOneExists(hasTestTag("expanded:start"), 10_000)
                    val lobby = runOnIdle { assertNotNull(session.room) }
                    assertEquals("England", lobby.state.human)
                    assertEquals(1, lobby.phaseMinutes)
                    assertNotNull(lobby.table, "invitation-only rooms use the table flow")

                    france.join(lobby.inviteCode, "France", invited = true)
                    germany.join(lobby.inviteCode, "Germany", invited = true)
                    waitUntil(timeoutMillis = 10_000) { session.room?.people?.size == 3 }
                    waitUntilAtLeastOneExists(hasTestTag("expanded:player:Germany"), 10_000)
                    assertNull(runBlocking { session.roomPass(lobby) })

                    onNodeWithTag("expanded:start").performScrollTo().performClick()
                    waitUntilAtLeastOneExists(hasTestTag("expanded:details"), 10_000)
                    onNodeWithTag("expanded:countdown", useUnmergedTree = true).assertExists()
                    val started = runOnIdle { assertNotNull(session.room) }
                    assertEquals("running", started.status)
                    assertEquals("", started.inviteCode)
                    assertEquals(4, started.table?.computer?.size)
                    onNodeWithTag("expanded:invite-code").assertDoesNotExist()
                    val pairFrance = "${lobby.id}_0_1"
                    val pairGermany = "${lobby.id}_0_2"
                    val franceGuest = ChatController(
                        ChatTarget(ChatCipherContext(server.url, pairFrance, 1), france), dependencies, trustOnFirstUse = true)
                    val germanyGuest = ChatController(
                        ChatTarget(ChatCipherContext(server.url, pairGermany, 1), germany), dependencies, trustOnFirstUse = true)
                    runBlocking { franceGuest.refresh() }
                    runBlocking { germanyGuest.refresh() }
                    assertNull(franceGuest.ui.value.code)
                    assertNull(germanyGuest.ui.value.code)

                    val hostApi = FriendsApi(scratch.resolve("ui-host").toFile(), endpoint, files, files)
                    val vote = germany.control(germany.open(lobby.id), "pause", "")
                    if (vote.table?.vote == "pause") {
                        france.control(france.open(lobby.id), "pause", "")
                        hostApi.control(hostApi.open(lobby.id), "pause", "")
                    }
                    waitUntil(timeoutMillis = 10_000) { session.room?.table?.paused == "vote" }
                    waitUntilAtLeastOneExists(hasTestTag("expanded:notice-paused"), 10_000)
                    val pausedBoard = assertNotNull(session.board)
                    assertTrue(pausedBoard.readOnly)
                    val resumed = germany.control(germany.open(lobby.id), "resume", "")
                    assertEquals("", resumed.table?.paused)
                    assertEquals(started.step, resumed.step)
                    assertTrue(resumed.deadline > 0L)

                    // The poll delay runs on Compose's clock. Leave real time for the HTTPS read.
                    val pausedPoll = friendsPollMillis("running", paused = true, disconnected = false)
                    mainClock.advanceTimeBy(pausedPoll + 1L)
                    waitUntil(timeoutMillis = 10_000) {
                        session.room?.let { it.table?.paused == "" && it.deadline == resumed.deadline } == true
                    }

                    assertTrue(pausedBoard === session.board && !pausedBoard.readOnly)
                    onNodeWithTag("friends:chat").performClick()
                    waitUntilAtLeastOneExists(hasTestTag("chat:all"), 10_000)
                    onNodeWithTag("chat:safety-code").assertDoesNotExist()
                    onNodeWithTag("chat:verify-code").assertDoesNotExist()
                    onNodeWithTag("chat:confirm").assertDoesNotExist()
                    waitUntil(timeoutMillis = 15_000) {
                        session.mail?.ready("*") == true
                    }
                    val draft = onNodeWithTag("chat:draft")
                    onNodeWithTag("chat:all").performClick()
                    draft.performTextInput("For everyone in the room")
                    onNodeWithTag("chat:peer:Germany").performClick()
                    draft.performTextInput("For Germany only")

                    // The app's portrait and landscape HUDs compose the chat button in different places.
                    runOnIdle { portrait.value = true }
                    onNodeWithTag("chat:peer:Germany").assertIsSelected()
                    draft.assertTextContains("For Germany only")
                    onNodeWithTag("chat:all").performClick()
                    draft.assertTextContains("For everyone in the room")
                    runOnIdle { portrait.value = false }
                    onNodeWithTag("chat:all").assertIsSelected()
                    draft.assertTextContains("For everyone in the room")

                    onNodeWithTag("btn:back").performClick()
                    onNodeWithTag("chat:all").assertDoesNotExist()
                    assertTrue(germany.getChat(pairGermany, 0).messages.isEmpty())
                    assertTrue(france.getChat(pairFrance, 0).messages.isEmpty())
                    onNodeWithTag("friends:chat").performClick()
                    onNodeWithTag("chat:all").assertIsSelected()
                    draft.assertTextContains("For everyone in the room")
                    onNodeWithTag("chat:send").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        germany.getChat(pairGermany, 0).messages.isNotEmpty() &&
                            france.getChat(pairFrance, 0).messages.isNotEmpty()
                    }
                    waitUntil(timeoutMillis = 10_000) { session.mail?.sending == false }
                    onNodeWithTag("chat:peer:Germany").performClick()
                    draft.assertTextContains("For Germany only")
                    onNodeWithTag("chat:send").performClick()
                    waitUntil(timeoutMillis = 10_000) { germany.getChat(pairGermany, 0).messages.size >= 2 }

                    runBlocking { germanyGuest.refresh() }
                    assertTrue(germanyGuest.ui.value.messages.any { it.text.endsWith("For everyone in the room") })
                    assertTrue(germanyGuest.ui.value.messages.any { it.text.endsWith("For Germany only") })
                    runBlocking { franceGuest.refresh() }
                    assertTrue(franceGuest.ui.value.messages.any { it.text.endsWith("For everyone in the room") })
                    assertTrue(franceGuest.ui.value.messages.none { it.text.endsWith("For Germany only") })
                    assertEquals(1, france.getChat(pairFrance, 0).messages.size)

                    val reply = "P|${System.currentTimeMillis()}-${UUID.randomUUID()}|Reply for England"
                    assertTrue(runBlocking { germanyGuest.send(reply) })
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithText("Reply for England").fetchSemanticsNodes().isNotEmpty()
                    }

                    val previousVisitDraft = "Draft from the previous room visit"
                    draft.performTextInput(previousVisitDraft)
                    runOnIdle { session.lobby() }
                    onNodeWithTag("chat:all").assertDoesNotExist()
                    runOnIdle { session.open(started) }
                    waitUntilAtLeastOneExists(hasTestTag("friends:chat"), 10_000)
                    onNodeWithTag("chat:all").assertDoesNotExist()
                    onNodeWithTag("friends:chat").performClick()
                    waitUntilAtLeastOneExists(hasTestTag("chat:peer:Germany"), 10_000)
                    onNodeWithTag("chat:peer:Germany").performClick()
                    onAllNodesWithText(previousVisitDraft).assertCountEquals(0)
                    onNodeWithTag("btn:back").performClick()

                    val hold = io.github.ray.greatpowers.Submission(started.step, emptyList())
                    hostApi.submit(lobby.id, hold, "England")
                    france.submit(lobby.id, hold, "France")
                    val next = germany.submit(lobby.id, hold, "Germany")
                    assertTrue(next.step > started.step)
                    germany.control(next, "draw", "")
                    france.control(france.open(lobby.id), "draw", "")
                    hostApi.control(hostApi.open(lobby.id), "draw", "")
                    waitUntil(timeoutMillis = 10_000) { session.room?.state?.finished == true }
                    assertTrue(france.open(lobby.id).state.draw)
                    assertTrue(germany.open(lobby.id).state.draw)
                    assertTrue(session.room?.state?.draw == true)
                }
            }
        } finally {
            scope.cancel()
            runBlocking { engine.close() }
            scratch.toFile().deleteRecursively()
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun narrowLobbyPreviewsThenScrollsToJoinTheChosenPower() = checkJoin(false)

    @Test
    fun fullInvitationOpensSeatAndChatOnNarrowScreen() = checkJoin(true)

    @OptIn(ExperimentalTestApi::class)
    private fun checkJoin(invitation: Boolean) {
        val fixtureDir = System.getProperty("waltz.hosted.fixture")
        assumeTrue("Supply the expanded Go fixture",
            fixtureDir != null && Files.isRegularFile(Path.of(fixtureDir).resolve("expanded-enabled")))
        val scratch = Files.createTempDirectory("waltz-expanded-narrow-")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val engine = SidecarEngine(Path.of(checkNotNull(System.getProperty("waltz.core"))))
        try {
            HostedLobbyFixture(Path.of(checkNotNull(fixtureDir)), scratch).use { server ->
                val endpoint = FriendsServer.hosted(server.url)
                val files = DesktopFriendsFiles(File("unused-on-posix"), windows = false)
                val repository = GameRepository(engine)
                val settings = MemoryAppSettings(start = false)
                val nav = AppNavigator(start = AppMode.Friends)
                val home = HomeStateHolder(repository, scope)
                val host = FriendsApi(scratch.resolve("host").toFile(), endpoint, files, files)
                val invite = host.create(RoomCreateOptions("classical", "Austria", 60, invitation))
                val vault = MemoryChatVault()
                val code = if (invitation) {
                    checkNotNull(io.github.ray.greatpowers.RoomPass.load(vault, host, endpoint.baseUrl, invite.id, true))
                        .invitation(invite.code)
                } else invite.inviteCode
                val guest = FriendsSession(repository, settings, scope, scratch.resolve("guest").toFile(),
                    endpoint, files, files, chat = if (invitation) ChatDependencies(TinkChatCipher, vault) else null)
                runSkikoComposeUiTest(Size(360f, 420f), Density(1f)) {
                    setContent {
                        GreatPowersApp(home, nav, settings = settings,
                            friends = { DesktopLobby(guest, nav) })
                    }
                    waitUntilAtLeastOneExists(hasTestTag("expanded:code"), 10_000)
                    onNodeWithTag("expanded:code").performTextInput(code)
                    onNodeWithTag("expanded:preview").performScrollTo().performClick()
                    waitUntilAtLeastOneExists(hasTestTag("expanded:join-nation:Turkey"), 10_000)
                    assertNull(guest.room, "preview does not join the game")
                    onNodeWithTag("expanded:join-nation:Turkey").performScrollTo().performClick()
                    onNodeWithTag("expanded:join").performScrollTo().performClick()
                    waitUntil(timeoutMillis = 10_000) { guest.room?.state?.human == "Turkey" }
                    assertEquals(listOf("Austria", "Turkey"), host.open(invite.id).people)
                    if (invitation) {
                        waitUntil(timeoutMillis = 10_000) { guest.pass != null }
                        assertEquals("waiting", guest.room?.status)
                        assertTrue(guest.pass?.invitation(invite.code) == code)
                    }
                }
            }
        } finally {
            scope.cancel()
            runBlocking { engine.close() }
            scratch.toFile().deleteRecursively()
        }
    }

    private class MemoryChatVault : ChatVault {
        private val values = mutableMapOf<ChatVaultScope, ByteArray>()
        override fun read(scope: ChatVaultScope): ByteArray? = synchronized(values) { values[scope]?.copyOf() }
        override fun write(scope: ChatVaultScope, opaqueState: ByteArray) {
            synchronized(values) { values[scope] = opaqueState.copyOf() }
        }
    }
}
