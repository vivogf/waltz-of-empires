package io.github.ray.greatpowers.desktop

import io.github.ray.greatpowers.ALL
import io.github.ray.greatpowers.ChatCipherContext
import io.github.ray.greatpowers.ChatDependencies
import io.github.ray.greatpowers.ChatTarget
import io.github.ray.greatpowers.FriendsApi
import io.github.ray.greatpowers.FriendsChatPeer
import io.github.ray.greatpowers.FriendsServer
import io.github.ray.greatpowers.RoomMessenger
import io.github.ray.greatpowers.RoomPass
import io.github.ray.greatpowers.TinkChatCipher
import java.io.File
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import kotlin.system.exitProcess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The reopened France client as a standalone JVM process. Its arguments are
 * only fixture settings: server URL, room id and paths inside the synthetic
 * scratch directory. Profile identity, invitation pass and chat state are
 * all restored from disk through the stock desktop classes. Progress is
 * reported as plain marker lines on stdout; stdin waits for one "GO" line.
 */
internal object TrioFranceClientMain {
    @JvmStatic
    fun main(args: Array<String>) {
        val (baseUrl, roomId, franceDir, chatFolder, secretsExe) = args
        val mode = if (args.size > 5) args[5] else "return"
        fun marker(line: String) {
            println(line)
            System.out.flush()
        }
        marker("CHILD_PID ${ProcessHandle.current().pid()}")
        val endpoint = FriendsServer.hosted(baseUrl)
        val files = DesktopFriendsFiles(MacSecrets(Path.of(secretsExe)))
        val api = FriendsApi(File(franceDir), endpoint, files, files)
        val reopened = api.open(roomId)
        marker("OPENED ${reopened.state.human} ${reopened.step} ${reopened.state.phase}")
        val vault = DesktopChatVault(Path.of(chatFolder), MacSecrets(Path.of(secretsExe)))
        val pass = RoomPass.load(vault, api, endpoint.baseUrl, roomId, false)
        if (pass == null) {
            marker("NO_PASS")
            exitProcess(2)
        }
        marker("PASS_LOADED")
        val people = reopened.people
        val mySeat = people.indexOf(reopened.state.human)
        val targets = people.mapIndexedNotNull { seat, nation ->
            if (nation == reopened.state.human) null else {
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
        val mail = RoomMessenger(targets, ChatDependencies(TinkChatCipher, vault), pass, reopened.state.human)
        val go = CountDownLatch(1)
        Thread {
            runCatching { System.`in`.bufferedReader().readLine() }
            go.countDown()
        }.apply { isDaemon = true }.start()
        runBlocking {
            val job = launch { mail.poll() }
            try {
                withTimeout(180_000) {
                    while (!mail.ready(ALL)) delay(200)
                }
                marker("READY")
                marker(
                    "HISTORY group=${mail.history(ALL).count { it.text == "trio group hello" }}" +
                        " groupSize=${mail.history(ALL).size}" +
                        " private=${mail.history("England").count { it.text == "trio private for France" }}" +
                        " privateSize=${mail.history("England").size}",
                )
                if (mode == "verify") {
                    // Second launch after the first process exited cleanly:
                    // report what the previous process sent, send nothing again.
                    marker(
                        "HISTORY2 groupBefore=${mail.history(ALL).count { it.text == "trio group hello" }}" +
                            " groupAfter=${mail.history(ALL).count { it.text == "trio group after return" }}" +
                            " groupSize=${mail.history(ALL).size}" +
                            " privateBefore=${mail.history("England").count { it.text == "trio private for France" }}" +
                            " reply=${mail.history("England").count { it.text == "trio reply from process" }}" +
                            " privateSize=${mail.history("England").size}",
                    )
                    marker("DONE")
                } else {
                    if (mail.send("England", "trio reply from process")) marker("REPLY_SENT") else marker("REPLY_FAILED")
                    withTimeoutOrNull(180_000) { withContext(Dispatchers.IO) { go.await() } }
                    withTimeout(180_000) {
                        while (mail.history(ALL).count { it.text == "trio group after return" } != 1) delay(200)
                    }
                    marker("GROUP2_OK")
                    marker("DONE")
                }
            } finally {
                job.cancelAndJoin()
            }
        }
    }
}
