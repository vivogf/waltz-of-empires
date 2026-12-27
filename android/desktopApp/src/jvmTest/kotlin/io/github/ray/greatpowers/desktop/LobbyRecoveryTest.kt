package io.github.ray.greatpowers.desktop

import io.github.ray.greatpowers.ChatDependencies
import io.github.ray.greatpowers.ChatVault
import io.github.ray.greatpowers.ChatVaultScope
import io.github.ray.greatpowers.FriendsApi
import io.github.ray.greatpowers.FriendsServer
import io.github.ray.greatpowers.FriendsSession
import io.github.ray.greatpowers.LobbyProblem
import io.github.ray.greatpowers.RoomCreateOptions
import io.github.ray.greatpowers.RoomPass
import io.github.ray.greatpowers.TinkChatCipher
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue

class LobbyRecoveryTest {
    private val files = DesktopFriendsFiles(File("unused-on-posix"), windows = false)

    @Test
    fun aCountryTakenMeanwhileIsNamedAndTheChoiceRefreshes() = withServer { server, scratch, scope, repository ->
        val endpoint = FriendsServer.hosted(server.url)
        val host = FriendsApi(scratch.resolve("host").toFile(), endpoint, files, files)
        val room = host.create(RoomCreateOptions("classical", "Austria", 60, true))
        val vault = Vault()
        val invitation = checkNotNull(RoomPass.load(vault, host, endpoint.baseUrl, room.id, true)).invitation(room.code)
        val guest = FriendsSession(repository, MemoryAppSettings(start = false), scope, scratch.resolve("guest").toFile(),
            endpoint, files, files, chat = ChatDependencies(TinkChatCipher, Vault()))
        guest.refresh()
        await("lobby") { guest.hasLoadedGames }
        guest.preview(room.code)
        await("preview") { guest.joinChoice != null }
        FriendsApi(scratch.resolve("other").toFile(), endpoint, files, files).join(room.code, "Turkey", invited = true)

        guest.join(room.code, "Turkey", invitation.substringAfter('.'))
        await("refreshed choice") { guest.joinChoice?.preview?.available?.contains("Turkey") == false && !guest.busy }
        assertEquals(LobbyProblem.NATION_TAKEN, guest.problem)
    }

    @Test
    fun aRefusedRoomDoesNotBlockTheNextOne() = withServer { server, scratch, _, _ ->
        val api = FriendsApi(scratch.resolve("host").toFile(), FriendsServer.hosted(server.url), files, files)
        server.fault.set(HostedLobbyFixture.Fault.RoomsFull)
        assertFailsWith<IOException> { api.create(RoomCreateOptions("classical", "France", 5, true)) }
        assertEquals("England", api.create(RoomCreateOptions("classical", "England", 60, true)).state.human)
    }

    @Test
    fun aFullServerIsNamed() = withServer { server, scratch, scope, repository ->
        val host = FriendsSession(repository, MemoryAppSettings(start = false), scope, scratch.resolve("ui").toFile(),
            FriendsServer.hosted(server.url), files, files, chat = ChatDependencies(TinkChatCipher, Vault()))
        host.refresh()
        await("lobby") { host.hasLoadedGames }
        server.fault.set(HostedLobbyFixture.Fault.RoomsFull)
        host.create(RoomCreateOptions("classical", "France", 5, true))
        await("refusal") { !host.busy && host.problem != null }
        assertEquals(LobbyProblem.ROOMS_FULL, host.problem)
    }

    @Test
    fun waitingRoomLimitIsNamedAndDoesNotBlockTheNextCreate() = withServer { server, scratch, scope, repository ->
        val host = FriendsSession(repository, MemoryAppSettings(start = false), scope, scratch.resolve("ui-wait").toFile(),
            FriendsServer.hosted(server.url), files, files, chat = ChatDependencies(TinkChatCipher, Vault()))
        host.refresh()
        await("lobby") { host.hasLoadedGames }
        server.fault.set(HostedLobbyFixture.Fault.WaitingRooms)
        host.create(RoomCreateOptions("classical", "France", 5, true))
        await("waiting room limit") { !host.busy && host.problem != null }
        assertEquals(LobbyProblem.WAITING_ROOMS, host.problem)

        val visitBefore = host.lobbyVisit
        host.lobby()
        assertEquals(visitBefore + 1, host.lobbyVisit)
        assertEquals(null, host.problem)

        host.create(RoomCreateOptions("classical", "England", 60, true))
        await("next room created") { !host.busy && host.room != null }
        assertEquals("England", host.room?.state?.human)
    }

    @Test
    fun waitingRoomLimitThenRateLimitClearsErrorCode() = withServer { server, scratch, scope, repository ->
        val host = FriendsSession(repository, MemoryAppSettings(start = false), scope, scratch.resolve("ui-seq").toFile(),
            FriendsServer.hosted(server.url), files, files, chat = ChatDependencies(TinkChatCipher, Vault()))
        host.refresh()
        await("lobby") { host.hasLoadedGames }
        server.fault.set(HostedLobbyFixture.Fault.WaitingRooms)
        host.create(RoomCreateOptions("classical", "France", 5, true))
        await("waiting room limit") { !host.busy && host.problem != null }
        assertEquals(LobbyProblem.WAITING_ROOMS, host.problem)

        server.fault.set(HostedLobbyFixture.Fault.RateLimited)
        host.create(RoomCreateOptions("classical", "England", 60, true))
        await("rate limit") { !host.busy && host.problem != null }
        assertEquals(LobbyProblem.RATE_LIMITED, host.problem)
    }

    @Test
    fun rateLimitedAndUnreadable429RetainPendingCreateRequest() = withServer { server, scratch, scope, repository ->
        for ((name, fault) in listOf(
            "rate" to HostedLobbyFixture.Fault.RateLimited,
            "malformed" to HostedLobbyFixture.Fault.MalformedRateLimited,
            "oversized" to HostedLobbyFixture.Fault.OversizedRateLimited,
        )) {
            val host = FriendsSession(repository, MemoryAppSettings(start = false), scope, scratch.resolve("ui-$name").toFile(),
                FriendsServer.hosted(server.url), files, files, chat = ChatDependencies(TinkChatCipher, Vault()))
            host.refresh()
            await("$name lobby") { host.hasLoadedGames }
            server.fault.set(fault)
            host.create(RoomCreateOptions("classical", "France", 5, true))
            await("$name refusal") { !host.busy && host.problem != null }
            assertEquals(LobbyProblem.RATE_LIMITED, host.problem)

            host.create(RoomCreateOptions("classical", "England", 60, true))
            await("$name pending mismatch") { !host.busy && host.problem == LobbyProblem.CREATE_PENDING }

            host.retryCreate()
            await("$name retried room") { !host.busy && host.room != null }
            assertEquals("France", host.room?.state?.human)
        }
    }

    @Test
    fun aBrokenLocalStoreIsNamedAndNoSeatIsTaken() = withServer { server, scratch, scope, repository ->
        val endpoint = FriendsServer.hosted(server.url)
        val host = FriendsApi(scratch.resolve("host").toFile(), endpoint, files, files)
        val room = host.create(RoomCreateOptions("classical", "Austria", 60, true))
        val invitation = checkNotNull(RoomPass.load(Vault(), host, endpoint.baseUrl, room.id, true)).invitation(room.code)
        val broken = object : ChatVault {
            override fun read(scope: ChatVaultScope): ByteArray? = null
            override fun write(scope: ChatVaultScope, opaqueState: ByteArray) = throw IOException("store is locked")
        }
        val guest = FriendsSession(repository, MemoryAppSettings(start = false), scope, scratch.resolve("guest").toFile(),
            endpoint, files, files, chat = ChatDependencies(TinkChatCipher, broken))
        guest.refresh()
        await("lobby") { guest.hasLoadedGames }
        guest.preview(room.code)
        await("preview") { guest.joinChoice != null }
        guest.join(room.code, "Turkey", invitation.substringAfter('.'))
        await("failure") { !guest.busy && guest.problem != null }
        assertEquals(LobbyProblem.STORAGE, guest.problem)
        assertEquals(listOf("Austria"), host.open(room.id).people)
    }

    @Test
    fun recoversFromDuplicateAndInterruptedResume() = withServer { server, scratch, scope, repository ->
        val endpoint = FriendsServer.hosted(server.url)
        val host = FriendsSession(repository, MemoryAppSettings(start = false), scope, scratch.resolve("host-r").toFile(),
            endpoint, files, files, chat = ChatDependencies(TinkChatCipher, Vault()))
        val guest = FriendsSession(repository, MemoryAppSettings(start = false), scope, scratch.resolve("guest-r").toFile(),
            endpoint, files, files, chat = ChatDependencies(TinkChatCipher, Vault()))
        host.refresh()
        guest.refresh()
        await("lobbies") { host.hasLoadedGames && guest.hasLoadedGames }
        host.create(RoomCreateOptions("classical", "Austria", 60, true))
        await("created") { !host.busy && host.room != null }
        val room = checkNotNull(host.room)
        assertEquals(null, kotlinx.coroutines.runBlocking { host.roomPass(room) })
        guest.preview(room.code)
        await("preview") { guest.joinChoice != null }
        guest.join(room.code, "Turkey", pass = null)
        await("joined") { !guest.busy && guest.room != null }
        host.open(room)
        await("host sees guest") { !host.busy && (host.room?.people?.size ?: 0) >= 2 }
        host.startNow()
        await("started") { !host.busy && host.room?.status == "running" }
        guest.open(checkNotNull(guest.room))
        await("guest running") { !guest.busy && guest.room?.status == "running" }

        // Both vote pause, host resumes, guest immediately taps stale resume -> 200, same deadline, no error.
        host.control("pause")
        await("host pause vote") { !host.busy && host.room?.table?.vote == "pause" }
        guest.control("pause")
        await("guest paused") { !guest.busy && guest.room?.paused == true }
        host.open(checkNotNull(host.room))
        await("host paused") { !host.busy && host.room?.paused == true }
        host.control("resume")
        await("host resumed") { !host.busy && host.room?.paused == false }
        val deadline = host.room?.deadline
        guest.control("resume")
        await("guest duplicate resume") { !guest.busy && guest.room?.paused == false }
        assertEquals(null, guest.problem)
        assertEquals(deadline, guest.room?.deadline)

        // Pause again, host resumes, old-server 400 on guest resume clears after refresh brings paused=false.
        host.control("pause")
        await("host pause vote 2") { !host.busy && host.room?.table?.vote == "pause" }
        guest.control("pause")
        await("guest paused 2") { !guest.busy && guest.room?.paused == true }
        host.open(checkNotNull(host.room))
        await("host paused 2") { !host.busy && host.room?.paused == true }
        host.control("resume")
        await("host resumed 2") { !host.busy && host.room?.paused == false }
        server.fault.set(HostedLobbyFixture.Fault.ControlBadRequest)
        guest.control("resume")
        await("guest cleared after 400") {
            !guest.busy && server.fault.get() == HostedLobbyFixture.Fault.None && guest.room?.paused == false && guest.problem == null
        }

        host.control("pause")
        await("host pause vote 3") { !host.busy && host.room?.table?.vote == "pause" }
        guest.control("pause")
        await("guest paused 3") { !guest.busy && guest.room?.paused == true }
        val paused = checkNotNull(guest.room)

        server.fault.set(HostedLobbyFixture.Fault.BeforeControl)
        guest.control("resume")
        await("guest saw the failed request and reconnected") {
            !guest.busy && !guest.disconnected && guest.problem == LobbyProblem.REQUEST_UNCONFIRMED
        }
        assertEquals(true, guest.room?.paused)
        assertEquals(0L, guest.room?.deadline)

        server.fault.set(HostedLobbyFixture.Fault.AfterControl)
        guest.control("resume")
        await("guest saw the server resume without a reply") {
            !guest.busy && !guest.disconnected && guest.room?.paused == false
        }
        assertEquals(HostedLobbyFixture.Fault.None, server.fault.get())
        host.open(checkNotNull(host.room))
        await("host also sees the resume") { !host.busy && host.room?.paused == false }
        assertEquals(paused.step, guest.room?.step)
        assertEquals(host.room?.deadline, guest.room?.deadline)
        assertEquals(null, guest.problem)
    }

    private fun await(what: String, condition: () -> Boolean) {
        repeat(400) {
            if (condition()) return
            Thread.sleep(25L)
        }
        throw AssertionError("Timed out waiting for $what")
    }

    private fun withServer(test: (HostedLobbyFixture, Path, CoroutineScope, GameRepository) -> Unit) {
        val fixtures = System.getProperty("waltz.hosted.fixture")
        assumeTrue("Supply an isolated TLS fixture with -PwaltzHostedFixture", fixtures != null)
        val scratch = Files.createTempDirectory("waltz-lobby-")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val engine = SidecarEngine(Path.of(checkNotNull(System.getProperty("waltz.core"))))
        try {
            HostedLobbyFixture(Path.of(checkNotNull(fixtures)), scratch).use {
                test(it, scratch, scope, GameRepository(engine))
            }
        } finally {
            scope.cancel()
            runBlocking { engine.close() }
            scratch.toFile().deleteRecursively()
        }
    }

    private class Vault : ChatVault {
        private val values = java.util.concurrent.ConcurrentHashMap<ChatVaultScope, ByteArray>()
        override fun read(scope: ChatVaultScope): ByteArray? = values[scope]?.copyOf()
        override fun write(scope: ChatVaultScope, opaqueState: ByteArray) { values[scope] = opaqueState.copyOf() }
    }
}
