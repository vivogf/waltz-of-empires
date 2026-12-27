package io.github.ray.greatpowers.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.ray.greatpowers.FriendsApi
import io.github.ray.greatpowers.FriendsFiles
import io.github.ray.greatpowers.FriendsServer
import io.github.ray.greatpowers.FriendsSession
import io.github.ray.greatpowers.LobbyProblem
import io.github.ray.greatpowers.Snapshot
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue

@OptIn(ExperimentalTestApi::class)
class HostedOrderLifetimeTest {
    @Test
    fun closingAfterConfirmationKeepsTheExactOrderForRetryWhenDeliveryFails() = withLobby { lobby ->
        with(lobby) {
            readyBoard()
            server.fault.set(HostedLobbyFixture.Fault.BeforeOrders)
            confirmWithDelayedWrite()
            val awaited = runOnIdle {
                mounted.value = false
                applicationScope.coroutineContext.job.children.toList()
            }
            waitUntil(timeoutMillis = 10_000) { !lobbyScope.isActive }
            requests.release()
            runBlocking { withTimeout(10_000) { awaited.joinAll() } }

            val recovered = host.open(room.id)
            assertFalse(recovered.ready)
            val retry = assertNotNull(recovered.retry)
            assertEquals(room.step, retry.step)
            assertEquals(listOf(order), retry.orders)
            assertTrue(host.submit(room.id, retry, "France").ready)
            assertNull(host.open(room.id).retry)
        }
    }

    @Test
    fun backReturnsToTheLobbyWhileTheConfirmedOrderFinishesSaving() = withLobby { lobby ->
        with(lobby) {
            val board = readyBoard()
            server.fault.set(HostedLobbyFixture.Fault.BeforeOrders)
            confirmWithDelayedWrite()
            val awaited = runOnIdle {
                // This is the Back/Esc path shared by Android and desktop in a running game.
                assertFalse(board.back())
                session.lobby()
                assertNull(session.room)
                applicationScope.coroutineContext.job.children.toList()
            }
            val previous = session
            runOnIdle { screen.value++ }
            waitUntil(timeoutMillis = 10_000) { session !== previous }
            val reopened = readyBoard()
            runOnIdle {
                assertTrue(session.submittingOrders)
                val before = requests.dispatches.get()
                reopened.confirmReady()
                assertEquals(before, requests.dispatches.get())
                assertFalse(reopened.orders.value.busy)
            }
            requests.release()
            runBlocking { withTimeout(10_000) { awaited.joinAll() } }
            val retry = assertNotNull(host.open(room.id).retry)
            assertEquals(room.step, retry.step)
            assertEquals(listOf(order), retry.orders)
        }
    }

    @Test
    fun localeChangeKeepsTheSessionAndTheConfirmedOrder() = withLobby { lobby ->
        with(lobby) {
            readyBoard()
            val original = session
            confirmWithDelayedWrite()
            runOnIdle { language.value = "ru" }
            waitUntil(timeoutMillis = 10_000) { composedLanguage == "ru" }
            assertSame(original, session)
            assertTrue(lobbyScope.isActive)
            requests.release()

            waitUntil(timeoutMillis = 10_000) { session.room?.ready == true }
            val accepted = host.open(room.id)
            assertTrue(accepted.ready)
            assertEquals(listOf(order), accepted.state.pendingOrders.getValue("France"))
            assertNull(accepted.retry)
        }
    }

    @Test
    fun rejectedOrderStopsBeingAPendingRetryInTheReopenedSession() = withLobby { lobby ->
        with(lobby) {
            readyBoard()
            server.rejectNextOrderAfterPause().use { rejected ->
                confirmWithDelayedWrite()
                requests.release()
                waitUntil(timeoutMillis = 10_000) { rejected.waiting.count == 0L }
                val previous = session
                runOnIdle { screen.value++ }
                waitUntil(timeoutMillis = 10_000) { session !== previous }
                runOnIdle { session.open(room) }
                waitUntil(timeoutMillis = 10_000) { session.room?.retry != null && !session.busy }
                val reopened = runOnIdle { assertNotNull(session.board) }
                assertEquals(listOf(order), session.room?.retry?.orders)
                assertTrue(reopened.orders.value.busy)

                rejected.close()
                waitUntil(timeoutMillis = 10_000) { rejected.status.get() == 422 && !session.submittingOrders }
                assertNull(host.open(room.id).retry)
                refreshRoom()
                assertFalse(session.hasUnconfirmedOrders)
                assertSame(reopened, session.board)
                assertFalse(reopened.orders.value.busy)

                runOnIdle {
                    reopened.selectUnit("par")
                    reopened.chooseType("Move")
                    reopened.pick("pic")
                }
                refreshRoom()
                assertSame(reopened, session.board)
                val corrected = listOf("par", "Move", "pic")
                assertEquals(corrected, reopened.orders.value.orders["par"])
                assertNull(host.open(room.id).retry)

                runOnIdle {
                    failNextPendingWrite = true
                    reopened.requestReady()
                    reopened.confirmReady()
                }
                waitUntil(timeoutMillis = 10_000) { session.problem == LobbyProblem.PENDING_SAVE && !session.busy }
                refreshRoom()
                assertTrue(session.hasUnconfirmedOrders)
                assertNull(host.open(room.id).retry)
                runOnIdle { session.retry() }
                waitUntil(timeoutMillis = 10_000) { session.room?.ready == true }
                assertEquals(listOf(corrected), host.open(room.id).state.pendingOrders.getValue("France"))
            }
        }
    }

    @Test
    fun failedWriteAndTemporaryNetworkFailureKeepAnExplicitRetry() = withLobby { lobby ->
        with(lobby) {
            readyBoard()
            failNextPendingWrite = true
            confirmWithDelayedWrite()
            requests.release()
            waitUntil(timeoutMillis = 10_000) { session.problem == LobbyProblem.PENDING_SAVE && !session.busy }
            assertNull(host.open(room.id).retry)
            server.fault.set(HostedLobbyFixture.Fault.BeforeRoomRead)
            runOnIdle { session.refresh() }
            waitUntil(timeoutMillis = 10_000) { session.disconnected }
            assertTrue(session.hasUnconfirmedOrders)
            assertEquals(LobbyProblem.PENDING_SAVE, session.problem)
            server.fault.set(HostedLobbyFixture.Fault.None)
            refreshRoom()
            assertTrue(session.hasUnconfirmedOrders)
            assertEquals(LobbyProblem.PENDING_SAVE, session.problem)

            server.fault.set(HostedLobbyFixture.Fault.BeforeOrders)
            runOnIdle { session.retry() }
            waitUntil(timeoutMillis = 10_000) { !session.busy && !session.submittingOrders }
            assertEquals(listOf(order), host.open(room.id).retry?.orders)
            refreshRoom()
            assertTrue(session.hasUnconfirmedOrders)
            assertFalse(assertNotNull(session.room).ready)
            val board = assertNotNull(session.board)
            assertFalse(session.disconnected)

            runOnIdle {
                failNextPendingRead = true
                session.refresh()
            }
            waitUntil(timeoutMillis = 10_000) { session.disconnected }
            assertTrue(session.hasUnconfirmedOrders)
            assertSame(board, session.board)
            assertEquals(listOf(order), host.open(room.id).retry?.orders)
            refreshRoom()
            assertFalse(session.disconnected)
            assertTrue(session.hasUnconfirmedOrders)
            runOnIdle { session.retry() }
            waitUntil(timeoutMillis = 10_000) { session.room?.ready == true }
            assertEquals(listOf(order), host.open(room.id).state.pendingOrders["France"])
        }
    }

    @Test
    fun earlierPendingOrdersAndTheNewDraftSurviveAConflictWithoutSendingTheDraft() =
        withLobby(polling = false) { lobby ->
            with(lobby) {
                readyBoard()
                server.fault.set(HostedLobbyFixture.Fault.BeforeOrders)
                confirmWithDelayedWrite()
                val firstSession = session
                runOnIdle { screen.value++ }
                waitUntil(timeoutMillis = 10_000) { session !== firstSession }
                runOnIdle { session.open(room) }
                waitUntil(timeoutMillis = 10_000) { session.board != null && !session.busy }
                assertNull(session.room?.retry)
                val secondBoard = assertNotNull(session.board)
                val newOrder = listOf("par", "Move", "pic")
                runOnIdle {
                    secondBoard.selectUnit("par")
                    secondBoard.chooseType("Move")
                    secondBoard.pick("pic")
                }

                requests.release()
                waitUntil(timeoutMillis = 10_000) { !session.submittingOrders }
                assertEquals(listOf(order), host.open(room.id).retry?.orders)
                val before = server.orderRequests.get()
                runOnIdle {
                    secondBoard.requestReady()
                    secondBoard.confirmReady()
                }
                waitUntil(timeoutMillis = 10_000) { !session.busy && !session.submittingOrders }
                assertEquals(before, server.orderRequests.get())
                assertEquals(listOf(order), host.open(room.id).retry?.orders)
                refreshRoom()
                assertSame(secondBoard, session.board)
                assertEquals(newOrder, secondBoard.orders.value.orders["par"])
                assertTrue(session.hasConflictingDraft)
                assertTrue(session.hasUnconfirmedOrders)
                assertNull(session.problem?.takeUnless { it == LobbyProblem.REQUEST_UNCONFIRMED })

                runOnIdle { session.retry() }
                waitUntil(timeoutMillis = 10_000) { session.room?.ready == true }
                assertEquals(before + 1, server.orderRequests.get())
                assertEquals(listOf(order), host.open(room.id).state.pendingOrders.getValue("France"))
            }
        }

    private fun withLobby(polling: Boolean = true, check: ComposeUiTest.(Lobby) -> Unit) {
        val fixtureDir = System.getProperty("waltz.hosted.fixture")
        assumeTrue("Supply the local HTTPS fixture", fixtureDir != null)
        val scratch = Files.createTempDirectory("waltz-close-orders-")
        val engine = SidecarEngine(Path.of(checkNotNull(System.getProperty("waltz.core"))))
        try {
            HostedLobbyFixture(Path.of(checkNotNull(fixtureDir)), scratch).use { server ->
                Lobby(server, scratch, engine, polling).use { lobby ->
                    runSkikoComposeUiTest(Size(450f, 300f), Density(1f)) {
                        setContent { lobby.Content() }
                        check(lobby)
                    }
                }
            }
        } finally {
            runBlocking { engine.close() }
            scratch.toFile().deleteRecursively()
        }
    }

    private class Lobby(
        val server: HostedLobbyFixture,
        scratch: Path,
        engine: SidecarEngine,
        private val polling: Boolean,
    ) : AutoCloseable {
        val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val requests = HeldRequestDispatcher()
        val mounted = mutableStateOf(true)
        val language = mutableStateOf("en")
        val screen = mutableStateOf(0)
        private val endpoint = FriendsServer.hosted(server.url)
        private val files = DesktopFriendsFiles(File("unused-on-posix"), windows = false)
        private val hostDir = scratch.resolve("host").toFile()
        @Volatile var failNextPendingWrite = false
        @Volatile var failNextPendingRead = false
        private val pendingFiles = object : FriendsFiles by files {
            override fun read(file: File): String? {
                if (failNextPendingRead) {
                    failNextPendingRead = false
                    throw IOException("test pending read failure")
                }
                return files.read(file)
            }

            override fun write(file: File, value: String) {
                if (failNextPendingWrite) {
                    failNextPendingWrite = false
                    throw IOException("test pending write failure")
                }
                files.write(file, value)
            }
        }
        private val settings = MemoryAppSettings(start = false)
        private val repository = GameRepository(engine)
        val order = listOf("par", "Hold")
        val host = FriendsApi(hostDir, endpoint, files, files)
        val room: Snapshot
        lateinit var session: FriendsSession
        lateinit var lobbyScope: CoroutineScope
        var composedLanguage: String? = null

        init {
            val invite = host.create()
            FriendsApi(scratch.resolve("guest").toFile(), endpoint, files, files).join(invite.code)
            room = host.open(invite.id)
        }

        @Composable
        fun Content() {
            if (mounted.value) key(screen.value) {
                val childScope = rememberCoroutineScope()
                val online = remember(childScope) {
                    FriendsSession(
                        repository, settings, childScope, hostDir, endpoint, files, pendingFiles,
                        submissionScope = applicationScope, requestDispatcher = requests,
                    )
                }
                SideEffect {
                    lobbyScope = childScope
                    session = online
                }
                key(language.value) {
                    DisposableEffect(Unit) {
                        composedLanguage = language.value
                        onDispose {}
                    }
                    if (polling) LaunchedEffect(online) { online.poll() }
                }
            }
        }

        fun ComposeUiTest.readyBoard(): GameStateHolder {
            runOnIdle { session.open(room) }
            waitUntil(timeoutMillis = 10_000) { session.board != null && !session.busy }
            val board = runOnIdle { assertNotNull(session.board) }
            runOnIdle {
                board.selectUnit("par")
                board.chooseType("Hold")
                assertEquals(order, board.orders.value.orders["par"])
                board.requestReady()
                assertNotNull(board.readyConfirm.value)
            }
            val notSubmitted = host.open(room.id)
            assertFalse(notSubmitted.ready)
            assertNull(notSubmitted.retry)
            return board
        }

        fun ComposeUiTest.refreshRoom() {
            val prior = runOnIdle {
                val current = assertNotNull(session.room)
                session.refresh()
                current
            }
            waitUntil(timeoutMillis = 10_000) { session.room !== prior && session.room?.step == room.step }
        }

        fun ComposeUiTest.confirmWithDelayedWrite() {
            requests.hold = true
            runOnIdle { assertNotNull(session.board).confirmReady() }
            waitUntil(timeoutMillis = 10_000) { requests.isWaiting }
            // The action started, but its I/O dispatcher has not yet run the first disk write.
            val queued = host.open(room.id)
            assertFalse(queued.ready)
            assertNull(queued.retry)
        }

        override fun close() {
            requests.release()
            applicationScope.cancel()
        }
    }

    private class HeldRequestDispatcher : CoroutineDispatcher() {
        private val next = AtomicReference<Pair<CoroutineContext, Runnable>?>(null)
        val dispatches = AtomicInteger()
        @Volatile var hold = false
        val isWaiting get() = next.get() != null

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            dispatches.incrementAndGet()
            if (!hold) {
                Dispatchers.IO.dispatch(context, block)
            } else {
                hold = false
                check(next.compareAndSet(null, context to block)) { "Unexpected second held request" }
            }
        }

        fun release() {
            hold = false
            next.getAndSet(null)?.let { (context, block) -> Dispatchers.IO.dispatch(context, block) }
        }
    }
}
