package io.github.ray.greatpowers.desktop

import io.github.ray.greatpowers.*
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue

class PracticeGuestTest {
    @Test
    fun practiceUsesRealInvitationsChatAndTurnsAfterLostReplies() = runBlocking {
        val fixtures = practiceFixtures()
        val scratch = Files.createTempDirectory("waltz-practice-test-")
        try {
            HostedLobbyFixture(fixtures, scratch, play = true, practice = true).use { relay ->
                val endpoint = FriendsServer.qaPracticeLocalhost(relay.port)
                val files = DesktopFriendsFiles(File("unused-on-posix"), windows = false)
                val hostDir = scratch.resolve("host").toFile()
                val guestDir = scratch.resolve("guest").toFile()
                val hostVault = MemoryVault()
                val guestVault = MemoryVault()
                var guestNow = System.currentTimeMillis()
                val russianGreeting = "Я играю за Францию автоматически. Сообщения не читаю."
                val englishGreeting = "Practice opponent. I do not read your messages."
                fun hostApi() = FriendsApi(hostDir, endpoint, files, files)
                fun guestApi() = FriendsApi(guestDir, endpoint, files, files)
                var host = hostApi()
                var guest = guestApi()
                var companion = PracticeGuest(guest, guestVault, greetingText = { russianGreeting }) { guestNow }
                assertNotEquals(host.fingerprint(), companion.fingerprint())

                relay.fault.set(HostedLobbyFixture.Fault.AfterPracticeCreate)
                assertFailsWith<IOException> { host.create(PRACTICE_ROOM_OPTIONS, companion.fingerprint()) }
                host = hostApi()
                val room = host.create(PRACTICE_ROOM_OPTIONS, companion.fingerprint())
                assertEquals(room.id, host.list().single().id)
                assertEquals(2, relay.createFields.size)
                assertTrue(relay.createFields.all { "practiceGuest" in it })

                val outsider = FriendsApi(scratch.resolve("other").toFile(), endpoint, files, files)
                assertTrue(assertFailsWith<ApiFailure> {
                    outsider.join(room.code, "France", invited = true)
                }.status in setOf(403, 404))
                val pass = assertNotNull(RoomPass.load(hostVault, host, endpoint.baseUrl, room.id, create = true))
                relay.fault.set(HostedLobbyFixture.Fault.AfterPracticeJoin)
                assertFailsWith<IOException> { companion.advance(room, pass, humanAcceptedRules = false) }

                relay.restart()
                guest = guestApi()
                companion = PracticeGuest(guest, guestVault, greetingText = { russianGreeting }) { guestNow }
                companion.advance(room, pass, humanAcceptedRules = false)
                val joined = host.open(room.id)
                assertEquals(listOf("England", "France"), joined.people)
                assertNotNull(RoomPass.load(guestVault, guest, endpoint.baseUrl, room.id, create = false))
                companion.advance(joined, pass, humanAcceptedRules = false)
                val started = host.start(room.id)
                assertTrue(started.inviteCode.isEmpty())
                assertEquals(404, assertFailsWith<ApiFailure> { outsider.preview(room.code) }.status)
                val pair = "${room.id}_0_1"

                val touchesBeforeConsent = relay.requests.get()
                companion.advance(started, pass, humanAcceptedRules = false)
                assertEquals(touchesBeforeConsent, relay.requests.get())
                assertFalse(assertNotNull(guest.games().chatRulesAccepted))

                host.acceptChatRules(pair)
                companion.advance(started, pass, humanAcceptedRules = true)
                val hostChat = ChatController(
                    ChatTarget(ChatCipherContext(endpoint.baseUrl, pair, ownSeat = 0), host),
                    ChatDependencies(TinkChatCipher, hostVault),
                    pass,
                )
                assertTrue(hostChat.refresh())
                val userMessage = newRoomChatBody(ALL, "Local fixture host message")
                assertTrue(hostChat.send(userMessage))

                relay.practiceChatCursors.clear()
                val postsBeforeGreeting = relay.practiceChatPosts.get()
                relay.fault.set(HostedLobbyFixture.Fault.AfterPracticeChat)
                companion.advance(started, pass, humanAcceptedRules = true)
                assertEquals(listOf(Long.MAX_VALUE), relay.practiceChatCursors.toList())
                assertEquals(postsBeforeGreeting + 1, relay.practiceChatPosts.get())
                assertTrue(assertNotNull(guest.games().chatRulesAccepted))
                assertTrue(hostChat.refresh())
                val original = hostChat.ui.value.messages.filterNot { it.fromMe }.single()
                assertTrue(original.text.startsWith("G|"))
                assertEquals(russianGreeting, original.text.substringAfter('|').substringAfter('|'))

                val cursorsBeforeRetry = relay.practiceChatCursors.toList()
                relay.restart()
                guest = guestApi()
                companion = PracticeGuest(guest, guestVault, greetingText = { englishGreeting }) { guestNow }
                guestNow += 5_000L
                companion.advance(host.open(room.id), pass, humanAcceptedRules = true)
                assertEquals(cursorsBeforeRetry, relay.practiceChatCursors.toList())
                assertEquals(postsBeforeGreeting + 2, relay.practiceChatPosts.get())
                assertTrue(hostChat.refresh())
                val incoming = hostChat.ui.value.messages.filterNot { it.fromMe }.single()
                assertEquals(original.packetId, incoming.packetId)
                assertEquals(original.text, incoming.text)
                assertTrue(hostChat.ui.value.messages.any { it.fromMe && it.text == userMessage })
                val known = host.open(room.id)
                val idleRequests = relay.requests.get()
                PracticeGuest(guestApi(), guestVault).advance(known, pass, humanAcceptedRules = true)
                assertEquals(idleRequests, relay.requests.get())

                val requestedPause = host.control(known, "pause", "")
                companion.advance(requestedPause, pass, humanAcceptedRules = true)
                val paused = host.open(room.id)
                assertTrue(paused.paused)
                val pausedRequests = relay.requests.get()
                companion.advance(paused, pass, humanAcceptedRules = true)
                assertEquals(pausedRequests, relay.requests.get())
                val resumed = host.control(paused, "resume", "")
                assertFalse(resumed.paused)

                val ready = host.submit(room.id, Submission(resumed.step, emptyList()), "England")
                assertTrue(ready.ready && !ready.opponentReady)
                val orders = relay.orderRequests.get()
                relay.fault.set(HostedLobbyFixture.Fault.AfterOrders)
                assertFailsWith<IOException> { companion.advance(ready, pass, humanAcceptedRules = true) }
                val moved = host.open(room.id)
                assertTrue(moved.step > resumed.step)
                PracticeGuest(guestApi(), guestVault).advance(ready, pass, humanAcceptedRules = true)
                assertEquals(orders + 1, relay.orderRequests.get())

                val requestedDraw = host.control(moved, "draw", "")
                companion.advance(requestedDraw, pass, humanAcceptedRules = true)
                assertEquals("finished", host.open(room.id).status)
            }
        } finally {
            scratch.toFile().deleteRecursively()
        }
    }

    @Test
    fun blockedGreetingDoesNotStopThePracticeGuestFromPlaying() = runBlocking {
        val fixtures = practiceFixtures()
        val scratch = Files.createTempDirectory("waltz-practice-blocked-chat-")
        try {
            HostedLobbyFixture(fixtures, scratch, play = true, practice = true).use { relay ->
                val endpoint = FriendsServer.qaPracticeLocalhost(relay.port)
                val files = DesktopFriendsFiles(File("unused-on-posix"), windows = false)
                val host = FriendsApi(scratch.resolve("host").toFile(), endpoint, files, files)
                val guest = FriendsApi(scratch.resolve("guest").toFile(), endpoint, files, files)
                val hostVault = MemoryVault()
                val guestVault = MemoryVault()
                var guestNow = System.currentTimeMillis()
                val companion = PracticeGuest(guest, guestVault) { guestNow }
                val room = host.create(PRACTICE_ROOM_OPTIONS, companion.fingerprint())
                val pass = assertNotNull(RoomPass.load(hostVault, host, endpoint.baseUrl, room.id, create = true))
                companion.advance(room, pass, humanAcceptedRules = false)
                val started = host.start(room.id)
                val pair = "${room.id}_0_1"
                host.acceptChatRules(pair)
                val hostChat = ChatController(
                    ChatTarget(ChatCipherContext(endpoint.baseUrl, pair, ownSeat = 0), host),
                    ChatDependencies(TinkChatCipher, hostVault), pass,
                )
                assertTrue(hostChat.refresh())

                relay.fault.set(HostedLobbyFixture.Fault.PracticeChatRateLimited)
                companion.advance(started, pass, humanAcceptedRules = true)
                assertEquals(1, relay.practiceChatPosts.get())
                val reopened = PracticeGuest(guest, guestVault) { guestNow }
                guestNow += 5_000L
                reopened.advance(started, pass, humanAcceptedRules = true)
                assertEquals(1, relay.practiceChatPosts.get())
                guestNow += 120_000L
                relay.fault.set(HostedLobbyFixture.Fault.PracticeChatBlocked)
                reopened.advance(started, pass, humanAcceptedRules = true)
                assertEquals(2, relay.practiceChatPosts.get())
                val afterBlock = PracticeGuest(guest, guestVault) { guestNow }
                val ready = host.submit(room.id, Submission(started.step, emptyList()), "England")
                afterBlock.advance(ready, pass, humanAcceptedRules = true)
                val moved = host.open(room.id)
                assertTrue(moved.step > started.step)
                afterBlock.advance(host.control(moved, "pause", ""), pass, humanAcceptedRules = true)
                assertTrue(host.open(room.id).paused)
                assertEquals(2, relay.practiceChatPosts.get())
            }
        } finally {
            scratch.toFile().deleteRecursively()
        }
    }

    @Test
    fun normalAndPracticeCreationStayIsolated() {
        val fixtures = practiceFixtures()
        val scratch = Files.createTempDirectory("waltz-practice-isolation-")
        try {
            HostedLobbyFixture(fixtures, scratch.resolve("ordinary-relay"), play = true, recordCreateFields = true).use { ordinary ->
                HostedLobbyFixture(fixtures, scratch.resolve("practice-relay"), play = true, practice = true).use { practice ->
                    val files = DesktopFriendsFiles(File("unused-on-posix"), windows = false)
                    val normalServer = FriendsServer.hosted(ordinary.url)
                    val practiceServer = FriendsServer.qaPracticeLocalhost(practice.port)
                    val hostDir = scratch.resolve("host").toFile()
                    val ordinaryHost = FriendsApi(hostDir, normalServer, files, files)
                    val practiceHost = FriendsApi(hostDir, practiceServer, files, files)
                    val practiceGuest = FriendsApi(scratch.resolve("guest").toFile(), practiceServer, files, files)
                    assertNotEquals(ordinaryHost.fingerprint(), practiceHost.fingerprint())
                    assertFailsWith<IllegalArgumentException> { PracticeGuest(ordinaryHost, MemoryVault()) }
                    assertFailsWith<IllegalArgumentException> {
                        ordinaryHost.create(PRACTICE_ROOM_OPTIONS, practiceGuest.fingerprint())
                    }
                    assertFailsWith<IllegalArgumentException> { practiceHost.create(PRACTICE_ROOM_OPTIONS) }
                    assertEquals(0, ordinary.requests.get())
                    assertEquals(0, practice.requests.get())

                    val normalRoom = ordinaryHost.create(PRACTICE_ROOM_OPTIONS)
                    assertFalse("practiceGuest" in ordinary.createFields.single())
                    val practiceRoom = practiceHost.create(PRACTICE_ROOM_OPTIONS, practiceGuest.fingerprint())
                    assertTrue("practiceGuest" in practice.createFields.single())
                    assertEquals(404, assertFailsWith<ApiFailure> { practiceHost.open(normalRoom.id) }.status)
                    assertEquals(404, assertFailsWith<ApiFailure> { ordinaryHost.open(practiceRoom.id) }.status)
                }
            }
        } finally {
            scratch.toFile().deleteRecursively()
        }
    }

    private fun practiceFixtures(): Path {
        val raw = System.getProperty("waltz.hosted.fixture")
        assumeTrue("Supply a local practice-enabled Go fixture with -PwaltzHostedFixture",
            raw != null && Files.isRegularFile(Path.of(raw).resolve("practice-enabled")))
        return Path.of(checkNotNull(raw))
    }

    private class MemoryVault : ChatVault {
        private val records = mutableMapOf<ChatVaultScope, ByteArray>()
        override fun read(scope: ChatVaultScope): ByteArray? = synchronized(records) { records[scope]?.copyOf() }
        override fun write(scope: ChatVaultScope, opaqueState: ByteArray) {
            synchronized(records) { records.put(scope, opaqueState.copyOf())?.fill(0) }
        }
    }
}
