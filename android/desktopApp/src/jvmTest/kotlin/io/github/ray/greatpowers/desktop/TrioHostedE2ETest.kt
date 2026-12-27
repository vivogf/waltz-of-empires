package io.github.ray.greatpowers.desktop

import io.github.ray.greatpowers.ALL
import io.github.ray.greatpowers.ApiFailure
import io.github.ray.greatpowers.ChatCipherContext
import io.github.ray.greatpowers.ChatDependencies
import io.github.ray.greatpowers.ChatTarget
import io.github.ray.greatpowers.ChatVault
import io.github.ray.greatpowers.ChatVaultScope
import io.github.ray.greatpowers.FriendsApi
import io.github.ray.greatpowers.FriendsChatPeer
import io.github.ray.greatpowers.FriendsServer
import io.github.ray.greatpowers.RoomCreateOptions
import io.github.ray.greatpowers.RoomMessenger
import io.github.ray.greatpowers.RoomPass
import io.github.ray.greatpowers.Submission
import io.github.ray.greatpowers.TinkChatCipher
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue

/**
 * Three synthetic profiles against the real Go Friends server on loopback:
 * full invitation, manual start with bots, group and private chat, orders
 * from all three humans, a server restart, then one client recreated over
 * the same profile directory and chat vault.
 */
class TrioHostedE2ETest {
    @Test
    fun threeInvitedPlayersChatOrderAndReturnAfterRestart() = runBlocking {
        val fixtureDir = System.getProperty("waltz.hosted.fixture")
        assumeTrue("Supply the expanded Go fixture",
            fixtureDir != null && Files.isRegularFile(Path.of(fixtureDir).resolve("expanded-enabled")))
        val secretsFixture = System.getenv("WALTZ_TEST_MAC_SECRETS_FIXTURE")
        assumeTrue("Build MacSecretsFixture.swift and set WALTZ_TEST_MAC_SECRETS_FIXTURE", secretsFixture != null)
        val secretsExe = Path.of(checkNotNull(secretsFixture))
        val scratch = Files.createTempDirectory("waltz-trio-")
        val jobs = mutableListOf<Job>()

        suspend fun await(description: String, condition: () -> Boolean) {
            try {
                withTimeout(30_000) {
                    while (!condition()) delay(200)
                }
            } catch (e: TimeoutCancellationException) {
                throw AssertionError("Timed out waiting for $description", e)
            }
        }

        try {
            HostedLobbyFixture(Path.of(checkNotNull(fixtureDir)), scratch).use { server ->
                val endpoint = FriendsServer.hosted(server.url)
                val files = DesktopFriendsFiles(File("unused-on-posix"), windows = false)
                val hostDir = scratch.resolve("host").toFile()
                val franceDir = scratch.resolve("france").toFile()
                val germanyDir = scratch.resolve("germany").toFile()
                val hostVault = MemoryChatVault()
                val germanyVault = MemoryChatVault()
                // France keeps its profile and chat vault on disk behind the
                // stock desktop vault and the synthetic secrets helper, so the
                // return below can reopen everything from new objects.
                val franceChatFolder = scratch.resolve("france-chat")
                Files.createDirectories(franceChatFolder)
                val franceFiles = DesktopFriendsFiles(MacSecrets(secretsExe))
                val franceVault = DesktopChatVault(franceChatFolder, MacSecrets(secretsExe))

                val hostApi = FriendsApi(hostDir, endpoint, files, files)
                val invite = hostApi.create(RoomCreateOptions("classical", "England", 5, true))
                val roomId = invite.id
                val hostPass = checkNotNull(RoomPass.load(hostVault, hostApi, endpoint.baseUrl, roomId, true))
                val code = hostPass.invitation(invite.code)

                fun guest(
                    nation: String,
                    directory: File,
                    vault: ChatVault,
                    guestFiles: DesktopFriendsFiles = files,
                ): FriendsApi {
                    val api = FriendsApi(directory, endpoint, guestFiles, guestFiles)
                    assertTrue(api.list().isEmpty(), "unexpected room before joining by invitation")
                    RoomPass.save(vault, api, endpoint.baseUrl, roomId, code.substringAfter('.'))
                    // The server receives only the lookup code; the random
                    // invitation part stays in each client's vault.
                    val joined = api.join(invite.code, nation, invited = true)
                    assertEquals(nation, joined.state.human)
                    return api
                }

                val franceApi = guest("France", franceDir, franceVault, franceFiles)
                val germanyApi = guest("Germany", germanyDir, germanyVault)

                val lobby = hostApi.open(roomId)
                assertEquals(listOf("England", "France", "Germany"), lobby.people)
                assertEquals("waiting", lobby.status)

                val started = hostApi.start(roomId)
                assertEquals("running", started.status)
                assertEquals(4, started.table?.computer?.size)
                assertEquals("England", hostApi.open(roomId).state.human)
                assertEquals("France", franceApi.open(roomId).state.human)
                assertEquals("Germany", germanyApi.open(roomId).state.human)

                fun messenger(me: String, api: FriendsApi, vault: ChatVault): RoomMessenger {
                    val people = hostApi.open(roomId).people
                    val mySeat = people.indexOf(me)
                    val pass = checkNotNull(
                        RoomPass.load(vault, api, endpoint.baseUrl, roomId, false))
                    val targets = people.mapIndexedNotNull { seat, nation ->
                        if (nation == me) null else {
                            val low = minOf(seat, mySeat)
                            val high = maxOf(seat, mySeat)
                            FriendsChatPeer(
                                nation,
                                ChatTarget(
                                    ChatCipherContext(
                                        endpoint.baseUrl,
                                        "${roomId}_${low}_$high",
                                        if (mySeat == low) 0 else 1,
                                    ),
                                    api,
                                ),
                            )
                        }
                    }
                    return RoomMessenger(targets, ChatDependencies(TinkChatCipher, vault), pass, me)
                }

                val hostMail = messenger("England", hostApi, hostVault)
                val franceMail = messenger("France", franceApi, franceVault)
                val germanyMail = messenger("Germany", germanyApi, germanyVault)
                jobs += launch { hostMail.poll() }
                jobs += launch { franceMail.poll() }
                jobs += launch { germanyMail.poll() }
                await("all three chats ready") {
                    hostMail.ready(ALL) && franceMail.ready(ALL) && germanyMail.ready(ALL)
                }

                assertTrue(hostMail.send(ALL, "trio group hello"))
                await("group message for both guests") {
                    franceMail.history(ALL).count { it.text == "trio group hello" } == 1 &&
                        germanyMail.history(ALL).count { it.text == "trio group hello" } == 1
                }

                assertTrue(hostMail.send("France", "trio private for France"))
                await("private message for France") {
                    franceMail.history("England").count { it.text == "trio private for France" } == 1
                }
                assertEquals(0, germanyMail.history("England").count { it.text == "trio private for France" })
                assertEquals(2, franceApi.getChat("${roomId}_0_1", 0).messages.size)
                assertEquals(1, germanyApi.getChat("${roomId}_0_2", 0).messages.size)

                val participants = listOf(hostApi, franceApi, germanyApi)
                val running = hostApi.open(roomId)
                assertTrue(running.deadline > 0)
                for ((index, api) in participants.withIndex()) {
                    val voted = api.control(api.open(roomId), "pause", "")
                    assertEquals(running.step, voted.step)
                    assertEquals(index == 2, voted.paused)
                    assertEquals(if (index == 2) 0L else running.deadline, voted.deadline)
                }
                val stoppedRooms = participants.map { api ->
                    val stopped = api.open(roomId)
                    assertEquals("vote", stopped.table?.paused)
                    assertEquals(running.step, stopped.step)
                    assertEquals(0L, stopped.deadline)
                    stopped
                }
                val (resumed, concurrent) = listOf(0, 2).map { seat ->
                    async(Dispatchers.IO) { participants[seat].control(stoppedRooms[seat], "resume", "") }
                }.awaitAll()
                assertTrue(resumed.deadline > 0)
                assertEquals(resumed.deadline, concurrent.deadline)
                for (api in participants) {
                    val current = api.open(roomId)
                    assertTrue(!current.paused)
                    assertEquals(running.step, current.step)
                    assertEquals(resumed.deadline, current.deadline)
                }

                val before = hostApi.open(roomId)
                assertEquals(before.step, franceApi.open(roomId).step)
                assertEquals(before.step, germanyApi.open(roomId).step)
                hostApi.submit(roomId, Submission(before.step, listOf(listOf("lon", "Hold"))), "England")
                franceApi.submit(roomId, Submission(before.step, listOf(listOf("par", "Hold"))), "France")
                germanyApi.submit(roomId, Submission(before.step, listOf(listOf("mun", "Hold"))), "Germany")

                await("move calculated") { hostApi.open(roomId).step > before.step }
                val afterHost = hostApi.open(roomId)
                val afterFrance = franceApi.open(roomId)
                val afterGermany = germanyApi.open(roomId)
                assertEquals("running", afterHost.status)
                for (other in listOf(afterFrance, afterGermany)) {
                    assertEquals(afterHost.step, other.step)
                    assertEquals(afterHost.state.phase.toString(), other.state.phase.toString())
                    assertEquals(afterHost.state.scCounts, other.state.scCounts)
                    assertEquals(afterHost.state.seed, other.state.seed)
                }

                // Restart Go with the original room files, then reopen France in a fresh JVM.
                for (job in jobs) job.cancelAndJoin()
                jobs.clear()
                server.restart()
                for (api in participants) {
                    val restored = api.open(roomId)
                    assertEquals(afterHost.step, restored.step)
                    assertEquals(afterHost.deadline, restored.deadline)
                    assertEquals(afterHost.state.phase.toString(), restored.state.phase.toString())
                }
                val newcomer = FriendsApi(scratch.resolve("late-guest").toFile(), endpoint, files, files)
                assertTrue(newcomer.list().isEmpty())
                assertEquals(404, assertFailsWith<ApiFailure> {
                    newcomer.join(invite.code, "Italy", invited = true)
                }.status)
                assertEquals(2, franceApi.getChat("${roomId}_0_1", 0).messages.size)
                assertEquals(1, germanyApi.getChat("${roomId}_0_2", 0).messages.size)
                jobs += launch { hostMail.poll() }
                jobs += launch { germanyMail.poll() }
                val childOut = scratch.resolve("france-child.out").toFile()
                fun childText() = if (childOut.exists()) childOut.readText() else ""
                suspend fun awaitChild(out: File, marker: String) {
                    fun text() = if (out.exists()) out.readText() else ""
                    try {
                        withTimeout(240_000) {
                            while (!text().contains(marker)) delay(250)
                        }
                    } catch (e: TimeoutCancellationException) {
                        throw AssertionError(
                            "Timed out waiting for child marker $marker; child output:\n${text().takeLast(2000)}", e)
                    }
                }
                fun franceChild(out: File, mode: String): Process {
                    val fixturePath = Path.of(checkNotNull(fixtureDir))
                    return ProcessBuilder(
                        File(System.getProperty("java.home"), "bin/java").absolutePath,
                        "-Djava.awt.headless=true",
                        "-Djdk.net.hosts.file=${fixturePath.resolve("hosts")}",
                        "-Djavax.net.ssl.trustStore=${fixturePath.resolve("trusted.jks")}",
                        "-Djavax.net.ssl.trustStoreType=JKS",
                        "-cp", childClasspath(),
                        TrioFranceClientMain::class.java.name,
                        endpoint.baseUrl,
                        roomId,
                        franceDir.absolutePath,
                        franceChatFolder.toString(),
                        secretsExe.toString(),
                        mode,
                    ).redirectErrorStream(true).redirectOutput(out).start()
                }
                val child = franceChild(childOut, "return")
                try {
                    val parentPid = ProcessHandle.current().pid()
                    println("TRIO_PIDS parent=$parentPid child=${child.pid()}")
                    assertTrue(child.pid() != parentPid, "France return must run in a new process")
                    awaitChild(childOut, "OPENED ")
                    val opened = childText().lineSequence().first { it.startsWith("OPENED ") }
                    assertEquals("OPENED France ${afterHost.step} ${afterHost.state.phase}", opened)
                    awaitChild(childOut, "PASS_LOADED")
                    awaitChild(childOut, "READY")
                    awaitChild(childOut, "HISTORY ")
                    val history = childText().lineSequence().first { it.startsWith("HISTORY ") }
                    assertTrue(
                        "group=1" in history && "groupSize=1" in history &&
                            "private=1" in history && "privateSize=1" in history,
                        "child history: $history",
                    )
                    awaitChild(childOut, "REPLY_SENT")
                    await("host got process reply") {
                        hostMail.history("France").count { it.text == "trio reply from process" } == 1
                    }
                    assertEquals(0, germanyMail.history("France").count { it.text == "trio reply from process" })
                    assertEquals(1, hostMail.history(ALL).count { it.text == "trio group hello" })
                    assertTrue(hostMail.send(ALL, "trio group after return"))
                    child.outputStream.write("GO\n".encodeToByteArray())
                    child.outputStream.flush()
                    awaitChild(childOut, "GROUP2_OK")
                    await("third guest received the new group message") {
                        germanyMail.history(ALL).count { it.text == "trio group after return" } == 1
                    }
                    assertEquals(2, germanyMail.history(ALL).size)
                    assertTrue(germanyMail.history("England").isEmpty())
                    assertTrue(germanyMail.history("France").isEmpty())
                    val finished = withContext(Dispatchers.IO) { child.waitFor(120, TimeUnit.SECONDS) }
                    assertTrue(finished, "France child process did not finish")
                    assertEquals(0, child.exitValue())
                    awaitChild(childOut, "DONE")
                } finally {
                    if (child.isAlive) child.destroyForcibly()
                }

                // Second launch, after the first France process exited with
                // waitFor + exit 0: the same client starts again under a new
                // PID, restores seat and phase, and verifies the messages the
                // previous process sent. Verify mode resends nothing.
                val child2Out = scratch.resolve("france-child2.out").toFile()
                val child2 = franceChild(child2Out, "verify")
                try {
                    val parentPid = ProcessHandle.current().pid()
                    println("TRIO_PIDS2 parent=$parentPid child=${child.pid()} child2=${child2.pid()}")
                    assertTrue(
                        child2.pid() != child.pid() && child2.pid() != parentPid,
                        "second France return must be another new process",
                    )
                    awaitChild(child2Out, "OPENED ")
                    val opened2 = child2Out.readText().lineSequence()
                        .first { it.startsWith("OPENED ") }
                    assertEquals("OPENED France ${afterHost.step} ${afterHost.state.phase}", opened2)
                    awaitChild(child2Out, "PASS_LOADED")
                    awaitChild(child2Out, "READY")
                    awaitChild(child2Out, "HISTORY2 ")
                    val history2 = child2Out.readText().lineSequence()
                        .first { it.startsWith("HISTORY2 ") }
                    assertTrue(
                        "groupBefore=1" in history2 && "groupAfter=1" in history2 &&
                            "groupSize=2" in history2 && "privateBefore=1" in history2 &&
                            "reply=1" in history2 && "privateSize=2" in history2,
                        "second child history: $history2",
                    )
                    val finished2 = withContext(Dispatchers.IO) { child2.waitFor(120, TimeUnit.SECONDS) }
                    assertTrue(finished2, "second France child process did not finish")
                    assertEquals(0, child2.exitValue())
                    awaitChild(child2Out, "DONE")
                    assertEquals(
                        1,
                        hostMail.history("France").count { it.text == "trio reply from process" },
                        "verify launch must not resend the previous process reply",
                    )
                } finally {
                    if (child2.isAlive) child2.destroyForcibly()
                }
                // The next turn needs only two submissions while Germany is delegated.
                germanyApi.control(germanyApi.open(roomId), "delegate", "")
                for (api in participants) {
                    val table = checkNotNull(api.open(roomId).table)
                    assertEquals(4, table.computer.size)
                    assertEquals(listOf("Germany"), table.bots)
                    assertTrue(table.returning.isEmpty())
                }
                germanyApi.control(germanyApi.open(roomId), "return", "")
                for (api in participants) {
                    val table = checkNotNull(api.open(roomId).table)
                    assertEquals(listOf("Germany"), table.returning)
                    assertEquals(listOf("Germany"), table.bots)
                }
                hostApi.submit(roomId, Submission(afterHost.step, emptyList()), "England")
                assertEquals(afterHost.step, germanyApi.open(roomId).step)
                franceApi.submit(roomId, Submission(afterHost.step, emptyList()), "France")
                await("bot completed the turn") { hostApi.open(roomId).step > afterHost.step }
                val next = hostApi.open(roomId)
                for (api in participants) {
                    val view = api.open(roomId)
                    val table = checkNotNull(view.table)
                    assertEquals(next.step, view.step)
                    assertEquals(next.state.phase.toString(), view.state.phase.toString())
                    assertTrue("Germany" in table.active)
                    assertTrue(table.returning.isEmpty() && table.bots.isEmpty())
                    assertEquals(4, table.computer.size)
                }
                var germanyBack = germanyApi.open(roomId)
                // Germany may have no orders in the first phase after returning, such as winter.
                repeat(2) {
                    if (!germanyBack.editable) {
                        val step = germanyBack.step
                        for (api in participants) {
                            val current = api.open(roomId)
                            if (current.step == step && current.editable) {
                                api.submit(roomId, Submission(step, emptyList()), current.state.human)
                            }
                        }
                        germanyBack = germanyApi.open(roomId)
                    }
                }
                assertTrue(germanyBack.editable, "the returning player can order in the new phase")
                val confirmed = germanyApi.submit(roomId, Submission(germanyBack.step, emptyList()), "Germany")
                assertTrue(confirmed.ready || confirmed.step > germanyBack.step)
                println("Q21_TRIO_VOTES_RESUME_DELEGATE_RETURN_OK")

            }
        } finally {
            jobs.forEach { it.cancel() }
            jobs.forEach { it.cancelAndJoin() }
            scratch.toFile().deleteRecursively()
        }
    }

    private fun childClasspath(): String {
        val entries = linkedSetOf<String>()
        fun addFile(file: File) {
            if (file.exists()) entries += file.absolutePath
        }
        fun addClass(clazz: Class<*>) {
            runCatching { clazz.protectionDomain?.codeSource?.location }
                .getOrNull()?.let { runCatching { addFile(File(it.toURI())) } }
        }
        System.getProperty("java.class.path").orEmpty().split(File.pathSeparator)
            .filter { it.isNotBlank() }.forEach { addFile(File(it)) }
        var loader: ClassLoader? = TrioHostedE2ETest::class.java.classLoader
        while (loader != null) {
            if (loader is java.net.URLClassLoader) {
                for (url in loader.getURLs()) runCatching { addFile(File(url.toURI())) }
            }
            loader = loader.parent
        }
        addClass(TrioHostedE2ETest::class.java)
        addClass(TrioFranceClientMain::class.java)
        addClass(FriendsApi::class.java)
        addClass(RoomMessenger::class.java)
        addClass(RoomPass::class.java)
        addClass(TinkChatCipher::class.java)
        addClass(Submission::class.java)
        addClass(DesktopChatVault::class.java)
        addClass(DesktopFriendsFiles::class.java)
        addClass(MacSecrets::class.java)
        addClass(kotlinx.coroutines.Job::class.java)
        addClass(kotlin.Unit::class.java)
        addClass(kotlinx.serialization.json.Json::class.java)
        runCatching { addClass(Class.forName("androidx.compose.runtime.Composer")) }
        return entries.joinToString(File.pathSeparator)
    }

    private class MemoryChatVault : ChatVault {
        private val values = mutableMapOf<ChatVaultScope, ByteArray>()
        override fun read(scope: ChatVaultScope): ByteArray? = synchronized(values) { values[scope]?.copyOf() }
        override fun write(scope: ChatVaultScope, opaqueState: ByteArray) {
            synchronized(values) { values[scope] = opaqueState.copyOf() }
        }
    }
}
