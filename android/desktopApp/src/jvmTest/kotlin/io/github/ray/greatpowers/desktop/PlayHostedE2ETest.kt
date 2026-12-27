package io.github.ray.greatpowers.desktop

import io.github.ray.greatpowers.*
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assume.assumeTrue

class PlayHostedE2ETest {
    @Test
    fun rejectsLegacyPlayEndpointBeforeAnyNetworkRequest() {
        assertFailsWith<IllegalArgumentException> {
            FriendsServer.playHosted("https://great-powers.xmpp.site/waltz")
        }
    }

    @Test
    fun invitationsAndChatProtectionsSurvivePlayServerRestart() = runBlocking {
        val fixtureDir = System.getProperty("waltz.hosted.fixture")
        assumeTrue("Supply the local Play-capable TLS fixture with -PwaltzHostedFixture",
            fixtureDir != null && Files.isRegularFile(Path.of(fixtureDir).resolve("play-enabled")))
        val fixtures = Path.of(checkNotNull(fixtureDir))
        val scratch = Files.createTempDirectory("waltz-play-e2e-")
        try {
            HostedLobbyFixture(fixtures, scratch, play = true).use { fixture ->
                val endpoint = FriendsServer.hosted(fixture.url)
                val files = DesktopFriendsFiles(File("unused-on-posix"), windows = false)
                val players = listOf("England", "France", "Germany").map { nation ->
                    Player(nation, scratch.resolve(nation).toFile(), endpoint, files)
                }
                val (england, france, germany) = players
                val initial = england.api.games()
                assertEquals(true, initial.canExpand)
                assertEquals(true, initial.canInvite)
                assertEquals(true, initial.canChat)
                assertEquals(true, initial.canModerate)
                assertEquals(PLAY_CHAT_RULES_VERSION, initial.chatRulesVersion)
                assertEquals(false, initial.chatRulesAccepted)
                assertEquals(400, assertFailsWith<ApiFailure> { england.api.create() }.status)
                assertEquals(400, assertFailsWith<ApiFailure> {
                    england.api.create(RoomCreateOptions("classical", "England", 60))
                }.status)

                val created = england.api.create(RoomCreateOptions("classical", "England", 60, inviteOnly = true))
                val hostPass = checkNotNull(RoomPass.load(england.vault, england.api, endpoint.baseUrl, created.id, true))
                val invitation = checkNotNull(parseInviteInput(hostPass.invitation(created.code)))
                for (guest in listOf(france, germany)) {
                    assertTrue(guest.api.list().isEmpty())
                    assertEquals(404, assertFailsWith<ApiFailure> { guest.api.open(created.id) }.status)
                    val preview = guest.api.preview(invitation.code)
                    assertTrue(preview.inviteOnly)
                    assertEquals(created.id, preview.roomId)
                    RoomPass.save(guest.vault, guest.api, endpoint.baseUrl, created.id, checkNotNull(invitation.pass))
                    assertEquals(guest.nation, guest.api.join(invitation.code, guest.nation, invited = true).state.human)
                }
                val started = england.api.start(created.id)
                assertEquals("running", started.status)
                assertEquals(4, started.table?.computer?.size)
                val outsider = FriendsApi(scratch.resolve("outsider").toFile(), endpoint, files, files)
                assertEquals(404, assertFailsWith<ApiFailure> {
                    outsider.join(invitation.code, "Italy", invited = true)
                }.status)
                assertTrue(outsider.list().isEmpty())
                val joined = players.map { it.api.open(created.id) }
                joined.forEachIndexed { index, game ->
                    assertEquals(players[index].nation, game.state.human)
                    assertEquals(started.people, game.people)
                    assertEquals(started.step, game.step)
                    assertEquals(started.deadline, game.deadline)
                }

                val chats = players.zip(joined).map { (player, game) -> player.openChat(game) }
                val pollers = chats.map { chat -> launch { chat.poll() } }
                try {
                    verifyChat(players, chats, started)
                } finally {
                    pollers.forEach { it.cancelAndJoin() }
                }

                for (player in players) player.api.submit(created.id, Submission(started.step, emptyList()), player.nation)
                val resolved = england.api.open(created.id)
                assertTrue(resolved.step > started.step)
                fixture.restart()
                for (player in players) {
                    val reopened = player.reopen().open(created.id)
                    assertEquals(player.nation, reopened.state.human)
                    assertEquals(resolved.step, reopened.step)
                    assertEquals(resolved.deadline, reopened.deadline)
                    assertEquals(resolved.state.phase, reopened.state.phase)
                    assertEquals(resolved.state.scCounts, reopened.state.scCounts)
                    assertEquals(true, player.api.games().chatRulesAccepted)
                }
                val returned = france.openChat(france.api.open(created.id))
                assertTrue(returned.isBlocked("England"))
                assertTrue(returned.setBlocked("England", false))
                val returnPoller = launch { returned.poll() }
                try {
                    await("selected message restored after restart") {
                        returned.history("England").count { it.text == "selected for report" } == 1
                    }
                    assertEquals(1, returned.history("England").size)
                } finally {
                    returnPoller.cancelAndJoin()
                }
                assertEquals(3, france.api.getChat("${created.id}_0_1", 0).messages.size)
                val journal = Files.readString(scratch.resolve("rooms/moderation/state.json"))
                val report = Json.parseToJsonElement(journal).jsonObject.getValue("reports").jsonArray.single().jsonObject
                assertTrue(report.getValue("seq").jsonPrimitive.long > 0)
                assertEquals("selected for report", report.getValue("unverifiedText").jsonPrimitive.content)
                assertTrue(listOf("group message", "message for Germany").none { it in journal })
            }
        } finally {
            scratch.toFile().deleteRecursively()
        }
    }

    private suspend fun verifyChat(players: List<Player>, chats: List<RoomMessenger>, game: Snapshot) {
        val (host, french, german) = chats
        assertFalse(host.send(ALL, "before acceptance"))
        val englandFrance = "${game.id}_0_1"
        assertTrue(players.first().api.getChat(englandFrance, 0).messages.isEmpty())
        for ((player, chat) in players.zip(chats)) {
            assertTrue(chat.acceptRules())
            assertEquals(true, player.api.games().chatRulesAccepted)
        }
        await("three players can chat") { chats.all { it.ready(ALL) } }

        assertTrue(host.send(ALL, "group message"))
        assertTrue(host.send("France", "selected for report"))
        assertTrue(host.send("Germany", "message for Germany"))
        await("one group and the right private message at each guest") {
            french.history(ALL).size == 1 && german.history(ALL).size == 1 &&
                french.history("England").size == 1 && german.history("England").size == 1
        }
        assertEquals("selected for report", french.history("England").single().text)
        assertEquals("message for Germany", german.history("England").single().text)
        assertTrue(french.history("Germany").isEmpty())
        assertTrue(german.history("France").isEmpty())
        assertTrue(french.report("England", french.history("England").single()))

        assertTrue(french.setBlocked("England", true))
        assertTrue(french.history("England").isEmpty())
        assertTrue(french.history(ALL).none { it.author == "England" })
        assertFalse(french.send("England", "attempt to blocked player"))
        assertTrue(french.send(ALL, "group while blocked"))
        await("only the other player receives the group") {
            german.history(ALL).count { it.text == "group while blocked" } == 1
        }
        assertEquals(2, players.first().api.getChat(englandFrance, 0).messages.size)

        assertTrue(french.setBlocked("England", false))
        assertTrue(french.send(ALL, "group after unblocking"))
        await("both players see the next group once") {
            listOf(host, german).all { chat ->
                chat.history(ALL).count { it.text == "group after unblocking" } == 1
            }
        }
        assertEquals(3, players.first().api.getChat(englandFrance, 0).messages.size)
        assertTrue(host.history(ALL).none { it.text == "group while blocked" })
        assertTrue(french.setBlocked("England", true))
    }

    private suspend fun await(description: String, condition: () -> Boolean) {
        try {
            withTimeout(30_000) {
                while (!condition()) delay(100)
            }
        } catch (e: TimeoutCancellationException) {
            throw AssertionError(description, e)
        }
    }

    private class Player(
        val nation: String,
        private val directory: File,
        private val endpoint: FriendsServer,
        private val files: DesktopFriendsFiles,
    ) {
        var api = FriendsApi(directory, endpoint, files, files)
            private set

        val vault = object : ChatVault {
            private val store = mutableMapOf<ChatVaultScope, ByteArray>()
            override fun read(scope: ChatVaultScope) = synchronized(store) { store[scope]?.copyOf() }
            override fun write(scope: ChatVaultScope, opaqueState: ByteArray) {
                synchronized(store) { store[scope] = opaqueState.copyOf() }
            }
        }

        fun reopen(): FriendsApi = FriendsApi(directory, endpoint, files, files).also { api = it }

        suspend fun openChat(game: Snapshot): RoomMessenger {
            val pass = checkNotNull(RoomPass.load(vault, api, endpoint.baseUrl, game.id, false))
            val peers = game.people.mapIndexedNotNull { seat, peer ->
                if (seat == game.seat) return@mapIndexedNotNull null
                val low = minOf(seat, game.seat)
                val high = maxOf(seat, game.seat)
                val context = ChatCipherContext(endpoint.baseUrl, "${game.id}_${low}_${high}", if (game.seat == low) 0 else 1)
                FriendsChatPeer(peer, ChatTarget(context, api))
            }
            var accepted = api.games().chatRulesAccepted == true
            val protections = ChatProtections.load(
                File(directory, "play-chat-blocks"), files, { accepted },
                acceptRules = { pair ->
                    api.acceptChatRules(pair)
                    accepted = true
                },
                report = { pair, sequence, text -> api.reportChat(pair, sequence, text) },
            )
            return RoomMessenger(peers, ChatDependencies(TinkChatCipher, vault), pass, nation, protections = protections)
        }
    }
}
