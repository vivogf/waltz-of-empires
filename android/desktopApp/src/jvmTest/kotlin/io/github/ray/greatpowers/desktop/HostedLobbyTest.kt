package io.github.ray.greatpowers.desktop

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.unit.Density
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import io.github.ray.greatpowers.ApiFailure
import io.github.ray.greatpowers.ChatCipherContext
import io.github.ray.greatpowers.ChatController
import io.github.ray.greatpowers.ChatDependencies
import io.github.ray.greatpowers.ChatOutgoing
import io.github.ray.greatpowers.ChatPhase
import io.github.ray.greatpowers.ChatTarget
import io.github.ray.greatpowers.ChatVault
import io.github.ray.greatpowers.ChatVaultScope
import io.github.ray.greatpowers.TinkChatCipher
import io.github.ray.greatpowers.FriendsApi
import io.github.ray.greatpowers.FriendsFiles
import io.github.ray.greatpowers.FriendsServer
import io.github.ray.greatpowers.FriendsSession
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.GreatPowersApp
import io.github.ray.greatpowers.shared.ui.HomeStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.PendingWriteFailure
import io.github.ray.greatpowers.RoomCreateOptions
import io.github.ray.greatpowers.Submission
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.URI
import java.net.UnixDomainSocketAddress
import java.nio.channels.Channels
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.security.KeyStore
import java.security.SecureRandom
import java.util.HexFormat
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import org.junit.Assume.assumeTrue
import kotlin.io.encoding.Base64

/** Exercises the production HTTP client against the actual local Go server. */
class HostedLobbyTest {
    @Test
    fun twoTinkClientsVerifyAndRecoverWithoutGivingTheServerText() = runBlocking {
        val fixtureDir = System.getProperty("waltz.hosted.fixture")
        assumeTrue("Supply the chat-enabled Go fixture",
            fixtureDir != null && Files.isRegularFile(Path.of(fixtureDir).resolve("chat-enabled")))
        val scratch = Files.createTempDirectory("waltz-chat-verified-")
        try {
            HostedLobbyFixture(Path.of(checkNotNull(fixtureDir)), scratch).use { server ->
                val endpoint = FriendsServer.hosted(server.url)
                val files = DesktopFriendsFiles(File("unused-on-posix"), windows = false)
                val firstDir = scratch.resolve("first").toFile()
                val secondDir = scratch.resolve("second").toFile()
                var firstApi = FriendsApi(firstDir, endpoint, files, files)
                var secondApi = FriendsApi(secondDir, endpoint, files, files)
                val invite = firstApi.create()
                val room = secondApi.join(invite.code)
                // The fixture models a private platform vault without requiring Windows DPAPI on macOS.
                val protected = mutableMapOf<ChatVaultScope, ByteArray>()
                val vault = object : ChatVault {
                    override fun read(scope: ChatVaultScope) = protected[scope]?.copyOf()
                    override fun write(scope: ChatVaultScope, opaqueState: ByteArray) {
                        protected[scope] = opaqueState.copyOf()
                    }
                }
                val dependencies = ChatDependencies(TinkChatCipher, vault)
                fun firstClient() = ChatController(ChatTarget(ChatCipherContext(server.url, room.id, 0), firstApi), dependencies)
                fun secondClient() = ChatController(ChatTarget(ChatCipherContext(server.url, room.id, 1), secondApi), dependencies)
                var first = firstClient()
                var second = secondClient()
                first.refresh()
                second.refresh()
                first.refresh()
                val code = assertNotNull(first.ui.value.code)
                assertEquals(code, second.ui.value.code)
                assertEquals(12, code.length)
                assertFalse(first.send("must not leave the app"))
                assertTrue(first.confirm(code))
                assertTrue(second.confirm(code))

                val privateText = "Проверка закрытого чата Waltz, только тест."
                server.fault.set(HostedLobbyFixture.Fault.BeforeChat)
                assertFalse(first.send(privateText))
                assertTrue(first.ui.value.pending)
                assertTrue(firstApi.getChat(room.id, 0).messages.isEmpty())

                server.restart()
                firstApi = FriendsApi(firstDir, endpoint, files, files)
                secondApi = FriendsApi(secondDir, endpoint, files, files)
                first = firstClient()
                second = secondClient()
                first.refresh()
                assertEquals(ChatPhase.Ready, first.ui.value.phase)
                assertTrue(first.ui.value.canRetry)
                assertTrue(first.retry())
                second.refresh()
                assertEquals(privateText, second.ui.value.messages.single().text)
                assertEquals(privateText, first.ui.value.messages.single().text)
                assertFalse(protected.values.any { it.decodeToString().contains(privateText) })
                val reply = "я".repeat(512)
                assertTrue(second.send(reply))
                first.refresh()
                assertEquals(reply, first.ui.value.messages.last().text)
                val wire = firstApi.getChat(room.id, 0).messages.first()
                assertFalse(Base64.Default.decode(wire.body).decodeToString().contains(privateText))

                Files.walk(scratch.resolve("rooms")).use { paths ->
                    paths.filter(Files::isRegularFile).forEach { file ->
                        val data = Files.readAllBytes(file).decodeToString()
                        assertFalse(data.contains(privateText))
                        assertFalse(data.contains(Base64.Default.encode(privateText.encodeToByteArray())))
                    }
                }
                server.fault.set(HostedLobbyFixture.Fault.SwapChatSender)
                val tampered = secondClient()
                tampered.refresh()
                assertEquals(ChatPhase.Blocked, tampered.ui.value.phase)
                assertTrue(tampered.ui.value.messages.isEmpty())
            }
        } finally {
            scratch.toFile().deleteRecursively()
        }
        Unit
    }

    @Test
    fun expandedLobbyCanStartWithBotsAndAdmitMoreThanTwoHumans() {
        val fixtureDir = System.getProperty("waltz.hosted.fixture")
        assumeTrue("Supply the expanded Go fixture",
            fixtureDir != null && Files.isRegularFile(Path.of(fixtureDir).resolve("expanded-enabled")))
        val scratch = Files.createTempDirectory("waltz-expanded-")
        try {
            HostedLobbyFixture(Path.of(checkNotNull(fixtureDir)), scratch).use { server ->
                val endpoint = FriendsServer.hosted(server.url)
                val files = DesktopFriendsFiles(File("unused-on-posix"), windows = false)
                fun install(name: String) = FriendsApi(scratch.resolve(name).toFile(), endpoint, files, files)
                val host = install("host")
                val france = install("france")
                val germany = install("germany")
                assertEquals(true, host.games().canExpand)
                val lobby = host.create(RoomCreateOptions("classical", "England", 5))
                assertEquals("waiting", lobby.status)
                assertEquals(listOf("England"), lobby.people)
                assertEquals(5, lobby.phaseMinutes)
                val before = france.preview(lobby.inviteCode)
                assertEquals("classical", before.variant)
                assertTrue("France" in before.available && "England" !in before.available)

                val started = host.start(lobby.id)
                assertEquals("running", started.status)
                assertEquals(listOf("England"), started.people)
                assertEquals(lobby.inviteCode, started.inviteCode)
                assertEquals("running", france.preview(lobby.inviteCode).status)
                france.join(lobby.inviteCode, "France")
                assertFalse("France" in germany.preview(lobby.inviteCode).available)
                germany.join(lobby.inviteCode, "Germany")
                val playing = host.open(lobby.id)
                assertEquals(listOf("England", "France", "Germany"), playing.people)
                assertEquals(0, playing.seat)
                assertEquals(1, france.open(lobby.id).seat)
                assertEquals(2, germany.open(lobby.id).seat)
                assertEquals(5, playing.phaseMinutes)
                assertEquals(lobby.inviteCode, playing.inviteCode)

                val locked = host.submit(lobby.id, Submission(playing.step, listOf(listOf("lon", "Hold"))), "England")
                assertTrue(locked.ready)
                assertTrue("England" in locked.confirmed)
                assertFalse(locked.opponentReady)
                france.submit(lobby.id, Submission(playing.step, listOf(listOf("par", "Hold"))), "France")
                val next = germany.submit(lobby.id, Submission(playing.step, listOf(listOf("mun", "Hold"))), "Germany")
                assertTrue(next.step > playing.step)

                val pair = "${lobby.id}_0_2"
                assertEquals(0, host.getChat(pair, 0).seat)
                assertEquals(1, germany.getChat(pair, 0).seat)
                assertEquals(404, assertFailsWith<ApiFailure> { france.getChat(pair, 0) }.status)
            }
        } finally {
            scratch.toFile().deleteRecursively()
        }
    }

    @Test
    fun hostedChatTransportKeepsPacketsOpaque() {
        val fixtureDir = System.getProperty("waltz.hosted.fixture")
        assumeTrue("Supply the chat-enabled Go fixture",
            fixtureDir != null && Files.isRegularFile(Path.of(fixtureDir).resolve("chat-enabled")))
        val scratch = Files.createTempDirectory("waltz-chat-wire-")
        try {
            HostedLobbyFixture(Path.of(checkNotNull(fixtureDir)), scratch).use { server ->
                val endpoint = FriendsServer.hosted(server.url)
                val files = DesktopFriendsFiles(File("unused-on-posix"), windows = false)
                val first = FriendsApi(scratch.resolve("first").toFile(), endpoint, files, files)
                val second = FriendsApi(scratch.resolve("second").toFile(), endpoint, files, files)
                assertEquals(true, first.games().canChat)
                val invite = first.create()
                val room = second.join(invite.code)
                assertEquals(listOf("", ""), first.getChat(room.id, 0).keys)
                first.publishKey(room.id, "AAEC/w==")
                second.publishKey(room.id, "AQD//w==")
                val id = UUID.randomUUID().toString()
                val envelope = ChatOutgoing(id, "AMT//w==") // A synthetic wire value, never a player's text.
                assertEquals(1L, first.postChat(room.id, envelope))
                assertEquals(1L, first.postChat(room.id, envelope))
                val page = second.getChat(room.id, 0)
                assertEquals(room.id, page.room)
                assertEquals(1, page.seat)
                assertEquals(listOf("AAEC/w==", "AQD//w=="), page.keys)
                val message = page.messages.single()
                assertEquals(id, message.id)
                assertEquals(0, message.seat)
                assertEquals(envelope.body, message.body)
                assertTrue(second.getChat(room.id, message.seq).messages.isEmpty())
            }
        } finally {
            scratch.toFile().deleteRecursively()
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun clickOnlineJoinByCodeAndSendARealOrder() {
        val fixtureDir = System.getProperty("waltz.hosted.fixture")
        assumeTrue("Supply an isolated TLS fixture with -PwaltzHostedFixture", fixtureDir != null)
        val scratch = Files.createTempDirectory("waltz-hosted-ui-")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val engine = SidecarEngine(Path.of(checkNotNull(System.getProperty("waltz.core"))))
        try {
            HostedLobbyFixture(Path.of(checkNotNull(fixtureDir)), scratch).use { server ->
                val endpoint = FriendsServer.hosted(server.url)
                val desktopFiles = DesktopFriendsFiles(File("unused-on-posix"), windows = false)
                val host = FriendsApi(scratch.resolve("host").toFile(), endpoint, desktopFiles, desktopFiles)
                val invite = host.create()
                val expandedUi = host.games().canExpand == true
                val repository = GameRepository(engine)
                val settings = MemoryAppSettings(start = false)
                val home = HomeStateHolder(repository, scope)
                val nav = AppNavigator()
                val guestDir = scratch.resolve("ui-guest").toFile()
                val session = FriendsSession(repository, settings, scope, guestDir, endpoint, desktopFiles, desktopFiles)
                val beforeOpen = server.requests.get()
                runSkikoComposeUiTest(Size(1180f, 760f), Density(1f)) {
                    setContent {
                        GreatPowersApp(home, nav, settings = settings, friends = { DesktopLobby(session, nav) })
                    }
                    waitUntilAtLeastOneExists(hasTestTag("btn:friends"), 10_000)
                    assertEquals(beforeOpen, server.requests.get(), "home made no network request")
                    onNodeWithTag("btn:friends").performClick()
                    val codeTag = if (expandedUi) "expanded:code" else "friends:code"
                    waitUntilAtLeastOneExists(hasTestTag(codeTag), 10_000)
                    onNodeWithTag(codeTag).performTextInput(invite.code)
                    if (expandedUi) {
                        onNodeWithTag("expanded:preview").performClick()
                        waitUntilAtLeastOneExists(hasTestTag("expanded:join"), 10_000)
                        onNodeWithTag("expanded:join").performClick()
                    } else onNodeWithTag("friends:join").performClick()
                    waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
                    waitUntilAtLeastOneExists(hasTestTag("province:mun"), 10_000)
                    val openingStep = runOnIdle { assertNotNull(session.room).step }
                    onNodeWithTag("province:mun").performClick()
                    onNodeWithTag("order-type:Hold").performClick()
                    onNodeWithTag("btn:ready").performClick()
                    onNodeWithTag("btn:ready-confirm").performClick()
                    waitUntil(timeoutMillis = 10_000) { session.room?.ready == true }
                    assertTrue(host.open(invite.id).opponentReady)
                    host.submit(invite.id, Submission(openingStep, listOf(listOf("par", "Hold"))), "France")
                    waitUntil(timeoutMillis = 10_000) { (session.room?.step ?: 0) > openingStep }
                }
            }
        } finally {
            scope.cancel()
            runBlocking { engine.close() }
            scratch.toFile().deleteRecursively()
        }
    }

    @Test
    fun bothSeatsRecoverOverHttpsAfterRestartAndLostResponses() {
        val fixtureDir = System.getProperty("waltz.hosted.fixture")
        assumeTrue("Supply an isolated TLS fixture with -PwaltzHostedFixture", fixtureDir != null)
        val scratch = Files.createTempDirectory("waltz-hosted-test-")
        try {
            HostedLobbyFixture(Path.of(checkNotNull(fixtureDir)), scratch).use { server ->
                val hostDir = scratch.resolve("host").toFile()
                val guestDir = scratch.resolve("guest").toFile()
                val files = DesktopFriendsFiles(File("unused-on-posix"), windows = false)
                val settings = FriendsServer.hosted(server.url)
                var host = FriendsApi(hostDir, settings, files, files)
                var guest = FriendsApi(guestDir, settings, files, files)
                val hostIdentity = host.fingerprint()
                val guestIdentity = guest.fingerprint()
                assertTrue(host.games().canCreate == true)
                assertTrue(guest.list().isEmpty())

                val invite = host.create()
                val room = guest.join(invite.code)
                assertEquals(invite.id, room.id)
                assertEquals("Germany", room.state.human)
                val playing = host.open(room.id)
                assertEquals("France", playing.state.human)
                assertTrue(playing.editable)
                val order = Submission(playing.step, listOf(listOf("par", "Hold")))

                val writesBlocked = object : FriendsFiles by files {
                    override fun write(file: File, value: String) {
                        throw IOException("test storage failure")
                    }
                }
                val blockedHost = FriendsApi(hostDir, settings, files, writesBlocked)
                val before = server.requests.get()
                assertFailsWith<PendingWriteFailure> { blockedHost.submit(room.id, order, "France") }
                assertEquals(before, server.requests.get(), "no order left the client when storage failed")

                server.fault.set(HostedLobbyFixture.Fault.BeforeOrders)
                assertFailsWith<IOException> { host.submit(room.id, order, "France") }
                server.restart()
                host = FriendsApi(hostDir, settings, files, files)
                guest = FriendsApi(guestDir, settings, files, files)
                assertEquals(hostIdentity, host.fingerprint())
                assertEquals(guestIdentity, guest.fingerprint())
                val recovered = host.open(room.id)
                assertTrue(recovered.editable && !recovered.ready)
                assertEquals(order.orders, assertNotNull(recovered.retry).orders)
                assertEquals(room.id, guest.list().single().id)

                server.fault.set(HostedLobbyFixture.Fault.AfterOrders)
                assertFailsWith<IOException> { host.submit(room.id, order, "France") }
                server.restart()
                host = FriendsApi(hostDir, settings, files, files)
                guest = FriendsApi(guestDir, settings, files, files)
                assertTrue(host.open(room.id).ready)
                assertNull(host.open(room.id).retry)
                assertTrue(guest.open(room.id).opponentReady)
                val next = guest.submit(room.id, Submission(room.step, listOf(listOf("mun", "Hold"))), "Germany")
                assertTrue(next.step > room.step)
                assertEquals(next.step, host.open(room.id).step)

                val requests = server.requests.get()
                val wrongHost = FriendsServer.hosted(server.url.replace("waltz.test", "other-waltz.test"))
                val untrusted = FriendsApi(scratch.resolve("wrong-host").toFile(), wrongHost, files, files)
                assertFailsWith<SSLHandshakeException> { untrusted.games() }
                assertEquals(requests, server.requests.get(), "TLS rejection happens before HTTP")

                server.fault.set(HostedLobbyFixture.Fault.Redirect)
                assertEquals(302, assertFailsWith<ApiFailure> { guest.games() }.status)
                assertEquals(requests + 1, server.requests.get(), "the redirect was not followed")
                assertEquals(HostedLobbyFixture.Fault.None, server.fault.get())
            }
        } finally {
            scratch.toFile().deleteRecursively()
        }
    }
}

internal class HostedLobbyFixture(
    private val fixtures: Path,
    private val scratch: Path,
    private val play: Boolean = false,
    private val ownersFile: Path? = null,
    private val practice: Boolean = false,
    private val recordCreateFields: Boolean = false,
) : AutoCloseable {
    enum class Fault {
        None, BeforeOrders, AfterOrders, BeforeRoomRead, BeforeChat, SwapChatSender, Redirect, RoomsFull,
        WaitingRooms, RateLimited, MalformedRateLimited, OversizedRateLimited, ControlBadRequest, BeforeControl, AfterControl,
        AfterPracticeCreate, AfterPracticeJoin, AfterPracticeChat, PracticeChatBlocked, PracticeChatRateLimited,
    }

    class HeldOrderRejection : AutoCloseable {
        val waiting = CountDownLatch(1)
        private val resume = CountDownLatch(1)
        val status = AtomicInteger()

        // Only the first request is modified, so the real room judge rejects a duplicated legal order.
        fun duplicateOrder(body: ByteArray): ByteArray {
            waiting.countDown()
            check(resume.await(10, TimeUnit.SECONDS)) { "Order rejection was not released" }
            val data = Json.parseToJsonElement(body.decodeToString()).jsonObject
            val orders = data.getValue("orders").jsonArray
            return JsonObject(data + ("orders" to JsonArray(orders + orders.first()))).toString().encodeToByteArray()
        }

        override fun close() = resume.countDown()
    }

    private val holdingRejection = AtomicReference<HeldOrderRejection?>()
    private val httpWorkers = Executors.newFixedThreadPool(2)

    fun rejectNextOrderAfterPause(): HeldOrderRejection =
        HeldOrderRejection().also { check(holdingRejection.compareAndSet(null, it)) }

    private val loopback = InetAddress.getByName("127.0.0.1")
    private val backendPort = ServerSocket(0, 1, loopback).use { it.localPort }
    private var backend: Process? = null
    private val practiceLoopback = practice && Files.isRegularFile(fixtures.resolve("practice-loopback"))
    private class PracticeRelay(val port: Int, val secret: String)
    @Volatile private var practiceRelay: PracticeRelay? = null
    val requests = AtomicInteger()
    val orderRequests = AtomicInteger()
    val fault = AtomicReference(Fault.None)
    val createFields = ConcurrentLinkedQueue<Set<String>>()
    val practiceChatCursors = ConcurrentLinkedQueue<Long>()
    val practiceChatPosts = AtomicInteger()
    private val proxy = HttpsServer.create(InetSocketAddress(loopback, 0), 0)
    private val prefix = if (practice) "/waltz-practice" else "/waltz"
    val url = "https://${if (practice) "localhost" else "waltz.test"}:${proxy.address.port}$prefix"
    val port get() = proxy.address.port
    private var socketDirectory: Path? = null

    init {
        try {
            if (practice) {
                require(play && ownersFile == null)
                if (!practiceLoopback) {
                    socketDirectory = Files.createTempDirectory(
                        Path.of("/tmp").toRealPath(), "wp-",
                        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")),
                    )
                }
            }
            val keys = KeyStore.getInstance("PKCS12")
            val pass = Files.readString(fixtures.resolve("fixture-password")).trimEnd().toCharArray()
            try {
                Files.newInputStream(fixtures.resolve("server.p12")).use { keys.load(it, pass) }
                val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
                managers.init(keys, pass)
                val context = SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) }
                proxy.httpsConfigurator = HttpsConfigurator(context)
            } finally {
                pass.fill('\u0000')
            }
            proxy.executor = httpWorkers
            proxy.createContext("$prefix/v1") { exchange -> forward(exchange) }
            restart()
            proxy.start()
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    fun restart() {
        stopBackend()
        if (practiceLoopback) {
            startPracticeLoopback()
            return
        }
        val arguments = listOf(
            fixtures.resolve("friends").toString(),
            "-hosted", if (ownersFile == null) "-hosted-create=any" else "-hosted-create=allowlist", "-behind-proxy",
            "-data", scratch.resolve("rooms").toString(),
            "-phase", "1h",
        ) + (if (play) listOf("-play") else emptyList()) +
            (if (practice) listOf("-practice", "-proxy-socket", socketPath().toString())
            else listOf("-bind", loopback.hostAddress, "-port", backendPort.toString())) +
            (ownersFile?.let { listOf("-owners-file", it.toString()) }.orEmpty())
        backend = ProcessBuilder(arguments)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .start()
        repeat(200) {
            if (backend?.isAlive != true) throw IOException("test Friends server exited")
            val healthy = runCatching {
                if (practice) unixRequest("GET", "/healthz").first == 204
                else {
                    val probe = upstream("/healthz")
                    try {
                        probe.responseCode == 204
                    } finally {
                        probe.disconnect()
                    }
                }
            }.getOrDefault(false)
            if (healthy) return
            Thread.sleep(25L)
        }
        throw IOException("test Friends server did not start")
    }

    private fun startPracticeLoopback() {
        val process = ProcessBuilder(
            fixtures.resolve("friends-practice.test").toString(),
            "-test.run=^TestPracticeLoopbackFixtureProcess$", "-test.timeout=46m",
        ).apply {
            environment()["WALTZ_PRACTICE_TEST_DATA"] = scratch.resolve("rooms").toAbsolutePath().toString()
            redirectError(ProcessBuilder.Redirect.DISCARD)
        }.start()
        backend = process
        val nonce = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val secret = HexFormat.of().formatHex(nonce)
        nonce.fill(0)
        val handshake = "$secret\n".encodeToByteArray()
        try {
            process.outputStream.write(handshake)
            process.outputStream.flush()
        } finally {
            handshake.fill(0)
        }
        val ready = FutureTask { process.inputStream.bufferedReader().readLine()?.toIntOrNull() }
        Thread(ready, "practice-test-relay-ready").apply { isDaemon = true }.start()
        val port = try {
            ready.get(5, TimeUnit.SECONDS)?.takeIf { it in 1..65535 }
        } finally {
            ready.cancel(true)
        } ?: throw IOException("practice test relay did not announce a port")
        val relay = PracticeRelay(port, secret)
        val unauthenticated = upstream("/healthz", port)
        try {
            check(unauthenticated.responseCode == 404)
        } finally {
            unauthenticated.disconnect()
        }
        check(practiceLoopbackRequest(relay, "GET", "/healthz", null, byteArrayOf()).first == 204)
        practiceRelay = relay
    }

    private fun upstream(path: String, port: Int = backendPort): HttpURLConnection =
        (URI("http://127.0.0.1:$port$path").toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
            connectTimeout = 750
            readTimeout = 4000
            instanceFollowRedirects = false
        }

    private fun forward(exchange: HttpExchange) {
        exchange.use {
            requests.incrementAndGet()
            val path = exchange.requestURI.rawPath.removePrefix(prefix)
            val shouldDrop = path.endsWith("/orders")
            if (shouldDrop) orderRequests.incrementAndGet()
            if (shouldDrop && fault.compareAndSet(Fault.BeforeOrders, Fault.None)) return
            if (path == "/v1/games" && exchange.requestMethod == "POST" &&
                fault.compareAndSet(Fault.RoomsFull, Fault.None)) {
                val body = "{\"error\":\"hosted_room_capacity\"}".encodeToByteArray()
                exchange.sendResponseHeaders(409, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
                return
            }
            val control = path.endsWith("/control") && exchange.requestMethod == "POST"
            if (control && fault.compareAndSet(Fault.BeforeControl, Fault.None)) return
            if (control && fault.compareAndSet(Fault.ControlBadRequest, Fault.None)) {
                val body = "{\"error\":\"bad_request\"}".encodeToByteArray()
                exchange.responseHeaders.set("Content-Type", "application/json")
                exchange.sendResponseHeaders(400, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
                return
            }
            if (path == "/v1/games" && exchange.requestMethod == "POST") {
                val reply = when {
                    fault.compareAndSet(Fault.WaitingRooms, Fault.None) -> "{\"error\":\"waiting_room_limit\"}"
                    fault.compareAndSet(Fault.RateLimited, Fault.None) -> "{\"error\":\"rate_limited\"}"
                    fault.compareAndSet(Fault.MalformedRateLimited, Fault.None) -> "not-json"
                    fault.compareAndSet(Fault.OversizedRateLimited, Fault.None) ->
                        "{\"pad\":\"${"x".repeat(2200)}\",\"error\":\"waiting_room_limit\"}"
                    else -> null
                }
                if (reply != null) {
                    val body = reply.encodeToByteArray()
                    exchange.responseHeaders.set("Content-Type", "application/json")
                    exchange.sendResponseHeaders(429, body.size.toLong())
                    exchange.responseBody.use { it.write(body) }
                    return
                }
            }
            if (exchange.requestMethod == "GET" && path.startsWith("/v1/games/") &&
                path.removePrefix("/v1/games/").none { it == '/' } && fault.get() == Fault.BeforeRoomRead
            ) return
            if (path.endsWith("/chat") && exchange.requestMethod == "POST" &&
                fault.compareAndSet(Fault.BeforeChat, Fault.None)) return
            if (fault.compareAndSet(Fault.Redirect, Fault.None)) {
                exchange.responseHeaders.set("Location", url.replace("waltz.test", "other-waltz.test") + path)
                exchange.sendResponseHeaders(302, -1)
                return
            }
            val rejection = if (shouldDrop) holdingRejection.getAndSet(null) else null
            val query = exchange.requestURI.rawQuery?.let { "?$it" }.orEmpty()
            if (practice) {
                forwardPractice(exchange, path, query)
                return
            }
            val target = upstream(path + query)
            try {
                exchange.requestHeaders.getFirst("Authorization")?.let { target.setRequestProperty("Authorization", it) }
                target.setRequestProperty("X-Forwarded-Proto", "https")
                target.setRequestProperty("X-Waltz-Client-IP", loopback.hostAddress)
                target.requestMethod = exchange.requestMethod
                if (exchange.requestMethod == "POST") {
                    val original = exchange.requestBody.use { it.readAllBytes() }
                    if (recordCreateFields && path == "/v1/games") {
                        createFields.add(Json.parseToJsonElement(original.decodeToString()).jsonObject.keys.toSet())
                    }
                    val body = rejection?.duplicateOrder(original) ?: original
                    target.doOutput = true
                    target.setFixedLengthStreamingMode(body.size)
                    target.setRequestProperty("Content-Type", "application/json")
                    target.outputStream.use { it.write(body) }
                }
                val status = target.responseCode
                rejection?.status?.set(status)
                val body = (if (status < 400) target.inputStream else target.errorStream)?.use { it.readAllBytes() } ?: byteArrayOf()
                if (status == 200 && shouldDrop && fault.compareAndSet(Fault.AfterOrders, Fault.None)) return
                if (status == 200 && control && fault.compareAndSet(Fault.AfterControl, Fault.None)) return
                val response = if (status == 200 && exchange.requestMethod == "GET" && path.endsWith("/chat") &&
                    fault.compareAndSet(Fault.SwapChatSender, Fault.None)) {
                    val page = Json.parseToJsonElement(body.decodeToString()).jsonObject
                    val rows = page.getValue("messages").jsonArray
                    val first = rows.first().jsonObject.toMutableMap()
                    first["seat"] = JsonPrimitive(1 - first.getValue("seat").jsonPrimitive.int)
                    JsonObject(page + ("messages" to JsonArray(listOf(JsonObject(first)) + rows.drop(1))))
                        .toString().encodeToByteArray()
                } else body
                exchange.responseHeaders.set("Content-Type", "application/json")
                exchange.sendResponseHeaders(status, response.size.toLong())
                exchange.responseBody.use { it.write(response) }
            } finally {
                target.disconnect()
            }
        }
    }

    private fun socketPath(): Path = checkNotNull(socketDirectory).resolve("friends.sock")

    private fun forwardPractice(exchange: HttpExchange, path: String, query: String) {
        val method = exchange.requestMethod
        if (method == "GET" && path.endsWith("/chat")) {
            practiceChatCursors.add(query.removePrefix("?after=").toLong())
        }
        val body = exchange.requestBody.use { it.readAllBytes() }
        if (method == "POST" && path.endsWith("/chat")) {
            practiceChatPosts.incrementAndGet()
            val current = fault.get()
            if (current in setOf(Fault.PracticeChatBlocked, Fault.PracticeChatRateLimited)) {
                val blocked = current == Fault.PracticeChatBlocked
                val code = if (blocked) "chat_blocked" else "rate_limited"
                if (!blocked) exchange.responseHeaders.set("Retry-After", "60")
                val error = "{\"error\":\"$code\"}".encodeToByteArray()
                exchange.responseHeaders.set("Content-Type", "application/json")
                exchange.sendResponseHeaders(if (blocked) 403 else 429, error.size.toLong())
                exchange.responseBody.use { it.write(error) }
                return
            }
        }
        if (method == "POST" && path == "/v1/games") {
            createFields.add(Json.parseToJsonElement(body.decodeToString()).jsonObject.keys.toSet())
        }
        val token = exchange.requestHeaders.getFirst("Authorization")
        val (status, response) = if (practiceLoopback) {
            practiceLoopbackRequest(checkNotNull(practiceRelay), method, path + query, token, body)
        } else unixRequest(method, path + query, token, body)
        if (status == 200 && method == "POST") {
            val drop = when {
                path == "/v1/games" -> Fault.AfterPracticeCreate
                path == "/v1/join" -> Fault.AfterPracticeJoin
                path.endsWith("/chat") -> Fault.AfterPracticeChat
                path.endsWith("/orders") -> Fault.AfterOrders
                else -> Fault.None
            }
            if (drop != Fault.None && fault.compareAndSet(drop, Fault.None)) return
        }
        exchange.responseHeaders.set("Content-Type", "application/json")
        exchange.sendResponseHeaders(status, response.size.toLong())
        exchange.responseBody.use { it.write(response) }
    }

    private fun practiceLoopbackRequest(
        relay: PracticeRelay, method: String, path: String, token: String?, body: ByteArray,
    ): Pair<Int, ByteArray> {
        val request = upstream(path, relay.port)
        try {
            request.requestMethod = method
            request.setRequestProperty("X-Waltz-Test-Relay", relay.secret)
            if (token != null) {
                request.setRequestProperty("Authorization", token)
                request.setRequestProperty("X-Forwarded-Proto", "https")
                request.setRequestProperty("X-Waltz-Client-IP", loopback.hostAddress)
            }
            if (method == "POST") {
                request.doOutput = true
                request.setRequestProperty("Content-Type", "application/json")
                request.setFixedLengthStreamingMode(body.size)
                request.outputStream.use { it.write(body) }
            }
            val status = request.responseCode
            val response = (if (status < 400) request.inputStream else request.errorStream)
                ?.use { it.readAllBytes() } ?: byteArrayOf()
            return status to response
        } finally {
            request.disconnect()
        }
    }

    private fun unixRequest(method: String, path: String, token: String? = null, body: ByteArray = byteArrayOf()): Pair<Int, ByteArray> {
        SocketChannel.open(UnixDomainSocketAddress.of(socketPath())).use { socket ->
            // HTTP/1.0 and connection close keep this private fixture's response framing simple.
            val request = buildString {
                append("$method $path HTTP/1.0\r\nHost: localhost\r\nConnection: close\r\n")
                if (token != null) {
                    append("Authorization: $token\r\nX-Forwarded-Proto: https\r\n")
                    append("X-Waltz-Client-IP: ${loopback.hostAddress}\r\n")
                }
                if (body.isNotEmpty()) append("Content-Type: application/json\r\nContent-Length: ${body.size}\r\n")
                append("\r\n")
            }
            val output = Channels.newOutputStream(socket)
            output.write(request.encodeToByteArray())
            output.write(body)
            val response = Channels.newInputStream(socket).readNBytes(2 shl 20)
            val text = response.toString(Charsets.ISO_8859_1)
            val bodyAt = text.indexOf("\r\n\r\n")
            check(bodyAt >= 0 && response.size < (2 shl 20))
            val status = text.substringBefore("\r\n").split(' ', limit = 3)[1].toInt()
            return status to response.copyOfRange(bodyAt + 4, response.size)
        }
    }

    private fun stopBackend() {
        practiceRelay = null
        backend?.let {
            if (practiceLoopback) runCatching { it.outputStream.close() } else it.destroy()
            if (!it.waitFor(3, TimeUnit.SECONDS)) {
                it.destroyForcibly()
                it.waitFor(3, TimeUnit.SECONDS)
            }
            if (practiceLoopback) it.inputStream.close()
        }
        backend = null
    }

    override fun close() {
        proxy.stop(0)
        httpWorkers.shutdownNow()
        stopBackend()
        socketDirectory?.toFile()?.deleteRecursively()
    }
}
